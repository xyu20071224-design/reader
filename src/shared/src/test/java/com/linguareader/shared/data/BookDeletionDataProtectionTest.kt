package com.linguareader.shared.data

import com.linguareader.shared.app.AppContext
import com.linguareader.shared.app.PreferencesStore
import com.linguareader.shared.sync.LocalSyncSource
import com.linguareader.shared.sync.SyncCollections
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.Files

class BookDeletionDataProtectionTest {
    @get:Rule val temporary = TemporaryFolder()
    private fun context(): AppContext = object : AppContext {
        override val filesDir: File = temporary.newFolder()
        override fun prefs(name: String): PreferencesStore = error("No settings required for deletion fixture")
    }
    private suspend fun seed(library: LibraryRepository, id: String): Book {
        val root = File(library.booksDir, id).apply { mkdirs() }
        File(root, "one.xhtml").writeText("<p>Isolated $id</p>")
        return library.registerImportedBook(Book(
            id = id, title = id, author = "", extractedDir = root.absolutePath, coverRelativePath = null,
            chapters = listOf(Chapter("One", "one.xhtml")), addedAt = 1L
        ))
    }
    private fun word(id: String, book: Book) = SavedWord(
        id = id, headword = id, phonetic = "", meaning = id, sentence = "Fixture",
        bookId = book.id, bookTitle = book.title, chapterTitle = "One", addedAt = 1L
    )
    private fun seedWords(context: AppContext, vararg words: SavedWord) {
        File(context.filesDir, "vocabulary.json").writeText(JSONArray().apply { words.forEach { put(it.toJson()) } }.toString())
    }

