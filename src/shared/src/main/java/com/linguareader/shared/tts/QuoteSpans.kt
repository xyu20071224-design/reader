package com.linguareader.shared.tts

/**
 * 引语区间的统一扫描器——发言/旁白分离的公共底层。
 *
 * ⚠️ **改这里（或依赖它的 [TtsChapter] 片段化）必须 bump [TtsPipelineContract.VERSION]**：
 * 片段划分决定缓存键里的段号，改了不 bump 就会播出错位的音频。
 *
 * [SpeakerRuleTagger]（规则打标，:app）与 [TtsChapter]（句内片段化）都要回答
 * 「这些字符在不在引语里」，此前各自实现一份；现在共用这里，避免两条口径漂移。
 *
 * 坐标不变量：[normalizeQuotes] 是逐字符等长替换（弯引号 → ASCII `"`，长度不变），
 * 替换前后下标一一对应，因此这里返回的区间可直接用于**原始**块文本的 substring
 * 与 indexOf 定位。该不变量由 TtsChapterUtteranceTest 锁定。
 */
object QuoteSpans {

    /** Curly double/single quotes collapse onto ASCII `"`; ASCII 撇号有意保留
     *  （所有格/缩写 don't、'tis 不能被当成引号）。
     *
     *  **词内 U+2019 与 ASCII `'` 同等对待**：`her’s` / `don’t` / `O’Brien` 里的 `’`
     *  是撇号、不是引号，折成 `"` 会凭空开出一个未闭合引语区间（issue #2：
     *  引语区间内 [TtsChapter] 裂句 + `SpeakerRuleTagger` 误判 dialogue → 撇号处断读，
     *  未闭合状态还会 carry 进下一块、污染下一段的引号配对）。
     *  词尾的 `’` 保留引号语义（`‘Stop’` 要成对），所以成对弯单引号行为不变。
     *  本函数仍是**逐字符等长替换**——坐标不变量不受影响。 */
    fun normalizeQuotes(block: String): String {
        val out = StringBuilder(block.length)
        for ((index, char) in block.withIndex()) {
            val quote = char == '‘' || char == '“' || char == '”' ||
                (char == '’' && !isWordInternalApostrophe(block, index))
            out.append(if (quote) '"' else char)
        }
        return out.toString()
    }

    /** `’` 两侧都是词字符（`her’s`、`don’t`）时它是撇号，不是引号。 */
    private fun isWordInternalApostrophe(block: String, index: Int): Boolean =
        index > 0 && index < block.lastIndex &&
            block[index - 1].isLetterOrDigit() && block[index + 1].isLetterOrDigit()

    /** 看原字符以区分英寸和 ‘7’ 的右单引号。真正的双撇号 ″ 本来就不参与配对。 */
    private fun possibleMeasurementMark(block: String, index: Int): Boolean {
        if (index == 0 || !block[index - 1].isDigit()) return false
        if (block[index] == '"' || block[index] == '”') return true
        // 5’10” 的英尺符号已按词内撇号处理，另识别中间留白的 5’ 10”。
        if (block[index] != '’') return false
        var i = index + 1
        while (i < block.length && block[i].isWhitespace()) i++
        val start = i
        while (i < block.length && block[i].isDigit()) i++
        if (i == start) return false
        if (block.getOrNull(i) == '.' && block.getOrNull(i + 1)?.isDigit() == true) {
            i++
            while (i < block.length && block[i].isDigit()) i++
        }
        return i < block.length && block[i] in "\"”″"
    }

    /**
     * 数字结尾的对白（"42"）优先闭合。只有后面还有明确的闭引号时，
     * 才把中间的数字标记当作尺寸（"Cut a 12" by 18" sheet,"）。
     * 另一处尺寸本身不能作为闭合证据，例如 "42" and a 12" ruler。
     */
    private fun closingQuoteAhead(blocks: List<String>, blockIndex: Int, text: String, index: Int): Int {
        val block = blocks[blockIndex]
        val next = nextNonMeasurementQuote(block, text, index + 1)
        if (next >= 0) return if (isClosingQuote(block, next)) next else -1

        // 本段只剩尺寸时，看下一非空段的第一个引号。新对白的开引号不能充当闭合证据。
        var i = blockIndex + 1
        while (i < blocks.size && blocks[i].isBlank()) i++
        val following = blocks.getOrNull(i) ?: return -1
        val mark = nextNonMeasurementQuote(following, normalizeQuotes(following), 0)
        return if (isClosingQuote(following, mark)) text.length else -1
    }

    private fun nextNonMeasurementQuote(block: String, text: String, start: Int): Int {
        var next = text.indexOf('"', start)
        while (next >= 0 && possibleMeasurementMark(block, next)) {
            next = text.indexOf('"', next + 1)
        }
        return next
    }

    private fun isClosingQuote(block: String, index: Int): Boolean =
        index > 0 && block[index] != '“' && block[index] != '‘' &&
            !block[index - 1].isWhitespace() && block.getOrNull(index + 1)?.isLetterOrDigit() != true

    /**
     * 每个块的引语区间（原块文本坐标，闭区间）。
     *
     * 块尾未闭合的引语延伸到块尾，并把「处于引语内」的状态带入下一块
     * （跨段对话：`He said, "I am coming.` / `I really am." Then he left.`）。
     */
    fun spans(blocks: List<String>): List<List<IntRange>> {
        val result = mutableListOf<List<IntRange>>()
        var inQuote = false
        for ((blockIndex, block) in blocks.withIndex()) {
            val text = normalizeQuotes(block)
            val spans = mutableListOf<IntRange>()
            var open = if (inQuote) 0 else -1
            var closing = -1
            for ((index, char) in text.withIndex()) {
                if (char != '"') continue
                if (possibleMeasurementMark(block, index)) {
                    if (open < 0) continue
                    // 同一串尺寸共用一次前瞻，扫描仍为线性。
                    if (index > closing) closing = closingQuoteAhead(blocks, blockIndex, text, index)
                    if (closing > index) continue
                }
                if (open < 0) {
                    open = index
                } else {
                    spans += open..index
                    open = -1
                }
            }
            if (open >= 0 && text.isNotEmpty()) {
                spans += open..text.lastIndex
                inQuote = true
            } else {
                // 空块在引语中间：carry 原样传入下一块。
                inQuote = open >= 0
            }
            result += spans
        }
        return result
    }
}
