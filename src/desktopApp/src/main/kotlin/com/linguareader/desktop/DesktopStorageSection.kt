package com.linguareader.desktop

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import com.linguareader.shared.data.StorageReport
import com.linguareader.shared.data.formatStorageBytes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun DesktopStorageSection(storage: DesktopStorage) {
    val scope = rememberCoroutineScope()
    var report by remember(storage) { mutableStateOf<StorageReport?>(null) }
    var busy by remember(storage) { mutableStateOf(false) }
    var confirm by remember(storage) { mutableStateOf(false) }
    var status by remember(storage) { mutableStateOf("") }
    suspend fun refresh(clean: StorageReport? = null) {
        busy = true
        status = ""
        try {
            if (clean != null) status = "已释放 " + formatStorageBytes(storage.clean(clean))
            report = storage.scan()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            status = "存储操作未完成：" + failure.localizedMessage
            report = null
        } finally {
            busy = false
        }
    }
    LaunchedEffect(storage) { refresh() }
    report?.let { result ->
        Text("已统计 " + formatStorageBytes(result.totalBytes))
        for (usage in result.usages) {
            val label = when (usage.storeId) {
                "books" -> "书籍与进度"
                "vocabulary" -> "生词本"
                "packs" -> "资源包"
                "desktop_saved_tts" -> "离线听书"
                "translation" -> "译本与术语表"
                "ai/reading-explanations" -> "阅读解释与资料"
                "character_voices" -> "角色音色"
                else -> usage.storeId
            }
            Text(label + "  " + formatStorageBytes(usage.bytes))
        }
        if (result.orphans.isNotEmpty()) {
            OutlinedButton(enabled = !busy, onClick = { confirm = true }) {
                Text("查看可清理项目（" + formatStorageBytes(result.orphanBytes) + "）")
            }
        }
        if (confirm) AlertDialog(onDismissRequest = { confirm = false },
            title = { Text("清理孤立文件？") },
            text = { Text("共 " + result.orphans.size + " 项，预计释放 " + formatStorageBytes(result.orphanBytes) +
                "\n" + result.orphans.take(5).joinToString("\n") { it.path.name }) },
            confirmButton = { TextButton(onClick = { confirm = false; scope.launch { refresh(result) } }) { Text("清理") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } })
    }
    OutlinedButton(enabled = !busy, onClick = { scope.launch { refresh() } }) { Text(if (busy) "扫描中…" else "重新扫描") }
    if (status.isNotBlank()) Text(status)
}
