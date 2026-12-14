package com.linguareader.app.reader

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.linguareader.app.R
import com.linguareader.app.skin.LocalDesignTokens
import com.linguareader.shared.ai.ReadingExplanationAnchor
import com.linguareader.shared.ai.ReadingExplanationItem
import com.linguareader.shared.ai.ReadingExplanationResult
import com.linguareader.shared.ai.ReadingExplanationSource

internal data class ReaderExplanationPreferences(
    val detail: String = "medium",
    val domain: String = "classical",
    val materialPolicy: String = "materials_only"
)

internal data class ReaderExplanationMaterialDraft(
    val title: String = "",
    val author: String = "",
    val version: String = "",
    val text: String = "",
    val role: String = "designated",
    val kind: String = "interpreter"
)

internal data class ReaderExplanationHistoryEntry(
    val id: String,
    val label: String,
    val result: ReadingExplanationResult,
    val sources: List<ReadingExplanationSource> = emptyList()
)

/** Sources are catalog metadata; source text is only needed for a result's local citation snapshot. */
internal data class ReaderExplanationUiState(
    val anchor: ReadingExplanationAnchor,
    val sources: List<ReadingExplanationSource> = emptyList(),
    val selectedSourceIds: Set<String> = emptySet(),
    val preferences: ReaderExplanationPreferences = ReaderExplanationPreferences(),
    val result: ReadingExplanationResult? = null,
    val resultSources: List<ReadingExplanationSource> = emptyList(),
    val history: List<ReaderExplanationHistoryEntry> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val status: String? = null,
    val importedDraft: ReaderExplanationMaterialDraft? = null,
    val settingsConfigured: Boolean = false
)

