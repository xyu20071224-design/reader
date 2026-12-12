package com.linguareader.desktop

import com.linguareader.shared.data.Book
import com.linguareader.shared.data.BookScopedStore
import com.linguareader.shared.data.Chapter
import com.linguareader.shared.data.LibraryRepository
import com.linguareader.shared.data.SavedWord
import com.linguareader.shared.data.VocabularyRepository
import com.linguareader.shared.sync.AccountSyncSession
import com.linguareader.shared.sync.InMemorySecretStore
import com.linguareader.shared.sync.PullPage
import com.linguareader.shared.sync.PushResult
import com.linguareader.shared.sync.SyncApi
import com.linguareader.shared.sync.SyncRecord
import com.linguareader.shared.sync.SyncSettings
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.Files

class DesktopBookDeletionControllerTest {
    @get:Rule val temporary = TemporaryFolder()
    private val context get() = DesktopAppContext(temporary.root)
    private suspend fun seed(library: LibraryRepository, id: String): Book {
        val root = File(library.booksDir, id).apply { mkdirs() }
        File(root, "one.xhtml").writeText("<p>Fixture</p>")
        return library.registerImportedBook(Book(
            id = id, title = id, author = "", extractedDir = root.absolutePath, coverRelativePath = null,
            chapters = listOf(Chapter("One", "one.xhtml")), addedAt = 0L
        ))
    }
    private fun words(vararg books: Book) {
        val array = JSONArray()
        books.forEachIndexed { i, book -> array.put(SavedWord(
            id = "word-$i", headword = "word-$i", phonetic = "", meaning = "meaning", sentence = "Fixture",
            bookId = book.id, bookTitle = book.title, chapterTitle = "One", addedAt = 0L
        ).toJson()) }
        File(temporary.root, "vocabulary.json").writeText(array.toString())
    }

    @Test fun deletionCleansOnlyTheSelectedBooksExplanationMaterials() = runBlocking {
        val app = context
        val library = LibraryRepository(app)
        val target = seed(library, "target")
        val other = seed(library, "other")
        val store = com.linguareader.shared.ai.ReadingExplanationStore(
            File(library.profiles.dataDir, "ai/reading-explanations")
        )
        val material = com.linguareader.shared.ai.ReadingExplanationMaterial(name = "source", text = "test")
        store.saveMaterial(target.id, material)
        store.saveMaterial(other.id, material)
        val token = store.generationToken(target.id)
        val controller = DesktopBookDeletionController(library, VocabularyRepository(app), listOf(store))
        controller.request(target)
        controller.cancel()
        assertEquals(listOf(material), store.materials(target.id))
        controller.request(target)
        assertTrue(controller.confirm()!!.isComplete)
        assertTrue(store.materials(target.id).isEmpty())
        assertTrue(store.generationToken(target.id) > token)
        assertEquals(listOf(material), store.materials(other.id))
    }

    @Test fun confirmationShowsCountAndCancelLeavesAllFixtureBytesUntouched() = runBlocking {
        val library = LibraryRepository(context)
        val vocabulary = VocabularyRepository(context)
        val target = seed(library, "target")
        val other = seed(library, "other")
        words(target, target, other)
        val original = File(temporary.root, "vocabulary.json").readText()
        var beforeCalls = 0
        val controller = DesktopBookDeletionController(library, vocabulary, beforeDeletion = { beforeCalls++ })
        controller.request(target)
        assertEquals(2, controller.state.value.pending!!.savedWordCount)
        assertTrue(File(target.extractedDir).isDirectory)
        controller.cancel()
        assertNull(controller.state.value.pending)
        assertNull(controller.confirm())
        assertEquals(0, beforeCalls)
        assertEquals(original, File(temporary.root, "vocabulary.json").readText())
        assertTrue(File(target.extractedDir, "one.xhtml").isFile)
        assertTrue(File(other.extractedDir, "one.xhtml").isFile)
    }

