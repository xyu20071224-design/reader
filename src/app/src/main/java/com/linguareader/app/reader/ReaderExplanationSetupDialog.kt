package com.linguareader.app.reader

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.linguareader.app.components.ExpandableSettingsSection
import com.linguareader.app.R
import com.linguareader.app.components.LinguaSheet
import com.linguareader.app.skin.LocalDesignTokens
import com.linguareader.shared.ai.AiSettings
import com.linguareader.shared.ai.ReadingExplanationBookSettings
import com.linguareader.shared.ai.ReadingExplanationDomain
import com.linguareader.shared.ai.ReadingExplanationMaterial
import com.linguareader.shared.ai.ReadingExplanationMaterialRole
import com.linguareader.shared.ai.ReadingExplanationStore
import com.linguareader.shared.data.Book
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

private const val DEFAULT_DOMAIN_CHOICE = "default"

/** Pre-reading per-book explanation setup. Reading-time UI only exposes detail level. */
@Composable
internal fun ReaderExplanationSetupDialog(
    book: Book,
    store: ReadingExplanationStore,
    aiSettings: AiSettings,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val providerStore = remember(context) { ReaderExplanationProviderStore(context) }
    var loaded by remember(book.id) { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var providerId by remember(book.id) { mutableStateOf("") }
    var preferences by remember(book.id) { mutableStateOf(ReadingExplanationBookSettings()) }
    var materials by remember(book.id) { mutableStateOf(emptyList<ReadingExplanationMaterial>()) }
    var showEditor by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf(ReaderExplanationMaterialDraft()) }
    var materialError by remember { mutableStateOf<String?>(null) }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    val imported = withContext(Dispatchers.IO) { importText(context, uri) }
                    draft = imported
                    materialError = null
                    showEditor = true
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    error = context.getString(R.string.reader_explain_import_failed)
                }
            }
        }
    }

    LaunchedEffect(book.id, store) {
        try {
            val (settings, loadedMaterials, legacyProvider) = withContext(Dispatchers.IO) {
                Triple(store.bookSettings(book.id), store.materials(book.id), providerStore.load())
            }
            preferences = settings
            providerId = settings.providerId.ifBlank {
                if (settings.configured) "" else legacyProvider
            }
            materials = loadedMaterials
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = context.getString(R.string.reader_explain_store_failed)
        } finally {
            loaded = true
        }
    }

    fun operation(onFailure: (String) -> Unit = { error = it }, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                onFailure(context.getString(R.string.reader_explain_store_failed))
            } finally {
                busy = false
            }
        }
    }

    fun settings(next: ReadingExplanationBookSettings = preferences, provider: String = providerId) =
        next.copy(providerId = provider, configured = true)

    suspend fun saveSettings(next: ReadingExplanationBookSettings = preferences, provider: String = providerId) {
        val snapshot = settings(next, provider)
        withContext(Dispatchers.IO) { store.saveBookSettings(book.id, snapshot) }
    }

    LinguaSheet(onDismiss = onDismiss, contentArrangement = Arrangement.Top) {
        Column(
            Modifier.statusBarsPadding().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(LocalDesignTokens.current.spacing.s)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.reader_explain_setup_title),
                    style = LocalDesignTokens.current.typography.title,
                    color = LocalDesignTokens.current.colors.ink,
                    modifier = Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.reader_explain_close)) }
            }
            Text(book.title, style = LocalDesignTokens.current.typography.caption,
                color = LocalDesignTokens.current.colors.inkSoft)
            if (!loaded) {
                return@Column
            }
            Text(stringResource(R.string.reader_explain_privacy),
                style = LocalDesignTokens.current.typography.caption, color = LocalDesignTokens.current.colors.inkSoft)
            ExpandableSettingsSection(stringResource(R.string.reader_explain_privacy_details)) {
                Text(stringResource(R.string.reader_explain_privacy_scope),
                    style = LocalDesignTokens.current.typography.body, color = LocalDesignTokens.current.colors.ink)
            }
            ExplanationHeading(stringResource(R.string.reader_explain_domain))
            val choice = if (preferences.useDefaultDomain) DEFAULT_DOMAIN_CHOICE else preferences.domain
            ExplanationChoices(choice, listOf(
                DEFAULT_DOMAIN_CHOICE to stringResource(R.string.reader_explain_domain_default),
                ReadingExplanationDomain.CLASSICAL to stringResource(R.string.reader_explain_classical),
                ReadingExplanationDomain.PHILOSOPHY to stringResource(R.string.reader_explain_philosophy)
            ), !busy) { selected ->
                operation {
                    val inherit = selected == DEFAULT_DOMAIN_CHOICE
                    val domain = if (inherit) withContext(Dispatchers.IO) { store.defaults().domain } else selected
                    val next = preferences.copy(domain = domain, useDefaultDomain = inherit)
                    saveSettings(next)
                    preferences = next
                }
            }
            if (preferences.useDefaultDomain) {
                val label = if (preferences.domain == ReadingExplanationDomain.PHILOSOPHY)
                    R.string.reader_explain_philosophy else R.string.reader_explain_classical
                Text(stringResource(R.string.reader_explain_domain_default_hint, stringResource(label)),
                    style = LocalDesignTokens.current.typography.caption,
                    color = LocalDesignTokens.current.colors.inkSoft)
            }
            ExplanationHeading(stringResource(R.string.reader_explain_default_detail))
            ExplanationChoices(preferences.detailLevel, listOf(
                "short" to stringResource(R.string.reader_explain_short),
                "medium" to stringResource(R.string.reader_explain_medium),
                "detailed" to stringResource(R.string.reader_explain_detailed)
            ), !busy) { detail ->
                operation {
                    val next = preferences.copy(detailLevel = detail)
                    saveSettings(next)
                    preferences = next
                }
            }
            ExplanationHeading(stringResource(R.string.reader_explain_policy))
            ExplanationChoices(preferences.materialPolicy, listOf(
                "materials_only" to stringResource(R.string.reader_explain_only_materials),
                "materials_first" to stringResource(R.string.reader_explain_allow_background)
            ), !busy) {
                val next = preferences.copy(materialPolicy = it)
                operation {
                    saveSettings(next)
                    preferences = next
                }
            }
            Text(stringResource(R.string.reader_explain_policy_hint),
                style = LocalDesignTokens.current.typography.caption,
                color = LocalDesignTokens.current.colors.inkSoft)
            ExplanationHeading(stringResource(R.string.reader_explain_materials))
            if (materials.isEmpty()) {
                Text(stringResource(R.string.reader_explain_no_materials),
                    style = LocalDesignTokens.current.typography.caption,
                    color = LocalDesignTokens.current.colors.inkSoft)
            }
            materials.forEach { material ->
                val source = material.toSource()
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = material.selected, enabled = !busy,
                            modifier = Modifier.testTag("reader_explanation_source_${material.id}"),
                            onCheckedChange = { selected ->
                                operation {
                                    val snapshot = settings()
                                    materials = withContext(Dispatchers.IO) {
                                        store.saveMaterial(book.id, material.copy(selected = selected), snapshot)
                                    }
                                }
                            })
                        Column(Modifier.weight(1f)) {
                            Text(material.name, style = LocalDesignTokens.current.typography.body,
                                color = LocalDesignTokens.current.colors.ink)
                            Text(listOf(
                                stringResource(if (material.role == ReadingExplanationMaterialRole.DESIGNATED)
                                    R.string.reader_explain_designated else R.string.reader_explain_supplementary),
                                source.author, material.versionOrLocator
                            ).filter { it.isNotBlank() }.joinToString(" · "),
                                style = LocalDesignTokens.current.typography.caption,
                                color = LocalDesignTokens.current.colors.inkSoft)
                        }
                        TextButton(enabled = !busy, onClick = {
                            operation {
                                val snapshot = settings()
                                materials = withContext(Dispatchers.IO) {
                                    store.removeMaterial(book.id, material.id, snapshot)
                                }
                            }
                        }) { Text(stringResource(R.string.reader_explain_remove)) }
                    }
                }
            }
            Row {
                TextButton(enabled = !busy, onClick = { showEditor = true }) {
                    Text(stringResource(R.string.reader_explain_paste))
                }
                TextButton(enabled = !busy, onClick = { importLauncher.launch(arrayOf("text/*")) }) {
                    Text(stringResource(R.string.reader_explain_import))
                }
            }
            HorizontalDivider(color = LocalDesignTokens.current.colors.outline)
            ReaderExplanationProviderPicker(aiSettings, providerId, !busy) { id ->
                operation {
                    saveSettings(provider = id)
                    providerId = id
                }
            }
            error?.let {
                Text(it, style = LocalDesignTokens.current.typography.caption,
                    color = LocalDesignTokens.current.colors.danger)
            }
            TextButton(enabled = !busy, onClick = {
                operation {
                    saveSettings()
                    onDismiss()
                }
            }) { Text(stringResource(R.string.common_done)) }
        }
    }

    if (showEditor) {
        ExplanationMaterialEditor(draft, busy, materialError, { draft = it; materialError = null },
            { showEditor = false }) {
            val material = draft.copy(title = draft.title.trim(), author = draft.author.trim(),
                version = draft.version.trim(), text = draft.text.trim())
            materialError = null
            operation(onFailure = { message ->
                if (showEditor) materialError = message else error = message
            }) {
                val snapshot = settings()
                val role = if (material.role == "supplementary") ReadingExplanationMaterialRole.SUPPLEMENTARY
                else ReadingExplanationMaterialRole.DESIGNATED
                materials = withContext(Dispatchers.IO) {
                    store.saveMaterial(book.id, ReadingExplanationMaterial(
                        name = material.title, text = material.text, versionOrLocator = material.version,
                        role = role, author = material.author, sourceKind = material.kind), snapshot)
                }
                draft = ReaderExplanationMaterialDraft()
                showEditor = false
            }
        }
    }
}