/** Stateless reading session UI. Temporary detail changes never invoke a generation callback. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderExplanationSheet(
    state: ReaderExplanationUiState,
    onDismiss: () -> Unit,
    onPreferencesChange: (ReaderExplanationPreferences) -> Unit,
    onToggleSource: (String) -> Unit,
    onDeleteSource: (String) -> Unit,
    onAddSource: (ReaderExplanationMaterialDraft) -> Unit,
    onImportDocument: (Uri) -> Unit,
    onGenerate: (Boolean) -> Unit,
    onFollowUp: (String, Boolean) -> Unit,
    onOpenHistory: (String) -> Unit,
    onLocateOriginal: (ReadingExplanationAnchor) -> Unit,
    providerSelector: @Composable () -> Unit = {}
) {
    val t = LocalDesignTokens.current
    var showSettings by remember(state.anchor) {
        mutableStateOf(state.result == null && !state.settingsConfigured)
    }
    var settingsInitialized by remember(state.anchor) { mutableStateOf(!state.loading) }
    LaunchedEffect(state.anchor, state.loading) {
        if (!state.loading && !settingsInitialized) {
            settingsInitialized = true
            showSettings = state.result == null && !state.settingsConfigured
        }
    }
    var showEditor by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf(ReaderExplanationMaterialDraft()) }
    var submittedMaterial by remember { mutableStateOf<ReaderExplanationMaterialDraft?>(null) }
    var sourceIdsBeforeSave by remember { mutableStateOf<Set<String>>(emptySet()) }
    var materialError by remember { mutableStateOf<String?>(null) }
    var sourceToView by remember { mutableStateOf<ReadingExplanationSource?>(null) }
    var followUp by remember(state.anchor) { mutableStateOf("") }
    // Deliberately absent from persisted preferences and history defaults.
    var allowInference by remember(state.anchor, state.result) { mutableStateOf(false) }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onImportDocument(uri)
    }
    LaunchedEffect(state.importedDraft) {
        state.importedDraft?.let {
            draft = it
            materialError = null
            showEditor = true
        }
    }
    LaunchedEffect(state.sources.map { it.id }, state.loading, state.error, submittedMaterial) {
        if (submittedMaterial != null && !state.loading) {
            if (state.error != null) {
                materialError = state.error
                submittedMaterial = null
            } else if (state.sources.any { it.id !in sourceIdsBeforeSave }) {
                // A new catalog entry confirms the asynchronous save and refresh completed.
                submittedMaterial = null
                draft = ReaderExplanationMaterialDraft()
                materialError = null
                showEditor = false
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = t.colors.paper,
        modifier = Modifier.testTag("reader_explanation_sheet")
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = t.spacing.l).padding(bottom = t.spacing.xl),
            verticalArrangement = Arrangement.spacedBy(t.spacing.s)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.reader_explain_selection), style = t.typography.title,
                    color = t.colors.ink, modifier = Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.reader_explain_close)) }
            }
            SelectionContainer { Text(state.result?.anchor?.originalText ?: state.anchor.originalText,
                style = t.typography.body, color = t.colors.ink) }
            TextButton(onClick = { onLocateOriginal(state.result?.anchor ?: state.anchor) }) {
                Text(stringResource(R.string.reader_explain_locate))
            }
            TextButton(onClick = { showSettings = !showSettings }) {
                Text(stringResource(if (showSettings) R.string.reader_explain_hide_settings else R.string.reader_explain_settings))
            }
            if (showSettings) {
                ExplanationHeading(stringResource(R.string.reader_explain_default_detail))
                DetailChoices(state.preferences.detail, enabled = !state.loading) {
                    onPreferencesChange(state.preferences.copy(detail = it))
                }
                Text(stringResource(R.string.reader_explain_detail_hint), style = t.typography.caption, color = t.colors.inkSoft)
                ExplanationHeading(stringResource(R.string.reader_explain_domain))
                ExplanationChoices(state.preferences.domain, listOf(
                    "classical" to stringResource(R.string.reader_explain_classical),
                    "philosophy" to stringResource(R.string.reader_explain_philosophy)
                ), !state.loading) { onPreferencesChange(state.preferences.copy(domain = it)) }
                ExplanationHeading(stringResource(R.string.reader_explain_policy))
                ExplanationChoices(state.preferences.materialPolicy, listOf(
                    "materials_only" to stringResource(R.string.reader_explain_only_materials),
                    "materials_first" to stringResource(R.string.reader_explain_allow_background)
                ), !state.loading) { onPreferencesChange(state.preferences.copy(materialPolicy = it)) }
                Text(stringResource(R.string.reader_explain_policy_hint), style = t.typography.caption, color = t.colors.inkSoft)
                ExplanationHeading(stringResource(R.string.reader_explain_materials))
                if (state.sources.isEmpty()) {
                    Text(stringResource(R.string.reader_explain_no_materials), style = t.typography.caption, color = t.colors.inkSoft)
                }
                state.sources.forEach { source ->
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = source.id in state.selectedSourceIds,
                                modifier = Modifier.testTag("reader_explanation_source_${source.id}"),
                                enabled = !state.loading, onCheckedChange = { onToggleSource(source.id) })
                            Column(Modifier.weight(1f)) {
                                Text(source.title, style = t.typography.body, color = t.colors.ink)
                                // Catalog metadata encodes the designated role separately from the enabled checkbox.
                                Text(stringResource(if (source.selectedByUser) R.string.reader_explain_designated
                                    else R.string.reader_explain_supplementary), style = t.typography.caption, color = t.colors.accent)
                                val kindLabel = stringResource(when (source.kind) {
                                    "original" -> R.string.reader_explain_material_primary
                                    "background" -> R.string.reader_explain_attribution_background
                                    else -> R.string.reader_explain_attribution_interpreter
                                })
                                Text(listOf(kindLabel, source.author, source.version, source.location).filter { it.isNotBlank() }.joinToString(" · "),
                                    style = t.typography.caption, color = t.colors.inkSoft)
                            }
                            TextButton(enabled = !state.loading, onClick = { onDeleteSource(source.id) }) {
                                Text(stringResource(R.string.reader_explain_remove))
                            }
                        }
                        if (source.text.isNotBlank()) {
                            TextButton(onClick = { sourceToView = source }) {
                                Text(stringResource(R.string.reader_explain_view_source))
                            }
                        }
                    }
                }
                Row {
                    TextButton(enabled = !state.loading, onClick = {
                        showEditor = true
                    }) { Text(stringResource(R.string.reader_explain_paste)) }
                    TextButton(enabled = !state.loading, onClick = { importLauncher.launch(arrayOf("text/*")) }) {
                        Text(stringResource(R.string.reader_explain_import))
                    }
                }
            }
            HorizontalDivider(color = t.colors.outline)
            if (showSettings) providerSelector()
            Text(stringResource(R.string.reader_explain_privacy), style = t.typography.caption, color = t.colors.inkSoft)
            if (state.preferences.domain == "philosophy") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = allowInference, enabled = !state.loading, onCheckedChange = { allowInference = it },
                        modifier = Modifier.testTag("reader_explanation_inference"))
                    Text(stringResource(R.string.reader_explain_inference_once), style = t.typography.caption,
                        color = t.colors.ink, modifier = Modifier.weight(1f))
                }
            }
            TextButton(enabled = !state.loading, onClick = {
                val granted = allowInference && state.preferences.domain == "philosophy"
                allowInference = false
                onGenerate(granted)
            }) { Text(stringResource(if (state.result == null) R.string.reader_explain_generate else R.string.reader_explain_regenerate)) }
            if (state.loading) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(stringResource(R.string.reader_explain_loading), style = t.typography.caption, color = t.colors.inkSoft)
            }
            state.status?.let { Text(it, style = t.typography.caption, color = t.colors.inkSoft) }
            state.error?.let { Text(it, style = t.typography.body, color = t.colors.danger) }
            val result = state.result
            if (result != null) {
                ExplanationHeading(stringResource(R.string.reader_explain_result))
                Text(stringResource(R.string.reader_explain_result_settings,
                    stringResource(if (result.domain == "philosophy") R.string.reader_explain_philosophy else R.string.reader_explain_classical),
                    stringResource(if (result.materialPolicy == "materials_first") R.string.reader_explain_allow_background else R.string.reader_explain_only_materials)),
                    style = t.typography.caption, color = t.colors.inkSoft,
                    modifier = Modifier.testTag("reader_explanation_result_settings"))
                if (result.question.isNotBlank()) Text(result.question, style = t.typography.body, color = t.colors.ink)
                Text(result.scope, style = t.typography.caption, color = t.colors.inkSoft)
                result.items.forEach { item ->
                    ExplanationItemCard(item, state.preferences.detail,
                        state.resultSources.ifEmpty { result.sources }) { sourceToView = it }
                }
                if (result.gaps.isNotEmpty()) {
                    ExplanationHeading(stringResource(R.string.reader_explain_gaps))
                    result.gaps.forEach { Text("• $it", style = t.typography.body, color = t.colors.inkSoft) }
                }
                OutlinedTextField(value = followUp, onValueChange = { followUp = it },
                    enabled = !state.loading, modifier = Modifier.fillMaxWidth().testTag("reader_explanation_follow_up"),
                    label = { Text(stringResource(R.string.reader_explain_follow_up)) })
                TextButton(enabled = !state.loading && followUp.isNotBlank(), onClick = {
                    val question = followUp.trim()
                    followUp = ""
                    val granted = allowInference && state.preferences.domain == "philosophy"
                    allowInference = false
                    onFollowUp(question, granted)
                }) { Text(stringResource(R.string.reader_explain_send_follow_up)) }
            }
            ExplanationHeading(stringResource(R.string.reader_explain_history))
            Text(stringResource(R.string.reader_explain_history_hint), style = t.typography.caption, color = t.colors.inkSoft)
            if (state.history.isEmpty()) Text(stringResource(R.string.reader_explain_history_empty),
                style = t.typography.caption, color = t.colors.inkSoft)
            state.history.forEach { entry ->
                TextButton(enabled = !state.loading, onClick = { allowInference = false; onOpenHistory(entry.id) }) {
                    Text(entry.label, style = t.typography.body)
                }
            }
        }
    }
    if (showEditor) {
        ExplanationMaterialEditor(draft, state.loading, materialError, {
            draft = it
            materialError = null
        }, { showEditor = false }) {
            val material = draft.copy(title = draft.title.trim(), author = draft.author.trim(),
                version = draft.version.trim(), text = draft.text.trim())
            sourceIdsBeforeSave = state.sources.mapTo(HashSet()) { it.id }
            materialError = null
            submittedMaterial = material
            onAddSource(material)
        }
    }
    sourceToView?.let { source ->
        AlertDialog(onDismissRequest = { sourceToView = null }, containerColor = t.colors.paper,
            title = { Text(source.title, style = t.typography.title) }, text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(t.spacing.s)) {
                    Text(listOf(source.author, source.version, source.location).filter { it.isNotBlank() }.joinToString(" · "),
                        style = t.typography.caption, color = t.colors.inkSoft)
                    SelectionContainer { Text(source.text, style = t.typography.body, color = t.colors.ink) }
                }
            }, confirmButton = { TextButton(onClick = { sourceToView = null }) { Text(stringResource(R.string.reader_explain_close)) } })
    }
}

@Composable
private fun ExplanationHeading(text: String) {
    val t = LocalDesignTokens.current
    Text(text, style = t.typography.label, color = t.colors.ink, modifier = Modifier.padding(top = t.spacing.s))
}

@Composable
private fun DetailChoices(value: String, enabled: Boolean = true, onChange: (String) -> Unit) {
    ExplanationChoices(value, listOf(
        "short" to stringResource(R.string.reader_explain_short),
        "medium" to stringResource(R.string.reader_explain_medium),
        "detailed" to stringResource(R.string.reader_explain_detailed)
    ), enabled, onChange)
}

@Composable
private fun ExplanationChoices(value: String, choices: List<Pair<String, String>>, enabled: Boolean, onChange: (String) -> Unit) {
    val t = LocalDesignTokens.current
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(t.spacing.s)) {
        choices.forEach { (key, label) ->
            FilterChip(selected = value == key, enabled = enabled, onClick = { onChange(key) }, label = { Text(label) })
        }
    }
}

@Composable
private fun ExplanationItemCard(
    item: ReadingExplanationItem,
    defaultDetail: String,
    sources: List<ReadingExplanationSource>,
    onViewSource: (ReadingExplanationSource) -> Unit
) {
    val t = LocalDesignTokens.current
    var detail by remember(item, defaultDetail) { mutableStateOf(defaultDetail) }
    var showQuotes by remember(item, detail) { mutableStateOf(detail != "short") }
    Column(Modifier.fillMaxWidth().padding(vertical = t.spacing.s).testTag("reader_explanation_item_${item.id}"),
        verticalArrangement = Arrangement.spacedBy(t.spacing.s)) {
        Text(item.title, style = t.typography.title, color = t.colors.ink)
        val attribution = stringResource(when (item.attribution) {
            "original" -> R.string.reader_explain_attribution_original
            "interpreter" -> R.string.reader_explain_attribution_interpreter
            "background" -> R.string.reader_explain_attribution_background
            else -> R.string.reader_explain_attribution_inference
        })
        Text(listOf(attribution, item.attributedTo).filter { it.isNotBlank() }.joinToString(" · "),
            style = t.typography.caption, color = t.colors.accent)
        DetailChoices(detail) { detail = it }
        SelectionContainer { Text(when (detail) {
            "short" -> item.short
            "detailed" -> item.detailed
            else -> item.medium
        }, style = t.typography.body, color = t.colors.ink) }
        if (item.scope.isNotBlank()) Text(item.scope, style = t.typography.caption, color = t.colors.inkSoft)
        if (item.uncertainty.isNotBlank()) Text(item.uncertainty, style = t.typography.caption, color = t.colors.inkSoft)
        if (item.crossTextInference) Text(stringResource(R.string.reader_explain_cross_text),
            style = t.typography.caption, color = t.colors.inkSoft)
        if (detail == "short" && item.citations.isNotEmpty()) {
            TextButton(onClick = { showQuotes = !showQuotes }, modifier = Modifier.testTag("reader_explanation_quotes_${item.id}")) {
                Text(stringResource(if (showQuotes) R.string.reader_explain_hide_quotes else R.string.reader_explain_show_quotes))
            }
        }
        item.citations.forEach { citation ->
            val source = sources.firstOrNull { it.id == citation.sourceId }
            Text(stringResource(R.string.reader_explain_source_label, source?.title ?: citation.sourceId),
                style = t.typography.caption, color = t.colors.inkSoft)
            if (showQuotes) SelectionContainer {
                Text(citation.quote, style = t.typography.caption, color = t.colors.inkSoft)
            }
            if (source != null) TextButton(onClick = { onViewSource(source) }) {
                Text(stringResource(R.string.reader_explain_view_source))
            }
        }
        HorizontalDivider(color = t.colors.outline)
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
    AlertDialog(onDismissRequest = onDismiss, containerColor = t.colors.paper,
        modifier = Modifier.testTag("reader_explanation_material_editor"),
        title = { Text(stringResource(R.string.reader_explain_add_material), style = t.typography.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(t.spacing.s)) {
                OutlinedTextField(draft.title, { onChange(draft.copy(title = it)) }, enabled = !saving,
                    modifier = Modifier.testTag("reader_explanation_material_title"), label = { Text(stringResource(R.string.reader_explain_material_title)) })
                OutlinedTextField(draft.author, { onChange(draft.copy(author = it)) }, enabled = !saving,
                    modifier = Modifier.testTag("reader_explanation_material_author"), label = { Text(stringResource(R.string.reader_explain_material_author)) })
                OutlinedTextField(draft.version, { onChange(draft.copy(version = it)) }, enabled = !saving,
                    modifier = Modifier.testTag("reader_explanation_material_version"), label = { Text(stringResource(R.string.reader_explain_material_version)) })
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
