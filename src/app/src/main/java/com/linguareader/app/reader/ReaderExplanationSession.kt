package com.linguareader.app.reader

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.linguareader.app.AppViewModel
import com.linguareader.app.R
import com.linguareader.shared.ai.*
import com.linguareader.shared.data.Book
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.text.DateFormat
import java.util.Date

@Composable
internal fun ReaderExplanationSession(
    book: Book,
    anchor: ReadingExplanationAnchor,
    viewModel: AppViewModel,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val store = remember(viewModel, book) { viewModel.explanationStoreFor(book) }
    val appState by viewModel.state.collectAsState()
    val providerStore = remember(context) { ReaderExplanationProviderStore(context) }
    var providerId by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    // While loading, avoid flashing the one-time setup panel for books that
    // already have saved settings; refresh() replaces this with the real state.
    var ui by remember(anchor) {
        mutableStateOf(ReaderExplanationUiState(anchor, loading = true, settingsConfigured = true))
    }
    var earlierQuestions by remember(anchor) { mutableStateOf<List<String>>(emptyList()) }

    suspend fun refresh(reopen: Boolean) {
        val next = withContext(Dispatchers.IO) {
            val settings = store.bookSettings(book.id)
            val materials = store.materials(book.id)
            val history = store.history(book.id).filter { it.result.anchor == anchor }.map {
                val date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it.createdAt))
                ReaderExplanationHistoryEntry(it.id, listOf(date, it.result.question).filter(String::isNotBlank)
                    .joinToString(" · "), it.result)
            }
            val sources = materials.map {
                val preview = it.text.take(4000)
                ReadingExplanationSource(id = it.id, title = it.name, text = preview, author = it.author, kind = it.sourceKind,
                    version = it.versionOrLocator, selectedByUser = it.role == ReadingExplanationMaterialRole.DESIGNATED,
                    location = if (preview.length < it.text.length) context.getString(R.string.reader_explain_material_preview) else "")
            }
            ReaderExplanationUiState(anchor = anchor, sources = sources,
                selectedSourceIds = materials.filter { it.selected }.mapTo(HashSet()) { it.id },
                preferences = ReaderExplanationPreferences(settings.detailLevel, settings.domain, settings.materialPolicy),
                settingsConfigured = settings.configured,
                history = history)
        }
        ui = next.copy(result = if (reopen) next.history.firstOrNull()?.result else ui.result,
            importedDraft = ui.importedDraft, loading = ui.loading)
    }

    suspend fun persistBookSettings(prefs: ReaderExplanationPreferences, provider: String) {
        withContext(Dispatchers.IO) {
            store.saveBookSettings(book.id, ReadingExplanationBookSettings(
                detailLevel = prefs.detail,
                domain = prefs.domain,
                materialPolicy = prefs.materialPolicy,
                providerId = provider,
                configured = true
            ))
        }
    }

    fun operation(errorMessage: Int = R.string.reader_explain_store_failed, action: suspend () -> Unit) {
        if (ui.loading) return
        ui = ui.copy(loading = true, error = null, status = null)
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ui = ui.copy(error = context.getString(errorMessage))
            } finally {
                ui = ui.copy(loading = false)
            }
        }
    }

    LaunchedEffect(anchor) {
        try {
            // New books seed from the legacy global choice once; after that the
            // provider is saved and read per book.
            val stored = withContext(Dispatchers.IO) { store.bookSettings(book.id) }
            providerId = stored.providerId.ifBlank {
                if (stored.configured) "" else providerStore.load()
            }
            refresh(reopen = true)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            ui = ui.copy(error = context.getString(R.string.reader_explain_store_failed))
        } finally {
            ui = ui.copy(loading = false)
        }
    }

    fun generate(question: String, allowInference: Boolean) = operation {
        val prefs = ui.preferences
        persistBookSettings(prefs, providerId)
        ui = ui.copy(settingsConfigured = true)
        val previous = if (question.isBlank()) emptyList() else
            (earlierQuestions + listOfNotNull(ui.result?.question?.takeIf(String::isNotBlank))).distinct().takeLast(4)
        val result = ReadingPassageWorkflow.generate(book, anchor, question, prefs.domain, prefs.materialPolicy,
            allowInference, previous, viewModel.passageBookContext(book, anchor.originalText + "\n" + question),
            store, viewModel.passageClient(providerId),
            context.getString(R.string.reader_explain_offline), context.getString(R.string.reader_explain_remote_failed))
        ui = ui.copy(result = result)
        earlierQuestions = previous
        refresh(reopen = false)
    }

    ReaderExplanationSheet(
        state = ui, onDismiss = onDismiss,
        onPreferencesChange = { prefs -> operation {
            persistBookSettings(prefs, providerId)
            ui = ui.copy(preferences = prefs, settingsConfigured = true)
        } },
        onToggleSource = { id -> operation {
            withContext(Dispatchers.IO) {
                val material = store.materials(book.id).first { it.id == id }
                store.saveMaterial(book.id, material.copy(selected = !material.selected))
            }
            refresh(false)
        } },
        onDeleteSource = { id -> operation {
            withContext(Dispatchers.IO) { store.removeMaterial(book.id, id) }
            refresh(false)
        } },
        onAddSource = { draft -> operation {
            withContext(Dispatchers.IO) {
                val role = if (draft.role == "supplementary") ReadingExplanationMaterialRole.SUPPLEMENTARY
                    else ReadingExplanationMaterialRole.DESIGNATED
                store.saveMaterial(book.id, ReadingExplanationMaterial(name = draft.title.trim(), text = draft.text,
                    versionOrLocator = draft.version.trim(), role = role, author = draft.author.trim(), sourceKind = draft.kind))
            }
            ui = ui.copy(importedDraft = null)
            refresh(false)
        } },
        onImportDocument = { uri -> operation(R.string.reader_explain_import_failed) {
            ui = ui.copy(importedDraft = null)
            val draft = withContext(Dispatchers.IO) { importText(context, uri) }
            ui = ui.copy(importedDraft = draft)
        } },
        onGenerate = { generate("", it) }, onFollowUp = ::generate,
        onOpenHistory = { id -> ui.history.firstOrNull { it.id == id }?.let {
            earlierQuestions = emptyList()
            ui = ui.copy(result = it.result)
        } },
        // The sheet covers the reader without changing its document or position.
        onLocateOriginal = { onDismiss() },
        providerSelector = {
            ReaderExplanationProviderPicker(appState.aiSettings, providerId, !ui.loading) { id ->
                operation {
                    persistBookSettings(ui.preferences, id)
                    providerId = id
                    ui = ui.copy(settingsConfigured = true)
                }
            }
        }
    )
}

private fun importText(context: Context, uri: Uri): ReaderExplanationMaterialDraft {
    val resolver = context.contentResolver
    val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    }.orEmpty()
    val bytes = ByteArrayOutputStream()
    requireNotNull(resolver.openInputStream(uri)).use { input ->
        val buffer = ByteArray(8192)
        while (true) {
            val size = input.read(buffer)
            if (size < 0) break
            require(bytes.size() + size <= 4 * 1024 * 1024)
            bytes.write(buffer, 0, size)
        }
    }
    val text = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes.toByteArray())).toString().removePrefix("\uFEFF")
    require(text.isNotBlank() && '\u0000' !in text)
    return ReaderExplanationMaterialDraft(title = name, text = text)
}
