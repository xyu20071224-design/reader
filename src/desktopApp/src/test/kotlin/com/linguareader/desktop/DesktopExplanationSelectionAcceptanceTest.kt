package com.linguareader.desktop

import com.linguareader.shared.data.Book
import com.linguareader.shared.data.Chapter
import com.linguareader.shared.reader.ReadingPassageSelection
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Validator regression only. Real DOM/bridge proof comes from the opt-in native acceptance run. */
class DesktopExplanationSelectionAcceptanceTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun anchorAndCitationMustMatchActualExtractedChapterAndOffsets() {
        val root = temp.newFolder()
        val chapter = File(root, "chapter.xhtml").apply { writeText("<html><body><p>学而时习之，不亦说乎？</p></body></html>", Charsets.UTF_8) }
        val book = Book("book", "测试书", "", root.absolutePath, null, listOf(Chapter("第一章", "chapter.xhtml")), 0)
        val probe = DesktopExplanationSelectionAcceptance(book)
        val args = JSONObject().put("readerAcceptanceNonce", probe.nonce).put("documentToken", "actual-document-token")
            .put("selectionUrl", chapter.toURI().toString()).put("text", "时习之").put("block", 0).put("start", 2).put("end", 5)
        val report = probe.verify(args)
        assertEquals("book:0:0", report.getJSONObject("可核验来源").getString("id"))
        assertTrue(report.getJSONObject("可核验来源").getString("text").contains("时习之"))
        assertEquals(2, report.getJSONObject("原选区锚点").getInt("startOffset"))
        assertTrue(report.getString("范围").contains("不证明AI调用或对话框视觉"))
        assertTrue(probe.probeScript().contains(ReadingPassageSelection.script))
        assertTrue(probe.probeScript().contains("window.ReaderBridge.onExplain(payload)"))
        expectRejected { probe.verify(JSONObject(args.toString()).put("text", "模型伪造")) }
        expectRejected { probe.verify(JSONObject(args.toString()).put("start", 1)) }
        expectRejected { probe.verify(JSONObject(args.toString()).put("selectionUrl", "file:///not-this-book.xhtml")) }
        expectRejected { probe.verify(JSONObject(args.toString()).put("readerAcceptanceNonce", "other-session")) }
    }

    @Test
    fun optionalNativeSelectionGateCannotPassWithOnlyTheOldFiveStages() {
        val home = temp.newFolder()
        val session = DesktopReaderAcceptance(home, File(home, "fixture.epub"), automaticClose = true, selectionRequested = true)
        session.stage("隔离目录与固定夹具")
        session.stage("EPUB导入")
        session.nativeReady(File(home, "cache"), File(home, "profile"), 1)
        val value = JSONObject(File(home, "reader-acceptance.json").readText())
        val nonce = value.getString("会话")
        val challenge = session.query("readerAcceptanceProbe", JSONObject().put("nonce", nonce).put("installed", true)
            .put("textLength", 200).put("width", 600).put("height", 800).put("visible", true))
        session.query("readerAcceptanceAck", JSONObject().put("nonce", nonce).put("response", challenge))
        assertFalse(session.passed)
        val report = JSONObject(File(home, "reader-acceptance.json").readText())
        assertTrue(report.getBoolean("启用真实选区验收"))
        assertFalse(report.getBoolean("运行门禁通过"))
        assertTrue(report.getJSONArray("门禁").toString().contains("真实选区与证据锚点"))
    }

    private fun expectRejected(action: () -> Unit) {
        try { action(); fail("Fabricated or misplaced selection evidence must fail") }
        catch (_: IllegalStateException) { }
    }
}
