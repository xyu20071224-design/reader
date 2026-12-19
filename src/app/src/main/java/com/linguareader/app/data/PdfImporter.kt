package com.linguareader.app.data

import android.content.Context
import android.net.Uri
import com.linguareader.app.R
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode
import com.linguareader.shared.importer.PdfLigatureRepair
import com.linguareader.shared.importer.publishGeneratedBook
import com.linguareader.shared.importer.chapterPatterns
import java.io.File

/** Imports a text-layer PDF into the same chapter-based book model. */
class PdfImporter(
    private val context: Context,
    private val booksDir: File
) {
    /** SAF 入口：拷临时文件 → [importFile] → 留存源文件 → 删临时文件。 */
    fun import(uri: Uri): Book {
        PDFBoxResourceLoader.init(context)
        val source = ImportSupport.copySource(context, uri)
        try {
            val book = importFile(source, ImportSupport.baseName(context, uri))
            ImportSupport.retainSource(book, source, consumeCopy = true)
            return book
        } finally {
            source.delete()
        }
    }

    /**
     * File 级入口（云端下载重导入与 SAF 共用同一套解析）。
     * 不负责源文件生命周期、不负责留存——由调用方决定（SAF 传真件的临时拷件）。
     */
    fun importFile(source: File, fallbackTitle: String): Book {
        PDFBoxResourceLoader.init(context)
        val id = ImportSupport.sha256(source).take(20)
        try {
            return publishGeneratedBook(booksDir, id, "pdf") { output ->
                val parsed = extractPdf(source, scratchDir = context.cacheDir)
                val presentation = PdfBookPresentation.prepare(source, output, parsed, fallbackTitle)
                val chapters = parsed.chapters.mapIndexed { index, chapter ->
                    val file = File(output, "chapter_%03d.xhtml".format(index + 1))
                    val chapterTitle = chapter.displayTitle(context.getString(R.string.pdf_front_matter))
                    val rendered = chapter.render(
                        chapterTitle, context.getString(R.string.pdf_image_page), presentation.imagePaths
                    )
                    file.writeText(rendered.xhtml, Charsets.UTF_8)
                    Chapter(
                        title = chapterTitle,
                        relativePath = file.relativeTo(output).invariantSeparatorsPath,
                        sections = rendered.sections
                    )
                }
                Book(
                    id = id,
                    title = presentation.title,
                    author = presentation.author.ifBlank { "未知作者" },
                    extractedDir = output.absolutePath,
                    coverRelativePath = presentation.coverRelativePath,
                    chapters = chapters,
                    addedAt = System.currentTimeMillis(),
                    sourceFormat = "pdf"
                )
            }
        } catch (error: Throwable) {
            throw IllegalArgumentException(
                "无法导入该 PDF，请确认它是未加密、带文字层的 PDF：${error.message}",
                error
            )
        }
    }
}

internal data class PdfSourcePage(
    val index: Int,
    val text: String,
    val headings: List<String> = emptyList(),
    val imageOnly: Boolean = text.isBlank(),
    val sectionTitles: Set<String> = emptySet(),
    val notes: List<String> = emptyList(),
    val columns: Int = 1,
    val firstIndented: Boolean = false,
    val captionOnly: Boolean = false
)

internal data class PdfChapter(val title: String, val pages: List<PdfSourcePage>) {
    fun displayTitle(frontMatter: String): String = title.ifBlank { frontMatter }

    fun xhtml(displayTitle: String, imagePageMessage: String, imagePaths: Map<Int, String> = emptyMap()): String =
        render(displayTitle, imagePageMessage, imagePaths).xhtml
}

internal data class ParsedPdf(
    val title: String,
    val author: String,
    val chapters: List<PdfChapter>
)

private data class OutlineEntry(
    val title: String,
    val pageIndex: Int?,
    val depth: Int
)

internal const val MAX_PDF_PAGES = 1000
private const val HEURISTIC_CHAPTER_PAGES = 10

