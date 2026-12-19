package com.linguareader.app.data

import androidx.test.core.app.ApplicationProvider
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PdfImporterTest {
    private val PdfChapter.body get() = pages.joinToString("\n") { it.text }

    @Test
    fun preservesFrontMatterShortTextAndEveryPhysicalPageOnce() {
        val file = createPdf(
            listOf("Hi", "", "One", "End"),
            linkedMapOf("Main" to 2, "Note <A>" to 2)
        )
        try {
            val parsed = extractPdf(file)
            assertEquals(listOf(0, 1, 2, 3), parsed.chapters.flatMap { it.pages }.map { it.index })
            assertEquals("Hi", parsed.chapters.first().pages.first().text.trim())
            val front = org.jsoup.Jsoup.parse(parsed.chapters.first().xhtml("Front matter", "View original"))
            assertEquals("View original", front.selectFirst("p[data-pdf-page=1]")?.text())
            val main = org.jsoup.Jsoup.parse(parsed.chapters.last().xhtml("Main", "View original"))
            assertEquals("Note <A>", main.selectFirst("h2[data-pdf-page=2]")?.text())
            assertEquals("End", main.selectFirst("p[data-pdf-page=3]")?.text())
        } finally {
            file.delete()
        }
    }

    @Before
    fun initPdfBoxResources() {
        PDFBoxResourceLoader.init(ApplicationProvider.getApplicationContext())
    }

    @Test
    fun extractsTextAndSplitsByBookmarks() {
        val file = createPdf(
            pages = listOf(
                "Chapter One\nFirst page body.\nHello world.",
                "Second page body.",
                "Chapter Two\nFinal page body."
            ),
            bookmarks = mapOf("Chapter One" to 0, "Chapter Two" to 2),
            title = "Sample PDF",
            author = "Ada Reader"
        )

        val parsed = extractPdf(file)

        assertEquals("Sample PDF", parsed.title)
        assertEquals("Ada Reader", parsed.author)
        assertEquals(2, parsed.chapters.size)
        assertEquals("Chapter One", parsed.chapters[0].title)
        assertTrue(parsed.chapters[0].body.contains("First page body."))
        assertTrue(parsed.chapters[0].body.contains("Second page body."))
        assertTrue(!parsed.chapters[0].body.contains("Final page body."))
        assertEquals("Chapter Two", parsed.chapters[1].title)
        assertTrue(parsed.chapters[1].body.contains("Final page body."))
        file.delete()
    }

    @Test
    fun splitsByTitleLinesWhenNoBookmarks() {
        val file = createPdf(
            pages = listOf(
                "Chapter 1: The Start\nHello there.",
                "More text on page two.",
                "Chapter 2: The End\nGoodbye."
            )
        )

        val parsed = extractPdf(file)

        assertEquals(2, parsed.chapters.size)
        assertEquals("Chapter 1: The Start", parsed.chapters[0].title)
        assertTrue(parsed.chapters[0].body.contains("Hello there."))
        assertTrue(!parsed.chapters[0].body.contains("Goodbye."))
        assertEquals("Chapter 2: The End", parsed.chapters[1].title)
        assertTrue(parsed.chapters[1].body.contains("Goodbye."))
        file.delete()
    }

    @Test
    fun chunksPagesWhenNoTitlesAreFound() {
        val file = createPdf(
            pages = (1..12).map { "Some content on page $it." }
        )

        val parsed = extractPdf(file)

        assertEquals(2, parsed.chapters.size)
        assertEquals("第 1 部分", parsed.chapters[0].title)
        assertTrue(parsed.chapters[0].body.contains("Some content on page 1."))
        assertEquals("第 2 部分", parsed.chapters[1].title)
        assertTrue(parsed.chapters[1].body.contains("Some content on page 11."))
        file.delete()
    }

    @Test
    fun rejectsPdfWithoutTextLayer() {
        val file = createPdf(pages = listOf("", ""))

        val error = assertFailsWith<IllegalArgumentException> { extractPdf(file) }
        assertTrue(error.message.orEmpty().contains("文字层"))
        file.delete()
    }

    @Test
    fun detectsCommonPdfChapterTitleLines() {
        assertEquals(
            "Chapter 12: The End",
            detectPdfChapterTitle("Chapter 12: The End\nBody text follows.")
        )
        assertEquals("Part II", detectPdfChapterTitle("Part II\nMore text."))
        assertEquals("第一章 开始", detectPdfChapterTitle("第一章 开始\n正文内容。"))
        assertNull(detectPdfChapterTitle("A long ordinary paragraph that keeps going."))
    }

    @Test
    fun pageStartMarkerSplitsPagesInSinglePass() {
        val file = createPdf(pages = listOf("Page one.", "Page two."))

        PDDocument.load(file).use { document ->
            val stripper = PDFTextStripper()
            stripper.sortByPosition = true
            stripper.pageStart = "\u0000PAGE\u0000"
            val text = stripper.getText(document)
            val parts = text.split("\u0000PAGE\u0000").filter { it.isNotBlank() }
            assertEquals(2, parts.size)
            assertTrue(parts[0].contains("Page one."))
            assertTrue(parts[1].contains("Page two."))
        }
        file.delete()
    }

    @Test fun samePdfReimportKeepsBothPositionsAndTranslation() = kotlinx.coroutines.runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val source = createPdf(listOf("First page with enough text.", "Second page also has enough text."),
            linkedMapOf("One" to 0, "Two" to 1))
        try {
            val library = LibraryRepository(context)
            val uri = android.net.Uri.fromFile(source)
            val first = library.importBook(uri)
            library.saveProgress(first, 1, 2, .5f, 3, 4)
            library.saveListeningProgress(first, 1, 5)
            library.saveTranslation(first, "translation", "译本", 123)
            val saved = library.loadBooks().single { it.id == first.id }
            val reopened = library.importBook(uri)
            assertTrue(reopened.addedAt > saved.addedAt)
            assertEquals(saved.copy(addedAt = reopened.addedAt), reopened)
            assertEquals(source.length(), com.linguareader.shared.sync.BookSourceFile.locate(reopened)?.length())
        } finally {
            source.delete()
        }
        Unit
    }

    private fun parseStrictXhtml(html: String) =
        javax.xml.parsers.DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(org.xml.sax.InputSource(java.io.StringReader(html)))

    private fun assertValidXmlChars(text: String) {
        var index = 0
        while (index < text.length) {
            val codePoint = text.codePointAt(index)
            val valid = codePoint == 0x9 || codePoint == 0xA || codePoint == 0xD ||
                codePoint in 0x20..0xD7FF || codePoint in 0xE000..0xFFFD || codePoint in 0x10000..0x10FFFF
            assertTrue(valid, "非法 XML 码点 U+%04X 出现在位置 %d".format(codePoint, index))
            index += Character.charCount(codePoint)
        }
    }

    @Test
    fun pdfChapterXhtmlDropsIllegalCharsAndNormalizesLineEndings() {
        val chapter = PdfChapter(
            title = "Bad\u0001Title",
            pages = listOf(
                PdfSourcePage(
                    index = 0,
                    text = "value of \u0001 is 3\r\nsecond line\rthird\u0002",
                    headings = listOf("Sub\u0002heading")
                )
            )
        )

        val html = chapter.xhtml("Front\u0001 matter", "View\u0002 original")

        assertValidXmlChars(html)
        assertTrue('\u0001' !in html && '\u0002' !in html && '\r' !in html)
        val document = parseStrictXhtml(html)
        val ns = "http://www.w3.org/1999/xhtml"
        assertEquals("Front matter", document.getElementsByTagNameNS(ns, "h1").item(0).textContent)
        assertEquals("Subheading", document.getElementsByTagNameNS(ns, "h2").item(0).textContent)
        assertEquals("value of  is 3 second line third", document.getElementsByTagNameNS(ns, "p").item(0).textContent)
    }

    @Test
    fun runningHeadersAndCrossLineNumberedTitlesSplitPdfHeuristically() {
        val file = createPdf(
            pages = listOf(
                "CONTENTS\nMap x\nvii",
                "CONTENTS\nIntroduction xi\nviii",
                "CONTENTS\nChapter listing\nix",
                "INTRODUCTION\nIntro line one.",
                "INTRODUCTION\nIntro line two.",
                "INTRODUCTION\nIntro line three.",
                "1\nSixteenth-Century Philosophy\nHumanism and Reform\nBody one.",
                "S IXTEENTH-CENTURY PHILOSOPHY\nBody two.\n2",
                "S IXTEENTH-CENTURY PHILOSOPHY\nBody three.\n3",
                "S IXTEENTH-CENTURY PHILOSOPHY\nBody four.\n4",
                "content. It is like the way in which distant objects appear round, because we\nBody five.",
                "2\nDescartes to Berkeley\nBody six."
            )
        )
        try {
            val parsed = extractPdf(file)

            assertEquals(
                (0..11).toList(),
                parsed.chapters.flatMap { it.pages }.map { it.index },
                "所有物理页应保持原顺序归属章节"
            )
            assertEquals(
                listOf("", "1. Sixteenth-Century Philosophy", "2. Descartes to Berkeley"),
                parsed.chapters.map { it.title }
            )
            val front = parsed.chapters[0]
            assertEquals((0..5).toList(), front.pages.map { it.index })
            assertTrue(front.pages.none { it.text.contains("CONTENTS") || it.text.contains("INTRODUCTION") })
            assertTrue(front.pages.none { it.text.trim() == "vii" || it.text.trim() == "viii" || it.text.trim() == "ix" })
            assertTrue(front.pages.last().text.contains("Intro line three."))

            val first = parsed.chapters[1]
            assertEquals((6..10).toList(), first.pages.map { it.index })
            val opening = first.pages[0].text
            assertFalse(opening.contains("Sixteenth-Century Philosophy"), "标题行应从正文剔除：$opening")
            assertFalse(opening.lineSequence().any { it.trim() == "1" }, "章号行应从正文剔除：$opening")
            assertTrue(opening.contains("Humanism and Reform"))
            assertTrue(opening.contains("Body one."))
            listOf(1, 2, 3).forEach { offset ->
                val text = first.pages[offset].text
                assertFalse(text.contains("S IXTEENTH-CENTURY PHILOSOPHY"), "重复页眉应从正文剔除：$text")
                assertFalse(text.lineSequence().any { it.trim().toIntOrNull() != null }, "页码应从正文剔除：$text")
            }
            assertTrue(first.pages[3].text.contains("Body four."))
            assertTrue(first.pages[4].text.contains("content. It is like the way in which distant objects appear round, because we"))
            assertTrue(first.pages[4].text.contains("Body five."))

            val second = parsed.chapters[2]
            assertEquals(listOf(11), second.pages.map { it.index })
            assertFalse(second.pages.single().text.contains("Descartes to Berkeley"))
            assertFalse(second.pages.single().text.lineSequence().any { it.trim() == "2" })
            assertTrue(second.pages.single().text.contains("Body six."))
        } finally {
            file.delete()
        }
    }

    @Test
    fun tightenedTitlePatternsIgnoreProseAndAcceptNumberedPageStarts() {
        assertEquals("CONTENTS", detectPdfChapterTitle("CONTENTS\nMap of the book"))
        assertEquals("TABLE OF CONTENTS", detectPdfChapterTitle("TABLE OF CONTENTS\nMap of the book"))
        assertNull(detectPdfChapterTitle("content. It is like the way in which distant objects appear round, because we\nAnd more text."))
        assertNull(detectPdfChapterTitle("Part of the reason is that the text keeps going."))
        assertNull(detectPdfChapterTitle("Book the flight before it sells out."))
        assertNull(detectPdfChapterTitle("Introduction to the problem was easy for them."))
        assertEquals("Part II", detectPdfChapterTitle("Part II\nMore text."))
        assertEquals("1. Sixteenth-Century Philosophy", detectPdfChapterTitle("1\nSixteenth-Century Philosophy\nHumanism and Reform"))
        assertEquals("10. God", detectPdfChapterTitle("10\nGod\nTheologians and philosophers."))
        assertNull(detectPdfChapterTitle("1\nThis sentence ends like ordinary prose."))
        assertNull(detectPdfChapterTitle("Some body line.\n2\nAnother line."))
        assertNull(detectPdfChapterTitle("1\nlowercase heading"))
    }

    @Test
    fun autoFileNameMetadataTitleFallsBackToImportFileName() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val file = createPdf(pages = listOf("Body text on the only page."), title = "0198752776.pdf")
        val booksDir = File(context.cacheDir, "pdf-title-fallback-${System.nanoTime()}").apply { mkdirs() }
        try {
            val book = PdfImporter(context, booksDir).importFile(file, "kenny 2006")
            assertEquals("kenny 2006", book.title)
        } finally {
            file.delete()
            booksDir.deleteRecursively()
        }
    }

    @Test
    fun keepsNormalMetadataTitleInsteadOfImportFileName() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val file = createPdf(pages = listOf("Body text on the only page."), title = "Sample PDF")
        val booksDir = File(context.cacheDir, "pdf-title-normal-${System.nanoTime()}").apply { mkdirs() }
        try {
            val book = PdfImporter(context, booksDir).importFile(file, "kenny 2006")
            assertEquals("Sample PDF", book.title)
        } finally {
            file.delete()
            booksDir.deleteRecursively()
        }
    }

    private fun createPdf(
        pages: List<String>,
        bookmarks: Map<String, Int> = emptyMap(),
        title: String? = null,
        author: String? = null
    ): File {
        val file = File.createTempFile("pdf-test", ".pdf")
        PDDocument().use { document ->
            if (title != null || author != null) {
                val info = document.documentInformation
                info.title = title
                info.author = author
            }
            val pageRefs = pages.map { text ->
                val page = PDPage(PDRectangle.A4)
                document.addPage(page)
                if (text.isNotBlank()) {
                    PDPageContentStream(document, page).use { stream ->
                        stream.beginText()
                        stream.setFont(PDType1Font.HELVETICA, 12f)
                        stream.newLineAtOffset(72f, 720f)
                        text.lineSequence().forEach { line ->
                            stream.showText(line)
                            stream.newLineAtOffset(0f, -18f)
                        }
                        stream.endText()
                    }
                }
                page
            }
            if (bookmarks.isNotEmpty()) {
                val outline = PDDocumentOutline()
                document.documentCatalog.documentOutline = outline
                bookmarks.forEach { (bookmarkTitle, pageNumber) ->
                    val item = PDOutlineItem()
                    item.title = bookmarkTitle
                    item.setDestination(pageRefs[pageNumber])
                    outline.addLast(item)
                }
            }
            document.save(file)
        }
        return file
    }
}
