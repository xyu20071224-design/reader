package com.linguareader.shared.translation

import com.linguareader.shared.tts.SentenceSplitter

/**
 * 译本查询索引：按章节分桶 + 预归一化英文句/段落，**一本书构建一次**，之后
 * 每次点词只在本章桶里查。
 *
 * 为什么需要它：原始实现每次点词都重新读整份档案（整本小说 12,697 句对、
 * 旧格式 14.67 MB JSON）并对全表跑一次归一化正则 —— 在 minSdk 23 的机器上
 * 既卡顿又有 OOM 风险。
 *
 * 匹配顺序（与 [TranslationMemorySearch] 文档一致）：
 *  1. 精确段落 + 精确句子（句子级，最高置信）
 *  2. 精确句子（句子级；已知段落缺句时不借别段）
 *  3. 句子重叠（同一段落内、英文句互相包含，**且两侧同粒度**）→ 句子级
 *  4. 句子级模糊（同章内相似度达阈值的句子）→ 句子级
 *  5. 兜底：对应段落（段落级）
 *
 * 第 4、5 级是推断出来的匹配，要求置信度不低于
 * [TranslationMemorySearch.MIN_ACCEPT_CONFIDENCE]；1–3 级是文本精确命中，
 * 不受该阈值限制（宁可不高亮，不可错标）。
 */
class TranslationMemoryIndex(private val memory: TranslationMemory) {

    /** 一条句对的归一化视图，避免每次点词重复跑正则。 */
    private class Entry(
        val pair: AlignedSentencePair,
        /** 该句对在 memory.pairs 里的全局下标，句级重翻靠它精确定位档案条目。 */
        val pairIndex: Int,
        val sentence: String,
        val paragraph: String
    )

    private val byChapter: Map<Int, List<Entry>> = build()

    /**
     * 是否对**旧档案**启用第 3、4 级「并合英文句片段」护栏。
     *
     * v7 起英文侧恒为单句（[TranslationAligner.EN_SINGLE_SENTENCE_SINCE]，Q1-t04），
     * 落盘句对不可能再是并合形态。对 v7+ 档案继续套终止符游程启发式，会把含缩写点、
     * 问号+句号的**普通单句**误判成并合句，把同一句的真子串查询降级成整段——
     * 金标准 s1/s7/s19/s24/s27/s31/s32/s33 八条实测即为此形态。
     */
    private val guardsLegacyMergedEnglish =
        memory.alignerVersion < TranslationAligner.EN_SINGLE_SENTENCE_SINCE

    val translationTitle: String get() = memory.translationTitle
    val pairCount: Int get() = memory.pairs.size

    /** 该章有多少条句对（0 表示这一章没有对齐结果）。 */
    fun chapterPairCount(chapterIndex: Int): Int = byChapter[chapterIndex]?.size ?: 0

