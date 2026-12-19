package com.linguareader.desktop

import com.linguareader.shared.data.Book
import com.linguareader.shared.data.Chapter
import com.linguareader.shared.data.replaceFileAtomically
import com.linguareader.shared.importer.ImportSupport
import com.linguareader.shared.importer.PdfLigatureRepair
import com.linguareader.shared.importer.PdfTitleResolver
import com.linguareader.shared.importer.chapterXhtml
import com.linguareader.shared.importer.escapeHtml
import com.linguareader.shared.importer.publishGeneratedBook
import com.linguareader.shared.sync.BookSourceFile
import org.apache.pdfbox.Loader
import org.apache.pdfbox.cos.COSArray
import org.apache.pdfbox.cos.COSDictionary
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.io.IOUtils
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.font.PDFont
import org.apache.pdfbox.text.PDFTextStripper
import org.apache.pdfbox.text.TextPosition
import java.io.File
import java.io.StringWriter
import java.nio.file.Files
import java.nio.file.StandardCopyOption

private const val MAX_PDF_PAGES = 1000
private val paragraphBreak = Regex("""\n\s*\n""")
private val hyphenatedBreak = Regex("""([A-Za-z])-\s*\n\s*([a-z])""")

internal fun importDesktopPdf(booksDir: File, source: File): Book {
    require(source.isFile && source.length() in 1..ImportSupport.MAX_SOURCE_BYTES) { "PDF 文件为空或超过 500 MB。" }
    check(booksDir.isDirectory || booksDir.mkdirs()) { "无法创建书库目录。" }
    val staged = Files.createTempFile(booksDir.toPath(), ".pdf-import-", ".tmp").toFile()
    try {
        copyBookSource(source, staged)
        val id = ImportSupport.sha256(staged).take(20)
        val book = publishGeneratedBook(booksDir, id, "pdf") { output ->
            Loader.loadPDF(staged, IOUtils.createTempFileOnlyStreamCache()).use { document ->
                val count = document.numberOfPages
                require(count in 1..MAX_PDF_PAGES) { "PDF 必须包含 1 至 $MAX_PDF_PAGES 页。" }
                val pages = MutableList(count) { "" }
                if (document.currentAccessPermission.canExtractContent()) {
                    val buffer = StringWriter()
                    val placeholderFonts = java.util.IdentityHashMap<PDFont, Boolean>()
                    object : PDFTextStripper() {
                        override fun startPage(page: PDPage) {
                            buffer.buffer.setLength(0)
                            super.startPage(page)
                        }

                        override fun endPage(page: PDPage) {
                            super.endPage(page)
                            pages[currentPageNo - 1] = buffer.toString().replace("\r\n", "\n").replace('\r', '\n')
                        }

                        override fun writeString(text: String, textPositions: MutableList<TextPosition>) {
                            super.writeString(
                                repairLigatureWord(text, textPositions, placeholderFonts),
                                textPositions
                            )
                        }
                    }.apply {
                        sortByPosition = true
                        writeText(document, buffer)
                    }
                }
                val chapters = pages.mapIndexed { page, text ->
                    val title = "第 ${page + 1} 页"
                    val name = "page-${page + 1}.xhtml"
                    val body = buildString {
                        append("<h1 data-pdf-page=\"$page\">").append(title).append("</h1>\n")
                        val paragraphs = text.trim().split(paragraphBreak).map { paragraph ->
                            paragraph.replace(hyphenatedBreak, "$1$2").replace('\n', ' ').trim()
                        }.filter(String::isNotBlank)
                        for (paragraph in paragraphs.ifEmpty { listOf("请查看此页原版。") }) {
                            append("<p data-pdf-page=\"$page\">").append(escapeHtml(paragraph)).append("</p>\n")
                        }
                    }
                    File(output, name).writeText(chapterXhtml(title, body))
                    Chapter(title, name)
                }
                val info = document.documentInformation
                Book(
                    id = id,
                    title = PdfTitleResolver.resolve(info.title, ImportSupport.baseName(source.name)),
                    author = info.author?.trim().orEmpty().ifBlank { "未知作者" },
                    extractedDir = output.absolutePath,
                    coverRelativePath = null,
                    chapters = chapters,
                    addedAt = System.currentTimeMillis(),
                    sourceFormat = "pdf"
                )
            }
        }
        val directory = File(book.extractedDir)
        val temp = Files.createTempFile(directory.toPath(), ".source-", ".tmp").toFile()
        try {
            Files.move(staged.toPath(), temp.toPath(), StandardCopyOption.REPLACE_EXISTING)
            replaceFileAtomically(temp, File(directory, BookSourceFile.fileNameFor("pdf")))
        } finally {
            temp.delete()
        }
        return book
    } finally {
        staged.delete()
    }
}

private fun repairLigatureWord(
    text: String,
    textPositions: List<TextPosition>,
    placeholderFonts: MutableMap<PDFont, Boolean>
): String {
    if (textPositions.isEmpty()) return text
    return PdfLigatureRepair.repairWord(text, textPositions.map { position ->
        val font: PDFont? = position.font
        val placeholder = if (font == null) false else placeholderFonts.getOrPut(font) {
            isLigaturePlaceholderFont(font)
        }
        position.unicode.orEmpty() to placeholder
    })
}

private fun isLigaturePlaceholderFont(font: PDFont): Boolean {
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