private fun ReadingExplanationMaterial.toSource() = com.linguareader.shared.ai.ReadingExplanationSource(
    id = id, title = name, text = text.take(4000), author = author, kind = sourceKind,
    version = versionOrLocator, selectedByUser = role == ReadingExplanationMaterialRole.DESIGNATED
)

@Composable
private fun ExplanationHeading(text: String) {
    val t = LocalDesignTokens.current
    Text(text, style = t.typography.label, color = t.colors.ink, modifier = Modifier.padding(top = t.spacing.s))
}

@Composable
private fun ExplanationChoices(value: String, choices: List<Pair<String, String>>, enabled: Boolean = true,
                               onChange: (String) -> Unit) {
    val t = LocalDesignTokens.current
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(t.spacing.s)) {
        choices.forEach { (key, label) ->
            FilterChip(selected = value == key, enabled = enabled, onClick = { onChange(key) },
                label = { Text(label) })
        }
    }
}

@Composable
private fun ExplanationMaterialEditor(
    draft: ReaderExplanationMaterialDraft,
    saving: Boolean,
    error: String?,
    onChange: (ReaderExplanationMaterialDraft) -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit
) {
    val t = LocalDesignTokens.current
    AlertDialog(onDismissRequest = onDismiss,
        containerColor = t.colors.paper,
        modifier = Modifier.testTag("reader_explanation_material_editor"),
        title = { Text(stringResource(R.string.reader_explain_add_material), style = t.typography.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(t.spacing.s)) {
                OutlinedTextField(draft.title, { onChange(draft.copy(title = it)) }, enabled = !saving,
                    modifier = Modifier.testTag("reader_explanation_material_title"),
                    label = { Text(stringResource(R.string.reader_explain_material_title)) })
                OutlinedTextField(draft.author, { onChange(draft.copy(author = it)) }, enabled = !saving,
                    modifier = Modifier.testTag("reader_explanation_material_author"),
                    label = { Text(stringResource(R.string.reader_explain_material_author)) })
                OutlinedTextField(draft.version, { onChange(draft.copy(version = it)) }, enabled = !saving,
                    modifier = Modifier.testTag("reader_explanation_material_version"),
                    label = { Text(stringResource(R.string.reader_explain_material_version)) })
                ExplanationChoices(draft.role, listOf(
                    "designated" to stringResource(R.string.reader_explain_designated),
                    "supplementary" to stringResource(R.string.reader_explain_supplementary)
                ), !saving) { onChange(draft.copy(role = it)) }
                MaterialSourceKindPicker(draft, !saving, onChange)
                OutlinedTextField(draft.text, { onChange(draft.copy(text = it)) }, minLines = 4, enabled = !saving,
                    modifier = Modifier.testTag("reader_explanation_material_text"),
                    label = { Text(stringResource(R.string.reader_explain_material_text)) })
                if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Text(it, style = t.typography.caption, color = t.colors.danger) }
            }
        }, confirmButton = {
            TextButton(enabled = !saving && draft.title.isNotBlank() && draft.text.isNotBlank(), onClick = onSave) {
                Text(stringResource(R.string.reader_explain_save_material))
            }
        }, dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.reader_explain_cancel)) } })
}

@Composable
internal fun MaterialSourceKindPicker(
    draft: ReaderExplanationMaterialDraft, enabled: Boolean, onChange: (ReaderExplanationMaterialDraft) -> Unit
) {
    Text(stringResource(R.string.reader_explain_material_kind), style = LocalDesignTokens.current.typography.caption)
    ExplanationChoices(draft.kind, listOf(
        "original" to stringResource(R.string.reader_explain_material_primary),
        "interpreter" to stringResource(R.string.reader_explain_attribution_interpreter),
        "background" to stringResource(R.string.reader_explain_attribution_background)
    ), enabled) { onChange(draft.copy(kind = it)) }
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
