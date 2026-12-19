package com.linguareader.shared.ai

import com.linguareader.shared.data.Book
import com.linguareader.shared.data.Chapter
import com.linguareader.shared.reader.ReadingPassageSelection
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReadingExplanationPdfEvidenceTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun repeatedFootnoteUsesItsOwnContextAndDoesNotShiftFollowingEvidence() = runBlocking {
        val file = temp.newFile("chapter.xhtml")
        file.writeText("""
            <html><body>
            <p>注释。正文中同样的词。</p>
            <p>第一段。</p><p>第二段。</p><p>第三段。</p>
            <aside data-pdf-page="3" role="doc-footnote">注释。脚注中的出处。</aside>
            <p>下一段。</p>
            </body></html>
        """.trimIndent())
        val book = Book("pdf", "PDF", "", temp.root.absolutePath, null,
            listOf(Chapter("章节", file.name)), 1L, sourceFormat = "pdf")
        val payload = JSONObject().put("block", 4).put("text", "注释").put("start", 0).put("end", 2)
        val anchor = checkNotNull(ReadingPassageSelection.anchor(book.id, 0, payload))
        val result = ReadingPassageWorkflow.generate(
            book, anchor, "", ReadingExplanationDomain.CLASSICAL, ReadingExplanationPolicy.MATERIALS_ONLY,
            false, emptyList(), "", ReadingExplanationStore(temp.newFolder()), null, "offline", "failed"
        )
        assertFalse(result.generatedByAi)
        val sources = result.sources.associateBy { it.id }
        assertEquals("注释。脚注中的出处。", sources.getValue("book:0:4").text)
        assertEquals("下一段。", sources.getValue("book:0:5").text)
        assertEquals(100, sources.getValue("book:0:4").priority)
        assertEquals(80, sources.getValue("book:0:0").priority)
    }
}
