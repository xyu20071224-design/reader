package com.linguareader.app.data

import org.jsoup.Jsoup
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PdfStructureTest {
    @Test fun largeOpeningHeadingsSurviveRepeatedRunningHeadersAndTocReferencesDoNotSplit() {
        val layouts = listOf(
            PdfPageLayout("SUMMARY OF CONTENTS\nIntroduction xi\nBibliography 23", setOf("SUMMARY OF CONTENTS")),
            PdfPageLayout("INTRODUCTION\n\nAn opening.", setOf("INTRODUCTION")),
            PdfPageLayout("INTRODUCTION\nContinuing text.\nii"),
            PdfPageLayout("INTRODUCTION\nEnd of opening.\niii"),
            PdfPageLayout("1\n\nThe Main Argument\n\nThe chapter."),
            PdfPageLayout("CHRONOLOGY\n\n1890 First edition"),
            PdfPageLayout("L IST OF ABBREVIATIONS\nAND CONVENTIONS\n\nAbbr. Definition."),
            PdfPageLayout("BIBLIOGRAPHY\nGeneral works", setOf("BIBLIOGRAPHY")),
            PdfPageLayout("ILLUSTRATIONS\nPage"),
            PdfPageLayout("INDEX\n\nAquinas, Thomas 34", setOf("INDEX")),
            PdfPageLayout("INDEX\nBacon, Francis 35\n27"),
            PdfPageLayout("INDEX\nClark 39\n28")
        )
        val chapters = splitPdfLayouts(layouts)
        assertEquals(listOf("Summary of Contents", "Introduction", "1. The Main Argument", "Chronology",
            "List of Abbreviations and Conventions", "Bibliography", "Illustrations", "Index"),
            chapters.map { it.title })
        assertEquals(layouts.indices.toList(), chapters.flatMap { it.pages }.map { it.index })
        assertEquals("End of opening.", chapters[1].pages.last().text)
        assertEquals("Clark 39", chapters.last().pages.last().text)
        assertTrue(chapters.first().pages.first().text.contains("Introduction xi"))
    }

    @Test fun linkedSubheadingsAndSeparatedNotesFollowTheirParagraph() {
        val chapter = PdfChapter("Book & Title", listOf(
            PdfSourcePage(1, "A paragraph.\n\nThought & Reason\n\nA question of philo-",
                sectionTitles = setOf("Thought & Reason"), notes = listOf("1 A source <here>.")),
            PdfSourcePage(2, "sophy is raised.\n\nAnother paragraph.")
        ))
        val result = chapter.render("Book & Title", "No text")
        val doc = Jsoup.parse(result.xhtml)
        assertEquals(listOf("", "pdf-section-1"), result.sections.map { it.fragment })
        assertEquals("Thought & Reason", doc.getElementById(result.sections[1].fragment)?.text())
        assertEquals(listOf("A paragraph.", "A question of philosophy is raised.", "Another paragraph."),
            doc.select("p").eachText())
        // ReaderCoreJs.textAtPoint reads a single text node. A span boundary must not split a word.
        assertEquals("philosophy is raised.", doc.selectFirst("p[data-pdf-page=1] span[data-pdf-page=2]")?.text())
        val note = doc.selectFirst("aside[role=doc-footnote][data-pdf-page=1]")!!
        assertEquals("1 A source <here>.", note.text())
        assertEquals("Another paragraph.", note.nextElementSibling()?.text())
        assertFalse(result.xhtml.contains("<here>"))
    }

    @Test fun joinContinuationsButNeverCrossAnIllustrationSectionOrIndent() {
        val pages = listOf(
            PdfSourcePage(0, "A long argument still being developed at the"),
            PdfSourcePage(1, "beginning of the new page.\n\nAn incomplete paragraph that trails off"),
            PdfSourcePage(2, "indented text", firstIndented = true),
            PdfSourcePage(3, ""),
            PdfSourcePage(4, "unrelated matter")
        )
        val doc = Jsoup.parse(PdfChapter("Title", pages).xhtml("Title", "No text", mapOf(3 to "cover.jpg")))
        assertEquals(4, doc.select("p").size)
        assertTrue(doc.selectFirst("p")!!.text().contains("at the beginning"))
        assertEquals("cover.jpg", doc.selectFirst("figure[data-pdf-page=3] img")?.attr("src"))
        assertEquals(false, doc.selectFirst("figure img")?.attr("style")?.contains("vh"))
        assertFalse(doc.text().contains("No text"))
    }

    @Test fun preserveContentThatRepeatsOnShortPages() {
        val text = "A repeated line in the body must remain available to the reader."
        val pages = splitPdfPagesByHeuristics(List(4) { "$text\n\nAnother line on page $it." })
        assertTrue(pages.flatMap { it.pages }.all { text in it.text })
    }

    @Test fun bookmarkLabelsDoNotRepeatInBodyAndAnEmptyFolioStillHasAnAnchor() {
        val pages = listOf(
            PdfSourcePage(2, "chapter   one\nA short paragraph."),
            PdfSourcePage(3, "", imageOnly = false),
            PdfSourcePage(4, "Section One\nNext paragraph.", headings = listOf("Section One"))
        )
        val html = PdfChapter("Chapter One", pages).xhtml("Chapter One", "No text")
        val doc = Jsoup.parse(html)
        assertEquals("Chapter One A short paragraph. Section One Next paragraph.", doc.body().text())
        assertEquals(listOf("2", "3", "4"), doc.select("[data-pdf-page]").eachAttr("data-pdf-page").distinct())
    }

    @Test fun frontMatterAndListsKeepTypographyWithoutPromotingLabelsToSections() {
        val front = PdfChapter("", listOf(PdfSourcePage(1,
            "Volume II\n\nA Great Story\n\nAn Author", sectionTitles = setOf("Volume II", "An Author"))))
        val result = front.render("Front matter", "No text")
        assertTrue(result.sections.isEmpty())
        assertEquals(3, Jsoup.parse(result.xhtml).select("p").size)
        fun rows(title: String, text: String): List<String> {
            val page = PdfSourcePage(2, text, sectionTitles = setOf(text.substringBefore('\n')))
            val rendered = PdfChapter(title, listOf(page)).render(title, "No text")
            assertTrue(rendered.sections.isEmpty())
            return Jsoup.parse(rendered.xhtml).select("p").eachText()
        }
        assertEquals(listOf("Preface iii", "Chapter 1", "End 2"), rows("CONTENTS", "Preface iii\nChapter 1\nEnd 2"))
        assertEquals(listOf("1501 First edition", "1508 Translation"),
            rows("Chronology", "1501 First edition\n1508 Translation"))
        assertEquals(listOf("2 A picture Photo library", "18 A print Museum"),
            rows("Illustrations", "2 A picture\nPhoto library\n18 A print\nMuseum"))
    }

    @Test fun aFullPagePlateWithOnlyACaptionDoesNotAbsorbTheFollowingParagraph() {
        val pages = listOf(
            PdfSourcePage(0, "A portrait in the museum in a foreign city", captionOnly = true),
            PdfSourcePage(1, "the earlier discussion of grammar and philology.")
        )
        assertEquals(2, Jsoup.parse(PdfChapter("Title", pages).xhtml("Title", "")).select("p").size)
        val doc = Jsoup.parse(PdfChapter("Title", pages).xhtml("Title", "", mapOf(0 to "plate.jpg")))
        assertEquals(pages[0].text, doc.selectFirst("figure img")?.attr("alt"))
        assertEquals(listOf(pages[1].text), doc.select("p").eachText())
    }
}
