package com.linguareader.app.tts

import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.linguareader.app.ai.BookContextProfile
import com.linguareader.app.ai.BookGlossaryRepository
import com.linguareader.app.ai.CharacterProfile
import com.linguareader.app.ai.ContextTerm
import com.linguareader.shared.data.Book
import com.linguareader.shared.data.Chapter
import com.linguareader.shared.tts.TtsChapter
import com.linguareader.shared.tts.TtsPlaybackEngine
import com.linguareader.shared.tts.TtsSynthesizerListener
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/** Measures cold-cache random clicks through the playback engine and Android MediaPlayer. */
@RunWith(AndroidJUnit4::class)
class RandomClickPlaybackInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun meanTimeFromRandomClickToPlaybackStart() {
        val blocks = List(54) { "编号${it.toString().padStart(2, '0')}的观测记录已经写好。" }
        val chapter = TtsChapter(0, "Benchmark", blocks)
        assertEquals(blocks.size, chapter.utterances.size)
        val random = Random(151)
        val blockIndices = blocks.indices.shuffled(random).take(16)
        val samples = blockIndices.map { index ->
            val block = blocks[index]
            measureClick(chapter, block, random.nextInt(block.length))
        }
        val mean = String.format(Locale.ROOT, "%.1f", samples.average())
        val report = "meanMs=$mean samplesMs=$samples blockIndices=$blockIndices fakeRequestMs=$SYNTHESIS_MS"
        Log.i(TAG, report)
        instrumentation.sendStatus(0, Bundle().apply { putString("stream", "\n$TAG $report\n") })
    }

    @Test
    fun namedMiMoSpeakersPlayInTheirAssignedVoicesFromTheClickedPosition() {
        val blocks = listOf(
            "雨停了，屋里静了下来。",
            "林舟说：“明天一早，我在桥边等你。”",
            "苏雨答道：“好，我会把地图带上。”",
            "林舟说：“记得带一把伞。”"
        )
        val chapter = TtsChapter(0, "Roles", blocks, SpeakerRuleTagger.tag(blocks))
        val settings = CloudTtsSettings(mode = TtsEngineMode.MIMO)
        val roster = MultiVoiceSupport.observedCharacters(chapter)
        assertEquals(setOf("林舟", "苏雨"), roster.map { it.name }.toSet())
        val map = VoiceAssigner.assign(
            bookId = "roles",
            characters = roster,
            library = VoiceLibraryLoader.load(context, settings),
            narratorLanguages = MultiVoiceSupport.NARRATOR_LANGUAGES,
            reserved = MultiVoiceSupport.reservedVoices(settings),
            preferredNarrators = MultiVoiceSupport.mimoNarrators(settings)
        )
        val narrator = checkNotNull(map.narratorFor(TtsLanguage.CHINESE))
        val lin = checkNotNull(map.voiceFor("林舟"))
        val su = checkNotNull(map.voiceFor("苏雨"))
        assertEquals(3, setOf(narrator, lin, su).size)
        val resolve: (String, String, String) -> String? = { _, speaker, text ->
            map.voiceFor(speaker, TtsLanguage.of(text))
        }
        for ((index, voice) in listOf(narrator, lin, su, lin).withIndex()) {
            val block = blocks[index]
            val offset = block.indexOf('“').plus(1)
            measureClick(chapter, block, offset, resolve, voice)
        }
    }

    @Test
    fun mergedCharacterNamesPlayInTheSamePinnedMiMoVoice() {
        val id = "alias-playback-${UUID.randomUUID()}"
        val glossary = BookGlossaryRepository(context)
        val voiceMaps = MultiVoiceSupport.voiceMapRepository(context)
        val settings = CloudTtsSettings(mode = TtsEngineMode.MIMO)
        val library = VoiceLibraryLoader.load(context, settings)
        val canonical = CharacterProfile("周明", language = "zh")
        val alias = CharacterProfile("老周", language = "zh")
        val legacy = BookContextProfile(
            bookId = id,
            bookTitle = "Alias fixture",
            characters = listOf(ContextTerm("周明"), ContextTerm("老周")),
            characterProfiles = listOf(canonical, alias)
        )
        try {
            val merged = runBlocking {
                glossary.importFromProfile(id, legacy)
                voiceMaps.ensureFor(id, library)
                voiceMaps.lock(id, alias.name, "白桦")
                val normalized = BookContextProfile.fromJson(
                    legacy.copy(
                        characterProfiles = listOf(canonical.copy(aliases = listOf(alias.name)), alias)
                    ).toJson()
                )
                glossary.importFromProfile(id, normalized)
                checkNotNull(voiceMaps.ensureFor(id, library))
            }
            assertEquals(setOf(canonical.name), merged.characterVoice.keys)
            assertEquals("白桦", merged.voiceFor(canonical.name))
            assertEquals("白桦", merged.voiceFor(alias.name))
            assertTrue(merged.isLocked(BookVoiceMap.keyOf(canonical.name)))
            val blocks = listOf("周明说：“请把灯点亮。”", "老周说：“我们马上出发。”")
            val chapter = TtsChapter(0, "Alias fixture", blocks, SpeakerRuleTagger.tag(blocks))
            assertEquals(setOf(canonical.name, alias.name), MultiVoiceSupport.observedCharacters(chapter)
                .map { it.name }.toSet())
            for (block in blocks) {
                measureClick(
                    chapter, block, block.indexOf('“') + 1,
                    { _, speaker, text -> merged.voiceFor(speaker, TtsLanguage.of(text)) },
                    expectedVoice = "白桦"
                )
            }
        } finally {
            glossary.delete(id)
            voiceMaps.delete(id)
        }
    }

    private fun measureClick(
        chapter: TtsChapter,
        block: String,
        offset: Int,
        resolve: (String, String, String) -> String? = { _, _, _ -> null },
        expectedVoice: String? = null
    ): Double {
        val book = Book(
            id = "random-click-${UUID.randomUUID()}",
            title = "Random click benchmark",
            author = "",
            extractedDir = context.filesDir.path,
            coverRelativePath = null,
            chapters = listOf(Chapter(chapter.title, "benchmark.html")),
            addedAt = 0L
        )
        val backend = FixtureBackend()
        val completed = CountDownLatch(1)
        var clickedAt = 0L
        var startedAt = 0L
        var startedId: String? = null
        var completedId: String? = null
        var errorId: String? = null
        var expectedId: String? = null
        var expectedText = ""
        val engine = TtsPlaybackEngine(
            synthesizerFactory = { listener ->
                CloudTtsSynthesizer(context, backend, object : TtsSynthesizerListener by listener {
                    override fun onStart(utteranceId: String) {
                        startedAt = SystemClock.elapsedRealtimeNanos()
                        startedId = utteranceId
                        listener.onStart(utteranceId)
                    }

                    override fun onDone(utteranceId: String) {
                        completedId = utteranceId
                        completed.countDown()
                    }

                    override fun onError(utteranceId: String) {
                        errorId = utteranceId
                        completed.countDown()
                    }
                }, resolve)
            },
            chapterLoader = { _, _ -> chapter },
            isSystemEngine = { false },
            onChapterRequest = {},
            onBookSwitched = {},
            onProgressSave = { _, _, _ -> },
            onState = {},
            readerLoadedChapterFor = { chapter.chapterIndex },
            voiceForSpeaker = resolve
        )
        try {
            instrumentation.runOnMainSync {
                clickedAt = SystemClock.elapsedRealtimeNanos()
                val (sentence, segment) = checkNotNull(chapter.utteranceAt(block, offset))
                expectedText = chapter.segmentsOf(sentence)[segment].text
                expectedId = "${book.id}:${chapter.chapterIndex}:$sentence:$segment:1"
                engine.startPlayback(book, chapter.chapterIndex, sentence, segment)
            }
            assertTrue("Timed out for $expectedId", completed.await(15, TimeUnit.SECONDS))
            assertNull("MediaPlayer failed for $errorId", errorId)
            assertEquals(expectedId, startedId)
            assertEquals(expectedId, completedId)
            if (expectedVoice != null) assertEquals(expectedVoice, backend.voices[expectedText])
            assertTrue("Missing playback timestamp for $expectedId", startedAt > clickedAt)
            return (startedAt - clickedAt) / 1_000_000.0
        } finally {
            instrumentation.runOnMainSync { engine.shutdown() }
            backend.close()
            runBlocking { TtsAudioCache(context).deleteBookData(book) }
        }
    }

    private class FixtureBackend : CloudTtsBackend {
        private var closed = false
        val voices = ConcurrentHashMap<String, String>()

        override fun isConfigured(): Boolean = true

        override fun voiceFor(text: String): String = "random-click-benchmark"

        override suspend fun synthesize(text: String, voice: String, outputFile: File): Result<Unit> {
            delay(SYNTHESIS_MS)
            return synchronized(this) {
                runCatching {
                    check(!closed)
                    writeAudioAtomically(outputFile) { it.writeBytes(TEST_WAV) }
                    voices[text] = voice
                }
            }
        }

        @Synchronized
        fun close() {
            closed = true
        }
    }

    private companion object {
        const val TAG = "RandomClickTts"
        const val SYNTHESIS_MS = 140L
        const val SAMPLE_RATE = 16_000
        const val PCM_BYTES = SAMPLE_RATE / 4 * Short.SIZE_BYTES
        val TEST_WAV: ByteArray = ByteBuffer.allocate(44 + PCM_BYTES).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray(Charsets.US_ASCII)).putInt(36 + PCM_BYTES)
            .put("WAVEfmt ".toByteArray(Charsets.US_ASCII)).putInt(16).putShort(1).putShort(1)
            .putInt(SAMPLE_RATE).putInt(SAMPLE_RATE * Short.SIZE_BYTES).putShort(2).putShort(16)
            .put("data".toByteArray(Charsets.US_ASCII)).putInt(PCM_BYTES)
            .array()
    }
}
