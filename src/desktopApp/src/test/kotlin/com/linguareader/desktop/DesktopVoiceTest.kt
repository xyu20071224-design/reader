package com.linguareader.desktop

import com.linguareader.shared.data.Book
import com.linguareader.shared.data.LibraryRepository
import com.linguareader.shared.packs.AudioChapter
import com.linguareader.shared.packs.PackFileEntry
import com.linguareader.shared.packs.PackHasher
import com.linguareader.shared.packs.PackManifest
import com.linguareader.shared.packs.PackPayload
import com.linguareader.shared.packs.PackType
import com.linguareader.shared.tts.TtsCacheKey
import com.linguareader.shared.tts.TtsPlaybackState
import com.linguareader.shared.tts.TtsPipelineContract
import com.linguareader.shared.tts.TtsSynthesizerListener
import com.linguareader.shared.tts.TtsUtterance
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.json.JSONObject
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.sound.sampled.AudioSystem
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

class DesktopVoiceTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun decodedPlaybackPreservesPitchAndStereoFramesAtEachRate() {
        val sampleRate = 24_000
        val frequencies = listOf(183, 397)
        val frames = sampleRate * 3
        val input = ByteArray(frames * 4)
        for (frame in 0 until frames) {
            frequencies.forEachIndexed { channel, frequency ->
                val value = (12_000 * sin(2 * PI * frequency * frame / sampleRate)).roundToInt()
                val offset = frame * 4 + channel * 2
                input[offset] = value.toByte()
                input[offset + 1] = (value shr 8).toByte()
            }
        }
        assertTrue(input === stretchDesktopPcm(input, 2, sampleRate.toFloat(), 1f))
        for (rate in listOf(0.5f, 0.75f, 1.25f, 1.5f, 1.75f, 2f)) {
            val output = stretchDesktopPcm(input, 2, sampleRate.toFloat(), rate)
            val outputFrames = (frames / rate).roundToInt()
            assertEquals(outputFrames * 4, output.size)
            frequencies.forEachIndexed { channel, frequency ->
                var crossings = 0
                var previous = 0
                for (frame in 0 until outputFrames) {
                    val offset = frame * 4 + channel * 2
                    val sample = (output[offset].toInt() and 0xff) or (output[offset + 1].toInt() shl 8)
                    if (previous < 0 && sample >= 0) crossings++
                    previous = sample
                }
                val measured = crossings * sampleRate.toDouble() / outputFrames
                assertEquals("channel $channel at ${rate}x", frequency.toDouble(), measured, frequency * 0.03)
            }
        }
    }

    @Test fun ratePersistsAcrossFreshDesktopContexts() {
        val home = temporary.newFolder()
        val context = DesktopAppContext(home)
        val first = createDesktopTtsEngine(context, LibraryRepository(context)) {}
        try {
            first.setRate(1.75f)
        } finally {
            first.shutdown()
        }

        val reopened = DesktopAppContext(home)
        val states = mutableListOf<TtsPlaybackState>()
        val second = createDesktopTtsEngine(reopened, LibraryRepository(reopened), onState = { states.add(it) })
        try {
            assertEquals(1.75f, second.currentSpeechRate)
            assertEquals(1.75f, states.last().speechRate)
        } finally {
            second.shutdown()
        }
    }

    @Test fun rolesAreBookAndProviderScopedAndFallBackToDialogue() {
        val roles = DesktopCharacterVoices(temporary.newFolder())
        roles.save("first", DesktopTtsProvider.MIMO, mapOf("Alice" to "Mia", "dialogue" to "mimo_default"))
        assertEquals("Mia", roles.voiceForSpeaker("first", " ALICE ", DesktopTtsProvider.MIMO))
        assertEquals("mimo_default", roles.voiceForSpeaker("first", "Bob", DesktopTtsProvider.MIMO))
        assertNull(roles.voiceForSpeaker("first", "narrator", DesktopTtsProvider.MIMO))
        assertNull(roles.voiceForSpeaker("second", "Alice", DesktopTtsProvider.MIMO))
        assertNull(roles.voiceForSpeaker("first", "Alice", DesktopTtsProvider.OPENAI))
        assertNull(DesktopCharacterVoices(temporary.newFolder()).voiceForSpeaker("first", "Alice", DesktopTtsProvider.MIMO))
    }

    @Test fun deletingBookRemovesOnlyItsProfileAssignments() = runBlocking {
        val directory = temporary.newFolder()
        val roles = DesktopCharacterVoices(directory)
        val otherProfile = DesktopCharacterVoices(temporary.newFolder())
        val assignments = mapOf("Alice" to "Mia")
        roles.save("target", DesktopTtsProvider.MIMO, assignments)
        roles.save("other", DesktopTtsProvider.MIMO, assignments)
        otherProfile.save("target", DesktopTtsProvider.MIMO, assignments)

        roles.deleteBookData(Book(
            id = "target", title = "Target", author = "", extractedDir = directory.path,
            coverRelativePath = null, chapters = emptyList(), addedAt = 0L
        ))

        assertNull(roles.voiceForSpeaker("target", "Alice", DesktopTtsProvider.MIMO))
        assertEquals("Mia", roles.voiceForSpeaker("other", "Alice", DesktopTtsProvider.MIMO))
        assertEquals("Mia", otherProfile.voiceForSpeaker("target", "Alice", DesktopTtsProvider.MIMO))
    }

    @Test fun settingsKeepLegacyServerAndSeparateProviderCredentials() {
        val prefs = DesktopAppContext(temporary.newFolder()).prefs("cloud_tts")
        prefs.putString("server_url", "http://localhost:8000")
        prefs.putString("server_token", "local")
        assertEquals(DesktopTtsProvider.SERVER, DesktopCloudTtsSettings.fromPrefs(prefs).provider)
        assertEquals("local", DesktopCloudTtsSettings.fromPrefs(prefs).serverToken)
        val openAi = DesktopCloudTtsSettings.fromPrefs(prefs, DesktopTtsProvider.OPENAI).copy(serverToken = "openai")
        DesktopCloudTtsSettings.write(prefs, openAi)
        assertEquals(openAi, DesktopCloudTtsSettings.fromPrefs(prefs))
        assertEquals("local", DesktopCloudTtsSettings.fromPrefs(prefs, DesktopTtsProvider.SERVER).serverToken)
        assertEquals(openAi.profileIdentity(), openAi.copy(serverToken = "renewed").profileIdentity())
    }

    @Test fun installedPackResolvesItsChapterAndSegmentsWithoutAProvider() = runBlocking {
        val home = temporary.newFolder()
        val repository = DesktopPackRepository(home)
        val index = DesktopPackAudio(repository)
        assertFalse(index.hasBook("book"))
        val engine = "server"
        val voice = "voice"
        val bytes = byteArrayOf(23, 33, 42)
        val path = "audio/1/" + TtsCacheKey.segmentDir(engine, voice) + "/" + TtsCacheKey.fileName(4, 2)
        val digest = DesktopPackFixtures.sha(bytes)
        val tree = PackHasher.treeSha256("audio/1", mapOf(path to digest))
        val manifest = PackManifest(
            "test-audio", PackType.AUDIO, "1.0.0", "Test audio", "Test audio", 1, 0,
            listOf(PackFileEntry(path, digest, bytes.size.toLong())),
            PackPayload.Audio("book", engine, voice, TtsPipelineContract.VERSION, listOf(AudioChapter(1, 1, tree)))
        )
        repository.install(DesktopPackFixtures.archive(home, manifest, mapOf(path to bytes)))
        val utterance = TtsUtterance(4, 2, 3, "Alice", "Hello", 3, 0)
        assertTrue(index.hasChapter("book", 1))
        assertFalse(index.hasChapter("book", 0))
        assertArrayEquals(bytes, index.audio(utterance, "book:1:4:2:1"))
        assertNull(index.audio(utterance.copy(segmentIndex = 1), "book:1:4:1:1"))
    }

    @Test fun cachedUtteranceBypassesTheServerAndMissUsesTheAssignedVoice() {
        val requests = LinkedBlockingQueue<Pair<String?, JSONObject>>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val remote = byteArrayOf(24)
        val local = byteArrayOf(12)
        server.createContext("/v1/audio/speech") { exchange ->
            exchange.use {
                val json = JSONObject(it.requestBody.reader().readText())
                requests.add(it.requestHeaders.getFirst("Authorization") to json)
                it.sendResponseHeaders(200, remote.size.toLong())
                it.responseBody.write(remote)
            }
        }
        server.start()
        val settings = DesktopCloudTtsSettings(
            serverUrl = "http://127.0.0.1:${server.address.port}/v1", serverToken = "self-hosted"
        )
        val events = LinkedBlockingQueue<String>()
        val output = LinkedBlockingQueue<Pair<ByteArray, Float>>()
        val player = DesktopCloudTtsSynthesizer(
            settings,
            object : TtsSynthesizerListener {
                override fun onReady() = Unit
                override fun onInitFailed(status: Int) = Unit
                override fun onStart(utteranceId: String) = Unit
                override fun onDone(utteranceId: String) { events.add(utteranceId) }
                override fun onError(utteranceId: String) { events.add("error") }
            },
            cachedAudio = { _, id, _ -> local.takeIf { id == "cached" } },
            playback = { bytes, rate, _, onStart -> onStart(); output.add(bytes to rate) }
        )
        try {
            val utterance = TtsUtterance(0, 0, 1, "Alice", "Hello", 0, 0)
            player.speakUtterance(utterance, 1.5f, "cached", "Mia")
            assertEquals("cached", events.poll(5, TimeUnit.SECONDS))
            val first = output.remove()
            assertArrayEquals(local, first.first)
            assertEquals(1.5f, first.second)
            assertTrue(requests.isEmpty())

            player.speakUtterance(utterance, 0.75f, "book:0:0:0:1", "Mia")
            assertEquals("book:0:0:0:1", events.poll(5, TimeUnit.SECONDS))
            val second = output.remove()
            assertArrayEquals(remote, second.first)
            assertEquals(0.75f, second.second)
            val (authorization, body) = requests.remove()
            assertEquals("Bearer self-hosted", authorization)
            assertEquals("Mia", body.getString("voice"))
            assertEquals("Hello", body.getString("input"))

            player.speakUtterance(utterance, 2f, "book:0:0:0:2", "Mia")
            assertEquals("book:0:0:0:2", events.poll(5, TimeUnit.SECONDS))
            val replay = output.remove()
            assertArrayEquals(remote, replay.first)
            assertEquals(2f, replay.second)
            assertTrue(requests.isEmpty())
        } finally {
            player.shutdown()
            server.stop(0)
        }
    }

    @Test fun windowsSystemVoiceRendersDecodableWaveOffline() {
        val windows = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)
        org.junit.Assume.assumeTrue(windows && DesktopSystemVoice.available)
        val settings = DesktopCloudTtsSettings(provider = DesktopTtsProvider.SYSTEM)
        val bytes = settings.synthesizeAudio("Testing LinguaReader system speech.")
        AudioSystem.getAudioInputStream(bytes.inputStream()).use { audio ->
            assertTrue(audio.frameLength > 0)
            assertTrue(audio.format.sampleRate >= 8_000)
            assertTrue("System voice returned silence", audio.readBytes().any { it.toInt() != 0 })
        }
    }

    @Test fun windowsSystemVoiceRejectsUnknownVoiceRatherThanSubstitutingTheDefault() {
        val settings = DesktopCloudTtsSettings(provider = DesktopTtsProvider.SYSTEM)
        org.junit.Assume.assumeTrue(System.getProperty("os.name").startsWith("Windows", true))
        org.junit.Assert.assertThrows(IOException::class.java) {
            settings.synthesizeAudio("Sample", "LinguaReader-unavailable-voice-4a9d")
        }
    }
}
