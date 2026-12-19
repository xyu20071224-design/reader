package com.linguareader.desktop

import com.linguareader.shared.data.Book
import com.linguareader.shared.data.Chapter
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DesktopReaderFeaturesTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun docxScriptsStayDistinctInSpeechAndTapsUseTheRenderedLeaf() = runBlocking {
        val chapter = temp.newFile("math.xhtml")
        chapter.writeText("""<body class="lr-docx-v2"><p>X<sub>12</sub><sup>3</sup></p><p>X123</p></body>""")
        val book = Book("math", "Math", "", temp.root.path, null,
            listOf(Chapter("Math", chapter.name)), 1, sourceFormat = "docx")
        val loaded = loadDesktopTtsChapter(book, 0)
        assertEquals(listOf("X₁₂³", "X123"), loaded.blocks)
        assertEquals(0 to 0, loaded.desktopTapLocation(0, "X123", 1))
        assertEquals(1 to 0, loaded.desktopTapLocation(1, "X123", 1))
        val epub = loadDesktopTtsChapter(book.copy(sourceFormat = "epub"), 0)
        assertEquals(listOf("X123", "X123"), epub.blocks)
    }

    @Test fun tappedRepeatedTextUsesItsExactLeafAndSentenceOffsets() = runBlocking {
        val chapter = File(temp.root, "chapter.xhtml").apply {
            writeText("""
                <html><body><article><h1>Part One</h1><div>
                <p>Read <em>this</em> now. Then wait.</p>
                <p> </p>
                <section><p>Read <em>this</em> now. Then wait.</p></section>
                </div></article></body></html>
            """.trimIndent())
        }
        val book = Book("fixture", "Fixture", "", temp.root.path, null,
            listOf(Chapter("Part One", chapter.name)), 0)
        val loaded = loadDesktopTtsChapter(book, 0)
        val paragraph = "Read this now. Then wait."
        assertEquals(listOf("Part One", paragraph, paragraph), loaded.blocks)
        val offset = paragraph.indexOf("wait")
        val first = requireNotNull(loaded.desktopTapLocation(1, paragraph, offset))
        val repeated = requireNotNull(loaded.desktopTapLocation(2, paragraph, offset))
        val utterance = loaded.segmentsOf(repeated.first)[repeated.second]
        assertTrue(repeated.first > first.first)
        assertEquals(2, utterance.blockIndex)
        assertEquals(paragraph.indexOf("Then"), utterance.offset)
        assertEquals("Then wait.", utterance.text)
    }

    @Test fun sectionJumpPassesItsLiteralAnchorAndChapterJumpTargetsTheStart() {
        val fragment = "#section-\"中文\""
        val script = desktopReaderFragmentScript(fragment)
        val args = script.substringAfter("?.(").substringBeforeLast(");")
        assertEquals(fragment.removePrefix("#"), JSONArray("[$args]").getString(0))
        assertEquals("window.lrScrollToLocus?.(-1, 0, 'chapter-start', 'jump');", desktopReaderFragmentScript(""))
    }

    @Test fun alternateLookupPreservesActiveDictionaryAndDefaultFallback() = runBlocking {
        val repository = DesktopPackRepository(temp.root)
        val fallback = DesktopPackFixtures.database(temp.root, "fallback meaning")
        val first = repository.install(DesktopPackFixtures.dictionary(temp.root, "first", meaning = "first meaning"))
        repository.install(DesktopPackFixtures.dictionary(temp.root, "second", meaning = "second meaning"))
        val driver = DesktopPackDictionary(repository) { fallback }
        val sources = driver.alternates()

        assertFalse(sources.any { it.packId == "first" })
        assertTrue(driver.alternate(sources.single { it.packId == "second" })
            .queryEntry("apple")!!.translation.contains("second meaning"))
        assertTrue(driver.alternate(sources.single { it.packId == null })
            .queryEntry("apple")!!.translation.contains("fallback meaning"))
        assertEquals("first", repository.snapshot().registry.activeDictionary)
        assertTrue(driver.queryEntry("apple")!!.translation.contains("first meaning"))

        assertTrue(first.dictionaryFile(repository.packsRoot)!!.delete())
        assertTrue(driver.queryEntry("apple")!!.translation.contains("fallback meaning"))
        assertEquals("first", repository.snapshot().registry.activeDictionary)
    }
}
