package com.linguareader.app.sync

import android.content.Context
import com.linguareader.app.data.AndroidAppContext
import com.linguareader.shared.data.Book
import com.linguareader.shared.data.LibraryRepository
import com.linguareader.shared.data.VocabularyRepository
import com.linguareader.shared.importer.ImportSupport
import com.linguareader.shared.sync.AccountSyncSession
import com.linguareader.shared.sync.BlobInfo
import com.linguareader.shared.sync.BookDeletionSync
import com.linguareader.shared.sync.BookSourceFile
import com.linguareader.shared.sync.SecretStore
import com.linguareader.shared.sync.SyncBlobApi
import com.linguareader.shared.sync.SyncCollections
import com.linguareader.shared.sync.SyncException
import com.linguareader.shared.sync.SyncProfiles
import com.linguareader.shared.sync.SyncReport
import com.linguareader.shared.sync.SyncSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class AndroidSyncController internal constructor(context: Context, secretStore: SecretStore) {
    constructor(context: Context) : this(context, AndroidSecretStore(context))

    private val appContext = AndroidAppContext(context)
    private val prefs = appContext.prefs(SyncSettings.PREFS_NAME)
    val library = LibraryRepository(appContext)
    val vocabulary = VocabularyRepository(appContext)
    private val profiles = library.profiles
    private val sessions = AccountSyncSession(profiles, prefs, secretStore, library, vocabulary)
    val deletions = BookDeletionSync(library, vocabulary)
    val activeProfile: String? get() = sessions.activeId
    val canClaimLegacyData: Boolean get() = sessions.canClaimLegacyData

    fun settings(): SyncSettings = SyncSettings.load(prefs)
    fun saveSettings(settings: SyncSettings) = SyncSettings.save(prefs, settings)
    fun hasSession(settings: SyncSettings = settings()): Boolean = sessions.hasSession(settings)

    suspend fun login(settings: SyncSettings, password: String, claimLegacyData: Boolean = false): SyncSettings =
        sessions.login(settings, password, claimLegacyData).also { recordSuccess(it) }

    suspend fun sync(settings: SyncSettings): SyncReport = sessions.withSession(settings) { _, coordinator ->
        coordinator.sync().also { recordSuccess(settings) }
    }

    suspend fun logout() = sessions.logout()

    private fun showsActiveProfile() = SyncProfiles.identity(settings()) == activeProfile
    fun syncedMarks(): Map<String, Long> = if (showsActiveProfile()) profiles.activeState().readSynced() else emptyMap()
    fun pendingKeys(): Set<String> = if (showsActiveProfile())
        profiles.activeState().readOutbox().mapTo(LinkedHashSet()) { it.key } else emptySet()

    fun lastSyncAt(): Long = if (showsActiveProfile())
        prefs.getString("sync.lastSyncAt." + activeProfile)?.toLongOrNull() ?: 0L else 0L
    private fun recordSuccess(settings: SyncSettings) {
        prefs.putString("sync.lastSyncAt." + SyncProfiles.identity(settings), System.currentTimeMillis().toString())
    }

    private suspend fun <T> withBlobs(settings: SyncSettings, action: suspend (SyncBlobApi) -> T): T {
        if (!settings.enabled) throw SyncException("云同步未启用", 401)
        return sessions.withSession(settings) { api, _ -> action(api as SyncBlobApi) }
    }

    suspend fun listRemoteBlobs(settings: SyncSettings): List<BlobInfo> = withBlobs(settings) { it.listBlobs() }

    suspend fun remoteBookTitles(settings: SyncSettings): Map<String, String> = sessions.withSession(settings) { api, _ ->
        api.fullState().records.filter { it.collection == SyncCollections.PROGRESS }.mapNotNull { record ->
            record.payload.optString("title").trim().takeIf { it.isNotEmpty() }?.let { record.id to it }
        }.toMap()
    }

    suspend fun uploadSource(settings: SyncSettings, book: Book): Boolean {
        if (!settings.enabled || !hasSession(settings)) return false
        return withBlobs(settings) { api ->
            val current = library.assertSameGeneration(book) ?: return@withBlobs false
            val file = BookSourceFile.locate(current) ?: return@withBlobs false
            api.uploadBlob(current.id, file)
            true
        }
    }

    suspend fun downloadBlob(settings: SyncSettings, bookId: String, target: File): Long =
        withBlobs(settings) { it.downloadBlob(bookId, target) }

    /** Registration finishes in the same account that authorized the download. */
    suspend fun downloadAndImport(settings: SyncSettings, bookId: String, target: File, register: suspend () -> Book): Book =
        withBlobs(settings) { api ->
            val listed = api.listBlobs().firstOrNull { it.bookId == bookId }
                ?: throw SyncException("云端书籍已不存在。", 404)
            check(listed.size in 1..ImportSupport.MAX_SOURCE_BYTES) { "云端原文件为空或超过 500 MB。" }
            val downloaded = api.downloadBlob(bookId, target)
            withContext(Dispatchers.IO) {
                check(downloaded == listed.size && target.length() == listed.size) {
                    "下载的原文件大小与云端不符。"
                }
                val sha = ImportSupport.sha256(target)
                check(sha.take(20) == bookId && sha.equals(listed.sha256, ignoreCase = true)) {
                    "下载的原文件校验失败。"
                }
            }
            register()
        }
}