/**
 * Extracts a text-layer PDF into chapters.
 *
 * Chapters come from PDF bookmarks when available; otherwise a lightweight
 * heuristic splits on title-like lines, falling back to fixed page chunks.
 * Scanned/image-only PDFs are rejected because they contain no extractable text.
 */
internal fun extractPdf(
    file: File,
    scratchDir: File? = null,
    maxPages: Int = MAX_PDF_PAGES
): ParsedPdf {
    val memorySetting = MemoryUsageSetting.setupTempFileOnly()
        .let { if (scratchDir != null) it.setTempDir(scratchDir) else it }
    PDDocument.load(file, memorySetting).use { document ->
        val pageCount = document.numberOfPages
        require(pageCount > 0) { "PDF 中没有页面" }
        require(pageCount <= maxPages) { "PDF 页数超过 $maxPages 页上限" }

        val entries = collectOutlineEntries(document)
        val layouts = extractPdfPageLayouts(document, pageCount)
        require(layouts.any { page -> page.text.any { !it.isWhitespace() && !it.isISOControl() } }) {
            "该 PDF 没有可提取的文字层，可能是扫描版或图片型 PDF"
        }

        val chapters = if (entries.isNotEmpty()) {
            splitByOutline(
                layouts = layouts,
                entries = fillMissingPageIndices(entries, pageCount - 1)
            )
        } else {
            splitPdfLayouts(layouts)
        }
        require(chapters.isNotEmpty()) { "PDF 中没有可阅读的文字内容" }

        val info = document.documentInformation
        return ParsedPdf(
            title = info.title?.trim().orEmpty(),
            author = info.author?.trim().orEmpty(),
            chapters = chapters
        )
    }
}

/**
 * 从字体 `/Encoding /Differences` 取字形名并判断是否连字占位字体。
 * PDFBox 2.0.27 的 Encoding 不暴露 Differences 列表，直接读 COS 字典结构。
 */
internal fun isLigaturePlaceholderFont(font: PDFont): Boolean {
    return try {
        val encoding = font.cosObject.getDictionaryObject(COSName.ENCODING) as? COSDictionary
            ?: return false
        val differences = encoding.getDictionaryObject(COSName.DIFFERENCES) as? COSArray
            ?: return false
        val names = ArrayList<String>(differences.size())
        for (index in 0 until differences.size()) {
            val item = differences.get(index)
            if (item is COSName) names += item.name
        }
        PdfLigatureRepair.isLigaturePlaceholderFont(names)
    } catch (_: Exception) {
        false
    }
}

private fun collectOutlineEntries(document: PDDocument): List<OutlineEntry> {
    val outline = document.documentCatalog.documentOutline ?: return emptyList()
    val entries = mutableListOf<OutlineEntry>()
    collectOutline(outline, document, 0, entries)
    return entries
}

private fun collectOutline(
    node: PDOutlineNode,
    document: PDDocument,
    depth: Int,
    out: MutableList<OutlineEntry>
) {
    var child = node.firstChild
    while (child != null) {
        out.add(
            OutlineEntry(
                title = child.title?.trim().orEmpty(),
                pageIndex = resolveOutlinePage(child, document),
                depth = depth
            )
        )
        collectOutline(child, document, depth + 1, out)
        child = child.nextSibling
    }
}

private fun resolveOutlinePage(item: PDOutlineItem, document: PDDocument): Int? = runCatching {
    item.findDestinationPage(document)?.let { page -> document.pages.indexOf(page) }
}.getOrNull()

private fun fillMissingPageIndices(
    entries: List<OutlineEntry>,
    lastPage: Int
): List<OutlineEntry> {
    val result = entries.toMutableList()
    var lastKnown = lastPage
    for (index in result.indices.reversed()) {
        val entry = result[index]
        if (entry.pageIndex == null) {
            result[index] = entry.copy(pageIndex = lastKnown)
        } else {
            lastKnown = entry.pageIndex
        }
    }
    return result.map { entry ->
        entry.copy(pageIndex = (entry.pageIndex ?: 0).coerceIn(0, lastPage))
    }
}

