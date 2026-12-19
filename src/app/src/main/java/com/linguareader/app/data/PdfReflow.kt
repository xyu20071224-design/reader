package com.linguareader.app.data

import com.linguareader.shared.data.ChapterSection
import com.linguareader.shared.importer.chapterXhtml
import com.linguareader.shared.importer.escapeHtml

internal data class RenderedPdfChapter(val xhtml: String, val sections: List<ChapterSection>)

private val paragraphBreak = Regex("""\n\s*\n""")
private val hyphenatedBreak = Regex("""([A-Za-z])-\s*\n\s*([a-z])""")
private val splitWord = Regex("""[A-Za-z]{2}-$""")
private val headingWhitespace = Regex("""\s+""")
private val contentsPageNumber = Regex("""(?i)\s+(?:\d{1,5}|[ivxlcdm]{1,8})$""")
private val chronologyDate = Regex("""^\d{3,4}\b""")
private val plateNumber = Regex("""^\d{1,4}\s""")

/** A printed list has entry boundaries instead of prose line wraps. Keep continuation lines together. */
private enum class PdfList { CONTENTS, CHRONOLOGY, PLATES, INDEX }

private fun listKind(title: String): PdfList? = when (title.lowercase()) {
    "contents", "table of contents", "summary of contents" -> PdfList.CONTENTS
    "chronology", "timeline" -> PdfList.CHRONOLOGY
    "illustrations", "list of illustrations", "list of figures", "list of tables" -> PdfList.PLATES
    "index", "subject index", "general index", "name index" -> PdfList.INDEX
    else -> null
}

private fun paragraphs(text: String, list: PdfList?): List<String> {
    if (list == null || list == PdfList.INDEX) return text.split(paragraphBreak)
    val result = mutableListOf<String>()
    val block = StringBuilder()
    for (line in text.lineSequence().map { it.trim() }) {
        val boundary = when (list) {
            PdfList.CONTENTS -> contentsPageNumber.containsMatchIn(block)
            PdfList.CHRONOLOGY -> chronologyDate.containsMatchIn(line)
            PdfList.PLATES -> plateNumber.containsMatchIn(line)
            else -> false
        }
        if (block.isNotEmpty() && (boundary || line.isEmpty())) {
            result.add(block.toString())
            block.clear()
        }
        if (line.isEmpty()) continue
        if (block.isNotEmpty()) block.append('\n')
        block.append(line)
    }
    if (block.isNotEmpty()) result.add(block.toString())
    return result
}

/** A bookmark and a physical heading can describe the same line. Never strip a prose prefix. */
private fun PdfSourcePage.bodyWithoutBookmarkLabels(chapterTitle: String?): String {
    val normalized = text.replace("\r\n", "\n").replace('\r', '\n').trim()
    if (normalized.isEmpty() || (chapterTitle == null && headings.isEmpty())) return normalized
    val labels = (headings + listOfNotNull(chapterTitle)).mapTo(mutableSetOf()) {
        it.trim().replace(headingWhitespace, " ").lowercase()
    }
    return normalized.lineSequence().dropWhile { line ->
        line.isBlank() || labels.remove(line.trim().replace(headingWhitespace, " ").lowercase())
    }.joinToString("\n")
}

