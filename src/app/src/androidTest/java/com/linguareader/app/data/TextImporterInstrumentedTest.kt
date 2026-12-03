package com.linguareader.app.data

import android.net.Uri
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.linguareader.shared.sync.BookSourceFile
import kotlinx.coroutines.runBlocking
import org.jsoup.Jsoup
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class TextImporterInstrumentedTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var root: File

    @Before
    fun setUp() {
        root = File(context.cacheDir, "txt-import-test-${System.nanoTime()}").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun utf16CloudReimportKeepsReaderStateAndLineBreaks() = runBlocking {
        val isolated = object : ContextWrapper(context) {
            override fun getFilesDir() = File(root, "files").apply { mkdirs() }
            override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
        }
        val txt = File(root, "Steps.txt")
        txt.writeText("Chapter 1\n1. Open the file\n2. Close the file\n\nChapter 2\nBlue water\nStill sky", Charsets.UTF_16)
        val library = LibraryRepository(isolated)
        val first = library.importBook(Uri.fromFile(txt))
        assertEquals(File(isolated.filesDir, "books/${first.id}").canonicalFile, File(first.extractedDir).canonicalFile)
        assertEquals(2, first.chapters.size)
        val page = Jsoup.parse(File(first.extractedDir, first.chapters.last().relativePath), "UTF-8")
        assertEquals(1, page.select("p br").size)
        library.saveProgress(first, 1, 2, .5f, 2, 4)
        library.saveListeningProgress(first, 1, 5)
        library.saveTranslation(first, "translation", "译本", 123)
        val saved = library.loadBooks().single()
        val blob = BookSourceFile.locate(saved)!!.copyTo(File(root, "download"))
        val result = library.importDownloadedFile(blob, "Downloaded book")
        assertTrue(result.addedAt > saved.addedAt)
        assertEquals(saved.copy(addedAt = result.addedAt), LibraryRepository(isolated).loadBooks().single())
        assertTrue(BookSourceFile.locate(result)!!.readBytes().contentEquals(txt.readBytes()))
    }

    @Test
    fun importsTxtWithChaptersIntoBookModel() {
        val txt = File(root, "My Story.txt")
        txt.writeText("Chapter 1: Beginning\nHello reader.\n\nChapter 2: End\nGoodbye.\n", Charsets.UTF_8)

        val book = TextImporter(context, File(root, "library")).import(Uri.fromFile(txt))

        assertEquals("My Story", book.title)
        assertEquals("txt", book.sourceFormat)
        assertEquals(2, book.chapters.size)
        assertTrue(book.chapters[0].title.startsWith("Chapter 1"))

        val first = File(book.extractedDir, book.chapters[0].relativePath)
        assertTrue(first.readText().contains("Hello reader"))
    }
}
