package com.linguareader.desktop

import com.linguareader.shared.data.Book
import com.linguareader.shared.data.Chapter
import com.linguareader.shared.data.LibraryRepository
import com.linguareader.shared.tts.TtsPlaybackState
import com.linguareader.shared.tts.TtsSynthesizer
import com.linguareader.shared.tts.TtsUtterance
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.EventQueue
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.FileSystemException
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.sound.sampled.AudioFileFormat
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem

class DesktopSavedChaptersTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun selectedChaptersResumeAfterRestartAndPlayOfflineWithZeroRequests() = runBlocking {
        val initial = DesktopAppContext(temporary.root)
        val library = LibraryRepository(initial)
        val book = seed(library)
        val wav = wave(160)
        val serverRequests = AtomicInteger()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/audio/speech") { exchange ->
            exchange.use { request ->
                request.requestBody.use { it.readBytes() }
                if (serverRequests.incrementAndGet() == 2) {
                    request.sendResponseHeaders(500, -1)
                } else {
                    request.sendResponseHeaders(200, wav.size.toLong())
                    request.responseBody.use { it.write(wav) }
                }
            }
        }
        server.start()
        try {
            val endpoint = "http://127.0.0.1:${server.address.port}"
            DesktopCloudTtsSettings.write(initial.prefs("cloud_tts"), DesktopCloudTtsSettings(serverUrl = endpoint))
            val first = SavedChapterKey(book.id, 0)
            val skipped = SavedChapterKey(book.id, 1)
            val third = SavedChapterKey(book.id, 2)
            val firstRun = DesktopChapterDownloads(DesktopSavedChapters(temporary.root), library, initial, this)
            try {
                firstRun.enqueue(book, listOf(2, 0))
                val items = withTimeout(10_000) { firstRun.items.first {
                    it[first]?.status == SavedChapterStatus.FAILED && it[third]?.status == SavedChapterStatus.READY
                } }
                assertEquals(1, items[first]?.done)
                assertFalse(items.containsKey(skipped))
                assertEquals(3, serverRequests.get())
            } finally {
                firstRun.close()
            }

            val restarted = DesktopAppContext(temporary.root)
            val restartedLibrary = LibraryRepository(restarted)
            val restartedStore = DesktopSavedChapters(temporary.root)
            val secondRun = DesktopChapterDownloads(restartedStore, restartedLibrary, restarted, this)
            try {
                withTimeout(10_000) { secondRun.items.first { it[first]?.status == SavedChapterStatus.FAILED } }
                secondRun.enqueue(book, listOf(0))
                withTimeout(10_000) { secondRun.items.first { it[first]?.status == SavedChapterStatus.READY } }
                assertEquals("The completed part was reused", 4, serverRequests.get())
            } finally {
                secondRun.close()
            }

            val playbackApp = DesktopAppContext(temporary.root)
            val playbackLibrary = LibraryRepository(playbackApp)
            val playbackBook = playbackLibrary.loadBooks().single()
            assertFalse(DesktopCloudTtsSettings().configured)
            DesktopCloudTtsSettings.write(playbackApp.prefs("cloud_tts"), DesktopCloudTtsSettings())
            val heard = CopyOnWriteArrayList<String>()
            val state = Channel<TtsPlaybackState>(Channel.UNLIMITED)
            val engine = createDesktopTtsEngine(playbackApp, playbackLibrary, offlinePlayer = { listener, lookup ->
                object : TtsSynthesizer {
                    override val isReady = true
                    override fun speak(text: String, rate: Float, utteranceId: String, voice: String?) = error("Missing source coordinates")
                    override fun speakUtterance(utterance: TtsUtterance, rate: Float, utteranceId: String, voice: String?) {
                        val audio = requireNotNull(lookup(utterance, utteranceId, voice))
                        AudioSystem.getAudioInputStream(ByteArrayInputStream(audio)).use { input ->
                            assertEquals(160L, input.frameLength)
                        }
                        heard += utterance.text
                        listener.onStart(utteranceId)
                        listener.onDone(utteranceId)
                    }
                    override fun stop() = Unit
                    override fun shutdown() = Unit
                }
            }, onState = { state.trySend(it) })
            try {
                EventQueue.invokeAndWait { engine.startPlayback(playbackBook, 0, 0, offlineOnly = true, singleChapter = true) }
                withTimeout(10_000) { while (state.receive().isActive) Unit }
                assertEquals(listOf("The first sentence.", "Here is the second."), heard.toList())
                heard.clear()
                playbackLibrary.saveProgress(playbackBook, 1, 2, .5f)
                playbackLibrary.saveListeningProgress(playbackBook, 0, Int.MAX_VALUE)
                EventQueue.invokeAndWait {
                    runBlocking {
                        assertNull(startDesktopBookPlayback(playbackLibrary, engine, playbackBook, configured = false) { _, _ -> false })
                    }
                }
                withTimeout(10_000) { while (state.receive().isActive) Unit }
                assertEquals(listOf("Here is the second."), heard.toList())
                val resumed = playbackLibrary.loadBooks().single()
                assertEquals(1, resumed.chapterIndex)
                assertEquals(2, resumed.pageIndex)
                assertEquals(1, resumed.ttsSentenceIndex)

                playbackLibrary.saveListeningProgress(playbackBook, 1, 0)
                EventQueue.invokeAndWait {
                    runBlocking {
                        assertEquals(1, startDesktopBookPlayback(playbackLibrary, engine, playbackBook, configured = false) { _, _ -> false })
                    }
                }
                assertNull(engine.currentBook)
                assertEquals("No synthesis after restarting the offline player", 4, serverRequests.get())
            } finally {
                EventQueue.invokeAndWait(engine::shutdown)
            }
        } finally {
            server.stop(0)
        }
    }

    @Test fun failedRebuildPreservesThePublishedRecordingAndDeleteAffectsOnlyOneChapter() = runBlocking {
        val library = LibraryRepository(DesktopAppContext(temporary.root))
        val book = seed(library)
        var usable = Long.MAX_VALUE
        val initial = DesktopSavedChapters(temporary.root, usableBytes = { usable })
        val chapter = loadDesktopTtsChapter(book, 0)
        val other = loadDesktopTtsChapter(book, 2)
        val original = wave(160)
        val rebuilt = wave(320)
        initial.generate(book, chapter, "voice-one", null, { original }, {})
        initial.generate(book, other, "voice-one", null, { original }, {})
        var attempted = 0
        try {
            initial.generate(book, chapter, "voice-two", UUID.randomUUID().toString(), {
                if (++attempted == 2) usable = 0
                rebuilt
            }, {})
            error("Expected the second part to fail")
        } catch (_: SavedChapterStoragePause) {
            assertEquals(2, attempted)
        }
        val reopened = DesktopSavedChapters(temporary.root)
        val key = SavedChapterKey(book.id, 0)
        assertEquals(1, reopened.item(key)?.done)
        assertArrayEquals(original, reopened.open(book, chapter)?.invoke(chapter.utterances.first()))
        var resumed = 0
        reopened.generate(book, chapter, "voice-two", null, { resumed++; rebuilt }, {})
        assertEquals(1, resumed)
        assertArrayEquals(rebuilt, reopened.open(book, chapter)?.invoke(chapter.utterances.first()))
        reopened.delete(key)
        assertNull(reopened.open(book, chapter))
        assertNotNull(reopened.open(book, other))
        assertTrue(File(book.extractedDir, "0.xhtml").isFile)
    }

    @Test fun loweringQuotaPausesSecondChapterAndRestartKeepsOnlyMissingPartsQueued() = runBlocking {
        val context = DesktopAppContext(temporary.root)
        val library = LibraryRepository(context)
        val book = seed(library)
        File(book.extractedDir, "1.xhtml").writeText("<p>The next chapter has started. This part must wait.</p>")
        val wave = wave(160)
        val requests = AtomicInteger()
        val releaseFourth = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/audio/speech") { exchange ->
            exchange.use { request ->
                request.requestBody.use { it.readBytes() }
                if (requests.incrementAndGet() == 4) check(releaseFourth.await(10, TimeUnit.SECONDS))
                request.sendResponseHeaders(200, wave.size.toLong())
                request.responseBody.use { it.write(wave) }
            }
        }
        server.start()
        try {
            val settings = DesktopCloudTtsSettings(serverUrl = "http://127.0.0.1:${server.address.port}")
            DesktopCloudTtsSettings.write(context.prefs("cloud_tts"), settings)
            val first = SavedChapterKey(book.id, 0)
            val second = SavedChapterKey(book.id, 1)
            val third = SavedChapterKey(book.id, 2)
            val firstChapter = loadDesktopTtsChapter(book, 0)
            val store = DesktopSavedChapters(temporary.root)
            val downloads = DesktopChapterDownloads(store, library, context, this)
            val limit = try {
                assertNull(downloads.estimate(book, setOf(0, 2)))
                downloads.enqueue(book, listOf(2, 1, 0))
                withTimeout(10_000) { while (requests.get() < 4) delay(10) }
                assertEquals((wave.size + 32).toLong(), downloads.estimate(book, setOf(2)))
                val lowered = downloads.storage().usedBytes - 1
                downloads.setStorageLimit(lowered)
                withTimeout(10_000) { while (downloads.storage().limitBytes != lowered) delay(10) }
                releaseFourth.countDown()
                val paused = withTimeout(10_000) {
                    downloads.items.first { it[second]?.status == SavedChapterStatus.PAUSED_STORAGE }
                }
                assertEquals(1, paused[second]?.done)
                assertEquals(SavedChapterStatus.QUEUED, paused[third]?.status)
                assertEquals(SavedChapterStatus.READY, paused[first]?.status)
                assertArrayEquals(wave, store.open(book, firstChapter)?.invoke(firstChapter.utterances.first()))
                assertEquals(4, requests.get())
                lowered
            } finally {
                downloads.close()
            }

            val restarted = DesktopAppContext(temporary.root)
            val reopened = DesktopSavedChapters(temporary.root)
            val resuming = DesktopChapterDownloads(reopened, LibraryRepository(restarted), restarted, this)
            try {
                withTimeout(10_000) { resuming.items.first { it[second]?.status == SavedChapterStatus.PAUSED_STORAGE } }
                assertEquals(limit, resuming.storage().limitBytes)
                assertEquals(4, requests.get())
                resuming.setStorageLimit(null)
                withTimeout(10_000) { while (resuming.storage().limitBytes != null) delay(10) }
                resuming.enqueue(book, listOf(1))
                withTimeout(10_000) { resuming.items.first {
                    it[second]?.status == SavedChapterStatus.READY && it[third]?.status == SavedChapterStatus.READY
                } }
                assertEquals("Only the missing second-chapter part and chapter three are synthesized", 6, requests.get())
            } finally {
                resuming.close()
            }
        } finally {
            releaseFourth.countDown()
            server.stop(0)
        }
    }

    @Test fun interruptedPhysicalWriteDropsTemporaryBytesAndReusesCommittedPart() = runBlocking {
        val library = LibraryRepository(DesktopAppContext(temporary.root))
        val book = seed(library)
        val chapter = loadDesktopTtsChapter(book, 0)
        val wave = wave(160)
        var writes = 0
        val store = DesktopSavedChapters(temporary.root, writeBytes = { file, bytes ->
            if (bytes.size == wave.size + 32 && ++writes == 2) {
                file.writeBytes(bytes.copyOf(20))
                throw FileSystemException(file.path, null, "ENOSPC")
            }
            file.writeBytes(bytes)
        })
        val key = SavedChapterKey(book.id, 0)
        try {
            store.generate(book, chapter, "voice", null, { wave }, {})
            error("Expected a pause on ENOSPC")
        } catch (pause: SavedChapterStoragePause) {
            assertEquals("ENOSPC", (pause.cause as FileSystemException).reason)
        }
        assertEquals(1, store.item(key)?.done)
        assertEquals(0L, store.storage().temporaryBytes)
        val interrupted = File(store.storageRoots().single(), "${book.id}/0/.saving-interrupted.tmp")
        interrupted.writeBytes(ByteArray(12))
        val reopened = DesktopSavedChapters(temporary.root)
        assertEquals(12L, reopened.storage().temporaryBytes)
        assertEquals(1, reopened.recover().single().done)
        assertEquals(0L, reopened.storage().temporaryBytes)
        var resumed = 0
        reopened.generate(book, chapter, "voice", null, { resumed++; wave }, {})
        assertEquals(1, resumed)
        assertArrayEquals(wave, reopened.open(book, chapter)?.invoke(chapter.utterances.last()))
    }

    @Test fun oldPipelineCannotResumeOrReuseAnOldRebuildId() = runBlocking {
        val book = seed(LibraryRepository(DesktopAppContext(temporary.root)))
        val chapter = loadDesktopTtsChapter(book, 0)
        val store = DesktopSavedChapters(temporary.root)
        val oldId = UUID.randomUUID().toString()
        store.generate(book, chapter, "voice", oldId, { wave(160) }, {})
        val dir = File(store.storageRoots().single(), "${book.id}/0")
        val active = File(dir, "saved.json")
        active.writeText(org.json.JSONObject(active.readText()).put("pipeline", 3).toString())
        File(dir, "request.json").writeText(org.json.JSONObject().put("status", "RUNNING")
            .put("addedAt", book.addedAt).put("rebuildId", oldId).toString())

        val reopened = DesktopSavedChapters(temporary.root)
        val stale = reopened.recover().single()
        assertEquals(SavedChapterStatus.PARTIAL, stale.status)
        assertFalse(stale.playable)
        assertTrue(stale.bytes > 0)
        assertNull(stale.rebuildId)
        assertFalse(reopened.hasPublished(book.id, 0))
        assertNull(reopened.open(book, chapter))

        reopened.writeRequest(stale.copy(status = SavedChapterStatus.QUEUED, error = null))
        val queued = DesktopSavedChapters(temporary.root)
        val resumed = queued.recover().single()
        assertEquals(SavedChapterStatus.QUEUED, resumed.status)
        var requests = 0
        val fresh = wave(320)
        queued.generate(book, chapter, "voice", resumed.rebuildId, { requests++; fresh }, {})
        assertEquals(chapter.utterances.size, requests)
        val restarted = DesktopSavedChapters(temporary.root)
        assertEquals(SavedChapterStatus.READY, restarted.recover().single().status)
        assertArrayEquals(fresh, restarted.open(book, chapter)?.invoke(chapter.utterances.first()))
    }

    private suspend fun seed(library: LibraryRepository): Book {
        val root = File(library.booksDir, "book").apply { mkdirs() }
        File(root, "0.xhtml").writeText("<p>The first sentence. Here is the second.</p>")
        File(root, "1.xhtml").writeText("<p>The next chapter is not selected.</p>")
        File(root, "2.xhtml").writeText("<p>The third chapter is selected.</p>")
        val chapters = (0..2).map { Chapter("Chapter $it", "$it.xhtml") }
        return library.registerImportedBook(Book("book", "Fixture", "", root.path, null, chapters, 1L))
    }

    private fun wave(frames: Int): ByteArray {
        val format = AudioFormat(16_000f, 16, 1, true, false)
        val out = ByteArrayOutputStream()
        val input = AudioInputStream(ByteArrayInputStream(ByteArray(frames * 2)), format, frames.toLong())
        input.use { AudioSystem.write(it, AudioFileFormat.Type.WAVE, out) }
        return out.toByteArray()
    }
}
