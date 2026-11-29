package com.linguareader.app.update

import com.linguareader.app.BuildConfig
import com.linguareader.shared.update.GitHubReleaseParser
import com.linguareader.shared.update.UbuntuPackCatalog
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URL
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.time.Instant
import javax.net.ssl.HttpsURLConnection

/** Explicit live main, deliberately not a JUnit test and never attached to normal check/build. */
object LiveUbuntuMirrorProbe {
    @JvmStatic
    fun main(args: Array<String>) {
        require(args.size == 2 && args[0] == "--confirm-network") {
            "Explicit use only: --confirm-network <new absolute report.json>"
        }
        require(File(args[1]).isAbsolute) { "Report path must be absolute" }
        val reportFile = File(args[1]).canonicalFile
        check(reportFile.parentFile.isDirectory || reportFile.parentFile.mkdirs()) { "Report directory unavailable" }
        check(reportFile.createNewFile()) { "Refusing to overwrite existing acceptance evidence" }
        val report = JSONObject()
            .put("验收类型", "显式真实 HTTPS 目录与生产下载器验收")
            .put("开始时间", Instant.now().toString())
            .put("成功", false)
            .put("JUnit测试", false)
            .put("普通CI自动运行", false)
            .put("目录地址", UbuntuPackCatalog.ENDPOINT)
            .put("JSON运行库", JSONObject::class.java.protectionDomain?.codeSource?.location?.toString().orEmpty())
            .put("应用版本码", BuildConfig.VERSION_CODE)
            .put("安装到用户数据", false)
            .put("TLS自定义信任或主机名绕过", false)
            .put("未验证范围", JSONArray(listOf("GitHub优先及UI开关选择", "资源安装", "Android实体设备", "即时取消阻塞网络")))
        var phase = "准备隔离临时目录"
        var failure: Throwable? = null
        var temporary: File? = null
        try {
            val tempParent = File(reportFile.parentFile, "live-mirror-temporary").canonicalFile
            check(tempParent.isDirectory || tempParent.mkdirs()) { "Temporary parent unavailable" }
            val directory = Files.createTempDirectory(tempParent.toPath(), "lr-live-ubuntu-").toFile().canonicalFile
            check(directory.parentFile == tempParent && directory.name.startsWith("lr-live-ubuntu-"))
            temporary = directory
            report.put("隔离下载目录", directory.absolutePath)
            runBlocking {
                phase = "标准 TLS 读取固定目录"
                val catalogConnection = openDefaultHttps(UbuntuPackCatalog.ENDPOINT)
                val body = try {
                    catalogConnection.requestMethod = "GET"
                    catalogConnection.instanceFollowRedirects = false
                    catalogConnection.connectTimeout = 10_000
                    catalogConnection.readTimeout = 15_000
                    catalogConnection.setRequestProperty("User-Agent", "LinguaReader-LiveAcceptance")
                    check(catalogConnection.responseCode == 200 && catalogConnection.url.toString() == UbuntuPackCatalog.ENDPOINT) {
                        "Fixed catalog must return HTTP 200 without redirect"
                    }
                    report.put("目录TLS", tlsEvidence(catalogConnection))
                    val declared = catalogConnection.compatibleContentLength()
                    check(declared <= UbuntuPackCatalog.MAX_CATALOG_BYTES) { "Catalog exceeds configured size limit" }
                    val bytes = catalogConnection.inputStream.use { input ->
                        val output = ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (true) {
                            coroutineContext.ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            check(output.size() + count <= UbuntuPackCatalog.MAX_CATALOG_BYTES) { "Catalog stream exceeds limit" }
                            output.write(buffer, 0, count)
                        }
                        output.toByteArray()
                    }
                    check(bytes.isNotEmpty() && (declared < 0 || bytes.size.toLong() == declared)) { "Incomplete catalog response" }
                    report.put("目录字节数", bytes.size).put("目录SHA256", sha256(bytes))
                    bytes.toString(Charsets.UTF_8)
                } finally {
                    catalogConnection.disconnect()
                }
                phase = "生产目录解析与资产选择"
                val assets = UbuntuPackCatalog.parse(body, BuildConfig.VERSION_CODE)
                check(assets.isNotEmpty()) { "Approved catalog has no compatible pack" }
                val asset = assets.minBy { it.bytes }
                check(asset.source == GitHubReleaseParser.PackSource.APPROVED_UBUNTU_CATALOG)
                val digest = asset.sha256 ?: error("Approved catalog did not provide SHA-256")
                report.put("资产", JSONObject().put("名称", asset.name).put("地址", asset.downloadUrl)
                    .put("可信字节数", asset.bytes).put("可信SHA256", digest).put("来源", asset.source.name))
                var assetConnection: HttpsURLConnection? = null
                var assetTls: JSONObject? = null
                var progressBytes = 0L
                val downloader = ReleaseAssetDownloader(connectionFactory = { source ->
                    check(source == asset.downloadUrl) { "Downloader requested an unexpected source" }
                    openDefaultHttps(source).also { assetConnection = it }
                })
                phase = "生产 downloadCatalogAsset 完整下载"
                val downloaded = downloader.downloadCatalogAsset(directory, asset.name, asset.downloadUrl,
                    asset.bytes, digest) { written, total ->
                    check(total == asset.bytes)
                    progressBytes = written
                    if (assetTls == null) assetTls = tlsEvidence(checkNotNull(assetConnection))
                }
                phase = "独立复算完整文件"
                val actualDigest = downloaded.inputStream().use { input ->
                    val hash = MessageDigest.getInstance("SHA-256")
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        hash.update(buffer, 0, count)
                    }
                    hex(hash.digest())
                }
                check(downloaded.length() == asset.bytes && progressBytes == asset.bytes && actualDigest == digest) {
                    "Independent full-file length/SHA check failed"
                }
                report.put("资产TLS", checkNotNull(assetTls)).put("实际字节数", downloaded.length())
                    .put("实际SHA256", actualDigest).put("生产下载器入口", "ReleaseAssetDownloader.downloadCatalogAsset")
                    .put("完整资源校验通过", true)
                report.put("成功", true)
            }
        } catch (error: Throwable) {
            failure = error
            report.put("成功", false).put("首个阻塞点", phase + ": " + (error.message ?: error.javaClass.name))
                .put("异常类型", error.javaClass.name)
        } finally {
            try {
                temporary?.let { directory ->
                    // Only direct files inside our newly created directory are owned. No recursive delete.
                    check(directory.name.startsWith("lr-live-ubuntu-"))
                    Files.newDirectoryStream(directory.toPath()).use { children ->
                        for (child in children) {
                            check(child.toAbsolutePath().normalize().parent == directory.toPath())
                            check(Files.isRegularFile(child, LinkOption.NOFOLLOW_LINKS)) { "Unexpected temporary child" }
                            Files.delete(child)
                        }
                    }
                    Files.delete(directory.toPath())
                }
                report.put("隔离下载清理完成", true)
            } catch (cleanup: Throwable) {
                if (failure == null) failure = cleanup
                report.put("成功", false).put("隔离下载清理完成", false)
                    .put("清理错误", cleanup.message ?: cleanup.javaClass.name)
            }
            report.put("结束时间", Instant.now().toString())
            reportFile.writeText(report.toString(2), Charsets.UTF_8)
        }
        println("LIVE_UBUNTU_MIRROR_REPORT " + reportFile.absolutePath)
        failure?.let { throw IllegalStateException("Live Ubuntu mirror acceptance failed; see report", it) }
    }

    private fun openDefaultHttps(source: String): HttpsURLConnection {
        require(source.startsWith(UbuntuPackCatalog.ORIGIN + "/"))
        val connection = URL(source).openConnection() as HttpsURLConnection
        check(connection.sslSocketFactory === HttpsURLConnection.getDefaultSSLSocketFactory())
        check(connection.hostnameVerifier === HttpsURLConnection.getDefaultHostnameVerifier())
        return connection
    }

    private fun tlsEvidence(connection: HttpsURLConnection): JSONObject {
        val chain = connection.serverCertificates.map { certificate ->
            val x509 = certificate as X509Certificate
            JSONObject().put("主题", x509.subjectX500Principal.name).put("颁发者", x509.issuerX500Principal.name)
                .put("有效期起", x509.notBefore.toInstant().toString()).put("有效期止", x509.notAfter.toInstant().toString())
                .put("SHA256指纹", sha256(x509.encoded))
                .put("SAN", JSONArray(x509.subjectAlternativeNames.orEmpty().map { it.toString() }))
        }
        return JSONObject().put("地址", connection.url.toString()).put("密码套件", connection.cipherSuite)
            .put("JDK默认SSLSocketFactory", connection.sslSocketFactory === HttpsURLConnection.getDefaultSSLSocketFactory())
            .put("JDK默认HostnameVerifier", connection.hostnameVerifier === HttpsURLConnection.getDefaultHostnameVerifier())
            .put("证书链", JSONArray(chain))
    }

    private fun sha256(bytes: ByteArray): String = hex(MessageDigest.getInstance("SHA-256").digest(bytes))
    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