/** Keep the typographic reading order while retaining a physical page anchor on every fragment. */
internal fun PdfChapter.render(
    displayTitle: String, imagePageMessage: String, imagePaths: Map<Int, String> = emptyMap()
): RenderedPdfChapter {
    val sections = mutableListOf<ChapterSection>()
    val body = StringBuilder()
    val list = listKind(title)
    val useInferredHeadings = title.isNotBlank() && list == null
    fun heading(title: String, index: Int) {
        val id = "pdf-section-" + (sections.size + 1)
        sections.add(ChapterSection(title, id))
        body.append("<h2 id=\"$id\" data-pdf-page=\"$index\">").append(escapeHtml(title)).append("</h2>\n")
    }

    // Delay the last paragraph until we know whether the next physical page completes it.
    // Notes must not separate two halves of the same sentence in the reader or TTS.
    val pending = mutableListOf<Pair<Int, String>>()
    val notes = mutableListOf<Pair<Int, String>>()
    fun flush() {
        if (pending.isNotEmpty()) {
            body.append("<p data-pdf-page=\"").append(pending.first().first).append("\">")
            pending.forEachIndexed { n, (page, text) ->
                if (n > 0) body.append("<span data-pdf-page=\"$page\">")
                body.append(escapeHtml(text))
                if (n > 0) body.append("</span>")
            }
            body.append("</p>\n")
            pending.clear()
        }
        for ((page, note) in notes) {
            body.append("<aside data-pdf-page=\"$page\" role=\"doc-footnote\" ")
                .append("style=\"margin:.65em 0;padding:.35em .75em;border-inline-start:.13em solid currentColor;")
                .append("font-size:.85em;opacity:.85\">")
                .append(escapeHtml(note)).append("</aside>\n")
        }
        notes.clear()
    }

    body.append("<h1 data-pdf-page=\"").append(pages.first().index).append("\">")
        .append(escapeHtml(displayTitle)).append("</h1>\n")
    var previous: PdfSourcePage? = null
    for (page in pages) {
        val index = page.index
        val image = imagePaths[index]
        // A rendered plate already includes its caption. Keep that text as an accessible fallback.
        val plate = page.captionOnly && image != null
        val text = if (plate) "" else page.bodyWithoutBookmarkLabels(displayTitle.takeIf { previous == null })
        if (page.headings.isNotEmpty() || text.isBlank()) flush()
        page.headings.forEach { heading(it, index) }
        if (page.imageOnly || plate) {
            if (image == null) {
                body.append("<p data-pdf-page=\"$index\">").append(escapeHtml(imagePageMessage)).append("</p>\n")
            } else {
                body.append("<figure data-pdf-page=\"$index\" style=\"margin:0\"><img src=\"")
                    .append(escapeHtml(image))
                    .append("\" alt=\"").append(escapeHtml(page.text))
                    .append("\" style=\"display:block;max-width:100%;height:auto;margin:auto\" /></figure>\n")
            }
        } else if (text.isBlank() && previous != null && page.headings.isEmpty() && page.notes.isEmpty()) {
            // A page containing only a running header or folio is not an image-only page.
            body.append("<span data-pdf-page=\"$index\" aria-hidden=\"true\"></span>\n")
        }
        for ((pos, paragraph) in paragraphs(text, list).withIndex()) {
            val line = paragraph.replace(hyphenatedBreak, "$1$2").replace('\n', ' ').trim()
            if (line.isEmpty()) continue
            if (useInferredHeadings && (line in page.sectionTitles || paragraph.trim() in page.sectionTitles)) {
                flush()
                heading(line, index)
                continue
            }
            val last = pending.lastOrNull()
            if (pos != 0 || list != null || last == null || !continues(previous, page, last.second, line)) {
                flush()
                pending.add(index to line)
            } else if (splitWord.containsMatchIn(last.second)) {
                // textAtPoint looks up one DOM text node, so keep the entire word on one side of the span.
                val prefix = last.second.dropLast(1).takeLastWhile { it.isLetter() || it in "-'’" }
                pending[pending.lastIndex] = last.first to last.second.dropLast(prefix.length + 1)
                pending.add(index to prefix + line)
            } else {
                pending[pending.lastIndex] = last.first to last.second + " "
                pending.add(index to line)
            }
        }
        page.notes.forEach { notes.add(index to it) }
        previous = page
    }
    flush()
    if (sections.isNotEmpty()) sections.add(0, ChapterSection(displayTitle, ""))
    return RenderedPdfChapter(chapterXhtml(displayTitle, body.toString()), sections)
}

private fun continues(previous: PdfSourcePage?, next: PdfSourcePage, tail: String, head: String): Boolean {
    if (previous == null || previous.index + 1 != next.index || previous.captionOnly || next.captionOnly ||
        previous.columns != 1 || next.columns != 1 || next.firstIndented || !head.first().isLowerCase()
    ) return false
    if (splitWord.containsMatchIn(tail)) return true
    // Avoid merging captions and chapter-front labels into the next page.
    return tail.length >= 30 && (tail.last().isLetter() || tail.last() in ",;—")
}
