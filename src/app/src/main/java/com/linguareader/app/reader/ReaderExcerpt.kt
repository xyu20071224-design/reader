package com.linguareader.app.reader

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import com.linguareader.app.R
import com.linguareader.app.skin.LocalDesignTokens

/** Keep the exact text and highlights. Only offer expansion when this layout actually clips. */
@Composable
internal fun ReaderExcerpt(
    text: AnnotatedString,
    style: TextStyle,
    color: Color,
    lines: Int,
    expandLabel: String,
    selectable: Boolean = false
) {
    val t = LocalDesignTokens.current
    var expanded by remember(text.text) { mutableStateOf(false) }
    var clipped by remember(text, style, lines) { mutableStateOf(false) }
    var preview by remember(text, style, lines) { mutableStateOf<AnnotatedString?>(null) }
    val highlight = text.spanStyles.firstOrNull()
    val measurer = if (highlight != null) rememberTextMeasurer(cacheSize = 1) else null
    Column(Modifier.fillMaxWidth()) {
        val excerpt: @Composable () -> Unit = {
            Text(if (expanded) text else preview ?: text, style = style, color = color,
                maxLines = if (expanded) Int.MAX_VALUE else lines,
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { layout ->
                    if (!expanded) {
                        clipped = preview != null || layout.hasVisualOverflow
                        // Only measure the full passage if the normal preview hid the selected word.
                        if (preview == null && layout.hasVisualOverflow && highlight != null && measurer != null &&
                            highlight.end > layout.getLineEnd(layout.lineCount - 1, visibleEnd = true)) {
                            val input = layout.layoutInput
                            val full = measurer.measure(text, style = input.style,
                                constraints = Constraints(maxWidth = input.constraints.maxWidth))
                            val line = full.getLineForOffset(highlight.start)
                            val start = full.getLineStart((line - 1).coerceAtLeast(0))
                            preview = buildAnnotatedString {
                                append("…")
                                append(text.subSequence(start, text.length))
                            }
                        }
                    }
                })
        }
        if (selectable) SelectionContainer(content = excerpt) else excerpt()
        if (clipped || expanded) {
            val state = stringResource(if (expanded) R.string.settings_expanded else R.string.settings_collapsed)
            TextButton(onClick = { expanded = !expanded }, modifier = Modifier.semantics { stateDescription = state }) {
                Text(if (expanded) stringResource(R.string.reader_hide_text) else expandLabel,
                    color = t.colors.accent, style = t.typography.label)
            }
        }
    }
}
