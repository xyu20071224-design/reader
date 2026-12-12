package com.linguareader.shared.sync

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class HttpSyncBlobDownloadTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun validatesReturnedRangesAndResumesFromVerifiedBytes() = runBlocking {
        val original = "abcdefghijkl".toByteArray()
        val target = temporary.newFile().apply { writeBytes(original.copyOfRange(0, 4)) }
        val requests = CopyOnWriteArrayList<String>()
        val reply = AtomicReference(Reply.TRUNCATED)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/v1/blobs/fixture") { exchange ->
            exchange.use {
                if (exchange.requestMethod == "HEAD") {
                    exchange.responseHeaders.add("X-Blob-Complete", "1")
                    exchange.responseHeaders.add("X-Blob-Size", original.size.toString())
                    exchange.sendResponseHeaders(200, -1)
                    return@use
                }
                val range = exchange.requestHeaders.getFirst("Range")
                requests.add(range)
                val (start, end) = range.removePrefix("bytes=").split("-").map(String::toInt)
                val mode = reply.get()
                if (mode == Reply.IGNORED) {
                    exchange.sendResponseHeaders(200, original.size.toLong())
                    exchange.responseBody.write(original)
                    return@use
                }
                val bodyEnd = if (mode == Reply.TRUNCATED) end - 1 else end
                val headerStart = if (mode == Reply.OFFSET_MISMATCH) start + 1 else start
                val bytes = original.copyOfRange(start, bodyEnd + 1)
                exchange.responseHeaders.add("Content-Range", "bytes $headerStart-$end/${original.size}")
                exchange.sendResponseHeaders(206, bytes.size.toLong())
                exchange.responseBody.write(bytes)
            }
        }
        server.start()
        try {
            val api = HttpSyncApi("http://127.0.0.1:${server.address.port}")
            assertFailsWith<SyncException> { api.downloadBlob("fixture", target, chunkSize = 4) }
            assertEquals("abcd", target.readText())
            reply.set(Reply.OFFSET_MISMATCH)
            assertFailsWith<SyncException> { api.downloadBlob("fixture", target, chunkSize = 4) }
            assertEquals("abcd", target.readText())
            reply.set(Reply.VALID)
            assertEquals(original.size.toLong(), api.downloadBlob("fixture", target, chunkSize = 4))
            assertEquals("abcdefghijkl", target.readText())
            assertEquals(listOf("bytes=4-7", "bytes=4-7", "bytes=4-7", "bytes=8-11"), requests.toList())

            target.writeText("abcd")
            reply.set(Reply.IGNORED)
            assertEquals(original.size.toLong(), api.downloadBlob("fixture", target, chunkSize = 4))
            assertEquals("abcdefghijkl", target.readText())
            assertEquals("bytes=4-7", requests.last())
        } finally {
            server.stop(0)
        }
    }

    private enum class Reply { TRUNCATED, OFFSET_MISMATCH, VALID, IGNORED }
}
