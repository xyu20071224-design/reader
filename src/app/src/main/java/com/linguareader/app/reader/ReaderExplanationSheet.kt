package com.linguareader.app.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import com.linguareader.app.R
import com.linguareader.app.skin.LocalDesignTokens
import com.linguareader.shared.ai.ReadingExplanationAnchor
import com.linguareader.shared.ai.ReadingExplanationCitation
import com.linguareader.shared.ai.ReadingExplanationEngine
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

/** Only the book settings screen can persist a new default. Reading actions use the saved result. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderExplanationSheet(
    state: ReaderExplanationUiState,
    onDismiss: () -> Unit,
    onRetry: () -> Unit = {}
) {
    val t = LocalDesignTokens.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = t.colors.paper,
        contentColor = t.colors.ink,
        modifier = Modifier.testTag("reader_explanation_sheet")
    ) {
        val result = state.result
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = t.spacing.l).padding(bottom = t.spacing.xl),
            verticalArrangement = Arrangement.spacedBy(t.spacing.s)
        ) {
            val passage = result?.anchor?.originalText ?: state.anchor.originalText
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f).padding(top = t.spacing.s)) {
                    ReaderExcerpt(AnnotatedString(passage), t.typography.body.copy(fontFamily = FontFamily.Serif),
                        t.colors.inkSoft, 2, stringResource(R.string.reader_full_passage), selectable = true)
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, stringResource(R.string.reader_explain_close), tint = t.colors.inkSoft)
                }
            }
            if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth(), color = t.colors.accent)
            state.error?.let { Text(it, style = t.typography.body, color = t.colors.danger) }
            if (result != null) {
                if (!result.generatedByAi) {
                    state.status?.takeIf { it !in result.gaps }?.let {
                        Text(it, style = t.typography.caption, color = t.colors.inkSoft)
                    }
                }
                val sources = result.sources.ifEmpty { state.sources }
                // Offline evidence-only records repeat each quote at all three levels.
                // Keep the reason visible and collect those exact quotes in one source viewer.
                val (excerpts, items) = result.items.partition { item ->
                    !result.generatedByAi && item.short == item.medium && item.medium == item.detailed &&
                        item.citations.singleOrNull()?.quote == item.medium
                }
                items.forEachIndexed { index, item ->
                    key(state.anchor, item.id, index) {
                        if (index > 0) HorizontalDivider(color = t.colors.outline)
                        ExplanationItemCard(item, state.preferences.detail, sources, result.anchor, result.generatedByAi)
                    }
                }
                // Even brief readings and saved results must retain citation warnings.
                result.gaps.distinct().forEach { Text("• $it", style = t.typography.body, color = t.colors.inkSoft) }
                if (!result.generatedByAi || result.items.isEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(t.spacing.s)) {
                        if (excerpts.isNotEmpty()) {
                            EvidenceButton(stringResource(R.string.reader_explain_evidence),
                                excerpts.flatMap { it.citations }, sources, result.anchor)
                        }
                        TextButton(onClick = onRetry, enabled = !state.loading) {
                            Text(stringResource(R.string.reader_explain_retry), color = t.colors.accent)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExplanationItemCard(
    item: ReadingExplanationItem,
    defaultDetail: String,
    sources: List<ReadingExplanationSource>,
    anchor: ReadingExplanationAnchor,
    generated: Boolean
) {
    val t = LocalDesignTokens.current
    val initial = when (defaultDetail) {
        "short" -> item.short
        "detailed" -> item.detailed
        else -> item.medium
    }
    val startsDetailed = defaultDetail == "detailed"
    val alternative = if (startsDetailed) item.short else item.detailed
    var changed by remember(item, defaultDetail) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().testTag("reader_explanation_item_${item.id}"),
        verticalArrangement = Arrangement.spacedBy(t.spacing.xs)) {
        val attribution = stringResource(when (item.attribution) {
            "original" -> R.string.reader_explain_attribution_original
            "interpreter" -> R.string.reader_explain_attribution_interpreter
            "background" -> R.string.reader_explain_attribution_background
            else -> R.string.reader_explain_attribution_inference
        })
        if (item.title.isNotBlank() && item.title != attribution && (generated || item.title !in item.attributedTo)) {
            Text(item.title, style = t.typography.title, color = t.colors.ink)
        }
        Text(listOf(attribution, item.attributedTo).filter { it.isNotBlank() }.distinct().joinToString(" · "),
            style = t.typography.caption, color = t.colors.accent)
        if (generated) {
            SelectionContainer {
                Text(if (changed) alternative else initial, style = t.typography.body, color = t.colors.ink)
            }
        } else {
            ReaderExcerpt(AnnotatedString(initial), t.typography.body, t.colors.ink, 4,
                stringResource(R.string.reader_full_passage), selectable = true)
        }
        if (item.uncertainty.isNotBlank()) {
            Text(item.uncertainty, style = t.typography.caption, color = t.colors.inkSoft)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(t.spacing.s)) {
            if (generated && alternative != initial) {
                val detailed = startsDetailed != changed
                val state = stringResource(if (detailed) R.string.settings_expanded else R.string.settings_collapsed)
                TextButton(onClick = { changed = !changed }, modifier = Modifier.semantics { stateDescription = state }) {
                    Text(stringResource(if (detailed) R.string.reader_explain_collapse else R.string.reader_explain_expand),
                        color = t.colors.accent)
                }
            }
            if (item.citations.isNotEmpty()) {
                EvidenceButton(item.title, item.citations, sources, anchor)
            }
        }
    }
}

@Composable
private fun EvidenceButton(
    title: String,
    citations: List<ReadingExplanationCitation>,
    sources: List<ReadingExplanationSource>,
    anchor: ReadingExplanationAnchor
) {
    val t = LocalDesignTokens.current
    var open by remember(anchor, citations) { mutableStateOf(false) }
    val label = stringResource(R.string.reader_explain_evidence)
    TextButton(onClick = { open = true }) { Text(label, color = t.colors.accent) }
    if (!open) return
    AlertDialog(
        onDismissRequest = { open = false },
        containerColor = t.colors.paper,
        title = { Text(title.ifBlank { label }, style = t.typography.title, color = t.colors.ink) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(t.spacing.s)) {
                citations.forEachIndexed { index, citation ->
                    if (index > 0) HorizontalDivider(color = t.colors.outline)
                    sources.firstOrNull { it.id == citation.sourceId }?.let { source ->
                        Text(stringResource(R.string.reader_explain_source_label, source.title),
                            style = t.typography.label, color = t.colors.accent)
                        val location = if (source.id == ReadingExplanationEngine.SELECTION_SOURCE_ID) {
                            listOfNotNull(
                                stringResource(R.string.reader_evidence_selection),
                                anchor.chapterIndex.takeIf { it >= 0 }?.let {
                                    stringResource(R.string.reader_evidence_chapter, it + 1)
                                },
                                anchor.paragraphIndex.takeIf { it >= 0 }?.let {
                                    stringResource(R.string.reader_evidence_paragraph, it + 1)
                                }
                            ).joinToString(" · ")
                        } else source.location.removePrefix(source.version + " · ")
                        val details = listOf(source.author, source.version, location)
                            .filter(String::isNotBlank).distinct().joinToString(" · ")
                        if (details.isNotEmpty()) Text(details, style = t.typography.caption, color = t.colors.inkSoft)
                    }
                    SelectionContainer {
                        Text(citation.quote, style = t.typography.body, color = t.colors.ink)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { open = false }) {
                Text(stringResource(R.string.reader_explain_close), color = t.colors.accent)
            }
        }
    )
}
