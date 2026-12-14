package com.linguareader.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.linguareader.app.components.LinguaSheet
import com.linguareader.app.components.LinguaTextButton
import com.linguareader.app.components.SheetDivider
import com.linguareader.app.components.TextButtonTone
import com.linguareader.app.data.Book
import com.linguareader.app.data.formatStorageBytes
import com.linguareader.app.skin.LocalDesignTokens
import com.linguareader.app.tts.OfflineChapterAudio
import com.linguareader.app.tts.OfflineChapterItem
import com.linguareader.app.tts.OfflineChapterStatus

@Composable
internal fun offlineChapterStatusText(item: OfflineChapterItem): String {
    val label = when (item.status) {
        OfflineChapterStatus.QUEUED -> stringResource(R.string.offline_chapter_queued)
        OfflineChapterStatus.RUNNING -> stringResource(R.string.offline_chapter_running)
        OfflineChapterStatus.PARTIAL -> stringResource(R.string.offline_chapter_partial)
        OfflineChapterStatus.READY -> stringResource(R.string.offline_chapter_ready)
        OfflineChapterStatus.FAILED -> stringResource(R.string.offline_chapter_failed)
    }
    val details = mutableListOf(label)
    if (item.status != OfflineChapterStatus.READY && item.total > 0) {
        details += stringResource(R.string.offline_chapter_progress, item.done, item.total)
    }
    if (item.status == OfflineChapterStatus.READY && item.bytes > 0) details += formatStorageBytes(item.bytes)
    if (item.canPlay && item.status != OfflineChapterStatus.READY) {
        details += stringResource(R.string.offline_chapter_saved_version)
    }
    return details.joinToString(" · ")
}

/** 离线章节汇总计数。ready 与 status 允许重叠：已有可播放版本的失败/排队项仍算可播。 */
internal data class OfflineChapterCounts(val ready: Int, val active: Int, val failed: Int, val partial: Int)

internal fun offlineChapterCounts(items: List<OfflineChapterItem>): OfflineChapterCounts = OfflineChapterCounts(
    ready = items.count { it.canPlay || it.status == OfflineChapterStatus.READY },
    active = items.count { it.status == OfflineChapterStatus.QUEUED || it.status == OfflineChapterStatus.RUNNING },
    failed = items.count { it.status == OfflineChapterStatus.FAILED },
    partial = items.count { it.status == OfflineChapterStatus.PARTIAL && !it.canPlay }
)

/** 选章面板只在有进行中/失败/待继续时补一行摘要；仅已可播放不重复提示。 */
internal fun offlineChapterNeedsAttention(counts: OfflineChapterCounts): Boolean =
    counts.active + counts.failed + counts.partial > 0

/** 资源页/选章面板的离线状态摘要；无任何条目时返回 null（调用方据此不渲染）。 */
@Composable
internal fun offlineChapterSummaryText(counts: OfflineChapterCounts): String? {
    val parts = mutableListOf<String>()
    if (counts.ready > 0) parts += stringResource(R.string.offline_chapter_summary_ready, counts.ready)
    if (counts.active > 0) parts += stringResource(R.string.offline_chapter_summary_active, counts.active)
    if (counts.failed > 0) parts += stringResource(R.string.offline_chapter_summary_failed, counts.failed)
    if (counts.partial > 0) parts += stringResource(R.string.offline_chapter_summary_partial, counts.partial)
    return if (parts.isEmpty()) null else parts.joinToString(" · ")
}

/** 资源页常驻的离线章节摘要卡：让关闭选章面板后的进行中/失败状态仍然可见。 */
@Composable
internal fun OfflineChapterSummary(items: List<OfflineChapterItem>, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val counts = offlineChapterCounts(items)
    val summary = offlineChapterSummaryText(counts) ?: return
    val t = LocalDesignTokens.current
    Surface(
        modifier = modifier.fillMaxWidth().testTag("offline-chapter-summary"),
        color = t.colors.paperDeep,
        contentColor = t.colors.ink,
        shape = t.cardShape
    ) {
        Column(Modifier.padding(t.spacing.m), verticalArrangement = Arrangement.spacedBy(t.spacing.s)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.spacing.s)) {
                Icon(Icons.Default.Headphones, null, tint = t.colors.accent, modifier = Modifier.size(t.iconSize))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.offline_chapter_library), style = t.typography.body,
                        fontWeight = FontWeight.Bold, color = t.colors.ink)
                    Text(summary, style = t.typography.caption,
                        color = if (counts.failed > 0) t.colors.danger else t.colors.inkSoft)
                }
            }
            LinguaTextButton(stringResource(R.string.offline_chapter_summary_open), onClick = onOpen,
                modifier = Modifier.align(Alignment.End).testTag("offline-chapter-summary-open"))
        }
    }
}

