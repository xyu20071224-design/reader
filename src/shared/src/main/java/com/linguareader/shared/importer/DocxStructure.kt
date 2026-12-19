package com.linguareader.shared.importer

import org.jsoup.nodes.Element

/** Resolve Word's numbering definitions rather than guessing list items from their prose. */
internal class DocxNumbering(xml: Element?, private val styles: Map<String, Element>) {
    private val definitions = xml?.select("*|abstractNum")?.associateBy { it.value("abstractNumId") }.orEmpty()
    private val instances = xml?.select("*|num")?.associateBy { it.value("numId") }.orEmpty()
    private val counters = mutableMapOf<String, IntArray>()

    fun label(properties: Element): String {
        val direct = properties.child("numPr")
        var styleId = properties.child("pStyle")?.value("val").orEmpty()
        var inherited: Element? = null
        val visited = mutableSetOf<String>()
        while (styleId.isNotEmpty() && inherited == null && visited.add(styleId)) {
            val style = styles[styleId] ?: break
            inherited = style.child("pPr")?.child("numPr")
            styleId = style.child("basedOn")?.value("val").orEmpty()
        }
        val id = direct?.child("numId")?.value("val") ?: inherited?.child("numId")?.value("val") ?: return ""
        val instance = instances[id] ?: return ""
        val definition = definitions[instance.child("abstractNumId")?.value("val")] ?: return ""
        val level = (direct?.child("ilvl")?.value("val") ?: inherited?.child("ilvl")?.value("val"))
            ?.toIntOrNull() ?: 0
        if (level !in 0..8) return ""
        fun overrideAt(i: Int) = instance.children().firstOrNull { it.localName == "lvlOverride" && it.value("ilvl") == i.toString() }
        fun config(i: Int) = overrideAt(i)?.child("lvl") ?: definition.children().firstOrNull {
            it.localName == "lvl" && it.value("ilvl") == i.toString()
        }
        fun start(i: Int) = (overrideAt(i)?.child("startOverride") ?: config(i)?.child("start"))?.value("val")?.toIntOrNull() ?: 1
        val spec = config(level) ?: return ""
        val values = counters.getOrPut(id) { IntArray(9) { Int.MIN_VALUE } }
        for (i in 0 until level) if (values[i] == Int.MIN_VALUE) values[i] = start(i)
        values[level] = if (values[level] == Int.MIN_VALUE) start(level) else values[level] + 1
        for (i in level + 1..8) {
            val restart = config(i)?.child("lvlRestart")?.value("val")?.toIntOrNull() ?: i
            if (restart != 0 && level < restart) values[i] = Int.MIN_VALUE
        }
        val template = spec.child("lvlText")?.value("val") ?: "%" + (level + 1) + "."
        val label = placeholder.replace(template) { match ->
            val i = match.groupValues[1].toInt() - 1
            number(if (values[i] == Int.MIN_VALUE) start(i) else values[i], config(i)?.child("numFmt")?.value("val"))
        }
        val suffix = if (spec.child("suff")?.value("val") == "nothing") "" else " "
        return escapeHtml(label) + suffix
    }

    private fun number(value: Int, format: String?): String {
        if (value < 1) return value.toString()
        return when (format) {
            "upperLetter", "lowerLetter" -> {
                var n = value
                val letters = buildString {
                    while (n > 0) { append('A' + (n - 1) % 26); n = (n - 1) / 26 }
                }.reversed()
                if (format == "lowerLetter") letters.lowercase() else letters
            }
            "upperRoman", "lowerRoman" -> {
                if (value > 3999) return value.toString()
                var n = value
                val roman = buildString {
                    for ((magnitude, symbol) in romans) while (n >= magnitude) { append(symbol); n -= magnitude }
                }
                if (format == "lowerRoman") roman.lowercase() else roman
            }
            "decimalZero" -> value.toString().padStart(2, '0')
            "none" -> ""
            else -> value.toString()
        }
    }

    private companion object {
        val placeholder = Regex("%([1-9])")
        val romans = listOf(1000 to "M", 900 to "CM", 500 to "D", 400 to "CD", 100 to "C", 90 to "XC",
            50 to "L", 40 to "XL", 10 to "X", 9 to "IX", 5 to "V", 4 to "IV", 1 to "I")
    }
}

