package com.linguareader.shared.importer

import com.linguareader.shared.data.Book
import com.linguareader.shared.data.Chapter
import com.linguareader.shared.packs.SafeZip
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import org.jsoup.parser.StreamParser
import java.io.File
import java.io.InputStreamReader
import java.net.URI
import java.util.UUID
import java.util.zip.ZipFile

class DocxImporter(private val booksDir: File) {
    fun import(source: File, fallbackTitle: String): Book {
        require(source.isFile && source.length() in 1..ImportSupport.MAX_SOURCE_BYTES) { "DOCX 文件为空或过大" }
        val part = ZipFile(source).use { mainPart(it) } ?: error("找不到 DOCX 正文")
        val id = ImportSupport.sha256(source).take(20)
        val work = File(booksDir, ".docx-" + UUID.randomUUID())
        val unpacked = File(work, "package")
        val output = File(work, "chapters")
        try {
            SafeZip.extract(source, unpacked, 10_000, ImportSupport.MAX_SOURCE_BYTES, "DOCX")
            check(output.mkdirs())
            val document = File(unpacked, part)
            val metadata = File(unpacked, "docProps/core.xml").optionalXml()
            val title = metadata?.selectFirst("*|title")?.text().orEmpty().ifBlank { fallbackTitle }.ifBlank { "未命名图书" }
            val author = metadata?.selectFirst("*|creator")?.text().orEmpty().ifBlank { "未知作者" }
            val chapters = DocxBody(unpacked, document, output).chapters(title)
            require(chapters.isNotEmpty()) { "DOCX 没有可阅读的正文" }

            // 同一内容的章节固定不变；完整生成后再发布，重复导入时保留已有书架数据。
            val directory = File(booksDir, id)
            check(directory.isDirectory || directory.mkdirs())
            val published = File(directory, "docx")
            check(output.renameTo(published) || published.isDirectory) { "无法保存 DOCX 章节" }
            return Book(id, title, author, directory.absolutePath, null, chapters, System.currentTimeMillis(), sourceFormat = "docx")
        } finally {
            work.deleteRecursively()
        }
    }

    companion object {
        const val MIME = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        private const val MAIN_TYPE = "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"

        internal fun mainPart(zip: ZipFile): String? {
            val types = zip.getEntry("[Content_Types].xml") ?: return null
            // Read at most 1 MiB of package metadata, including when the ZIP size is inaccurate.
            if (types.size !in 1..1_048_576) return null
            val bytes = ByteArray(types.size.toInt())
            zip.getInputStream(types).use { input ->
                java.io.DataInputStream(input).readFully(bytes)
                if (input.read() != -1) return null
            }
            val manifest = Jsoup.parse(bytes.inputStream(), null, "", Parser.xmlParser())
            val name = manifest.select("*|Override").firstOrNull { it.attr("ContentType") == MAIN_TYPE }
                ?.attr("PartName")?.removePrefix("/") ?: return null
            if (name.split('/').any { it.isEmpty() || it == "." || it == ".." } || '\\' in name || ':' in name) return null
            return name.takeIf { zip.getEntry(it)?.isDirectory == false }
        }
    }
}

private fun File.optionalXml() = takeIf { it.isFile && it.length() <= 4 * 1024 * 1024 }
    ?.inputStream()?.use { Jsoup.parse(it, null, "", Parser.xmlParser()) }

private val Element.localName get() = tagName().substringAfter(':')
private fun Element.value(name: String) = attributes().firstOrNull { it.key.substringAfter(':') == name }?.value.orEmpty()
private fun Element.child(name: String) = children().firstOrNull { it.localName == name }
private val headingStyle = Regex("""(?:heading|标题)\s*([1-6])""", RegexOption.IGNORE_CASE)

private class DocxBody(private val root: File, private val document: File, private val output: File) {
    private val relationships = File(document.parentFile, "_rels/" + document.name + ".rels").optionalXml()
        ?.select("*|Relationship")?.filterNot { it.attr("TargetMode").equals("External", true) }
        ?.associateBy { it.attr("Id") }.orEmpty()

    private fun target(relationship: Element): File? {
        val uri = runCatching { URI(relationship.attr("Target")) }.getOrNull() ?: return null
        if (uri.isAbsolute || uri.authority != null) return null
        val path = uri.path ?: return null
        val file = if (path.startsWith('/')) File(root, path.drop(1)) else File(document.parentFile, path)
        return file.canonicalFile.takeIf { it.path.startsWith(root.canonicalPath + File.separator) && it.isFile }
    }

    private val styles = relationships.values.firstOrNull { it.attr("Type").endsWith("/styles") }
        ?.let(::target)?.optionalXml()?.select("*|style")?.associateBy { it.value("styleId") }.orEmpty()
    private val images = mutableMapOf<File, String>()

