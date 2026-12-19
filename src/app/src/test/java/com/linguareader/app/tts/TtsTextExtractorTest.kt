package com.linguareader.app.tts

import com.linguareader.app.data.Book
import com.linguareader.app.data.Chapter
import org.jsoup.Jsoup
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TtsTextExtractorTest {
    @Test fun complexDocxSpeechOffsetsReturnToTheRenderedTextAfterScriptExpansion() {
        val html = """<body class="lr-docx-v2"><p><sub>βz</sub> is a term. Next sentence.</p></body>"""
        val chapter = TtsTextExtractor().chapter(bookWith(html).copy(sourceFormat = "docx"), 0)
        val rendered = "βz is a term. Next sentence."
        val next = rendered.indexOf("Next")
        assertEquals(listOf("_(βz) is a term. Next sentence."), chapter.blocks)
        assertEquals(1 to 0, chapter.utteranceAt(rendered, next))
        assertEquals(Triple(0, next, "Next sentence.".length), chapter.sentenceLocation(1))
        assertEquals(Triple(0, 0, "βz is a term.".length), chapter.sentenceLocation(0))
    }

    @Test fun docxSpeechDistinguishesScriptsAndLeavesOtherFormatsAlone() {
        val body = "<p>X<sub>12</sub><sup>3</sup></p><p>X123</p>"
        val book = bookWith("""<body class="lr-docx-v2">$body</body>""").copy(sourceFormat = "docx")
        val chapter = TtsTextExtractor().chapter(book, 0)
        assertEquals(listOf("X₁₂³", "X123"), chapter.blocks)
        assertEquals(listOf("X₁₂³", "X123"), chapter.sentences)
        assertEquals(Triple(1, 0, 4), chapter.sentenceLocation(1))
        val epub = book.copy(sourceFormat = "epub")
        assertEquals(listOf("X123", "X123"), TtsTextExtractor().chapter(epub, 0).blocks)
        val legacy = bookWith("<body>$body</body>").copy(sourceFormat = "docx")
        assertEquals(listOf("X123", "X123"), TtsTextExtractor().chapter(legacy, 0).blocks)
    }

    @Test fun sameBookAndIndexReadNewRevisionAfterDocxUpgrade() {
        val old = bookWith("<body><p>P(a)</p></body>")
        val extractor = TtsTextExtractor()
        assertEquals(listOf("P(a)"), extractor.chapter(old, 0).blocks)
        File(old.extractedDir, "revision.xhtml").writeText("<body><p>¬P(a)</p></body>")
        val updated = old.copy(chapters = listOf(Chapter("Updated", "revision.xhtml")))
        assertEquals(listOf("¬P(a)"), extractor.chapter(updated, 0).blocks)
    }

    @Test
    fun extractsBlocksAndSentencesFromChapterHtml() {
        val book = bookWith(
            """
            <html><body>
              <h2>Chapter Title.</h2>
              <p>Hello world. Second sentence here.</p>
              <p>你好，世界。再见！</p>
            </body></html>
            """.trimIndent()
        )

        val chapter = TtsTextExtractor().chapter(book, 0)

        assertEquals(listOf("Chapter Title.", "Hello world. Second sentence here.", "你好，世界。再见！"), chapter.blocks)
        assertEquals(
            listOf("Chapter Title.", "Hello world.", "Second sentence here.", "你好，世界。", "再见！"),
            chapter.sentences
        )
        assertEquals(5, chapter.sentenceCount)
    }

    @Test
    fun flattensNestedBlockWrappersWithoutDuplicatingText() {
        val book = bookWith(
            """
            <html><body>
              <div><p>First paragraph. More text.</p><p>Second paragraph.</p></div>
              <section><p>Third.</p></section>
            </body></html>
            """.trimIndent()
        )

        val chapter = TtsTextExtractor().chapter(book, 0)

        assertEquals(
            listOf("First paragraph. More text.", "Second paragraph.", "Third."),
            chapter.blocks
        )
        assertEquals(
            listOf("First paragraph.", "More text.", "Second paragraph.", "Third."),
            chapter.sentences
        )
    }

    @Test
    fun ignoresScriptAndStyleContents() {
        val book = bookWith(
            """
            <html><head><style>p { color: red; }</style></head><body>
              <script>var secret = 'x';</script>
              <p>Visible text.</p>
            </body></html>
            """.trimIndent()
        )

        val chapter = TtsTextExtractor().chapter(book, 0)

        assertEquals(listOf("Visible text."), chapter.blocks)
        assertFalse(chapter.sentences.any { it.contains("secret") })
        assertFalse(chapter.sentences.any { it.contains("color") })
    }

    @Test
    fun sentenceIndexAtMapsTappedOffsetToFlatSentenceIndex() {
        val book = bookWith(
            """
            <html><body>
              <p>Hello world. Second sentence.</p>
              <p>Third block.</p>
            </body></html>
            """.trimIndent()
        )
        val chapter = TtsTextExtractor().chapter(book, 0)
        val block = "Hello world. Second sentence."

        // "Second" starts at normalized offset 13.
        assertEquals(1, chapter.sentenceIndexAt(block, 13))
        assertEquals(0, chapter.sentenceIndexAt(block, 1))
        assertNull(chapter.sentenceIndexAt("No such paragraph.", 0))
    }

    @Test
    fun sentenceIndexAtRebasesOffsetFromAncestorParagraph() {
        val book = bookWith(
            """
            <html><body>
              <p>Alpha one. Beta two.</p>
              <p>Gamma three.</p>
            </body></html>
            """.trimIndent()
        )
        val chapter = TtsTextExtractor().chapter(book, 0)

        // Exact leaf paragraph: "Beta" starts at normalized offset 11.
        assertEquals(1, chapter.sentenceIndexAt("Alpha one. Beta two.", 11))

        // The tapped text is an ancestor containing both leaf blocks; the
        // offset must be rebased onto the leaf that actually contains it.
        assertEquals(1, chapter.sentenceIndexAt("Alpha one. Beta two. Gamma three.", 11))
        assertEquals(2, chapter.sentenceIndexAt("Alpha one. Beta two. Gamma three.", 21))
    }

    @Test
    fun sentenceLocationFindsNonFirstSentencesWithinBlock() {
        val book = bookWith(
            """
            <html><body>
              <p>Alpha one. Beta two. Gamma three.</p>
              <p>After block.</p>
            </body></html>
            """.trimIndent()
        )
        val chapter = TtsTextExtractor().chapter(book, 0)
        val alpha = "Alpha one."
        val beta = "Beta two."
        val gamma = "Gamma three."

        assertEquals(Triple(0, 0, alpha.length), chapter.sentenceLocation(0))
        // Second and third sentences of the same block must resolve to their
        // real offsets (regression: they previously returned null because the
        // cursor search reused the target sentence instead of advancing past
        // each preceding sentence).
        assertEquals(Triple(0, alpha.length + 1, beta.length), chapter.sentenceLocation(1))
        assertEquals(Triple(0, alpha.length + 1 + beta.length + 1, gamma.length), chapter.sentenceLocation(2))
        assertEquals(Triple(1, 0, "After block.".length), chapter.sentenceLocation(3))
    }

    @Test
    fun jsoupAndNormalizerProduceWhitespaceCollapsedBlocks() {
        val document = Jsoup.parse(
            """
            <html><body><p>Hello
              world.   Second sentence.</p></body></html>
            """.trimIndent()
        )

        val text = document.selectFirst("p")!!.text()

        assertEquals("Hello world. Second sentence.", text)
    }

    @Test
    fun treatsBlockContainingOnlyInlineElementsAsLeaf() {
        // A <div> wrapping only inline <span> markup is a leaf block, matching
        // the reader JS `!el.querySelector(TTS_BLOCK_SELECTOR)`. Previously the
        // extractor required "no element descendants at all", so <div><span>…
        // was skipped while <span> (not in BLOCK_SELECTOR) contributed nothing,
        // and block indices / TTS highlighting would drift out of sync with JS.
        val book = bookWith(
            """
            <html><body>
              <div><span>Inline alpha. Inline beta.</span></div>
              <p>After the inline block.</p>
            </body></html>
            """.trimIndent()
        )

        val chapter = TtsTextExtractor().chapter(book, 0)

        assertEquals(
            listOf("Inline alpha. Inline beta.", "After the inline block."),
            chapter.blocks
        )
    }

    @Test
    fun nestedBlockStillFoundWhenInnerBlockMatchesSelector() {
        // Regression guard for the leaf rule: an outer block that itself
        // contains another BLOCK_SELECTOR element is NOT a leaf, so only the
        // innermost block is emitted (no duplicated outer text).
        val book = bookWith(
            """
            <html><body>
              <div><span>Inline alpha.</span><p>Inner beta.</p></div>
            </body></html>
            """.trimIndent()
        )

        val chapter = TtsTextExtractor().chapter(book, 0)

        assertEquals(listOf("Inner beta."), chapter.blocks)
    }

    @Test
    fun overlongBlockIsHardSplitAndSpeakersStayParallel() {
        // 长度护栏：无终止符的超长块（诗歌/pre/TXT 无空行整段）被切成
        // ≤300 字符的块；说话人标签必须与句子列表保持平行，高亮定位每个
        // 句子都必须找得到。
        val longText = ("no terminator here just words flowing on and on ").repeat(12).trim()
        val book = bookWith(
            """
            <html><body>
              <p>$longText</p>
              <p>Short tail.</p>
            </body></html>
            """.trimIndent()
        )

        val chapter = TtsTextExtractor().chapter(book, 0)

        assertTrue(chapter.sentences.size > 1, "long block should be hard-split")
        chapter.sentences.forEach { sentence ->
            assertTrue(sentence.length <= 300, "sentence too long: ${sentence.take(40)}…")
        }
        assertEquals(chapter.sentenceCount, chapter.speakers.size)
        repeat(chapter.sentenceCount) { index ->
            assertTrue(chapter.sentenceLocation(index) != null, "location null for sentence $index")
        }
    }

    private fun bookWith(html: String): Book {
        val dir = File.createTempFile("tts-chapter", "").let {
            it.delete()
            it.mkdirs()
            it
        }
        File(dir, "chapter.xhtml").writeText(html)
        return Book(
            id = "tts-test",
            title = "TTS Book",
            author = "Tester",
            extractedDir = dir.absolutePath,
            coverRelativePath = null,
            chapters = listOf(Chapter("Chapter", "chapter.xhtml")),
            addedAt = 1L
        )
    }
}
