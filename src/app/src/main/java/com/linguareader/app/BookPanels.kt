package com.linguareader.app

import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import com.linguareader.app.components.LinguaSheet
import com.linguareader.app.components.SheetDivider
import com.linguareader.app.data.Book
import com.linguareader.app.packs.OfflineChapterCoverage
import com.linguareader.app.skin.LocalDesignTokens
import com.linguareader.app.tts.OfflineChapterItem

@Composable
internal fun BookPanelHeader(label: String, onClose: () -> Unit, icon: ImageVector? = null) {
    val t = LocalDesignTokens.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        icon?.let { Icon(it, null, tint = t.colors.accent, modifier = Modifier.size(t.iconSize).padding(end = t.spacing.xs)) }
        Text(label, style = t.typography.caption, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, color = t.colors.accent, modifier = Modifier.weight(1f))
        IconButton(onClose) {
            Box(Modifier.size(t.iconSize + t.spacing.s).background(t.colors.paperDeep, t.pillShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Close, stringResource(R.string.pack_close), tint = t.colors.inkSoft, modifier = Modifier.size(t.iconSize))
            }
        }
    }
}

@Composable
internal fun BookActionCard(icon: ImageVector, title: Int, body: Int, action: Int,
    highlighted: Boolean, onClick: () -> Unit, notice: Int? = null) {
    val t = LocalDesignTokens.current
    Surface(Modifier.fillMaxWidth().clickable(onClick = onClick), shape = t.cardShape,
        contentColor = t.colors.ink,
        color = if (highlighted) t.colors.paperDeep else t.colors.paper,
        border = BorderStroke(t.hairline, t.colors.outline)) {
        Row(Modifier.padding(t.spacing.m), horizontalArrangement = Arrangement.spacedBy(t.spacing.s)) {
            Icon(icon, null, tint = t.colors.accent, modifier = Modifier.size(t.iconSize))
            Column(verticalArrangement = Arrangement.spacedBy(t.spacing.s)) {
                Text(stringResource(title), style = t.typography.body, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                Text(stringResource(body), style = t.typography.caption, color = t.colors.inkSoft)
                notice?.let { Text(stringResource(it), style = t.typography.label, color = t.colors.accent) }
                Text(stringResource(action) + "  ›", style = t.typography.caption, color = t.colors.accent, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun BookIdentity(book: Book) {
    val t = LocalDesignTokens.current
    Text(book.title, style = t.typography.display.copy(fontFamily = FontFamily.Serif, fontWeight = androidx.compose.ui.text.font.FontWeight.Normal))
    Text(listOf(book.author.takeIf { it.isNotBlank() }, stringResource(R.string.ui_book_chapters, book.chapters.size)).filterNotNull().joinToString(" · "),
        style = t.typography.caption, color = t.colors.inkSoft)
}

@Composable
internal fun BookAudioStatus(recordings: Int, chapterPicker: Boolean = false) {
    val t = LocalDesignTokens.current
    val system = com.linguareader.app.tts.CloudTtsSettings.load(androidx.compose.ui.platform.LocalContext.current).mode == com.linguareader.app.tts.TtsEngineMode.SYSTEM
    Surface(color = t.colors.paperDeep, contentColor = t.colors.ink, shape = t.cardShape, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(t.spacing.m), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.spacing.s)) {
            Icon(Icons.Default.GraphicEq, null, tint = t.colors.accent)
            Column {
                Text(stringResource(if (recordings > 0) R.string.ui_book_audio_ready else if (system) R.string.ui_book_system else R.string.ui_book_current_engine), style = t.typography.body, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                Text(if (recordings > 0) stringResource(R.string.ui_book_audio_count, recordings) else stringResource(if (chapterPicker) R.string.ui_book_no_audio else if (system) R.string.ui_book_system_body else R.string.ui_book_current_engine_body), style = t.typography.caption, color = t.colors.inkSoft)
            }
        }
    }
}

@Composable
internal fun BookAudioHome(book: Book, recordings: Int, onChapters: () -> Unit, onPacks: () -> Unit, onDismiss: () -> Unit) {
    val t = LocalDesignTokens.current
    LinguaSheet(onDismiss, contentArrangement = Arrangement.Top) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(t.spacing.m)) {
            BookPanelHeader(stringResource(R.string.ui_book_audio), onDismiss, Icons.Default.Headphones)
            BookIdentity(book)
            BookAudioStatus(recordings)
            Button(onChapters, modifier = Modifier.fillMaxWidth().heightIn(min = t.controlHeight), shape = t.pillShape,
                colors = ButtonDefaults.buttonColors(containerColor = t.colors.accent, contentColor = t.colors.onAccent)) {
                Icon(Icons.Default.PlaylistPlay, null)
                Spacer(Modifier.width(t.spacing.s))
                Text(stringResource(R.string.ui_book_select))
            }
            SheetDivider()
            Row(Modifier.fillMaxWidth().clickable(onClick = onPacks).padding(vertical = t.spacing.s), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.FolderOpen, null, tint = t.colors.accent)
                Column(Modifier.weight(1f).padding(horizontal = t.spacing.s)) {
                    Text(stringResource(R.string.ui_book_audio_pack), style = t.typography.body, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                    Text(stringResource(R.string.ui_book_audio_pack_body), style = t.typography.caption, color = t.colors.inkSoft)
                }
                Icon(Icons.Default.ChevronRight, null, tint = t.colors.inkSoft)
            }
        }
    }
}

@Composable
internal fun BookAudioChapters(book: Book, coverage: Map<Int, OfflineChapterCoverage>?, cached: Set<Int>, loading: Boolean,
    failed: Boolean, retry: () -> Unit, onCache: () -> Unit, onPlay: (Int) -> Unit, onClose: () -> Unit,
    entries: List<OfflineChapterItem> = emptyList()) {
    val t = LocalDesignTokens.current
    LinguaSheet(onClose, contentArrangement = Arrangement.spacedBy(t.spacing.s)) {
        BookPanelHeader(stringResource(R.string.ui_book_select), onClose)
        BookIdentity(book)
        BookAudioStatus((cached + coverage.orEmpty().filterValues { it.complete }.keys).size, true)
        val counts = offlineChapterCounts(entries)
        val offlineSummary = if (offlineChapterNeedsAttention(counts)) offlineChapterSummaryText(counts) else null
        if (offlineSummary != null) {
            Text(offlineSummary, modifier = Modifier.testTag("book-audio-offline-summary"),
                style = t.typography.caption, color = if (counts.failed > 0) t.colors.danger else t.colors.inkSoft)
        }
        if (loading) Text(stringResource(R.string.pack_reading_coverage), style = t.typography.caption)
        if (failed) TextButton(retry) { Text(stringResource(R.string.pack_retry_read)) }
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
            itemsIndexed(book.chapters) { index, chapter ->
                Row(Modifier.fillMaxWidth().padding(vertical = t.spacing.s), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.spacing.s)) {
                    Text((index + 1).toString().padStart(2, '0'), style = t.typography.body.copy(fontFamily = FontFamily.Serif), color = t.colors.accent)
                    Column(Modifier.weight(1f)) {
                        Text(chapter.title, style = t.typography.body.copy(fontFamily = FontFamily.Serif))
                        if (index in cached) Text(stringResource(R.string.pack_complete_recording), style = t.typography.label, color = t.colors.inkSoft)
                        else coverage?.get(index)?.let { recording ->
                            Text(stringResource(if (recording.complete) R.string.pack_complete_recording else R.string.ui_book_partial), style = t.typography.label, color = t.colors.inkSoft)
                        }
                    }
                    Button({ onPlay(index) }, shape = t.pillShape, colors = ButtonDefaults.buttonColors(containerColor = t.colors.accent, contentColor = t.colors.onAccent)) {
                        Icon(Icons.Default.PlayArrow, null, Modifier.size(t.spacing.m))
                        Text(stringResource(R.string.ui_book_read))
                    }
                }
                SheetDivider()
            }
        }
        TextButton(onCache, Modifier.fillMaxWidth()) { Text(stringResource(R.string.offline_chapter_select)) }
    }
}
