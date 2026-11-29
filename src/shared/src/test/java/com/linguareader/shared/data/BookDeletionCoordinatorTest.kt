package com.linguareader.shared.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException

class BookDeletionCoordinatorTest {
    private fun book(id: String = "target") = Book(
        id = id, title = id, author = "", extractedDir = "/isolated/$id", coverRelativePath = null,
        chapters = listOf(Chapter("One", "one.xhtml")), addedAt = 0L
    )

    private fun owner(id: String, action: suspend (Book) -> Unit) = object : BookScopedStore {
        override val storeId = id
        override fun storageRoots(): List<File> = emptyList()
        override suspend fun deleteBookData(book: Book) = action(book)
    }

    @Test fun partialFailureContinuesOtherOwnersAndRetryOnlyTouchesFailedOwner() = runBlocking {
        val calls = mutableListOf<String>()
        var fail = true
        val coordinator = BookDeletionCoordinator(listOf(
            owner("books") { calls += "books" },
            owner("vocabulary") { calls += "vocabulary"; if (fail) throw IOException("locked fixture") },
            owner("cache") { calls += "cache" }
        ))
        val first = coordinator.delete(book())
        assertFalse(first.isComplete)
        assertEquals(listOf("books", "vocabulary", "cache"), calls)
        assertEquals(listOf("books", "cache"), first.completedStoreIds)
        assertEquals(setOf("vocabulary"), first.failedStoreIds)
        assertEquals("locked fixture", first.failures.single().reason)
        fail = false
        val retried = coordinator.retry(book(), first)
        assertTrue(retried.isComplete)
        assertEquals(listOf("books", "vocabulary", "cache", "vocabulary"), calls)
        assertEquals(setOf("books", "cache", "vocabulary"), retried.completedStoreIds.toSet())
        assertEquals(retried, coordinator.retry(book(), retried))
        assertEquals(4, calls.size)
    }

    @Test fun cancellationPropagatesRatherThanPretendingToBePartialCleanup() {
        val calls = mutableListOf<String>()
        val coordinator = BookDeletionCoordinator(listOf(
            owner("first") { calls += "first" },
            owner("cancelled") { throw CancellationException("fixture cancelled") },
            owner("never") { calls += "never" }
        ))
        assertThrows(CancellationException::class.java) { runBlocking { coordinator.delete(book()) } }
        assertEquals(listOf("first"), calls)
    }

    @Test fun retryCannotUseAnotherBooksResult() {
        var attempts = 0
        val coordinator = BookDeletionCoordinator(listOf(owner("owner") { attempts++; throw IOException("failure") }))
        val result = runBlocking { coordinator.delete(book("a")) }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { coordinator.retry(book("b"), result) } }
        assertEquals(1, attempts)
    }

    @Test fun missingOwnerRemainsAFailureDuringRetry() = runBlocking {
        val previous = BookDeletionResult("target", listOf("books"), listOf(BookDeletionFailure("old-owner", "failed")))
        val coordinator = BookDeletionCoordinator(listOf(owner("books") { fail("completed owner must not rerun") }))
        val result = coordinator.retry(book(), previous)
        assertFalse(result.isComplete)
        assertEquals(setOf("old-owner"), result.failedStoreIds)
    }

    @Test fun registryRejectsEmptyOrDuplicateOwners() {
        assertThrows(IllegalArgumentException::class.java) { BookDeletionCoordinator(emptyList()) }
        assertThrows(IllegalArgumentException::class.java) {
            BookDeletionCoordinator(listOf(owner("same") {}, owner("same") {}))
        }
    }
}
