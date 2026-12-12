package com.linguareader.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.linguareader.shared.app.PreferencesStore
import com.linguareader.shared.data.Book
import com.linguareader.shared.data.ReaderFont
import com.linguareader.shared.data.ReaderPreferences
import com.linguareader.shared.data.ReaderTheme
import com.linguareader.shared.tts.TtsPlaybackState
import org.json.JSONObject
import kotlin.math.roundToInt

internal enum class DesktopReaderDialog(val title: String) {
    CONTENTS("目录"), PAGE("跳页"), TYPOGRAPHY("排版")
}

internal fun desktopReaderFragmentScript(fragment: String): String =
    if (fragment.isEmpty()) "window.lrScrollToLocus?.(-1, 0, 'chapter-start', 'jump');"
    else "window.lrScrollToFragment?.(${JSONObject.quote(fragment.removePrefix("#"))});"

internal fun loadDesktopReaderPreferences(store: PreferencesStore): ReaderPreferences {
    val value = runCatching { JSONObject(store.getString("typography").orEmpty()) }.getOrNull()
        ?: return ReaderPreferences()
    return ReaderPreferences(
        fontPercent = value.optInt("fontPercent", 100).coerceIn(70, 200),
        lineHeight = (value.optDouble("lineHeight", 1.65).takeIf { it.isFinite() } ?: 1.65)
            .toFloat().coerceIn(1.2f, 2.4f),
        theme = ReaderTheme.entries.firstOrNull { it.name == value.optString("theme") } ?: ReaderTheme.PAPER,
        fontFamily = ReaderFont.entries.firstOrNull { it.name == value.optString("fontFamily") } ?: ReaderFont.SERIF
    )
}

internal fun saveDesktopReaderPreferences(store: PreferencesStore, value: ReaderPreferences) {
    store.putString("typography", JSONObject()
        .put("fontPercent", value.fontPercent)
        .put("lineHeight", value.lineHeight.toDouble())
        .put("theme", value.theme.name)
        .put("fontFamily", value.fontFamily.name)
        .toString())
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DesktopReaderToolbar(
    documentReady: Boolean,
    canJump: Boolean,
    exiting: Boolean,
    playback: TtsPlaybackState?,
    canChooseStart: Boolean,
    canResume: Boolean,
    choosingStart: Boolean,
    canBackToSpeaking: Boolean,
    onDialog: (DesktopReaderDialog) -> Unit,
    onExplain: () -> Unit,
    onChoose: () -> Unit,
    onPauseResume: () -> Unit,
    onStop: () -> Unit,
    onBackToSpeaking: () -> Unit
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { onDialog(DesktopReaderDialog.CONTENTS) }, enabled = !exiting) { Text("目录") }
        TextButton(onClick = { onDialog(DesktopReaderDialog.PAGE) }, enabled = documentReady && canJump) { Text("跳页") }
        TextButton(onClick = { onDialog(DesktopReaderDialog.TYPOGRAPHY) }, enabled = !exiting) { Text("排版") }
        TextButton(onClick = onExplain, enabled = documentReady && !choosingStart) { Text("解释选段") }
        TextButton(onClick = onChoose, enabled = documentReady && (canChooseStart || choosingStart)) {
            Text(if (choosingStart) "取消选句" else "选句朗读")
        }
        if (playback != null) {
            TextButton(onClick = onPauseResume, enabled = !exiting && (canResume || playback.isPlaying)) {
                Text(if (playback.isPlaying) "暂停朗读" else "继续朗读")
            }
            TextButton(onClick = onStop, enabled = !exiting) { Text("停止朗读") }
            TextButton(onClick = onBackToSpeaking, enabled = !exiting && canBackToSpeaking &&
                playback.highlightBlockIndex >= 0) { Text("回到朗读处") }
        }
    }
    if (choosingStart) Text("点击正文中要开始朗读的句子。", style = MaterialTheme.typography.labelMedium)
}

