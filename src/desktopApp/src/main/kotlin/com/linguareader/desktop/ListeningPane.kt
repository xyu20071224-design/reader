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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.linguareader.shared.app.AppContext
import com.linguareader.shared.data.Book
import com.linguareader.shared.data.LibraryRepository
import com.linguareader.shared.tts.DegradedReason
import com.linguareader.shared.tts.TtsChapter
import com.linguareader.shared.tts.TtsPlaybackEngine
import com.linguareader.shared.tts.TtsPlaybackState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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
    onVoiceSettings: () -> Unit,
    onOpenLibrary: () -> Unit
) {
    var books by remember(library) { mutableStateOf<List<Book>?>(null) }
    LaunchedEffect(library) { books = library.loadBooks() }

    val activeBook = books?.firstOrNull { it.id == playback.bookId }
    val controls = ListeningControls.forSession(playback, activeBook?.chapters?.size ?: 0, configured)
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
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { if (controls.pause) engine.pause() else engine.resume() },
                enabled = controls.pause || controls.resume
            ) { Text(if (playback.isActive && !playback.isPlaying) "继续播放" else "暂停") }
            OutlinedButton(onClick = engine::previous, enabled = controls.previous) { Text("上一句") }
            OutlinedButton(onClick = engine::next, enabled = controls.next) { Text("下一句") }
            OutlinedButton(onClick = engine::stop, enabled = controls.stop) { Text("停止") }
        }
        if (progressSaveFailureBookId != null && progressSaveFailureBookId == playback.bookId) {
            Text("听书进度未保存，请稍后重试。", color = MaterialTheme.colorScheme.error)
        }

        Text("选书播放", style = MaterialTheme.typography.titleMedium)
        val availableBooks = books
        when {
            availableBooks == null -> Text("正在读取书架…")
            availableBooks.isEmpty() -> {
                Text("书架里还没有书。导入电子书后即可在这里选书播放。")
                Button(onClick = onOpenLibrary) { Text("去书架") }
            }
            else -> {
                if (!configured) Text("先在语音设置中填写朗读服务器地址，即可播放。")
                for (book in availableBooks) {
                    val current = playback.bookId == book.id
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("${book.title}（${book.chapters.size} 章）", Modifier.weight(1f))
                        OutlinedButton(
                            enabled = configured && !current && book.chapters.isNotEmpty(),
                            onClick = { engine.startPlayback(book, book.chapterIndex, 0) }
                        ) { Text(if (current) "当前书籍" else "播放") }
                    }
                }
            }
        }
    }
}

/** 组装桌面播放引擎（在 AppScaffold 层创建一次；引擎内部自带协程异常兜底）。 */
fun createDesktopTtsEngine(
    context: AppContext,
    library: LibraryRepository,
    onState: (TtsPlaybackState) -> Unit
): TtsPlaybackEngine = createDesktopTtsEngine(context, library, { _, _ -> }, onState)

fun createDesktopTtsEngine(
    context: AppContext,
    library: LibraryRepository,
    onProgressSaveResult: (bookId: String, failed: Boolean) -> Unit,
    onState: (TtsPlaybackState) -> Unit
): TtsPlaybackEngine {
    val ttsPrefs = context.prefs("cloud_tts")
    return TtsPlaybackEngine(
        synthesizerFactory = { listener ->
            DesktopCloudTtsSynthesizer(DesktopCloudTtsSettings.fromPrefs(ttsPrefs), listener)
        },
        chapterLoader = { book, chapterIndex ->
            val chapters = com.linguareader.shared.ai.ChapterTextExtractor().extract(book)
            val text = chapters.firstOrNull { it.index == chapterIndex }?.text
                ?: chapters.getOrNull(chapterIndex)?.text.orEmpty()
            val title = book.chapters.getOrNull(chapterIndex)?.title ?: "第 ${chapterIndex + 1} 章"
            // 桌面无 DOM 块序契约：整章一个块，句切分交给 TtsChapter/SentenceSplitter。
            TtsChapter(
                chapterIndex = chapterIndex,
                title = title,
                blocks = listOf(text.ifBlank { "（本章无文本内容）" })
            )
        },
        isSystemEngine = { false },
        onChapterRequest = { /* 桌面无 WebView 阅读器需要同步章节 */ },
        onBookSwitched = { },
        onProgressSave = { book, chapterIndex, sentenceIndex ->
            val failed = try {
                kotlinx.coroutines.runBlocking {
                    kotlinx.coroutines.withContext(Dispatchers.IO) {
                        library.saveListeningProgress(book, chapterIndex, sentenceIndex)
                    }
                }
                false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IOException) {
                true
            }
            onProgressSaveResult(book.id, failed)
        },
        onState = onState,
        dispatcher = Dispatchers.Default
    )
}
