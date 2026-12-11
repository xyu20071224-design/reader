package com.linguareader.desktop

import com.linguareader.shared.data.Book
import com.linguareader.shared.sync.BlobInfo
import com.linguareader.shared.sync.BookFormatDetector
import com.linguareader.shared.sync.CloudBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/** Validates cloud metadata and bytes before invoking the same importer used by the shelf. */
internal suspend fun importVerifiedCloudBook(booksDir: File, source: File, cloud: CloudBook, listing: BlobInfo): Book = withContext(Dispatchers.IO) {
    require(cloud.bookId == listing.bookId) { "Remote book id changed." }
    require(listing.size > 0L && cloud.sizeBytes == listing.size && source.isFile && source.length() == listing.size) {
        "Downloaded book size does not match the remote listing."
    }
    val digest = MessageDigest.getInstance("SHA-256")
    source.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    val sha256 = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    require(sha256.startsWith(cloud.bookId, ignoreCase = true)) { "Downloaded book digest does not match its id." }
    require(listing.sha256.isBlank() || listing.sha256.equals(sha256, ignoreCase = true)) {
        "Downloaded book digest differs from the remote listing."
    }
    val extension = when (BookFormatDetector.detect(source)) {
        BookFormatDetector.EPUB -> "epub"
        BookFormatDetector.DOCX -> "docx"
        BookFormatDetector.PDF -> "pdf"
        BookFormatDetector.FB2 -> "fb2"
        BookFormatDetector.TXT -> "txt"
        else -> error("This book format cannot be imported on desktop.")
    }
    val safeTitle = cloud.title.trim().replace(Regex("[\\\\/:*?\"<>|]"), "_").take(120).ifBlank { cloud.bookId }
    val stage = kotlin.io.path.createTempDirectory(source.parentFile.toPath(), "remote-book-").toFile()
    val importFile = File(stage, "$safeTitle.$extension")
    try {
        check(source.renameTo(importFile)) { "Could not prepare downloaded book for import." }
        importDesktopBook(booksDir, importFile)
    } finally {
        importFile.delete()
        stage.delete()
    }
}
