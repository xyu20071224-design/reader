package com.linguareader.app.tts

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.linguareader.app.ai.BookContextProfile
import com.linguareader.app.ai.BookGlossaryRepository
import com.linguareader.app.ai.CharacterProfile
import com.linguareader.app.ai.ContextTerm
import com.linguareader.shared.tts.SentenceSplitter
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * MiMo-V2.5-TTS backend contract (docs 2026-07): OpenAI-compatible
 * chat/completions, `api-key` header, assistant message carries the text to
 * synthesize, user message carries the style instruction or voice-design
 * prompt, audio returns as base64 in choices[0].message.audio.data.
 *
 * Voice ids are three kinds: preset (bare id), designed (mimo-design:<key>)
 * and cloned (mimo-clone:<key>); the design/clone routing is what makes
 * role-specific voices beyond the presets possible.
 */
@RunWith(RobolectricTestRunner::class)
class MiMoTtsBackendTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun settings() = CloudTtsSettings(
        mode = TtsEngineMode.MIMO,
        mimoApiKey = "test-key",
        mimoModel = "mimo-v2.5-tts",
        mimoZhVoice = "mimo_default",
        mimoEnVoice = "Mia"
    )

    @Test
    fun `preset voice request carries model assistant text and wav voice`() {
        val body = JSONObject(
            MiMoTtsBackend.buildRequestBody(
                text = "Hello world.",
                voice = "Mia",
                styleInstruction = ""
            )
        )
        assertEquals("mimo-v2.5-tts", body.getString("model"))
        val messages = body.getJSONArray("messages")
        // No style instruction -> no user message; the assistant message is the text.
        assertEquals(1, messages.length())
        assertEquals("assistant", messages.getJSONObject(0).getString("role"))
        assertEquals("Hello world.", messages.getJSONObject(0).getString("content"))
        assertEquals("wav", body.getJSONObject("audio").getString("format"))
        assertEquals("Mia", body.getJSONObject("audio").getString("voice"))
    }

    @Test
    fun `preset voice with style instruction puts the instruction in the user message`() {
        val body = JSONObject(
            MiMoTtsBackend.buildRequestBody(
                text = "Good news!",
                voice = "Mia",
                styleInstruction = "Bright, bouncy, fast pace, rising pitch at the end."
            )
        )
        val messages = body.getJSONArray("messages")
        assertEquals(2, messages.length())
        assertEquals(
            "Bright, bouncy, fast pace, rising pitch at the end.",
            messages.getJSONObject(0).getString("content")
        )
        assertEquals("Good news!", messages.getJSONObject(1).getString("content"))
    }

    @Test
    fun `spoken dialogue omits single quote delimiters and preserves word apostrophes`() = runBlocking {
        val style = "Say 'dialogue' softly."
        val backend = MiMoTtsBackend(settings().copy(mimoStyleInstruction = style), context)
        val lines = listOf(
            "'I'm sure O’Brien won't go,' said Alice's sister." to
                "I'm sure O’Brien won't go, said Alice's sister.",
            "‘I don’t know,’ he said." to "I don’t know, he said.",
            "她说‘走吧’，我说'好'。" to "她说走吧，我说好。",
            "'tis a song from the ’90s." to "'tis a song from the ’90s."
        )
        for ((original, spoken) in lines) {
            val messages = JSONObject(backend.requestBodyFor(original, "Mia")).getJSONArray("messages")
            assertEquals(style, messages.getJSONObject(0).getString("content"))
            assertEquals("assistant", messages.getJSONObject(1).getString("role"))
            assertEquals(original, spoken, messages.getJSONObject(1).getString("content"))
        }
    }

    @Test
    fun `spoken symbols retain sentence rhythm numbers units and operators`() = runBlocking {
        val backend = MiMoTtsBackend(settings(), context)
        fun content(body: String) = JSONObject(body).getJSONArray("messages").getJSONObject(0).getString("content")
        val unchanged = listOf(
            "Wait… really?", "先等等——我还没说完。", "Read (this aside).",
            "3.14", "12:30", "50%", "C++", "\$20", "+", "=", "*", "50% × 2", "5′ 10″"
        )
        for (text in unchanged) {
            assertEquals(text, text, content(backend.requestBodyFor(text, "Mia")))
        }
        assertEquals("Choose 6 or 7.", content(backend.requestBodyFor("Choose '6' or '7'.", "Mia")))
        assertEquals("6′ 2″", content(backend.requestBodyFor("6' 2\"", "Mia")))
        assertEquals("身高6′ 2″。", content(backend.requestBodyFor("身高6' 2\"。", "Mia")))
    }

    @Test
    fun `measurement units survive a long sentence cut between feet and inches`() {
        val backend = MiMoTtsBackend(settings(), context)
        val prefix = "a".repeat(SentenceSplitter.TTS_MAX_SENTENCE_CHARS - 3)
        val block = "$prefix 6' 2\" tall."
        val chapter = TtsChapter(0, "Measurements", listOf(block))
        val spoken = chapter.utterances.map { part ->
            backend.spokenText(backend.sourceText(part.text, block, part.offset))
        }
        assertEquals(listOf("$prefix 6′", "2″ tall."), spoken)
    }

    @Test
    fun `layout only segments produce playable silence without contacting MiMo`() = runBlocking {
        val backend = MiMoTtsBackend(settings(), context)
        val silent = listOf(
            "'", "‘", "’", "’.", ".", "。", "\"", "“”", "＇", "＂", "「」", "『』", "«»",
            "...", "……", "——", "* * *", "*\u00a0*\u00a0*", "-\u202f-\u202f-", "※", "()", "（）", "‘——’"
        )
        for ((index, text) in silent.withIndex()) {
            val output = File(context.cacheDir, "quote-silence-$index.wav")
            // A request for this unregistered clone would fail locally before opening a connection.
            backend.synthesize(text, "mimo-clone:absent-test-sample", output).getOrThrow()
            val bytes = output.readBytes()
            assertTrue(text, bytes.size > 44)
            val wav = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals("RIFF", String(bytes, 0, 4, Charsets.US_ASCII))
            assertEquals(bytes.size - 8, wav.getInt(4))
            assertEquals("WAVE", String(bytes, 8, 4, Charsets.US_ASCII))
            assertEquals("fmt ", String(bytes, 12, 4, Charsets.US_ASCII))
            assertEquals(16, wav.getInt(16))
            assertEquals(1, wav.getShort(20).toInt()) // PCM
            val channels = wav.getShort(22).toInt()
            val frameSize = wav.getShort(32).toInt()
            assertTrue(channels > 0 && wav.getInt(24) > 0)
            assertEquals(16, wav.getShort(34).toInt())
            assertEquals(channels * 2, frameSize)
            assertEquals("data", String(bytes, 36, 4, Charsets.US_ASCII))
            assertEquals(bytes.size - 44, wav.getInt(40))
            assertEquals(0, (bytes.size - 44) % frameSize)
            assertTrue(text, (44 until bytes.size).all { bytes[it] == 0.toByte() })
        }
    }

    @Test
    fun `designed voice selects voicedesign model and drops the preset voice field`() {
        val body = JSONObject(
            MiMoTtsBackend.buildRequestBody(
                text = "台词",
                voice = "mimo-design:gandalf",
                styleInstruction = "苍老、低沉、语速极慢的智者嗓音"
            )
        )
        assertEquals("mimo-v2.5-tts-voicedesign", body.getString("model"))
        val messages = body.getJSONArray("messages")
        assertEquals(2, messages.length())
        assertEquals("苍老、低沉、语速极慢的智者嗓音", messages.getJSONObject(0).getString("content"))
        assertEquals("台词", messages.getJSONObject(1).getString("content"))
        // audio carries only the format for designed voices.
        val audio = body.getJSONObject("audio")
        assertEquals("wav", audio.getString("format"))
        assertFalse(audio.has("voice"))
    }

    @Test
    fun `saved character context reaches MiMo voice design with the original line`() = runBlocking {
        val bookId = "voice-profile"
        val description = "年轻女声，音色清亮，语速紧凑，句尾干脆。"
        val text = "别再往前走了。"
        val profile = BookContextProfile(
            bookId = bookId,
            bookTitle = "Fixture",
            characters = listOf(ContextTerm("林夏", "")),
            characterProfiles = listOf(CharacterProfile("林夏", language = "zh", voiceDesign = description))
        )
        val glossary = BookGlossaryRepository(context)
        assertTrue(glossary.importFromProfile(bookId, profile))
        assertFalse(glossary.importFromProfile(bookId, profile))
        val map = checkNotNull(MultiVoiceSupport.voiceMapRepository(context).ensureFor(
            bookId, VoiceLibraryLoader.load(context, settings())
        ))
        val voice = checkNotNull(map.voiceFor("林夏"))
        assertTrue(ContextVoiceDesign.isVoiceId(voice))
        val backend = MiMoTtsBackend(settings().copy(mimoStyleInstruction = "此为全局朗读风格"), context)
        val body = JSONObject(backend.requestBodyFor(text, voice))
        assertEquals(MiMoTtsBackend.MODEL_VOICE_DESIGN, body.getString("model"))
        val messages = body.getJSONArray("messages")
        assertEquals("user", messages.getJSONObject(0).getString("role"))
        assertEquals(description, messages.getJSONObject(0).getString("content"))
        assertEquals("assistant", messages.getJSONObject(1).getString("role"))
        assertEquals(text, messages.getJSONObject(1).getString("content"))
        assertFalse(body.getJSONObject("audio").has("voice"))
    }

    @Test
    fun `cloned voice selects voiceclone model and passes the sample as data uri`() {
        val body = JSONObject(
            MiMoTtsBackend.buildRequestBody(
                text = "Hello.",
                voice = "mimo-clone:dumbledore",
                styleInstruction = "",
                sampleDataUri = "data:audio/mpeg;base64,AAAA"
            )
        )
        assertEquals("mimo-v2.5-tts-voiceclone", body.getString("model"))
        val messages = body.getJSONArray("messages")
        assertEquals(1, messages.length())
        assertEquals("Hello.", messages.getJSONObject(0).getString("content"))
        assertEquals("data:audio/mpeg;base64,AAAA", body.getJSONObject("audio").getString("voice"))
    }

    @Test
    fun `designed voice without prompt is rejected`() {
        val thrown = runCatching {
            MiMoTtsBackend.buildRequestBody(text = "x", voice = "mimo-design:gandalf")
        }.exceptionOrNull()
        assertNotNull(thrown)
    }

    @Test
    fun `audio base64 is decoded from the chat completion response`() {
        val encoded = android.util.Base64.encodeToString("RIFF-WAV-BYTES".toByteArray(), android.util.Base64.DEFAULT)
        val json = """{"choices":[{"message":{"audio":{"data":"$encoded"}}}]}"""
        val bytes = MiMoTtsBackend.decodeAudioData(json)
        assertEquals("RIFF-WAV-BYTES", bytes.toString(Charsets.UTF_8))
    }

    @Test
    fun `malformed responses fail loudly`() {
        assertTrue(runCatching { MiMoTtsBackend.decodeAudioData("{}") }.isFailure)
        assertTrue(
            runCatching {
                MiMoTtsBackend.decodeAudioData("""{"choices":[{"message":{}}]}""")
            }.isFailure
        )
    }

    @Test
    fun `voiceFor routes chinese to the zh preset and everything else to the en preset`() {
        val backend = MiMoTtsBackend(settings(), context)
        assertEquals("mimo_default", backend.voiceFor("你好，世界。"))
        assertEquals("Mia", backend.voiceFor("Hello world."))
        assertTrue(backend.isConfigured())
    }

    @Test
    fun `model selection follows the voice kind`() {
        assertEquals(MiMoTtsBackend.MODEL_VOICE_DESIGN, MiMoTtsBackend.modelForVoice("mimo-design:a"))
        assertEquals(MiMoTtsBackend.MODEL_VOICE_CLONE, MiMoTtsBackend.modelForVoice("mimo-clone:b"))
        // M4：音色包的克隆音色走同一个模型分支（样本来自包目录）
        assertEquals(MiMoTtsBackend.MODEL_VOICE_CLONE, MiMoTtsBackend.modelForVoice("pack:voices-1/hero"))
        assertEquals("mimo-v2.5-tts", MiMoTtsBackend.modelForVoice("Mia"))
    }

    @Test
    fun roleSegmentedMeasurementsRetainBothUnitsAndFollowingWords() {
        val backend = MiMoTtsBackend(settings(), context)
        fun spokenParts(block: String): List<String> {
            val speakers = SentenceSplitter.split(block).map { "Alice" }
            val chapter = TtsChapter(0, "Measurements", listOf(block), speakers)
            return chapter.utterances.map { part ->
                assertEquals(part.text, block.substring(part.offset, part.offset + part.text.length))
                backend.spokenText(backend.sourceText(part.text, block, part.offset))
            }
        }

        assertEquals(listOf("He stands 6′ 2″ tall."), spokenParts("He stands 6' 2\" tall."))
        val height = spokenParts("He stands 6' 2\" tall. Then she said \"Go\".").joinToString("")
        assertTrue(height, Regex("""6′\s*2″\s*tall""").containsMatchIn(height))
        assertEquals(1, height.count { it == '′' })
        assertEquals(1, height.count { it == '″' })
        assertTrue(height, height.contains("Then she said"))
        assertTrue(height, height.contains("Go"))
        assertEquals(listOf("1′ 1″"), spokenParts("1' 1\""))
        // A forced text boundary can still separate an inch mark from its number.
        val block = "1' 1\""
        assertEquals("1′ 1″", backend.sourceText(block.dropLast(1), block, 0))
        assertEquals("", backend.sourceText("\"", block, block.lastIndex))
        assertEquals(listOf("She said", "\"2\"", ""), spokenParts("She said \"2\"."))
    }
}