private fun splitByOutline(layouts: List<PdfPageLayout>, entries: List<OutlineEntry>): List<PdfChapter> {
    val byPage = entries.filter { it.title.isNotBlank() }.groupBy { it.pageIndex }
    val starts = byPage.mapNotNull { (index, entriesHere) ->
        entriesHere.firstOrNull { it.depth == 0 }?.let { requireNotNull(index) to it }
    }.toMap()
    if (starts.isEmpty()) return splitPdfLayouts(layouts)

    // Bookmarks sharing a physical page contribute headings without duplicating its text.
    val boundaries = (starts.keys + 0).sorted()
    val running = findPdfRunningHeaders(layouts.map { it.text })
    return boundaries.mapIndexed { i, start ->
        val end = boundaries.getOrElse(i + 1) { layouts.size }
        PdfChapter(starts[start]?.title.orEmpty(), (start until end).map { index ->
            val headings = byPage[index].orEmpty().filter { it !== starts[index] }.map { it.title }
            layouts[index].page(index, running, headings = headings)
        })
    }
}

private const val PDF_RUNNING_EDGE_MIN_PAGES = 3
private const val PDF_HEADING_STOP_PUNCTUATION = ".!,;:?。！？，；：、"
private val pdfNumberedChapterNumber = Regex("""^[1-9][0-9]?$""")
private val pdfHeadingWords = Regex("""\s+""")

internal fun splitPdfPagesByHeuristics(pageTexts: List<String>): List<PdfChapter> =
    splitPdfLayouts(pageTexts.map { PdfPageLayout(normalizePdfText(it)) })

private fun PdfPageLayout.page(
    index: Int,
    running: Set<String>,
    consumed: Set<Int> = emptySet(),
    headings: List<String> = emptyList()
): PdfSourcePage {
    val body = cleanPdfPageText(text, running, consumed)
    return PdfSourcePage(
        index, body, headings, imageOnly = text.isBlank() && notes.isEmpty(),
        sectionTitles = this.headings, notes = notes, columns = columns, firstIndented = firstIndented,
        captionOnly = captionOnly
    )
}

internal fun splitPdfLayouts(layouts: List<PdfPageLayout>): List<PdfChapter> {
    val running = findPdfRunningHeaders(layouts.map { it.text })
    val starts = layouts.map { detectPdfChapterStart(it.text, running, it.headings) }
    if (starts.all { it == null }) {
        return layouts.mapIndexed { index, layout -> layout.page(index, running) }
            .chunked(HEURISTIC_CHAPTER_PAGES)
            .mapIndexed { index, pages -> PdfChapter("第 ${index + 1} 部分", pages) }
    }
    val chapterStarts = starts.indices.filter { it == 0 || starts[it] != null }
    return chapterStarts.mapIndexed { i, start ->
        val end = chapterStarts.getOrElse(i + 1) { layouts.size }
        PdfChapter(starts[start]?.title.orEmpty(), (start until end).map { index ->
            layouts[index].page(index, running, starts[index]?.consumedLines.orEmpty())
        })
    }
}

internal fun detectPdfChapterTitle(pageText: String): String? =
    detectPdfChapterStart(pageText, emptySet())?.title

private data class PdfPageChapterStart(val title: String, val consumedLines: Set<Int>)

private fun normalizePdfText(text: String): String = text.replace("\r\n", "\n").replace('\r', '\n')

/** Non-blank lines at the physical page edges (first two and last two), as line indices. */
private fun pdfEdgeLineIndices(lines: List<String>): Set<Int> {
    val nonBlank = lines.indices.filter { lines[it].isNotBlank() }
    if (nonBlank.isEmpty()) return emptySet()
    return (nonBlank.take(2) + nonBlank.takeLast(2)).toSet()
}