private class WordCell(val text: String, val width: Int, val heading: Boolean, var height: Int = 1)

private val truthOperator = Regex("[¬∧∨→↔⇒⇔⊃≡⊕∼~∣]|且|或|非|当且仅当")
private val truthGap = Regex("[ \\u00a0]{2,}")
private val truthValue = Regex("[TFＴＦ]")

/**
 * A Word cell may hold several truth-table columns aligned with spaces. Accept only
 * a complete enumeration of inputs, with the same logical widths in every row.
 * Never infer or recompute results, even for a table containing an author's error.
 */
private fun truthTable(rows: List<List<WordCell>>): String? {
    val inputs = when (rows.size) {
        3 -> 1
        5 -> 2
        9 -> 3
        17 -> 4
        else -> return null
    }
    val widths = mutableListOf<Int>()
    val combinations = mutableSetOf<String>()
    val split = rows.mapIndexed { i, row ->
        if (row.size !in 1..16 || row.size != rows.first().size) return null
        val columns = row.flatMapIndexed { j, cell ->
            if (cell.width != 1 || cell.height != 1 || !cell.text.startsWith("<p>") || !cell.text.endsWith("</p>")) return null
            val text = cell.text.removeSurrounding("<p>", "</p>").replace("&#160;", " ").trim()
            if (text.length !in 1..512 || '<' in docxInlineTag.replace(text, "")) return null
            val parts = splitDocxColumns(text, truthGap)
            if (parts.isEmpty()) return null
            if (i == 0) widths.add(parts.size) else if (parts.size != widths[j]) return null
            parts
        }
        if (columns.size !in (inputs + 1)..16) return null
        val plain = columns.map { docxInlineTag.replace(it, "").trim() }
        if (i == 0) {
            if (plain.any { it.isEmpty() } || plain.drop(inputs).none(truthOperator::containsMatchIn)) return null
        } else {
            if (!plain.all(truthValue::matches)) return null
            val key = plain.take(inputs).joinToString("").replace('Ｔ', 'T').replace('Ｆ', 'F')
            if (!combinations.add(key)) return null
        }
        columns
    }
    return buildString {
        append("<table class=\"lr-truth\"><thead>")
        split.forEachIndexed { i, row ->
            if (i == 1) append("</thead><tbody>")
            append("<tr>")
            for (value in row) {
                if (i == 0) append("<th scope=\"col\"><p>$value</p></th>")
                else append("<td><p>$value</p></td>")
            }
            append("</tr>")
        }
        append("</tbody></table>")
    }
}

internal fun docxTable(table: Element, render: (Element) -> String): String {
    var above = emptyMap<Int, WordCell>()
    val rows = table.children().filter { it.localName == "tr" }.map { row ->
        val properties = row.child("trPr")
        val header = properties?.child("tblHeader")?.value("val")?.let { it !in setOf("0", "false", "off") } == true
        var column = properties?.child("gridBefore")?.value("val")?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        val next = mutableMapOf<Int, WordCell>()
        val cells = mutableListOf<WordCell>()
        if (column > 0) cells.add(WordCell("", column, false))
        for (cell in row.children().filter { it.localName == "tc" }) {
            val props = cell.child("tcPr")
            val width = props?.child("gridSpan")?.value("val")?.toIntOrNull()?.coerceIn(1, 1000) ?: 1
            val merge = props?.child("vMerge")
            val origin = above[column]
            if (merge != null && merge.value("val") != "restart" && origin != null && origin.width == width) {
                origin.height++
                next[column] = origin
            } else {
                val content = cell.children().joinToString("") {
                    val html = render(it)
                    if (it.localName == "p") "<p>$html</p>" else html
                }
                val item = WordCell(content, width, header)
                cells.add(item)
                if (merge != null) next[column] = item
            }
            column += width
        }
        above = next
        cells
    }
    truthTable(rows)?.let { return it }
    return buildString {
        append("<table>")
        for (row in rows) {
            append("<tr>")
            for (cell in row) {
                val tag = if (cell.heading) "th" else "td"
                append("<$tag")
                if (cell.width > 1) append(" colspan=\"").append(cell.width).append('"')
                if (cell.height > 1) append(" rowspan=\"").append(cell.height).append('"')
                append('>').append(cell.text).append("</$tag>")
            }
            append("</tr>")
        }
        append("</table>")
    }
}
