package com.linguareader.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.linguareader.shared.data.Book
import com.linguareader.shared.data.LibraryRepository
import com.linguareader.shared.tts.DegradedReason
import com.linguareader.shared.tts.TtsPlaybackEngine
import com.linguareader.shared.tts.TtsPlaybackState
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.IOException

internal data class ListeningControls(
    val pause: Boolean,
    val resume: Boolean,
    val previous: Boolean,
    val next: Boolean,
    val stop: Boolean
) {
    companion object {
        fun forSession(state: TtsPlaybackState, chapterCount: Int, configured: Boolean): ListeningControls {
            val canSeek = state.isActive && configured && state.sentenceCount > 0
            return ListeningControls(
                pause = state.isActive && state.isPlaying,
                resume = state.isActive && !state.isPlaying && configured,
                previous = canSeek && (state.chapterIndex > 0 || state.sentenceIndex > 0),
                next = canSeek && (state.chapterIndex + 1 < chapterCount || state.sentenceIndex + 1 < state.sentenceCount),
                stop = state.isActive
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ListeningPane(
    library: LibraryRepository,
    engine: TtsPlaybackEngine,
    playback: TtsPlaybackState,
    configured: Boolean,
    progressSaveFailureBookId: String?,
    downloads: DesktopChapterDownloads,
    cacheable: Boolean,
    hasOfflineAudio: (Book, Int) -> Boolean,
    onVoiceSettings: () -> Unit,
    onOpenLibrary: () -> Unit
) {
    var books by remember(library) { mutableStateOf<List<Book>?>(null) }
    LaunchedEffect(library, playback.bookId) { books = library.loadBooks() }
    val scope = rememberCoroutineScope()
    var startJob by remember(library) { mutableStateOf<Job?>(null) }
    var startError by remember(library) { mutableStateOf<String?>(null) }
    fun launchPlayback(start: suspend () -> Int?) {
        startJob?.cancel()
        startError = null
        startJob = scope.launch {
            try {
                val missingChapter = start()
                if (missingChapter != null) {
                    startError = "第 ${missingChapter + 1} 章缺少离线音频。请保存该章音频或配置语音。"
                }
            } catch (_: IOException) {
                startError = "无法打开这本书。请返回书架确认书籍仍可读取。"
            }
        }
    }
    val saved by downloads.items.collectAsState()
    val downloadError by downloads.error.collectAsState()
    var expandedBook by remember { mutableStateOf<String?>(null) }

    val activeBook = books?.firstOrNull { it.id == playback.bookId }
    val singleChapter = engine.singleChapterPlayback
    val controls = ListeningControls.forSession(
        if (singleChapter) playback.copy(chapterIndex = 0) else playback,
        if (singleChapter) 1 else activeBook?.chapters?.size ?: 0,
        configured || engine.usesOfflineVoices
    )
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween) {
            Text("听书", style = MaterialTheme.typography.headlineSmall)
            OutlinedButton(onClick = onVoiceSettings) { Text("语音设置") }
        }
        if (playback.isActive) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val status = when {
                        playback.offlineAudioMissing -> "离线音频缺失或无法播放"
                        !playback.isPlaying && playback.degradedReason == DegradedReason.PAUSED_AFTER_ERRORS -> "合成失败，已暂停"
                        !playback.isPlaying -> "已暂停"
                        playback.sentenceCount == 0 -> "正在准备"
                        else -> "正在播放"
                    }
                    Text(listOfNotNull(status, activeBook?.title).joinToString(" · "),
                        style = MaterialTheme.typography.titleMedium)
                    val chapter = "第 ${playback.chapterIndex + 1} 章"
                    Text(if (playback.sentenceCount > 0) "$chapter · 第 ${playback.sentenceIndex + 1} / ${playback.sentenceCount} 句" else chapter)
                    if (playback.currentSentence.isNotBlank()) Text(playback.currentSentence)
                    if (playback.offlineAudioMissing && activeBook != null) {
                        OutlinedButton(onClick = { expandedBook = activeBook.id }) { Text("查看本书离线章节") }
                    }
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { if (controls.pause) engine.pause() else engine.resume() },
                enabled = controls.pause || controls.resume
            ) {
                Text(when {
                    playback.offlineAudioMissing -> "重试当前句"
                    playback.isActive && !playback.isPlaying -> "继续播放"
                    else -> "暂停"
                })
            }
            OutlinedButton(onClick = engine::previous, enabled = controls.previous) { Text("上一句") }
            OutlinedButton(onClick = engine::next, enabled = controls.next) { Text("下一句") }
            OutlinedButton(onClick = engine::stop, enabled = controls.stop) { Text("停止") }
        }
        DesktopPlaybackRateControls(playback.speechRate, engine::setRate)
        if (progressSaveFailureBookId != null && progressSaveFailureBookId == playback.bookId) {
            Text("听书进度未保存，请稍后重试。", color = MaterialTheme.colorScheme.error)
        }

        downloadError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        startError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Text("选书播放", style = MaterialTheme.typography.titleMedium)
        val availableBooks = books
        when {
            availableBooks == null -> Text("正在读取书架…")
            availableBooks.isEmpty() -> {
                Text("书架里还没有书。导入电子书后即可在这里选书播放。")
                Button(onClick = onOpenLibrary) { Text("去书架") }
            }
            else -> {
                if (!configured) Text("可以直接播放已保存的章节。在线朗读和下载需要配置语音服务。")
                for (book in availableBooks) {
                    val current = playback.bookId == book.id
                    val savedItems = saved.values.filter { it.key.bookId == book.id && it.addedAt == book.addedAt }
                        .associateBy { it.key.index }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("${book.title}（${book.chapters.size} 章）", Modifier.weight(1f))
                        OutlinedButton(
                            enabled = !current && book.chapters.isNotEmpty(),
                            onClick = { launchPlayback { startDesktopBookPlayback(library, engine, book, configured, hasOfflineAudio) } }
                        ) {
                            Text(when {
                                current -> "当前书籍"
                                book.hasDesktopListeningPosition -> "继续听"
                                else -> "播放"
                            })
                        }
                        OutlinedButton(
                            enabled = book.chapters.isNotEmpty(),
                            onClick = { expandedBook = if (expandedBook == book.id) null else book.id }
                        ) { Text(if (expandedBook == book.id) "收起" else "离线章节") }
                    }
                    if (expandedBook == book.id) {
                        SavedChaptersPanel(book, savedItems, downloads, cacheable) { index ->
                            launchPlayback {
                                val latest = library.latestBook(book) ?: throw IOException("Book changed before playback")
                                if (engine.currentBook != null) engine.stop()
                                engine.startPlayback(latest, index, 0, offlineOnly = true, singleChapter = true)
                                null
                            }
                        }
                    }
                }
            }
        }
    }
}