/** Non-blank lines with repeated page-edge headers removed, keeping original line indices. */
private fun pdfBodyLines(lines: List<String>, runningHeaders: Set<String>): List<Pair<Int, String>> {
    val edges = pdfEdgeLineIndices(lines)
    return lines.indices.mapNotNull { index ->
        val line = lines[index]
        if (line.isBlank()) null
        else {
            val trimmed = line.trim()
            if (index in edges && pdfHeaderKey(trimmed) in runningHeaders) null else index to trimmed
        }
    }
}

// Titles set in spaced capitals are often split between letters or over two lines.
// Match the complete isolated heading, never a prefix such as "Introduction xi" in a printed TOC.
private val pdfMatterTitles = listOf(
    "Introduction", "Preface", "Foreword", "Acknowledgments", "Acknowledgements",
    "Contents", "Table of Contents", "Summary of Contents", "Chronology", "Timeline",
    "List of Abbreviations", "List of Abbreviations and Conventions", "Abbreviations",
    "Bibliography", "Selected Bibliography", "References", "Further Reading",
    "Illustrations", "List of Illustrations", "List of Figures", "List of Tables",
    "Glossary", "Endnotes", "Notes", "Index", "General Index", "Subject Index", "Name Index"
).associateBy { it.filterNot(Char::isWhitespace).lowercase() }

private fun detectPdfChapterStart(
    pageText: String, runningHeaders: Set<String>, headings: Set<String> = emptySet()
): PdfPageChapterStart? {
    val lines = normalizePdfText(pageText).split('\n')
    val opening = lines.indices.filter { lines[it].isNotBlank() }.take(2)
    for (size in opening.size downTo 1) {
        val indices = opening.take(size)
        val heading = indices.joinToString(" ") { lines[it].trim() }
        if (heading.length > 80) continue
        val title = pdfMatterTitles[heading.filterNot(Char::isWhitespace).lowercase()] ?: continue
        // A large section opener can have exactly the same text as the running title on later pages.
        if (pdfHeaderKey(lines[indices.first()].trim()) in runningHeaders &&
            heading !in headings && lines[indices.first()].trim() !in headings) continue
        if (heading.all { it.isLowerCase() || it.isWhitespace() } && heading !in headings) continue
        val label = if (heading == "CONTENTS" || heading == "TABLE OF CONTENTS") heading else title
        return PdfPageChapterStart(label, indices.toSet())
    }
    val candidates = pdfBodyLines(lines, runningHeaders)
    if (candidates.isEmpty()) return null
    val numberLine = candidates[0]
    val next = candidates.getOrNull(1)
    if (next != null && pdfNumberedChapterNumber.matches(numberLine.second) &&
        (numberLine.second.toInt() <= 10 || next.second in headings || numberLine.second in headings) &&
        looksLikePdfChapterHeading(next.second)
    ) {
        return PdfPageChapterStart(
            "${numberLine.second}. ${next.second}",
            setOf(numberLine.first, next.first)
        )
    }
    for ((index, trimmed) in candidates.take(4)) {
        val looksLikeTitle = trimmed.length in 1..80 &&
            (chapterPatterns.any { it.containsMatchIn(trimmed) } ||
                pdfTitlePatterns.any { it.containsMatchIn(trimmed) })
        if (looksLikeTitle) return PdfPageChapterStart(trimmed, setOf(index))
    }
    return null
}

/** Second line of a cross-line numeric chapter title: short, digit-free, title-ish. */
private fun looksLikePdfChapterHeading(line: String): Boolean {
    if (line.length !in 2..60) return false
    if (line.any(Char::isDigit)) return false
    if (line.last() in PDF_HEADING_STOP_PUNCTUATION) return false
    val words = line.split(pdfHeadingWords).filter { it.isNotEmpty() }
    if (words.isEmpty() || words.size > 10) return false
    val headingWords = words.count { word ->
        val first = word.first()
        first.isUpperCase() || first in '\u4e00'..'\u9fff' || first in '\u3040'..'\u30ff'
    }
    return headingWords * 2 >= words.size
}

