package com.linguareader.shared.importer

import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DocxChartTest {
    private fun figure(kind: String, grouping: String = "", preview: String = ""): org.jsoup.nodes.Document {
        fun point(index: Int, value: String) = """<c:pt idx="$index"><c:v>$value</c:v></c:pt>"""
        val categories = listOf("Jan", "Feb", "Mar").mapIndexed(::point).joinToString("")
        val values = point(0, "-3") + point(2, "6")
        val xml = """<c:chartSpace xmlns:c="c"><c:chart><c:plotArea><c:$kind>
            <c:grouping val="$grouping"/>${if (kind == "barChart") """<c:barDir val="bar"/>""" else ""}<c:ser><c:tx><c:v>Count</c:v></c:tx>
            <c:cat><c:strLit>$categories</c:strLit></c:cat><c:val><c:numLit>$values</c:numLit></c:val>
            </c:ser></c:$kind></c:plotArea></c:chart></c:chartSpace>"""
        val chart = Jsoup.parse(xml, "", Parser.xmlParser())
        return Jsoup.parse(docxChart(chart, "Monthly totals", preview), "", Parser.xmlParser())
    }

    @Test fun horizontalBarsShareAZeroBaselineAndKeepSourceValues() {
        val result = figure("barChart", "clustered")
        assertEquals("Monthly totals", result.selectFirst("svg")?.attr("aria-label"))
        val bars = result.select("svg rect").drop(1)
        assertEquals(2, bars.size)
        val endOfNegative = bars[0].attr("x").toInt() + bars[0].attr("width").toInt()
        assertEquals(endOfNegative, bars[1].attr("x").toInt())
        assertTrue(bars[1].attr("width").toInt() > bars[0].attr("width").toInt())
        assertEquals(listOf("Jan", "Feb", "Mar"), result.select("tr > th").eachText())
        assertEquals(listOf("-3", "", "6"), result.select("tr > td").map { it.text() })
    }

    @Test fun missingLineValueLeavesAGapAndComplexChartsUseSourceTable() {
        val line = figure("lineChart")
        assertEquals(2, line.select("circle").size)
        val path = line.selectFirst("path[stroke-width]")!!.attr("d")
        assertEquals(2, path.count { it == 'M' })
        assertTrue('L' !in path)
        for (chart in listOf(figure("barChart", "stacked"), figure("pieChart"))) {
            assertTrue(chart.select("svg").isEmpty())
            assertEquals(3, chart.select("table tr").size)
        }
        val preview = figure("lineChart", preview = """<img src="preview.png" alt=""/>""")
        assertTrue(preview.select("svg").isEmpty())
        assertEquals("preview.png", preview.selectFirst("img")?.attr("src"))
        assertEquals(3, preview.select("tr").size)
    }
}
