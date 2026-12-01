package com.linguareader.app.update

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.linguareader.shared.update.GitHubReleaseParser
import com.linguareader.shared.update.AppUpdateInfo
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.ServerSocket
import java.net.HttpURLConnection
import java.net.URL
import java.io.File
import java.security.MessageDigest
import kotlin.concurrent.thread

/**
 * Q2-c03 下载层：资源包资产下载到应用专属目录。
 *
 * 用本地 HTTP 服务器验，不依赖真实 GitHub Release（远端目前没有 `.lrpack` 资产）。
 * 覆盖两件事：成功时字节与进度都对；HTTP 错误时失败且**不留半截文件**。
 */
@RunWith(RobolectricTestRunner::class)
class AppUpdateRepositoryDownloadTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    /** Logical HTTPS primary, with only its transport replaced by an actual local HTTP server. */
    private fun localRepository(localUrl: String) = AppUpdateRepository(context) { source ->
        localConnection(source, localUrl)
    }

    private fun localConnection(source: String, localUrl: String): HttpURLConnection {
        val local = URL(localUrl).openConnection() as HttpURLConnection
        return object : HttpURLConnection(URL(source)) {
            override fun connect() = local.connect()
            override fun disconnect() = local.disconnect()
            override fun usingProxy() = false
            override fun getResponseCode() = local.responseCode
            override fun getInputStream() = local.inputStream
            override fun getHeaderField(name: String?) = local.getHeaderField(name)
        }
    }

    @Test
    fun `APK repository uses explicit mirror setting and verified API metadata`() = runBlocking {
        val payload = "complete APK test fixture".toByteArray()
        val (server, port) = serveOnce("200 OK", payload)
        val primary = "https://github.com/xyu20071224-design/reader/releases/download/v9.0.0/reader.apk"
        val calls = mutableListOf<String>()
        AppUpdateSettings.save(context, AppUpdateSettings(ubuntuMirrorEnabled = true))
        val directory = context.getExternalFilesDir("updates")!!.apply { mkdirs() }
        val existing = File(directory, "reader.apk").apply { writeText("previous verified download") }
        val repo = AppUpdateRepository(context) { source ->
            calls += source
            if (source == primary) object : HttpURLConnection(URL(source)) {
                override fun connect() = Unit
                override fun disconnect() = Unit
                override fun usingProxy() = false
                override fun getResponseCode() = 503
            } else localConnection(source, "http://127.0.0.1:$port/mirror.apk")
        }
        try {
            val digest = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }
            val info = AppUpdateInfo("v9.0.0", "9.0.0", "reader.apk", primary, "", "",
                bytes = payload.size.toLong(), sha256 = digest)
            val downloaded = repo.download(info) { _, _ -> }.getOrThrow()
            assertEquals(listOf(primary, UbuntuReleaseMirror.resolve(primary)), calls)
            assertArrayEquals(payload, downloaded.readBytes())
            assertEquals("previous verified download", existing.readText())
            assertEquals("updates", downloaded.parentFile!!.name)
        } finally { server.close() }
    }

    /**
     * 起一个「只应答一次」的最小 HTTP 服务器。
     *
     * 用 [ServerSocket] 手写响应，而不是 `com.sun.net.httpserver`：后者不在 Android 的
     * 编译 classpath 上（android.jar 没有 `com.sun.*`），测试编译就会失败。
     */
    private fun serveOnce(status: String, body: ByteArray): Pair<ServerSocket, Int> {
        val server = ServerSocket(0)
        thread(isDaemon = true) {
            runCatching {
                server.accept().use { socket ->
                    // 把请求头读完（读到空行就跳出，不能只跳过那一行——否则会一直等下一行，
                    // 客户端读响应超时，测试拿到的是超时而不是我们要验的状态码）。
                    val reader = socket.getInputStream().bufferedReader()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val header = "HTTP/1.1 $status\r\n" +
                        "Content-Length: ${body.size}\r\n" +
                        "Content-Type: application/octet-stream\r\n" +
                        "Connection: close\r\n\r\n"
                    socket.getOutputStream().apply {
                        write(header.toByteArray())
                        write(body)
                        flush()
                    }
                }
            }
        }
        return server to server.localPort
    }

    @Test
    fun `downloadPack writes bytes and reports progress`() = runBlocking {
        val payload = ByteArray(64 * 1024) { (it % 251).toByte() }
        val (server, port) = serveOnce("200 OK", payload)
        try {
            val url = "https://github.com/xyu20071224-design/reader/releases/download/v1.0.0/test-pack.lrpack"
            val repo = localRepository("http://127.0.0.1:$port/pack.lrpack")
            var lastReported = 0L

            val file = repo.downloadPack(
                GitHubReleaseParser.PackAsset("test-pack.lrpack", url, payload.size.toLong())
            ) { written, _ -> lastReported = written }.getOrThrow()

            assertEquals(payload.size.toLong(), file.length())
            assertEquals(payload.size.toLong(), lastReported)
            assertArrayEquals(payload, file.readBytes())
            // 落在应用专属目录（免存储权限），不是别处
            assertEquals("packs-download", file.parentFile?.name)
        } finally {
            server.close()
        }
    }

    @Test
    fun `downloadPack fails on http error and leaves no partial file`() = runBlocking {
        val (server, port) = serveOnce("404 Not Found", ByteArray(0))
        try {
            val url = "https://github.com/xyu20071224-design/reader/releases/download/v1.0.0/missing.lrpack"
            val repo = localRepository("http://127.0.0.1:$port/missing.lrpack")
            val before = context.getExternalFilesDir("packs-download")?.listFiles().orEmpty().toSet()

            val result = repo.downloadPack(
                GitHubReleaseParser.PackAsset("missing.lrpack", url, 0L)
            ) { _, _ -> }

            assertTrue("HTTP 404 必须失败：$result", result.isFailure)
            val leftovers = context.getExternalFilesDir("packs-download")
                ?.listFiles()
                .orEmpty()
                .toSet()
            assertEquals("失败不得留下任何命名的半截文件", before, leftovers)
        } finally {
            server.close()
        }
    }
}
