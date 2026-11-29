package com.linguareader.app.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class ReleaseAssetDownloaderTest {
    @get:Rule val temporary = TemporaryFolder()
    private val primary = "https://github.com/xyu20071224-design/reader/releases/download/v9.0.0/test.lrpack"
    private val payload = ByteArray(100_000) { (it % 251).toByte() }
    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it) }
    private fun fake(status: Int = 503, body: InputStream = ByteArrayInputStream(payload)) =
        object : HttpURLConnection(URL(primary)) {
            override fun connect() = Unit
            override fun disconnect() = Unit
            override fun usingProxy() = false
            override fun getResponseCode() = status
            override fun getInputStream() = body
        }

    private class LocalMirror(val bytes: ByteArray) : AutoCloseable {
        val server = ServerSocket(0)
        val requests = AtomicInteger()
        val url = "http://127.0.0.1:${server.localPort}/v9.0.0/test.lrpack"
        init {
            thread(isDaemon = true) {
                runCatching {
                    server.accept().use { socket ->
                        requests.incrementAndGet()
                        val reader = socket.getInputStream().bufferedReader()
                        while (true) { if (reader.readLine().isNullOrEmpty()) break }
                        socket.getOutputStream().use { out ->
                            out.write(("HTTP/1.1 200 OK\r\nContent-Length: ${bytes.size}\r\n" +
                                "Connection: close\r\n\r\n").toByteArray())
                            out.write(bytes)
                            out.flush()
                        }
                    }
                }
            }
        }
        override fun close() = server.close()
    }

    private fun oldFile(directory: File) = File(directory, "test.lrpack")
        .apply { writeText("keep verified offline data") }

    @Test fun `successful primary is used without even resolving an enabled mirror`() = runBlocking {
        val directory = temporary.newFolder()
        val calls = mutableListOf<String>()
        var resolved = false
        val downloader = ReleaseAssetDownloader({ source -> calls += source; fake(200) },
            { resolved = true; error("must not resolve") })
        val file = downloader.download(directory, "test.lrpack", primary,
            payload.size.toLong(), hash(payload), true) { _, _ -> }
        assertArrayEquals(payload, file.readBytes())
        assertEquals(listOf(primary), calls)
        assertFalse(resolved)
    }

    @Test fun `primary HTTP failure streams and verifies a real local HTTP mirror`() = runBlocking {
        val directory = temporary.newFolder()
        val old = oldFile(directory)
        val calls = mutableListOf<String>()
        LocalMirror(payload).use { mirror ->
            val downloader = ReleaseAssetDownloader({ source ->
                calls += source
                if (source == primary) fake() else URL(source).openConnection() as HttpURLConnection
            }, { mirror.url }, allowLoopbackHttpForTests = true)
            var progress = 0L
            val file = downloader.download(directory, "test.lrpack", primary,
                payload.size.toLong(), hash(payload), true) { written, _ -> progress = written }
            assertEquals(listOf(primary, mirror.url), calls)
            assertEquals(1, mirror.requests.get())
            assertArrayEquals(payload, file.readBytes())
            assertEquals(payload.size.toLong(), progress)
            assertEquals("keep verified offline data", old.readText())
            assertEquals(setOf(old, file), directory.listFiles()!!.toSet())
        }
    }

    @Test fun `interrupted primary stream removes its partial before mirror succeeds`() = runBlocking {
        val directory = temporary.newFolder()
        val interrupted = object : InputStream() {
            var reads = 0
            override fun read(): Int = throw IOException("connection reset")
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (reads++ > 0) throw IOException("connection reset")
                payload.copyInto(buffer, offset, 0, 1024)
                return 1024
            }
        }
        LocalMirror(payload).use { mirror ->
            val downloader = ReleaseAssetDownloader({ source ->
                if (source == primary) fake(200, interrupted) else URL(source).openConnection() as HttpURLConnection
            }, { mirror.url }, allowLoopbackHttpForTests = true)
            val file = downloader.download(directory, "test.lrpack", primary,
                payload.size.toLong(), hash(payload), true) { _, _ -> }
            assertArrayEquals(payload, file.readBytes())
            assertEquals(listOf(file), directory.listFiles()!!.toList())
        }
    }

    @Test fun `disabled fallback and missing trusted identity never contact a mirror`() = runBlocking {
        for ((enabled, bytes, digest) in listOf(
            Triple(false, payload.size.toLong(), hash(payload)),
            Triple(true, payload.size.toLong(), null),
            Triple(true, 0L, hash(payload)))) {
            val directory = temporary.newFolder()
            val old = oldFile(directory)
            var resolved = false
            val downloader = ReleaseAssetDownloader({ fake() }, { resolved = true; error("must not resolve") })
            try { downloader.download(directory, "test.lrpack", primary, bytes, digest, enabled) { _, _ -> }; fail() }
            catch (_: Exception) { }
            assertFalse(resolved)
            assertEquals(setOf(old), directory.listFiles()!!.toSet())
            assertEquals("keep verified offline data", old.readText())
        }
    }

    @Test fun `same size corrupted mirror cannot replace offline data`() = runBlocking {
        val directory = temporary.newFolder()
        val old = oldFile(directory)
        LocalMirror(payload.copyOf().apply { this[123] = (this[123] + 1).toByte() }).use { mirror ->
            val downloader = ReleaseAssetDownloader({ source ->
                if (source == primary) fake() else URL(source).openConnection() as HttpURLConnection
            }, { mirror.url }, allowLoopbackHttpForTests = true)
            try { downloader.download(directory, "test.lrpack", primary,
                payload.size.toLong(), hash(payload), true) { _, _ -> }; fail() }
            catch (failure: IOException) { assertTrue(failure.message!!.contains("SHA-256")) }
            assertEquals(setOf(old), directory.listFiles()!!.toSet())
            assertEquals("keep verified offline data", old.readText())
        }
    }

    @Test fun `primary integrity and callback failures do not switch sources`() = runBlocking {
        for (callbackFails in listOf(false, true)) {
            val directory = temporary.newFolder()
            var resolved = false
            val downloader = ReleaseAssetDownloader({ fake(200) }, { resolved = true; error("must not resolve") })
            try { downloader.download(directory, "test.lrpack", primary, payload.size.toLong(),
                if (callbackFails) hash(payload) else "0".repeat(64), true) { _, _ ->
                    if (callbackFails) throw IOException("consumer failed")
                }; fail() }
            catch (_: Exception) { }
            assertFalse(resolved)
            assertTrue(directory.listFiles()!!.isEmpty())
        }
    }

    @Test fun `mirror cancellation propagates and only removes its own partial`() = runBlocking {
        val directory = temporary.newFolder()
        val old = oldFile(directory)
        LocalMirror(payload).use { mirror ->
            val downloader = ReleaseAssetDownloader({ source ->
                if (source == primary) fake() else URL(source).openConnection() as HttpURLConnection
            }, { mirror.url }, allowLoopbackHttpForTests = true)
            try { downloader.download(directory, "test.lrpack", primary, payload.size.toLong(), hash(payload), true) {
                _, _ -> throw CancellationException("user cancelled")
            }; fail("cancellation swallowed") }
            catch (_: CancellationException) { }
            assertEquals(setOf(old), directory.listFiles()!!.toSet())
            assertEquals("keep verified offline data", old.readText())
        }
    }

    @Test fun `both sources offline preserve the existing resource and expose failure`() = runBlocking {
        val directory = temporary.newFolder()
        val old = oldFile(directory)
        val calls = mutableListOf<String>()
        val downloader = ReleaseAssetDownloader({ source -> calls += source; throw ConnectException("offline") },
            { "http://127.0.0.1:1/v9.0.0/test.lrpack" }, allowLoopbackHttpForTests = true)
        try { downloader.download(directory, "test.lrpack", primary, payload.size.toLong(), hash(payload), true) { _, _ -> }; fail() }
        catch (failure: IOException) { assertTrue(failure.message!!.contains("Ubuntu")) }
        assertEquals(2, calls.size)
        assertEquals(setOf(old), directory.listFiles()!!.toSet())
    }

    @Test fun `caller job cancellation during a blocked read cleans up after the read returns`() = runBlocking {
        val directory = temporary.newFolder()
        val old = oldFile(directory)
        val reading = CountDownLatch(1)
        val release = CountDownLatch(1)
        var resolved = false
        val blocked = object : InputStream() {
            override fun read(): Int = error("bulk read expected")
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                reading.countDown()
                check(release.await(5, TimeUnit.SECONDS)) { "test did not release network read" }
                return -1
            }
        }
        val downloader = ReleaseAssetDownloader({ fake(200, blocked) },
            { resolved = true; error("cancel must not switch source") })
        val task = async(Dispatchers.Default) {
            downloader.download(directory, "test.lrpack", primary,
                payload.size.toLong(), hash(payload), true) { _, _ -> }
        }
        try {
            withContext(Dispatchers.IO) { assertTrue(reading.await(5, TimeUnit.SECONDS)) }
            task.cancel()
            release.countDown()
            try { task.await(); fail("caller cancellation swallowed") }
            catch (_: CancellationException) { }
            assertFalse(resolved)
            assertEquals(setOf(old), directory.listFiles()!!.toSet())
        } finally { release.countDown(); task.cancel() }
    }

    @Test fun `local directory failure never starts primary or mirror networking`() = runBlocking {
        val notDirectory = temporary.newFile()
        notDirectory.writeText("do not replace")
        val downloader = ReleaseAssetDownloader({ error("must not connect") }, { error("must not resolve") })
        try { downloader.download(notDirectory, "test.lrpack", primary,
            payload.size.toLong(), hash(payload), true) { _, _ -> }; fail() }
        catch (_: IllegalStateException) { }
        assertEquals("do not replace", notDirectory.readText())
    }

    @Test fun `production mapping only accepts an exact GitHub release path`() {
        assertEquals("https://62.234.28.97:25447/releases", UbuntuReleaseMirror.BASE_URL)
        assertEquals("${UbuntuReleaseMirror.BASE_URL}/v9.0.0/test.lrpack", UbuntuReleaseMirror.resolve(primary))
        for (unsafe in listOf(primary + "?token=secret", primary + "#fragment",
            primary.replace("github.com", "github.com.evil.example"),
            primary.replace("github.com/", "user@github.com/"),
            primary.replace("v9.0.0/", "../"),
            primary.replace("test.lrpack", "%2Ftest.lrpack"),
            primary.replace("test.lrpack", "../test.lrpack"))) {
            assertNull(unsafe, UbuntuReleaseMirror.resolve(unsafe))
        }
    }

    @Test fun `production transport rejects an HTTP mirror before connecting to it`() = runBlocking {
        val directory = temporary.newFolder()
        val calls = mutableListOf<String>()
        val downloader = ReleaseAssetDownloader({ source -> calls += source; fake() },
            { "http://62.234.28.97:25080/releases/v9.0.0/test.lrpack" })
        try { downloader.download(directory, "test.lrpack", primary,
            payload.size.toLong(), hash(payload), true) { _, _ -> }; fail() }
        catch (failure: IOException) { assertTrue(failure.message!!.contains("HTTPS")) }
        assertEquals(listOf(primary), calls)
        assertTrue(directory.listFiles()!!.isEmpty())
    }

    @Test fun `unsafe asset paths are rejected before any network or file mutation`() = runBlocking {
        val directory = temporary.newFolder()
        for ((name, url) in listOf(
            "../escape.lrpack" to primary,
            "test.lrpack" to primary.replace("v9.0.0/", "../"),
            "test.lrpack" to primary.replace("test.lrpack", "%2fescape.lrpack"),
            "test.lrpack" to primary.replace("https:", "http:"))) {
            val downloader = ReleaseAssetDownloader({ error("must not connect") })
            try { downloader.download(directory, name, url, payload.size.toLong(), hash(payload), true) { _, _ -> }; fail() }
            catch (_: IllegalArgumentException) { }
        }
        assertTrue(directory.listFiles()!!.isEmpty())
    }
}
