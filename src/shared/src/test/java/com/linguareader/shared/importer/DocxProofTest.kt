package com.linguareader.shared.importer

import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DocxProofTest {
    private fun table(vararg rows: String): String {
        val raw = rows.joinToString("", "<tbl>", "</tbl>") { row ->
            row.split('|').joinToString("", "<tr>", "</tr>") { "<tc><p>$it</p></tc>" }
        }
        val table = Jsoup.parse(raw, "", Parser.xmlParser()).selectFirst("tbl")!!
        return docxTable(table) { it.html() }
    }

    @Test fun truthTablesSplitOnlyAtConsistentGapsAndKeepTheOriginalTruthValues() {
        val cases = listOf(
            listOf("    p       q|p → q", "T   T|T", "T   F|F", "F   T|T", "F   F|T"),
            listOf("  p     q|       p 且 q", "T   T|T", "T   F|F", "F   T|F", "F   F|F"),
            listOf("   p     |        非p ", "  T |  F", "  F | T"),
            listOf("  p   q|p 或 q         p → q          p当且仅当q", "  T   T|  T              T                 T",
                "T   F|T              F                 F", "F   T|T              T                 F", "F   F|F              T                 T"),
            listOf("  p    q|  非p|       （非p）→ q", "T    T|F|T", "T    F|F|T", "F    T|T|T", "F    F|T|F")
        )
        for (rows in cases) {
            val actual = Jsoup.parse(table(*rows.toTypedArray())).select("table.lr-truth tr")
            assertEquals(rows.size, actual.size)
            rows.forEachIndexed { i, row ->
                val cells = actual[i].select(if (i == 0) "th > p" else "td > p")
                val expected = row.split('|').flatMap { it.trim().split(Regex(" {2,}")) }
                assertEquals(expected, cells.map { it.text() })
            }
        }
    }

    @Test fun leavesOrdinaryTablesInconsistentRowsAndEmbeddedMediaAlone() {
        val ordinary = listOf(
            listOf("姓名|结果", "A|T", "B|F"),
            listOf("A|B", "T|T", "F|F"),
            listOf("p   q|p → q", "T   T|T", "T   F|F", "F   T|T", "F|T"),
            listOf("p|非p", "T|<img src=\"x\"/>F", "F|T")
        )
        for (rows in ordinary) assertTrue(table(*rows.toTypedArray()).startsWith("<table>"))
    }

    @Test fun keepsEmphasisBalancedWhenAWordRunSpansLogicalColumns() {
        val html = table("<em>p    q</em>|<strong>p → q</strong>", "<em>T   T</em>|T",
            "T   F|F", "F   T|T", "F   F|T")
        val parsed = Jsoup.parse(html)
        assertEquals(listOf("p", "q"), parsed.select("th em").eachText())
        assertEquals(listOf("T", "T"), parsed.select("td em").eachText())
        assertEquals("p → q", parsed.selectFirst("th strong")!!.text())
    }

    private fun lines(vararg rows: String) = rows.joinToString("\n") { "<p>$it</p>" }

    @Test fun proofsKeepRowsAndArrangeSideBySideInferencesInMatchingColumns() {
        val original = lines("1）∧-引入（∧I）", "    φ   ψ", "———", "    φ ∧ ψ", "这个规则有效。",
            "φ ∧ ψ              φ ∧ ψ", "———     和     ———", "  φ                 ψ",
            "7）双重否定规则", "¬¬φ                  φ", "——  消去           ——  引入", " φ                  ¬¬φ  ")
        val doc = Jsoup.parse(formatDocxProofs(original))
        assertEquals(Jsoup.parse(original).select("p").eachText(), doc.select("p").eachText())
        assertEquals(3, doc.select(".lr-proof").size)
        assertEquals("φ   ψ", doc.selectFirst(".lr-proof p")!!.wholeText())
        assertEquals(6, doc.select(".lr-pair").size)
        assertEquals(listOf("———", "和", "———"), doc.select(".lr-pair")[1].select("span").eachText())
        assertEquals(listOf("φ", "¬¬φ"), doc.select(".lr-pair").last()!!.select("span").eachText())
    }

    @Test fun proofChainsAndNoPremiseRulesKeepMathAndDoNotAbsorbAdjacentProse() {
        val original = lines("上一段。", "[φ]", "┇", "ψ", "———", "φ → ψ", "———— （条件证明）",
            "<em>P</em> → Q", "这是下一段。", "————", "φ ∨ ¬φ", "后文。")
        val doc = Jsoup.parse(formatDocxProofs(original))
        assertEquals(listOf("上一段。", "这是下一段。", "后文。"), doc.select("body > p").eachText())
        assertEquals(listOf(7, 2), doc.select(".lr-proof").map { it.select("p").size })
        assertEquals("P", doc.selectFirst(".lr-proof em")!!.text())
    }

    @Test fun ordinarySeparatorsAndNonParagraphsAreUntouched() {
        val text = lines("普通段落。", "————", "下一节", "a    b", "———", "another line of prose") +
            "\n<table><tr><td><p>———</p></td></tr></table>\n"
        assertEquals(text, formatDocxProofs(text))
    }

    @Test fun mathSpansAndWordTabsRemainReadableInsideProofs() {
        val tab = "&#160;".repeat(4)
        val original = lines("<span class=\"lr-docx-math\">ϕ</span>${tab}ψ", "———", "ϕ ∧ ψ")
        val doc = Jsoup.parse(formatDocxProofs(original))
        assertEquals(3, doc.select(".lr-proof p").size)
        assertEquals("ϕ", doc.selectFirst(".lr-proof .lr-docx-math")!!.text())
        assertEquals("ϕ ψ", doc.selectFirst(".lr-proof p")!!.text())
    }
}
