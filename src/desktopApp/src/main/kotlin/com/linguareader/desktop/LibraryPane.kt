package com.linguareader.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.linguareader.shared.data.Book
import com.linguareader.shared.data.LibraryRepository
import com.linguareader.shared.sync.BookSourceFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

/**
 * 桌面书架：选择电子书、打开阅读或管理译本。
 */
@Composable
fun LibraryPane(
    library: LibraryRepository,
    deletion: DesktopBookDeletionController,
    translation: DesktopTranslationService,
    sync: DesktopSyncController,
    onOpenBook: (Book) -> Unit
) {
    val scope = rememberCoroutineScope()
    var books by remember { mutableStateOf<List<Book>>(emptyList()) }
    var status by remember { mutableStateOf("") }
    var importing by remember { mutableStateOf(false) }
    var translating by remember { mutableStateOf<Book?>(null) }
    var sourceRevision by remember { mutableStateOf(0) }
    val deletionState by deletion.state.collectAsState()

    suspend fun reload() { books = library.loadBooks() }
    LaunchedEffect(Unit) { reload() }

    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("书架（${books.size}）", style = MaterialTheme.typography.headlineSmall)
            OutlinedButton(
                enabled = !importing && !deletionState.busy,
                onClick = {
                    val ownerDir = library.profiles.dataDir
                    val chooser = JFileChooser()
                    chooser.dialogTitle = "导入电子书（TXT / EPUB / FB2 / DOCX / PDF）"
                    chooser.fileFilter = FileNameExtensionFilter(
                        "电子书 (txt, epub, fb2, docx, pdf)", "txt", "epub", "fb2", "docx", "pdf"
                    )
                    if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                        importing = true
                        status = ""
                        scope.launch {
                            try {
                                val file = chooser.selectedFile
                                val book = withContext(Dispatchers.IO) {
                                    library.profiles.withSelectedLibrary(ownerDir) {
                                        library.registerImportedBook(importDesktopBook(library.booksDir, file))
                                    }
                                }
                                sync.uploadSource(book, automatic = true)
                                sourceRevision++
                                status = "导入成功"
                                reload()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (error: Exception) {
                                status = "导入失败：${error.message}"
                            } finally {
                                importing = false
                            }
                        }
                    }
                }
            ) { Text(if (importing) "导入中…" else "导入电子书") }
        }
        if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.labelMedium)
        if (sync.sourceStatus.isNotBlank()) Text(sync.sourceStatus, style = MaterialTheme.typography.labelMedium)
        deletionState.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        deletionState.result?.let { result ->
            val title = deletionState.lastBook?.title.orEmpty()
            if (result.isComplete) {
                Text("已清理本机《$title》及其生词。", style = MaterialTheme.typography.labelMedium)
            } else {
                Text(
                    "《$title》清理尚未完成，未完成项目：" + result.failures.joinToString("；") {
                        when (it.storeId) {
                            "books" -> "书籍与进度"
                            "vocabulary" -> "生词本"
                            "ai/reading-explanations" -> "阅读解释与资料"
                            "translation" -> "译本与术语表"
                            "desktop_saved_tts" -> "离线听书"
                            "character_voices" -> "角色音色"
                            else -> it.storeId
                        } + "（${it.reason}）"
                    },
                    color = MaterialTheme.colorScheme.error
                )
                OutlinedButton(enabled = !deletionState.busy, onClick = {
                    scope.launch { deletion.retry(); reload() }
                }) { Text(if (deletionState.busy) "重试中…" else "重试未完成项目") }
            }
            Text(
                "确认后先在本机可靠保存进度和生词删除记录；显式启用同步且服务器支持后传播。" +
                    "其他设备仅清除旧进度和相关旧生词，正文、云端文件与资源包保留；较新的主动编辑可保留。",
                style = MaterialTheme.typography.labelSmall
            )
        }

        if (books.isEmpty()) Text("书架为空。点「导入电子书」选择 TXT / EPUB / FB2 / DOCX / PDF 文件。")
        else LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(books, key = { it.id }) { book ->
                Card(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.padding(16.dp).fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(book.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            val chapterUnit = if (book.sourceFormat.equals("pdf", ignoreCase = true)) "页" else "章"
                            Text(
                                "${book.author} · ${book.chapters.size} $chapterUnit · " +
                                    (book.sourceFormat.ifBlank { "?" }),
                                style = MaterialTheme.typography.labelSmall
                            )
                            val hasSource = remember(book, sourceRevision) { BookSourceFile.locate(book) != null }
                            if (!hasSource) TextButton(
                                enabled = !deletionState.busy && !importing && !sync.busy,
                                onClick = {
                                    val owner = library.profiles.dataDir
                                    val chooser = JFileChooser().apply {
                                        dialogTitle = "选择《${book.title}》最初导入的原文件"
                                    }
                                    if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                                        importing = true
                                        scope.launch {
                                            try {
                                                withContext(Dispatchers.IO) {
                                                    library.profiles.withSelectedLibrary(owner) {
                                                        val current = library.assertSameGeneration(book)
                                                            ?: error("书籍已删除。")
                                                        bindDesktopBookSource(current, chooser.selectedFile)
                                                    }
                                                }
                                                status = "已关联《${book.title}》的原文件。"
                                                sourceRevision++
                                            } catch (cancelled: CancellationException) {
                                                throw cancelled
                                            } catch (error: Exception) {
                                                status = "无法关联原文件：${error.message.orEmpty()}"
                                            } finally {
                                                importing = false
                                            }
                                        }
                                    }
                                }
                            ) { Text("选择原文件") }
                            else if (sync.uploadingBook?.id == book.id) {
                                TextButton(onClick = sync::pauseSourceUpload) { Text("暂停上传") }
                            } else if (sync.canUpload) {
                                TextButton(
                                    enabled = !deletionState.busy && !importing && !sync.busy,
                                    onClick = { sync.uploadSource(book) }
                                ) { Text("上传原文件") }
                            }
                        }
                        TextButton(enabled = !deletionState.busy, onClick = { onOpenBook(book) }) { Text("阅读") }
                        TextButton(enabled = !deletionState.busy && !importing, onClick = {
                            translating = book
                        }) { Text("译本") }
                        TextButton(enabled = !deletionState.busy && !importing, onClick = {
                            scope.launch { deletion.request(book) }
                        }) { Text("删除") }
                    }
                }
            }
        }
    }
    translating?.let { TranslationDesk(it, translation, onClose = { translating = null }) }
    deletionState.pending?.let { pending ->
        AlertDialog(
            onDismissRequest = { deletion.cancel() },
            title = { Text("删除《${pending.book.title}》？") },
            text = {
                Text(
                    "将删除本机书籍、阅读进度和 ${pending.savedWordCount} 条生词，无法撤销。" +
                        "进度/生词删除记录将保存在本机，启用同步后传播；其他书籍、资源包和其他设备正文保留。" +
                        deletionState.error?.let { "\n$it" }.orEmpty()
                )
            },
            confirmButton = {
                TextButton(enabled = !deletionState.busy, onClick = {
                    scope.launch { deletion.confirm(); reload() }
                }) { Text(if (deletionState.busy) "删除中…" else "确认删除") }
            },
            dismissButton = {
                TextButton(enabled = !deletionState.busy, onClick = { deletion.cancel() }) { Text("取消") }
            }
        )
    }
}