    @Test fun oldRetryJournalSurvivesSwitchAndCannotDeleteSameBookInAnotherAccount() = runBlocking {
        val app = context
        val library = LibraryRepository(app)
        val vocabulary = VocabularyRepository(app)
        val session = AccountSyncSession(library.profiles, app.prefs(SyncSettings.PREFS_NAME),
            InMemorySecretStore(), library, vocabulary) {
            object : SyncApi {
                override suspend fun login(username: String, password: String) = "test-$username"
                override suspend fun pull(since: Long, limit: Int): PullPage = error("Unexpected pull")
                override suspend fun push(records: List<SyncRecord>): PushResult = error("Unexpected push")
                override suspend fun fullState(): PullPage = error("Unexpected state request")
            }
        }
        val first = SyncSettings(serverUrl = "https://example.test", username = "first")
        val second = first.copy(username = "second")
        session.login(first, "test")
        val oldBook = seed(library, "same")
        var failCleanup = true
        val extra = object : BookScopedStore {
            override val storeId = "audio"
            override fun storageRoots(): List<File> = emptyList()
            override suspend fun deleteBookData(book: Book) {
                if (failCleanup) throw IOException("Temporary fixture failure")
            }
        }
        val old = DesktopBookDeletionController(library, vocabulary, listOf(extra))
        old.request(oldBook)
        assertFalse(old.confirm()!!.isComplete)
        session.login(second, "test")
        val newBook = seed(library, oldBook.id)
        val current = DesktopBookDeletionController(library, vocabulary, listOf(extra))
        assertNull(current.retry())
        assertNull(old.retry())
        assertEquals(newBook, library.loadBooks().single())
        session.login(first, "test")
        failCleanup = false
        val reopened = DesktopBookDeletionController(library, vocabulary, listOf(extra))
        assertTrue(reopened.retry()!!.isComplete)
        session.login(second, "test")
        assertEquals(newBook, library.loadBooks().single())
    }

    @Test fun partialCleanupCanRetryAfterBookDisappearsFromShelf() = runBlocking {
        val library = LibraryRepository(context)
        val vocabulary = VocabularyRepository(context)
        val target = seed(library, "target")
        val other = seed(library, "other")
        words(target, other)
        val pack = File(temporary.root, "packs/test/keep").apply { parentFile.mkdirs(); writeText("resource") }
        var attempts = 0
        val extra = object : BookScopedStore {
            override val storeId = "fixture-cache"
            override fun storageRoots(): List<File> = emptyList()
            override suspend fun deleteBookData(book: Book) { attempts++; if (attempts == 1) throw IOException("fixture busy") }
        }
        val controller = DesktopBookDeletionController(library, vocabulary, listOf(extra))
        controller.request(target)
        val first = controller.confirm()!!
        assertFalse(first.isComplete)
        assertFalse(File(target.extractedDir).exists())
        assertNotNull(controller.state.value.lastBook)
        assertEquals(setOf("fixture-cache"), controller.state.value.result!!.failedStoreIds)
        assertTrue(controller.retry()!!.isComplete)
        assertEquals(2, attempts)
        assertEquals(listOf(other.id), library.loadBooks().map { it.id })
        assertEquals(listOf(other.id), vocabulary.load().map { it.bookId })
        assertEquals("resource", pack.readText())
    }

    @Test fun unreadableVocabularyBlocksConfirmationWithoutDeletingBook() = runBlocking {
        val library = LibraryRepository(context)
        val vocabulary = VocabularyRepository(context)
        val target = seed(library, "target")
        val data = File(temporary.root, "vocabulary.json").apply { writeText("broken fixture") }
        val controller = DesktopBookDeletionController(library, vocabulary)
        controller.request(target)
        assertNull(controller.state.value.pending)
        assertNotNull(controller.state.value.error)
        assertNull(controller.confirm())
        assertTrue(File(target.extractedDir).isDirectory)
        assertEquals("broken fixture", data.readText())
    }

    @Test fun failedPreDeletionHookDoesNotRunAnyDataOwner() = runBlocking {
        val library = LibraryRepository(context)
        val vocabulary = VocabularyRepository(context)
        val target = seed(library, "target")
        words(target)
        val original = File(temporary.root, "vocabulary.json").readText()
        val controller = DesktopBookDeletionController(library, vocabulary, beforeDeletion = { throw IOException("fixture cannot stop writer") })
        controller.request(target)
        assertNull(controller.confirm())
        assertNotNull(controller.state.value.error)
        assertTrue(File(target.extractedDir).exists())
        assertEquals(original, File(temporary.root, "vocabulary.json").readText())
    }

    @Test fun partialCleanupSurvivesRestartAndAnotherRequestDoesNotEraseIt() = runBlocking {
        val library = LibraryRepository(context)
        val vocabulary = VocabularyRepository(context)
        val target = seed(library, "target")
        val other = seed(library, "other")
        words(target, other)
        var fail = true
        val cache = object : BookScopedStore {
            override val storeId = "fixture-cache"
            override fun storageRoots(): List<File> = emptyList()
            override suspend fun deleteBookData(book: Book) { if (fail) throw IOException("busy fixture") }
        }
        val first = DesktopBookDeletionController(library, vocabulary, listOf(cache))
        first.request(target)
        assertFalse(first.confirm()!!.isComplete)
        val journal = File(temporary.root, "book-deletion-pending.json")
        assertTrue(journal.isFile)
        val restarted = DesktopBookDeletionController(library, vocabulary, listOf(cache))
        assertEquals(target.id, restarted.state.value.lastBook!!.id)
        assertEquals(setOf("fixture-cache"), restarted.state.value.result!!.failedStoreIds)
        restarted.request(other)
        assertNull(restarted.state.value.pending)
        assertNotNull(restarted.state.value.error)
        assertEquals(target.id, restarted.state.value.lastBook!!.id)
        restarted.cancel()
        assertFalse(restarted.state.value.result!!.isComplete)
        assertTrue(File(other.extractedDir).isDirectory)
        fail = false
        assertTrue(restarted.retry()!!.isComplete)
        assertTrue(File(other.extractedDir, "one.xhtml").isFile)
        assertEquals(listOf(other.id), vocabulary.load().map { it.bookId })
    }

