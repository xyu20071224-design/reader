package com.linguareader.app.update

import android.content.Context
import com.linguareader.app.BuildConfig
import com.linguareader.shared.update.AppUpdateInfo
import com.linguareader.shared.update.GitHubReleaseParser
import com.linguareader.shared.update.GitHubReleaseSource
import com.linguareader.shared.update.HttpReleaseTransport
import com.linguareader.shared.update.ReleaseHttpTransport
import com.linguareader.shared.update.ReleaseAsset
import com.linguareader.shared.update.ReleaseTransportException
import com.linguareader.shared.update.ReleaseUrlPolicy
import com.linguareader.shared.update.UbuntuPackCatalog
import com.linguareader.shared.update.ReleaseRecord
import com.linguareader.shared.update.ReleaseSource
import com.linguareader.shared.update.ReleaseUrls
import com.linguareader.shared.update.StaticReleaseSource
import com.linguareader.shared.update.UpdatePolicy
import com.linguareader.shared.update.NativePatchCatalog
import com.linguareader.shared.update.NativePatchInfo
import com.linguareader.app.hotfix.NativeHotfixRuntime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URI
import java.util.concurrent.atomic.AtomicLong

/** 更新检查结论：无更新 / 有新版 / 失败。 */
sealed class UpdateCheckOutcome {
    data object UpToDate : UpdateCheckOutcome()
    data class Available(val info: AppUpdateInfo) : UpdateCheckOutcome()
    data class Failure(val message: String) : UpdateCheckOutcome()
}

/**
 * 自动更新的编排层：设置读写、检查、下载。
 *
 * 网络细节在 [ReleaseSource]，纯判断在 [UpdatePolicy]（有单测），
 * 本类只负责把三者串起来并管好本地 APK 文件。
 */
