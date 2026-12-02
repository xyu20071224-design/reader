package com.linguareader.shared.importer

import org.jsoup.nodes.Element
import kotlin.math.roundToInt

private data class ChartSeries(
    val name: String,
    val categories: Map<Int, String>,
    val values: Map<Int, String>,
    val cachedCount: Int
)
private val colors = listOf("#20639b", "#b55416", "#227443", "#864c91", "#9d344f", "#496973")

private fun cachePoints(part: Element?): Map<Int, String> = part?.select("*|pt")?.mapNotNull { point ->
    val index = point.value("idx").toIntOrNull()?.takeIf { it >= 0 } ?: return@mapNotNull null
    point.child("v")?.text()?.let { index to it }
}?.toMap().orEmpty()

/** Prefer author-supplied preview artwork. Word's locally cached values also remain available as text. */
internal fun docxChart(chart: Element?, description: String, preview: String): String {
    val chartContent = chart?.selectFirst("*|chart")
    val titleElement = chartContent?.child("title")
    val title = titleElement?.select("*|t")?.joinToString(" ") { it.text() }.orEmpty()
        .ifBlank { titleElement?.selectFirst("*|v")?.text().orEmpty() }
    val plot = chartContent?.child("plotArea")
    val groups = plot?.children()?.filter { it.localName.endsWith("Chart") }.orEmpty()
    val series = groups.flatMap { group ->
        group.children().filter { it.localName == "ser" }.map { ser ->
            val categoryPart = ser.child("cat") ?: ser.child("xVal")
            val valuePart = ser.child("val") ?: ser.child("yVal")
            val name = ser.child("tx")?.selectFirst("*|v")?.text().orEmpty()
            val count = listOfNotNull(categoryPart, valuePart).maxOfOrNull { part ->
                part.selectFirst("*|ptCount")?.value("val")?.toIntOrNull()?.coerceAtLeast(0) ?: 0
            } ?: 0
            ChartSeries(name, cachePoints(categoryPart), cachePoints(valuePart), count)
        }
    }
    val label = title.ifBlank { description }.ifBlank { "Chart" }
    val graphic = if (preview.isNotEmpty()) preview else groups.singleOrNull()?.let {
        chartGraphic(it, plot, chartContent, series, label)
    }.orEmpty()
    return buildString {
        append("<figure><figcaption>").append(escapeHtml(label)).append("</figcaption>")
        if (description.isNotBlank() && description != label) append("<p>").append(escapeHtml(description)).append("</p>")
        append(graphic)
        for ((seriesIndex, item) in series.withIndex()) {
            if (item.values.isEmpty()) continue
            append("<table>")
            if (item.name.isNotBlank() || series.size > 1) {
                append("<caption")
                if (graphic.startsWith("<svg")) append(" style=\"border-inline-start:0.35em solid ").append(colors[seriesIndex]).append("\"")
                append(">").append(escapeHtml(item.name.ifBlank { (seriesIndex + 1).toString() })).append("</caption>")
            }
            for (index in (item.categories.keys + item.values.keys).sorted()) {
                append("<tr><th>").append(escapeHtml(item.categories[index] ?: (index.toLong() + 1).toString()))
                append("</th><td>").append(escapeHtml(item.values[index].orEmpty())).append("</td></tr>")
            }
            append("</table>")
        }
        if (graphic.isEmpty() && series.none { it.values.isNotEmpty() } && description.isBlank()) {
            append("<p>图表未附预览或缓存数值。 / No chart preview or cached values.</p>")
        }
        append("</figure>")
    }
}

