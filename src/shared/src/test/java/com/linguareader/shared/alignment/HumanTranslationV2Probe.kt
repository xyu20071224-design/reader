package com.linguareader.shared.alignment

import com.linguareader.shared.translation.MeaningIndex
import com.linguareader.shared.translation.TranslationAligner
import org.json.JSONObject
import org.junit.Test
import java.io.File

/**
 * **真人出版译本实测**：用用户提供的《魔戒首部曲：魔戒現身（全新修訂譯本）》
 * 跑生产链路 [TranslationAligner]，衡量三件事：
 *
 *  1. **覆盖率** —— 多少英文句真的配上了中文句（配不上的即 UNALIGNED）
 *  2. **置信度分布** —— 配上的是「有把握」还是「硬凑」
 *  3. **鲁棒性** —— 真译本没有 P3 侧车、是繁体、用「」引号、有大量 `；`，
 *     算法能不能不崩地处理
 *
 * 与 AI 译本评测（`FullBookAcceptanceProbe`）的关键区别：**这份语料没有构造性
 * 句界**，走的是分句器推断路径 —— 也就是生产上导入任意出版译本的默认路径。
 *
 * 输出 `artifacts/human-zh-v2/alignment_pairs.json` 供后续抽样审计
 * （审计只取短样本，只见 snippet，不落全文）。
 */
class HumanTranslationV2Probe {

    private fun repoRoot(): File? {
        var dir: File? = File(System.getProperty("user.dir"))
        while (dir != null && !File(dir, "artifacts/human-zh-v2/zh_chapters.json").isFile) {
            dir = dir.parentFile
        }
        return dir
    }

    private fun norm(s: String) = s.filterNot { it.isWhitespace() }

