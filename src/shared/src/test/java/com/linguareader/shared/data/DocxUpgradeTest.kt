package com.linguareader.shared.data

import com.linguareader.shared.ai.ChapterTextExtractor
import com.linguareader.shared.app.AppContext
import com.linguareader.shared.app.PreferencesStore
import com.linguareader.shared.importer.BookImporter
import com.linguareader.shared.importer.ImportSupport
import com.linguareader.shared.importer.DocxImporter
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertNotEquals

class DocxUpgradeTest {
    @get:Rule val tmp = TemporaryFolder()
    private val context = object : AppContext {
        override val filesDir: File get() = tmp.root
        override fun prefs(name: String): PreferencesStore = error("No preferences required")
    }

    private fun legacy(): Book {
        val source = tmp.newFile()
        ZipOutputStream(source.outputStream()).use { zip ->
            fun part(name: String, value: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(value.toByteArray())
                zip.closeEntry()
            }
            part("[Content_Types].xml", """<Types><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>""")
            part("word/document.xml", """
                <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>
                <w:p><w:r><w:t>Start.</w:t></w:r></w:p>
                <w:p><w:r><w:sym w:font="Symbol" w:char="F022"/><w:t>x</w:t><w:sym w:font="Symbol" w:char="F0AE"/></w:r></w:p>
                <w:p><w:r><w:t>Here </w:t><w:sym w:font="Symbol" w:char="F0D8"/><w:t>P(a) holds.</w:t></w:r></w:p>
                <w:p><w:r><w:t>Next sentence.</w:t></w:r></w:p>
                </w:body></w:document>
            """)
        }
        val id = ImportSupport.sha256(source).take(20)
        val dir = File(tmp.root, "books/$id").apply { mkdirs() }
        source.copyTo(File(dir, "source.docx"))
        File(dir, "old.xhtml").writeText("<body><p>Start.</p><p>Here P(a) holds.</p><p>Next sentence.</p></body>")
        val old = Book(id, "Kept title", "Kept author", dir.absolutePath, null,
            listOf(Chapter("Kept title", "old.xhtml")), 123, progress = .4f, locusBlockIndex = 1,
            locusCharOffset = 6, sourceFormat = "docx", ttsSentenceIndex = 2, listeningPositionRecorded = true)
        File(dir, "metadata.json").writeText(old.toJson().toString())
        return old
    }

    @Test fun upgradesOncePreservingIdentityAndMovingAnchors() = runBlocking {
        val old = legacy()
        val upgraded = LibraryRepository(context).loadBooks().single()
        assertNotEquals(old.chapters, upgraded.chapters)
        assertEquals(old.copy(chapters = upgraded.chapters, locusBlockIndex = 2, locusCharOffset = 7,
            ttsSentenceIndex = 3), upgraded)
        val text = ChapterTextExtractor().extract(upgraded).single().text
        assertTrue("∀x→" in text && "¬P(a)" in text)
        assertEquals(upgraded, LibraryRepository(context).loadBooks().single())
        assertTrue(File(old.extractedDir, "old.xhtml").isFile)
    }

    @Test fun missingOrDifferentSourceDoesNotReplaceBook() = runBlocking {
        val old = legacy()
        val source = File(old.extractedDir, "source.docx")
        source.appendText("mismatch")
        assertEquals(old, LibraryRepository(context).loadBooks().single())
        assertTrue(source.renameTo(File(old.extractedDir, "unavailable")))
        assertEquals(old, LibraryRepository(context).loadBooks().single())
    }

    @Test fun manualReimportMovesPositionWithoutStoredSource() = runBlocking {
        val old = legacy()
        val original = File(tmp.root, "external.docx")
        assertTrue(File(old.extractedDir, "source.docx").renameTo(original))
        val library = LibraryRepository(context)
        val fresh = DocxImporter(library.booksDir).import(original, "Imported")
        val current = library.registerImportedBook(fresh)
        assertEquals(old.title, current.title)
        assertEquals(2, current.locusBlockIndex)
        assertEquals(3, current.ttsSentenceIndex)
        assertTrue(current.addedAt > old.addedAt)
    }

    @Test fun manualReimportRelocatesAcrossEquivalentDirectoryPaths() = runBlocking {
        val old = legacy()
        val alias = File(old.extractedDir, ".")
        val stored = old.copy(extractedDir = alias.absolutePath)
        File(alias, "metadata.json").writeText(stored.toJson().toString())
        val source = File(tmp.root, "external.docx")
        assertTrue(File(alias, "source.docx").renameTo(source))
        val library = LibraryRepository(context)
        val fresh = BookImporter(library.booksDir).import(source, source.name)
        assertNotEquals(stored.extractedDir, fresh.extractedDir)
        assertEquals(alias.canonicalFile, File(fresh.extractedDir).canonicalFile)

        val current = library.registerImportedBook(fresh)
        assertEquals(2, current.locusBlockIndex)
        assertEquals(7, current.locusCharOffset)
        assertEquals(3, current.ttsSentenceIndex)
        assertEquals(fresh.extractedDir, current.extractedDir)
        assertEquals(current, LibraryRepository(context).loadBooks().single())
    }

    @Test fun manualReimportDoesNotRelocateFromAnotherDirectory() = runBlocking {
        val old = legacy()
        val other = tmp.newFolder("other")
        File(old.extractedDir, "old.xhtml").copyTo(File(other, "old.xhtml"))
        val stored = old.copy(extractedDir = other.absolutePath)
        File(old.extractedDir, "metadata.json").writeText(stored.toJson().toString())
        val library = LibraryRepository(context)
        val fresh = DocxImporter(library.booksDir).import(File(old.extractedDir, "source.docx"), "Imported")
        val current = library.registerImportedBook(fresh)
        assertEquals(old.locusBlockIndex, current.locusBlockIndex)
        assertEquals(old.locusCharOffset, current.locusCharOffset)
        assertEquals(old.ttsSentenceIndex, current.ttsSentenceIndex)
        assertEquals(fresh.extractedDir, current.extractedDir)
    }

    @Test fun contextDistinguishesRepeatedBlocksAndUnicodeIndices() {
        val base = legacy()
        File(base.extractedDir, "old.xhtml").writeText("<p>A</p><p>x1</p><p>B</p>")
        File(base.extractedDir, "new.xhtml").writeText("<p>C</p><p>x₁</p><p>D</p><p>A</p><p>x₁</p><p>B</p>")
        val fresh = base.copy(chapters = listOf(Chapter("new", "new.xhtml")))
        assertEquals(4, moveDocxPositions(base.copy(locusCharOffset = 0), fresh).locusBlockIndex)
    }

    @Test fun failedMetadataCommitKeepsReadableBookAndCanRetry() = runBlocking {
        val old = legacy()
        val broken = LibraryRepository(context) { _, _ -> throw java.io.IOException("full") }
        assertEquals(old, broken.loadBooks().single())
        assertTrue(File(old.extractedDir, "old.xhtml").isFile)
        assertNotEquals(old.chapters, LibraryRepository(context).loadBooks().single().chapters)
    }
}
