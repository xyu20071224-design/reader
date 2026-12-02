package com.linguareader.desktop

import com.linguareader.shared.data.Book
import com.linguareader.shared.data.BookDeletionResult
import com.linguareader.shared.data.BookDeletionFailure
import com.linguareader.shared.data.BookScopedStore
import com.linguareader.shared.data.LibraryRepository
import com.linguareader.shared.data.VocabularyRepository
import com.linguareader.shared.sync.BookDeletionSync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

data class DesktopBookDeletionPrompt(val book: Book, val savedWordCount: Int)

data class DesktopBookDeletionState(
    val pending: DesktopBookDeletionPrompt? = null,
    val busy: Boolean = false,
    val lastBook: Book? = null,
    val result: BookDeletionResult? = null,
    val error: String? = null
)

/** Confirmation and retry state only; the shared coordinator is the cleanup authority. */
class DesktopBookDeletionController(
    private val library: LibraryRepository,
    private val vocabulary: VocabularyRepository,
    additionalStores: List<BookScopedStore> = emptyList(),
    private val beforeDeletion: suspend (Book) -> Unit = {}
) {
    private data class Pending(val book: Book, val result: BookDeletionResult)
    private val owners = listOf(library, vocabulary) + additionalStores
    private val deletionSync = BookDeletionSync(library, vocabulary)
    private val profileDirectory = library.profiles.dataDir
    private val journal = File(profileDirectory, "book-deletion-pending.json")
    private var journalError: String? = null
    private var unfinished: Pending? = readPending()
    private val mutableState = MutableStateFlow(idleState(journalError))
    val state: StateFlow<DesktopBookDeletionState> = mutableState.asStateFlow()
    private val mutex = Mutex()

    private fun idleState(error: String? = null) = DesktopBookDeletionState(
        lastBook = unfinished?.book, result = unfinished?.result, error = error
    )

    /** Reads a count only. Merely opening or cancelling the prompt never calls a data owner. */
    suspend fun request(book: Book) = mutex.withLock {
        if (profileDirectory != library.profiles.dataDir) return@withLock
        if (journalError != null) {
            mutableState.value = idleState(journalError)
            return@withLock
        }
        if (unfinished != null) {
            mutableState.value = idleState("《${unfinished!!.book.title}》仍有未完成清理，请先重试。原记录不会被新删除覆盖。")
            return@withLock
        }
        mutableState.value = DesktopBookDeletionState(busy = true)
        try {
            val count = vocabulary.countForBook(book.id)
            mutableState.value = DesktopBookDeletionState(pending = DesktopBookDeletionPrompt(book, count))
        } catch (cancelled: CancellationException) {
            mutableState.value = DesktopBookDeletionState()
            throw cancelled
        } catch (error: Exception) {
            mutableState.value = DesktopBookDeletionState(error = "无法核对生词数量，未删除任何数据：${error.message.orEmpty()}")
        }
    }

    fun cancel() {
        if (!mutableState.value.busy) mutableState.value = idleState(journalError)
    }

    suspend fun confirm(): BookDeletionResult? = mutex.withLock {
        if (profileDirectory != library.profiles.dataDir) return@withLock null
        val prompt = mutableState.value.pending ?: return@withLock null
        mutableState.value = mutableState.value.copy(busy = true, error = null)
        val count = try {
            vocabulary.countForBook(prompt.book.id)
        } catch (cancelled: CancellationException) {
            mutableState.value = mutableState.value.copy(busy = false)
            throw cancelled
        } catch (error: Exception) {
            mutableState.value = mutableState.value.copy(busy = false, error = "无法复核生词数量，未执行删除：${error.message.orEmpty()}")
            return@withLock null
        }
        if (count != prompt.savedWordCount) {
            mutableState.value = mutableState.value.copy(
                pending = prompt.copy(savedWordCount = count), busy = false,
                error = "生词数量已变化，请核对更新后的数量并再次确认。"
            )
            return@withLock null
        }
        runDeletion(prompt.book, null)
    }

    suspend fun retry(): BookDeletionResult? = mutex.withLock {
        if (profileDirectory != library.profiles.dataDir) return@withLock null
        val pending = unfinished ?: return@withLock null
        val currentBook = try {
            library.loadBooks().firstOrNull { it.id == pending.book.id }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            mutableState.value = idleState("无法核对待重试书籍，未继续删除：${error.message.orEmpty()}")
            return@withLock null
        }
        if (currentBook != null && currentBook.addedAt != pending.book.addedAt) {
            mutableState.value = idleState("该书已重新导入，旧清理记录已保留，未自动应用于新书数据。请先人工核对。")
            return@withLock null
        }
        runDeletion(pending.book, pending.result)
    }

    private suspend fun runDeletion(book: Book, previous: BookDeletionResult?): BookDeletionResult? {
        mutableState.value = mutableState.value.copy(busy = true, error = null)
        return try {
            // This also checks ownership when the previous attempt already removed metadata.
            library.assertSameGeneration(book)
            val intent = Pending(book, previous ?: BookDeletionResult(
                book.id, emptyList(), owners.map { BookDeletionFailure(it.storeId, "上次操作尚未确认完成") }
            ))
            writePending(intent)
            unfinished = intent
            beforeDeletion(book)
            val result = deletionSync.delete(book, owners, previous)
            try {
                writePending(if (result.isComplete) null else Pending(book, result))
                unfinished = if (result.isComplete) null else Pending(book, result)
                mutableState.value = DesktopBookDeletionState(lastBook = book, result = result)
            } catch (cancelled: CancellationException) {
                unfinished = if (result.isComplete) intent else Pending(book, result)
                throw cancelled
            } catch (error: Exception) {
                unfinished = if (result.isComplete) intent else Pending(book, result)
                mutableState.value = idleState("清理结果未能写入恢复记录，记录已保留；关闭前请重试：${error.message.orEmpty()}")
            }
            result
        } catch (cancelled: CancellationException) {
            mutableState.value = idleState()
            throw cancelled
        } catch (error: Exception) {
            mutableState.value = if (unfinished != null) idleState("删除未完成，可重试：${error.message.orEmpty()}")
            else mutableState.value.copy(busy = false, error = "删除未开始：${error.message.orEmpty()}")
            null
        }
    }

    private fun readPending(): Pending? {
        if (!journal.exists()) return null
        return try {
            val json = JSONObject(journal.readText())
            if (json.optBoolean("complete")) return null
            require(json.getInt("version") == 1)
            val book = Book.fromJson(json.getJSONObject("book"))
            val done = json.getJSONArray("completed")
            val failed = json.getJSONArray("failures")
            val result = BookDeletionResult(
                book.id,
                (0 until done.length()).map { done.getString(it) },
                (0 until failed.length()).map {
                    val item = failed.getJSONObject(it)
                    BookDeletionFailure(item.getString("storeId"), item.getString("reason"))
                }
            )
            require(result.failures.isNotEmpty())
            Pending(book, result)
        } catch (error: Exception) {
            journalError = "未完成清理记录无法读取，未启动新的删除；原文件已保留：${error.message.orEmpty()}"
            null
        }
    }

    private suspend fun writePending(pending: Pending?) = withContext(Dispatchers.IO) {
        val json = JSONObject().put("version", 1).put("complete", pending == null)
        if (pending != null) {
            json.put("book", pending.book.toJson())
            json.put("completed", JSONArray(pending.result.completedStoreIds))
            json.put("failures", JSONArray().apply {
                pending.result.failures.forEach { put(JSONObject().put("storeId", it.storeId).put("reason", it.reason)) }
            })
        }
        val temp = File.createTempFile("book-deletion-", ".tmp", journal.parentFile)
        try {
            temp.writeText(json.toString())
            Files.move(temp.toPath(), journal.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            temp.delete()
        }
        // A completed marker has no book metadata. If removing it fails, startup safely ignores it.
        if (pending == null) journal.delete()
    }
}
