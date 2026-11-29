package com.linguareader.app.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import com.linguareader.shared.update.UbuntuPackCatalog

/** A mirror only supplies bytes. Its hash/length must come from the trusted GitHub metadata. */
internal class ReleaseAssetDownloader(
    private val connectionFactory: (String) -> HttpURLConnection,
    private val mirrorUrl: (String) -> String? = UbuntuReleaseMirror::resolve,
    private val allowLoopbackHttpForTests: Boolean = false
) {
    suspend fun downloadCatalogAsset(
        directory: File, name: String, url: String, bytes: Long, sha256: String,
        onProgress: (Long, Long) -> Unit
    ): File = withContext(Dispatchers.IO) {
        require(bytes > 0 && UbuntuPackCatalog.isAssetUrl(url, sha256, name)) { "不受信任的资源目录资产" }
        check(directory.isDirectory || directory.mkdirs()) { "下载目录不可用" }
        transfer(directory, name, url, bytes, sha256, true, onProgress)
    }

    suspend fun download(
        directory: File,
        name: String,
        primaryUrl: String,
        expectedBytes: Long,
        sha256: String?,
        allowMirror: Boolean,
        onProgress: (Long, Long) -> Unit
    ): File = withContext(Dispatchers.IO) {
        require(name.matches(Regex("[A-Za-z0-9][A-Za-z0-9._+-]{0,180}"))) { "无效的下载文件名" }
        require(UbuntuReleaseMirror.isPrimary(primaryUrl)) { "下载主源必须是项目的 GitHub HTTPS 发布资产" }
        val digest = sha256?.lowercase()?.also {
            require(it.matches(Regex("[0-9a-f]{64}"))) { "无效的可信 SHA-256" }
        }
        check(directory.isDirectory || directory.mkdirs()) { "下载目录不可用" }
        try {
            transfer(directory, name, primaryUrl, expectedBytes, digest, false, onProgress)
        } catch (primary: TransportFailure) {
            coroutineContext.ensureActive()
            if (!allowMirror) throw primary
            check(digest != null && expectedBytes > 0) {
                "GitHub 下载失败；缺少可信 SHA-256 或文件大小，无法安全降级到 Ubuntu 镜像"
            }
            val mirror = mirrorUrl(primaryUrl)
                ?: throw IOException("GitHub 下载失败；Ubuntu 镜像未配置该资产", primary)
            try {
                transfer(directory, name, mirror, expectedBytes, digest, true, onProgress)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                throw IOException("GitHub 下载失败，Ubuntu 镜像也未完成下载：${failure.message}", failure)
            }
        }
    }

    private suspend fun transfer(
        directory: File,
        name: String,
        source: String,
        expectedBytes: Long,
        digest: String?,
        mirror: Boolean,
        onProgress: (Long, Long) -> Unit
    ): File {
        // Only this attempt's new file is removed on failure; previous verified assets are untouched.
        val file = File.createTempFile("release-", "-${name}", directory)
        var connection: HttpURLConnection? = null
        try {
            val endpoint = URI(source)
            val testLoopback = allowLoopbackHttpForTests && mirror && endpoint.scheme == "http" &&
                endpoint.host == "127.0.0.1" && endpoint.rawUserInfo == null
            require(endpoint.scheme == "https" || testLoopback) { "下载仅允许 HTTPS" }
            val activeConnection = network { connectionFactory(source) }
            connection = activeConnection
            activeConnection.requestMethod = "GET"
            activeConnection.connectTimeout = 10_000
            activeConnection.readTimeout = 30_000
            // Mirror redirects are forbidden so its host cannot escape the explicitly selected endpoint.
            activeConnection.instanceFollowRedirects = !mirror
            activeConnection.setRequestProperty("User-Agent", "LinguaReader")
            val status = network { activeConnection.responseCode }
            if (status != HttpURLConnection.HTTP_OK) throw TransportFailure("下载失败（HTTP $status）")
            check(if (mirror) activeConnection.url.toString() == source else activeConnection.url.protocol == "https") {
                "下载地址发生不安全重定向"
            }
            val declared = activeConnection.compatibleContentLength()
            if (expectedBytes > 0 && declared >= 0) check(declared == expectedBytes) { "下载大小与可信元数据不一致" }
            val total = expectedBytes.takeIf { it > 0 } ?: declared
            val hash = MessageDigest.getInstance("SHA-256")
            var written = 0L
            val activeContext = kotlin.coroutines.coroutineContext
            network { activeConnection.inputStream }.use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        activeContext.ensureActive()
                        val count = network { input.read(buffer) }
                        if (count < 0) break
                        written += count
                        check(expectedBytes <= 0 || written <= expectedBytes) { "下载超过可信文件大小" }
                        output.write(buffer, 0, count)
                        hash.update(buffer, 0, count)
                        onProgress(written, total)
                    }
                }
            }
            activeContext.ensureActive()
            check(written > 0 && (expectedBytes <= 0 || written == expectedBytes)) { "下载内容为空或不完整" }
            if (digest != null) check(hash.digest().joinToString("") { "%02x".format(it) } == digest) {
                "下载 SHA-256 校验失败"
            }
            return file
        } catch (failure: Throwable) {
            file.delete()
            throw failure
        } finally {
            connection?.disconnect()
        }
    }

    private inline fun <T> network(block: () -> T): T = try { block() }
    catch (cancelled: CancellationException) { throw cancelled }
    catch (failure: IOException) { throw TransportFailure(failure.message ?: "网络连接失败", failure) }

    private class TransportFailure(message: String, cause: Throwable? = null) : IOException(message, cause)
}

/** Production mapping is deliberately limited to this repo and this explicitly selected server. */
internal object UbuntuReleaseMirror {
    // Deployment path is set only after the parent has checked the server's read-only endpoint.
    const val BASE_URL = UbuntuPackCatalog.RELEASE_BASE
    private const val PRIMARY_PREFIX = "https://github.com/xyu20071224-design/reader/releases/download/"

    fun isPrimary(url: String): Boolean = runCatching {
        val uri = URI(url)
        url.startsWith(PRIMARY_PREFIX) && uri.rawQuery == null && uri.rawFragment == null &&
            uri.userInfo == null && uri.port == -1 &&
            url.removePrefix(PRIMARY_PREFIX).matches(Regex("[A-Za-z0-9][A-Za-z0-9._+-]{0,100}/[A-Za-z0-9][A-Za-z0-9._+-]{0,180}"))
    }.getOrDefault(false)

    fun resolve(primary: String): String? = primary.takeIf(::isPrimary)
        ?.removePrefix(PRIMARY_PREFIX)?.let { "$BASE_URL/$it" }
}