private val OfflineChapterItem.busy: Boolean
    get() = status == OfflineChapterStatus.QUEUED || status == OfflineChapterStatus.RUNNING

@Composable
internal fun OfflineChapterAudioSheet(
    book: Book,
    onDismiss: () -> Unit,
    onPlay: ((Int) -> Unit)? = null,
    manageOnly: Boolean = false,
    currentChapter: Int = 0
) {
    val audio = OfflineChapterAudio.get(LocalContext.current)
    val entries by audio.items.collectAsStateWithLifecycle()
    val chapters = remember(book.id, entries) { entries.filter { it.bookId == book.id }.associateBy { it.chapterIndex } }
    val canGenerate = remember(audio) { audio.canGenerate() }
    var selected by rememberSaveable(book.id) { mutableStateOf(intArrayOf()) }
    var deleting by rememberSaveable(book.id) { mutableStateOf<Int?>(null) }
    val selectable = selected.filter { chapters[it]?.let { entry -> entry.busy || entry.canPlay } != true }
    val managed = if (manageOnly) chapters.keys.filter { it in book.chapters.indices }.sorted() else null
    val count = managed?.size ?: book.chapters.size
    val chapterListState = rememberLazyListState(
        initialFirstVisibleItemIndex = if (manageOnly) 0 else currentChapter.coerceIn(0, (count - 1).coerceAtLeast(0))
    )
    val t = LocalDesignTokens.current
    LaunchedEffect(audio, book.id) { audio.refresh() }

    LinguaSheet(
        title = if (manageOnly) book.title else stringResource(R.string.offline_chapter_select),
        onDismiss = onDismiss,
        contentArrangement = Arrangement.Top
    ) {
        if (!canGenerate && !manageOnly) {
            Text(stringResource(R.string.offline_chapter_setup), style = t.typography.caption,
                color = t.colors.inkSoft, modifier = Modifier.padding(bottom = t.spacing.s))
        }
        if (count == 0) Text(stringResource(R.string.offline_chapter_empty), style = t.typography.body)
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).testTag("tts-cache-dialog"), state = chapterListState) {
            items(count, key = { managed?.get(it) ?: it }) { row ->
                val index = managed?.get(row) ?: row
                val item = chapters[index]
                val title = book.chapters[index].title
                val canSelect = !manageOnly && canGenerate && item?.busy != true && item?.canPlay != true
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    val picked = index in selectable
                    val toggle = if (canSelect) Modifier.toggleable(value = picked, role = Role.Checkbox) {
                        selected = if (it) selected + index else selected.filterNot { it == index }.toIntArray()
                    } else Modifier
                    Row(
                        Modifier.weight(1f).testTag("tts-cache-chapter-$index").then(toggle)
                            .defaultMinSize(minHeight = t.controlHeight).padding(vertical = t.spacing.xs),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (canSelect) Checkbox(checked = picked, onCheckedChange = null,
                            modifier = Modifier.padding(end = t.spacing.s))
                        Column {
                            Text(stringResource(R.string.offline_chapter_number_title, index + 1, title),
                                style = t.typography.body, color = t.colors.ink)
                            if (item != null) {
                                Text(offlineChapterStatusText(item), modifier = Modifier.testTag("tts-cache-status-$index"),
                                    style = t.typography.caption, color = t.colors.inkSoft)
                                if (item.status == OfflineChapterStatus.FAILED && !item.error.isNullOrBlank()) {
                                    Text(item.error.orEmpty(), style = t.typography.caption, color = t.colors.danger)
                                }
                            }
                        }
                    }
                    if (item?.canPlay == true && onPlay != null) {
                        OfflineChapterPlayButton(index, title) { onPlay(index) }
                    }
                    if (item != null) {
                        var expanded by remember(index) { mutableStateOf(false) }
                        Box {
                            IconButton(onClick = { expanded = true }, modifier = Modifier.testTag("tts-cache-actions-$index")) {
                                Icon(Icons.Filled.MoreVert, stringResource(R.string.offline_chapter_actions, title))
                            }
                            DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                                if (item.busy) {
                                    ChapterMenuAction(R.string.offline_chapter_cancel, "tts-cache-cancel-$index") {
                                        expanded = false
                                        audio.cancel(book.id, index)
                                    }
                                } else {
                                    if (item.status != OfflineChapterStatus.READY && canGenerate) {
                                        ChapterMenuAction(R.string.offline_chapter_retry, "tts-cache-retry-$index") {
                                            expanded = false
                                            audio.enqueue(book, listOf(index))
                                        }
                                    }
                                    if ((item.canPlay || item.total > 0) && canGenerate) {
                                        ChapterMenuAction(R.string.offline_chapter_rebuild, "tts-cache-rebuild-$index") {
                                            expanded = false
                                            audio.enqueue(book, listOf(index), rebuild = true)
                                        }
                                    }
                                    ChapterMenuAction(R.string.offline_chapter_delete, "tts-cache-delete-$index") {
                                        expanded = false
                                        deleting = index
                                    }
                                }
                            }
                        }
                    }
                }
                SheetDivider()
            }
        }
        if (!manageOnly && canGenerate) {
            LinguaTextButton(
                stringResource(R.string.offline_chapter_confirm, selectable.size),
                onClick = {
                    if (selectable.isNotEmpty()) audio.enqueue(book, selectable.sorted())
                    selected = intArrayOf()
                },
                enabled = selectable.isNotEmpty(), modifier = Modifier.align(Alignment.End).testTag("tts-cache-start")
            )
        }
    }

    deleting?.let { index ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.offline_chapter_delete)) },
            text = { Text(stringResource(R.string.offline_chapter_delete_prompt, book.chapters[index].title)) },
            confirmButton = {
                LinguaTextButton(stringResource(R.string.offline_chapter_delete), onClick = {
                    deleting = null
                    audio.remove(book.id, index)
                }, modifier = Modifier.testTag("tts-cache-delete-confirm"), tone = TextButtonTone.DANGER)
            },
            dismissButton = { LinguaTextButton(stringResource(R.string.common_cancel), onClick = { deleting = null }) }
        )
    }
}

