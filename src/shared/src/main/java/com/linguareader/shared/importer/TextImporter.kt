package com.linguareader.shared.importer

import com.linguareader.shared.data.Book
import com.linguareader.shared.data.Chapter
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** Imports a plain-text (TXT) file into the same chapter-based book model. */
class TextImporter(private val booksDir: File) {
    /** [source] 由调用方负责生命周期（Android facade 传临时拷贝并自删；桌面传原文件）。 */
    fun import(source: File, title: String): Book {
        source.let { require(it.isFile && it.length() > 0) { "文件内容为空" } }
        val id = ImportSupport.sha256(source).take(20)
        try {
            return publishGeneratedBook(booksDir, id, "txt") { output ->
                val text = decodeTextFile(source)
                val parsed = splitChapters(text)
                val chapters = parsed.mapIndexed { index, (chapterTitle, body) ->
                    val file = File(output, "chapter_%03d.xhtml".format(index + 1))
                    file.writeText(textToXhtml(chapterTitle, body, preserveLineBreaks = true), Charsets.UTF_8)
                    Chapter(
                        title = chapterTitle.ifBlank { "第 ${index + 1} 章" },
                        relativePath = file.relativeTo(output).invariantSeparatorsPath
                    )
                }
                require(chapters.isNotEmpty()) { "文件中没有可阅读的文本内容" }
                Book(
                    id = id,
                    title = title,
                    author = "未知作者",
                    extractedDir = output.absolutePath,
                    coverRelativePath = null,
                    chapters = chapters,
                    addedAt = System.currentTimeMillis(),
                    sourceFormat = "txt"
                )
            }
        } catch (error: Throwable) {
            throw IllegalArgumentException(
                "无法导入该文件，请确认它是可读取的文本文件：${error.message}",
                error
            )
        }
    }
}

fun decodeTextFile(file: File): String {
    val bytes = file.readBytes()
    val bom = detectBom(bytes)
    if (bom != null) {
        return decodeStrict(bytes, bom.size, Charset.forName(bom.name))
            ?: bytes.toString(Charsets.UTF_8)
    }
    return decodeStrict(bytes, 0, Charsets.UTF_8)
        ?: decodeStrict(bytes, 0, Charset.forName("GBK"))
        ?: bytes.toString(Charsets.ISO_8859_1)
}

private fun detectBom(bytes: ByteArray): Bom? = when {
    bytes.size >= 3 &&
        bytes[0] == 0xEF.toByte() &&
        bytes[1] == 0xBB.toByte() &&
        bytes[2] == 0xBF.toByte() -> Bom("UTF-8", 3)
    bytes.size >= 2 &&
        bytes[0] == 0xFF.toByte() &&
        bytes[1] == 0xFE.toByte() -> Bom("UTF-16LE", 2)
    bytes.size >= 2 &&
        bytes[0] == 0xFE.toByte() &&
        bytes[1] == 0xFF.toByte() -> Bom("UTF-16BE", 2)
    else -> null
}

private data class Bom(val name: String, val size: Int)

private fun decodeStrict(bytes: ByteArray, offset: Int, charset: Charset): String? = runCatching {
    charset.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes, offset, bytes.size - offset))
        .toString()
}.getOrNull()

fun splitChapters(text: String): List<Pair<String, String>> {
    val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
    val chapters = mutableListOf<Pair<String, MutableList<String>>>()
    var current: Pair<String, MutableList<String>>? = null
    for ((index, raw) in lines.withIndex()) {
        val line = raw.trim()
        val isTitle = chapterPatterns.any { it.containsMatchIn(line) } ||
            (line.length <= 80 && numberedTitle.matches(line) &&
                (index == 0 || lines[index - 1].isBlank()) &&
                // A numbered chapter has prose of its own. Adjacent numbered steps form a list.
                (index + 1 until lines.size).firstOrNull { lines[it].isNotBlank() }
                    ?.let { !numberedTitle.matches(lines[it].trim()) } == true &&
                (index - 1 downTo 0).firstOrNull { lines[it].isNotBlank() }
                    ?.let { !numberedTitle.matches(lines[it].trim()) } != false)
        if (isTitle) {
            if (current != null) chapters.add(current)
            current = line to mutableListOf()
        } else {
            if (current == null) current = "" to mutableListOf()
            current!!.second.add(raw)
        }
    }
    if (current != null) chapters.add(current)
    if (chapters.isEmpty()) chapters.add("" to mutableListOf())
    return chapters.map { (title, body) -> title to body.joinToString("\n") }
}

/**
 * 行末断词连字符：`exam-\n` 后接小写字母时，把 `-` 与换行一起去掉，恢复成一个词。
 *
 * 审查 4-5：PDF 抽取出来的行末常有排印断词（`exam-` + 换行），而本函数把段内 `\n`
 * 换成空格 ⇒ 正文与朗读里出现 `exam- ple`、点词也点不中。只在「字母-换行-小写字母」
 * 时合并，避免影响 `C-3PO`、`--` 分隔线这类正常连字符。
 */
private val hyphenatedLineBreak = Regex("""([A-Za-z])-\s*\n\s*([a-z])""")

/** Soft-wrapped prose has a common right margin: the next word would not have fit on the previous line.
 * Short stanzas, numbered steps, indent changes and a new speaker keep their explicit line breaks. */
