package com.linguareader.app.data

import android.content.Context
import android.net.Uri
import com.linguareader.app.R
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.linguareader.shared.importer.publishGeneratedBook
import com.linguareader.shared.importer.chapterPatterns
import com.linguareader.shared.importer.escapeHtml
import com.linguareader.shared.importer.chapterXhtml
import java.io.File
import java.io.StringWriter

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
                val title = parsed.title.ifBlank { fallbackTitle.trim() }.ifBlank { "未命名图书" }
                val chapters = parsed.chapters.mapIndexed { index, chapter ->
                    val file = File(output, "chapter_%03d.xhtml".format(index + 1))
                    val chapterTitle = chapter.displayTitle(context.getString(R.string.pdf_front_matter))
                    file.writeText(chapter.xhtml(chapterTitle, context.getString(R.string.pdf_image_page)), Charsets.UTF_8)
                    Chapter(
                        title = chapterTitle,
                        relativePath = file.relativeTo(output).invariantSeparatorsPath
                    )
                }
                Book(
                    id = id,
                    title = title,
                    author = parsed.author.ifBlank { "未知作者" },
                    extractedDir = output.absolutePath,
                    coverRelativePath = null,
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
    val imageOnly: Boolean = text.isBlank()
)

internal data class PdfChapter(val title: String, val pages: List<PdfSourcePage>) {
    fun displayTitle(frontMatter: String): String = title.ifBlank { frontMatter }

    fun xhtml(displayTitle: String, imagePageMessage: String): String = chapterXhtml(displayTitle, buildString {
        fun block(tag: String, text: String, page: Int) {
            append("<").append(tag).append(" data-pdf-page=\"").append(page).append("\">")
            append(escapeHtml(text)).append("</").append(tag).append(">\n")
        }
        block("h1", displayTitle, pages.first().index)
        for (page in pages) {
            page.headings.forEach { block("h2", it, page.index) }
            if (page.imageOnly) {
                block("p", imagePageMessage, page.index)
            } else {
                page.text.trim().split(pdfParagraphBreak).forEach { paragraph ->
                    val text = paragraph.replace(pdfHyphenatedBreak, "$1$2").replace('\n', ' ').trim()
                    if (text.isNotEmpty()) block("p", text, page.index)
                }
            }
        }
    })
}

private val pdfParagraphBreak = Regex("""\n\s*\n""")
private val pdfHyphenatedBreak = Regex("""([A-Za-z])-\s*\n\s*([a-z])""")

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
        val pageTexts = extractPageTexts(document, pageCount)
        require(pageTexts.any { text -> text.any { !it.isWhitespace() && !it.isISOControl() } }) {
            "该 PDF 没有可提取的文字层，可能是扫描版或图片型 PDF"
        }

        val chapters = if (entries.isNotEmpty()) {
            splitByOutline(
                pageTexts = pageTexts,
                entries = fillMissingPageIndices(entries, pageCount - 1)
            )
        } else {
            splitPdfPagesByHeuristics(pageTexts)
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

private fun extractPageTexts(document: PDDocument, pageCount: Int): List<String> {
    // Empty pages can be skipped by PDFTextStripper. Use physical page numbers so a
    // blank or image-only page never shifts later pages or requires rescanning the book.
    val pages = MutableList(pageCount) { "" }
    val pageBuffer = StringWriter()
    object : PDFTextStripper() {
        override fun startPage(page: PDPage) {
            pageBuffer.buffer.setLength(0)
            super.startPage(page)
        }
        override fun endPage(page: PDPage) {
            super.endPage(page)
            pages[currentPageNo - 1] = pageBuffer.toString()
        }
    }.apply {
        sortByPosition = true
        writeText(document, pageBuffer)
    }
    return pages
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

private fun splitByOutline(pageTexts: List<String>, entries: List<OutlineEntry>): List<PdfChapter> {
    val byPage = entries.filter { it.title.isNotBlank() }.groupBy { it.pageIndex }
    val starts = byPage.mapNotNull { (index, entriesHere) ->
        entriesHere.firstOrNull { it.depth == 0 }?.let { requireNotNull(index) to it }
    }.toMap()
    if (starts.isEmpty()) return splitPdfPagesByHeuristics(pageTexts)

    // Bookmarks sharing a physical page contribute headings without duplicating its text.
    val boundaries = (starts.keys + 0).sorted()
    return boundaries.mapIndexed { i, start ->
        val end = boundaries.getOrElse(i + 1) { pageTexts.size }
        PdfChapter(starts[start]?.title.orEmpty(), (start until end).map { index ->
            val headings = byPage[index].orEmpty().filter { it !== starts[index] }.map { it.title }
            PdfSourcePage(index, pageTexts[index], headings)
        })
    }
}

internal fun splitPdfPagesByHeuristics(pageTexts: List<String>): List<PdfChapter> {
    val titles = pageTexts.map(::detectPdfChapterTitle)
    if (titles.all { it == null }) {
        return pageTexts.mapIndexed { index, text -> PdfSourcePage(index, text) }
            .chunked(HEURISTIC_CHAPTER_PAGES)
            .mapIndexed { index, pages -> PdfChapter("第 ${index + 1} 部分", pages) }
    }
    val starts = titles.indices.filter { it == 0 || titles[it] != null }
    return starts.mapIndexed { i, start ->
        val title = titles[start]
        val end = starts.getOrElse(i + 1) { pageTexts.size }
        PdfChapter(title.orEmpty(), (start until end).map { index ->
            val page = PdfSourcePage(index, pageTexts[index])
            if (index != start || title == null) page else {
                val lines = page.text.lines().toMutableList()
                val titleLine = lines.indexOfFirst { it.trim() == title }
                if (titleLine >= 0) lines.removeAt(titleLine)
                page.copy(text = lines.joinToString("\n"))
            }
        })
    }
}

internal fun detectPdfChapterTitle(pageText: String): String? {
    val lines = pageText.lineSequence()
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .toList()
    for (line in lines.take(4)) {
        val looksLikeTitle = line.length in 1..80 &&
            (chapterPatterns.any { it.containsMatchIn(line) } ||
                pdfTitlePatterns.any { it.containsMatchIn(line) })
        if (looksLikeTitle) return line
    }
    return null
}

private val pdfTitlePatterns = listOf(
    Regex("""^\s*(part|book|prologue|epilogue|appendix|introduction|contents?|preface)\b.*$""", RegexOption.IGNORE_CASE),
    Regex("""^\s*(卷一|卷二|序章|尾声|前言|附录|目录|楔子)\b.*$""")
)
