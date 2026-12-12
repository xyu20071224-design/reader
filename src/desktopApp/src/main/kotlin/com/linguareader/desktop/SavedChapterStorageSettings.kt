package com.linguareader.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.linguareader.shared.data.formatStorageBytes
import kotlinx.coroutines.delay
import java.io.IOException

private const val MiB = 1024L * 1024

@Composable
internal fun SavedChapterStorageSettings(downloads: DesktopChapterDownloads) {
    var storage by remember(downloads) { mutableStateOf<ChapterStorage?>(null) }
    var unreadable by remember(downloads) { mutableStateOf(false) }
    var limit by remember(downloads) { mutableStateOf("") }
    val saveError by downloads.storageError.collectAsState()
    LaunchedEffect(downloads) {
        while (true) {
            try {
                val current = downloads.storage()
                if (storage == null) limit = current.limitBytes?.let { (it / MiB).toString() }.orEmpty()
                storage = current
                unreadable = false
            } catch (_: IOException) {
                unreadable = true
            }
            delay(2000)
        }
    }

    val limitInBytes = limit.trim().toLongOrNull()?.takeIf { it in 1..Long.MAX_VALUE / MiB }?.times(MiB)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("离线章节音频", style = MaterialTheme.typography.titleMedium)
        storage?.let { usage ->
            Text("总占用 ${formatStorageBytes(usage.usedBytes)} · 上限 ${usage.limitBytes?.let(::formatStorageBytes) ?: "不限"}")
            Text("已保存 ${formatStorageBytes(usage.savedBytes)} · 未完成 ${formatStorageBytes(usage.unfinishedBytes)} · 临时文件 ${formatStorageBytes(usage.temporaryBytes)}")
            Text("音频所在磁盘可用 ${formatStorageBytes(usage.availableBytes)}")
            if (usage.limitBytes?.let { usage.usedBytes > it } == true) {
                Text("当前用量超过上限。提高上限或删除离线音频后可续传。")
            }
        }
        if (unreadable) Text("无法读取离线音频的存储信息。", color = MaterialTheme.colorScheme.error)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                limit,
                { limit = it },
                modifier = Modifier.weight(1f),
                label = { Text("容量上限（MiB，留空不限）") },
                singleLine = true,
                isError = limit.isNotBlank() && limitInBytes == null
            )
            OutlinedButton(
                enabled = storage != null && (limit.isBlank() || limitInBytes != null) &&
                    storage?.limitBytes != limitInBytes,
                onClick = { downloads.setStorageLimit(limitInBytes) }
            ) { Text("保存上限") }
        }
        saveError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}