private fun findPdfRunningHeaders(pages: List<String>): Set<String> {
    val counts = HashMap<String, Int>()
    for (pageText in pages) {
        val lines = pageText.split('\n')
        val keys = HashSet<String>()
        for (index in pdfEdgeLineIndices(lines)) {
            val line = lines[index].trim()
            // Do not drop repeated prose (poems, definitions, repeated legal notices).
            if (line.length > 100 || line.last() in ".!?。！？" || isPdfPageNumberLine(line)) continue
            keys.add(pdfHeaderKey(line))
        }
        keys.forEach { counts[it] = (counts[it] ?: 0) + 1 }
    }
    return counts.filterValues { it >= PDF_RUNNING_EDGE_MIN_PAGES }.keys.toSet()
}

private fun cleanPdfPageText(text: String, runningHeaders: Set<String>, consumedLines: Set<Int>): String {
    val lines = normalizePdfText(text).split('\n')
    val dropped = HashSet(consumedLines)
    for (index in pdfEdgeLineIndices(lines)) {
        val line = lines[index].trim()
        if (pdfHeaderKey(line) in runningHeaders || isPdfPageNumberLine(line)) dropped.add(index)
    }
    if (dropped.size == lines.count { it.isNotBlank() } && consumedLines.isEmpty() &&
        lines.any { it.isNotBlank() } && lines.none { isPdfPageNumberLine(it.trim()) }
    ) return text.trim()
    if (dropped.isEmpty()) return lines.joinToString("\n").trim()
    return lines.filterIndexed { index, _ -> index !in dropped }.joinToString("\n").trim()
}

private val pdfArabicPageNumber = Regex("""^\d{1,4}$""")
private val pdfRomanPageNumber =
    Regex("""^m{0,3}(?:cm|cd|d?c{0,3})(?:xc|xl|l?x{0,3})(?:ix|iv|v?i{0,3})$""", RegexOption.IGNORE_CASE)

private fun isPdfPageNumberLine(line: String): Boolean =
    pdfArabicPageNumber.matches(line) || (line.isNotEmpty() && pdfRomanPageNumber.matches(line))

private val pdfTrailingPageNumber = Regex("""^(.+?)\s+(?:\d{1,4}|[ivxlcdm]{1,7})$""", RegexOption.IGNORE_CASE)
private val pdfSequentialHeadingBase =
    Regex("""^(?:chapter|part|book|section|unit|lesson|volume|vol)\.?$""", RegexOption.IGNORE_CASE)

/** Strips a trailing page number from a running header such as `CONTENTS 3` so its variants count as one header. */
private fun pdfHeaderKey(line: String): String {
    val base = pdfTrailingPageNumber.matchEntire(line)?.groupValues?.get(1)?.trim() ?: return line
    if (base.isEmpty() || pdfSequentialHeadingBase.matches(base)) return line
    val headingLike = pdfTitlePatterns.any { it.containsMatchIn(base) } ||
        (base.any { it.isLetter() } && base.none { it in 'a'..'z' })
    return if (headingLike) base else line
}

private val pdfTitlePatterns = listOf(
    Regex("""^(?:table\s+of\s+)?contents?(?:\s+\d{1,4}|\s+[ivxlcdm]{1,7})?$""", RegexOption.IGNORE_CASE),
    Regex("""^part\s+(?:[ivxlcdm]+|\d{1,2}|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve)(?:\s*[:：.\-–—].*)?$""", RegexOption.IGNORE_CASE),
    Regex("""^book\s+(?:[ivxlcdm]+|\d{1,2}|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve)(?:\s*[:：.\-–—].*)?$""", RegexOption.IGNORE_CASE),
    Regex("""^(?:prologue|epilogue|appendix)(?:\s+(?:[ivxlcdm]+|\d{1,2}))?(?:\s*[:：].*)?$""", RegexOption.IGNORE_CASE),
    Regex("""^(?:introduction|preface)(?:\s*[:：].*)?$""", RegexOption.IGNORE_CASE),
    Regex("""^\s*(卷一|卷二|序章|尾声|前言|附录|目录|楔子)\b.*$""")
)
