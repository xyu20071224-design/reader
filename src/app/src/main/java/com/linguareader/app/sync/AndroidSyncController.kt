package com.linguareader.app.sync

import android.content.Context
import com.linguareader.app.data.AndroidAppContext
import com.linguareader.shared.data.Book
import com.linguareader.shared.data.LibraryRepository
import com.linguareader.shared.data.VocabularyRepository
import com.linguareader.shared.sync.BlobInfo
import com.linguareader.shared.sync.BookSourceFile
import com.linguareader.shared.sync.FileSyncStateStore
import com.linguareader.shared.sync.HttpSyncApi
import com.linguareader.shared.sync.LocalSyncSource
import com.linguareader.shared.sync.BookDeletionSync
import com.linguareader.shared.sync.SyncCollections
import com.linguareader.shared.sync.SyncCoordinator
import com.linguareader.shared.sync.SyncErrorKind
import com.linguareader.shared.sync.SyncException
import com.linguareader.shared.sync.SyncReport
import com.linguareader.shared.sync.SyncSettings
import java.io.File

/**
 * Android 端同步接线：把 :shared 的同步编排接到 Android 的私有目录与 Keystore。
 *
 * 只做「装配」：设置读写、登录、同步、登出、书籍正文（blob）上传/下载；
 * 冲突与传输语义全在 :shared。
 */
class AndroidSyncController(context: Context) {

    private val appContext = AndroidAppContext(context.applicationContext)
    private val prefs = appContext.prefs(SyncSettings.PREFS_NAME)
    private val stateStore = FileSyncStateStore(File(appContext.filesDir, "sync"))
    private val secrets = AndroidSecretStore(context.applicationContext)

    /** 与书库/生词本 facade 共用同一批文件（都落在 filesDir）。 */
    val library = LibraryRepository(appContext)
    val vocabulary = VocabularyRepository(appContext)
    private val source = LocalSyncSource(library, vocabulary, stateStore)
    /** Durable deletion capture uses the same repositories/state; never invokes the network. */
    val deletions = BookDeletionSync(library, vocabulary, stateStore)

    fun settings(): SyncSettings = SyncSettings.load(prefs)

    fun saveSettings(settings: SyncSettings) {
        SyncSettings.save(prefs, settings)
    }

    /**
     * 会话是否有效。结果**缓存**：阅读页每约 800ms 保存一次进度，防抖链每次都要问一次，
     * 而 [AndroidSecretStore.get] 要做一次 Keystore 解密——不缓存等于把解密塞进热路径。
     * 缓存只在 login / logout 处失效（令牌的唯二变更点）。
     */
    private var sessionCached: Boolean? = null

    fun hasSession(): Boolean {
        sessionCached?.let { return it }
        val has = !secrets.get(SyncCoordinator.TOKEN_KEY).isNullOrBlank()
        sessionCached = has
        return has
    }

    private fun coordinator(settings: SyncSettings): SyncCoordinator {
        val api = HttpSyncApi(settings.serverUrl, pinnedCertSha256 = settings.pinnedCertSha256)
        return SyncCoordinator(api, source, stateStore, secrets)
    }

    suspend fun login(settings: SyncSettings, password: String): SyncSettings {
        coordinator(settings).login(settings.username, password)
        sessionCached = true
        val enabled = settings.copy(enabled = true)
        saveSettings(enabled)
        // 登录成功即拥有一次可用会话，记为一次成功动作（不代表业务数据已同步，语义见 lastSyncAt）。
        recordSyncSuccess(System.currentTimeMillis())
        return enabled
    }

    /** 恢复会话后跑一次完整同步。 */
    suspend fun sync(settings: SyncSettings): SyncReport {
        val coordinator = coordinator(settings)
        coordinator.restoreSession()
        val report = coordinator.sync()
        recordSyncSuccess(System.currentTimeMillis())
        return report
    }

    fun logout(settings: SyncSettings) {
        coordinator(settings).logout()
        sessionCached = false
    }

