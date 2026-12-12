package com.linguareader.desktop

import com.linguareader.shared.data.DictionaryRepository
import com.linguareader.shared.sync.BookSourceFile
import com.linguareader.shared.data.SavedWord
import com.linguareader.shared.data.ContextualDictionaryEntry
import com.linguareader.shared.data.LibraryRepository
import com.linguareader.shared.data.PartOfSpeech
import com.linguareader.shared.data.ReviewPace
import com.linguareader.shared.data.VocabularyRepository
import com.linguareader.shared.sync.ConflictResolver
import com.linguareader.shared.sync.SyncPayloadCodec
import kotlinx.coroutines.runBlocking
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.encryption.AccessPermission
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.Color
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopPdfTextTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun selectsTheCorrectRepeatedWordAcrossColumnsAndPhysicalPages() {
        val source = pdf("columns.pdf") { document ->
            document.textPage { line(35f, 220f, "The first anchor has context.") }
            document.textPage {
                line(35f, 220f, "The left anchor continues")
                line(35f, 203f, "onto a second line.")
                line(200f, 220f, "The right anchor is here.")
                line(200f, 203f, "Another sentence follows.")
            }
        }
        val first = renderDesktopPdfPage(source, 0)
        val second = renderDesktopPdfPage(source, 1)
        val left = checkNotNull(second.text.at(0.265f, 0.258f))
        val right = checkNotNull(second.text.at(0.768f, 0.258f))
        assertEquals("anchor", left.request.word)
        assertEquals("anchor", right.request.word)
        assertEquals("The left anchor continues onto a second line.", left.request.sentence)
        assertEquals("The right anchor is here.", right.request.sentence)
        assertEquals("The right ".length, right.request.sentenceOffset)
        val locator = right.location(second.index)
        assertEquals(right, second.text.resolve(locator))
        assertNull(first.text.resolve(locator))
        assertNotEquals(left.location(second.index), locator)
        val saved = SavedWord(
            id = "anchor", headword = "anchor", phonetic = "", meaning = "", sentence = right.request.sentence,
            bookId = "pdf", bookTitle = "Columns", chapterTitle = "2", addedAt = 1, pdfLocation = locator
        )
        assertEquals(saved, SyncPayloadCodec.savedWordFrom(SyncPayloadCodec.savedWordRecord(saved)))
        assertNull(SavedWord.fromJson(saved.toJson().apply { remove("pdfLocation") }).pdfLocation)
    }

    @Test fun selectorTracksRasterInkOnCropAndEveryPageRotation() {
        val source = pdf("rotations.pdf") { document ->
            for (rotation in listOf(0, 90, 180, 270)) {
                val page = PDPage(PDRectangle(350f, 280f)).apply {
                    cropBox = PDRectangle(40f, 30f, 280f, 220f)
                    this.rotation = rotation
                }
                document.addPage(page)
                PDPageContentStream(document, page).use { it.line(75f, 183f, "anchor") }
            }
        }
        for (page in 0..3) {
            val rendered = renderDesktopPdfPage(source, page)
            val image = rendered.image
            val word = rendered.text.words.single()
            val pixels = sequence {
                for (y in 0 until image.height) for (x in 0 until image.width) {
                    if (image.getRGB(x, y) == Color.BLACK.rgb) yield(x to y)
                }
            }.toList()
            assertTrue(pixels.size > 50)
            assertTrue(pixels.count { (x, y) ->
                rendered.text.at(x.toFloat() / image.width, y.toFloat() / image.height) == word
            } > pixels.size * 0.9, "rotation index $page")
            assertNull(rendered.text.at(0f, 0f))
        }
    }

    @Test fun savingAgainMovesTheBookmarkWithTheNewContextAndPreservesReviewState() = runBlocking {
        val source = pdf("repeat.pdf") { document ->
            document.textPage { line(35f, 220f, "The first anchor appears.") }
            document.textPage { line(200f, 180f, "The second anchor appears.") }
        }
        val app = DesktopAppContext(temporary.newFolder("profile"))
        val library = LibraryRepository(app)
        val book = library.registerImportedBook(importDesktopBook(library.booksDir, source))
        val vocabulary = VocabularyRepository(app)
        val pace = ReviewPace.fromPreferences(app.prefs("review"))
        val entry = ContextualDictionaryEntry("anchor", "anchor", "", emptyList(), emptyList(), null, PartOfSpeech.NOUN)
        val first = renderDesktopPdfPage(source, 0).text.words.single { it.request.word == "anchor" }
        val second = renderDesktopPdfPage(source, 1).text.words.single { it.request.word == "anchor" }
        vocabulary.save(book, book.chapters[0].title, first.request, entry, pace, pdfLocation = first.location(0))
        vocabulary.review("anchor", true, pace)
        val old = vocabulary.load().single()
        vocabulary.save(book, book.chapters[1].title, second.request, entry, pace, pdfLocation = second.location(1))
        val saved = VocabularyRepository(app).load().single()
        assertEquals(old.reviewCount, saved.reviewCount)
        assertEquals(old.nextReviewAt, saved.nextReviewAt)
        assertEquals(second.request.sentence, saved.sentence)
        assertEquals(second.location(1), saved.pdfLocation)
        assertEquals(saved, ConflictResolver.mergeSavedWord(old, saved))
    }

    @Test fun rotatedPdfLookupSurvivesReviewReopenAndCsvExport() = runBlocking {
        val source = pdf("rotated.pdf") { document ->
            document.textPage { line(35f, 220f, "The anchor holds.") }
            document.getPage(0).rotation = 90
        }
        val home = temporary.newFolder("rotated-profile")
        val context = DesktopAppContext(home)
        val library = LibraryRepository(context)
        val book = library.registerImportedBook(importDesktopBook(library.booksDir, source))
        val page = renderDesktopPdfPage(source, 0)
        val word = page.text.words.single { it.request.word == "anchor" }
        val hit = checkNotNull(page.text.at(word.bounds.x, word.bounds.y))
        val entry = DesktopDictionaryDatabase.open(File("../app/src/main/assets/dictionary/ecdict.sqlite")).use { db ->
            checkNotNull(DictionaryRepository(db).lookup(hit.request).wordEntry)
        }
        assertEquals("anchor", entry.headword.lowercase())
        assertTrue(entry.senses.isNotEmpty())
        val vocabulary = VocabularyRepository(context)
        val pace = ReviewPace.fromPreferences(context.prefs("review"))
        vocabulary.save(book, book.chapters.single().title, hit.request, entry, pace, pdfLocation = hit.location(0))
        vocabulary.review("anchor", true, pace)

        val reopened = DesktopAppContext(home)
        val restored = LibraryRepository(reopened).loadBooks().single()
        val saved = VocabularyRepository(reopened).load().single()
        assertEquals(restored.id, saved.bookId)
        assertEquals(1, saved.reviewCount)
        val storedPdf = checkNotNull(BookSourceFile.locate(restored))
        val target = renderDesktopPdfPage(storedPdf, 0).text.resolve(checkNotNull(saved.pdfLocation))
        assertEquals(word, target)
        val csv = VocabularyRepository.csv(listOf(saved)).trimEnd().lines()
        assertEquals(2, csv.size)
        assertTrue(csv.last().startsWith("\"${entry.headword}\","))
        assertTrue(csv.last().contains("\"The anchor holds.\""))
        assertTrue(csv.last().contains(",\"1\","))
    }

    @Test fun scanAndExtractionRestrictedPdfStillRender() {
        val source = pdf("restricted.pdf") { document ->
            document.textPage { line(35f, 220f, "Protected content stays protected.") }
            val permissions = AccessPermission().apply { setCanExtractContent(false) }
            document.protect(StandardProtectionPolicy("owner-key", "", permissions))
        }
        val page = renderDesktopPdfPage(source, 0)
        assertTrue(page.image.width > 0)
        assertTrue(page.text.words.isEmpty())
        assertTrue(page.text.unavailable.orEmpty().contains("禁止"))
        val empty = renderDesktopPdfPage(pdf("empty.pdf") { it.textPage {} }, 0)
        assertTrue(empty.text.words.isEmpty())
        assertTrue(empty.text.unavailable.orEmpty().contains("没有"))
    }

    private fun pdf(name: String, write: (PDDocument) -> Unit): File = File(temporary.root, name).also { file ->
        PDDocument().use { document -> write(document); document.save(file) }
    }

    private fun PDDocument.textPage(draw: PDPageContentStream.() -> Unit) {
        val page = PDPage(PDRectangle(350f, 300f))
        addPage(page)
        PDPageContentStream(this, page).use(draw)
    }

    private fun PDPageContentStream.line(x: Float, y: Float, text: String) {
        beginText()
        setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 12f)
        newLineAtOffset(x, y)
        showText(text)
        endText()
    }
}
