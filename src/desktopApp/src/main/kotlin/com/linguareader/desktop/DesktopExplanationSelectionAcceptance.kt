package com.linguareader.desktop

import com.linguareader.shared.ai.ReadingExplanationChapter
import com.linguareader.shared.ai.ReadingExplanationEngine
import com.linguareader.shared.ai.ReadingExplanationEvidence
import com.linguareader.shared.ai.ReadingExplanationRequest
import com.linguareader.shared.data.Book
import com.linguareader.shared.reader.ReadingPassageSelection
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.File
import java.util.UUID

/** Only attached to an explicit reader acceptance session; normal reading never invokes this. */
internal class DesktopExplanationSelectionAcceptance(private val book: Book) {
    val nonce: String = UUID.randomUUID().toString()

    fun accepts(args: JSONObject): Boolean = args.optString("readerAcceptanceNonce") == nonce

    fun verify(args: JSONObject): JSONObject {
        check(accepts(args)) { "选区验收会话不匹配" }
        val chapter = book.chapters[book.chapterIndex]
        val file = File(book.extractedDir, chapter.relativePath)
        check(sameReaderDocumentUrl(file.toURI().toString(), args.getString("selectionUrl"))) { "选区并非当前夹具章节" }
        check(args.optString("documentToken").isNotBlank()) { "真实阅读器桥缺少章节令牌" }
        val anchor = checkNotNull(ReadingPassageSelection.anchor(book.id, book.chapterIndex, args)) { "真实选区为空或超限" }
        val blocks = Jsoup.parse(file, "UTF-8").body().select(ReadingPassageSelection.BLOCKS)
            .filter { block -> block.select(ReadingPassageSelection.BLOCKS).none { it !== block } && block.text().isNotBlank() }
            .map { it.text() }
        val original = blocks.getOrNull(anchor.paragraphIndex) ?: error("选区段序无法定位到原书" )
        val normalized = original.replace(Regex("\\s+"), " ").trim()
        check(anchor.startOffset >= 0 && anchor.endOffset > anchor.startOffset && anchor.endOffset <= normalized.length) { "选区偏移无效" }
        check(normalized.substring(anchor.startOffset, anchor.endOffset) == anchor.originalText) { "原段偏移与逐字选区不符" }
        val chapters = book.chapters.mapIndexed { index, value ->
            ReadingExplanationChapter(value.title, if (index == book.chapterIndex) blocks.joinToString("\n") else "")
        }
        val sources = ReadingExplanationEvidence.extract(chapters, anchor, emptyList())
        val sourceId = "book:${book.chapterIndex}:${anchor.paragraphIndex}"
        val source = checkNotNull(sources.firstOrNull { it.id == sourceId && it.text.contains(anchor.originalText) }) {
            "选区未能回溯到可逐字核验的原书证据"
        }
        val offline = ReadingExplanationEngine.offline(ReadingExplanationRequest(anchor = anchor, sources = sources))
        check(offline.sources.any { it.id == sourceId && it.location == source.location })
        check(offline.items.flatMap { it.citations }.all { quote ->
            offline.sources.any { it.id == quote.sourceId && it.text.contains(quote.quote) }
        })
        return JSONObject().put("实际桥回调", args).put("原选区锚点", anchor.toJson())
            .put("原书章节文件", file.canonicalPath).put("可核验来源", source.toJson())
            .put("来源ID", JSONArray(offline.sources.map { it.id }))
            .put("范围", "真实DOM Range→JCEF桥→固定选区→原书逐字证据；不证明AI调用或对话框视觉")
    }

    fun probeScript(): String = """
        (function(){
          try {
            const root=document.getElementById('lingua-reader-content');
            if(!root || !window.ReaderBridge || !window.ReaderBridge.onExplain) throw Error('正文或解释桥未就绪');
            const selector=${JSONObject.quote(ReadingPassageSelection.BLOCKS)};
            const blocks=Array.from(root.querySelectorAll(selector)).filter(el=>!el.querySelector(selector)&&el.innerText.trim());
            let node=null, match=null;
            for(const block of blocks.filter(el=>el.innerText.trim().length>=40)) {
              const walker=document.createTreeWalker(block,NodeFilter.SHOW_TEXT);
              while((node=walker.nextNode())) { match=node.nodeValue.match(/\S{4,}/); if(match) break; }
              if(node&&match) break;
            }
            if(!node||!match) throw Error('夹具无适合核对的实际文本节点');
            const range=document.createRange();
            range.setStart(node,match.index); range.setEnd(node,match.index+Math.min(match[0].length,36));
            const selection=window.getSelection(); selection.removeAllRanges(); selection.addRange(range);
            const payload=${ReadingPassageSelection.script};
            if(!payload||!payload.text) throw Error('真实选区读取为空');
            payload.readerAcceptanceNonce=${JSONObject.quote(nonce)}; payload.selectionUrl=location.href;
            window.ReaderBridge.onExplain(payload);
          } catch(error) {
            window.cefQuery({request:'readerAcceptanceSelectionFailed|'+JSON.stringify({nonce:${JSONObject.quote(nonce)},reason:String(error.message||error)})});
          }
        })();
    """.trimIndent()
}
