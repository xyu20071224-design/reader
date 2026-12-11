package com.linguareader.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.linguareader.shared.data.Book
import com.linguareader.shared.data.formatStorageBytes

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SavedChaptersPanel(
    book: Book,
    items: Map<Int, SavedChapterItem>,
    downloads: DesktopChapterDownloads,
    cacheable: Boolean,
    play: (Int) -> Unit
) {
    var selected by remember(book.id, book.addedAt) { mutableStateOf(emptySet<Int>()) }
    val estimate by produceState<Long?>(null, listOf(downloads, book, selected, items, cacheable)) {
        value = null
        if (cacheable && selected.isNotEmpty()) value = downloads.estimate(book, selected)
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(enabled = cacheable && selected.isNotEmpty(), onClick = {
                    downloads.enqueue(book, selected)
                    selected = emptySet()
                }) { Text("下载选中章节（${selected.size}）") }
                Text("已占用 ${formatStorageBytes(items.values.sumOf { it.bytes })}")
            }
            estimate?.takeIf { it > 0 }?.let { Text("预计新增约 ${formatStorageBytes(it)}") }
            if (!cacheable) Text("下载与重建需要已启用的在线语音服务。")
            book.chapters.forEachIndexed { index, chapter ->
                val item = items[index]
                val busy = item?.status in setOf(SavedChapterStatus.RUNNING, SavedChapterStatus.QUEUED)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = index in selected,
                        enabled = cacheable && !busy && item?.status != SavedChapterStatus.READY,
                        onCheckedChange = { checked -> selected = if (checked) selected + index else selected - index }
                    )
                    Column(Modifier.weight(1f)) {
                        Text(chapter.title.ifBlank { "第 ${index + 1} 章" })
                        val status = when (item?.status) {
                            SavedChapterStatus.QUEUED -> "排队中"
                            SavedChapterStatus.RUNNING -> "生成中"
                            SavedChapterStatus.PARTIAL -> "未完成"
                            SavedChapterStatus.PAUSED_STORAGE -> "空间不足，已暂停"
                            SavedChapterStatus.READY -> "可离线播放"
                            SavedChapterStatus.FAILED -> "生成失败"
                            null -> "未下载"
                        }
                        val progress = if (item != null && item.total > 0) " · ${item.done}/${item.total} 段" else ""
                        Text(status + progress, style = MaterialTheme.typography.bodySmall)
                        item?.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    }
                    if (item != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (item.playable) OutlinedButton(onClick = { play(index) }) { Text("离线播放") }
                        if (busy) {
                            OutlinedButton(onClick = { downloads.cancel(item.key) }) { Text("取消") }
                        } else {
                            if (item.status != SavedChapterStatus.READY) {
                                OutlinedButton(enabled = cacheable, onClick = { downloads.enqueue(book, listOf(index)) }) {
                                    Text("续传")
                                }
                            }
                            OutlinedButton(enabled = cacheable, onClick = { downloads.enqueue(book, listOf(index), rebuild = true) }) {
                                Text("重建")
                            }
                        }
                        OutlinedButton(onClick = { downloads.delete(item.key) }) { Text("删除") }
                    }
                }
            }
        }
    }
}
