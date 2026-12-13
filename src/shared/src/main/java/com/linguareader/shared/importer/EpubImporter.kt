package com.linguareader.shared.importer

import com.linguareader.shared.data.Book
import com.linguareader.shared.packs.SafeZip
import com.linguareader.shared.data.Chapter
import com.linguareader.shared.data.ChapterSection
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.parser.Parser
import java.io.File
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

class EpubImporter(private val booksDir: File) {
    /** [source] 由调用方负责生命周期（Android facade 传临时拷贝并自删；桌面传原文件）。 */
    fun import(source: File): Book {
        require(source.isFile && source.length() > 0) { "文件内容为空" }
        val id = ImportSupport.sha256(source).take(20)
        try {
            return publishGeneratedBook(booksDir, id, "epub") { output ->
                extractSafely(source, output)
                parsePackage(output, id)
            }
        } catch (error: Throwable) {
            throw IllegalArgumentException(
                "无法导入该文件，请确认它是未加密的 EPUB：${error.message}",
                error
            )
        }
    }


    private fun extractSafely(epub: File, destination: File) {
        // 护栏的唯一实现在 SafeZip（资源包安装共用同一份）：路径穿越、条目数、
        // 解压总量。这里只给 EPUB 自己的阈值与消息前缀。
        SafeZip.extract(
            zip = epub,
            destination = destination,
            maxEntries = 10_000,
            maxBytes = 500L * 1024 * 1024,
            label = "EPUB"
        )
    }

    private fun parsePackage(inputRoot: File, id: String): Book {
        // Android exposes the same sandbox through /data/user/0 and /data/data.
        // Normalize once so relative chapter paths never contain ".." segments.
        val root = inputRoot.canonicalFile
        val container = File(root, "META-INF/container.xml")
        require(container.exists()) { "缺少 META-INF/container.xml" }
        val containerDoc = Jsoup.parse(container, "UTF-8", "", Parser.xmlParser())
        val packagePath = containerDoc.selectFirst("rootfile")?.attr("full-path")
            ?.takeIf { it.isNotBlank() }
            ?: error("找不到 EPUB package document")
        val packageFile = File(root, packagePath).canonicalFile
        require(packageFile.exists()) { "找不到 OPF 文件" }
        require(packageFile.path.startsWith(root.canonicalPath + File.separator)) { "OPF 路径不安全" }

        val opf = Jsoup.parse(packageFile, "UTF-8", "", Parser.xmlParser())
        val title = textOf(opf, "dc|title", "title").ifBlank { "未命名图书" }
        val author = textOf(opf, "dc|creator", "creator").ifBlank { "未知作者" }
        val opfDir = packageFile.parentFile ?: root

        val manifest = opf.select("manifest > item, item").associateBy { it.attr("id") }
        val spineIds = opf.select("spine > itemref, itemref").map { it.attr("idref") }
        require(spineIds.isNotEmpty()) { "EPUB 没有可阅读章节" }

        val nav = manifest.values.firstOrNull { "nav" in it.attr("properties").split(' ') }
        val toc = nav ?: manifest[opf.selectFirst("spine")?.attr("toc")]
        val sections = navigationEntries(root, opfDir, toc?.attr("href"), ncx = nav == null)
        val chapters = spineIds.mapIndexed { index, idRef ->
            val item = requireNotNull(manifest[idRef]) { "EPUB 书脊缺少章节定义：$idRef" }
            val href = decodeHref(item.attr("href").substringBefore('#').substringBefore('?'))
            val declared = File(opfDir, href).canonicalFile
            // Some older packages put a bare XHTML name (often the title page) at
            // the ZIP root. Never reinterpret a directory, URL or traversal path.
            val file = if (!declared.exists() && opfDir != root &&
                href.none { it in "/\\:" } && href.substringAfterLast('.', "").lowercase() in setOf("xhtml", "html", "htm")
            ) File(root, href).canonicalFile else declared
            require(file.isFile && file.path.startsWith(root.path + File.separator)) { "EPUB 找不到章节：$href" }
            val heading = sanitizeHtml(file)
            val relative = file.relativeTo(root).invariantSeparatorsPath
            val links = sections[relative].orEmpty()
            Chapter(
                title = links.firstOrNull { it.fragment.isEmpty() }?.title ?: heading
                    ?: links.firstOrNull()?.title ?: "第 ${index + 1} 章",
                relativePath = relative,
                sections = links
            )
        }
        require(chapters.isNotEmpty()) { "没有找到可渲染的 XHTML 章节" }

        val coverItem = manifest.values.firstOrNull {
            it.attr("properties").split(" ").contains("cover-image")
        } ?: opf.selectFirst("meta[name=cover]")?.attr("content")?.let { manifest[it] }
        val coverPath = coverItem?.attr("href")?.let(::decodeHref)?.let {
            File(opfDir, it).canonicalFile
        }?.takeIf { it.exists() && it.path.startsWith(root.canonicalPath + File.separator) }
            ?.relativeTo(root)?.invariantSeparatorsPath

        return Book(
            id = id,
            title = title.trim(),
            author = author.trim(),
            extractedDir = root.absolutePath,
            coverRelativePath = coverPath,
            chapters = chapters,
            addedAt = System.currentTimeMillis()
        )
    }

