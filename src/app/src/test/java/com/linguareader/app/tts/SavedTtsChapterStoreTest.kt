package com.linguareader.app.tts

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.linguareader.app.data.Book
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SavedTtsChapterStoreTest {
    private val app: Context get() = ApplicationProvider.getApplicationContext()
    private fun store() = SavedTtsChapterStore(app) { it.readText().startsWith("audio:") }
    private val book = Book("selected-chapters", "Example", "", "/book", null, emptyList(), 0L)
    private val first = TtsChapter(4, "Selected chapter", listOf("The street is quiet.", "The bus is coming."))
    private val second = TtsChapter(7, "Another chapter", listOf("A separate sentence."))

    private class Backend : CloudTtsBackend {
        val calls = mutableListOf<Pair<String, String>>()
        var generate: suspend (String) -> Unit = {}
        override fun isConfigured() = true
        override fun voiceFor(text: String) = "default"
        override suspend fun synthesize(text: String, voice: String, outputFile: File): Result<Unit> {
            calls += voice to text
            return runCatching {
                generate(text)
                outputFile.parentFile!!.mkdirs()
                outputFile.writeText("audio:$voice:$text")
            }
        }
    }

    @Test fun preV4RecordingRemainsManageableWithoutClaimingPlayback() = runBlocking<Unit> {
        val backend = Backend()
        val storage = store()
        val saved = storage.save(book, first, backend, "engine", { "one" }, 0)
        val dir = TtsAudioCache(app).forCurrentProfile().savedDirectory(book.id, first.chapterIndex)
        val version = com.linguareader.shared.tts.TtsPipelineContract.VERSION
        val current = File(dir, "saved-v$version.json")
        assertTrue(storage.hasPublished(book.id, first.chapterIndex))
        assertTrue(current.renameTo(File(dir, "saved.json")))

        val restarted = store()
        val row = restarted.list(book.id).single()
        assertFalse(row.ready)
        assertEquals(saved.bytes, row.bytes)
        assertEquals(saved.bookTitle, row.bookTitle)
        assertEquals(saved.chapterTitle, row.chapterTitle)
        assertFalse(restarted.hasPublished(book.id, first.chapterIndex))
        assertNull(restarted.open(book.id, first))
        backend.calls.clear()
        restarted.save(book, first, backend, "engine", { "new" }, 0, replace = true)
        assertEquals(first.utterances.size, backend.calls.size)
        assertTrue(backend.calls.all { it.first == "new" })
        assertTrue(restarted.hasPublished(book.id, first.chapterIndex))
        val rebuilt = assertNotNull(restarted.open(book.id, first))
        assertTrue(assertNotNull(rebuilt.fileFor(0, 0)).readText().startsWith("audio:new:"))
    }

    @Test fun trimmingSkipsOnlyTheChapterBeingSavedAndReleasesItOnFailure() = runBlocking<Unit> {
        val playback = TtsAudioCache(app)
        fun seed(chapter: TtsChapter) = playback.fileFor(book.id, chapter.chapterIndex, 0, 0, "v", "engine").apply {
            parentFile!!.mkdirs()
            writeBytes(ByteArray(400))
        }
        val selected = seed(first)
        val other = seed(second)
        val backend = Backend().apply {
            generate = {
                assertEquals(400L, playback.trimTo(1))
                assertTrue(selected.isFile)
                assertFalse(other.exists())
                throw IOException("offline")
            }
        }
        assertFailsWith<IOException> { store().save(book, first, backend, "engine", { "one" }, 0) }
        assertEquals(400L, playback.trimTo(1))
        assertFalse(selected.exists())
    }

    @Test fun interruptionResumesOriginalVoicesAndLoadsWithoutAnyBackend() = runBlocking<Unit> {
        val backend = Backend()
        backend.generate = { if ("bus" in it) throw IOException("offline") }
        assertFailsWith<IOException> { store().save(book, first, backend, "engine", { "original" }, 0) }
        val partial = store().list(book.id).single()
        assertEquals(1, partial.done)
        assertEquals(2, partial.total)
        assertFalse(partial.ready)
        assertNull(store().open(book.id, first))

        backend.generate = {}
        val completed = store().save(book, first, backend, "engine", { "changed" }, 0)
        assertTrue(completed.ready)
        assertEquals(1, backend.calls.count { "street" in it.second })
        assertTrue(backend.calls.all { it.first == "original" })
        val audio = assertNotNull(store().open(book.id, first))
        assertEquals("audio:original:The bus is coming.", audio.fileFor(1, 0)?.readText())
        assertTrue(store().matchesContent(book.id, first))
        val edited = first.copy(blocks = listOf("Different text."))
        assertFalse(store().matchesContent(book.id, edited))
        assertNull(store().open(book.id, edited))
        assertNull(store().open(book.id, second))
        store().save(book, first, backend, "another engine", { "changed" }, 0)
        assertEquals(3, backend.calls.size)
    }

    @Test fun sameSizeCorruptionRepairsOnlyTheDamagedSegmentAndClearOnlyRemovesTransientAudio() = runBlocking<Unit> {
        val backend = Backend()
        val store = store()
        store.save(book, first, backend, "engine", { "one" }, 0)
        store.save(book, second, backend, "engine", { "two" }, 0)
        val file = assertNotNull(store.open(book.id, first)?.fileFor(1, 0))
        val timestamp = file.lastModified()
        file.writeBytes(ByteArray(file.length().toInt()) { 1 })
        file.setLastModified(timestamp)
        assertNull(store.open(book.id, first))
        assertEquals(1, store.list(book.id).single { it.chapterIndex == 4 }.done)
        store.save(book, first, backend, "engine", { "three" }, 0)
        assertEquals(4, backend.calls.size)
        val ordinary = TtsAudioCache(app)
        val temp = ordinary.fileFor(book.id, 1, 0, 0, "v", "engine")
        temp.parentFile!!.mkdirs()
        temp.writeText("temporary")
        ordinary.trimTo(1)
        assertFalse(temp.exists())
        ordinary.clearAll()
        assertNotNull(store.open(book.id, first))
        assertNotNull(store.open(book.id, second))
        store.delete(book.id, 4)
        assertNull(store.open(book.id, first))
        assertNotNull(store.open(book.id, second))
        ordinary.deleteBookData(book)
        assertTrue(store.list(book.id).isEmpty())
    }

    @Test fun frozenSpeakerMapRestoresOriginalSentenceSegmentation() = runBlocking<Unit> {
        val backend = Backend()
        val plain = TtsChapter(2, "Dialogue", listOf("He whispered, \"Stay here.\""))
        val tagged = plain.copy(speakers = List(plain.sentenceCount) { "Morgan" })
        assertTrue(tagged.utterances.size > plain.utterances.size)
        store().save(book, tagged, backend, "engine", { it.speaker }, 0)
        val offline = assertNotNull(store().open(book.id, plain))
        assertEquals(tagged.utterances, offline.chapter.utterances)
        for (part in offline.chapter.utterances) {
            assertEquals("audio:${part.speaker}:${part.text}", offline.fileFor(part.sentenceIndex, part.segmentIndex)?.readText())
        }
    }

    @Test fun replacementKeepsOldVersionUntilPublishedAndQuotaKeepsPreviouslySavedFiles() = runBlocking<Unit> {
        val backend = Backend()
        val store = store()
        val old = store.save(book, first, backend, "engine", { "before" }, 0)
        val failure = assertFailsWith<SavedTtsSpaceException> {
            store.save(book, first, backend, "engine", { "after" }, old.bytes, replace = true)
        }
        assertTrue(failure.additionalBytes > 0)
        assertTrue(store.list(book.id).single().ready)
        assertTrue(assertNotNull(store.open(book.id, first)?.fileFor(0, 0)).readText().contains("before"))
        store.save(book, first, backend, "engine", { "ignored on resume" }, 0)
        assertTrue(assertNotNull(store.open(book.id, first)?.fileFor(0, 0)).readText().contains("after"))
        assertEquals(first.utterances.size, store.list(book.id).single().done)
    }

    @Test fun concurrentInteractiveGenerationAndExplicitSaveShareOneRequest() = runBlocking<Unit> {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val backend = Backend().apply { generate = { started.complete(Unit); release.await() } }
        val listener = object : TtsSynthesizerListener {
            override fun onReady() = Unit
            override fun onInitFailed(status: Int) = Unit
            override fun onStart(utteranceId: String) = Unit
            override fun onDone(utteranceId: String) = Unit
            override fun onError(utteranceId: String) = Unit
        }
        val cloud = CloudTtsSynthesizer(app, backend, listener)
        try {
            val voice = "default"
            val engine = VoiceLibraryLoader.engineKey(CloudTtsSettings.load(app))
            val live = async { cloud.generateOne(book, second, second.utterances.single()) }
            started.await()
            val saving = async { store().save(book, second, backend, engine, { voice }, 0) }
            yield()
            release.complete(Unit)
            assertTrue(live.await())
            assertTrue(saving.await().ready)
            assertEquals(1, backend.calls.size)
            TtsAudioCache(app).clearAll()
            assertTrue(cloud.generateOne(book, second, second.utterances.single()))
            assertEquals(1, backend.calls.size)
        } finally { cloud.shutdown() }
    }

    @Test fun staleLegacyAudioAndUnplayableResponsesCannotBecomeOfflineReady() = runBlocking<Unit> {
        val backend = Backend()
        val old = TtsAudioCache(app).fileFor(book.id, 7, 0, 0, "default", "engine")
        old.parentFile!!.mkdirs()
        old.writeText("unrelated old words")
        assertFailsWith<IOException> {
            SavedTtsChapterStore(app) { false }.save(book, second, backend, "engine", { "default" }, 0)
        }
        assertEquals(1, backend.calls.size)
        assertFalse(store().list(book.id).single().ready)
        store().save(book, second, backend, "engine", { "default" }, 0)
        assertEquals("audio:default:A separate sentence.", store().open(book.id, second)?.fileFor(0, 0)?.readText())
    }
}
