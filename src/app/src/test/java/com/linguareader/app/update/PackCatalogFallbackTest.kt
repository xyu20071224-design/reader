package com.linguareader.app.update

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.linguareader.shared.update.GitHubReleaseParser
import com.linguareader.shared.update.UbuntuPackCatalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.File
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL
import java.security.MessageDigest
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
class PackCatalogFallbackTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val api = "https://api.github.com/repos/xyu20071224-design/reader/releases/latest"
    private val payload = "verified resource pack outer bytes".toByteArray()
    private val sha = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }
    private val asset = "${UbuntuPackCatalog.ORIGIN}/packs/files/$sha/ecdict-1.0.0.lrpack"
    private fun catalog(url: String = asset): String = """{
      "formatVersion":1,"packs":[{"packId":"ecdict","version":"1.0.0","type":"dictionary",
      "name":"ecdict-1.0.0.lrpack","minAppVersion":1,"bytes":${payload.size},
      "sha256":"$sha","urls":["$url"]}]
    }"""
    private fun response(source: String, body: String) = object : HttpURLConnection(URL(source)) {
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun getResponseCode() = 200
        override fun getInputStream() = ByteArrayInputStream(body.toByteArray())
    }

    /** Real loopback HTTP byte streams behind only the injected logical HTTPS transport. */
    private class LocalSource(private val bodies: Map<String, ByteArray>) : AutoCloseable {
        private val server = ServerSocket(0)
        init {
            thread(isDaemon = true) {
                runCatching {
                    while (!server.isClosed) server.accept().use { socket ->
                        val reader = socket.getInputStream().bufferedReader()
                        val path = reader.readLine()!!.split(' ')[1]
                        while (true) { if (reader.readLine().isNullOrEmpty()) break }
                        val body = bodies[path] ?: ByteArray(0)
                        val status = if (bodies.containsKey(path)) "200 OK" else "404 Not Found"
                        socket.getOutputStream().use { out ->
                            out.write(("HTTP/1.1 $status\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n").toByteArray())
                            out.write(body)
                            out.flush()
                        }
                    }
                }
            }
        }
        fun connection(source: String): HttpURLConnection {
            val local = URL("http://127.0.0.1:${server.localPort}${URL(source).path}").openConnection() as HttpURLConnection
            return object : HttpURLConnection(URL(source)) {
                override fun connect() = local.connect()
                override fun disconnect() = local.disconnect()
                override fun usingProxy() = false
                override fun getResponseCode() = local.responseCode
                override fun getInputStream() = local.inputStream
                override fun getHeaderField(name: String?) = local.getHeaderField(name)
            }
        }
        override fun close() = server.close()
    }

    @Test fun `network failure or empty GitHub catalog uses approved catalog then verifies downloaded pack`() = runBlocking {
        for (networkFailure in listOf(true, false)) {
            AppUpdateSettings.save(context, AppUpdateSettings(ubuntuMirrorEnabled = true))
            val calls = mutableListOf<String>()
            LocalSource(mapOf("/packs/index.json" to catalog().toByteArray(), URL(asset).path to payload)).use { local ->
                val repository = AppUpdateRepository(context) { source ->
                    calls += source
                    if (source == api) {
                        if (networkFailure) throw ConnectException("GitHub offline")
                        response(source, """{"tag_name":"v2.3.1","assets":[]}""")
                    } else local.connection(source)
                }
                val pack = repository.fetchPackAssets().getOrThrow().single()
                assertEquals(GitHubReleaseParser.PackSource.APPROVED_UBUNTU_CATALOG, pack.source)
                val file = repository.downloadPack(pack) { _, _ -> }.getOrThrow()
                assertArrayEquals(payload, file.readBytes())
                assertEquals(listOf(api, UbuntuPackCatalog.ENDPOINT, asset), calls)
            }
        }
    }

    @Test fun `disabled source preserves GitHub network or empty result without catalog request`() = runBlocking {
        AppUpdateSettings.save(context, AppUpdateSettings())
        for (networkFailure in listOf(true, false)) {
            val calls = mutableListOf<String>()
            val repository = AppUpdateRepository(context) { source ->
                calls += source
                check(source == api)
                if (networkFailure) throw ConnectException("offline")
                response(source, """{"tag_name":"v2.3.1","assets":[]}""")
            }
            val result = repository.fetchPackAssets()
            if (networkFailure) assertTrue(result.isFailure) else assertTrue(result.getOrThrow().isEmpty())
            assertEquals(listOf(api), calls)
        }
    }

    @Test fun `available GitHub packs do not contact Ubuntu catalog`() = runBlocking {
        AppUpdateSettings.save(context, AppUpdateSettings(ubuntuMirrorEnabled = true))
        val calls = mutableListOf<String>()
        val repository = AppUpdateRepository(context) { source ->
            calls += source
            response(source, """{"tag_name":"v2.3.1","assets":[{"name":"one.lrpack",
              "browser_download_url":"https://github.com/xyu20071224-design/reader/releases/download/v2.3.1/one.lrpack","size":12}]}""")
        }
        val pack = repository.fetchPackAssets().getOrThrow().single()
        assertEquals(GitHubReleaseParser.PackSource.GITHUB_RELEASE, pack.source)
        assertEquals(listOf(api), calls)
    }

    @Test fun `unapproved catalog URL or missing digest is a visible failure`() = runBlocking {
        AppUpdateSettings.save(context, AppUpdateSettings(ubuntuMirrorEnabled = true))
        for (body in listOf(catalog(asset.replace("https:", "http:")),
            JSONObject(catalog()).apply { getJSONArray("packs").getJSONObject(0).remove("sha256") }.toString())) {
            val calls = mutableListOf<String>()
            LocalSource(mapOf("/packs/index.json" to body.toByteArray())).use { local ->
                val repository = AppUpdateRepository(context) { source ->
                    calls += source
                    if (source == api) throw ConnectException("offline") else local.connection(source)
                }
                assertTrue(repository.fetchPackAssets().isFailure)
                assertEquals(listOf(api, UbuntuPackCatalog.ENDPOINT), calls)
            }
        }
    }

    @Test fun `catalog asset hash failure and disabled consent preserve old files`() = runBlocking {
        AppUpdateSettings.save(context, AppUpdateSettings(ubuntuMirrorEnabled = true))
        val directory = context.getExternalFilesDir("packs-download")!!.apply { mkdirs() }
        val existing = File(directory, "ecdict-1.0.0.lrpack").apply { writeText("keep existing resource") }
        val before = directory.listFiles()!!.toSet()
        val pack = UbuntuPackCatalog.parse(catalog(), 100).single()
        val corrupt = payload.copyOf().apply { this[0] = (this[0] + 1).toByte() }
        LocalSource(mapOf(URL(asset).path to corrupt)).use { local ->
            val repository = AppUpdateRepository(context) { local.connection(it) }
            assertTrue(repository.downloadPack(pack) { _, _ -> }.isFailure)
        }
        assertEquals(before, directory.listFiles()!!.toSet())
        assertEquals("keep existing resource", existing.readText())
        AppUpdateSettings.save(context, AppUpdateSettings())
        val disabled = AppUpdateRepository(context) { error("disabled source must not connect") }
        assertTrue(disabled.downloadPack(pack) { _, _ -> }.isFailure)
        assertEquals(before, directory.listFiles()!!.toSet())
    }

    @Test fun `cancellation and invalid GitHub metadata do not trigger a second source`() = runBlocking {
        AppUpdateSettings.save(context, AppUpdateSettings(ubuntuMirrorEnabled = true))
        val calls = mutableListOf<String>()
        val cancelled = AppUpdateRepository(context) { source -> calls += source; throw CancellationException("cancel") }
        try { cancelled.fetchPackAssets(); fail("cancellation swallowed") } catch (_: CancellationException) { }
        assertEquals(listOf(api), calls)
        calls.clear()
        val malformed = AppUpdateRepository(context) { source -> calls += source; response(source, "not JSON") }
        assertTrue(malformed.fetchPackAssets().isFailure)
        assertEquals(listOf(api), calls)
    }

    @Test fun `catalog asset cancellation is propagated without deleting an existing resource`() = runBlocking {
        AppUpdateSettings.save(context, AppUpdateSettings(ubuntuMirrorEnabled = true))
        val directory = context.getExternalFilesDir("packs-download")!!.apply { mkdirs() }
        val existing = File(directory, "ecdict-1.0.0.lrpack").apply { writeText("keep existing") }
        val before = directory.listFiles()!!.toSet()
        val pack = UbuntuPackCatalog.parse(catalog(), 100).single()
        LocalSource(mapOf(URL(asset).path to payload)).use { local ->
            val repository = AppUpdateRepository(context) { local.connection(it) }
            try { repository.downloadPack(pack) { _, _ -> throw CancellationException("cancel") }; fail() }
            catch (_: CancellationException) { }
        }
        assertEquals(before, directory.listFiles()!!.toSet())
        assertEquals("keep existing", existing.readText())
    }

    @Test fun `discovered APK uses its GitHub digest for opted-in HTTP failure fallback`() = runBlocking {
        AppUpdateSettings.save(context, AppUpdateSettings(ubuntuMirrorEnabled = true))
        val calls = mutableListOf<String>()
        val url = "https://github.com/xyu20071224-design/reader/releases/download/v99.0.0/reader.apk"
        val mirror = UbuntuReleaseMirror.resolve(url)!!
        val metadata = """{"tag_name":"v99.0.0","assets":[{"name":"reader.apk","browser_download_url":"$url",
            "size":${payload.size},"digest":"sha256:${sha.uppercase()}"}]}"""
        LocalSource(mapOf(URL(mirror).path to payload)).use { local ->
            val repo = AppUpdateRepository(context) { source ->
                calls += source
                when (source) {
                    api -> response(source, metadata)
                    url -> object : HttpURLConnection(URL(source)) {
                        override fun connect() = Unit
                        override fun disconnect() = Unit
                        override fun usingProxy() = false
                        override fun getResponseCode() = 503
                    }
                    mirror -> local.connection(source)
                    else -> error("Unexpected request $source")
                }
            }
            val info = (repo.check() as UpdateCheckOutcome.Available).info
            assertEquals(sha, info.sha256)
            val file = repo.download(info.copy(sha256 = "0".repeat(64))) { _, _ -> }.getOrThrow()
            try { assertArrayEquals(payload, file.readBytes()) } finally { file.delete() }
            assertEquals(listOf(api, url, mirror), calls)
        }
    }

    @Test fun `explicit custom catalog failure or empty list never contacts Ubuntu`() = runBlocking {
        val custom = "https://mirror.example/releases/index.json"
        val empty = """{"schemaVersion":1,"repository":"xyu20071224-design/reader","latestTag":null,"releases":[]}"""
        AppUpdateSettings.save(context, AppUpdateSettings(catalogUrl = custom, ubuntuMirrorEnabled = true))
        for (offline in listOf(true, false)) {
            val calls = mutableListOf<String>()
            val repo = AppUpdateRepository(context) { source ->
                calls += source
                if (offline) throw ConnectException("custom catalog offline")
                response(source, empty)
            }
            val result = repo.fetchPackAssets()
            if (offline) assertTrue(result.isFailure) else assertTrue(result.getOrThrow().isEmpty())
            assertEquals(listOf(custom), calls)
        }
    }

    @Test fun `invalid GitHub pack metadata cannot select Ubuntu even with consent`() = runBlocking {
        AppUpdateSettings.save(context, AppUpdateSettings(ubuntuMirrorEnabled = true))
        for (metadata in listOf("""{"tag_name":"v99"}""",
            """{"tag_name":"v99","assets":[{"name":"test.lrpack","browser_download_url":"https://other.example/test.lrpack"}]}""")) {
            val calls = mutableListOf<String>()
            val repo = AppUpdateRepository(context) { source -> calls += source; response(source, metadata) }
            assertTrue(repo.fetchPackAssets().isFailure)
            assertEquals(listOf(api), calls)
        }
    }

    @Test fun `switching release source or revoking mirror consent invalidates a discovered Ubuntu pack`() = runBlocking {
        for (switchCatalog in listOf(true, false)) {
            AppUpdateSettings.save(context, AppUpdateSettings(ubuntuMirrorEnabled = true))
            val calls = mutableListOf<String>()
            val repo = AppUpdateRepository(context) { source ->
                calls += source
                if (source == api) throw ConnectException("offline")
                response(source, catalog())
            }
            val pack = repo.fetchPackAssets().getOrThrow().single()
            if (switchCatalog) {
                repo.setCatalogUrl("https://custom.example/releases/index.json")
                repo.setCatalogUrl(null)
            } else {
                repo.setUbuntuMirror(false)
                repo.setUbuntuMirror(true)
                assertEquals(0L, repo.sourceGeneration())
            }
            assertTrue(repo.downloadPack(pack) { _, _ -> }.isFailure)
            assertEquals(listOf(api, UbuntuPackCatalog.ENDPOINT), calls)
        }
    }
}
