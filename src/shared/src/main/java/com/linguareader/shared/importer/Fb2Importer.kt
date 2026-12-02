package com.linguareader.shared.importer

import com.linguareader.shared.data.Book
import com.linguareader.shared.data.BookDeletionPaths
import com.linguareader.shared.data.Chapter
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser
import java.io.File
import java.util.UUID
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** Imports a FictionBook (FB2) XML file into the same chapter-based book model. */
class Fb2Importer(private val booksDir: File) {
    /** [source] 由调用方负责生命周期。 */
    fun import(source: File, fallbackTitle: String): Book {
        require(source.isFile && source.length() > 0) { "文件内容为空" }
        val id = ImportSupport.sha256(source).take(20)
        val destination = File(booksDir, id)
        val work = File(booksDir, ".fb2-" + UUID.randomUUID())
        val published = File(destination, "fb2")
        try {
            check(work.mkdirs()) { "无法创建 FB2 导入目录" }
            val parsed = parseFb2(source.readText(Charsets.UTF_8), fallbackTitle) { name, bytes ->
                File(work, name).writeBytes(bytes)
            }
            val chapters = parsed.chapters.mapIndexed { index, chapter ->
                val file = File(work, "chapter_%03d.xhtml".format(index + 1))
                file.writeText(fb2Xhtml(chapter.title, chapter.bodyHtml), Charsets.UTF_8)
                Chapter(
                    title = chapter.title.ifBlank { "第 ${index + 1} 章" },
                    relativePath = "fb2/${file.name}"
                )
            }
            require(chapters.isNotEmpty()) { "FB2 中没有可阅读的章节" }
            // Publish the complete book at once. Legacy chapters and shelf metadata remain readable during import.
            check(destination.isDirectory || destination.mkdirs()) { "无法保存 FB2" }
            if (!work.renameTo(published)) {
                check(published.isDirectory) { "无法保存 FB2 章节" }
                // Same source hash: repair missing or damaged generated files without replacing shelf data.
                for (generated in checkNotNull(work.listFiles())) {
                    val target = File(published, generated.name)
                    if (target.isFile && generated.length() == target.length() &&
                        ImportSupport.sha256(generated) == ImportSupport.sha256(target)) continue
                    val temp = File(published, ".${UUID.randomUUID()}.part")
                    try {
                        check(generated.renameTo(temp))
                        BookDeletionPaths.replaceFileAtomically(temp, target)
                    } finally {
                        temp.delete()
                    }
                }
            }
            return Book(
                id = id,
                title = parsed.title.ifBlank { "未命名图书" },
                author = parsed.author.ifBlank { "未知作者" },
                extractedDir = destination.absolutePath,
                coverRelativePath = parsed.coverRelativePath?.let { "fb2/$it" },
                chapters = chapters,
                addedAt = System.currentTimeMillis(),
                sourceFormat = "fb2"
            )
        } catch (error: Throwable) {
            throw IllegalArgumentException(
                "无法导入该文件，请确认它是有效的 FB2 电子书：${error.message}",
                error
            )
        } finally {
            work.deleteRecursively()
        }
    }
}

data class Fb2Cover(val base64: String, val contentType: String)

data class Fb2Chapter(val title: String, val bodyHtml: String)

data class ParsedFb2(
    val title: String,
    val author: String,
    val cover: Fb2Cover?,
    val chapters: List<Fb2Chapter>,
    val coverRelativePath: String? = null
)

@OptIn(ExperimentalEncodingApi::class)
fun parseFb2(xml: String, fallbackTitle: String, writeImage: (String, ByteArray) -> Unit = { _, _ -> }): ParsedFb2 {
    val doc = Jsoup.parse(xml, "", Parser.xmlParser())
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
        Fb2Cover(it.wholeText().filterNot(Char::isWhitespace), it.attr("content-type").substringBefore(';').trim())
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
        val encoded = if (id == coverId && cover != null) cover.base64 else binary.wholeText().filterNot(Char::isWhitespace)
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
    val mainBody = doc.selectFirst("body")
        ?: throw IllegalArgumentException("缺少 body")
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
    return ParsedFb2(
        title = bookTitle.ifBlank { fallbackTitle },
        author = author,
        cover = cover,
        coverRelativePath = coverPath,
        chapters = chapters.filter { it.bodyHtml.isNotBlank() || it.title.isNotBlank() }
    )
}

private fun imageHref(image: Element): String = image.attributes()
    .firstOrNull { it.key.substringAfterLast(':') == "href" }?.value.orEmpty().trim()

fun flattenFb2Element(element: Element, depth: Int, renderImage: (Element) -> String = { "" }): List<String> {
    val out = mutableListOf<String>()
    for (child in element.children()) {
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
                out.append("<").append(mapped).append(">")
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
