package com.linguareader.shared.importer

import com.linguareader.shared.data.Book
import com.linguareader.shared.data.Chapter
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser
import java.io.File
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** Imports a FictionBook (FB2) XML file into the same chapter-based book model. */
class Fb2Importer(private val booksDir: File) {
    /** [source] 由调用方负责生命周期。 */
    fun import(source: File, fallbackTitle: String): Book {
        require(source.isFile && source.length() > 0) { "文件内容为空" }
        val id = ImportSupport.sha256(source).take(20)
        try {
            return publishGeneratedBook(booksDir, id, "fb2") { output ->
                val parsed = parseFb2(source, fallbackTitle) { name, bytes ->
                    File(output, name).writeBytes(bytes)
                }
                val chapters = parsed.chapters.mapIndexed { index, chapter ->
                    val file = File(output, chapter.fileName ?: "chapter_%03d.xhtml".format(index + 1))
                    file.writeText(fb2Xhtml(chapter.title, chapter.bodyHtml), Charsets.UTF_8)
                    Chapter(
                        title = chapter.title.ifBlank { "第 ${index + 1} 章" },
                        relativePath = file.name
                    )
                }
                require(chapters.isNotEmpty()) { "FB2 中没有可阅读的章节" }
                Book(
                    id = id,
                    title = parsed.title.ifBlank { "未命名图书" },
                    author = parsed.author.ifBlank { "未知作者" },
                    extractedDir = output.absolutePath,
                    coverRelativePath = parsed.coverRelativePath,
                    chapters = chapters,
                    addedAt = System.currentTimeMillis(),
                    sourceFormat = "fb2"
                )
            }
        } catch (error: Throwable) {
            throw IllegalArgumentException(
                "无法导入该文件，请确认它是有效的 FB2 电子书：${error.message}",
                error
            )
        }
    }
}

data class Fb2Cover(val base64: String, val contentType: String)

data class Fb2Chapter(val title: String, val bodyHtml: String, val fileName: String? = null)

data class ParsedFb2(
    val title: String,
    val author: String,
    val cover: Fb2Cover?,
    val chapters: List<Fb2Chapter>,
    val coverRelativePath: String? = null
)

fun parseFb2(xml: String, fallbackTitle: String, writeImage: (String, ByteArray) -> Unit = { _, _ -> }): ParsedFb2 =
    parseFb2(Jsoup.parse(xml, "", Parser.xmlParser()), fallbackTitle, writeImage)

internal fun parseFb2(source: File, fallbackTitle: String, writeImage: (String, ByteArray) -> Unit): ParsedFb2 =
    source.inputStream().buffered().use { input ->
        parseFb2(Jsoup.parse(input, null, "", Parser.xmlParser()), fallbackTitle, writeImage)
    }

private fun Element.imageData(): String {
    val raw = textNodes().singleOrNull()?.wholeText ?: wholeText()
    return if (raw.any(Char::isWhitespace)) raw.filterNot(Char::isWhitespace) else raw
}

