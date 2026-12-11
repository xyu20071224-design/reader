package com.linguareader.shared.data

import com.linguareader.shared.app.AppContext
import com.linguareader.shared.importer.generatedRoot
import com.linguareader.shared.importer.retireGeneratedContent
import com.linguareader.shared.sync.SyncProfiles
import com.linguareader.shared.sync.ConflictResolver
import com.linguareader.shared.sync.DeletionFacts
import com.linguareader.shared.sync.SyncPayloadCodec
import com.linguareader.shared.sync.SyncRecord
import com.linguareader.shared.sync.SyncStateStore
import com.linguareader.shared.sync.TieBreak
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * 书库仓库核心（桌面迁移 M2 刀7 入 :shared；构造器收 [AppContext]）。
 * Android 的 `:app` facade 保留 SAF 导入（`importBook(uri)` 走 BookImporter facade
 * 后调 [registerImportedBook]）；桌面直接用本类 + File 级导入器。
 */
class LibraryRepository(
    private val appContext: AppContext,
    private val replaceMetadataFile: (File, File) -> Unit = BookDeletionPaths::replaceFileAtomically
) : BookScopedStore {
    // v1 stored every book inside a single library.json; v2 keeps one
    // metadata.json per book so progress writes touch one small file only.
    val profiles = SyncProfiles.forFiles(appContext.filesDir)
    private val legacyMetadataFile get() = File(profiles.dataDir, "library.json")
    val booksDir: File get() = File(profiles.dataDir, "books").apply { if (!isDirectory) mkdirs() }
    private val mutex = profiles.bookLock

    suspend fun assertSameGeneration(book: Book): Book? = withContext(Dispatchers.IO) {
        mutex.withLock { currentForDeletion(book) }
    }

    private fun currentForDeletion(book: Book): Book? {
        profiles.requireActiveBook(book)
        require(book.id.isNotBlank() && book.id != "." && book.id != ".." && !book.id.contains('/') && !book.id.contains('\\'))
        val file = File(File(booksDir, book.id), "metadata.json")
        val current = if (file.exists()) Book.fromJson(JSONObject(file.readText())) else null
        if (current != null && current.addedAt != book.addedAt) throw IOException("Book was reimported; old deletion refused")
        return current
    }

    /** Callers must not reenter library methods. Holds import registration off during word cleanup. */
    internal suspend fun <T> withSameGeneration(book: Book, action: suspend () -> T): T = withContext(Dispatchers.IO) {
        mutex.withLock { currentForDeletion(book); action() }
    }

    /** Remote deletion resets the position only; keeps this device's book body and resources. */
    internal suspend fun clearProgressFromRemote(book: Book, at: Long): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val latest = readMetadata(book.id) ?: return@withLock false
            if (latest.addedAt != book.addedAt) return@withLock false
            if (latest.progressUpdatedAt > at) return@withLock false
            writeMetadata(latest.copy(chapterIndex = 0, pageIndex = 0, progress = 0f,
                locusBlockIndex = Book.NO_LOCUS, locusCharOffset = 0, locusAnchor = Book.ANCHOR_EXACT,
                ttsChapterIndex = 0, ttsSentenceIndex = 0, listeningPositionRecorded = null, progressUpdatedAt = at))
            true
        }
    }

    suspend fun loadBooks(): List<Book> = withContext(Dispatchers.IO) {
        mutex.withLock { readBooks() }
    }

    suspend fun latestBook(book: Book): Book? = withContext(Dispatchers.IO) {
        mutex.withLock {
            profiles.requireActiveBook(book)
            readMetadata(book.id)?.takeIf {
                it.addedAt == book.addedAt && it.extractedDir == book.extractedDir
            }
        }
    }

    private fun readBooks(): List<Book> {
        migrateLegacyMetadata()
        return booksDir.listFiles()
            ?.filter { it.isDirectory }
            ?.mapNotNull { directory ->
                val metadata = File(directory, "metadata.json")
                if (!metadata.isFile) null
                else runCatching { Book.fromJson(JSONObject(metadata.readText())) }.getOrNull()
            }
            ?.filter { File(it.extractedDir).isDirectory && it.chapters.isNotEmpty() }
            ?.sortedByDescending { it.addedAt }
            ?: emptyList()
    }

    /** 导入器产出 Book 后的登记口（Android facade 的 importBook 与桌面共用）。 */
    suspend fun registerImportedBook(book: Book): Book = withContext(Dispatchers.IO) {
        mutex.withLock {
            profiles.requireActiveBook(book)
            val directory = File(booksDir, book.id)
            synchronized(directory.canonicalPath.intern()) {
                val content = generatedRoot(book)
                if (content != null && !content.isDirectory) throw IOException("Book changed during import")
                val previous = readMetadata(book.id)
                if (previous == null && File(directory, "metadata.json").exists()) {
                    throw IOException("Could not read existing book metadata")
                }
                val registered = if (previous == null) book else previous.copy(
                    sourceFormat = book.sourceFormat,
                    extractedDir = book.extractedDir, chapters = book.chapters,
                    coverRelativePath = book.coverRelativePath,
                    chapterIndex = remapChapter(previous, book, previous.chapterIndex),
                    ttsChapterIndex = remapChapter(previous, book, previous.ttsChapterIndex),
                    addedAt = maxOf(book.addedAt, previous.addedAt + 1)
                )
                val state = profiles.activeState()
                val pending = state.pendingProgress(registered.id)
                val restored = if (pending == null) registered else withSyncedProgress(registered, pending)
                writeMetadata(restored)
                if (previous != null) retireGeneratedContent(previous, restored)
                // A failed metadata write leaves the durable position available for a retry.
                if (pending != null) state.forgetProgress(pending)
                restored
            }
        }
    }

    /** Import registration and the lookup/defer decision share the repository's file lock. */
    internal suspend fun applySyncedProgress(records: List<SyncRecord>, state: SyncStateStore) {
        if (records.isEmpty()) return
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val books = readBooks().associateBy { it.id }.toMutableMap()
                val facts = state.readDeletionFacts()
                val missing = mutableListOf<SyncRecord>()
                for (record in records) {
                    if (DeletionFacts.blocked(record, facts)) continue
                    val book = books[record.id]
                    if (book == null) {
                        missing.add(record)
                    } else {
                        val updated = withSyncedProgress(book, record)
                        if (updated != book) {
                            writeMetadata(updated)
                            books[book.id] = updated
                        }
                    }
                }
                state.rememberMissingProgress(missing)
            }
        }
    }

    private fun withSyncedProgress(book: Book, record: SyncRecord): Book {
        if (record.deletedAt > 0) return book
        return ConflictResolver.mergeProgress(book, SyncPayloadCodec.bookFromProgress(record), TieBreak.KEEP_REMOTE)
    }

    private fun remapChapter(previous: Book, updated: Book, index: Int): Int {
        if (updated.chapters.isEmpty()) return 0
        val title = previous.chapters.getOrNull(index)?.title
        if (title != null && updated.chapters.getOrNull(index)?.title != title) {
            val found = updated.chapters.indexOfFirst { it.title == title }
            if (found >= 0 && updated.chapters.indexOfLast { it.title == title } == found) return found
        }
        return index.coerceIn(updated.chapters.indices)
    }

    /**
     * 盘上这本书的最新记录；文件不存在或解析失败时返回 null。
     *
     * 所有写入都必须以它为基底，**不能信任调用方传进来的 Book 快照**：
     * 阅读页每 800ms 回写一次，用的是打开书那一刻的快照（其中 tts 两个字段是旧值）；
     * 听书服务回写用的是起播那一刻的快照（其中阅读三个字段是旧值）。
     * 两边各自整份覆盖 metadata.json，边听边读就会互相把对方的进度打回旧值——
     * 而续听正是靠 ttsChapterIndex/ttsSentenceIndex，下次就从头开始了。
     */
    private fun readMetadata(bookId: String): Book? {
        val metadata = File(File(booksDir, bookId), "metadata.json")
        if (!metadata.isFile) return null
        return runCatching { Book.fromJson(JSONObject(metadata.readText())) }.getOrNull()
    }

    /**
     * 阅读进度落盘。
     *
     * [locusBlockIndex] 是位置真相（章内块下标），页码只是派生展示量、迁移期
     * 兜底：它随字号/旋转/分栏变化，同一个页码在不同排版下指着不同的文字。
     * 传 [Book.NO_LOCUS] 表示这次还没取到锚点——此时**保留盘上已有的锚点**，
     * 不要用「没有」覆盖掉一个有效锚点。
     */
    suspend fun saveProgress(
        book: Book,
        chapterIndex: Int,
        pageIndex: Int,
        progress: Float,
        locusBlockIndex: Int = Book.NO_LOCUS,
        locusCharOffset: Int = 0,
        locusAnchor: String = Book.ANCHOR_EXACT
    ) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val latest = readMetadata(book.id) ?: throw IOException("Book no longer exists; progress was not saved")
            if (latest.addedAt != book.addedAt || latest.extractedDir != book.extractedDir) throw IOException("Book was reimported; old progress was not saved")
            val hasNewLocus = locusBlockIndex >= 0 || locusAnchor != Book.ANCHOR_EXACT
            // 换章时锚点会先变成 chapter-start/end 再落到具体块：章号变了就必须
            // 接受新锚点，否则会拿上一章的块下标去定位新章。
            val chapterChanged = latest.chapterIndex != chapterIndex
            writeMetadata(
                latest.copy(
                    chapterIndex = chapterIndex,
                    pageIndex = pageIndex,
                    progress = progress.coerceIn(0f, 1f),
                    locusBlockIndex = if (hasNewLocus || chapterChanged) locusBlockIndex else latest.locusBlockIndex,
                    locusCharOffset = if (hasNewLocus || chapterChanged) locusCharOffset.coerceAtLeast(0) else latest.locusCharOffset,
                    locusAnchor = if (hasNewLocus || chapterChanged) locusAnchor else latest.locusAnchor,
                    // 同步冲突裁决的版本戳：本次位置变更的时间。
                    progressUpdatedAt = maxOf(System.currentTimeMillis(), latest.progressUpdatedAt + 1)
                )
            )
        }
    }

    /**
     * 同步落地：把远端位置向量写入本机，并**保留远端的版本戳**（不能取本机 now）。
     * 默认仅当远端严格更新时生效；同步适配器可明确接受等戳服务端裁决。返回是否真的写入。书籍正文不同步，本机没有这本书时
     * 由调用方跳过。
     */
    suspend fun saveProgressFromRemote(
        book: Book,
        chapterIndex: Int,
        pageIndex: Int,
        progress: Float,
        locusBlockIndex: Int,
        locusCharOffset: Int,
        locusAnchor: String,
        ttsChapterIndex: Int,
        ttsSentenceIndex: Int,
        updatedAt: Long,
        acceptIf: () -> Boolean = { true },
        acceptEqual: Boolean = false
    ): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val latest = readMetadata(book.id) ?: return@withLock false
            if (latest.addedAt != book.addedAt || !acceptIf() || updatedAt < latest.progressUpdatedAt ||
                (updatedAt == latest.progressUpdatedAt && !acceptEqual)) {
                false
            } else {
                writeMetadata(
                    latest.copy(
                        chapterIndex = chapterIndex,
                        pageIndex = pageIndex,
                        progress = progress.coerceIn(0f, 1f),
                        locusBlockIndex = locusBlockIndex,
                        locusCharOffset = locusCharOffset.coerceAtLeast(0),
                        locusAnchor = locusAnchor,
                        ttsChapterIndex = ttsChapterIndex.coerceAtLeast(0),
                        ttsSentenceIndex = ttsSentenceIndex.coerceAtLeast(0),
                        listeningPositionRecorded = null,
                        progressUpdatedAt = updatedAt
                    )
                )
                true
            }
        }
    }

    suspend fun saveListeningProgress(book: Book, chapterIndex: Int, sentenceIndex: Int) =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val latest = readMetadata(book.id) ?: throw IOException("Book no longer exists; listening position was not saved")
                if (latest.addedAt != book.addedAt || latest.extractedDir != book.extractedDir) throw IOException("Book was reimported; old listening position was not saved")
                writeMetadata(
                    latest.copy(
                        ttsChapterIndex = chapterIndex.coerceAtLeast(0),
                        ttsSentenceIndex = sentenceIndex.coerceAtLeast(0),
                        listeningPositionRecorded = true,
                        // 听书进度也算位置变更，与阅读进度共用一个版本戳。
                        progressUpdatedAt = maxOf(System.currentTimeMillis(), latest.progressUpdatedAt + 1)
                    )
                )
            }
        }

    /** 记录（或清空）这本书配的中文译本；清空时三个字段传空值。 */
    suspend fun saveTranslation(
        book: Book,
        translationBookId: String,
        translationTitle: String,
        alignedAt: Long
    ) = withContext(Dispatchers.IO) {
        mutex.withLock {
            // 整本对齐/AI 翻译要跑几十秒到几分钟，期间用户多半在读；
            // 用旧快照回写会把这段时间的阅读进度整体抹掉。
            val latest = currentForDeletion(book) ?: throw IOException("Book no longer exists")
            require(latest.extractedDir == book.extractedDir) { "Book directory does not match its stored path" }
            writeMetadata(
                latest.copy(
                    translationBookId = translationBookId,
                    translationTitle = translationTitle,
                    translationAlignedAt = alignedAt
                )
            )
        }
    }

    override val storeId: String = "books"

    override fun storageRoots(): List<File> = listOf(booksDir)

    override suspend fun deleteBookData(book: Book) { deleteBook(book) }

    suspend fun deleteBook(book: Book) = withContext(Dispatchers.IO) {
        mutex.withLock {
            synchronized(File(booksDir, book.id).canonicalPath.intern()) {
                currentForDeletion(book)
                BookDeletionPaths.deleteBookDirectory(booksDir, book)
            }
        }
    }

    private fun writeMetadata(book: Book) {
        val metadata = File(File(booksDir, book.id), "metadata.json")
        val parent = metadata.parentFile ?: throw IOException("Metadata directory is missing")
        if (!parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) {
            throw IOException("Could not create metadata directory")
        }
        val temp = File.createTempFile("metadata-", ".tmp", parent)
        try {
            temp.writeText(book.toJson().toString())
            // Never delete the committed metadata before replacement, and never report a
            // successful flush when persistence failed. Callers own visible failure handling.
            replaceMetadataFile(temp, metadata)
        } finally {
            temp.delete()
        }
    }

    /**
     * v1 的单文件 library.json 迁到 v2 的每书一个 metadata.json。
     *
     * 逐条迁移：过去是急切 `map` + 整体 `runCatching`，v1 库里只要有一条坏记录，
     * 整批迁移全部放弃、异常被空 catch 吞掉、旧文件还不删 —— 于是每次 readBooks()
     * 都重试一遍再失败，老用户的书架会永久为空且没有任何提示。
     */
    private fun migrateLegacyMetadata() {
        if (!legacyMetadataFile.isFile) return
        val array = runCatching { JSONArray(legacyMetadataFile.readText()) }.getOrNull() ?: return
        var migrated = 0
        var failed = 0
        for (index in 0 until array.length()) {
            val book = runCatching { Book.fromJson(array.getJSONObject(index)) }.getOrNull()
            if (book == null) {
                failed++
                continue
            }
            if (runCatching { writeMetadata(book) }.isSuccess) migrated++ else failed++
        }
        // 只要迁出过东西就删旧文件（剩下的坏记录本来也读不出来）；
        // 一条都没迁成功时保留原始文件，留给日后人工恢复。
        if (migrated > 0 || failed == 0) legacyMetadataFile.delete()
    }
}