    @Test
    fun measure() {
        val repo = repoRoot() ?: run {
            println("[human-v2] SKIP: 语料缺失"); return
        }
        val enFile = File(repo, "artifacts/ai-full/book_paragraphs.json")
        val zhFile = File(repo, "artifacts/human-zh-v2/zh_chapters.json")
        if (!enFile.isFile || !zhFile.isFile) {
            println("[human-v2] SKIP: 需要 book_paragraphs.json + zh_chapters.json"); return
        }

        // ---- 英文侧：按章取段落 ----
        val enRoot = JSONObject(enFile.readText(Charsets.UTF_8))
        val enChs = enRoot.getJSONArray("chapters")
        val enByIndex = HashMap<Int, List<String>>()
        for (i in 0 until enChs.length()) {
            val c = enChs.getJSONObject(i)
            val ps = c.getJSONArray("paragraphs")
            enByIndex[c.getInt("index")] = (0 until ps.length()).map { ps.getString(it) }
        }

        // ---- 中文侧 ----
        val zhRoot = JSONObject(zhFile.readText(Charsets.UTF_8))
        val zhChs = zhRoot.getJSONArray("chapters")
        val zhList = (0 until zhChs.length()).map { i ->
            val c = zhChs.getJSONObject(i)
            val ps = c.getJSONArray("paragraphs")
            (0 until ps.length()).map { ps.getString(it) }
        }

        // ---- 章节配对（序章 + Book One 12 章 + Book Two 10 章）----
        val mapping = ArrayList<Pair<Int, Int>>()   // enIndex to zhIndex
        mapping += 9 to 5
        for (k in 0 until 12) mapping += (12 + k) to (6 + k)
        for (k in 0 until 10) mapping += (25 + k) to (18 + k)

        val enChapters = ArrayList<List<String>>()
        val zhChapters = ArrayList<List<String>>()
        val labels = ArrayList<String>()
        for ((en, zh) in mapping) {
            val e = enByIndex[en] ?: continue
            val z = zhList.getOrNull(zh) ?: continue
            if (e.isEmpty() || z.isEmpty()) continue
            enChapters += e
            zhChapters += z
            labels += "en$en/zh$zh"
        }
        val enParas = enChapters.sumOf { it.size }
        val zhParas = zhChapters.sumOf { it.size }
        println("[human-v2] 章对=${enChapters.size} 英段=$enParas 中段=$zhParas")

        // ---- 词义锚点（ECDICT）----
        val ecdict = EcdictProvider.load(repo)
        val meaning: MeaningIndex? = ecdict?.let { p ->
            object : MeaningIndex {
                override fun phrasesOf(word: String): Set<String> =
                    p.chineseCandidates(word).flatMap { EcdictProvider.parseGlosses(it) }.toSet()
            }
        }
        println("[human-v2] ECDICT=" + (ecdict?.entryCount ?: 0))

        // ---- 生产口径：出版译本 = 保留 `；` 作句界 ----
        val started = System.currentTimeMillis()
        val pairs = TranslationAligner.align(
            enChapters, zhChapters, meaning,
            TranslationAligner.ZhSplitPolicy.forAiTranslation(isAiTranslation = false)
        )
        val elapsed = System.currentTimeMillis() - started

        // ---- 覆盖：英文句有多少进了结果 ----
        val enSentTotal = LinkedHashSet<String>()
        for (ch in enChapters) for (p in ch) {
            com.linguareader.shared.tts.SentenceSplitter.split(p)
                .filter { s -> s.any { it.isLetterOrDigit() } }
                .forEach { enSentTotal += norm(it) }
        }
        val got = HashMap<String, String>()
        for (p in pairs) {
            val k = norm(p.enSentence)
            if (k.isNotEmpty() && !got.containsKey(k)) got[k] = norm(p.zhSentence)
        }
        val covered = enSentTotal.count { got.containsKey(it) }
        val covRate = if (enSentTotal.isEmpty()) 0.0 else covered * 100.0 / enSentTotal.size

        // ---- 置信度分布 ----
        val buckets = intArrayOf(0, 0, 0, 0, 0)
        for (p in pairs) {
            val i = when {
                p.confidence >= 0.85f -> 0
                p.confidence >= 0.70f -> 1
                p.confidence >= 0.55f -> 2
                p.confidence >= 0.40f -> 3
                else -> 4
            }
            buckets[i]++
        }
        val n = pairs.size.coerceAtLeast(1)

        println()
        println("=== 真人出版译本（繁体・「」引号・保留 `；` 口径）===")
        println("  句对=${pairs.size}  耗时=${elapsed}ms")
        println("  英文句=${enSentTotal.size}  配上=$covered  覆盖率=${"%.2f".format(covRate)}%")
        println("  置信度分布：")
        val names = arrayOf(">=0.85", "0.70-0.85", "0.55-0.70", "0.40-0.55", "<0.40")
        for (i in 0 until 5) {
            println("    %-10s %6d  %5.1f%%".format(names[i], buckets[i], buckets[i] * 100.0 / n))
        }
        println("  平均置信度=${"%.3f".format(pairs.map { it.confidence }.average())}")

        // ---- 落盘供抽样审计（仅记录短句，供逐条核对）----
        val out = File(repo, "artifacts/human-zh-v2/alignment_pairs.json")
        out.parentFile?.mkdirs()
        val arr = org.json.JSONArray()
        for (p in pairs) {
            arr.put(
                JSONObject()
                    .put("ci", p.enChapter)
                    .put("en", p.enSentence)
                    .put("zh", p.zhSentence)
                    .put("c", p.confidence.toDouble())
            )
        }
        // 没配上的英文句（UNALIGNED）：这些是「无答案」，要单独审计是否诚实
        val missingArr = org.json.JSONArray()
        for (s in enSentTotal) if (!got.containsKey(s)) missingArr.put(s)

        val root = JSONObject()
            .put("pairs", arr)
            .put("missing", missingArr)
            .put("totalPairs", pairs.size)
            .put("enSentences", enSentTotal.size)
            .put("covered", covered)
            .put("coveragePct", covRate)
            .put("elapsedMs", elapsed)
        out.writeText(root.toString())
        println("  已写 ${out.absolutePath}（${arr.length()} 对 / 缺 ${missingArr.length()} 句）")

        // ================= 生产忠实模式 =================
        // 上一轮用的是**手工章节映射**（最好情况）。真实导入时没人告诉算法哪章对哪章：
        // 英文书 47 章（含附录/前言）、中译本 28 章，全由章节 DP 自己配。
        // 这一点必须单独测——否则报告会高估真实体验。
        val allEn = enChs.length().let { n ->
            (0 until n).map { enChs.getJSONObject(it) }
                .filter { it.getJSONArray("paragraphs").length() > 0 }
                .sortedBy { it.getInt("index") }
                .map { c ->
                    val ps = c.getJSONArray("paragraphs")
                    (0 until ps.length()).map { ps.getString(it) }
                }
        }
        val allZh = zhList.filter { it.isNotEmpty() }

        val t2 = System.currentTimeMillis()
        val pairs2 = TranslationAligner.align(
            allEn, allZh, meaning,
            TranslationAligner.ZhSplitPolicy.forAiTranslation(isAiTranslation = false)
        )
        val e2 = System.currentTimeMillis() - t2

        val enTotal2 = LinkedHashSet<String>()
        for (ch in allEn) for (p in ch) {
            com.linguareader.shared.tts.SentenceSplitter.split(p)
                .filter { s -> s.any { it.isLetterOrDigit() } }
                .forEach { enTotal2 += norm(it) }
        }
        val got2 = HashMap<String, String>()
        for (p in pairs2) {
            val k = norm(p.enSentence)
            if (k.isNotEmpty() && !got2.containsKey(k)) got2[k] = norm(p.zhSentence)
        }
        val cov2 = enTotal2.count { got2.containsKey(it) }
        println()
        println("=== 生产忠实模式（不提供章节映射，章节 DP 自理）===")
        println("  英文章=${allEn.size} 中文章=${allZh.size}")
        println("  句对=${pairs2.size} 耗时=${e2}ms")
        println("  英文句=${enTotal2.size} 配上=$cov2 覆盖率=${
            "%.2f".format(cov2 * 100.0 / enTotal2.size.coerceAtLeast(1))}%")
        println("  对比手工映射的覆盖率=${"%.2f".format(covRate)}%")
    }
}
