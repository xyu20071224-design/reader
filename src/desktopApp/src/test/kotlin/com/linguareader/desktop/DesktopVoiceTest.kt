package com.linguareader.desktop

import com.linguareader.shared.data.Book
import com.linguareader.shared.packs.AudioChapter
import com.linguareader.shared.packs.PackFileEntry
import com.linguareader.shared.packs.PackHasher
import com.linguareader.shared.packs.PackManifest
import com.linguareader.shared.packs.PackPayload
import com.linguareader.shared.packs.PackType
import com.linguareader.shared.tts.TtsCacheKey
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
import java.net.InetSocketAddress
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.sound.sampled.AudioSystem

class DesktopVoiceTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun decodedPlaybackUsesTheRequestedRateAndKeepsStereoFrames() {
        val input = byteArrayOf(0, 0, 100, 0, 40, 0, 40, 0, 80, 0, -20, -1, 120, 0, -80, -1)
        assertArrayEquals(input, changePlaybackRate(input, 2, 1f))
        assertArrayEquals(byteArrayOf(0, 0, 100, 0, 80, 0, -20, -1), changePlaybackRate(input, 2, 2f))
        val slower = changePlaybackRate(input, 2, 0.5f)
        assertEquals(32, slower.size)
        assertArrayEquals(byteArrayOf(20, 0, 70, 0), slower.copyOfRange(4, 8))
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

            player.speakUtterance(utterance, 0.75f, "remote", "Mia")
            assertEquals("remote", events.poll(5, TimeUnit.SECONDS))
            val second = output.remove()
            assertArrayEquals(remote, second.first)
            assertEquals(0.75f, second.second)
            val (authorization, body) = requests.remove()
            assertEquals("Bearer self-hosted", authorization)
            assertEquals("Mia", body.getString("voice"))
            assertEquals("Hello", body.getString("input"))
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
        }
    }
}
