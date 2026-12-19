package com.linguareader.desktop

import com.linguareader.shared.data.LibraryRepository
import com.linguareader.shared.sync.BookSourceFile
import kotlinx.coroutines.runBlocking
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import java.io.IOException
import kotlin.test.assertFailsWith

class DesktopPdfImportTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun imageOnlyPdfKeepsPhysicalPagesAndPositionAcrossReimportAndRestart() = runBlocking {
        val home = temporary.newFolder("home")
        val source = File(temporary.root, "Original pages.PDF")
        PDDocument().use { document ->
            document.addPage(PDPage(PDRectangle(150f, 100f)))
            val second = PDPage(PDRectangle(150f, 100f)).apply { rotation = 90 }
            document.addPage(second)
            val scan = BufferedImage(150, 100, BufferedImage.TYPE_INT_RGB)
            val graphics = scan.createGraphics()
            try {
                graphics.color = Color.RED
                graphics.fillRect(0, 0, scan.width, scan.height)
            } finally {
                graphics.dispose()
            }
            PDPageContentStream(document, second).use { content ->
                content.drawImage(LosslessFactory.createFromImage(document, scan), 0f, 0f)
            }
            document.save(source)
        }

        val library = LibraryRepository(DesktopAppContext(home))
        val imported = library.registerImportedBook(importDesktopBook(library.booksDir, source))
        assertEquals("Original pages", imported.title)
        assertEquals(2, imported.chapters.size)
        assertTrue(File(imported.extractedDir, imported.chapters[1].relativePath).readText().contains("data-pdf-page=\"1\""))
        library.saveProgress(imported, 1, 0, 1f)
        library.registerImportedBook(importDesktopBook(library.booksDir, source))
        assertTrue(source.delete())

        val reopened = LibraryRepository(DesktopAppContext(home)).loadBooks().single()
        assertEquals(imported.id, reopened.id)
        assertEquals(1, reopened.chapterIndex)
        val retained = checkNotNull(BookSourceFile.locate(reopened))
        val last = renderDesktopPdfPage(retained, reopened.chapterIndex)
        val first = renderDesktopPdfPage(retained, 0)
        assertEquals(2, last.count)
        assertEquals(1, last.index)
        assertTrue(last.image.height > last.image.width)
        assertEquals(Color.RED.rgb, last.image.getRGB(10, 10))
        assertEquals(Color.WHITE.rgb, first.image.getRGB(10, 10))
    }

    @Test fun autoFileNameMetadataTitleFallsBackToSourceFileName() = runBlocking {
        val library = LibraryRepository(DesktopAppContext(temporary.newFolder("home")))
        val source = File(temporary.root, "kenny 2006.pdf")
        PDDocument().use { document ->
            document.documentInformation.title = "0198752776.pdf"
            document.addPage(PDPage(PDRectangle(150f, 100f)))
            PDPageContentStream(document, document.getPage(0)).use { content ->
                content.beginText()
                content.setFont(org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName.HELVETICA.let {
                    org.apache.pdfbox.pdmodel.font.PDType1Font(it)
                }, 12f)
                content.newLineAtOffset(20f, 50f)
                content.showText("Body text on the only page.")
                content.endText()
            }
            document.save(source)
        }
        val imported = library.registerImportedBook(importDesktopBook(library.booksDir, source))
        assertEquals("kenny 2006", imported.title)
    }

    @Test fun malformedPdfDoesNotPublishABookOrLeaveStagedSource() = runBlocking {
        val library = LibraryRepository(DesktopAppContext(temporary.newFolder("home")))
        val source = File(temporary.root, "bad.pdf").apply { writeText("This is not a PDF.") }
        assertFailsWith<IOException> { importDesktopBook(library.booksDir, source) }
        assertTrue(library.loadBooks().isEmpty())
        assertTrue(library.booksDir.listFiles().orEmpty().isEmpty())
    }
}
