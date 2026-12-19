package com.linguareader.app.data

import com.linguareader.shared.importer.PdfLigatureRepair
import com.linguareader.shared.importer.sanitizeXmlChars
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.StringWriter
import java.util.IdentityHashMap
import kotlin.math.abs

/** Single newlines are visual wraps. Blank lines delimit paragraphs. Notes stay on their source page. */
internal data class PdfPageLayout(
    val text: String,
    val headings: Set<String> = emptySet(),
    val notes: List<String> = emptyList(),
    val columns: Int = 1,
    val firstIndented: Boolean = false,
    val captionOnly: Boolean = false
)

/** Read once, keeping at most one page of coordinates. PDFBox may skip empty physical pages. */
internal fun extractPdfPageLayouts(document: PDDocument, pageCount: Int): List<PdfPageLayout> {
    val pages = MutableList(pageCount) { PdfPageLayout("") }
    val plain = StringWriter()
    val fonts = IdentityHashMap<PDFont, Boolean>()
    object : PDFTextStripper() {
        private var layout = PdfLayoutExtractor()

        override fun startPage(page: PDPage) {
            plain.buffer.setLength(0)
            layout = PdfLayoutExtractor()
            super.startPage(page)
        }

        override fun writeString(text: String, textPositions: MutableList<TextPosition>) {
            // Never reorder bidi text or replace normalised strings by their unnormalised glyphs.
            if (textPositions.isEmpty() || textPositions.joinToString("") { it.unicode.orEmpty() } != text) {
                val start = textPositions.firstOrNull()
                if (start == null || textPositions.any { it.dir != 0f } || text.any { it in '\u0590'..'\u08ff' }) {
                    if (text.isNotBlank()) layout.useOriginal = true
                } else {
                    // Keep PDFBox's normalized token (combining marks, Unicode ligatures) as one unit.
                    val end = textPositions.last()
                    layout.add(text, start.xDirAdj, end.xDirAdj + end.widthDirAdj, start.yDirAdj, start.yScale)
                }
                super.writeString(text, textPositions)
                return
            }
            val repaired = buildString(text.length) {
                for (p in textPositions) {
                    val raw = p.unicode.orEmpty()
                    val font: PDFont? = p.font
                    val value = if (font != null && raw.any { it in 'V'..'Z' } &&
                        fonts.getOrPut(font) { isLigaturePlaceholderFont(font) }
                    ) PdfLigatureRepair.mapPlaceholderGlyphs(raw) else raw
                    append(value)
                    if (p.dir != 0f || raw.any { it in '\u0590'..'\u08ff' }) layout.useOriginal = true
                    layout.add(value, p.xDirAdj, p.xDirAdj + p.widthDirAdj, p.yDirAdj, p.yScale)
                }
            }
            super.writeString(repaired, textPositions)
        }

        override fun endPage(page: PDPage) {
            super.endPage(page)
            pages[currentPageNo - 1] = layout.finish(plain.toString()) {
                // Inspect the dictionary only, without decoding a potentially very large image.
                runCatching {
                    page.resources?.let { res -> res.xObjectNames.any { res.isImageXObject(it) } } == true
                }.getOrDefault(false)
            }
        }
    }.apply {
        sortByPosition = true
        writeText(document, plain)
    }
    return pages
}

private data class Piece(val value: String, val left: Float, val right: Float, val y: Float, val size: Float)
private data class Line(val text: String, val left: Float, val right: Float, val y: Float, val size: Float)

private val noteMarker = Regex("""^(?:\d{1,3}[.)]?|[*†‡])\s*\p{L}.*""")
private val folio = Regex("""(?:\d{1,5}|[ivxlcdmIVXLCDM]{1,8})""")
private val spaces = Regex("""[ \t]+""")
private fun List<Float>.median(): Float = sorted()[size / 2]

/** Coordinates measured in typographic ems instead of device pixels, using the transformed font size.
 * Narrow justified spaces can be only .12 em while tracked headings use .11 em between *letters*. */
