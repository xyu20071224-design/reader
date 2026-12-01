package com.linguareader.shared.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A failed owner remains explicit even when another owner has already removed the book. */
data class BookDeletionFailure(val storeId: String, val reason: String)

data class BookDeletionResult(
    val bookId: String,
    val completedStoreIds: List<String>,
    val failures: List<BookDeletionFailure>
) {
    val isComplete: Boolean get() = failures.isEmpty()
    val failedStoreIds: Set<String> get() = failures.mapTo(linkedSetOf()) { it.storeId }
}

/**
 * The platform supplies its existing ownership registry; no paths or platform stores live here.
 * Cleanup is deliberately not transactional: a failure does not prevent later owners running.
 * Cancellation is not a cleanup failure and must propagate to the caller.
 */
class BookDeletionCoordinator(stores: List<BookScopedStore>) {
    private val owners = stores.toList()
    private val mutex = Mutex()

    init {
        require(owners.isNotEmpty()) { "No book data owners registered" }
        require(owners.all { it.storeId.isNotBlank() }) { "Book data owner needs an id" }
        require(owners.map { it.storeId }.distinct().size == owners.size) { "Duplicate book data owner id" }
    }

    suspend fun delete(book: Book): BookDeletionResult = mutex.withLock {
        attempt(book, owners.map { it.storeId }, emptyList())
    }

    /** Retry only failed owners, including after the book has disappeared from the shelf. */
    suspend fun retry(book: Book, previous: BookDeletionResult): BookDeletionResult = mutex.withLock {
        require(previous.bookId == book.id) { "Deletion result belongs to another book" }
        if (previous.isComplete) previous
        else attempt(book, previous.failedStoreIds.toList(), previous.completedStoreIds)
    }

    private suspend fun attempt(
        book: Book,
        targetIds: List<String>,
        previouslyCompleted: List<String>
    ): BookDeletionResult {
        val completed = previouslyCompleted.toMutableList()
        val failures = mutableListOf<BookDeletionFailure>()
        for (id in targetIds) {
            val owner = owners.firstOrNull { it.storeId == id }
            if (owner == null) {
                failures += BookDeletionFailure(id, "Data owner is no longer registered")
                continue
            }
            try {
                owner.deleteBookData(book)
                completed += id
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                failures += BookDeletionFailure(id, error.message ?: error.javaClass.simpleName)
            }
        }
        return BookDeletionResult(book.id, completed.distinct(), failures)
    }
}
