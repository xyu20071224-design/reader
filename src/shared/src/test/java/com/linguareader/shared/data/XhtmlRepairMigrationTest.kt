package com.linguareader.shared.data

import com.linguareader.shared.app.AppContext
import com.linguareader.shared.app.PreferencesStore
import com.linguareader.shared.importer.BookImporter
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class XhtmlRepairMigrationTest {
    @get:Rule val tmp = TemporaryFolder()
    private val context = object : AppContext {
        override val filesDir: File get() = tmp.root
        override fun prefs(name: String): PreferencesStore = error("No preferences needed")
    }

    @Test
    fun repairsLegacyXhtmlOnceWithoutTouchingProgressMetadataOrSource() = runBlocking {
        val library = LibraryRepository(context)
        val source = tmp.newFile("book.txt").apply { writeText("Chapter 1\nRead this sentence.") }
        val book = library.registerImportedBook(BookImporter(library.booksDir).import(source, source.name))
        library.saveProgress(book, 0, 2, 0.6f, 3, 4)
        library.saveListeningProgress(book, 0, 5)
        library.saveTranslation(book, "translation", "译本", 123)

        val bookDir = File(library.booksDir, book.id)
        val metadataFile = File(bookDir, "metadata.json")
        val metadataBefore = metadataFile.readBytes()
        val chapterFile = File(book.extractedDir, book.chapters.first().relativePath)
        val cleanHtml = chapterFile.readText()
        assertFalse(cleanHtml.any { it < ' ' && it != '\t' && it != '\n' && it != '\r' })
        chapterFile.writeText(
            cleanHtml.replace("Read", "Read\u0001\u0002").replace("<p>", "<p>\u0000")
        )
        val dirtyHtml = chapterFile.readText()
        assertTrue('\u0001' in dirtyHtml)
        val sidecar = File(bookDir, "sentence-lines.json").apply { writeText("{\"line\":\"\u0001 keep\"}") }
        val retainedSource = File(bookDir, "source.pdf").apply { writeBytes(byteArrayOf(0x25, 0x50, 0x44, 0x46, 0x01, 0x02)) }
        val sourceBytes = retainedSource.readBytes()
        // 同名目录与非法 UTF-8 文件不应阻断迁移
        assertTrue(File(book.extractedDir, "trap.xhtml").mkdirs())
        val garbage = File(book.extractedDir, "garbage.html").apply {
            writeBytes(byteArrayOf(0x41, 0xFF.toByte(), 0xFE.toByte(), 0x42))
        }
        val garbageBytes = garbage.readBytes()

        val loaded = LibraryRepository(context).loadBooks().single { it.id == book.id }

        assertEquals(cleanHtml, chapterFile.readText())
        assertTrue(chapterFile.readText().contains("Read this sentence."))
        assertTrue(metadataFile.readBytes().contentEquals(metadataBefore), "metadata.json 不应被改写")
        assertEquals(0, loaded.chapterIndex)
        assertEquals(2, loaded.pageIndex)
        assertEquals(0.6f, loaded.progress)
        assertEquals(3, loaded.locusBlockIndex)
        assertEquals(4, loaded.locusCharOffset)
        assertEquals(0, loaded.ttsChapterIndex)
        assertEquals(5, loaded.ttsSentenceIndex)
        assertEquals("translation", loaded.translationBookId)
        assertEquals("译本", loaded.translationTitle)
        assertEquals(123, loaded.translationAlignedAt)
        assertEquals("{\"line\":\"\u0001 keep\"}", sidecar.readText(), "非章节文件不应被改动")
        assertTrue(retainedSource.readBytes().contentEquals(sourceBytes), "留存源文件不应被改动")
        assertTrue(garbage.readBytes().contentEquals(garbageBytes))
        assertTrue(File(book.extractedDir, "trap.xhtml").isDirectory)
        val marker = File(context.filesDir.canonicalFile, ".xhtml-xml-repair-v1")
        assertTrue(marker.isFile, "一次性修复标记应写入数据目录")

        // 只跑一次：标记存在后即使旧文件仍有非法字符也不再扫描
        chapterFile.writeText("<html\u0003/>")
        LibraryRepository(context).loadBooks().single { it.id == book.id }
        assertEquals("<html\u0003/>", chapterFile.readText())
    }
}