internal class PdfLayoutExtractor {
    private val pieces = ArrayList<Piece>()
    internal var useOriginal = false

    internal fun add(value: String, left: Float, right: Float, y: Float, size: Float) {
        if (useOriginal) return
        if (size <= 0 || !size.isFinite() || !left.isFinite() || !right.isFinite() || !y.isFinite() ||
            pieces.size >= 80_000
        ) {
            useOriginal = true
            return
        }
        val clean = sanitizeXmlChars(value)
        if (clean.isNotEmpty()) pieces.add(Piece(clean, left, right, y, size))
    }

    fun finish(original: String, hasImage: () -> Boolean = { false }): PdfPageLayout {
        fun fallback() = PdfPageLayout(sanitizeXmlChars(original.replace("\r\n", "\n").replace('\r', '\n')))
        if (useOriginal || pieces.isEmpty()) return fallback()
        val em = pieces.map { it.size }.median()
        val rows = groupRows(em)
        if (rows.isEmpty()) return fallback()
        val split = gutter(rows, em)
        val columns = if (split == null) listOf(rows) else splitRows(rows, split)
        val headings = linkedSetOf<String>()
        val notes = mutableListOf<String>()
        var firstIndented = false
        val text = columns.mapIndexed { index, group ->
            val lines = group.mapNotNull { composeLine(it) }.toMutableList()
            if (split == null) takeNotes(lines, em, notes)
            if (lines.isEmpty()) return@mapIndexed ""
            val left = lines.minOf { it.left }
            val right = lines.maxOf { it.right }
            val first = lines.first()
            val header = lines.size >= 3 && first.size < em * 1.06f && lines[1].y - first.y > 1.7f * em &&
                first.text.length < 90
            val start = if (header) 1 else 0
            val main = lines[start]
            if (index == 0) firstIndented = main.left - left > .55f * em && main.size <= 1.09f * em
            val hanging = split != null && lines.count { it.text.last().isDigit() } > lines.size / 2
            buildString {
                var prevHeading = false
                for ((i, line) in lines.withIndex()) {
                    val heading = line.size >= em * 1.12f && line.text.length <= 110 && line.text.any(Char::isLetter)
                    if (heading) headings.add(line.text)
                    val previous = lines.getOrNull(i - 1)
                    if (previous != null) {
                        val indent = line.left - left > .55f * em && line.left - previous.left > .45f * em
                        val endedShort = right - previous.right > 1.8f * em &&
                            previous.text.last() in ".!?;:。！？；：”’»"
                        val breakBefore = heading || prevHeading || i == start ||
                            line.y - previous.y > em * 1.57f ||
                            (if (hanging) line.left - left < .5f * em else indent || endedShort)
                        append(if (breakBefore) "\n\n" else "\n")
                    }
                    append(line.text)
                    prevHeading = heading
                }
            }
        }.filter { it.isNotEmpty() }.joinToString("\n\n")
        val captionOnly = text.length <= 360 && rows.size <= 8 && hasImage()
        return if (text.isBlank()) fallback() else PdfPageLayout(text, headings, notes, columns.size, firstIndented, captionOnly)
    }

    private fun groupRows(em: Float): List<List<Piece>> {
        val rows = mutableListOf<MutableList<Piece>>()
        for (p in pieces.sortedBy { it.y }) {
            val row = rows.lastOrNull()
            if (row == null || p.y - row.first().y > .45f * em) rows.add(mutableListOf(p)) else row.add(p)
        }
        rows.forEach { it.sortBy(Piece::left) }
        // A drop cap spans two baselines. Attach it to the first line, not the second.
        for (i in 1 until rows.size) {
            val row = rows[i]
            val cap = row.first()
            val prev = rows[i - 1]
            if (prev.isEmpty()) continue
            if (cap.size > 1.8f * em && cap.value.singleOrNull()?.isLetter() == true &&
                prev.first().size <= 1.1f * em && cap.y - prev.first().y < 1.7f * em &&
                prev.first().left - cap.right in -em * .25f..em * .55f
            ) {
                // Use the text margin for both lines; a cap is not a hanging indent.
                prev.add(0, cap.copy(left = prev.first().left, right = prev.first().left, y = prev.first().y, size = em))
                row.removeAt(0)
            }
        }
        return rows.filter { it.isNotEmpty() }
    }