    private fun directoryLink(link: File, target: File) {
        if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) {
            val process = ProcessBuilder("cmd.exe", "/d", "/c", "mklink", "/J", link.absolutePath, target.absolutePath)
                .redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            assertEquals(output, 0, process.waitFor())
        } else {
            Files.createSymbolicLink(link.toPath(), target.toPath())
        }
    }

    @Test fun cleanupOnlyRemovesSelectedBookAndWordsAndNeverResourcePacks() = runBlocking {
        val context = context()
        val library = LibraryRepository(context)
        val vocabulary = VocabularyRepository(context)
        val target = seed(library, "target")
        val other = seed(library, "other")
        val otherMetadata = File(other.extractedDir, "metadata.json").readText()
        val pack = File(context.filesDir, "packs/fixture/manifest.json").apply { parentFile.mkdirs(); writeText("pack survives") }
        seedWords(context, word("target-one", target), word("target-two", target), word("other-word", other))
        assertEquals(2, vocabulary.countForBook(target.id))
        val result = BookDeletionCoordinator(listOf(library, vocabulary)).delete(target)
        assertTrue(result.isComplete)
        assertFalse(File(target.extractedDir).exists())
        assertEquals(otherMetadata, File(other.extractedDir, "metadata.json").readText())
        assertEquals(listOf("other-word"), vocabulary.load().map { it.id })
        assertEquals("pack survives", pack.readText())
        assertTrue(BookDeletionCoordinator(listOf(library, vocabulary)).delete(target).isComplete)
    }

    @Test fun mismatchedDirectoryCannotDeleteAnotherBookButOtherOwnersStillRun() = runBlocking {
        val context = context()
        val library = LibraryRepository(context)
        val vocabulary = VocabularyRepository(context)
        val target = seed(library, "target")
        val other = seed(library, "other")
        seedWords(context, word("target-word", target), word("other-word", other))
        val result = BookDeletionCoordinator(listOf(library, vocabulary)).delete(target.copy(extractedDir = other.extractedDir))
        assertFalse(result.isComplete)
        assertEquals(setOf("books"), result.failedStoreIds)
        assertTrue(File(target.extractedDir).isDirectory)
        assertTrue(File(other.extractedDir, "one.xhtml").isFile)
        assertEquals(listOf("other-word"), vocabulary.load().map { it.id })
    }

    @Test fun outsidePathsAndTraversalIdsAreRejectedWithoutDeletingFixture() = runBlocking {
        val context = context()
        val library = LibraryRepository(context)
        val target = seed(library, "target")
        val outside = temporary.newFolder("outside")
        val sentinel = File(outside, "sentinel").apply { writeText("keep") }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { library.deleteBook(target.copy(extractedDir = outside.absolutePath)) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { library.deleteBook(target.copy(id = "../outside")) }
        }
        assertEquals("keep", sentinel.readText())
        assertTrue(File(target.extractedDir).exists())
    }

    @Test fun corruptVocabularyIsNotRewrittenAsEmptyDuringCleanup() = runBlocking {
        val context = context()
        val library = LibraryRepository(context)
        val vocabulary = VocabularyRepository(context)
        val target = seed(library, "target")
        val corrupt = File(context.filesDir, "vocabulary.json").apply { writeText("{broken fixture") }
        assertThrows(Exception::class.java) { runBlocking { vocabulary.countForBook(target.id) } }
        val result = BookDeletionCoordinator(listOf(library, vocabulary)).delete(target)
        assertFalse(result.isComplete)
        assertEquals(setOf("vocabulary"), result.failedStoreIds)
        assertEquals("{broken fixture", corrupt.readText())
    }

    /** Explicit no-intent control: bypassing BookDeletionSync still cannot invent a deletion fact. */
    @Test fun bypassingDeletionIntentCanRestoreAnOldWordAsANegativeControl() = runBlocking {
        val context = context()
        val library = LibraryRepository(context)
        val vocabulary = VocabularyRepository(context)
        val target = seed(library, "sync-target")
        seedWords(context, word("old-remote-word", target))
        val source = LocalSyncSource(library, vocabulary)
        val oldRemoteWords = source.snapshot().filter { it.collection == SyncCollections.VOCABULARY }
        assertEquals(1, oldRemoteWords.size)
        assertTrue(BookDeletionCoordinator(listOf(library, vocabulary)).delete(target).isComplete)
        assertTrue(vocabulary.load().isEmpty())
        assertTrue(source.snapshot().isEmpty()) // Absence does not generate a deletedAt record.
        source.apply(oldRemoteWords)
        assertEquals(listOf("old-remote-word"), vocabulary.load().map { it.id })
        assertTrue(library.loadBooks().isEmpty()) // Remote words do not restore the book body.
    }

    @Test fun redirectedBookRootCannotDeleteAnotherBookThroughWindowsJunctionOrSymlink() = runBlocking {
        val library = LibraryRepository(context())
        val other = seed(library, "other")
        val link = File(library.booksDir, "redirected")
        directoryLink(link, File(other.extractedDir))
        try {
            val target = other.copy(id = "redirected", extractedDir = link.absolutePath)
            assertThrows(IOException::class.java) { runBlocking { library.deleteBook(target) } }
            assertTrue(File(other.extractedDir, "one.xhtml").isFile)
            assertTrue(File(other.extractedDir, "metadata.json").isFile)
        } finally {
            Files.deleteIfExists(link.toPath()) // Removes only the fixture link, never recursively.
        }
    }

    @Test fun redirectedSubtreeIsRejectedBeforeAnyBookOrResourcePackFileIsRemoved() = runBlocking {
        val context = context()
        val library = LibraryRepository(context)
        val target = seed(library, "target")
        val pack = File(context.filesDir, "packs/fixture").apply { mkdirs() }
        val sentinel = File(pack, "keep.txt").apply { writeText("do not delete resource") }
        val link = File(target.extractedDir, "redirect")
        directoryLink(link, pack)
        try {
            assertThrows(IOException::class.java) { runBlocking { library.deleteBook(target) } }
            assertEquals("do not delete resource", sentinel.readText())
            assertTrue(File(target.extractedDir, "one.xhtml").isFile)
            assertTrue(File(target.extractedDir, "metadata.json").isFile)
        } finally {
            Files.deleteIfExists(link.toPath())
        }
    }

    @Test fun failedAtomicVocabularyReplacementKeepsOriginalJsonAndOtherBooksWords() = runBlocking {
        val context = context()
        val library = LibraryRepository(context)
        val target = seed(library, "target")
        val other = seed(library, "other")
        seedWords(context, word("target-word", target), word("other-word", other))
        val original = File(context.filesDir, "vocabulary.json").readText()
        var attempted = false
        val vocabulary = VocabularyRepository(context) { temp, destination ->
            attempted = true
            assertEquals(destination.parentFile, temp.parentFile)
            assertEquals(original, destination.readText())
            throw IOException("fixture replacement refused")
        }
        val result = BookDeletionCoordinator(listOf(library, vocabulary)).delete(target)
        assertTrue(attempted)
        assertEquals(setOf("vocabulary"), result.failedStoreIds)
        assertEquals(original, File(context.filesDir, "vocabulary.json").readText())
        assertEquals(1, vocabulary.countForBook(other.id))
        assertTrue(File(other.extractedDir, "one.xhtml").isFile)
    }

    @Test fun preexistingFixedDeletionTempHardLinkCannotOverwriteAnotherFile() = runBlocking {
        val context = context()
        val library = LibraryRepository(context)
        val target = seed(library, "target")
        val other = seed(library, "other")
        seedWords(context, word("target-word", target), word("other-word", other))
        val sentinel = File(context.filesDir, "other/keep.tmp").apply { parentFile.mkdirs(); writeText("keep other file bytes") }
        val fixedTemp = File(context.filesDir, "vocabulary.json.deletion.tmp")
        Files.createLink(fixedTemp.toPath(), sentinel.toPath())
        val vocabulary = VocabularyRepository(context)
        vocabulary.removeByBook(target.id)
        assertEquals("keep other file bytes", sentinel.readText())
        assertTrue(Files.isSameFile(fixedTemp.toPath(), sentinel.toPath()))
        assertEquals(listOf("other-word"), vocabulary.load().map { it.id })
    }

    @Test fun metadataAtomicReplaceFailureThrowsAndKeepsCommittedBookAndOtherData() = runBlocking {
        val context = context()
        val library = LibraryRepository(context)
        val target = seed(library, "target")
        val other = seed(library, "other")
        val metadata = File(target.extractedDir, "metadata.json")
        val original = metadata.readText()
        val originalChapter = File(target.extractedDir, "one.xhtml").readText()
        val originalOther = File(other.extractedDir, "metadata.json").readText()
        val sentinel = File(context.filesDir, "other/keep.tmp").apply { parentFile.mkdirs(); writeText("keep unrelated metadata") }
        val fixedTemp = File(target.extractedDir, "metadata.json.tmp")
        Files.createLink(fixedTemp.toPath(), sentinel.toPath())
        var attempted = false
        val failing = LibraryRepository(context) { temp, destination ->
            attempted = true
            assertEquals(destination.parentFile, temp.parentFile)
            assertFalse(Files.isSameFile(temp.toPath(), fixedTemp.toPath()))
            throw IOException("fixture atomic metadata replacement refused")
        }
        assertThrows(IOException::class.java) {
            runBlocking { failing.saveProgress(target, 0, 9, 0.8f) }
        }
        assertTrue(attempted)
        assertEquals(original, metadata.readText())
        assertEquals(originalChapter, File(target.extractedDir, "one.xhtml").readText())
        assertEquals(originalOther, File(other.extractedDir, "metadata.json").readText())
        assertEquals("keep unrelated metadata", sentinel.readText())
        assertTrue(Files.isSameFile(fixedTemp.toPath(), sentinel.toPath()))
    }
}
