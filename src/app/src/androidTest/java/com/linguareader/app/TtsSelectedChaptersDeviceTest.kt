package com.linguareader.app

import android.media.AudioManager
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.linguareader.app.data.Book
import com.linguareader.app.data.Chapter
import com.linguareader.app.tts.CloudTtsSettings
import com.linguareader.app.tts.OfflineChapterAudio
import com.linguareader.app.tts.TtsEngineMode
import com.linguareader.app.tts.TtsPlaybackController
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/** Explicitly opted-in device acceptance. Run cache, reboot without a network, then offline. */
@RunWith(AndroidJUnit4::class)
class TtsSelectedChaptersDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val phase get() = InstrumentationRegistry.getArguments().getString("ttsSelectedPhase")
    private val evidenceDir get() = File(context.filesDir, "tts-selected-acceptance-v2").apply { mkdirs() }
    private val bookId = "tts-selected-device-20261208-v2"
    private val manager get() = OfflineChapterAudio.get(context)
    private val evidenceLock = Any()

    @Test fun selectedChaptersRealUiCacheAndRetry() {
        assumeTrue("Run explicitly with ttsSelectedPhase=cache", phase == "cache")
        check(context.packageName.endsWith(".verify"))
        check(manager.items.value.none { it.bookId == bookId }) { "Use a fresh isolated verify installation" }
        val book = fixture()
        CountingAudioServer().use { server ->
            CloudTtsSettings.save(context, CloudTtsSettings(mode = TtsEngineMode.OPENAI_COMPAT,
                networkAiEnabled = true, serverUrl = "http://127.0.0.1:${server.port}",
                serverModel = "tts-selected-fixture", serverVoice = "fixture"))
            launch(book) { _, _ ->
                openContents()
                tapTag("tts-cache-open")
                for (index in listOf(4, 7, 8)) tapTag("tts-cache-chapter-$index", scroll = true)
                screenshot("only-five-eight-nine-selected")
                tapTag("tts-cache-start")
                compose.onNodeWithTag("tts-cache-dialog").performScrollToNode(hasTestTag("tts-cache-chapter-4"))
                compose.waitUntil(30_000) { rows().any { it.done > 0 && it.done < it.total } }
                evidence("PROGRESS " + rows())
                screenshot("visible-progress")
                compose.waitUntil(60_000) { rows().any { it.chapterIndex == 7 && it.status.name == "FAILED" } &&
                    rows().count { it.status.name == "READY" } == 2 }
                assertEquals(setOf(4, 7, 8), rows().map { it.chapterIndex }.toSet())
                val failed = rows().single { it.chapterIndex == 7 }
                assertTrue("Failure preserves completed sentences", failed.done > 0)
                assertTrue("Failure explains itself", !failed.error.isNullOrBlank())
                screenshot("eight-failed-other-selections-complete")
                tapTag("tts-cache-actions-7", scroll = true)
                tapTag("tts-cache-retry-7")
                compose.waitUntil(60_000) { rows().size == 3 && rows().all { it.status.name == "READY" } }
                assertTrue(rows().all { it.done == it.total && it.bytes > 44 && it.canPlay })
                val requests = server.requests.toList()
                assertTrue(requests.isNotEmpty())
                assertTrue("No requests may target any unselected chapter: $requests", requests.all {
                    it.contains("chapter five", true) || it.contains("chapter eight", true) || it.contains("chapter nine", true)
                })
                assertEquals("Exactly one request must exercise HTTP 503", 1, server.failures)
                assertEquals("Retry reuses the first completed sentence", 1, requests.count { it.contains("chapter eight first", true) })
                evidence("CACHE_READY selected=[5,8,9] rows=${rows()} requests=$requests failures=${server.failures}")
                screenshot("three-selected-ready")
                File(evidenceDir, "online-request-count.txt").writeText(requests.size.toString())
            }
        }
    }

    @Test fun offlineRestartDirectoryPlaybackPauseSkipCompletionAndDelete() {
        assumeTrue("Run after an actual host reboot with network disabled", phase == "offline")
        check(context.packageName.endsWith(".verify"))
        val book = playbackFixture(4)
        val connectivity = context.getSystemService(android.net.ConnectivityManager::class.java)
        instrumentation.uiAutomation.adoptShellPermissionIdentity(android.Manifest.permission.ACCESS_NETWORK_STATE)
        try {
            assertNull("Host must disable Wi-Fi and mobile data before reboot", connectivity.activeNetwork)
        } finally { instrumentation.uiAutomation.dropShellPermissionIdentity() }
        val expected = File(evidenceDir, "online-request-count.txt").readText().trim().toInt()
        CountingAudioServer(failOnce = false, requestedPort = 18765).use { sentinel ->
            launch(book) { _, _ ->
                compose.waitUntil(20_000) { rows().size == 3 }
                assertTrue("Manifest and audio survive process/device restart", rows().all { it.canPlay })
                openContents()
                tapTag("tts-cache-open")
                tapTag("tts-cache-play-4", scroll = true)
                compose.waitUntil(15_000) { TtsPlaybackController.state.value.let {
                    it.bookId == bookId && it.chapterIndex == 4 && it.isPlaying } }
                val audio = context.getSystemService(AudioManager::class.java)
                compose.waitUntil(10_000) { audio.isMusicActive }
                evidence("REAL_MEDIA Android AudioManager.isMusicActive=true state=${TtsPlaybackController.state.value}")
                tapPlayer(R.string.player_pause)
                compose.waitUntil(10_000) { !TtsPlaybackController.state.value.isPlaying }
                val paused = TtsPlaybackController.state.value.sentenceIndex
                SystemClock.sleep(700)
                assertEquals("Pause must hold its sentence", paused, TtsPlaybackController.state.value.sentenceIndex)
                tapPlayer(R.string.player_play)
                compose.waitUntil(15_000) { TtsPlaybackController.state.value.isPlaying }
                tapPlayer(R.string.player_next)
                compose.waitUntil(10_000) { TtsPlaybackController.state.value.sentenceIndex > paused }
                compose.waitUntil(25_000) { TtsPlaybackController.state.value.let {
                    it.sentenceIndex >= 2 || it.chapterIndex != 4 } }
                compose.waitUntil("Uncached chapter six must produce the explicit missing-audio state", 25_000) {
                    TtsPlaybackController.state.value.let { it.chapterIndex == 5 && it.offlineAudioMissing }
                }
                assertFalse("Saved media must not fall back to system synthesis", TtsPlaybackController.state.value.degradedReason != null)
                assertTrue("The uncached sixth chapter must explicitly stop offline playback", TtsPlaybackController.state.value.offlineAudioMissing)
                val missingLabel = context.getString(R.string.pack_playback_missing)
                if (compose.onAllNodesWithText(missingLabel).fetchSemanticsNodes().isEmpty()) {
                    val display = context.resources.displayMetrics
                    shell("input tap ${display.widthPixels / 2} ${display.heightPixels / 2}")
                }
                compose.waitUntil(10_000) { compose.onAllNodesWithText(missingLabel).fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithText(missingLabel).assertIsDisplayed()
                assertEquals("Offline playback must send zero synthesis requests", 0, sentinel.requests.size)
                assertEquals(expected, File(evidenceDir, "online-request-count.txt").readText().trim().toInt())
                screenshot("offline-real-media-completed")
                evidence("OFFLINE_REBOOT play-from-directory pause skip completion passed; network=null synthesisRequests=0 final=${TtsPlaybackController.state.value}")
                tapPlayer(R.string.player_stop)
            }
            launch(book) { _, _ ->
                openContents()
                tapTag("tts-cache-open")
                tapTag("tts-cache-actions-4", scroll = true)
                tapTag("tts-cache-delete-4")
                tapTag("tts-cache-delete-confirm")
                compose.waitUntil(15_000) { rows().none { it.chapterIndex == 4 } }
                assertEquals(setOf(7, 8), rows().map { it.chapterIndex }.toSet())
                screenshot("delete-five-preserves-eight-nine")
                evidence("DELETE chapter5 removed, chapter8/9 preserved; synthesisRequests=${sentinel.requests.size}")
                assertEquals(0, sentinel.requests.size)
            }
        }
    }

    @Test fun offlineNinthChapterPlaysFullyWithoutSynthesis() {
        assumeTrue("Run explicitly after the offline reboot", phase == "full")
        check(context.packageName.endsWith(".verify"))
        val book = playbackFixture(8)
        instrumentation.uiAutomation.adoptShellPermissionIdentity(android.Manifest.permission.ACCESS_NETWORK_STATE)
        try { assertNull(context.getSystemService(android.net.ConnectivityManager::class.java).activeNetwork) }
        finally { instrumentation.uiAutomation.dropShellPermissionIdentity() }
        CountingAudioServer(failOnce = false).use { sentinel ->
            launch(book) { _, _ ->
                compose.waitUntil(20_000) { rows().any { it.chapterIndex == 8 && it.canPlay } }
                openContents()
                tapTag("tts-cache-open")
                tapTag("tts-cache-play-8", scroll = true)
                compose.waitUntil(15_000) { TtsPlaybackController.state.value.let {
                    it.bookId == bookId && it.chapterIndex == 8 && it.sentenceIndex == 0 && it.isPlaying } }
                val audio = context.getSystemService(AudioManager::class.java)
                compose.waitUntil(10_000) { audio.isMusicActive }
                val fullStarted = SystemClock.elapsedRealtime()
                for (sentence in 1..2) {
                    compose.waitUntil(15_000) { TtsPlaybackController.state.value.let {
                        it.chapterIndex == 8 && it.sentenceIndex == sentence && it.isPlaying } }
                    evidence("FULL_CHAPTER9 observed sentence=$sentence elapsedMs=${SystemClock.elapsedRealtime() - fullStarted}")
                }
                compose.waitUntil(30_000) { !TtsPlaybackController.state.value.isPlaying }
                assertTrue("Three two-second WAV files must finish in real time", SystemClock.elapsedRealtime() - fullStarted >= 5_000)
                compose.waitUntil(10_000) { !audio.isMusicActive }
                evidence("FULL_CHAPTER9 completed all three sentences without seek/skip elapsedMs=${SystemClock.elapsedRealtime() - fullStarted} synthesisRequests=${sentinel.requests.size} state=${TtsPlaybackController.state.value}")
                assertEquals("Full chapter playback must send zero synthesis requests", 0, sentinel.requests.size)
                screenshot("offline-nine-full-chapter-complete")
            }
        }
    }

    private fun playbackFixture(chapter: Int): Book = fixture(existing = true).copy(
        ttsChapterIndex = chapter, ttsSentenceIndex = 0
    ).also { File(it.extractedDir, "metadata.json").writeText(it.toJson().toString()) }

    private fun rows() = manager.items.value.filter { it.bookId == bookId }

    private fun fixture(existing: Boolean = false): Book {
        val root = File(context.filesDir, "books/$bookId")
        if (existing) return Book.fromJson(JSONObject(File(root, "metadata.json").readText()))
        check(!root.exists())
        root.mkdirs()
        val names = listOf("one", "two", "three", "four", "five", "six", "seven", "eight", "nine")
        names.forEachIndexed { index, name ->
            File(root, "chapter${index + 1}.xhtml").writeText("<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><meta charset=\"UTF-8\"/></head><body><p>" +
                "Chapter $name first sentence. Chapter $name second sentence. Chapter $name final sentence.</p></body></html>")
        }
        return Book(bookId, "Selected chapter device acceptance", "Controlled WAV fixture", root.absolutePath,
            null, names.mapIndexed { index, name -> Chapter("Chapter $name", "chapter${index + 1}.xhtml") },
            System.currentTimeMillis(), chapterIndex = 1).also {
            File(root, "metadata.json").writeText(it.toJson().toString())
        }
    }

    private fun launch(book: Book, block: (ActivityScenario<MainActivity>, AppViewModel) -> Unit) {
        val traceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        traceScope.launch { TtsPlaybackController.state.collect { evidence("STATE $it") } }
        try { ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var vm: AppViewModel
            scenario.onActivity { vm = ViewModelProvider(it)[AppViewModel::class.java] }
            compose.waitUntil(20_000) { !vm.state.value.loading }
            scenario.onActivity { vm.dismissLaunchPrompt(); vm.openBook(book) }
            compose.waitUntil(20_000) { vm.state.value.currentBook?.id == bookId }
            try { block(scenario, vm) } catch (error: Throwable) {
                screenshot("failure-${phase}")
                evidence("FAILURE " + compose.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes()
                    .indices.joinToString("\n") { compose.onAllNodes(isRoot(), useUnmergedTree = true)[it].printToString(15) })
                throw error
            }
        } } finally { traceScope.cancel() }
    }

    private fun openContents() {
        val label = context.getString(R.string.reader_contents)
        if (compose.onAllNodesWithText(label).fetchSemanticsNodes().isEmpty()) {
            val display = context.resources.displayMetrics
            shell("input tap ${display.widthPixels / 2} ${display.heightPixels / 2}")
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(label).performTouchInput { click(center) }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("tts-cache-open").fetchSemanticsNodes().isNotEmpty() }
    }

    private fun tapTag(tag: String, scroll: Boolean = false) {
        if (scroll) compose.onNodeWithTag("tts-cache-dialog").performScrollToNode(hasTestTag(tag))
        compose.waitUntil(10_000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        val node = compose.onNodeWithTag(tag).assertIsDisplayed()
        evidence("TOUCH tag=$tag bounds=${node.fetchSemanticsNode().boundsInRoot}")
        node.performTouchInput { click(center) }
        compose.waitForIdle()
    }

    private fun tapPlayer(resource: Int) {
        val label = context.getString(resource)
        if (compose.onAllNodesWithContentDescription(label).fetchSemanticsNodes().isEmpty()) {
            val display = context.resources.displayMetrics
            shell("input tap ${display.widthPixels / 2} ${display.heightPixels / 2}")
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription(label).fetchSemanticsNodes().isNotEmpty() }
        val control = compose.onNodeWithContentDescription(label).assertIsDisplayed()
        evidence("PLAYER_TOUCH label=$label bounds=${control.fetchSemanticsNode().boundsInRoot}")
        control.performTouchInput { click(center) }
        compose.waitForIdle()
    }

    private fun shell(command: String) = instrumentation.uiAutomation.executeShellCommand(command).use {
        ParcelFileDescriptor.AutoCloseInputStream(it).readBytes()
    }

    private fun screenshot(name: String) {
        compose.waitForIdle()
        SystemClock.sleep(300)
        val bitmap = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
        try { File(evidenceDir, "$name.png").outputStream().use {
            check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
        } } finally { bitmap.recycle() }
    }

    private fun evidence(message: String) {
        synchronized(evidenceLock) {
            File(evidenceDir, "evidence.txt").appendText("${System.currentTimeMillis()} $message\n")
            instrumentation.sendStatus(0, Bundle().apply { putString("stream", "TTS_SELECTED $message\n") })
        }
    }

    /** A real HTTP backend returning PCM WAV that Android's MediaPlayer actually decodes. */
    private inner class CountingAudioServer(failOnce: Boolean = true, requestedPort: Int = 18765) : AutoCloseable {
        private val running = AtomicBoolean(true)
        private val failNext = AtomicBoolean(failOnce)
        private val socket = ServerSocket(requestedPort, 16, InetAddress.getByName("127.0.0.1"))
        val port get() = socket.localPort
        val requests = Collections.synchronizedList(mutableListOf<String>())
        @Volatile var failures = 0
        private val worker = thread(name = "tts-selected-wave-fixture", isDaemon = true) {
            while (running.get()) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                client.use {
                    val input = it.getInputStream()
                    fun line(): String {
                        val bytes = ArrayList<Byte>()
                        while (true) { val next = input.read(); if (next < 0 || next == 10) break; if (next != 13) bytes.add(next.toByte()) }
                        return bytes.toByteArray().toString(Charsets.UTF_8)
                    }
                    val request = line()
                    var length = 0
                    while (true) { val header = line(); if (header.isEmpty()) break
                        if (header.startsWith("Content-Length:", true)) length = header.substringAfter(':').trim().toInt() }
                    val body = ByteArray(length)
                    var position = 0
                    while (position < length) { val count = input.read(body, position, length - position); if (count < 0) break; position += count }
                    val speech = request.contains("/audio/speech")
                    val text = if (speech) JSONObject(body.toString(Charsets.UTF_8)).getString("input") else ""
                    if (speech) { requests.add(text); File(evidenceDir, "http-requests.jsonl").appendText(JSONObject().put("text", text).toString() + "\n") }
                    val fail = speech && text.contains("chapter eight second", true) && failNext.compareAndSet(true, false)
                    if (fail) failures++
                    val payload = when { fail -> "controlled retry failure".toByteArray(); speech -> wave(); else -> "{\"data\":[{\"id\":\"tts-selected-fixture\"}]}".toByteArray() }
                    if (speech) SystemClock.sleep(650)
                    val output = it.getOutputStream()
                    output.write(("HTTP/1.1 ${if (fail) "503 Service Unavailable" else "200 OK"}\r\nContent-Type: ${if (speech && !fail) "audio/wav" else "application/json"}\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n").toByteArray())
                    output.write(payload); output.flush()
                }
            }
        }
        override fun close() { running.set(false); socket.close(); worker.join(3_000) }
        private fun wave(): ByteArray {
            val rate = 16000
            val samples = rate * 2
            return ByteBuffer.allocate(44 + samples * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray()); putInt(36 + samples * 2); put("WAVEfmt ".toByteArray())
                putInt(16); putShort(1); putShort(1); putInt(rate); putInt(rate * 2); putShort(2); putShort(16)
                put("data".toByteArray()); putInt(samples * 2)
                repeat(samples) { putShort((sin(2 * PI * 440 * it / rate) * 3000).toInt().toShort()) }
            }.array()
        }
    }
}