@OptIn(ExperimentalEncodingApi::class)
private fun parseFb2(doc: Document, fallbackTitle: String, writeImage: (String, ByteArray) -> Unit): ParsedFb2 {
    val titleInfo = doc.selectFirst("title-info")
    val bookTitle = titleInfo?.selectFirst("book-title")?.text()?.trim().orEmpty()
    val author = titleInfo?.selectFirst("author")?.let { element ->
        val first = element.selectFirst("first-name")?.text()?.trim().orEmpty()
        val last = element.selectFirst("last-name")?.text()?.trim().orEmpty()
        listOf(first, last).filter(String::isNotBlank).joinToString(" ")
    }.orEmpty()
    val binaries = doc.select("binary[id]").associateBy { it.id() }
    val coverId = titleInfo?.selectFirst("coverpage image")?.let(::imageHref)?.removePrefix("#")
    val cover = binaries[coverId]?.let {
        Fb2Cover(it.imageData(), it.attr("content-type").substringBefore(';').trim())
    }
    val paths = mutableMapOf<String, String>()
    fun imagePath(id: String): String = paths.getOrPut(id) {
        val binary = binaries[id] ?: return@getOrPut ""
        val type = binary.attr("content-type").substringBefore(';').trim().lowercase()
        val extension = when (type) {
            "image/jpeg", "image/jpg" -> "jpg"
            "image/png" -> "png"
            "image/gif" -> "gif"
            "image/webp" -> "webp"
            else -> return@getOrPut ""
        }
        val encoded = if (id == coverId && cover != null) cover.base64 else binary.imageData()
        val bytes = try {
            Base64.decode(encoded)
        } catch (_: IllegalArgumentException) {
            return@getOrPut ""
        }
        if (bytes.isEmpty()) return@getOrPut ""
        // FB2 IDs are references, not filenames. Reuse the same local asset across chapters.
        val name = if (id == coverId) "cover.$extension" else "image-${paths.size + 1}.$extension"
        writeImage(name, bytes)
        name
    }
    val coverPath = coverId?.let(::imagePath)?.takeIf(String::isNotEmpty)
    fun renderImage(image: Element): String {
        val href = imageHref(image)
        if (!href.startsWith('#')) return ""
        val path = imagePath(href.drop(1))
        return if (path.isEmpty()) "" else """<img src="$path" alt="${escapeHtml(image.attr("alt"))}"/>"""
    }
    val bookBodies = doc.select("FictionBook > body")
    val mainBody = bookBodies.firstOrNull { it.attr("name").isBlank() } ?: bookBodies.firstOrNull()
        ?: throw IllegalArgumentException("缺少 body")
    val supplements = bookBodies.filter { it !== mainBody }
    val references = mutableMapOf<String, String>()
    supplements.forEachIndexed { index, body ->
        body.select("[id]").forEachIndexed { targetIndex, element ->
            val fragment = "note-" + (targetIndex + 1)
            element.attr("data-lr-fb2-id", fragment)
            references.getOrPut(element.id()) { "notes_" + (index + 1) + ".xhtml#" + fragment }
        }
    }
    if (references.isNotEmpty()) {
        doc.select("body a").forEach { link ->
            val href = imageHref(link)
            if (href.startsWith('#')) references[href.drop(1)]?.let { link.attr("data-lr-fb2-href", it) }
        }
    }
    val sections = mainBody.children().filter { it.tagName().equals("section", ignoreCase = true) }
    val chapters = if (sections.isNotEmpty()) {
        val bodies = List(sections.size) { mutableListOf<String>() }
        var sectionIndex = -1
        for (child in mainBody.children()) {
            when (child.tagName().lowercase()) {
                "section" -> bodies[++sectionIndex].addAll(flattenFb2Element(child, 0, ::renderImage))
                "image" -> renderImage(child).takeIf(String::isNotEmpty)?.let(bodies[sectionIndex.coerceAtLeast(0)]::add)
            }
        }
        sections.mapIndexed { index, section ->
            val title = section.children()
                .firstOrNull { it.tagName().equals("title", ignoreCase = true) }
                ?.text()?.trim().orEmpty()
            Fb2Chapter(title, bodies[index].joinToString("\n"))
        }
    } else {
        listOf(Fb2Chapter("", flattenFb2Element(mainBody, 0, ::renderImage).joinToString("\n")))
    }
    val extraChapters = supplements.mapIndexed { index, body ->
        val name = body.children().firstOrNull { it.tagName().equals("title", true) }?.text()
            ?.takeIf(String::isNotBlank) ?: body.attr("name")
        Fb2Chapter(name, flattenFb2Element(body, 0, ::renderImage).joinToString("\n"), "notes_" + (index + 1) + ".xhtml")
    }
    return ParsedFb2(
        title = bookTitle.ifBlank { fallbackTitle },
        author = author,
        cover = cover,
        coverRelativePath = coverPath,
        chapters = (chapters + extraChapters).filter { it.bodyHtml.isNotBlank() || it.title.isNotBlank() }
    )
}

private fun imageHref(image: Element): String = image.attributes()
    .firstOrNull { it.key.substringAfterLast(':') == "href" }?.value.orEmpty().trim()

