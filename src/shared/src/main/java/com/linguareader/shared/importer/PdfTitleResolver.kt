package com.linguareader.shared.importer

/**
 * 解析 PDF 导入后的展示书名。
 *
 * 部分 PDF 的元数据 title 是自动文件名或 ISBN 标识（如 `0198752776.pdf`），不适合当书名；
 * 这类值回退到导入文件名（调用方已去掉扩展名）。合法书名必须保留，包括 `1984` 这类
 * 短数字书名、正常含数字书名以及 `Sample PDF` 这类普通标题。
 */
object PdfTitleResolver {
    private const val DEFAULT_TITLE = "未命名图书"

    /** 明显属于文件扩展名的后缀集合（小写、不含点）。 */
    private val fileExtensionSuffixes = setOf(
        "pdf", "doc", "docx", "txt", "epub", "mobi", "azw", "azw3", "fb2", "rtf", "djvu",
        "html", "htm", "xhtml", "odt", "md", "zip", "rar", "7z", "csv", "xls", "xlsx", "ppt", "pptx"
    )
    private val longNumericTitle = Regex("""^\d{8,}$""")

    /**
     * @param metadataTitle PDF 文档信息里的 title
     * @param fallbackTitle 导入文件名（通常已去扩展名）
     * @param unnamedTitle 元数据与文件名都为空时的兜底书名
     */
    fun resolve(
        metadataTitle: String?,
        fallbackTitle: String?,
        unnamedTitle: String = DEFAULT_TITLE
    ): String {
        val metadata = metadataTitle?.trim().orEmpty()
        val fallback = fallbackTitle?.trim().orEmpty()
        val chosen = when {
            metadata.isNotEmpty() && !looksLikeAutoIdentifier(metadata) -> metadata
            fallback.isNotEmpty() -> fallback
            else -> metadata
        }
        return chosen.ifBlank { unnamedTitle }
    }

    internal fun looksLikeAutoIdentifier(title: String): Boolean {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return false
        if (hasFileExtensionSuffix(trimmed)) return true
        if (longNumericTitle.matches(trimmed)) return true
        return looksLikeIsbn(trimmed)
    }

    private fun hasFileExtensionSuffix(title: String): Boolean {
        val dot = title.lastIndexOf('.')
        if (dot < 0 || dot == title.lastIndex) return false
        return title.substring(dot + 1).trim().lowercase() in fileExtensionSuffixes
    }

    /** ISBN-10 / ISBN-13 样式：可选连字符/空格分隔的 10 或 13 位标识（ISBN-10 末位可为 X）。 */
    private fun looksLikeIsbn(title: String): Boolean {
        val compact = title.filterNot { it == '-' || it.isWhitespace() }
        if (compact.length != 10 && compact.length != 13) return false
        val body = if (compact.last().equals('X', ignoreCase = true)) compact.dropLast(1) else compact
        return body.isNotEmpty() && body.all(Char::isDigit)
    }
}
