package com.linguareader.desktop

import com.linguareader.shared.data.Book
import com.linguareader.shared.data.replaceFileAtomically
import com.linguareader.shared.importer.BookImporter
import com.linguareader.shared.importer.ImportSupport
import com.linguareader.shared.sync.BookSourceFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal suspend fun importDesktopBook(booksDir: File, source: File): Book = withContext(Dispatchers.IO) {
    if (source.extension.equals("pdf", ignoreCase = true)) return@withContext importDesktopPdf(booksDir, source)

    // The reader body and retained original must be derived from the same snapshot.
    check(booksDir.isDirectory || booksDir.mkdirs()) { "无法创建书库目录。" }
    val staging = Files.createTempFile(booksDir.toPath(), ".book-source-", ".tmp").toFile()
    try {
        copyBookSource(source, staging)
        val book = BookImporter(booksDir).import(staging, source.name)
        val directory = File(book.extractedDir)
        val pending = Files.createTempFile(directory.toPath(), ".source-", ".tmp").toFile()
        try {
            Files.move(staging.toPath(), pending.toPath(), StandardCopyOption.REPLACE_EXISTING)
            replaceFileAtomically(pending, File(directory, BookSourceFile.fileNameFor(book.sourceFormat)))
        } finally {
            pending.delete()
        }
        book
    } finally {
        staging.delete()
    }
}

/** Bind a legacy book to the original bytes without changing its reading state or rebuilding chapters. */
internal fun bindDesktopBookSource(book: Book, source: File) {
    val directory = File(book.extractedDir)
    val pending = Files.createTempFile(directory.toPath(), ".source-", ".tmp").toFile()
    try {
        copyBookSource(source, pending)
        sourceDigest(book, pending)
        replaceFileAtomically(pending, File(directory, BookSourceFile.fileNameFor(book.sourceFormat)))
    } finally {
        pending.delete()
    }
}

internal fun sourceDigest(book: Book, file: File): String {
    require(file.isFile && file.length() in 1..ImportSupport.MAX_SOURCE_BYTES) { "原文件为空或超过 500 MB。" }
    val digest = ImportSupport.sha256(file)
    require(book.id == digest.take(20)) { "所选原文件与本书不匹配，请选择最初导入的文件。" }
    return digest
}

internal fun copyBookSource(source: File, target: File) {
    require(source.isFile && source.length() in 1..ImportSupport.MAX_SOURCE_BYTES) { "原文件为空或超过 500 MB。" }
    source.inputStream().buffered().use { input ->
        target.outputStream().buffered().use { output ->
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                require(total <= ImportSupport.MAX_SOURCE_BYTES) { "原文件超过 500 MB。" }
                output.write(buffer, 0, count)
            }
            require(total > 0) { "原文件为空。" }
        }
    }
}
