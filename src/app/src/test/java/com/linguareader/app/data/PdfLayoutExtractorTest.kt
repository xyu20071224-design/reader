package com.linguareader.app.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PdfLayoutExtractorTest {
    private fun PdfLayoutExtractor.row(y: Int, text: String, x: Int = 10, size: Int = 10) {
        add(text, x.toFloat(), (x + text.length * 5).toFloat(), y.toFloat(), size.toFloat())
    }

    @Test fun narrowSpacesSurviveWhileTrackedTitlesRemainWords() {
        val page = PdfLayoutExtractor()
        var x = 0f
        for (letter in "INDEX") {
            page.add(letter.toString(), x, x + 5f, 12f, 16f)
            x += 6.76f
        }
        x = 0f
        for (word in listOf("Left", "behind", "by", "Vespucci", "in", "Brazil")) {
            for (letter in word) {
                page.add(letter.toString(), x, x + 5f, 40f, 10f)
                x += 5f
            }
            x += 1.18f
        }
        assertEquals("INDEX\n\nLeft behind by Vespucci in Brazil", page.finish("").text)
    }

    @Test fun naturalParagraphsAndDropCapsDoNotSplitWrappedLines() {
        val page = PdfLayoutExtractor()
        page.row(10, "he first line wraps", 24)
        page.add("T", 10f, 23f, 22f, 27f)
        page.row(22, "into a second line", 24)
        page.row(34, "and the third.")
        page.row(46, "Another paragraph.", 20)
        page.row(58, "Continuation here.")
        assertEquals("The first line wraps\ninto a second line\nand the third.\n\nAnother paragraph.\nContinuation here.",
            page.finish("").text)
    }

    @Test fun headingAndNumberedNotesAreSeparatedButSmallQuotesRemain() {
        val page = PdfLayoutExtractor()
        page.row(10, "A New Section", 20, 15)
        page.row(36, "A normal sentence.")
        page.row(48, "Small quote", 18, 8)
        page.row(60, "Normal text again.")
        page.row(72, "And more text.")
        page.row(84, "Another sentence.")
        page.row(112, "3 A footnote", 14, 8)
        page.row(122, "continued.", 10, 8)
        page.row(145, "17")
        val layout = page.finish("")
        assertEquals(setOf("A New Section"), layout.headings)
        assertTrue("Small quote" in layout.text)
        assertFalse("footnote" in layout.text)
        assertEquals(listOf("3 A footnote continued."), layout.notes)
    }

    @Test fun repeatedGutterReadsLeftThenRightAndKeepsFullWidthTitle() {
        val page = PdfLayoutExtractor()
        page.row(10, "INDEX", 88, 16)
        for (i in 0..8) {
            page.row(42 + i * 12, "Alphabet $i")
            page.row(42 + i * 12, "Question $i", 105)
        }
        val layout = page.finish("")
        assertEquals(2, layout.columns)
        assertTrue(layout.text.startsWith("INDEX"))
        assertTrue(layout.text.indexOf("Alphabet 8") < layout.text.indexOf("Question 0"))
    }

    @Test fun shortCaptionsRequireAnImage() {
        val page = PdfLayoutExtractor()
        page.row(340, "The school at Athens")
        assertFalse(page.finish("").captionOnly)
        assertTrue(page.finish("") { true }.captionOnly)
    }

    @Test fun firstIndentedIgnoresRunningHeaderAndFallbackPreservesText() {
        val page = PdfLayoutExtractor()
        page.row(10, "HEADER", 30, 9)
        page.row(35, "A new paragraph", 20)
        page.row(47, "continues here")
        page.row(59, "and here.")
        assertTrue(page.finish("").firstIndented)
        assertEquals("sample\ntext", PdfLayoutExtractor().finish("sample\r\ntext\u0001").text)
    }
}