fun flattenFb2Element(element: Element, depth: Int, renderImage: (Element) -> String = { "" }): List<String> {
    val out = mutableListOf<String>()
    for (child in element.children()) {
        if (child.hasAttr("data-lr-fb2-id")) out.add("""<span id="${escapeHtml(child.attr("data-lr-fb2-id"))}"></span>""")
        when (child.tagName().lowercase()) {
            "title" -> {
                val title = if (child.selectFirst("image") == null) escapeHtml(child.text().trim())
                    else child.children().joinToString(" ") { inlineHtml(it, renderImage).trim() }
                val level = (depth + 1).coerceAtMost(4)
                if (title.isNotBlank()) out.add("<h$level>$title</h$level>")
            }
            "p", "subtitle" -> inlineHtml(child, renderImage).trim().takeIf(String::isNotBlank)?.let { out.add("<p>$it</p>") }
            "section" -> out.addAll(flattenFb2Element(child, depth + 1, renderImage))
            "cite", "epigraph", "annotation" -> out.addAll(flattenFb2Element(child, depth, renderImage))
            "table" -> tableHtml(child, renderImage).takeIf(String::isNotBlank)?.let(out::add)
            "poem" -> {
                val lines = child.select("v").map { inlineHtml(it, renderImage).trim() }.filter(String::isNotBlank)
                if (lines.isNotEmpty()) {
                    out.add("<p>${lines.joinToString("<br/>")}</p>")
                }
            }
            "image" -> renderImage(child).takeIf(String::isNotEmpty)?.let(out::add)
            "empty-line" -> Unit
            else -> child.text().trim().takeIf(String::isNotBlank)?.let { text ->
                out.add("<p>${escapeHtml(text)}</p>")
            }
        }
    }
    return out
}

/**
 * 把 FB2 行内标记转成 XHTML 片段。
 *
 * **有意不新增叶块**：FB2 的 `emphasis`/`strong`/`strikethrough` 是行内元素，只改变
 * 字符与排版、不改变句号，所以修 4-4 不需要再动 `TtsPipelineContract.VERSION`
 * （该版本已在同批次因分句器改动升到 2）。`BLOCK_SELECTOR` 只认 `p`/`td`/`li` 等块级
 * 元素，行内标签进不去。
 */
private fun inlineHtml(element: Element, renderImage: (Element) -> String): String {
    val out = StringBuilder()
    fun walk(node: Element) {
        for (child in node.childNodes()) {
            if (child is TextNode) {
                out.append(escapeHtml(child.wholeText))
                continue
            }
            if (child !is Element) continue
            if (child.tagName().equals("image", ignoreCase = true)) {
                out.append(renderImage(child))
                continue
            }
            val mapped = when (child.tagName().lowercase()) {
                "emphasis" -> "em"
                "strong" -> "strong"
                "strikethrough" -> "s"
                "code" -> "code"
                "sup" -> "sup"
                "sub" -> "sub"
                "a" -> "a"
                else -> null
            }
            if (mapped == null) {
                walk(child)
            } else {
                out.append("<").append(mapped)
                if (mapped == "a" && child.hasAttr("data-lr-fb2-href")) {
                    out.append(" href=\"").append(escapeHtml(child.attr("data-lr-fb2-href"))).append('"')
                }
                out.append(">")
                walk(child)
                out.append("</").append(mapped).append(">")
            }
        }
    }
    walk(element)
    return out.toString()
}

/** FB2 `<table>` → XHTML 表格（审查 4-4：此前拍平成"表格单元甲表格单元乙"，无分隔）。 */
private fun tableHtml(table: Element, renderImage: (Element) -> String): String {
    val body = table.children().firstOrNull { it.tagName().equals("tbody", ignoreCase = true) } ?: table
    val rows = body.children().filter { it.tagName().equals("tr", ignoreCase = true) }
    if (rows.isEmpty()) return ""
    val cells = rows.joinToString("") { row ->
        val tds = row.children().filter {
            it.tagName().equals("td", ignoreCase = true) || it.tagName().equals("th", ignoreCase = true)
        }
        "<tr>" + tds.joinToString("") { cell ->
            val tag = if (cell.tagName().equals("th", ignoreCase = true)) "th" else "td"
            "<$tag>${inlineHtml(cell, renderImage).trim().ifBlank { "&nbsp;" }}</$tag>"
        } + "</tr>"
    }
    return "<table>$cells</table>"
}

fun fb2Xhtml(title: String, bodyHtml: String): String = chapterXhtml(title, bodyHtml)