    fun lookup(chapterIndex: Int, sentence: String, paragraph: String): TranslationLookupResult? {
        val entries = byChapter[chapterIndex] ?: return null
        if (entries.isEmpty()) return null

        val nSentence = TranslationMemorySearch.normalize(sentence)
        val nParagraph = TranslationMemorySearch.normalize(paragraph)

        // 1) 精确段落 + 精确句子
        entries.firstOrNull {
            it.sentence.isNotBlank() && nSentence.isNotBlank() &&
                it.sentence == nSentence && it.paragraph == nParagraph
        }?.let { exact ->
            // 点词偏移只在当前句内有效。同段重复原句有多个译法时，返回整个译段。
            if (nParagraph.indexOf(nSentence) != nParagraph.lastIndexOf(nSentence)) {
                val occurrences = SentenceSplitter.split(paragraph).count {
                    TranslationMemorySearch.normalize(it) == nSentence
                }
                if (occurrences > 1) {
                    val matches = entries.filter { it.paragraph == nParagraph && it.sentence == nSentence }
                    if (matches.size < occurrences || matches.any { it.pair.zhSentence != exact.pair.zhSentence }) {
                        return toResult(exact, TranslationMatchLevel.PARAGRAPH)
                    }
                }
            }
            return toResult(exact, TranslationMatchLevel.SENTENCE)
        }

        val paragraphEntries = entries.filter { it.paragraph == nParagraph }
        // 精确命中已排除。如果查询确为已知原段中的一个完整句子，缺少它的句对不等于
        // 它是相邻长句的片段，也不能借用别段的同文句。直接保留本段译文的真实粒度。
        // v7+ 的整段单句条目是可信的单句档案：即使含缩写/引语终止符，也必须保留
        // 对其中真实片段的查询，不能再次套旧档案的终止符启发式。
        val trustedWholeParagraphSentence = !guardsLegacyMergedEnglish && paragraphEntries.any {
            it.sentence.isNotBlank() && it.sentence == nParagraph
        }
        val missingCompleteSentence = nSentence.isNotBlank() &&
            !trustedWholeParagraphSentence && paragraphEntries.firstOrNull()?.let { entry ->
                SentenceSplitter.split(entry.pair.enParagraph).any {
                    TranslationMemorySearch.normalize(it) == nSentence
                }
            } == true
        if (missingCompleteSentence) {
            val constituent = paragraphEntries.singleOrNull()
            if (!guardsLegacyMergedEnglish && constituent != null && constituent.sentence.isEmpty()) {
                mergedSentence(entries, constituent, nSentence)?.let {
                    return toResult(it, TranslationMatchLevel.SENTENCE)
                }
            }
            return paragraphFallback(paragraphEntries)
        }

        // 2) 精确句子（任意段落，优先同段落）
        val bySentence = entries.filter {
            it.sentence.isNotBlank() && nSentence.isNotBlank() && it.sentence == nSentence
        }
        (bySentence.firstOrNull { it.paragraph == nParagraph } ?: bySentence.firstOrNull())
            ?.let { return toResult(it, TranslationMatchLevel.SENTENCE) }

        // 3) 句子重叠（同一段落内互相包含），但必须是**同粒度**的重叠。
        //    **旧档案**（alignerVersion < v7）里存在「2 句英文并成 1 条句对」
        //    （enSentence = "A. B."）时，用户点 B 也会命中 contains —— 但那条译文
        //    是并合句的译文，整条按 SENTENCE 返回就是错标（「长句只翻译了其中一句」
        //    的主诉之一）。查询句只是并合句的片段时不算第 3 级命中，放它继续走
        //    第 5 级：给整段 + PARAGRAPH，UI 有「段级（未定位到句）」文案。
        //    **v7 起英文侧恒为单句**，故该判定只在 [guardsLegacyMergedEnglish] 时启用：
        //    对 v7+ 档案再用游程启发式，会把含缩写点/问号+句号的普通单句误判成并合句，
        //    把同一句的真子串查询降级成整段（金标准 8 条实测）。
        entries.firstOrNull {
            it.sentence.isNotBlank() && nSentence.isNotBlank() &&
                it.paragraph == nParagraph &&
                (it.sentence.contains(nSentence) || nSentence.contains(it.sentence)) &&
                (!guardsLegacyMergedEnglish ||
                    !TranslationMemorySearch.isCrossSentenceFragment(it.pair.enSentence, sentence))
        }?.let { return toResult(it, TranslationMatchLevel.SENTENCE) }

        // 4) 句子级模糊：同章内相似度最高且达阈值的句子。
        if (nSentence.isNotBlank()) {
            val queryTokens = TranslationMemorySearch.tokenSet(nSentence)
            var bestEntry: Entry? = null
            var bestSimilarity = TranslationMemorySearch.FUZZY_MIN_SIMILARITY
            for (entry in entries) {
                if (entry.sentence.isBlank()) continue
                // 不能让 Dice 的去重 token 集绕过第 3 级的旧档案粒度护栏。
                if (guardsLegacyMergedEnglish &&
                    TranslationMemorySearch.isCrossSentenceFragment(entry.pair.enSentence, sentence)
                ) continue
                val similarity = TranslationMemorySearch.similarity(
                    queryTokens,
                    TranslationMemorySearch.tokenSet(entry.sentence)
                )
                if (similarity > bestSimilarity) {
                    bestSimilarity = similarity
                    bestEntry = entry
                }
            }
            bestEntry?.takeIf { it.pair.confidence >= TranslationMemorySearch.MIN_ACCEPT_CONFIDENCE }
                ?.let { return toResult(it, TranslationMatchLevel.SENTENCE) }
        }

        // 5) 兜底：对应段落。这是推断性匹配，粒度只到段——即使命中的是句对
        // 条目，也展示完整 zhParagraph：兜底就是「这段的译文大致是这些」，
        // 单条句对在段落对不上的前提下面临的是错位句，残句比整段更误导
        // （「长句只翻译了其中一句」的主诉之一就是这里）。
        return paragraphFallback(paragraphEntries)
    }

