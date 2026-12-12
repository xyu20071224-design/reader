package com.linguareader.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.linguareader.shared.app.AppContext
import com.linguareader.shared.data.Book
import com.linguareader.shared.data.LibraryRepository
import com.linguareader.shared.data.VocabularyRepository
import com.linguareader.shared.sync.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

class DesktopSyncController(
    context: AppContext,
    private val library: LibraryRepository,
    private val vocabulary: VocabularyRepository,
    home: File,
    private val scope: CoroutineScope
) {
    private data class RemoteSnapshot(val blobs: List<BlobInfo>, val titles: Map<String, String>)

    private val prefs = context.prefs(SyncSettings.PREFS_NAME)
    private val secrets = DesktopSecretStore(home)
    private val sessions = AccountSyncSession(library.profiles, prefs, secrets, library, vocabulary)
    var activeProfile by mutableStateOf(sessions.activeId)
        private set
    var canClaimLegacyData by mutableStateOf(sessions.canClaimLegacyData)
        private set
    var settings by mutableStateOf(SyncSettings.load(prefs))
        private set
    var status by mutableStateOf("")
        private set
    var busy by mutableStateOf(false)
        private set
    var remoteBooks by mutableStateOf<List<CloudBook>>(emptyList())
        private set
    var syncDetail by mutableStateOf<SyncDetail?>(null)
        private set
    var signedIn by mutableStateOf(sessions.hasSession(settings))
        private set
    var autoUpload by mutableStateOf(readAutoUpload())
        private set
    var uploadingBook by mutableStateOf<Book?>(null)
        private set
    var sourceStatus by mutableStateOf("")
        private set
    private data class PendingUpload(val book: Book, val automatic: Boolean)
    private val pendingUploads = LinkedHashMap<String, PendingUpload>()
    private var uploadJob: Job? = null
    private var currentUploadIsAutomatic = false
    private var operationGeneration = 0

    val secureStorage: Boolean get() = secrets.secure
    val canUpload: Boolean get() = settings.enabled && signedIn

    private fun autoUploadKey() = "source.autoUpload." + sessions.activeId
    private fun readAutoUpload(): Boolean =
        sessions.activeId != null && prefs.getString(autoUploadKey()) == "true"

    fun changeAutoUpload(enabled: Boolean) {
        if (!canUpload || busy) return
        autoUpload = enabled
        prefs.putString(autoUploadKey(), enabled.toString())
        if (!enabled) {
            pendingUploads.values.removeAll { it.automatic }
            if (currentUploadIsAutomatic) pauseSourceUpload()
        }
    }

    fun uploadSource(book: Book, automatic: Boolean = false) {
        if (!canUpload || (automatic && !autoUpload)) return
        if (library.profiles.dataDirForBook(book) != library.profiles.dataDir) return
        if (uploadingBook?.id == book.id) return
        pendingUploads[book.id] = PendingUpload(book, automatic)
        startNextUpload()
    }

    private fun startNextUpload() {
        if (uploadJob != null || busy || !canUpload) return
        val pending = pendingUploads.values.firstOrNull() ?: return
        val book = pending.book
        val target = settings
        pendingUploads.remove(book.id)
        uploadingBook = book
        currentUploadIsAutomatic = pending.automatic
        sourceStatus = "正在上传《${book.title}》…"
        uploadJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val reused = withContext(Dispatchers.IO) {
                    sessions.withSession(target) { api, _ ->
                        val current = library.assertSameGeneration(book) ?: error("书籍已删除。")
                        val source = BookSourceFile.locate(current) ?: error("请先选取这本书的原文件。")
                        val blobs = api as? SyncBlobApi ?: error("服务器不支持书籍文件。")
                        uploadDesktopSource(blobs, current, source)
                    }
                }
                sourceStatus = if (reused) "《${book.title}》的原文件已在云端。" else "已上传《${book.title}》。"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                sourceStatus = "《${book.title}》原文件上传失败：${error.message.orEmpty()} 可从书架重试。"
            } finally {
                uploadingBook = null
                currentUploadIsAutomatic = false
                uploadJob = null
                startNextUpload()
            }
        }
    }

    private fun cancelUploads() {
        pendingUploads.clear()
        uploadJob?.cancel()
        sourceStatus = ""
    }

    fun pauseSourceUpload() {
        val book = uploadingBook ?: return
        uploadJob?.cancel()
        sourceStatus = "《${book.title}》的上传已暂停，可稍后续传。"
    }

    suspend fun beforeBookDeletion(book: Book) {
        pendingUploads.remove(book.id)
        if (uploadingBook?.id == book.id) {
            uploadJob?.cancelAndJoin()
            sourceStatus = ""
        }
    }

    fun update(newSettings: SyncSettings) {
        if (busy) return
        if (settings == newSettings) return
        cancelUploads()
        settings = newSettings
        SyncSettings.save(prefs, newSettings)
        signedIn = sessions.hasSession(newSettings)
        remoteBooks = emptyList()
        syncDetail = null
    }

    fun login(password: String, current: SyncSettings = settings, claimLegacyData: Boolean = false) {
        if (current.serverUrl.isBlank() || current.username.isBlank()) {
            status = "请填写服务器地址和用户名。"
            return
        }
        run("正在登录…", current) {
            operationGeneration++
            cancelUploads()
            settings = withContext(Dispatchers.IO) { sessions.login(current, password, claimLegacyData) }
            activeProfile = sessions.activeId
            signedIn = sessions.hasSession(settings)
            autoUpload = readAutoUpload()
            canClaimLegacyData = sessions.canClaimLegacyData
            remoteBooks = emptyList()
            syncDetail = null
            runCatching { refreshDetail() }
            "已登录：${current.username}"
        }
    }

    fun syncNow() {
        val current = settings
        run("正在同步…") {
            val report = withContext(Dispatchers.IO) { sessions.withSession(current) { _, coordinator -> coordinator.sync() } }
            runCatching { refreshDetail() }
            val tail = if (report.unresolved.isEmpty()) "" else " · 未解决 ${report.unresolved.size} 项"
            "同步完成：上传 ${report.uploaded} · 下载 ${report.downloaded} · 待处理 ${report.pending}$tail"
        }
    }

    fun refreshRemoteBooks() {
        run("正在加载云端书籍…") {
            val owner = withContext(Dispatchers.IO) { library.profiles.dataDir.canonicalFile }
            val generation = operationGeneration
            val snapshot = loadRemoteSnapshot()
            val books = library.loadBooks()
            val missing = CloudBookList.missing(snapshot.blobs, books.map { it.id }.toSet(), snapshot.titles + books.associate { it.id to it.title })
            rebuildDetail(snapshot, owner, generation, books)
            "找到 ${missing.size} 本可下载的云端书籍。"
        }
    }

    fun downloadRemoteBook(book: CloudBook) {
        run("正在下载 ${book.displayName}…") {
            val owner = withContext(Dispatchers.IO) { library.profiles.dataDir.canonicalFile }
            val generation = operationGeneration
            val snapshot = withContext(Dispatchers.IO) { sessions.withSession(settings) { api, _ ->
                check(owner == library.profiles.dataDir.canonicalFile && generation == operationGeneration) { "账号已切换，下载已取消。" }
                val blobs = api as? SyncBlobApi ?: error("服务器不支持书籍文件。")
                val remote = withContext(Dispatchers.IO) { blobs.listBlobs() }
                val listed = remote.firstOrNull { it.bookId == book.bookId } ?: error("云端书籍已不存在，请刷新列表。")
                check(listed.size == book.sizeBytes && listed.size > 0L) { "云端文件大小已变化，请刷新列表。" }
                val temp = File(owner, ".remote-${UUID.randomUUID()}.download")
                try {
                    val downloaded = withContext(Dispatchers.IO) { blobs.downloadBlob(book.bookId, temp) }
                    check(downloaded == listed.size && temp.length() == listed.size) { "下载的文件不完整。" }
                    val imported = importVerifiedCloudBook(library.booksDir, temp, book, listed)
                    library.registerImportedBook(imported)
                    val titles = api.fullState().records.filter { it.collection == SyncCollections.PROGRESS }
                        .associate { it.id to it.payload.optString("title") }
                    RemoteSnapshot(remote, titles)
                } finally { temp.delete() }
            } }
            rebuildDetail(snapshot, owner, generation)
            "已下载：${book.displayName}"
        }
    }

    private suspend fun loadRemoteSnapshot(): RemoteSnapshot = withContext(Dispatchers.IO) {
        sessions.withSession(settings) { api, _ ->
            val blobs = (api as? SyncBlobApi)?.listBlobs() ?: error("服务器不支持书籍文件。")
            val titles = api.fullState().records.filter { it.collection == SyncCollections.PROGRESS }
                .associate { it.id to it.payload.optString("title") }
            RemoteSnapshot(blobs, titles)
        }
    }

    private suspend fun refreshDetail() {
        val owner = withContext(Dispatchers.IO) { library.profiles.dataDir.canonicalFile }
        val generation = operationGeneration
        val snapshot = runCatching { loadRemoteSnapshot() }.getOrNull()
        rebuildDetail(snapshot, owner, generation)
    }

    private suspend fun rebuildDetail(snapshot: RemoteSnapshot?, owner: File, generation: Int, knownBooks: List<Book>? = null) {
        val books = knownBooks ?: library.loadBooks()
        val words = vocabulary.load()
        val stateSnapshot = withContext(Dispatchers.IO) {
            val state = library.profiles.activeState()
            state.readSynced() to state.readOutbox().map { it.key }.toSet()
        }
        val currentOwner = withContext(Dispatchers.IO) { library.profiles.dataDir.canonicalFile }
        if (generation != operationGeneration || owner != currentOwner) return
        val sizes = snapshot?.blobs?.associate { it.bookId to it.size }
        val missing = snapshot?.let { CloudBookList.missing(it.blobs, books.map(Book::id).toSet(), it.titles + books.associate { b -> b.id to b.title }) }.orEmpty()
        syncDetail = SyncDetailBuilder.build(books, words, stateSnapshot.first, stateSnapshot.second, sizes, missing)
        remoteBooks = missing
    }

    fun logout() {
        if (busy) return
        cancelUploads()
        operationGeneration++
        remoteBooks = emptyList()
        syncDetail = null
        run("正在退出…", requireAddress = false) {
            if (withContext(Dispatchers.IO) { sessions.logout() }) "已退出。" else "远端会话撤销失败；本地已退出，但未确认服务器端。"
        }
    }

    private fun run(busyText: String, target: SyncSettings = settings, requireAddress: Boolean = true, block: suspend () -> String) {
        if (busy) return
        if (requireAddress && target.serverUrl.isBlank()) {
            status = "请填写服务器地址。"
            return
        }
        busy = true
        status = busyText
        scope.launch {
            status = try { block() } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                "失败：${error.message ?: error.javaClass.simpleName}"
            } finally {
                signedIn = sessions.hasSession(settings)
                busy = false
                startNextUpload()
            }
        }
    }
}

/** Returns true when the exact original already exists in this account. */
internal suspend fun uploadDesktopSource(api: SyncBlobApi, book: Book, source: File): Boolean {
    val digest = sourceDigest(book, source)
    val size = source.length()
    val initial = api.blobStatus(book.id)
    val result = if (initial.complete) initial else api.uploadBlob(book.id, source)
    check(result.complete && result.uploaded == size) { "服务器未确认完整原文件。" }
    val stored = api.listBlobs().firstOrNull { it.bookId == book.id }
    check(stored != null && stored.size == size && stored.sha256.equals(digest, ignoreCase = true)) {
        "云端原文件的大小或 SHA-256 与本地不同。"
    }
    return initial.complete
}
