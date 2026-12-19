package com.linguareader.app.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.linguareader.app.AppViewModel
import com.linguareader.app.R
import com.linguareader.shared.ai.ReadingExplanationAnchor
import com.linguareader.shared.ai.ReadingExplanationMaterialRole
import com.linguareader.shared.ai.ReadingExplanationSource
import com.linguareader.shared.ai.ReadingPassageWorkflow
import com.linguareader.shared.data.Book
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
    val providerStore = remember(context) { ReaderExplanationProviderStore(context) }
    val scope = rememberCoroutineScope()
    var providerId by remember { mutableStateOf("") }
    var ui by remember(anchor) { mutableStateOf(ReaderExplanationUiState(anchor, loading = true)) }
    var autoRequested by remember(anchor) { mutableStateOf(false) }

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
            ReaderExplanationUiState(
                anchor = anchor,
                sources = sources,
                selectedSourceIds = materials.filter { it.selected }.mapTo(HashSet()) { it.id },
                preferences = ReaderExplanationPreferences(settings.detailLevel, settings.domain, settings.materialPolicy),
                settingsConfigured = settings.configured,
                history = history
            )
        }
        ui = next.copy(result = if (reopen) next.history.firstOrNull()?.result else ui.result,
            importedDraft = ui.importedDraft, loading = ui.loading)
    }

    suspend fun generateInternal(question: String, allowInference: Boolean) {
        if (ui.loading) return
        ui = ui.copy(loading = true, error = null, status = null)
        try {
            val prefs = ui.preferences
            val result = ReadingPassageWorkflow.generate(
                book, anchor, question, prefs.domain, prefs.materialPolicy,
                allowInference, emptyList(),
                viewModel.passageBookContext(book, anchor.originalText + "\n" + question),
                store, viewModel.passageClient(providerId),
                context.getString(R.string.reader_explain_offline),
                context.getString(R.string.reader_explain_remote_failed)
            )
            ui = ui.copy(result = result)
            refresh(reopen = false)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            ui = ui.copy(error = context.getString(R.string.reader_explain_store_failed))
        } finally {
            ui = ui.copy(loading = false)
        }
    }

    LaunchedEffect(anchor) {
        try {
            // New books seed from the legacy global choice once; after that the
            // provider is saved and read per book from the pre-book setup.
            val stored = withContext(Dispatchers.IO) { store.bookSettings(book.id) }
            providerId = stored.providerId.ifBlank {
                if (stored.configured) "" else providerStore.load()
            }
            refresh(reopen = true)
            ui = ui.copy(loading = false)
            if (ui.result == null && !autoRequested) {
                autoRequested = true
                generateInternal("", false)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            ui = ui.copy(loading = false, error = context.getString(R.string.reader_explain_store_failed))
        }
    }

    ReaderExplanationSheet(
        state = ui,
        onDismiss = onDismiss,
        onPreferencesChange = { prefs ->
            ui = ui.copy(preferences = prefs)
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val current = store.bookSettings(book.id)
                        store.saveBookSettings(book.id, current.copy(detailLevel = prefs.detail))
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Detail-level persistence is best-effort; reading must not fail for it.
                }
            }
        },
        onRetry = { scope.launch { generateInternal("", false) } }
    )
}
