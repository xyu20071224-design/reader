package com.linguareader.app.packs

import com.linguareader.app.update.downloadReleaseAssetWithFallback
import com.linguareader.shared.packs.RemotePack
import com.linguareader.shared.packs.RemotePackCatalog
import com.linguareader.shared.packs.RemotePackClient
import com.linguareader.shared.update.GitHubReleaseSource
import com.linguareader.shared.update.HttpReleaseTransport
import com.linguareader.shared.update.ReleaseAsset
import com.linguareader.shared.update.ReleaseHttpTransport
import com.linguareader.shared.update.ReleaseSource
import com.linguareader.shared.update.ReleaseTransportException
import com.linguareader.shared.update.ReleaseUrlPolicy
import com.linguareader.shared.update.ReleaseUrls
import com.linguareader.shared.update.UbuntuPackCatalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.coroutineContext

/** A manual discovery authorizes downloads only for its selected catalog and fallback policy. */
internal class RemotePacksRepository(
    private val directory: File,
    private val server: Server,
    private val github: ReleaseSource = GitHubReleaseSource(),
    private val githubTransport: ReleaseHttpTransport = HttpReleaseTransport(),
    private val ubuntuTransport: ReleaseHttpTransport = HttpReleaseTransport(followRedirects = false)
) {
    interface Server {
        suspend fun catalog(approvedUbuntuOnly: Boolean): List<RemotePack>
        suspend fun download(pack: RemotePack, directory: File, approvedUbuntuOnly: Boolean, progress: (Long, Long) -> Unit): File
    }

    class CatalogServer(
        private val appVersion: Int,
        private val url: String = RemotePackCatalog.DEFAULT_URL,
        private val client: RemotePackClient = RemotePackClient(),
        private val approvedTransport: ReleaseHttpTransport = HttpReleaseTransport(followRedirects = false)
    ) : Server {
        override suspend fun catalog(approvedUbuntuOnly: Boolean): List<RemotePack> {
            if (!approvedUbuntuOnly) return client.fetchCatalog(appVersion, url).getOrThrow()
            val endpoint = UbuntuPackCatalog.ENDPOINT
            val response = approvedTransport.text(endpoint, ReleaseUrlPolicy { it == endpoint },
                UbuntuPackCatalog.MAX_CATALOG_BYTES.toLong())
            require(response.finalUrl == endpoint) { "Ubuntu 资源目录地址已改变" }
            return UbuntuPackCatalog.parsePacks(response.body, appVersion)
        }

        override suspend fun download(pack: RemotePack, directory: File, approvedUbuntuOnly: Boolean, progress: (Long, Long) -> Unit): File =
            if (approvedUbuntuOnly) client.downloadApprovedUbuntu(pack, directory, progress).getOrThrow()
            else client.download(pack, directory, progress).getOrThrow()
    }

    private class Selection(
        val origin: RemotePackOrigin,
        val packs: List<RemotePack>,
        val allowUbuntu: Boolean,
        val releaseAssets: Map<RemotePack, ReleaseAsset> = emptyMap()
    )
    private class State(val generation: Long, val selection: Selection? = null)
    private val state = AtomicReference(State(0))

    /** An invalidated or failed discovery never authorizes an old row for download. */
    fun invalidate() { begin() }

    private fun begin(): State {
        while (true) {
            val previous = state.get()
            val next = State(previous.generation + 1)
            if (state.compareAndSet(previous, next)) return next
        }
    }

    private fun clear(generation: Long) {
        while (true) {
            val current = state.get()
            if (current.generation != generation) return
            if (state.compareAndSet(current, State(generation))) return
        }
    }

    suspend fun load(origin: RemotePackOrigin): Result<List<RemotePack>> = discover {
        if (origin == RemotePackOrigin.SERVER) serverSelection(false) else githubSelection(false)
    }.map { it.second }

    suspend fun loadPreferred(allowUbuntu: Boolean): Result<Pair<RemotePackOrigin, List<RemotePack>>> = discover { request ->
        val primary = try {
            githubSelection(allowUbuntu)
        } catch (failure: ReleaseTransportException) {
            if (!allowUbuntu) throw failure
            null
        }
        if (primary != null && (!allowUbuntu || primary.packs.isNotEmpty())) primary else {
            coroutineContext.ensureActive()
            check(state.get() === request) { "Resource source changed; refresh the list" }
            serverSelection(true)
        }
    }

    private suspend fun serverSelection(approvedUbuntuOnly: Boolean): Selection {
        val packs = server.catalog(approvedUbuntuOnly).map { it.copy(mirrors = it.mirrors.toList()) }
        if (approvedUbuntuOnly) packs.forEach(UbuntuPackCatalog::validate)
        return Selection(RemotePackOrigin.SERVER, packs, approvedUbuntuOnly)
    }

    private suspend fun githubSelection(allowUbuntu: Boolean): Selection {
        require(github.id == "github:${ReleaseUrls.REPOSITORY}") { "Unexpected GitHub release source" }
        val release = if (allowUbuntu) github.latestPackRelease() else github.latestRelease()
        require(!allowUbuntu || release == null || (!release.draft && !release.prerelease)) {
            "GitHub latest release is not a published stable release"
        }
        val assets = if (release == null || release.draft || release.prerelease) emptyList() else
            release.assets.filter { it.name.endsWith(".lrpack", ignoreCase = true) }
        val pairs = assets.mapNotNull { asset ->
            require(asset.sourceId == github.id && asset.transportUrl == asset.canonicalUrl &&
                ReleaseUrls.canonicalAsset(asset.canonicalUrl, release?.tag, asset.name)) {
                "Resource belongs to another source"
            }
            val bytes = asset.bytes?.takeIf { it > 0 } ?: return@mapNotNull null
            val pack = RemotePack(asset.name, asset.canonicalUrl, bytes, asset.sha256)
            RemotePackCatalog.validate(pack)
            pack to asset
        }
        require(!allowUbuntu || assets.isEmpty() || pairs.isNotEmpty()) { "GitHub resource size is missing" }
        require(pairs.map { it.first.name }.distinct().size == pairs.size) { "Duplicate resource names" }
        return Selection(RemotePackOrigin.GITHUB, pairs.map { it.first }, allowUbuntu, pairs.toMap())
    }

    private suspend fun discover(select: suspend (State) -> Selection): Result<Pair<RemotePackOrigin, List<RemotePack>>> {
        val request = begin()
        return try {
            coroutineContext.ensureActive()
            val selected = select(request)
            coroutineContext.ensureActive()
            check(state.compareAndSet(request, State(request.generation, selected))) {
                "Resource source changed; refresh the list"
            }
            Result.success(selected.origin to selected.packs.map { it.copy(mirrors = it.mirrors.toList()) })
        } catch (cancelled: CancellationException) {
            clear(request.generation)
            throw cancelled
        } catch (error: Exception) {
            clear(request.generation)
            Result.failure(error)
        }
    }

    suspend fun download(pack: RemotePack, onProgress: (Long, Long) -> Unit): Result<File> {
        var temporary: File? = null
        return try {
            val file = withContext(Dispatchers.IO) {
                val snapshot = state.get()
                val selected = requireNotNull(snapshot.selection) { "Refresh the resource list before downloading" }
                val owned = requireNotNull(selected.packs.firstOrNull { it == pack }) {
                    "Resource is not in the selected catalog"
                }
                check(state.get() === snapshot) { "Resource source changed; refresh the list" }
                val progress: (Long, Long) -> Unit = { done, total ->
                    if (state.get() !== snapshot) throw CancellationException("Resource source changed")
                    onProgress(done, total)
                }
                val completed = if (selected.origin == RemotePackOrigin.SERVER) {
                    server.download(owned, File(directory, "server"), selected.allowUbuntu, progress)
                } else {
                    downloadReleaseAssetWithFallback(githubTransport, ubuntuTransport, github,
                        requireNotNull(selected.releaseAssets[owned]), File(directory, "github"), RemotePackCatalog.MAX_PACK_BYTES,
                        { selected.allowUbuntu && state.get() === snapshot }, progress).also { temporary = it }
                }
                coroutineContext.ensureActive()
                check(state.get() === snapshot) { "Resource source changed; refresh the list" }
                completed
            }
            Result.success(file)
        } catch (cancelled: CancellationException) {
            // Only release transports return request-owned files. The server cache is shared.
            temporary?.delete()
            throw cancelled
        } catch (error: Exception) {
            temporary?.delete()
            Result.failure(error)
        }
    }
}
