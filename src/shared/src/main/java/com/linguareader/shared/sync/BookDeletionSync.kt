package com.linguareader.shared.sync

import com.linguareader.shared.data.Book
import com.linguareader.shared.data.BookDeletionCoordinator
import com.linguareader.shared.data.BookDeletionResult
import com.linguareader.shared.data.BookScopedStore
import com.linguareader.shared.data.LibraryRepository
import com.linguareader.shared.data.VocabularyRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import java.io.IOException

/** The only book-deletion protocol for Android and desktop. No network occurs here. */
class BookDeletionSync(
    private val library: LibraryRepository,
    private val vocabulary: VocabularyRepository,
    private val state: SyncStateStore? = null,
    private val clock: () -> Long = System::currentTimeMillis
) {
    suspend fun prepare(book: Book, retry: Boolean = false): Long = library.profiles.deletionLock.withLock {
        prepareLocked(book, retry)
    }

    private suspend fun prepareLocked(book: Book, retry: Boolean): Long = withContext(Dispatchers.IO) {
        val state = state ?: library.profiles.activeState()
        val current = library.assertSameGeneration(book)
        val retained = state.readDeletionFacts().filter { it.payload.optString("bookId") == book.id }
        // Retry replays the original cutoff; it cannot absorb edits made after that confirmed delete.
        if (retry) state.deletionCutoff(book.id, book.addedAt)?.let { return@withContext it }
        val words = vocabulary.loadForSync().filter { it.bookId == book.id }
        val pending = state.readOutbox().filter { DeletionFacts.bookId(it) == book.id && !DeletionFacts.isFact(it) }
        val latest = maxOf(clock(), current?.progressUpdatedAt ?: book.progressUpdatedAt,
            words.maxOfOrNull { maxOf(it.updatedAt, it.addedAt) } ?: 0,
            pending.maxOfOrNull { it.updatedAt } ?: 0,
            retained.maxOfOrNull { it.updatedAt } ?: 0)
        if (latest == Long.MAX_VALUE) throw IOException("Deletion version exhausted")
        val at = latest + 1
        val ids = (words.map { it.id } + pending.filter { it.collection == SyncCollections.VOCABULARY }.map { it.id }).toSet()
        val facts = listOf(
            DeletionFacts.create(SyncCollections.PROGRESS, book.id, book.id, book.addedAt, at),
            // Covers old/unseen remote words and a late old outbox item for the same book.
            DeletionFacts.create(SyncCollections.VOCABULARY, "*", book.id, book.addedAt, at, bookWide = true)
        ) + ids.filter { it != "*" }.map { DeletionFacts.create(SyncCollections.VOCABULARY, it, book.id, book.addedAt, at) }
        state.recordDeletions(facts) // One fsync+atomic bundle before the first owner is allowed to run.
        at
    }

    suspend fun delete(book: Book, owners: List<BookScopedStore>, previous: BookDeletionResult? = null): BookDeletionResult = library.profiles.deletionLock.withLock {
        val cutoff = prepareLocked(book, retry = previous != null)
        val protected = owners.map { owner -> object : BookScopedStore by owner {
            override suspend fun deleteBookData(book: Book) {
                if (owner.storeId == vocabulary.storeId) library.withSameGeneration(book) { vocabulary.removeByBook(book.id, cutoff) }
                else { library.assertSameGeneration(book); owner.deleteBookData(book) }
            }
        } }
        val coordinator = BookDeletionCoordinator(protected)
        if (previous == null) coordinator.delete(book) else coordinator.retry(book, previous)
    }
}
