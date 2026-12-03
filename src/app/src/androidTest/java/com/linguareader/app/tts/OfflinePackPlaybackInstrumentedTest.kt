package com.linguareader.app.tts

import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.linguareader.app.MainActivity
import com.linguareader.app.data.LibraryRepository
import com.linguareader.app.packs.OfflinePackDemo
import com.linguareader.app.packs.PackRepository
import com.linguareader.app.packs.offlineAudioCoverage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OfflinePackPlaybackInstrumentedTest {
    @Test
    fun realPackPlaysAndResumesWithNetworkSpeechDisabled() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val library = LibraryRepository(context)
        val packs = PackRepository(context)
        val previous = CloudTtsSettings.load(context)
        val priorBooks = library.loadBooks().associateBy { it.id }
        val priorPacks = packs.registry().packs.mapTo(mutableSetOf()) { it.packId }
        var demoBook: com.linguareader.app.data.Book? = null
        ActivityScenario.launch(MainActivity::class.java).use {
            try {
                CloudTtsSettings.save(context, CloudTtsSettings(mode = TtsEngineMode.SYSTEM, networkAiEnabled = false))
                val book = OfflinePackDemo.install(context, library, packs)
                demoBook = book
                val coverage = packs.offlineAudioCoverage(book)
                assertEquals(setOf(0, 1), coverage.keys)
                assertEquals(true, coverage.values.all { it.complete })
                library.saveListeningProgress(book, 0, 0)
                TtsPlaybackController.playOfflineChapter(context, book, 0)
                // Sentence 1 is reached only from MediaPlayer's completion callback for sentence 0.
                val second = withTimeout(30_000) {
                    TtsPlaybackController.state.first { it.bookId == book.id && it.chapterIndex == 0 && it.sentenceIndex == 1 && it.isPlaying }
                }
                assertFalse(second.offlineAudioMissing)
                TtsPlaybackController.pause(context)
                withTimeout(5_000) {
                    TtsPlaybackController.state.first { it.bookId == book.id && !it.isPlaying }
                    while (library.loadBooks().first { it.id == book.id }.ttsSentenceIndex != 1) delay(50)
                }
                TtsPlaybackController.stop(context)
                withTimeout(5_000) { TtsPlaybackController.state.first { !it.isActive } }
                TtsPlaybackController.playOfflineChapter(context, book, 0)
                val restartStates = mutableListOf<String>()
                val resumed = withTimeoutOrNull(10_000) {
                    TtsPlaybackController.state.first { state ->
                        restartStates += "active=${state.isActive} playing=${state.isPlaying} " +
                            "chapter=${state.chapterIndex} sentence=${state.sentenceIndex} " +
                            "hasText=${state.currentSentence.isNotEmpty()} missing=${state.offlineAudioMissing}"
                        state.bookId == book.id && state.currentSentence.isNotEmpty() && state.isPlaying
                    }
                } ?: throw AssertionError("No resumed recording within 10 s. States: $restartStates")
                assertEquals(1, resumed.sentenceIndex)
                withTimeout(30_000) {
                    TtsPlaybackController.state.first { it.bookId == book.id && it.isPlaying && (it.chapterIndex > 0 || it.sentenceIndex > 1) }
                }
            } finally {
                TtsPlaybackController.stop(context)
                withTimeout(5_000) { TtsPlaybackController.state.first { !it.isActive } }
                CloudTtsSettings.save(context, previous)
                demoBook?.let { demo ->
                    val original = priorBooks[demo.id]
                    if (original == null) library.deleteBook(demo)
                    else library.saveListeningProgress(original, original.ttsChapterIndex, original.ttsSentenceIndex)
                    packs.registry().packs.filter { it.packId !in priorPacks && it.manifest.audioPayload?.bookId == demo.id }
                        .forEach { packs.uninstall(it.packId) }
                }
            }
        }
        Unit
    }
}
