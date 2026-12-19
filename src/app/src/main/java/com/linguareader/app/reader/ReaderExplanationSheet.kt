package com.linguareader.app.reader

import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import com.linguareader.shared.ai.ReadingExplanationCitation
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

/**
 * Reading-time explanation sheet. Configuration lives in the pre-book setup dialog;
 * this sheet only exposes the explanation itself and the detail-level choice.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderExplanationSheet(
    state: ReaderExplanationUiState,
    onDismiss: () -> Unit,
    onPreferencesChange: (ReaderExplanationPreferences) -> Unit = {},
    onToggleSource: (String) -> Unit = {},
    onDeleteSource: (String) -> Unit = {},
    onAddSource: (ReaderExplanationMaterialDraft) -> Unit = {},
    onImportDocument: (Uri) -> Unit = {},
    onGenerate: (Boolean) -> Unit = {},
    onFollowUp: (String, Boolean) -> Unit = { _, _ -> },
    onOpenHistory: (String) -> Unit = {},
    onLocateOriginal: (ReadingExplanationAnchor) -> Unit = {},
    providerSelector: @Composable () -> Unit = {},
    providerSummary: @Composable () -> Unit = {},
    onRetry: () -> Unit = {}
) {
    val t = LocalDesignTokens.current
    var detail by remember(state.anchor, state.result) { mutableStateOf(state.preferences.detail) }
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
            SelectionContainer {
                Text(state.result?.anchor?.originalText ?: state.anchor.originalText,
                    style = t.typography.body, color = t.colors.ink)
            }
            DetailChoices(detail, enabled = true) { next ->
                detail = next
                onPreferencesChange(state.preferences.copy(detail = next))
            }
            if (state.loading) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            state.error?.let { Text(it, style = t.typography.body, color = t.colors.danger) }
            val result = state.result
            if (result != null) {
                if (!result.generatedByAi && state.status != null) {
                    Text(state.status!!, style = t.typography.caption, color = t.colors.inkSoft)
                }
                result.items.forEach { item ->
                    ExplanationItemCard(item, detail, result.sources.ifEmpty { state.sources })
                }
                // AI history can contain source warnings or a result with every citation rejected.
                result.gaps.forEach { Text("• $it", style = t.typography.body, color = t.colors.inkSoft) }
                if (!result.generatedByAi || result.items.isEmpty()) {
                    TextButton(onClick = onRetry, enabled = !state.loading) {
                        Text(stringResource(R.string.reader_explain_retry))
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailChoices(value: String, enabled: Boolean = true, onChange: (String) -> Unit) {
    val t = LocalDesignTokens.current
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(t.spacing.s)) {
        listOf(
            "short" to stringResource(R.string.reader_explain_short),
            "medium" to stringResource(R.string.reader_explain_medium),
            "detailed" to stringResource(R.string.reader_explain_detailed)
        ).forEach { (key, label) ->
            FilterChip(selected = value == key, enabled = enabled, onClick = { onChange(key) },
                label = { Text(label) })
        }
    }
}

@Composable
private fun ExplanationItemCard(
    item: ReadingExplanationItem,
    detail: String,
    sources: List<ReadingExplanationSource>
) {
    val t = LocalDesignTokens.current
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
        SelectionContainer {
            Text(when (detail) {
                "short" -> item.short
                "detailed" -> item.detailed
                else -> item.medium
            }, style = t.typography.body, color = t.colors.ink)
        }
        if (item.uncertainty.isNotBlank()) {
            Text(item.uncertainty, style = t.typography.caption, color = t.colors.inkSoft)
        }
        if (detail != "short") {
            item.citations.forEach { citation ->
                val source = sources.firstOrNull { it.id == citation.sourceId }
                if (source != null) {
                    Text(stringResource(R.string.reader_explain_source_label, source.title),
                        style = t.typography.caption, color = t.colors.inkSoft)
                }
                SelectionContainer {
                    Text(citation.quote, style = t.typography.caption, color = t.colors.inkSoft)
                }
            }
        }
        HorizontalDivider(color = t.colors.outline)
    }
}