@Composable
private fun ChapterMenuAction(label: Int, tag: String, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = onClick, modifier = Modifier.testTag(tag))
}

@Composable
internal fun OfflineChapterPlayButton(index: Int, chapterTitle: String, onClick: () -> Unit) {
    IconButton(onClick, Modifier.testTag("tts-cache-play-$index")) {
        Icon(Icons.Filled.PlayArrow, stringResource(R.string.offline_chapter_play_named, chapterTitle))
    }
}

@Composable
internal fun OfflineAudioLibrarySheet(books: List<Book>, onDismiss: () -> Unit) {
    val audio = OfflineChapterAudio.get(LocalContext.current)
    val items by audio.items.collectAsStateWithLifecycle()
    val t = LocalDesignTokens.current
    var bookId by rememberSaveable { mutableStateOf<String?>(null) }
    val activeBook = books.firstOrNull { it.id == bookId }
    val bookListState = rememberLazyListState()
    LaunchedEffect(audio, books) { audio.refresh() }
    if (activeBook != null) {
        OfflineChapterAudioSheet(activeBook, onDismiss = { bookId = null }, manageOnly = true)
        return
    }
    val byBook = remember(items) { items.groupBy { it.bookId } }
    val withCache = books.filter { byBook.containsKey(it.id) }
    LinguaSheet(onDismiss, stringResource(R.string.offline_chapter_library), contentArrangement = Arrangement.Top) {
        if (withCache.isEmpty()) Text(stringResource(R.string.offline_chapter_empty), style = t.typography.body)
        LazyColumn(state = bookListState) {
            items(withCache, key = { it.id }) { book ->
                val chapters = byBook.getValue(book.id)
                Column(Modifier.fillMaxWidth().clickable { bookId = book.id }
                    .defaultMinSize(minHeight = t.controlHeight).padding(vertical = t.spacing.s)) {
                    Text(book.title, style = t.typography.body)
                    Text(stringResource(R.string.offline_chapter_storage_summary, chapters.size,
                        formatStorageBytes(chapters.sumOf { it.bytes })), style = t.typography.caption, color = t.colors.inkSoft)
                }
                SheetDivider()
            }
        }
    }
}
