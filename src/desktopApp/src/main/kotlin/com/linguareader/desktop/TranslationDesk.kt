package com.linguareader.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.linguareader.shared.ai.GlossaryEntry
import com.linguareader.shared.data.Book
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.swing.JFileChooser
import javax.swing.JOptionPane
import javax.swing.filechooser.FileNameExtensionFilter

@Composable
fun TranslationDesk(book: Book, service: DesktopTranslationService, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var job by remember(book.id) { mutableStateOf<Job?>(null) }
    var active by remember(book.id) { mutableStateOf<String?>(null) }
    var attached by remember(book.id) { mutableStateOf<String?>(null) }
    var coverage by remember(book.id) { mutableStateOf<DesktopTranslationService.Coverage?>(null) }
    var progress by remember(book.id) { mutableStateOf<DesktopTranslationService.Coverage?>(null) }
    var style by remember(book.id) { mutableStateOf("") }
    var mode by remember(book.id) { mutableStateOf(DesktopTranslationService.Mode.STANDARD) }
    var status by remember(book.id) { mutableStateOf("") }
    var error by remember(book.id) { mutableStateOf(false) }
    var glossary by remember(book.id) { mutableStateOf<List<GlossaryEntry>>(emptyList()) }
    var draft by remember(book.id) { mutableStateOf<GlossaryEntry?>(null) }
    var originalKey by remember(book.id) { mutableStateOf<String?>(null) }
    var confirmOnline by remember { mutableStateOf(false) }
    var reviewMethod by remember(book.id) { mutableStateOf<ReviewMethod?>(null) }
    val idle = active == null

    suspend fun refresh() {
        attached = service.attachedTitle(book)
        glossary = service.glossary(book).entries
        coverage = service.coverage(book)
    }

    fun task(label: String, action: suspend () -> String) {
        active = label
        error = false
        status = ""
        job = scope.launch {
            try {
                status = action()
                refresh()
            } catch (cancelled: CancellationException) {
                status = "已取消。已保存的批次可继续使用。"
                throw cancelled
            } catch (failure: Exception) {
                error = true
                status = failure.message ?: "操作失败"
            } finally {
                active = null
                progress = null
            }
        }
    }

    LaunchedEffect(book.id) { task("读取译本信息") { "" } }
    AlertDialog(
        onDismissRequest = { if (idle) onClose() },
        title = { Text("《${book.title}》译本") },
        text = {
            Column(
                Modifier.heightIn(max = 500.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(attached?.let { "已绑定：$it" } ?: "尚未绑定译本")
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(enabled = idle, onClick = {
                        val file = translationFiles(
                            "选择译本", FileNameExtensionFilter("电子书", "txt", "epub", "fb2", "docx", "pdf")
                        ).firstOrNull()
                        if (file != null) task("对齐译本") { service.attach(book, file); "译本已绑定" }
                    }) { Text("绑定译本") }
                    TextButton(enabled = idle && attached != null, onClick = {
                        task("重新对齐") { service.realign(book); "已重新对齐" }
                    }) { Text("重新对齐") }
                    TextButton(enabled = idle && attached != null, onClick = {
                        task("解绑译本") { service.detach(book); "译本已解绑" }
                    }) { Text("解绑") }
                }
                if (attached != null) {
                    TextButton(enabled = idle, onClick = { reviewMethod = ReviewMethod.PERSONAL }) { Text("本地纠错与历史") }
                    TextButton(enabled = idle, onClick = { reviewMethod = ReviewMethod.INDEPENDENT }) { Text("独立人工审核") }
                    TextButton(enabled = idle, onClick = {
                        val destination = exportDestination("导出独立审核语料", "reviewed-corpus", "zip")
                        if (destination != null) task("导出独立审核语料") {
                            service.exportReviews(book, destination)
                            "已导出 ${destination.name}。运行评估时请提供 ECDICT 清单。"
                        }
                    }) { Text("导出独立审核语料") }
                }
                Text("全书翻译", style = MaterialTheme.typography.titleMedium)
                Text("生成新译文会更新本书的对照译本。在线与手动翻译共用已保存的初译。")
                Text("手动翻译时，将导出的任务文件交给外部 AI，再导入它返回的结果文件。")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = mode == DesktopTranslationService.Mode.STANDARD, enabled = idle,
                        onClick = { mode = DesktopTranslationService.Mode.STANDARD }, label = { Text("标准翻译") }
                    )
                    FilterChip(
                        selected = mode == DesktopTranslationService.Mode.POLISH, enabled = idle,
                        onClick = { mode = DesktopTranslationService.Mode.POLISH }, label = { Text("精修翻译") }
                    )
                }
                if (mode == DesktopTranslationService.Mode.POLISH) {
                    Text("精修会将原文和初译一起发给服务商，再润色一次。")
                }
                OutlinedTextField(
                    style, { style = it }, Modifier.fillMaxWidth(),
                    enabled = idle, label = { Text("翻译风格（选填）") }
                )
                coverage?.let { Text("已保存 ${it.done} / ${it.total} 批译文") }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(enabled = idle, onClick = { confirmOnline = true }) { Text("AI 翻译全书") }
                    TextButton(enabled = idle, onClick = {
                        val destination = exportDestination()
                        if (destination != null) task("导出任务") {
                            service.exportTask(book, destination, style)
                            "已导出 ${destination.name}"
                        }
                    }) { Text("导出任务") }
                    TextButton(enabled = idle, onClick = {
                        val files = translationFiles("选择翻译结果", FileNameExtensionFilter("JSON", "json"), true)
                        if (files.isNotEmpty()) task("导入译文") {
                            val result = service.importResults(book, files)
                            "已导入 ${result.accepted} 批" +
                                if (result.rejected.isEmpty()) "" else "\n" + result.rejected.joinToString("\n")
                        }
                    }) { Text("导入结果") }
                }
                if (coverage?.let { it.total > 0 && it.done == it.total } == true) {
                    OutlinedButton(enabled = idle, onClick = {
                        task("生成译本") { service.publishManual(book); "已生成并绑定译本" }
                    }) { Text("用已保存的批次生成译本") }
                }
                Text("本书术语表", style = MaterialTheme.typography.titleMedium)
                glossary.forEach { entry ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${entry.term} → ${entry.translation.ifBlank { "保留原文" }}" +
                                if (entry.enabled) "" else "（停用）",
                            Modifier.weight(1f)
                        )
                        TextButton(enabled = idle, onClick = { originalKey = entry.key; draft = entry }) {
                            Text("编辑")
                        }
                    }
                }
                TextButton(enabled = idle, onClick = { originalKey = null; draft = GlossaryEntry("") }) {
                    Text("添加术语")
                }
                active?.let { Text(it) }
                progress?.let { value ->
                    LinearProgressIndicator(
                        progress = { value.done.toFloat() / value.total.coerceAtLeast(1) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("${value.done} / ${value.total} 批")
                }
                if (status.isNotBlank()) {
                    Text(status, color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                }
            }
        },
        confirmButton = {
            if (idle) TextButton(onClick = onClose) { Text("关闭") }
            else TextButton(onClick = { job?.cancel() }) { Text("取消操作") }
        }
    )

    reviewMethod?.let { method ->
        TranslationReviewDialog(service, book, method, onClose = { reviewMethod = null })
    }
    if (confirmOnline) AlertDialog(
        onDismissRequest = { confirmOnline = false },
        title = { Text("开始在线翻译？") },
        text = { Text("应用将把未完成批次的原文、术语和风格说明发给当前 AI 服务商。服务商可能按用量收费。") },
        confirmButton = {
            TextButton(onClick = {
                confirmOnline = false
                task("AI 翻译全书") {
                    service.translateBook(book, style, mode) { value ->
                        withContext(Dispatchers.Main) { progress = value }
                    }
                    "全书译文已生成并绑定"
                }
            }) { Text("开始") }
        },
        dismissButton = { TextButton(onClick = { confirmOnline = false }) { Text("取消") } }
    )

    draft?.let { entry ->
        AlertDialog(
            onDismissRequest = { draft = null },
            title = { Text("术语") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(entry.term, { draft = entry.copy(term = it) }, label = { Text("原文") })
                    OutlinedTextField(entry.translation, { draft = entry.copy(translation = it) },
                        label = { Text("译法（留空保留原文）") })
                    OutlinedTextField(entry.note, { draft = entry.copy(note = it) }, label = { Text("说明") })
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(entry.enabled, { draft = entry.copy(enabled = it) })
                        Text("启用")
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = entry.term.isNotBlank(), onClick = {
                    val key = originalKey
                    draft = null
                    task("保存术语") { service.editGlossary(book, key, entry); "术语已保存" }
                }) { Text("保存") }
            },
            dismissButton = {
                Row {
                    if (originalKey != null) TextButton(onClick = {
                        val key = originalKey
                        draft = null
                        task("删除术语") { service.editGlossary(book, key, null); "术语已删除" }
                    }) { Text("删除") }
                    TextButton(onClick = { draft = null }) { Text("取消") }
                }
            }
        )
    }
}

private fun translationFiles(title: String, filter: FileNameExtensionFilter, multiple: Boolean = false): List<File> {
    val chooser = JFileChooser().apply {
        dialogTitle = title
        fileFilter = filter
        isMultiSelectionEnabled = multiple
    }
    if (chooser.showOpenDialog(null) != JFileChooser.APPROVE_OPTION) return emptyList()
    return if (multiple) chooser.selectedFiles.toList() else listOf(chooser.selectedFile)
}

private fun exportDestination(title: String = "导出翻译任务", name: String = "translation-task", extension: String = "json"): File? {
    val chooser = JFileChooser().apply {
        dialogTitle = title
        selectedFile = File("$name.$extension")
        fileFilter = FileNameExtensionFilter(extension.uppercase(), extension)
    }
    if (chooser.showSaveDialog(null) != JFileChooser.APPROVE_OPTION) return null
    val selected = chooser.selectedFile
    val destination = if (selected.extension.equals(extension, true)) selected else File(selected.path + ".$extension")
    if (destination.exists() && JOptionPane.showConfirmDialog(
            null, "覆盖 ${destination.name}？", title, JOptionPane.YES_NO_OPTION
        ) != JOptionPane.YES_OPTION
    ) return null
    return destination
}
