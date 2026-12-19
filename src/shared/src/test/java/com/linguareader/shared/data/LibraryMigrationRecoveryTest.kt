package com.linguareader.shared.data

import com.linguareader.shared.app.AppContext
import com.linguareader.shared.app.PreferencesStore
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LibraryMigrationRecoveryTest {
    @get:Rule val temporary = TemporaryFolder()
    private val context = object : AppContext {
        override val filesDir: File get() = temporary.root
        override fun prefs(name: String): PreferencesStore = error("No preferences required")
    }
    private val legacy get() = File(context.filesDir, "library.json")
    private fun book(id: String): Book {
        val dir = File(context.filesDir, "books/$id").apply { mkdirs() }
        File(dir, "one.xhtml").writeText("<p>Hello</p>")
        return Book(id, id, "", dir.absolutePath, null, listOf(Chapter("One", "one.xhtml")), 1)
    }

    @Test fun trailingDocumentCannotBeDiscardedAsAnEmptyLegacyShelf() = runBlocking {
        val original = "[]\r\n" + JSONArray().put(book("second").toJson())
        legacy.writeText(original)
        assertTrue(LibraryRepository(context).loadBooks().isEmpty())
        assertTrue(legacy.isFile, "The second document is still recoverable")
        assertEquals(original, legacy.readText())
    }

    @Test fun trailingWhitespaceStillAllowsMigration() = runBlocking {
        val expected = book("valid")
        legacy.writeText(JSONArray().put(expected.toJson()).toString() + "\r\n\t ")
        assertEquals(listOf(expected), LibraryRepository(context).loadBooks())
        assertFalse(legacy.exists())
    }

    @Test fun metadataForAnotherBookCannotAcknowledgeAMigrationOrReceiveProgress() = runBlocking {
        val target = book("a")
        val other = book("b")
        val wrong = File(target.extractedDir, "metadata.json").apply { writeText(other.toJson().toString()) }
        legacy.writeText(JSONArray().put(target.toJson()).toString())
        val repository = LibraryRepository(context)
        assertTrue(repository.loadBooks().isEmpty())
        assertTrue(legacy.isFile, "target still needs migration")
        assertTrue(runCatching { repository.saveProgress(target, 0, 2, .5f, 1, 0) }.isFailure)
        assertFalse(File(other.extractedDir, "metadata.json").exists())
        assertTrue(wrong.renameTo(File(wrong.parentFile, "misplaced.json")))
        assertEquals(listOf(target), repository.loadBooks())
    }

    @Test fun malformedUtf8DoesNotPublishDamagedLegacyText() = runBlocking {
        val json = JSONArray().put(book("a").copy(title = "Reading").toJson()).toString()
        val bytes = json.toByteArray().apply { this[json.indexOf("Reading")] = 0xff.toByte() }
        legacy.writeBytes(bytes)
        assertTrue(LibraryRepository(context).loadBooks().isEmpty())
        assertTrue(legacy.readBytes().contentEquals(bytes))
    }

    @Test fun partialIoFailureRetainsUnwrittenBookAndRetriesWithoutRollingBackProgress() = runBlocking {
        val a = book("a")
        val b = book("b").copy(pageIndex = 8)
        legacy.writeText(JSONArray().put(a.toJson()).put(b.toJson()).toString())
        val first = LibraryRepository(context) { temp, target ->
            if (target.parentFile.name == b.id) throw IOException("fixture out of space")
            replaceFileAtomically(temp, target)
        }
        assertEquals(listOf(a), first.loadBooks())
        assertTrue(legacy.isFile, "unwritten book needs a retry")
        val retry = JSONArray(legacy.readText())
        assertEquals(1, retry.length())
        assertEquals("b", retry.getJSONObject(0).getString("id"))
        first.saveProgress(a, 0, 4, .5f, 3, 9)

        val recovered = LibraryRepository(context).loadBooks().associateBy { it.id }
        assertEquals(4, recovered.getValue("a").pageIndex)
        assertEquals(3, recovered.getValue("a").locusBlockIndex)
        assertEquals(b, recovered.getValue("b"))
        assertFalse(legacy.exists())
    }

    @Test fun chapterRepairSkipsInvalidUtf8EvenWhenItAlsoContainsXmlControls() = runBlocking {
        val book = book("damaged")
        val bytes = byteArrayOf(0x41, 0xFF.toByte(), 0x01, 0x42)
        val chapter = File(book.extractedDir, "one.xhtml").apply { writeBytes(bytes) }
        val library = LibraryRepository(context)
        library.registerImportedBook(book)
        assertEquals(book, library.loadBooks().single())
        assertTrue(chapter.readBytes().contentEquals(bytes), "invalid text must not be transcoded")
    }

    @Test fun chapterRepairOnlyChangesTheActiveBooksListedChapters() = runBlocking {
        val book = book("flat")
        val dirty = "<p>A\u0001B</p>"
        val chapter = File(book.extractedDir, "one.xhtml").apply { writeText(dirty) }
        val backup = File(book.extractedDir, "backup/one.html").apply {
            parentFile.mkdirs()
            writeText(dirty)
        }
        val library = LibraryRepository(context)
        library.registerImportedBook(book)
        library.loadBooks()
        assertEquals("<p>AB</p>", chapter.readText())
        assertEquals(dirty, backup.readText(), "unlisted HTML is not an active chapter")
    }

    @Test fun leftoverLegacyFileAfterRestartNeverReplacesExistingMetadata() = runBlocking {
        val original = book("book")
        val current = LibraryRepository(context).registerImportedBook(
            original.copy(pageIndex = 7, progressUpdatedAt = 50, ttsSentenceIndex = 22))
        legacy.writeText(JSONArray().put(original.toJson()).toString())
        assertEquals(current, LibraryRepository(context).loadBooks().single())
        assertFalse(legacy.exists())
    }
}