    /** 2:1 对齐会在合并段的句对后紧接两条原段记录。只有能还原该组时才跨记录查句。 */
    private fun mergedSentence(entries: List<Entry>, constituent: Entry, sentence: String): Entry? {
        val position = entries.indexOf(constituent)
        for (start in position - 1..position) {
            val first = entries.getOrNull(start) ?: continue
            val second = entries.getOrNull(start + 1) ?: continue
            if (first.sentence.isNotEmpty() || second.sentence.isNotEmpty()) continue
            val source = first.pair.enParagraph + " " + second.pair.enParagraph
            val previous = entries.getOrNull(start - 1) ?: continue
            if (previous.pair.enParagraph != source || previous.sentence.isEmpty()) continue
            val group = listOf(previous, first, second)
            if (group.any { it.pair.zhChapter != constituent.pair.zhChapter ||
                    it.pair.zhParagraph != constituent.pair.zhParagraph }) continue
            if (SentenceSplitter.split(source).count { TranslationMemorySearch.normalize(it) == sentence } != 1) return null
            return entries.subList(0, start).asReversed()
                .takeWhile { it.pair.enParagraph == source && it.pair.zhChapter == constituent.pair.zhChapter &&
                    it.pair.zhParagraph == constituent.pair.zhParagraph }
                .singleOrNull { it.sentence == sentence && it.pair.zhSentence.isNotBlank() }
        }
        return null
    }

    private fun paragraphFallback(entries: List<Entry>): TranslationLookupResult? =
        entries.firstOrNull()
            ?.takeIf { it.pair.confidence >= TranslationMemorySearch.MIN_ACCEPT_CONFIDENCE }
            ?.let { toResult(it, TranslationMatchLevel.PARAGRAPH) }

    private fun build(): Map<Int, List<Entry>> {
        // 同一段落的多条句对共享同一份归一化文本。
        val paragraphCache = HashMap<String, String>()
        return memory.pairs
            .withIndex()
            .groupBy { it.value.enChapter }
            .mapValues { (_, indexed) ->
                indexed.map { (index, pair) ->
                    Entry(
                        pair = pair,
                        pairIndex = index,
                        sentence = TranslationMemorySearch.normalize(pair.enSentence),
                        paragraph = paragraphCache.getOrPut(pair.enParagraph) {
                            TranslationMemorySearch.normalize(pair.enParagraph)
                        }
                    )
                }
            }
    }

    private fun toResult(entry: Entry, level: TranslationMatchLevel): TranslationLookupResult {
        val pair = entry.pair
        return TranslationLookupResult(
            translationTitle = memory.translationTitle,
            english = pair.enSentence.ifBlank { pair.enParagraph },
            chinese = if (level == TranslationMatchLevel.PARAGRAPH) pair.zhParagraph
                else pair.zhSentence.ifBlank { pair.zhParagraph },
            chineseParagraph = pair.zhParagraph,
            matchLevel = level,
            confidence = pair.confidence,
            pairIndex = entry.pairIndex,
            englishParagraph = pair.enParagraph
        )
    }
}

/**
 * 归一化与相似度工具（纯函数，可单测），外加一个「一次性查询」便捷入口。
 *
 * 归一化统一处理「抽取端 vs WebView 端」的差异：折叠空白、弯引号→直引号、
 * 破折号统一、标点转空格、小写。
 */
object TranslationMemorySearch {

    /** 推断类匹配（模糊句 / 段落兜底）低于该置信度视为不可靠，宁可返回 null。 */
    const val MIN_ACCEPT_CONFIDENCE = 0.30f

    /** 句子级模糊匹配的最低相似度；低于阈值宁可走段落兜底也不误配。 */
    const val FUZZY_MIN_SIMILARITY = 0.85

