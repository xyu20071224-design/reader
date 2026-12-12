package com.linguareader.desktop

import com.linguareader.shared.data.PdfWordLocation
import com.linguareader.shared.data.WordLookup
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.text.PDFTextStripper
import org.apache.pdfbox.text.TextPosition
import java.io.Writer
import java.text.BreakIterator
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot

internal data class PdfBounds(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val x get() = (left + right) / 2f
    val y get() = (top + bottom) / 2f
    fun contains(x: Float, y: Float) = x in left..right && y in top..bottom
    fun union(other: PdfBounds) = PdfBounds(
        minOf(left, other.left), minOf(top, other.top), maxOf(right, other.right), maxOf(bottom, other.bottom)
    )
}

internal data class PdfTextWord(val bounds: PdfBounds, val request: WordLookup) {
    fun location(page: Int) = PdfWordLocation(page, bounds.x, bounds.y, request.word)
}

internal data class DesktopPdfText(val words: List<PdfTextWord>, val unavailable: String? = null) {
    fun at(x: Float, y: Float): PdfTextWord? =
        words.asSequence().filter { it.bounds.contains(x, y) }
            .minByOrNull { hypot(it.bounds.x - x, it.bounds.y - y) }

    fun resolve(location: PdfWordLocation): PdfTextWord? =
        at(location.x, location.y)?.takeIf { it.request.word == location.surface }
}

private data class PdfGlyph(val text: String, val bounds: PdfBounds, val start: Float, val end: Float)
private data class PdfLine(
    val glyphs: List<PdfGlyph>,
    val direction: Float,
    val baseline: Float,
    val height: Float
) {
    val start get() = glyphs.first().start
    val end get() = glyphs.last().end
}

internal fun extractDesktopPdfText(document: PDDocument, pageIndex: Int): DesktopPdfText {
    if (!document.currentAccessPermission.canExtractContent()) {
        return DesktopPdfText(emptyList(), "此 PDF 禁止提取文字。")
    }
    val lines = mutableListOf<PdfLine>()
    val stripper = object : PDFTextStripper() {
        private var glyphs = mutableListOf<PdfGlyph>()
        private var direction = 0f
        private var baseline = 0f
        private var height = 0f
        private var separator = false

        private fun finishLine() {
            if (glyphs.any { it.text.isNotBlank() }) {
                lines += PdfLine(glyphs.dropLastWhile { it.text.isBlank() }, direction, baseline, height)
            }
            glyphs = mutableListOf()
            separator = false
        }

        override fun writeString(text: String, textPositions: List<TextPosition>) {
            for (position in textPositions) {
                val bounds = position.pageBounds() ?: continue
                val start = position.xDirAdj
                val end = start + position.widthDirAdj
                val glyphHeight = position.heightDir
                val gap = start - (glyphs.lastOrNull()?.end ?: start)
                if (glyphs.isNotEmpty() && (position.dir != direction ||
                        abs(position.yDirAdj - baseline) > maxOf(height, glyphHeight) ||
                        gap > maxOf(2.5f * position.widthOfSpace, 1.4f * glyphHeight))) {
                    finishLine()
                }
                if (glyphs.isEmpty()) {
                    if (position.unicode.isBlank()) continue
                    direction = position.dir
                    baseline = position.yDirAdj
                    height = glyphHeight
                } else if (separator && glyphs.last().text.isNotBlank() && position.unicode.isNotBlank()) {
                    glyphs += PdfGlyph(" ", bounds, start, start)
                }
                glyphs += PdfGlyph(position.unicode, bounds, start, end)
                separator = false
            }
        }

        override fun writeWordSeparator() { separator = true }
        override fun writeLineSeparator() = finishLine()
        override fun writeParagraphSeparator() = finishLine()
        override fun endArticle() = finishLine()
    }
    stripper.sortByPosition = true
    stripper.startPage = pageIndex + 1
    stripper.endPage = pageIndex + 1
    stripper.writeText(document, Writer.nullWriter())
    val words = pdfParagraphs(lines).flatMap(::pdfWords)
    return DesktopPdfText(words, if (words.isEmpty()) "本页没有可选文字。" else null)
}