class AppUpdateRepository(
    context: Context,
    private val connectionFactory: (String) -> HttpURLConnection,
    private val sourceFactory: (AppUpdateSettings, ReleaseHttpTransport) -> ReleaseSource
) {
    // Preserve AppUpdateRepository(context) { url -> connection } source compatibility.
    constructor(context: Context,
        connectionFactory: (String) -> HttpURLConnection = { URL(it).openConnection() as HttpURLConnection }
    ) : this(context, connectionFactory, { settings, transport ->
        settings.catalogUrl?.let { StaticReleaseSource(it, transport) } ?: GitHubReleaseSource(transport)
    })

    private val appContext = context.applicationContext
    private val transport = HttpReleaseTransport(connectionFactory)
    private data class Selection(val source: ReleaseSource, val release: ReleaseRecord, val epoch: Long)
    private val ubuntuTransport = HttpReleaseTransport(connectionFactory, followRedirects = false)
    private val sourceEpoch = AtomicLong()
    private val catalogEpoch = AtomicLong()
    private data class UbuntuSelection(val epoch: Long, val assets: List<GitHubReleaseParser.PackAsset>)
    @Volatile private var ubuntuSelection: UbuntuSelection? = null
    /** Legacy callers are supported only before this initial GitHub instance starts discovery. */
    @Volatile private var legacyDownloadsAllowed = AppUpdateSettings.load(appContext).catalogUrl == null
    @Volatile private var updateSelection: Selection? = null
    @Volatile private var packSelection: Selection? = null
    private val hotfix = NativeHotfixRuntime(appContext)
    fun nativeStatus() = hotfix.snapshot()
    fun rollbackNativePatch() = hotfix.rollback()
    suspend fun applyNativePatch(file: File, info: NativePatchInfo) = hotfix.apply(file, info)

    fun loadSettings(): AppUpdateSettings = AppUpdateSettings.load(appContext)

    /** Read-only source factory shared with release history; constructing a source never fetches. */
    fun currentSource(): ReleaseSource = sourceFactory(loadSettings(), transport)

    /** Changes even when the user switches away and back to the same catalog URL. */
    fun sourceGeneration(): Long = catalogEpoch.get()

    fun setAutoCheck(enabled: Boolean) {
        AppUpdateSettings.save(appContext, loadSettings().copy(autoCheckEnabled = enabled))
    }

    /** Caller cancels active download/UI state before switching. Installed resources are untouched. */
    fun setCatalogUrl(value: String?) {
        val catalog = value?.trim()?.takeIf { it.isNotEmpty() }?.let { URI(it).toASCIIString() }
        catalog?.let { ReleaseUrls.mirror(it) }
        AppUpdateSettings.save(appContext, loadSettings().copy(catalogUrl = catalog))
        catalogEpoch.incrementAndGet()
        invalidateDownloads()
    }

    fun setUbuntuMirror(enabled: Boolean) {
        val settings = loadSettings()
        if (settings.ubuntuMirrorEnabled == enabled) return
        AppUpdateSettings.save(appContext, settings.copy(ubuntuMirrorEnabled = enabled))
        invalidateDownloads()
    }

    private fun invalidateDownloads() {
        sourceEpoch.incrementAndGet()
        legacyDownloadsAllowed = false
        ubuntuSelection = null
        updateSelection = null
        packSelection = null
    }

    /** 检查远端最新 Release，与当前安装版本比较。 */
    suspend fun check(): UpdateCheckOutcome {
        legacyDownloadsAllowed = false
        updateSelection = null
        return try {
            val epoch = sourceEpoch.get()
            val source = currentSource()
            val release = source.latestRelease()
            requireCurrent(source, epoch)
            if (release == null) { updateSelection = null; return UpdateCheckOutcome.UpToDate }
            val selection = Selection(source, release, epoch)
            requireCurrent(selection)
            val body = release.canonicalBody()
            val info = GitHubReleaseParser.parse(body)
            val outcome = if (info != null && UpdatePolicy.isNewer(info.tag, BuildConfig.VERSION_NAME)) {
                UpdateCheckOutcome.Available(info)
            } else {
                val catalogUrl = NativePatchCatalog.catalogUrl(body)
                val patch = catalogUrl?.let {
                    val catalog = readCatalog(it, selection)
                    NativePatchCatalog.select(catalog, body, BuildConfig.HOTFIX_BASE_ID,
                        BuildConfig.VERSION_CODE, hotfix.snapshot().highestRevision)
                }
                if (patch == null) UpdateCheckOutcome.UpToDate else {
                    val release = org.json.JSONObject(body)
                    UpdateCheckOutcome.Available(AppUpdateInfo(
                        tag = release.getString("tag_name"), versionName = BuildConfig.VERSION_NAME,
                        apkName = patch.assetName, downloadUrl = patch.downloadUrl,
                        releaseNotes = patch.notes, publishedAt = release.optString("published_at"), nativePatch = patch))
                }
            }
            requireCurrent(selection)
            if (outcome is UpdateCheckOutcome.Available) updateSelection = selection
            outcome
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { UpdateCheckOutcome.Failure(e.message ?: "更新检查失败") }
    }

    private fun requireCurrent(source: ReleaseSource, epoch: Long) {
        require(sourceEpoch.get() == epoch && currentSource().id == source.id) {
            "Release source changed; refresh before downloading"
        }
    }

    private fun legacyDownloadAllowed(epoch: Long): Boolean = legacyDownloadsAllowed && epoch == 0L &&
        sourceEpoch.get() == epoch && loadSettings().catalogUrl == null &&
        currentSource().id == "github:${ReleaseUrls.REPOSITORY}"

    private fun requireLegacyDownload(epoch: Long) {
        require(legacyDownloadAllowed(epoch)) { "Release source changed or discovery started; refresh before downloading" }
    }

    private fun requireCurrent(selection: Selection) = requireCurrent(selection.source, selection.epoch)

    private suspend fun downloadDiscovered(selection: Selection, url: String, directory: File,
        limit: Long, onProgress: (Long, Long) -> Unit = { _, _ -> }): File {
        requireCurrent(selection)
        val asset = selection.release.asset(url)
        require(asset.sourceId == selection.source.id) { "Asset belongs to another release source" }
        val file = transport.download(asset, directory, selection.source.assetPolicy, limit, onProgress)
        try { requireCurrent(selection); return file }
        catch (t: Throwable) { file.delete(); throw t }
    }

    private suspend fun readCatalog(url: String, selection: Selection): String = withContext(Dispatchers.IO) {
        require(NativePatchCatalog.trustedAsset(url))
        val file = downloadDiscovered(selection, url, File(appContext.filesDir, "hotfix-downloads"),
            NativePatchCatalog.MAX_CATALOG_BYTES.toLong())
        try { file.readText(Charsets.UTF_8) } finally { file.delete() }
    }

    private suspend fun downloadNativePatch(info: NativePatchInfo, onProgress: (Long, Long) -> Unit): File =
        withContext(Dispatchers.IO) {
            require(NativePatchCatalog.trustedAsset(info.downloadUrl))
            require(info.assetName.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,120}\\.lrpatch")))
            require(info.bytes in 1..NativePatchCatalog.MAX_PATCH_BYTES)
            val selection = updateSelection
            val epoch = sourceEpoch.get()
            val source = currentSource()
            val asset = if (selection != null) {
                requireCurrent(selection)
                selection.release.asset(info.downloadUrl).also {
                    require(it.sourceId == source.id)
                    require(it.bytes == null || it.bytes == info.bytes)
                    require(it.sha256 == null || it.sha256 == info.sha256)
                }.copy(bytes = info.bytes, sha256 = info.sha256)
            } else {
                requireLegacyDownload(epoch)
                ReleaseAsset(source.id, info.assetName, info.downloadUrl, bytes = info.bytes, sha256 = info.sha256)
            }
            val file = transport.download(asset, File(appContext.filesDir, "hotfix-downloads"),
                source.assetPolicy, NativePatchCatalog.MAX_PATCH_BYTES, onProgress)
            try {
                if (selection != null) requireCurrent(selection)
                else requireLegacyDownload(epoch)
                check(file.setReadOnly())
                file
            } catch (e: Throwable) { file.delete(); throw e }
        }

    suspend fun download(
        info: AppUpdateInfo,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        try {
            val patch = info.nativePatch
            if (patch != null) {
                Result.success(downloadNativePatch(patch, onProgress))
            } else {
                val directory = appContext.getExternalFilesDir("updates") ?: error("外部存储不可用")
                Result.success(downloadReleaseAsset(updateSelection, info.apkName, info.downloadUrl,
                    info.bytes, info.sha256, directory, MAX_APK_BYTES, onProgress))
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { Result.failure(failure) }
    }

    private suspend fun downloadReleaseAsset(selection: Selection?, name: String, url: String,
        bytes: Long, sha256: String?, directory: File, limit: Long, onProgress: (Long, Long) -> Unit): File {
        val epoch = selection?.epoch ?: sourceEpoch.get()
        val source = selection?.source ?: currentSource()
        fun verify() {
            if (selection != null) requireCurrent(selection) else requireLegacyDownload(epoch)
        }
        verify()
        val asset = selection?.release?.asset(url) ?: run {
            require(ReleaseUrls.canonicalAsset(url, name = name)) { "Invalid canonical release asset" }
            ReleaseAsset(source.id, name, url, bytes = bytes.takeIf { it > 0 }, sha256 = sha256)
        }
        val file = downloadReleaseAssetWithFallback(transport, ubuntuTransport, source, asset, directory, limit,
            allowUbuntu = { verify(); loadSettings().ubuntuMirrorEnabled }, onProgress = onProgress)
        return verifyFile(file, ::verify)
    }

    /** Only explicit pack discovery may fall back to the approved Ubuntu pack index. */
    suspend fun fetchPackAssets(): Result<List<GitHubReleaseParser.PackAsset>> = withContext(Dispatchers.IO) {
        legacyDownloadsAllowed = false
        packSelection = null
        ubuntuSelection = null
        val epoch = sourceEpoch.get()
        val source = currentSource()
        fun ubuntuAllowed() = source.id == GITHUB_SOURCE && loadSettings().ubuntuMirrorEnabled
        try {
            val release = try {
                source.latestPackRelease()
            } catch (failure: ReleaseTransportException) {
                requireCurrent(source, epoch)
                if (!ubuntuAllowed()) throw failure
                null
            }
            requireCurrent(source, epoch)
            val assets = release?.let { GitHubReleaseParser.parsePackAssets(it.canonicalBody()) }.orEmpty()
            if (assets.isNotEmpty() || !ubuntuAllowed()) {
                packSelection = release?.let { Selection(source, it, epoch) }
                return@withContext Result.success(assets)
            }
            coroutineContext.ensureActive()
            val endpoint = UbuntuPackCatalog.ENDPOINT
            val response = ubuntuTransport.text(endpoint, ReleaseUrlPolicy { it == endpoint },
                UbuntuPackCatalog.MAX_CATALOG_BYTES.toLong())
            val packs = UbuntuPackCatalog.parse(response.body, BuildConfig.VERSION_CODE)
            requireCurrent(source, epoch)
            check(ubuntuAllowed()) { "Ubuntu 资源源已关闭，请重新选择下载来源" }
            ubuntuSelection = UbuntuSelection(epoch, packs.toList())
            Result.success(packs)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { Result.failure(failure) }
    }

    suspend fun downloadPack(
        asset: GitHubReleaseParser.PackAsset,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        try {
            val directory = appContext.getExternalFilesDir("packs-download") ?: error("外部存储不可用")
            val file = if (asset.source == GitHubReleaseParser.PackSource.APPROVED_UBUNTU_CATALOG) {
                val selected = ubuntuSelection
                val epoch = selected?.epoch ?: sourceEpoch.get()
                fun verify() {
                    check(loadSettings().ubuntuMirrorEnabled) { "Ubuntu 资源源已关闭，请重新选择下载来源" }
                    if (selected == null) requireLegacyDownload(epoch)
                    else check(ubuntuSelection === selected && sourceEpoch.get() == epoch && asset in selected.assets) {
                        "Resource source changed; refresh the list"
                    }
                }
                verify()
                val downloaded = ReleaseAssetDownloader(connectionFactory).downloadCatalogAsset(directory,
                    asset.name, asset.downloadUrl, asset.bytes, asset.sha256 ?: error("资源缺少可信 SHA-256"), onProgress)
                verifyFile(downloaded, ::verify)
            } else {
                downloadReleaseAsset(packSelection, asset.name, asset.downloadUrl, asset.bytes, asset.sha256,
                    directory, MAX_PACK_BYTES, onProgress)
            }
            Result.success(file)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { Result.failure(failure) }
    }

    private companion object {
        const val MAX_APK_BYTES = 512L * 1024 * 1024
        const val MAX_PACK_BYTES = 2L * 1024 * 1024 * 1024
    }
}

private const val GITHUB_SOURCE = "github:${ReleaseUrls.REPOSITORY}"

/** A fallback can transport only the exact bytes identified by the selected GitHub release. */
internal suspend fun downloadReleaseAssetWithFallback(
    transport: ReleaseHttpTransport,
    ubuntuTransport: ReleaseHttpTransport,
    source: ReleaseSource,
    asset: ReleaseAsset,
    directory: File,
    limit: Long,
    allowUbuntu: () -> Boolean,
    onProgress: (Long, Long) -> Unit
): File {
    require(asset.sourceId == source.id) { "Asset belongs to another release source" }
    try {
        return transport.download(asset, directory, source.assetPolicy, limit, onProgress)
    } catch (primary: ReleaseTransportException) {
        kotlin.coroutines.coroutineContext.ensureActive()
        if (source.id != GITHUB_SOURCE || !allowUbuntu()) throw primary
        check(asset.sha256 != null && (asset.bytes ?: 0L) > 0L) {
            "GitHub 下载失败；缺少可信 SHA-256 或文件大小，无法安全降级到 Ubuntu 镜像"
        }
        val url = UbuntuReleaseMirror.resolve(asset.canonicalUrl)
            ?: throw IOException("GitHub 下载失败；Ubuntu 镜像未配置该资产", primary)
        val file = try {
            ubuntuTransport.download(asset.copy(transportUrl = url), directory, ReleaseUrlPolicy { it == url }, limit, onProgress)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) {
            throw IOException("GitHub 下载失败，Ubuntu 镜像也未完成下载：${failure.message}", failure)
        }
        return verifyFile(file) { check(allowUbuntu()) { "Ubuntu 资源源已关闭，请重新选择下载来源" } }
    }
}

private inline fun verifyFile(file: File, verify: () -> Unit): File = try {
    verify()
    file
} catch (failure: Throwable) {
    file.delete()
    throw failure
}