@Composable
internal fun DesktopReaderControls(
    dialog: DesktopReaderDialog,
    book: Book,
    chapterIndex: Int,
    pageIndex: Int,
    pageCount: Int,
    preferences: ReaderPreferences,
    onDismiss: () -> Unit,
    onNavigate: (Int, String?) -> Unit,
    onPage: (Int) -> Unit,
    onPreferences: (ReaderPreferences) -> Unit
) {
    var pageInput by remember(dialog, chapterIndex) { mutableStateOf((pageIndex + 1).toString()) }
    val page = pageInput.toIntOrNull()?.takeIf { it in 1..pageCount }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(dialog.title) },
        text = {
            when (dialog) {
                DesktopReaderDialog.CONTENTS -> Column(
                    Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())
                ) {
                    book.chapters.forEachIndexed { index, chapter ->
                        TextButton(onClick = { onNavigate(index, "") }) {
                            Text(chapter.title, color = if (index == chapterIndex) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurface)
                        }
                        chapter.sections.forEach { section ->
                            TextButton(onClick = { onNavigate(index, section.fragment) }) { Text("   ${section.title}") }
                        }
                    }
                }
                DesktopReaderDialog.PAGE -> OutlinedTextField(
                    value = pageInput,
                    onValueChange = { pageInput = it.filter(Char::isDigit).take(9) },
                    label = { Text("页码（1–$pageCount）") },
                    isError = pageInput.isNotEmpty() && page == null,
                    singleLine = true
                )
                DesktopReaderDialog.TYPOGRAPHY -> DesktopTypography(preferences, onPreferences)
            }
        },
        confirmButton = {
            if (dialog == DesktopReaderDialog.PAGE) {
                TextButton(onClick = { page?.let { onPage(it - 1) } }, enabled = page != null) { Text("前往") }
            } else {
                TextButton(onClick = onDismiss) { Text("完成") }
            }
        },
        dismissButton = if (dialog == DesktopReaderDialog.PAGE) {
            { TextButton(onClick = onDismiss) { Text("取消") } }
        } else null
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DesktopTypography(value: ReaderPreferences, onChange: (ReaderPreferences) -> Unit) {
    Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("字号 ${value.fontPercent}%", Modifier.weight(1f))
            TextButton(onClick = { onChange(value.copy(fontPercent = (value.fontPercent - 10).coerceAtLeast(70))) },
                enabled = value.fontPercent > 70) { Text("减小") }
            TextButton(onClick = { onChange(value.copy(fontPercent = (value.fontPercent + 10).coerceAtMost(200))) },
                enabled = value.fontPercent < 200) { Text("增大") }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val linePercent = (value.lineHeight * 100).roundToInt()
            Text("行距 $linePercent%", Modifier.weight(1f))
            TextButton(onClick = { onChange(value.copy(lineHeight = (linePercent - 5).coerceAtLeast(120) / 100f)) },
                enabled = linePercent > 120) { Text("减小") }
            TextButton(onClick = { onChange(value.copy(lineHeight = (linePercent + 5).coerceAtMost(240) / 100f)) },
                enabled = linePercent < 240) { Text("增大") }
        }
        Text("字体")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ReaderFont.entries.forEach { font ->
                val label = when (font) {
                    ReaderFont.SERIF -> "衬线"
                    ReaderFont.SANS -> "无衬线"
                    ReaderFont.MONO -> "等宽"
                    ReaderFont.CONDENSED -> "紧凑"
                    ReaderFont.CURSIVE -> "手写"
                }
                FilterChip(value.fontFamily == font, { onChange(value.copy(fontFamily = font)) }, { Text(label) })
            }
        }
        Text("主题")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ReaderTheme.entries.forEach { theme ->
                val label = when (theme) {
                    ReaderTheme.PAPER -> "纸色"
                    ReaderTheme.WHITE -> "亮白"
                    ReaderTheme.SEPIA -> "暖棕"
                    ReaderTheme.GREEN -> "浅绿"
                    ReaderTheme.MORANDI -> "莫兰迪"
                    ReaderTheme.DARK -> "深色"
                    ReaderTheme.AMOLED -> "纯黑"
                    ReaderTheme.LANTERN_DAY -> "灯笼 · 日"
                    ReaderTheme.LANTERN_NIGHT -> "灯笼 · 夜"
                }
                FilterChip(value.theme == theme, { onChange(value.copy(theme = theme)) }, { Text(label) })
            }
        }
    }
}