    private fun composeLine(row: List<Piece>): Line? {
        val size = row.map { it.size }.median()
        val gaps = row.zipWithNext { a, b -> b.left - a.right }
        // Estimate tracking from the lower quartile, ignoring isolated kerning and word spaces.
        val tracking = if (gaps.size < 3) 0f else gaps.sorted()[gaps.size / 4].coerceIn(0f, size * .24f)
        val threshold = size * .095f + tracking
        val value = buildString {
            for ((i, p) in row.withIndex()) {
                if (i > 0 && gaps[i - 1] > threshold && !p.value.first().isWhitespace() &&
                    !last().isWhitespace()
                ) append(' ')
                append(p.value)
            }
        }.trim().replace(spaces, " ")
        if (value.isEmpty()) return null
        return Line(value, row.first().left, row.last().right, row.first().y, size)
    }

    /** A gap is only a gutter when the *right* column starts repeatedly at the same position. */
    private fun gutter(rows: List<List<Piece>>, em: Float): Float? {
        if (rows.size < 6) return null
        val left = rows.minOf { it.first().left }
        val width = rows.maxOf { it.last().right } - left
        if (width < 12f * em) return null
        val starts = mutableMapOf<Int, MutableList<Float>>()
        for (row in rows) {
            for (i in 1 until row.size) {
                val x = row[i].left
                if ((x - left) / width in .34f..0.67f && x - row[i - 1].right >= .85f * em) {
                    starts.getOrPut((x * 2 / em).toInt()) { mutableListOf() }.add(x)
                    break
                }
            }
        }
        val best = starts.values.maxByOrNull { it.size } ?: return null
        if (best.size < maxOf(5, (rows.size * .34f).toInt())) return null
        val split = best.min() - .3f * em
        if (rows.count { row -> row.any { it.left < split && it.right > split } } > rows.size / 5) return null
        return split
    }

    private fun splitRows(rows: List<List<Piece>>, split: Float): List<List<List<Piece>>> {
        val left = mutableListOf<List<Piece>>()
        val right = mutableListOf<List<Piece>>()
        val start = rows.indexOfFirst { it.first().left < split && it.last().left >= split &&
            it.zipWithNext().any { (a, b) -> a.right < split && b.left >= split && b.left - a.right > .75f * b.size } }
        for ((i, row) in rows.withIndex()) {
            if (i < start) {
                left.add(row)
            } else {
                val (a, b) = row.partition { it.left < split }
                if (a.isNotEmpty()) left.add(a)
                if (b.isNotEmpty()) right.add(b)
            }
        }
        return listOf(left, right)
    }

    /** Only a numbered, smaller, bottom-of-page run counts. Leave indented block quotes untouched. */
    private fun takeNotes(lines: MutableList<Line>, em: Float, notes: MutableList<String>) {
        val last = if (lines.lastOrNull()?.text?.matches(folio) == true) lines.lastIndex - 1 else lines.lastIndex
        var start = last + 1
        while (start > 0 && lines[start - 1].size < em * .86f) start--
        if (start <= 0 || start > last || start < lines.size / 2) return
        val first = (start..last).firstOrNull { lines[it].text.matches(noteMarker) } ?: return
        val current = StringBuilder()
        for (i in first..last) {
            val text = lines[i].text
            if (current.isNotEmpty() && text.matches(noteMarker)) {
                notes.add(current.toString())
                current.clear()
            }
            if (current.isNotEmpty()) {
                if (current.last() == '-' && text.first().isLowerCase()) current.setLength(current.length - 1)
                else current.append(' ')
            }
            current.append(text)
        }
        notes.add(current.toString())
        lines.subList(first, last + 1).clear()
    }
}