    private fun headingLevel(paragraph: Element): Int? {
        val properties = paragraph.child("pPr") ?: return null
        fun outline(props: Element?) = props?.child("outlineLvl")?.value("val")?.toIntOrNull()
        outline(properties)?.let { return (it + 1).takeIf { n -> n in 1..6 } }
        var id = properties.child("pStyle")?.value("val").orEmpty()
        val seen = mutableSetOf<String>()
        while (id.isNotEmpty() && seen.add(id)) {
            val style = styles[id]
            outline(style?.child("pPr"))?.let { return (it + 1).takeIf { n -> n in 1..6 } }
            for (name in listOf(id, style?.child("name")?.value("val").orEmpty())) {
                headingStyle.matchEntire(name)?.let { return it.groupValues[1].toInt() }
            }
            id = style?.child("basedOn")?.value("val").orEmpty()
        }
        return null
    }

    fun chapters(title: String): List<Chapter> {
        val result = mutableListOf<Chapter>()
        val body = StringBuilder()
        var chapterTitle = title
        fun flush() {
            if (body.isEmpty()) return
            val name = "chapter_" + (result.size + 1) + ".xhtml"
            File(output, name).writeText(chapterXhtml(chapterTitle, body.toString()))
            result += Chapter(chapterTitle, "docx/" + name)
            body.setLength(0)
        }
        fun block(el: Element, depth: Int = 0) {
            require(depth < 128) { "DOCX 正文嵌套过深" }
            when (el.localName) {
                "p" -> {
                    val level = headingLevel(el)
                    val html = inline(el)
                    if (html.isBlank()) return
                    val text = el.select("*|t").joinToString("") { it.wholeText() }.trim()
                    if (level == 1 && text.isNotEmpty()) {
                        flush()
                        chapterTitle = text
                    } else if (body.length >= 128 * 1024) {
                        flush()
                        chapterTitle = "$title · " + (result.size + 1)
                    }
                    val tag = if (level == null) "p" else "h$level"
                    body.append("<$tag>$html</$tag>\n")
                }
                "tbl" -> inline(el).takeIf { it.isNotBlank() }?.let { body.append(it).append('\n') }
                "sdt", "sdtContent", "ins", "customXml" -> el.children().forEach { block(it, depth + 1) }
            }
        }
        document.inputStream().buffered().use { input ->
            input.mark(4)
            val a = input.read()
            val b = input.read()
            input.reset()
            val charset = when {
                a == 0xFF && b == 0xFE || a == '<'.code && b == 0 -> Charsets.UTF_16LE
                a == 0xFE && b == 0xFF || a == 0 && b == '<'.code -> Charsets.UTF_16BE
                else -> Charsets.UTF_8
            }
            StreamParser(Parser.xmlParser()).parse(InputStreamReader(input, charset), "").use { xml ->
                // selectNext uses java.util.stream internally; the iterator also works on API 23.
                for (el in xml.iterator()) {
                    val parent = el.parent() ?: continue
                    if (parent.localName != "body" || parent.parent()?.localName != "document") continue
                    block(el)
                    el.remove()
                }
            }
        }
        flush()
        return result
    }

    private fun inline(el: Element, depth: Int = 0): String {
        require(depth < 128) { "DOCX 正文嵌套过深" }
        fun children() = el.children().joinToString("") { inline(it, depth + 1) }
        return when (el.localName) {
            "t" -> escapeHtml(el.wholeText())
            "br", "cr" -> "<br/>"
            "tab" -> "&#160;&#160;&#160;&#160;"
            "noBreakHyphen" -> "‑"
            "softHyphen" -> "&#173;"
            "p", "hyperlink", "sdt", "sdtContent", "ins", "smartTag", "customXml" -> children()
            "r" -> {
                var html = children()
                if (html.isEmpty()) return ""
                val props = el.child("rPr")
                fun enabled(name: String) = props?.child(name)?.value("val")?.lowercase()?.let { it !in setOf("0", "false", "off") } == true
                if (enabled("b")) html = "<strong>$html</strong>"
                if (enabled("i")) html = "<em>$html</em>"
                html
            }
            "tbl" -> "<table>" + children() + "</table>"
            "tr" -> "<tr>" + children() + "</tr>"
            "tc" -> "<td>" + el.children().joinToString("") {
                val content = inline(it, depth + 1)
                if (it.localName == "p") "<p>$content</p>" else content
            } + "</td>"
            "AlternateContent" -> el.children().firstNotNullOfOrNull { option ->
                option.children().joinToString("") { inline(it, depth + 1) }.ifBlank { null }
            }.orEmpty()
            "drawing", "pict" -> {
                val ref = el.selectFirst("*|blip")?.value("embed") ?: el.selectFirst("*|imagedata")?.value("id")
                val image = relationships[ref]?.takeIf { it.attr("Type").endsWith("/image") }?.let(::target)
                if (image == null || image.extension.lowercase() !in setOf("png", "jpg", "jpeg", "gif", "webp")) return ""
                val name = images.getOrPut(image) {
                    val file = File(output, "image-" + (images.size + 1) + "." + image.extension.lowercase())
                    image.copyTo(file)
                    file.name
                }
                "<img src=\"$name\" alt=\"\" style=\"max-width:100%;height:auto\"/>"
            }
            else -> ""
        }
    }
}