    @Test fun changedWordCountNeedsASecondExplicitConfirmation() = runBlocking {
        val library = LibraryRepository(context)
        val vocabulary = VocabularyRepository(context)
        val target = seed(library, "target")
        words(target)
        val controller = DesktopBookDeletionController(library, vocabulary)
        controller.request(target)
        words(target, target)
        assertNull(controller.confirm())
        assertEquals(2, controller.state.value.pending!!.savedWordCount)
        assertNotNull(controller.state.value.error)
        assertTrue(File(target.extractedDir).exists())
        assertFalse(File(temporary.root, "book-deletion-pending.json").exists())
        assertTrue(controller.confirm()!!.isComplete)
    }

    @Test fun unreadableRecoveryRecordIsPreservedAndBlocksNewDeletion() = runBlocking {
        val library = LibraryRepository(context)
        val vocabulary = VocabularyRepository(context)
        val target = seed(library, "target")
        words(target)
        val journal = File(temporary.root, "book-deletion-pending.json").apply { writeText("broken recovery fixture") }
        val controller = DesktopBookDeletionController(library, vocabulary)
        controller.request(target)
        assertNull(controller.state.value.pending)
        assertNotNull(controller.state.value.error)
        assertNull(controller.confirm())
        assertTrue(File(target.extractedDir).exists())
        assertEquals("broken recovery fixture", journal.readText())
    }

    @Test fun cancelledConfirmedOperationCanRecoverFromPersistedIntent() = runBlocking {
        val library = LibraryRepository(context)
        val vocabulary = VocabularyRepository(context)
        val target = seed(library, "target")
        words(target)
        val first = DesktopBookDeletionController(library, vocabulary, beforeDeletion = { throw CancellationException("fixture exit") })
        first.request(target)
        assertThrows(CancellationException::class.java) { runBlocking { first.confirm() } }
        assertTrue(File(target.extractedDir).exists())
        val restarted = DesktopBookDeletionController(library, vocabulary)
        assertNotNull(restarted.state.value.result)
        assertTrue(restarted.retry()!!.isComplete)
        assertFalse(File(target.extractedDir).exists())
    }

    @Test fun oldRecoveryCannotSilentlyApplyToAReimportedBook() = runBlocking {
        val library = LibraryRepository(context)
        val vocabulary = VocabularyRepository(context)
        val target = seed(library, "target")
        words(target)
        val cache = object : BookScopedStore {
            override val storeId = "fixture-cache"
            override fun storageRoots(): List<File> = emptyList()
            override suspend fun deleteBookData(book: Book) { throw IOException("busy") }
        }
        val first = DesktopBookDeletionController(library, vocabulary, listOf(cache))
        first.request(target)
        assertFalse(first.confirm()!!.isComplete)
        val reimported = seed(library, "target").copy(addedAt = 999L)
        library.registerImportedBook(reimported)
        val restarted = DesktopBookDeletionController(library, vocabulary, listOf(cache))
        assertNull(restarted.retry())
        assertNotNull(restarted.state.value.error)
        assertTrue(File(reimported.extractedDir, "one.xhtml").isFile)
    }

    @Test fun preexistingFixedJournalTempHardLinkCannotOverwriteAnotherFile() = runBlocking {
        val library = LibraryRepository(context)
        val vocabulary = VocabularyRepository(context)
        val target = seed(library, "target")
        words(target)
        val sentinel = File(temporary.root, "other/keep.tmp").apply { parentFile.mkdirs(); writeText("keep unrelated bytes") }
        val fixedTemp = File(temporary.root, "book-deletion-pending.json.tmp")
        Files.createLink(fixedTemp.toPath(), sentinel.toPath())
        val controller = DesktopBookDeletionController(library, vocabulary)
        controller.request(target)
        assertTrue(controller.confirm()!!.isComplete)
        assertEquals("keep unrelated bytes", sentinel.readText())
        assertTrue(Files.isSameFile(fixedTemp.toPath(), sentinel.toPath()))
    }
}