    // --- 同步明细（数据层，供 SyncDetailBuilder 用；只读本地，不出网）----------------

    /** 本地「已同步水位」：记录键（`collection/id`）→ 最后成功同步的 updatedAt。 */
    fun syncedMarks(): Map<String, Long> = stateStore.readSynced()

    /** outbox 里待推送记录的键集合（`SyncRecord.key`）。 */
    fun pendingKeys(): Set<String> = stateStore.readOutbox().mapTo(LinkedHashSet()) { it.key }

    /**
     * 上次**同步动作成功**的时间（毫秒）；0 = 从未成功。
     *
     * 注意语义：登录成功、一次 sync() 跑完都会记为一次成功动作，但它只说明「动作成功」，
     * **不代表本地全部业务数据都已上行**（逐条状态以 [syncedMarks] / [pendingKeys] 为准）。
     */
    fun lastSyncAt(): Long = prefs.getString(KEY_LAST_SYNC_AT)?.toLongOrNull() ?: 0L

    /** 记录一次同步动作成功（[sync] / [login] 成功路径调用）。 */
    fun recordSyncSuccess(at: Long) {
        prefs.putString(KEY_LAST_SYNC_AT, at.toString())
    }

    // --- 书籍正文（blob）------------------------------------------------------

    /**
     * 带已保存令牌的 blob API；未启用（[SyncSettings.enabled]）或未登录时返回 null，
     * 调用方据此静默跳过——出网只发生在显式启用 + 已登录之后。
     */
    private fun blobApi(settings: SyncSettings): HttpSyncApi? {
        if (!settings.enabled || settings.serverUrl.isBlank()) return null
        val token = secrets.get(SyncCoordinator.TOKEN_KEY)?.takeIf { it.isNotBlank() } ?: return null
        return HttpSyncApi(settings.serverUrl, pinnedCertSha256 = settings.pinnedCertSha256)
            .apply { setToken(token) }
    }

    /** 云端 blob 列表（远端有完整正文的书）。不可用时抛 [SyncException] 由 UI 映射文案。 */
    suspend fun listRemoteBlobs(settings: SyncSettings): List<BlobInfo> =
        requireBlobApi(settings).listBlobs()

    /**
     * 远端进度记录里的书名。服务端 blob 只有 bookId/size/sha256，**不存书名**；
     * 这是给云端书单的增强，拿不到时调用方回退 bookId 前 8 位。
     */
    suspend fun remoteBookTitles(settings: SyncSettings): Map<String, String> {
        val page = requireBlobApi(settings).fullState()
        return page.records
            .filter { it.collection == SyncCollections.PROGRESS }
            .mapNotNull { record ->
                val title = record.payload.optString("title").trim()
                if (title.isEmpty()) null else record.id to title
            }
            .toMap()
    }

    /**
     * 上传一本书留存的源文件（[BookSourceFile]）。已完整存在时服务端直接返回（去重）。
     * 未启用/未登录/老书没有留存源文件时返回 false，**不抛异常**。
     */
    suspend fun uploadSource(settings: SyncSettings, book: Book): Boolean {
        val api = blobApi(settings) ?: return false
        val file = BookSourceFile.locate(book) ?: return false
        api.uploadBlob(book.id, file)
        return true
    }

    /** 下载 blob 到 [target]（分片 + 断点续传），返回最终字节数。 */
    suspend fun downloadBlob(settings: SyncSettings, bookId: String, target: File): Long =
        requireBlobApi(settings).downloadBlob(bookId, target)

    private fun requireBlobApi(settings: SyncSettings): HttpSyncApi = blobApi(settings)
        ?: throw SyncException("云同步未启用或未登录", 0, SyncErrorKind.AUTH)

    private companion object {
        /** 记在 [SyncSettings.PREFS_NAME] 里的「上次同步动作成功时间」；PreferencesStore 只有字符串面。 */
        const val KEY_LAST_SYNC_AT = "sync.lastSyncAt"
    }
}
