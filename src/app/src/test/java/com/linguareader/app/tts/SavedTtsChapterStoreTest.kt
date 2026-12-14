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
        val savedCalls = backend.calls.size
        val failure = assertFailsWith<SavedTtsSpaceException> {
            store.save(book, first, backend, "engine", { "after" }, old.bytes, replace = true)
        }
        // 配额已满时在合成前失败：预检没有具体金额（additionalBytes = 0），用 quotaExceeded 区分；
        // 不再合成新音色，也不让旧版本被替换或删除。
        assertTrue(failure.quotaExceeded)
        assertEquals(0L, failure.additionalBytes)
        assertEquals(savedCalls, backend.calls.size, "配额已满的重建不应再调用 backend 合成")
        assertTrue(store.list(book.id).single().ready)
        assertTrue(assertNotNull(store.open(book.id, first)?.fileFor(0, 0)).readText().contains("before"))
        store.save(book, first, backend, "engine", { "ignored on resume" }, old.bytes * 2 + 1024)
        assertTrue(assertNotNull(store.open(book.id, first)?.fileFor(0, 0)).readText().contains("after"))
        assertEquals(first.utterances.size, store.list(book.id).single().done)
        assertEquals(savedCalls + first.utterances.size, backend.calls.size)
    }

    @Test fun finalTrimProtectsPlayingChapterAndEvictsAnotherOrdinaryUnit() = runBlocking<Unit> {
        val playback = TtsAudioCache(app).forCurrentProfile()
        val now = System.currentTimeMillis()
        fun seed(bookId: String, chapter: Int, age: Long): File =
            playback.fileFor(bookId, chapter, 0, 0, "v", "engine").apply {
                parentFile!!.mkdirs()
                writeBytes(ByteArray(400))
                setLastModified(now - age)
            }

        val playing = seed("playing-book", 1, 120_000)
        val newer = seed("other-book", 2, 60_000)
        val guarded = SavedTtsChapterStore(app, playingChapter = { "playing-book" to 1 },
            hasAudioTrack = { it.readText().startsWith("audio:") })
        // 保存章字节计入 limit；limit 取在「淘汰一个 400 字节单元就够」的区间内，
        // 这样保护栏生效时淘汰另一章、不生效时淘汰更旧的播放章，二者可区分。
        val savedBytes = "audio:default:A separate sentence.".length.toLong()
        val limit = 500L
        assertTrue(limit > 400 + savedBytes && limit < 800 + savedBytes)
        val saved = guarded.save(book, second, Backend(), "engine", { "default" }, limit)
        assertTrue(saved.ready)
        assertEquals(savedBytes, saved.bytes)
        assertNotNull(guarded.open(book.id, second))
        assertTrue(playing.isFile, "正在播放的普通缓存不能被保存结束的 trim 淘汰")
        assertFalse(newer.exists(), "另一章（更新但未受保护）应被淘汰")

        guarded.delete(book.id, second.chapterIndex)
        playback.clearAll()
        val oldest = seed("playing-book", 1, 120_000)
        val newest = seed("other-book", 2, 60_000)
        val unguarded = SavedTtsChapterStore(app, playingChapter = { null },
            hasAudioTrack = { it.readText().startsWith("audio:") })
        val savedAgain = unguarded.save(book, second, Backend(), "engine", { "default" }, limit)
        assertTrue(savedAgain.ready)
        assertEquals(savedBytes, savedAgain.bytes)
        assertFalse(oldest.exists(), "无播放章时最旧的单元先被淘汰")
        assertTrue(newest.isFile, "更新的单元应保留")
    }

    @Test fun quotaFailurePreservesSynthesizedAudioForRetryWithoutRebilling() = runBlocking<Unit> {
        val backend = Backend()
        val store = store()
        // limit 小于唯一一段的字节数：首段合成成功但保存时才发现超限。
        val quotaFailure = assertFailsWith<SavedTtsSpaceException> {
            store.save(book, second, backend, "engine", { "one" }, 1)
        }
        assertTrue(quotaFailure.quotaExceeded)
        assertTrue(quotaFailure.additionalBytes > 0)
        assertEquals(1, backend.calls.size)
        val retry = assertFailsWith<SavedTtsSpaceException> {
            store.save(book, second, backend, "engine", { "one" }, 1)
        }
        assertTrue(retry.quotaExceeded)
        assertEquals(quotaFailure.additionalBytes, retry.additionalBytes)
        assertEquals(1, backend.calls.size, "同 limit 重试应复用保留的已合成音频")
        val done = store.save(book, second, backend, "engine", { "one" }, 10_000)
        assertTrue(done.ready)
        assertEquals(1, backend.calls.size, "调高上限后重试也不应重复调用 backend")
        assertEquals("audio:one:A separate sentence.", assertNotNull(store.open(book.id, second)?.fileFor(0, 0)).readText())
    }

    @Test fun fullQuotaFailsBeforeSynthesisAndKeepsExistingSavedChapter() = runBlocking<Unit> {
        val backend = Backend()
        val store = store()
        val existing = store.save(book, first, backend, "engine", { "one" }, 0)
        assertEquals(first.utterances.size, backend.calls.size)
        val failure = assertFailsWith<SavedTtsSpaceException> {
            store.save(book, second, backend, "engine", { "two" }, existing.bytes)
        }
        assertTrue(failure.quotaExceeded)
        assertEquals(0L, failure.additionalBytes)
        assertEquals(first.utterances.size, backend.calls.size, "已有保存章占满配额时，换章保存应在合成前失败")
        assertTrue(store.list(book.id).single { it.chapterIndex == first.chapterIndex }.ready)
        val offline = assertNotNull(store.open(book.id, first))
        assertEquals("audio:one:The street is quiet.", offline.fileFor(0, 0)?.readText())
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

    @Test fun hasPublishedMatchesReadyAndOpenForCorruptMissingAndEditedChapters() = runBlocking<Unit> {
        val backend = Backend()
        val store = store()
        store.save(book, first, backend, "engine", { "one" }, 0)
        assertTrue(store.hasPublished(book.id, first.chapterIndex))
        assertTrue(store.hasPublished(book.id, first))
        val dir = TtsAudioCache(app).forCurrentProfile().savedDirectory(book.id, first.chapterIndex)
        val segment = File(dir, "audio").listFiles().orEmpty().first { it.extension == "mp3" }
        assertTrue(segment.delete())
        assertFalse(store.hasPublished(book.id, first.chapterIndex), "缺段时不能仅凭 ACTIVE 文件就报告已发布")
        assertFalse(store.list(book.id).single().ready)
        assertNull(store.open(book.id, first))

        store.save(book, first, backend, "engine", { "one" }, 0)
        assertTrue(store.hasPublished(book.id, first.chapterIndex))
        assertTrue(store.hasPublished(book.id, first))
        assertEquals(3, backend.calls.size)

        val active = File(dir, "saved-v${com.linguareader.shared.tts.TtsPipelineContract.VERSION}.json")
        val valid = active.readText()
        active.writeText("{not valid json")
        assertFalse(store.hasPublished(book.id, first.chapterIndex), "损坏的 ACTIVE 清单不能报告已发布")
        assertFalse(store.list(book.id).single().ready)
        assertNull(store.open(book.id, first))
        active.writeText(valid)
        assertTrue(store.hasPublished(book.id, first.chapterIndex))

        val edited = first.copy(blocks = listOf("Different text."))
        assertTrue(store.hasPublished(book.id, first.chapterIndex), "结构性判定不看章节文本，仍与 list().ready 一致")
        assertFalse(store.hasPublished(book.id, edited), "内容不匹配时章节级判定与 open 一致为 false")
        assertFalse(store.matchesContent(book.id, edited))
        assertNull(store.open(book.id, edited))
    }

    @Test fun emptySpeechIsRejectedWithTypedException() = runBlocking<Unit> {
        val backend = Backend()
        val empty = TtsChapter(0, "Empty", emptyList())
        assertFailsWith<SavedTtsNoSpeechException> {
            store().save(book, empty, backend, "engine", { "one" }, 0)
        }
        assertTrue(backend.calls.isEmpty())
    }
}
