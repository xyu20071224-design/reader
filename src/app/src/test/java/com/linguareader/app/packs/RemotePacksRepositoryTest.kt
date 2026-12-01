package com.linguareader.app.packs

import com.linguareader.shared.packs.RemotePack
import com.linguareader.shared.packs.PackType
import com.linguareader.shared.packs.RemotePackClient
import com.linguareader.shared.update.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class RemotePacksRepositoryTest {
    @get:Rule val temporary = TemporaryFolder()
    private val serverPack = RemotePack("server.lrpack", "https://packs.example/server.lrpack", 3,
        "0".repeat(64), packId = "dictionary", version = "1")
    private val githubAsset = ReleaseAsset("github:${ReleaseUrls.REPOSITORY}", "github.lrpack",
        "https://github.com/${ReleaseUrls.REPOSITORY}/releases/download/v99.0.0/github.lrpack",
        bytes = 3, sha256 = "1".repeat(64))
    private val approvedPack = serverPack.copy(
        downloadUrl = "${UbuntuPackCatalog.ORIGIN}/packs/files/${serverPack.sha256}/${serverPack.name}",
        type = PackType.DICTIONARY, minAppVersion = 1)

    private class Server(var rows: List<RemotePack>) : RemotePacksRepository.Server {
        var catalogs = 0
        var downloads = 0
        var approvedCatalog = false
        var approvedDownload = false
        var list: suspend () -> List<RemotePack> = { rows }
        var transfer: suspend (RemotePack, File, (Long, Long) -> Unit) -> File = { pack, directory, progress ->
            directory.mkdirs(); progress(3, 3); File(directory, pack.name).apply { writeText("abc") }
        }
        override suspend fun catalog(approvedUbuntuOnly: Boolean): List<RemotePack> {
            approvedCatalog = approvedUbuntuOnly
            catalogs++; return list()
        }
        override suspend fun download(pack: RemotePack, directory: File, approvedUbuntuOnly: Boolean, progress: (Long, Long) -> Unit): File {
            approvedDownload = approvedUbuntuOnly
            downloads++; return transfer(pack, directory, progress)
        }
    }
    private class Source(var assets: List<ReleaseAsset>) : ReleaseSource {
        var calls = 0
        var list: suspend () -> List<ReleaseAsset> = { assets }
        var prerelease = false
        override val id = "github:${ReleaseUrls.REPOSITORY}"
        override val assetPolicy = ReleaseUrls.gitHubAssets
        override suspend fun latestRelease(): ReleaseRecord {
            calls++; return ReleaseRecord("fixture", "v99.0.0", "", "", prerelease = prerelease, assets = list())
        }
        override suspend fun fetchPage(cursor: String?) = error("No history pagination for resource discovery")
    }
    private class Transport : ReleaseHttpTransport {
        var asset: ReleaseAsset? = null
        var calls = 0
        var beforeTransfer: suspend () -> Unit = {}
        override suspend fun text(url: String, policy: ReleaseUrlPolicy, maxBytes: Long) = error("Unexpected metadata request")
        override suspend fun download(asset: ReleaseAsset, directory: File, policy: ReleaseUrlPolicy,
            maxBytes: Long, onProgress: (Long, Long) -> Unit): File {
            calls++; this.asset = asset; assertTrue(policy.allows(asset.transportUrl))
            beforeTransfer()
            directory.mkdirs()
            onProgress(3, 3); return File(directory, "selected.lrpack").apply { writeText("abc") }
        }
    }
    private fun repository(server: Server, source: Source = Source(listOf(githubAsset)),
        transport: Transport = Transport(), ubuntu: Transport = Transport()) =
        RemotePacksRepository(temporary.newFolder(), server, source, transport, ubuntu)

    @Test fun constructionIsOfflineAndServerDiscoveryDoesNotReadReleaseMetadata() = runBlocking {
        val server = Server(listOf(serverPack)); val source = Source(listOf(githubAsset))
        val repo = repository(server, source)
        assertEquals(0, server.catalogs); assertEquals(0, source.calls)
        assertEquals(listOf(serverPack), repo.load(RemotePackOrigin.SERVER).getOrThrow())
        assertEquals(1, server.catalogs); assertEquals(0, source.calls)
    }
    @Test fun aServerRowMustBeDiscoveredBeforeItCanDownload() = runBlocking {
        val server = Server(listOf(serverPack)); val repo = repository(server)
        assertTrue(repo.download(serverPack) { _, _ -> }.isFailure)
        assertEquals(0, server.downloads)
        repo.load(RemotePackOrigin.SERVER).getOrThrow()
        assertEquals("abc", repo.download(serverPack) { _, _ -> }.getOrThrow().readText())
        assertEquals(1, server.downloads)
    }
    @Test fun changingAnyDiscoveredIdentityFieldRejectsTheRowWithoutOpeningTheNetwork() = runBlocking {
        val server = Server(listOf(serverPack)); val repo = repository(server)
        repo.load(RemotePackOrigin.SERVER).getOrThrow()
        for (changed in listOf(serverPack.copy(downloadUrl = "https://other.example/server.lrpack"),
            serverPack.copy(sha256 = "f".repeat(64)), serverPack.copy(bytes = 4), serverPack.copy(version = "2"))) {
            assertTrue(repo.download(changed) { _, _ -> }.isFailure)
        }
        assertEquals(0, server.downloads)
    }
    @Test fun aFailedRefreshClearsThePreviousDownloadAuthorization() = runBlocking {
        val server = Server(listOf(serverPack)); val repo = repository(server)
        repo.load(RemotePackOrigin.SERVER).getOrThrow()
        server.list = { error("offline") }
        assertTrue(repo.load(RemotePackOrigin.SERVER).isFailure)
        assertTrue(repo.download(serverPack) { _, _ -> }.isFailure)
        assertEquals(0, server.downloads)
    }
    @Test fun changingThePublicMirrorListCannotMutateThePrivateDiscoverySnapshot() = runBlocking {
        val pack = serverPack.copy(mirrors = mutableListOf("https://one.example/pack.lrpack", "https://two.example/pack.lrpack"))
        val server = Server(listOf(pack)); val repo = repository(server)
        val publicRow = repo.load(RemotePackOrigin.SERVER).getOrThrow().single()
        (publicRow.mirrors as MutableList<String>)[0] = "https://other.example/pack.lrpack"
        assertTrue(repo.download(publicRow) { _, _ -> }.isFailure)
        assertEquals(0, server.downloads)
    }
    @Test fun switchingToGitHubCannotReuseAServerRowAndPassesTheOriginalReleaseAsset() = runBlocking {
        val server = Server(listOf(serverPack)); val source = Source(listOf(githubAsset)); val transport = Transport()
        val repo = repository(server, source, transport)
        repo.load(RemotePackOrigin.SERVER).getOrThrow()
        val selected = repo.load(RemotePackOrigin.GITHUB).getOrThrow().single()
        assertTrue(repo.download(serverPack) { _, _ -> }.isFailure)
        assertEquals("abc", repo.download(selected) { _, _ -> }.getOrThrow().readText())
        assertSame(githubAsset, transport.asset)
        assertEquals(0, server.downloads); assertEquals(1, transport.calls)
    }
    @Test fun aLateCatalogCannotOverwriteTheNewSourceSelection() = runBlocking {
        val server = Server(listOf(serverPack)); val source = Source(listOf(githubAsset)); val transport = Transport()
        val entered = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
        server.list = { entered.complete(Unit); release.await(); listOf(serverPack) }
        val repo = repository(server, source, transport)
        val old = async { repo.load(RemotePackOrigin.SERVER) }; entered.await()
        val current = repo.load(RemotePackOrigin.GITHUB).getOrThrow().single()
        release.complete(Unit)
        assertTrue(old.await().isFailure)
        assertTrue(repo.download(current) { _, _ -> }.isSuccess)
        assertSame(githubAsset, transport.asset)
    }
    @Test fun invalidatingDuringTransferRejectsTheResultAndRetainsTheVerifiedContentCache() = runBlocking {
        val server = Server(listOf(serverPack)); val entered = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
        var file: File? = null
        server.transfer = { pack, dir, _ ->
            dir.mkdirs(); file = File(dir, pack.name).apply { writeText("abc") }
            entered.complete(Unit); release.await(); requireNotNull(file)
        }
        val repo = repository(server)
        repo.load(RemotePackOrigin.SERVER).getOrThrow()
        val old = async { repo.download(serverPack) { _, _ -> } }; entered.await()
        repo.invalidate(); release.complete(Unit)
        assertTrue(old.await().isFailure)
        assertTrue("Content-addressed server cache is not an exclusive request temporary", requireNotNull(file).exists())
    }
    @Test fun cancellingADownloadPropagatesAndAllowsAnExplicitRetryOfTheSameSelection() = runBlocking {
        val server = Server(listOf(serverPack)); val repo = repository(server)
        repo.load(RemotePackOrigin.SERVER).getOrThrow()
        val normal = server.transfer
        server.transfer = { _, _, _ -> throw CancellationException("user cancelled") }
        try { repo.download(serverPack) { _, _ -> }; fail("Cancellation must propagate") }
        catch (_: CancellationException) { }
        server.transfer = normal
        assertTrue(repo.download(serverPack) { _, _ -> }.isSuccess)
    }
    @Test fun anOldCompletionMustNotDeleteACacheFileAlreadyReusedByTheNewSelection() = runBlocking {
        val server = Server(listOf(serverPack)); val entered = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
        var calls = 0
        server.transfer = { pack, dir, _ ->
            dir.mkdirs()
            val file = File(dir, pack.name).apply { if (!exists()) writeText("abc") }
            if (++calls == 1) { entered.complete(Unit); release.await() }
            file
        }
        val repo = repository(server)
        repo.load(RemotePackOrigin.SERVER).getOrThrow()
        val old = async { repo.download(serverPack) { _, _ -> } }; entered.await()
        repo.load(RemotePackOrigin.SERVER).getOrThrow()
        val current = repo.download(serverPack) { _, _ -> }.getOrThrow()
        release.complete(Unit)
        assertTrue(old.await().isFailure)
        assertTrue("A stale request deleted the current download's verified content cache", current.isFile)
        assertEquals("abc", current.readText())
    }
    @Test fun changingAPublicRowAfterMembershipValidationCannotChangeTheTransferMirrors() = runBlocking {
        val original = listOf("https://one.example/pack.lrpack", "https://two.example/pack.lrpack")
        val server = Server(listOf(serverPack.copy(mirrors = original)))
        val entered = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
        var observed = emptyList<String>()
        server.transfer = { pack, dir, _ ->
            entered.complete(Unit); release.await(); observed = pack.mirrors.toList()
            dir.mkdirs(); File(dir, pack.name).apply { writeText("abc") }
        }
        val repo = repository(server)
        val public = repo.load(RemotePackOrigin.SERVER).getOrThrow().single()
        val download = async { repo.download(public) { _, _ -> } }; entered.await()
        (public.mirrors as MutableList<String>)[0] = "https://other.example/pack.lrpack"
        release.complete(Unit)
        assertTrue(download.await().isSuccess)
        assertEquals(original, observed)
    }
    @Test fun cancelledOldDiscoveryCannotClearANewerGitHubSelection() = runBlocking {
        val server = Server(listOf(serverPack)); val entered = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
        server.list = { withContext(NonCancellable) { entered.complete(Unit); release.await(); listOf(serverPack) } }
        val transport = Transport(); val repo = repository(server, transport = transport)
        val old = launch { repo.load(RemotePackOrigin.SERVER) }; entered.await()
        val current = repo.load(RemotePackOrigin.GITHUB).getOrThrow().single()
        old.cancel(); release.complete(Unit); old.join()
        assertTrue(repo.download(current) { _, _ -> }.isSuccess)
        assertEquals(1, transport.calls)
    }
    @Test fun anAssetFromAnotherReleaseSourceCannotBeLabelledAsGitHub() = runBlocking {
        val server = Server(listOf(serverPack)); val source = Source(listOf(githubAsset.copy(sourceId = "other")))
        val repo = repository(server, source)
        assertTrue(repo.load(RemotePackOrigin.GITHUB).isFailure)
        assertTrue(repo.download(serverPack) { _, _ -> }.isFailure)
    }
    @Test fun unknownGitHubSizesAreNotEnabledAsVerifiableDownloads() = runBlocking {
        val repo = repository(Server(emptyList()), Source(listOf(githubAsset.copy(bytes = null), githubAsset.copy(bytes = 0))))
        assertEquals(emptyList<RemotePack>(), repo.load(RemotePackOrigin.GITHUB).getOrThrow())
    }

    @Test fun preferredUsesGitHubFirstAndDoesNotContactUbuntuWhenDisabled() = runBlocking {
        val server = Server(listOf(approvedPack))
        val source = Source(listOf(githubAsset))
        val repo = repository(server, source)
        val (origin, packs) = repo.loadPreferred(true).getOrThrow()
        assertEquals(RemotePackOrigin.GITHUB, origin)
        assertEquals(githubAsset.canonicalUrl, packs.single().downloadUrl)
        source.assets = emptyList()
        assertEquals(RemotePackOrigin.GITHUB to emptyList<RemotePack>(), repo.loadPreferred(false).getOrThrow())
        source.list = { throw ReleaseTransportException("offline") }
        assertTrue(repo.loadPreferred(false).isFailure)
        assertEquals(0, server.catalogs)
    }

    @Test fun preferredUsesTheApprovedCatalogOnlyForEmptyOrNetworkFailure() = runBlocking {
        val server = Server(listOf(approvedPack))
        val source = Source(emptyList())
        val repo = repository(server, source)
        assertEquals(RemotePackOrigin.SERVER to listOf(approvedPack), repo.loadPreferred(true).getOrThrow())
        source.list = { throw ReleaseTransportException("offline") }
        assertEquals(RemotePackOrigin.SERVER to listOf(approvedPack), repo.loadPreferred(true).getOrThrow())
        assertTrue(server.approvedCatalog)
        val progress = mutableListOf<Long>()
        repo.download(approvedPack) { done, _ -> progress += done }.getOrThrow()
        assertTrue(server.approvedDownload)
        assertEquals(listOf(3L), progress)
        assertEquals(2, source.calls)
        assertEquals(2, server.catalogs)
    }

    @Test fun invalidGitHubMetadataLocalFailuresAndCancellationNeverSwitchSources() = runBlocking {
        val server = Server(listOf(approvedPack))
        val source = Source(emptyList())
        val repo = repository(server, source)
        for (asset in listOf(githubAsset.copy(sourceId = "other"), githubAsset.copy(bytes = null),
            githubAsset.copy(canonicalUrl = "https://other.example/github.lrpack"),
            githubAsset.copy(transportUrl = "https://other.example/github.lrpack"))) {
            source.assets = listOf(asset)
            assertTrue(repo.loadPreferred(true).isFailure)
        }
        source.list = { throw IOException("local I/O") }
        assertTrue(repo.loadPreferred(true).isFailure)
        source.list = { emptyList() }
        source.prerelease = true
        assertTrue(repo.loadPreferred(true).isFailure)
        source.list = { throw CancellationException("user cancelled") }
        try { repo.loadPreferred(true); fail("Cancellation must propagate") }
        catch (_: CancellationException) { }
        assertEquals(0, server.catalogs)
    }

    @Test fun automaticServerRejectsOffOriginAndUnboundRowsWhileExplicitCatalogKeepsItsOwnMirrors() = runBlocking {
        val server = Server(emptyList())
        val repo = repository(server, Source(emptyList()))
        for (untrusted in listOf(
            approvedPack.copy(downloadUrl = serverPack.downloadUrl),
            approvedPack.copy(mirrors = listOf(serverPack.downloadUrl)),
            approvedPack.copy(sha256 = "f".repeat(64)),
            approvedPack.copy(bytes = 0))) {
            server.rows = listOf(untrusted)
            assertTrue(repo.loadPreferred(true).isFailure)
            assertTrue(repo.download(untrusted) { _, _ -> }.isFailure)
        }
        server.rows = listOf(serverPack)
        repo.load(RemotePackOrigin.SERVER).getOrThrow()
        repo.download(serverPack) { _, _ -> }.getOrThrow()
        assertFalse(server.approvedCatalog)
        assertFalse(server.approvedDownload)
    }

    @Test fun aSupersededGitHubRequestCannotStartFallbackOrClearTheNewSelection() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val server = Server(listOf(serverPack))
        val source = Source(emptyList()).apply {
            list = { entered.complete(Unit); resume.await(); throw ReleaseTransportException("offline") }
        }
        val repo = repository(server, source)
        val stale = async { repo.loadPreferred(true) }
        entered.await()
        repo.load(RemotePackOrigin.SERVER).getOrThrow()
        resume.complete(Unit)
        assertTrue(stale.await().isFailure)
        assertEquals(1, server.catalogs)
        assertFalse(server.approvedCatalog)
        assertTrue(repo.download(serverPack) { _, _ -> }.isSuccess)
    }

    @Test fun aLateUbuntuCatalogCannotPublishAfterANewerGitHubSelection() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val server = Server(listOf(approvedPack)).apply {
            list = { entered.complete(Unit); resume.await(); rows }
        }
        val source = Source(emptyList())
        val repo = repository(server, source)
        val stale = async { repo.loadPreferred(true) }
        entered.await()
        source.assets = listOf(githubAsset)
        val current = repo.loadPreferred(true).getOrThrow().second.single()
        resume.complete(Unit)
        assertTrue(stale.await().isFailure)
        assertTrue(repo.download(current) { _, _ -> }.isSuccess)
        assertTrue(repo.download(approvedPack) { _, _ -> }.isFailure)
    }

    @Test fun approvedMirrorDownloadUsesGitHubDigestAndNeverAsksASecondCatalog() = runBlocking {
        val github = Transport().apply { beforeTransfer = { throw ReleaseTransportException("unavailable") } }
        val ubuntu = Transport()
        val server = Server(emptyList())
        val repo = repository(server, transport = github, ubuntu = ubuntu)
        val row = repo.loadPreferred(true).getOrThrow().second.single()
        val progress = mutableListOf<Long>()
        repo.download(row) { done, _ -> progress += done }.getOrThrow()
        assertEquals(githubAsset.copy(transportUrl = "${UbuntuPackCatalog.RELEASE_BASE}/v99.0.0/github.lrpack"), ubuntu.asset)
        assertEquals(listOf(3L), progress)
        assertEquals(0, server.catalogs)
    }

    @Test fun fallbackDownloadRequiresOptInDigestAnActiveSelectionAndANetworkFailure() = runBlocking {
        val github = Transport()
        val ubuntu = Transport()
        val source = Source(listOf(githubAsset.copy(sha256 = null)))
        val repo = repository(Server(emptyList()), source, github, ubuntu)
        github.beforeTransfer = { throw ReleaseTransportException("offline") }
        suspend fun attempt(allowUbuntu: Boolean): Result<File> {
            val row = repo.loadPreferred(allowUbuntu).getOrThrow().second.single()
            return repo.download(row) { _, _ -> }
        }
        assertTrue(attempt(true).isFailure)
        source.assets = listOf(githubAsset)
        assertTrue(attempt(false).isFailure)
        github.beforeTransfer = { throw IllegalStateException("digest mismatch") }
        assertTrue(attempt(true).isFailure)
        github.beforeTransfer = { repo.invalidate(); throw ReleaseTransportException("offline") }
        assertTrue(attempt(true).isFailure)
        github.beforeTransfer = { throw CancellationException("cancelled") }
        try { attempt(true); fail("Cancellation must propagate") }
        catch (_: CancellationException) { }
        assertEquals(0, ubuntu.calls)
    }

    @Test fun approvedDiscoveryUsesTheFixedEndpointAndFullyValidatedCatalogIdentity() = runBlocking {
        val body = """{"formatVersion":1,"packs":[{"packId":"dictionary","version":"1","type":"dictionary",
            "minAppVersion":1,"name":"server.lrpack","bytes":3,"sha256":"${approvedPack.sha256}",
            "urls":["${approvedPack.downloadUrl}"]}]}"""
        val transport = object : ReleaseHttpTransport by Transport() {
            override suspend fun text(url: String, policy: ReleaseUrlPolicy, maxBytes: Long): ReleaseHttpResponse {
                assertEquals(UbuntuPackCatalog.ENDPOINT, url)
                assertEquals(UbuntuPackCatalog.MAX_CATALOG_BYTES.toLong(), maxBytes)
                assertTrue(policy.allows(url))
                assertFalse(policy.allows("https://other.example/index.json"))
                return ReleaseHttpResponse(body, emptyMap(), url)
            }
        }
        val catalog = RemotePacksRepository.CatalogServer(1, "https://other.example/index.json", approvedTransport = transport)
        assertEquals(listOf(approvedPack), catalog.catalog(true))
    }

    @Test fun approvedResumableTransferNeverFollowsEvenASameOriginRedirect() = runBlocking {
        val requested = mutableListOf<String>()
        val client = RemotePackClient { url ->
            requested += url
            object : HttpURLConnection(URL(url)) {
                override fun disconnect() {}
                override fun usingProxy() = false
                override fun connect() {}
                override fun getResponseCode() = 302
                override fun getHeaderField(name: String?) = if (name == "Location") "/different/file" else null
            }
        }
        val catalog = RemotePacksRepository.CatalogServer(1, client = client)
        try {
            catalog.download(approvedPack, temporary.newFolder(), true) { _, _ -> }
            fail("Approved catalog followed an asset redirect")
        } catch (_: IOException) { }
        assertEquals(listOf(approvedPack.downloadUrl), requested)
    }
}