    private fun sanitizeHtml(file: File): String? {
        val doc = Jsoup.parse(file, "UTF-8")
        doc.outputSettings()
            .syntax(Document.OutputSettings.Syntax.xml)
            .escapeMode(org.jsoup.nodes.Entities.EscapeMode.xhtml)
            .prettyPrint(false)
        doc.select("script, iframe, object, embed").remove()
        doc.select("meta[name=viewport]").remove()
        doc.head().prependElement("meta")
            .attr("name", "viewport")
            .attr(
                "content",
                "width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no"
            )
        doc.allElements.forEach { element ->
            element.attributes().asList()
                .filter { it.key.startsWith("on", ignoreCase = true) }
                .forEach { element.removeAttr(it.key) }
        }
        file.writeText(doc.outerHtml())
        return sequenceOf(doc.selectFirst("h1")?.text(), doc.selectFirst("h2")?.text(), doc.title())
            .firstOrNull { !it.isNullOrBlank() }
    }

    private fun navigationEntries(root: File, opfDir: File, href: String?, ncx: Boolean): Map<String, List<ChapterSection>> {
        if (href.isNullOrBlank()) return emptyMap()
        val file = File(opfDir, decodeHref(href.substringBefore('#'))).canonicalFile
        if (!file.isFile || !file.path.startsWith(root.path + File.separator)) return emptyMap()
        val doc = if (ncx) Jsoup.parse(file, null, "", Parser.xmlParser()) else Jsoup.parse(file, null)
        val links = if (ncx) {
            doc.select("navMap navPoint").mapNotNull { point ->
                val content = point.children().firstOrNull { it.tagName().equals("content", true) }
                val label = point.children().firstOrNull { it.tagName().equals("navLabel", true) }
                content?.attr("src")?.let { it to label?.text().orEmpty() }
            }
        } else {
            val nav = doc.select("nav").firstOrNull { "toc" in it.attr("epub:type").split(' ') }
                ?: doc.selectFirst("nav") ?: doc
            nav.select("a[href]").map { it.attr("href") to it.text() }
        }
        val entries = mutableMapOf<String, MutableList<ChapterSection>>()
        for ((target, title) in links) {
            if (title.isBlank() || target.isBlank() || target.contains("://")) continue
            val path = decodeHref(target.substringBefore('#').substringBefore('?'))
            val dest = if (path.isEmpty()) file else File(file.parentFile, path).canonicalFile
            if (!dest.path.startsWith(root.path + File.separator)) continue
            val section = ChapterSection(title.trim(), decodeHref(target.substringAfter('#', "")))
            entries.getOrPut(dest.relativeTo(root).invariantSeparatorsPath) { mutableListOf() }.add(section)
        }
        return entries
    }

    private fun textOf(doc: Document, vararg selectors: String): String {
        selectors.forEach { selector ->
            runCatching { doc.selectFirst(selector)?.text() }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?.let { return it }
        }
        return ""
    }

    private fun decodeHref(value: String): String =
        URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8.name())

}