private fun chartGraphic(group: Element, plot: Element?, chart: Element?, data: List<ChartSeries>, label: String): String {
    if (group.localName !in setOf("barChart", "lineChart") || data.size !in 1..colors.size) return ""
    if (group.child("grouping")?.value("val") in setOf("stacked", "percentStacked")) return ""
    // Custom axis limits, logarithmic/date axes and fitted curves need a full chart renderer.
    // Keep the source values in all of these cases.
    if (plot?.selectFirst("*|logBase, *|dateAx, *|scaling > *|min, *|scaling > *|max, *|multiLvlStrRef, *|trendline, *|errBars") != null) return ""
    if (plot?.select("*|orientation")?.any { it.value("val") == "maxMin" } == true) return ""
    if (group.select("*|smooth").any { it.value("val").let { value -> value.isBlank() || value == "1" || value == "true" } }) return ""
    val last = data.maxOf { maxOf(it.cachedCount - 1, it.categories.keys.maxOrNull() ?: -1, it.values.keys.maxOrNull() ?: -1) }
    if (last !in 0..239 || (last + 1) * data.size > 720) return ""
    val numbers = data.map { item -> item.values.mapValues { it.value.toDoubleOrNull()?.takeIf(Double::isFinite) } }
    val finite = numbers.flatMap { it.values.filterNotNull() }
    if (finite.isEmpty()) return ""
    val low = minOf(0.0, finite.min())
    val high = maxOf(0.0, finite.max()).let { if (it == low) low + 1.0 else it }
    if (!(high - low).isFinite()) return ""
    val span = high - low
    val line = group.localName == "lineChart"
    val horizontal = !line && group.child("barDir")?.value("val") == "bar"
    val blank = chart?.child("dispBlanksAs")?.value("val")
    val left = if (horizontal) 95 else 54
    val right = 452
    val top = 16
    val bottom = 172
    val count = last + 1
    if (!line && count * data.size > (if (horizontal) bottom - top else right - left)) return ""
    val step = (if (horizontal) bottom - top else right - left).toDouble() / count
    fun category(index: Int) = ((if (horizontal) top else left) + (index + 0.5) * step).roundToInt()
    fun axis(value: Double): Int {
        val scaled = (value - low) / span
        return (if (horizontal) left + scaled * (right - left) else bottom - scaled * (bottom - top)).roundToInt()
    }
    return buildString {
        append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"460\" height=\"204\" viewBox=\"0 0 460 204\" style=\"width:100%;height:auto\" role=\"img\" aria-label=\"")
        append(escapeHtml(label)).append("\"><title>").append(escapeHtml(label)).append("</title><rect width=\"460\" height=\"204\" fill=\"white\"/>")
        fun textAt(x: Int, y: Int, text: String, anchor: String) {
            append("<text x=\"$x\" y=\"$y\" text-anchor=\"$anchor\" font-size=\"11\" fill=\"#253340\">")
            append(escapeHtml(text)).append("</text>")
        }
        val zero = axis(0.0)
        val rule = if (horizontal) "M$zero,$top V$bottom" else "M$left,$zero H$right"
        append("<path d=\"$rule\" stroke=\"#61707c\" fill=\"none\"/>")
        fun shortValue(v: Double) = v.toString().removeSuffix(".0")
        if (horizontal) {
            textAt(left, bottom + 20, shortValue(low), "start")
            textAt(right, bottom + 20, shortValue(high), "end")
        } else {
            textAt(left - 5, top + 4, shortValue(high), "end")
            textAt(left - 5, bottom, shortValue(low), "end")
        }
        for (i in 0..last) {
            if (i % ((count + 3) / 4) != 0 && i != last) continue
            val categoryLabel = data.firstNotNullOfOrNull { it.categories[i] } ?: (i + 1).toString()
            val name = if (categoryLabel.length > 12) categoryLabel.take(11) + "…" else categoryLabel
            if (horizontal) textAt(left - 5, category(i) + 4, name, "end")
            else textAt(category(i), bottom + 20, name, "middle")
        }
        for ((seriesIndex, values) in numbers.withIndex()) {
            val color = colors[seriesIndex]
            val path = StringBuilder()
            var startLine = true
            val barWidth = (step * 0.82 / data.size).coerceAtLeast(0.1)
            for (i in 0..last) {
                val missing = data[seriesIndex].values[i].isNullOrBlank()
                val value = values[i] ?: if (missing && blank == "zero") 0.0 else null
                if (value == null) {
                    if (!missing || blank != "span") startLine = true
                    continue
                }
                val pos = category(i)
                val end = axis(value)
                if (line) {
                    path.append(if (startLine) "M" else "L").append(pos).append(',').append(end)
                    startLine = false
                    append("<circle cx=\"$pos\" cy=\"$end\" r=\"2\" fill=\"$color\"/>")
                } else {
                    val slot = (pos - step * 0.41 + seriesIndex * barWidth).roundToInt()
                    val extent = kotlin.math.abs(end - zero)
                    val width = barWidth.roundToInt().coerceAtLeast(1)
                    val start = minOf(zero, end)
                    if (horizontal) append("<rect x=\"$start\" y=\"$slot\" width=\"$extent\" height=\"$width\" fill=\"$color\"/>")
                    else append("<rect x=\"$slot\" y=\"$start\" width=\"$width\" height=\"$extent\" fill=\"$color\"/>")
                }
            }
            if (path.isNotEmpty()) append("<path d=\"$path\" stroke=\"$color\" stroke-width=\"2\" fill=\"none\"/>")
        }
        append("</svg>")
    }
}