    private val WHITESPACE = Regex("\\s+")
    private val PUNCTUATION = Regex("[.,!?;:，。！？；：…、·•]+")
    private val NON_TOKEN = Regex("[^a-z0-9']+")

    /** 一次性查询：建索引后立刻查。频繁点词请复用 [TranslationMemoryIndex]。 */
    fun lookup(
        memory: TranslationMemory,
        chapterIndex: Int,
        sentence: String,
        paragraph: String
    ): TranslationLookupResult? =
        TranslationMemoryIndex(memory).lookup(chapterIndex, sentence, paragraph)

    fun normalize(s: String): String = s.trim()
        .replace(WHITESPACE, " ")
        .replace('‘', '\'')
        .replace('’', '\'')
        .replace('“', '"')
        .replace('”', '"')
        .replace('—', '-')
        .replace('–', '-')
        .replace(PUNCTUATION, " ")
        .replace(WHITESPACE, " ")
        .trim()
        .lowercase()

    /** token 级相似度（Dice），0..1；空任一侧返回 0。 */
    fun sentenceSimilarity(a: String, b: String): Double =
        similarity(tokenSet(normalize(a)), tokenSet(normalize(b)))

    fun similarity(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val intersection = if (a.size <= b.size) a.count { it in b } else b.count { it in a }
        return 2.0 * intersection / (a.size + b.size)
    }

    /** 已归一化文本 → token 集合。 */
    fun tokenSet(normalized: String): Set<String> = normalized
        .split(NON_TOKEN)
        .mapNotNullTo(LinkedHashSet()) { token ->
            token.trim('\'').takeIf { it.isNotBlank() }
        }

    /**
     * 英文句末终止符，与 [com.linguareader.shared.tts.SentenceSplitter] 的
     * `terminators` 英文子集**保持一致**（`.` `!` `?` `…`）：
     * 那边是分句权威，改动终止符集合时必须同步这里，别另立一套。
     */
    private val ENGLISH_TERMINATORS = setOf('.', '!', '?', '…')

    /**
     * 终止符**游程**数。连续终止符算一个句界（`?!` 是一个句界、`...` 是一个省略号），
     * 口径与 [com.linguareader.shared.tts.SentenceSplitter] 的「a run of terminators
     * is one boundary」一致——否则 `"Go?!"` 会被数成两句。
     */
    internal fun terminatorRuns(text: String): Int {
        var runs = 0
        var inRun = false
        for (char in text) {
            if (char in ENGLISH_TERMINATORS) {
                if (!inRun) {
                    runs++
                    inRun = true
                }
            } else {
                inRun = false
            }
        }
        return runs
    }

    /**
     * 第 3 级（同段落内 `contains` 重叠）的**同粒度护栏**：库中句本身是并合句
     * （`"A. B."` 这类由 ≥2 个句界组成的 enSentence），而查询句只覆盖其中一部分
     * （`"B."`）时返回 true —— 查询句只是并合句的片段，不能拿并合译文按句级返回。
     *
     * 判据是「终止符游程数」而非「真实分句数」：后者会把 `"A. B."` 当成一个
     * 缩写点号串（`SentenceSplitter` 的 spaced-initials 保护）而漏掉正是本护栏要挡的
     * 形态。代价是 `"Mr. Smith left."` 这类含缩写的单句也会被数成 2 —— 但这类误判
     * 只在查询句本身是**真子串**时才会发生，结果是降级为整段译文，符合本类
     * 「宁可不高亮，不可错标」的取舍。
     *
     * 纯函数，参数都应当是**未归一化**的原文（[normalize] 会把终止符抹成空格）。
     *
     * **只用于 v7 之前的旧档案**（判据 [TranslationAligner.EN_SINGLE_SENTENCE_SINCE]，调用点
     * 见 [TranslationMemoryIndex.lookup] 第 3、4 级）：v7 起落盘英文侧恒为单句，本启发式对
     * v7+ 档案只会误伤普通单句。
     */
    fun isCrossSentenceFragment(stored: String, query: String): Boolean {
        val storedRuns = terminatorRuns(stored)
        if (storedRuns < 2) return false
        return terminatorRuns(query) < storedRuns
    }
}
