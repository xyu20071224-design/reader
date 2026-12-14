package com.linguareader.shared.importer

import com.linguareader.shared.data.Book
import com.linguareader.shared.packs.SafeZip
import com.linguareader.shared.data.Chapter
import com.linguareader.shared.data.ChapterSection
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import org.w3c.dom.Document as DomDocument
import org.w3c.dom.Element as DomElement
import org.w3c.dom.Node
import org.xml.sax.ErrorHandler
import org.xml.sax.InputSource
import org.xml.sax.SAXParseException
import java.io.ByteArrayInputStream
import java.io.File
import java.io.StringReader
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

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
        rejectDrmProtectedContent(root)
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
        rejectFixedLayout(opf)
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
            // Some older packages put a bare XHTML name (often the title page) at
            // the ZIP root. Never reinterpret a directory, URL or traversal path.
            val file = requireNotNull(resolveBareRootFallback(root, opfDir, href, XHTML_EXTENSIONS)) {
                "EPUB 找不到章节：$href"
            }
            require(file.isFile) { "EPUB 找不到章节：$href" }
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

    /** 固定排版 EPUB 无法按流式重排阅读；命中任一 EPUB/Apple 约定即拒绝。 */
    private fun rejectFixedLayout(opf: Document) {
        for (element in opf.allElements) {
            when (tagLocalName(element)) {
                "meta" -> {
                    if (element.attr("property").trim().equals("rendition:layout", ignoreCase = true) &&
                        element.text().trim().equals("pre-paginated", ignoreCase = true)
                    ) {
                        throw IllegalArgumentException("该 EPUB 为固定排版（rendition:layout=pre-paginated），暂不支持导入")
                    }
                    if (element.attr("name").trim().equals("fixed-layout", ignoreCase = true) &&
                        element.attr("content").trim().equals("true", ignoreCase = true)
                    ) {
                        throw IllegalArgumentException("该 EPUB 为固定排版（fixed-layout=true），暂不支持导入")
                    }
                }
                "item" -> {
                    val tokens = element.attr("properties").trim().split(Regex("\\s+"))
                    if (tokens.any { it.equals("rendition:layout-pre-paginated", ignoreCase = true) }) {
                        throw IllegalArgumentException("该 EPUB 为固定排版（rendition:layout-pre-paginated），暂不支持导入")
                    }
                }
            }
        }
    }

    /**
     * 读取 META-INF/encryption.xml：只允许字体混淆，其余加密一律按 DRM 拒绝。
     * 用严格的 XML 解析器（而非容错的 Jsoup XML 解析）才能把畸形/截断的
     * encryption.xml 判为「无法解析」，避免畸形结构被静默当成「无加密」。
     */
    private fun rejectDrmProtectedContent(root: File) {
        val encryptionFile = File(root, "META-INF/encryption.xml")
        if (!encryptionFile.exists()) return
        if (!encryptionFile.isFile) throw IllegalArgumentException(ENCRYPTION_UNREADABLE)
        val bytes = runCatching { encryptionFile.readBytes() }
            .getOrElse { throw IllegalArgumentException(ENCRYPTION_UNREADABLE, it) }
        // OCF 的 encryption.xml 不需要 DTD；含 DTD/实体声明的文件按无法解析处理，避免实体解析。
        if (bytes.toString(StandardCharsets.UTF_8).contains(Regex("<!DOCTYPE|<!ENTITY", RegexOption.IGNORE_CASE))) {
            throw IllegalArgumentException(ENCRYPTION_UNREADABLE)
        }
        val document = runCatching { parseEncryptionXml(bytes) }
            .getOrElse { throw IllegalArgumentException(ENCRYPTION_UNREADABLE, it) }
        val encryption = document.documentElement ?: throw IllegalArgumentException(ENCRYPTION_UNREADABLE)
        if (xmlLocalName(encryption) != "encryption") throw IllegalArgumentException(ENCRYPTION_UNREADABLE)
        val entries = childElements(encryption)
        if (entries.isEmpty() || entries.any { xmlLocalName(it) != "encrypteddata" }) {
            throw IllegalArgumentException(ENCRYPTION_UNREADABLE)
        }
        for (entry in entries) {
            val methods = childElements(entry).filter { xmlLocalName(it) == "encryptionmethod" }
            if (methods.isEmpty()) throw IllegalArgumentException(ENCRYPTION_UNREADABLE)
            for (method in methods) {
                val algorithm = attributeIgnoringCase(method, "Algorithm")?.trim().orEmpty()
                if (algorithm.isEmpty()) throw IllegalArgumentException(ENCRYPTION_UNREADABLE)
                if (algorithm !in FONT_OBFUSCATION_ALGORITHMS) {
                    throw IllegalArgumentException("该 EPUB 受 DRM 保护，暂不支持导入")
                }
            }
        }
    }

    private fun parseEncryptionXml(bytes: ByteArray): DomDocument {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            runCatching { isExpandEntityReferences = false }
            runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        }
        return factory.newDocumentBuilder().apply {
            setEntityResolver { _, _ -> InputSource(StringReader("")) }
            setErrorHandler(object : ErrorHandler {
                override fun warning(exception: SAXParseException) = Unit
                override fun error(exception: SAXParseException) { throw exception }
                override fun fatalError(exception: SAXParseException) { throw exception }
            })
        }.parse(ByteArrayInputStream(bytes))
    }

    private fun childElements(node: Node): List<DomElement> {
        val result = mutableListOf<DomElement>()
        val children = node.childNodes
        for (index in 0 until children.length) {
            (children.item(index) as? DomElement)?.let(result::add)
        }
        return result
    }

    private fun attributeIgnoringCase(element: DomElement, name: String): String? {
        val attributes = element.attributes
        for (index in 0 until attributes.length) {
            val attribute = attributes.item(index)
            val local = attribute.localName ?: attribute.nodeName.substringAfter(':')
            if (local.equals(name, ignoreCase = true)) return attribute.nodeValue
        }
        return null
    }

    private fun xmlLocalName(node: Node): String =
        (node.localName ?: node.nodeName).substringAfter(':').lowercase()

    private fun tagLocalName(element: Element): String =
        element.tagName().substringAfter(':').lowercase()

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
        val navHref = decodeHref(href.substringBefore('#'))
        val file = resolveBareRootFallback(root, opfDir, navHref, NAV_DOCUMENT_EXTENSIONS)
        if (file == null || !file.isFile) return emptyMap()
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
            val dest = if (path.isEmpty()) {
                file
            } else {
                resolveBareRootFallback(root, file.parentFile, path, XHTML_EXTENSIONS) ?: continue
            }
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

    /**
     * 解析 [baseDir] 下的相对路径 [href]（已 URL 解码、去掉 fragment/query）指向的文件。
     *
     * 先在 [baseDir] 下按声明位置 canonical 解析，存在就用；只有声明位置不存在、
     * [baseDir] 不是 EPUB 根目录、[href] 是不含 `/` `\` `:` 的纯文件名且扩展名在
     * [extensions] 白名单（忽略大小写）内时，才回退到 [root] 下的同名裸文件。
     * 结果统一 canonical 归一化并限制在 [root] 内，越界返回 null。
     */
    private fun resolveBareRootFallback(
        root: File,
        baseDir: File,
        href: String,
        extensions: Set<String>,
    ): File? {
        val declared = File(baseDir, href).canonicalFile
        val candidate = when {
            declared.exists() || baseDir == root -> declared
            href.any { it in "/\\:" } -> declared
            href.substringAfterLast('.', "").lowercase() !in extensions -> declared
            else -> File(root, href).canonicalFile
        }
        return candidate.takeIf { it.path.startsWith(root.path + File.separator) }
    }

    private companion object {
        const val ENCRYPTION_UNREADABLE = "无法解析 EPUB 加密信息"

        val XHTML_EXTENSIONS = setOf("xhtml", "html", "htm")
        val NAV_DOCUMENT_EXTENSIONS = XHTML_EXTENSIONS + "ncx"

        val FONT_OBFUSCATION_ALGORITHMS = setOf(
            "http://www.idpf.org/2008/embedding",
            "http://ns.adobe.com/pdf/enc#RC"
        )
    }
}
