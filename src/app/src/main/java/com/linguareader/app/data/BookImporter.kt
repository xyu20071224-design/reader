package com.linguareader.app.data

import android.content.Context
import android.net.Uri
import com.linguareader.app.R
import com.linguareader.shared.importer.DocxImporter
import com.linguareader.shared.sync.BookFormatDetector
import java.io.File

/** 云端下载回来的文件不是可识别的电子书格式；UI 据此给本地化文案。 */
class UnsupportedBookFormatException : IllegalArgumentException("unsupported book format")

/** Dispatches an imported file to the importer matching its extension/MIME. */
class BookImporter(
    private val context: Context,
    private val booksDir: File
) {
    fun import(uri: Uri): Book {
        val name = ImportSupport.displayName(context, uri).lowercase()
        val mime = context.contentResolver.getType(uri)?.lowercase().orEmpty()
        return when {
            name.endsWith(".docx") || mime == DocxImporter.MIME ->
                importCopied(uri, docx = true)
            name.endsWith(".epub") || mime == "application/epub+zip" ->
                EpubImporter(context, booksDir).import(uri)
            name.endsWith(".txt") || mime == "text/plain" ->
                TextImporter(context, booksDir).import(uri)
            name.endsWith(".fb2") || mime in FB2_MIMES ->
                Fb2Importer(context, booksDir).import(uri)
            name.endsWith(".pdf") || mime == "application/pdf" ->
                PdfImporter(context, booksDir).import(uri)
            mime == "application/zip" || mime == "application/octet-stream" -> importCopied(uri)
            else -> throw IllegalArgumentException(context.getString(R.string.book_import_unsupported))
        }
    }

    private fun importCopied(uri: Uri, docx: Boolean = false): Book {
        val source = ImportSupport.copySource(context, uri)
        return try {
            val title = ImportSupport.baseName(context, uri)
            if (docx) importDocx(source, title).also { ImportSupport.retainSource(it, source, consumeCopy = true) }
            else importFile(source, title, consumeCopy = true)
        } finally {
            source.delete()
        }
    }

    private fun importDocx(source: File, title: String): Book = try {
        DocxImporter(booksDir).import(source, title)
    } catch (error: Exception) {
        throw IllegalArgumentException(context.getString(R.string.book_import_docx_failed), error)
    }

    /**
     * File 级入口（云端下载重导入）：格式按**内容魔数**判定 —— 服务端 blob 没有文件名/扩展名。
     * PDF 走 :app 的 pdfbox；EPUB/TXT/FB2/DOCX 复用 :shared 的 File 级导入器。
     * 导入成功后留存源文件，便于换设备/再次上传。
     */
    fun importFile(source: File, displayName: String, consumeCopy: Boolean = false): Book {
        val format = BookFormatDetector.detect(source)
        val book = when (format) {
            BookFormatDetector.DOCX -> importDocx(source, displayName)
            BookFormatDetector.PDF -> PdfImporter(context, booksDir).importFile(source, displayName)
            BookFormatDetector.EPUB -> com.linguareader.shared.importer.EpubImporter(booksDir).import(source)
            BookFormatDetector.TXT -> com.linguareader.shared.importer.TextImporter(booksDir)
                .import(source, displayName.ifBlank { "未命名图书" })
            BookFormatDetector.FB2 -> com.linguareader.shared.importer.Fb2Importer(booksDir)
                .import(source, displayName)
            else -> throw UnsupportedBookFormatException()
        }
        ImportSupport.retainSource(book, source, consumeCopy)
        return book
    }

    private companion object {
        val FB2_MIMES = setOf(
            "application/x-fictionbook+xml",
            "application/xml",
            "text/xml"
        )
    }
}