private fun plainTextParagraph(text: String): String {
    if ('\n' !in text) return escapeHtml(text)
    val lines = text.split('\n')
    var minColumn = 0
    var maxColumn = Int.MAX_VALUE
    var fullLines = 0
    val upperBounds = IntArray(lines.size)
    for (index in 0 until lines.lastIndex) {
        val line = lines[index].trimEnd()
        val next = lines[index + 1]
        val first = next.firstOrNull() ?: continue
        if (line.length !in 36..160 || line.none(Char::isWhitespace) || first.isWhitespace() ||
            first in "\"'“‘«—–•-" || numberedTitle.matches(next)) continue
        val wordEnd = next.indexOfFirst(Char::isWhitespace).let { if (it < 0) next.length else it }
        upperBounds[index] = line.length + wordEnd
        minColumn = maxOf(minColumn, line.length)
        maxColumn = minOf(maxColumn, upperBounds[index])
        fullLines++
    }
    val fixedMargin = fullLines >= 2 && minColumn <= maxColumn
    return buildString {
        lines.forEachIndexed { index, line ->
            if (index > 0) {
                val previous = lines[index - 1].trimEnd()
                val singleContinuation = fullLines == 1 && previous.length >= 52 &&
                    line.firstOrNull()?.isLowerCase() == true && previous.lastOrNull()?.let { it !in ".!?。！？" } == true
                val soft = upperBounds[index - 1] > 0 && (fixedMargin || singleContinuation)
                append(if (soft) " " else "<br/>\n")
            }
            append(escapeHtml(line.trim()))
        }
    }
}

fun textToXhtml(title: String, body: String, preserveLineBreaks: Boolean = false): String {
    val paragraphs = body
        .split(Regex("""\n\s*\n"""))
        .map { it.replace(hyphenatedLineBreak, "$1$2").trim() }
        .filter { it.isNotBlank() }
        .joinToString("\n") { paragraph ->
            val contents = if (preserveLineBreaks) plainTextParagraph(paragraph) else escapeHtml(paragraph.replace('\n', ' '))
            "<p>$contents</p>"
        }
    // 审查 4-7：TXT 此前正文里零标题标签（章名只出现在 <title> 与书库章名里），
    // 滚动/朗读时看不到章内大标题。识别出的章节标题在这里落成 <h1>。
    val heading = title.takeIf { it.isNotBlank() }?.let { "<h1>${escapeHtml(it)}</h1>" }.orEmpty()
    val bodyHtml = listOf(heading, paragraphs).filter { it.isNotBlank() }.joinToString("\n")
    return chapterXhtml(title, bodyHtml)
}

fun chapterXhtml(title: String, bodyHtml: String): String = """<?xml version="1.0" encoding="UTF-8"?>
<html xmlns="http://www.w3.org/1999/xhtml"><head>
<meta charset="UTF-8"/>
<meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no"/>
<title>${escapeHtml(title)}</title>
</head><body>
${sanitizeXmlChars(bodyHtml).ifBlank { "<p></p>" }}
</body></html>"""

/**
 * 只保留 XML 1.0 合法字符（#x9、#xA、#xD、#x20..#xD7FF、#xE000..#xFFFD、#x10000..#x10FFFF），
 * 丢弃 C0 控制符、孤立代理项与 U+FFFE/U+FFFF。按 code point 遍历，合法代理对（emoji、扩展汉字）原样保留。
 *
 * PDF 缺 Unicode 映射的字形会抽出 U+0001/U+0002 等控制符，WebView 按 XML 解析带
 * `<?xml ...?>` 声明的章节文件时会整页报错，所有生成 XHTML 的路径都要经这里兜底。
 */
fun sanitizeXmlChars(value: String): String {
    var firstInvalid = -1
    var index = 0
    while (index < value.length) {
        val codePoint = value.codePointAt(index)
        if (!isValidXmlChar(codePoint)) {
            firstInvalid = index
            break
        }
        index += Character.charCount(codePoint)
    }
    if (firstInvalid < 0) return value
    val clean = StringBuilder(value.length)
    clean.append(value, 0, firstInvalid)
    index = firstInvalid
    while (index < value.length) {
        val codePoint = value.codePointAt(index)
        if (isValidXmlChar(codePoint)) clean.appendCodePoint(codePoint)
        index += Character.charCount(codePoint)
    }
    return clean.toString()
}

private fun isValidXmlChar(codePoint: Int): Boolean =
    codePoint == 0x9 || codePoint == 0xA || codePoint == 0xD ||
        codePoint in 0x20..0xD7FF || codePoint in 0xE000..0xFFFD || codePoint in 0x10000..0x10FFFF

fun escapeHtml(value: String): String = sanitizeXmlChars(value)
    .replace("&", "&amp;")
    .replace("<", "&lt;")
    .replace(">", "&gt;")
    .replace("\"", "&quot;")
    .replace("'", "&#39;")

val chapterPatterns = listOf(
    Regex("""^\s*(第\s*[0-9一二三四五六七八九十百千万零]+\s*[章节回卷部篇]).*$"""),
    Regex("""^\s*chapter\s+(\d+|[ivxlcdm]+)([:：.\s].*)?$""", RegexOption.IGNORE_CASE),
)

private val numberedTitle = Regex("""^\d{1,3}[.、]\s*.+$""")
