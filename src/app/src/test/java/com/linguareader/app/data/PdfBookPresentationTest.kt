package com.linguareader.app.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PdfBookPresentationTest {
    private fun identify(vararg pages: String, title: String = "", author: String = "") =
        PdfBookPresentation.identify(
            ParsedPdf(title, author, listOf(PdfChapter("", pages.mapIndexed { i, text -> PdfSourcePage(i, text) }))),
            "imported filename"
        )

    @Test fun repeatedHalfTitleRecoversTitleVolumeAndSmallCapsAuthor() {
        val info = identify(
            "", "The History of Maps", "This page intentionally left blank",
            "THE ART OF CARTOGRAPHY\n\nvolume iii\nThe History of Maps\n\nada\nreader\n\nCITY PRESS OXFORD",
            title = "0123456789.pdf"
        )
        assertEquals("The History of Maps (Volume III)", info.title)
        assertEquals("Ada Reader", info.author)
    }

    @Test fun repeatedTitleWorksAcrossLinesAndKeepsRealMetadata() {
        val pages = arrayOf(
            "The History of Maps",
            "Volume 12\nThe History\nof Maps\nMary McDonald\nRIVER PRESS"
        )
        val info = identify(*pages)
        assertEquals("The History of Maps (Volume 12)", info.title)
        assertEquals("Mary McDonald", info.author)
        val trusted = identify(*pages, title = "1984", author = "George Orwell")
        assertEquals("1984", trusted.title)
        assertEquals("George Orwell", trusted.author)
    }

    @Test fun aKnownTitleCanStillRecoverTheAuthorWhenVolumeIsOnlyOnTheTitlePage() {
        val info = identify(
            "The History of Maps",
            "The Art of Geography Volume II The History of Maps ada reader RIVER PRESS BERLIN",
            title = "The History of Maps"
        )
        assertEquals("The History of Maps", info.title)
        assertEquals("Ada Reader", info.author)
    }

    @Test fun duplicateHeadingWithUnrelatedSubtitleDoesNotOverrideFilename() {
        val info = identify("First Chapter", "First Chapter\nAn Ordinary Subtitle")
        assertEquals("imported filename", info.title)
        assertNull(info.author)
    }

    @Test fun singleTitlePageRequiresAnExplicitAttribution() {
        val info = identify("A Long Journey\n\nby\nMary James\n\nRiver Press")
        assertEquals("A Long Journey", info.title)
        assertEquals("Mary James", info.author)
        val anonymous = identify("A Long Journey\n\nRiver Press")
        assertEquals("imported filename", anonymous.title)
        assertNull(anonymous.author)
    }

    @Test fun repeatedPageHeadersAndBodyTextAreNotBooks() {
        val info = identify("INTRODUCTION", "INTRODUCTION\nOnce upon a time there was a reader.", "Contents")
        assertEquals("imported filename", info.title)
        assertNull(info.author)
    }

    @Test fun conflictingTitleDoesNotBorrowTheWrongAuthor() {
        val info = identify("A Short Journey\nby Mary James", title = "A Collection of Tales")
        assertEquals("A Collection of Tales", info.title)
        assertNull(info.author)
    }

    @Test fun previewsCoverAndCaptionedPlatesButNotOrdinaryBodyPages() {
        val pages = listOf(PdfSourcePage(0, "Front"), PdfSourcePage(1, "Text"),
            PdfSourcePage(2, "Plate 1. Detail", captionOnly = true), PdfSourcePage(3, ""))
        assertEquals(listOf(0, 2, 3),
            PdfBookPresentation.renderCandidates(ParsedPdf("", "", listOf(PdfChapter("", pages)))))
    }

    @Test fun neverSchedulesAnUnboundedRunOfImagePages() {
        val pages = listOf(PdfSourcePage(0, "Title")) + (1..999).map { PdfSourcePage(it, "") }
        val selected = PdfBookPresentation.renderCandidates(ParsedPdf("", "", listOf(PdfChapter("", pages))))
        assertEquals((0..31).toList(), selected)
    }
}