/** PDFBox supplies crop-relative text matrices. Transform their four corners as PDFRenderer does. */
private fun TextPosition.pageBounds(): PdfBounds? {
    val matrix = textMatrix
    val x = matrix.translateX
    val y = matrix.translateY
    val dx = endX - x
    val dy = endY - y
    val upX = matrix.shearX
    val upY = matrix.scaleY
    val upLength = hypot(upX, upY)
    if (hypot(dx, dy) <= 0f || upLength <= 0f || heightDir <= 0f) return null
    val ux = upX / upLength * heightDir
    val uy = upY / upLength * heightDir
    val points = listOf(x to y, x + dx to y + dy, x + ux to y + uy, x + dx + ux to y + dy + uy).map { (px, py) ->
        when (rotation) {
            90 -> py / pageHeight to px / pageWidth
            180 -> (1f - px / pageWidth) to py / pageHeight
            270 -> (1f - py / pageHeight) to (1f - px / pageWidth)
            else -> px / pageWidth to (1f - py / pageHeight)
        }
    }
    if (points.any { (px, py) -> !px.isFinite() || !py.isFinite() }) return null
    val left = points.minOf { it.first }.coerceIn(0f, 1f)
    val right = points.maxOf { it.first }.coerceIn(0f, 1f)
    val top = points.minOf { it.second }.coerceIn(0f, 1f)
    val bottom = points.maxOf { it.second }.coerceIn(0f, 1f)
    return if (left < right && top < bottom) PdfBounds(left, top, right, bottom) else null
}

private fun pdfParagraphs(lines: List<PdfLine>): List<List<PdfLine>> {
    val paragraphs = mutableListOf<MutableList<PdfLine>>()
    for (directionLines in lines.groupBy(PdfLine::direction).values) {
        val maxGap = directionLines.maxOf(PdfLine::height) * 3
        val active = mutableListOf<MutableList<PdfLine>>()
        for (line in directionLines.sortedWith(compareBy(PdfLine::baseline, PdfLine::start))) {
            active.removeAll { line.baseline - it.last().baseline > maxGap }
            val paragraph = active.asSequence()
                .filter { group ->
                    val previous = group.last()
                    val gap = line.baseline - previous.baseline
                    val height = maxOf(previous.height, line.height)
                    gap > height / 2 && gap <= height * 3 &&
                        previous.start < line.end && line.start < previous.end &&
                        abs(previous.start - line.start) <= height * 2
                }
                .minByOrNull { abs(it.last().start - line.start) }
            if (paragraph == null) {
                val start = mutableListOf(line)
                paragraphs.add(start)
                active.add(start)
            } else {
                paragraph.add(line)
            }
        }
    }
    return paragraphs
}

private val pdfWordPattern = Regex("""\p{L}[\p{L}\p{M}]*(?:['’\-]\p{L}[\p{L}\p{M}]*)*""")

private fun pdfWords(lines: List<PdfLine>): List<PdfTextWord> {
    val bounds = mutableListOf<PdfBounds?>()
    val paragraph = buildString {
        for (line in lines) {
            if (isNotEmpty()) {
                append(' ')
                bounds.add(null)
            }
            for (glyph in line.glyphs) {
                append(glyph.text)
                repeat(glyph.text.length) { bounds.add(glyph.bounds) }
            }
        }
    }
    val sentences = BreakIterator.getSentenceInstance(Locale.ENGLISH).apply { setText(paragraph) }
    return pdfWordPattern.findAll(paragraph).mapNotNull { word ->
        val start = word.range.first
        val end = word.range.last + 1
        val box = bounds.subList(start, end).filterNotNull().reduceOrNull(PdfBounds::union)
            ?: return@mapNotNull null
        val sentenceEnd = sentences.following(start).takeIf { it != BreakIterator.DONE } ?: paragraph.length
        val sentenceStart = sentences.previous().coerceAtLeast(0)
        val original = paragraph.substring(sentenceStart, sentenceEnd)
        val sentence = original.trim()
        val offset = start - sentenceStart - (original.length - original.trimStart().length)
        PdfTextWord(box, WordLookup(word.value, sentence, paragraph, offset, box.x, box.y))
    }.toList()
}
