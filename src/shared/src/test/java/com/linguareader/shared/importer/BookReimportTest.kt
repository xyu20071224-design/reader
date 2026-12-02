package com.linguareader.shared.importer

import com.linguareader.shared.app.AppContext
import com.linguareader.shared.app.PreferencesStore
import com.linguareader.shared.data.Book
import com.linguareader.shared.data.Chapter
import com.linguareader.shared.data.LibraryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class BookReimportTest {
    @get:Rule val tmp = TemporaryFolder()
    private val context = object : AppContext {
        override val filesDir: File get() = tmp.root
        override fun prefs(name: String): PreferencesStore = error("No preferences needed")
    }

    private fun archive(name: String, vararg parts: Pair<String, String>): File =
        tmp.newFile(name).also { source ->
            ZipOutputStream(source.outputStream()).use { zip ->
                for ((path, text) in parts) {
                    zip.putNextEntry(ZipEntry(path))
                    zip.write(text.toByteArray())
                    zip.closeEntry()
                }
            }
        }

    @Test fun reimportKeepsStateAndRebuildsDamagedChapters() = runBlocking {
        val sources = listOf(
            tmp.newFile("book.txt").apply { writeText("Chapter 1\nRead this sentence.") },
            tmp.newFile("book.fb2").apply { writeText("<FictionBook><body><section><p>Read this sentence.</p></section></body></FictionBook>") },
            archive("book.epub",
                "META-INF/container.xml" to "<container><rootfiles><rootfile full-path='book.opf'/></rootfiles></container>",
                "book.opf" to "<package><manifest><item id='c' href='text.xhtml' media-type='application/xhtml+xml'/></manifest><spine><itemref idref='c'/></spine></package>",
                "text.xhtml" to "<html><body><p>Read this sentence.</p></body></html>"),
            archive("book.docx",
                "[Content_Types].xml" to "<Types><Override PartName='/word/document.xml' ContentType='application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml'/></Types>",
                "word/document.xml" to "<w:document xmlns:w='http://schemas.openxmlformats.org/wordprocessingml/2006/main'><w:body><w:p><w:r><w:t>Read this sentence.</w:t></w:r></w:p></w:body></w:document>")
        )
        val library = LibraryRepository(context)
        val importer = BookImporter(library.booksDir)
        for (source in sources) {
            val original = library.registerImportedBook(importer.import(source, source.name))
            library.saveProgress(original, 0, 2, 0.6f, 3, 4)
            library.saveListeningProgress(original, 0, 5)
            library.saveTranslation(original, "translation", "译本", 123)
            val saved = library.loadBooks().single { it.id == original.id }
            val entry = File(saved.extractedDir, saved.chapters.first().relativePath)
            val expected = entry.readText()
            entry.writeText(expected.replace("Read", "Lost"))
            val result = library.registerImportedBook(importer.import(source, source.name))
            val reopened = LibraryRepository(context).loadBooks().single { it.id == saved.id }
            assertEquals(result, reopened)
            assertEquals(expected, File(reopened.extractedDir, reopened.chapters.first().relativePath).readText())
            assertTrue(reopened.addedAt > saved.addedAt, source.extension)
            assertEquals(saved.copy(chapters = reopened.chapters, addedAt = reopened.addedAt), reopened, source.extension)
            assertFailsWith<IOException> { library.assertSameGeneration(saved) }
        }
    }

    @Test fun failedPublicationAndFailedRegistrationKeepOldBookReadable() = runBlocking {
        val library = LibraryRepository(context)
        val id = "1".repeat(20)
        fun publish(text: String) = publishGeneratedBook(library.booksDir, id, "txt") { stage ->
            File(stage, "page.xhtml").writeText(text)
            Book(id, "Book", "Author", stage.absolutePath, null, listOf(Chapter("One", "page.xhtml")), 100, sourceFormat = "txt")
        }
        val old = library.registerImportedBook(publish("old"))
        val oldPage = File(old.extractedDir, old.chapters.first().relativePath)
        assertFailsWith<IOException> {
            publishGeneratedBook(library.booksDir, id, "txt") { stage ->
                File(stage, "page.xhtml").writeText("partial")
                throw IOException("disk full")
            }
        }
        val complete = publish("updated")
        val blocked = LibraryRepository(context) { _, _ -> throw IOException("metadata write failed") }
        assertFailsWith<IOException> { blocked.registerImportedBook(complete) }
        assertEquals(old, library.loadBooks().single())
        assertEquals("old", oldPage.readText())
        val retry = library.registerImportedBook(publish("updated"))
        assertEquals(complete.chapters, retry.chapters)
        assertEquals("updated", File(retry.extractedDir, retry.chapters.first().relativePath).readText())
        assertFailsWith<IOException> { library.registerImportedBook(old) }
        assertEquals(retry, library.loadBooks().single())
    }

    @Test fun legacyEpubRetiresDuplicateAssetsAfterRegistrationAndPreservesSourceAndSidecars() = runBlocking {
        val container = "<container><rootfiles><rootfile full-path='a.opf'/></rootfiles></container>"
        val sidecar = "META-INF/linguareader-sentence-lines.json"
        val source = archive("old.epub",
            "META-INF/container.xml" to container, sidecar to """{"old":["line"]}""",
            "a.opf" to "<package><manifest><item id='c' href='one.xhtml' media-type='application/xhtml+xml'/></manifest><spine><itemref idref='c'/></spine></package>",
            "one.xhtml" to "<html><body><p>Legacy</p><img src='images/diagram.png'/></body></html>",
            "images/diagram.png" to "encoded image bytes")
        val library = LibraryRepository(context)
        val id = ImportSupport.sha256(source).take(20)
        val oldRoot = File(library.booksDir, id).apply { mkdirs() }
        File(oldRoot, "META-INF").mkdirs()
        File(oldRoot, "META-INF/container.xml").writeText(container)
        File(oldRoot, "images").mkdirs()
        val duplicate = File(oldRoot, "images/diagram.png").apply { writeText("encoded image bytes") }
        val userFile = File(oldRoot, "images/extra.txt").apply { writeText("reader owned") }
        val retained = source.copyTo(File(oldRoot, "source.epub"))
        File(oldRoot, "one.xhtml").writeText("<html><body>old</body></html>")
        val old = Book(id, "Legacy title", "", oldRoot.absolutePath, null, listOf(Chapter("One", "one.xhtml")), 1)
        library.registerImportedBook(old)
        val prepared = EpubImporter(library.booksDir).import(source)
        assertTrue(duplicate.isFile)
        val result = library.registerImportedBook(prepared)
        assertTrue(!duplicate.exists())
        assertEquals("Legacy title", result.title)
        assertEquals("encoded image bytes", File(result.packageDirectory(), "images/diagram.png").readText())
        assertEquals("""{"old":["line"]}""", File(result.packageDirectory(), sidecar).readText())
        assertTrue(source.readBytes().contentEquals(retained.readBytes()))
        assertEquals("reader owned", userFile.readText())
    }

    @Test fun concurrentReimportsShareOneCompleteBodyAndKeepProgress() = runBlocking {
        val library = LibraryRepository(context)
        val source = tmp.newFile("two.txt").apply { writeText("Chapter 1\nA first line.\nChapter 2\nA second line.") }
        val importer = BookImporter(library.booksDir)
        val first = library.registerImportedBook(importer.import(source, source.name))
        library.saveProgress(first, 1, 4, .75f, 2, 8)
        val results = (1..3).map {
            async(Dispatchers.IO) { library.registerImportedBook(importer.import(source, source.name)) }
        }.awaitAll()
        assertEquals(3, results.map { it.addedAt }.distinct().size)
        assertTrue(results.all { it.chapters == first.chapters && it.chapterIndex == 1 && it.pageIndex == 4 })
        assertEquals(results.maxBy { it.addedAt }, library.loadBooks().single())
    }
}
