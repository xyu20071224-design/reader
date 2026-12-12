package com.linguareader.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.linguareader.shared.app.PreferencesStore
import com.linguareader.shared.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.swing.JFileChooser

@Composable
fun ReviewPane(vocabulary: VocabularyRepository, reviewPrefs: PreferencesStore, onOpenLibrary: () -> Unit, onSpeakWord: (String) -> Unit = {}) {
    val scope = rememberCoroutineScope()
    var words by remember { mutableStateOf<List<SavedWord>>(emptyList()) }
    var revealed by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var reviewAllIds by remember { mutableStateOf<List<String>?>(null) }
    var deck by remember { mutableStateOf(ReviewDeck(emptyList())) }
    var status by remember { mutableStateOf("") }
    suspend fun reloadDue() {
        words = vocabulary.load()
        if (reviewAllIds == null) deck = ReviewDeck(words.filter { it.nextReviewAt <= System.currentTimeMillis() }.sortedBy { it.nextReviewAt }.map { it.id })
        loading = false
    }
    LaunchedEffect(vocabulary) { reloadDue() }
    val pace = remember { ReviewPace.fromPreferences(reviewPrefs) }
    val due = words.filter { it.nextReviewAt <= System.currentTimeMillis() }.sortedBy { it.nextReviewAt }
    val availableIds = reviewAllIds ?: due.map { it.id }
    val currentId = deck.currentId?.takeIf { it in availableIds }
    val current = words.firstOrNull { it.id == currentId }
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("复习 · ${pace.label}", style = MaterialTheme.typography.headlineSmall)
        Text("到期 ${due.size} / 共 ${words.size} · 间隔 ×${pace.intervalMultiplier}", style = MaterialTheme.typography.bodyMedium)
        when {
            loading -> Text("加载中…")
            words.isEmpty() -> { Text("还没有收藏的单词。"); Button(onClick = onOpenLibrary) { Text("打开书架") } }
            current == null -> {
                Text(if (reviewAllIds != null) "全部卡片已复习。" else "目前没有到期卡片。")
                if (reviewAllIds == null) OutlinedButton(onClick = {
                    reviewAllIds = words.map { it.id }
                    deck = ReviewDeck(reviewAllIds.orEmpty())
                }) { Text("复习全部 ${words.size} 张") }
            }
            else -> ReviewCard(current, revealed, deck.answerPending, { revealed = true }, { onSpeakWord(current.headword) }) { remembered ->
                val id = current.id
                val pending = deck.beginAnswer(id) ?: return@ReviewCard
                deck = pending
                scope.launch {
                    val result = runCatching { vocabulary.review(id, remembered, pace) }
                    if (result.isSuccess) {
                        words = vocabulary.load()
                        deck = deck.finishAnswer(id, true) ?: deck
                        if (reviewAllIds == null) deck = ReviewDeck(words.filter { it.nextReviewAt <= System.currentTimeMillis() }.sortedBy { it.nextReviewAt }.map { it.id })
                        revealed = false
                        status = ""
                    } else {
                        deck = deck.finishAnswer(id, false) ?: deck
                        status = "复习未保存：${result.exceptionOrNull()?.message ?: "未知错误"}，请重试。"
                    }
                }
            }
        }
        if (status.isNotBlank()) Text(status, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun ReviewCard(word: SavedWord, revealed: Boolean, answerPending: Boolean, onReveal: () -> Unit, onSpeak: () -> Unit, onAnswer: (Boolean) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(word.headword, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                OutlinedButton(onClick = onSpeak) { Text("朗读") }
            }
            if (word.phonetic.isNotBlank()) Text(word.phonetic)
            if (word.sentence.isNotBlank()) Text("“${word.sentence}”")
            if (revealed) {
                if (word.meaning.isNotBlank()) Text(word.meaning, style = MaterialTheme.typography.titleMedium)
                if (word.aiMeaning.isNotBlank()) Text("AI: ${word.aiMeaning}")
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = { onAnswer(true) }, enabled = !answerPending) { Text(if (answerPending) "保存中…" else "记住了") }
                    OutlinedButton(onClick = { onAnswer(false) }, enabled = !answerPending) { Text("再学一次") }
                }
            } else Button(onClick = onReveal) { Text("显示释义") }
            Text("已复习 ${word.reviewCount} 次 · 下次 " + SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(word.nextReviewAt)), style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
fun VocabularyPane(
    vocabulary: VocabularyRepository,
    onSpeakWord: (String) -> Unit = {},
    onOpenPdf: (suspend (SavedWord) -> Boolean)? = null
) {
    val scope = rememberCoroutineScope()
    var words by remember { mutableStateOf<List<SavedWord>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var pendingRemove by remember { mutableStateOf<SavedWord?>(null) }
    var loading by remember { mutableStateOf(true) }
    LaunchedEffect(vocabulary) { words = vocabulary.load(); loading = false }
    val filtered = words.filter { matchesQuery(it, query) }
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("生词本 · ${words.size}", style = MaterialTheme.typography.headlineSmall)
            OutlinedButton(onClick = {
                val chooser = JFileChooser().apply { dialogTitle = "导出生词本 CSV"; selectedFile = File("vocabulary.csv") }
                if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) scope.launch {
                    val target = chooser.selectedFile
                    runCatching { target.writeText(VocabularyRepository.csv(words), Charsets.UTF_8) }
                        .onSuccess { status = "已导出 ${words.size} 个单词：${target.absolutePath}" }
                        .onFailure { status = "导出失败：${it.message}" }
                }
            }) { Text("导出 CSV") }
        }
        OutlinedTextField(query, { query = it }, label = { Text("搜索单词、释义或例句") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.labelMedium)
        when {
            loading -> Text("加载中…")
            words.isEmpty() -> Text("生词本为空。")
            filtered.isEmpty() -> Text("没有匹配的单词。")
            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(filtered, key = { it.id }) { word ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(word.headword, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            if (word.meaning.isNotBlank()) Text(word.meaning, maxLines = 2)
                            Text("${word.bookTitle} · ${word.chapterTitle} · 等级 ${word.reviewLevel}/${ReviewScheduler.masteredLevel}", style = MaterialTheme.typography.labelSmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { onSpeakWord(word.headword) }) { Text("朗读") }
                                if (word.pdfLocation != null && onOpenPdf != null) {
                                    OutlinedButton(onClick = {
                                        scope.launch {
                                            try {
                                                if (!onOpenPdf(word)) status = "找不到收藏词所在的原版 PDF。"
                                            } catch (cancelled: CancellationException) {
                                                throw cancelled
                                            } catch (_: Exception) {
                                                status = "无法打开收藏词所在的原版 PDF。"
                                            }
                                        }
                                    }) { Text("查看原页") }
                                }
                                OutlinedButton(onClick = { pendingRemove = word }) { Text("删除") }
                            }
                        }
                    }
                }
            }
        }
    }
    pendingRemove?.let { word ->
        AlertDialog(
            onDismissRequest = { pendingRemove = null },
            title = { Text("删除收藏单词？") },
            text = { Text("确定从生词本删除“${word.headword}”吗？") },
            confirmButton = { Button(onClick = {
                pendingRemove = null
                scope.launch {
                    runCatching { vocabulary.remove(word.id, word); words = vocabulary.load(); status = "已删除 ${word.headword}" }
                        .onFailure { status = "删除失败：${it.message}" }
                }
            }) { Text("删除") } },
            dismissButton = { OutlinedButton(onClick = { pendingRemove = null }) { Text("取消") } }
        )
    }
}

private fun matchesQuery(word: SavedWord, query: String): Boolean = query.isBlank() ||
    listOf(word.headword, word.meaning, word.aiMeaning, word.sentence).any { it.contains(query.trim(), ignoreCase = true) }
