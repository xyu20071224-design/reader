package com.linguareader.shared.importer

import com.linguareader.shared.data.Book
import com.linguareader.shared.data.BookDeletionPaths
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.util.UUID

/** All parsers build off-shelf. A single same-volume rename publishes a complete set of assets. */
fun publishGeneratedBook(booksDir: File, id: String, format: String, generate: (File) -> Book): Book {
    require(id.matches(Regex("[0-9a-f]{20}")) && format in setOf("epub", "txt", "fb2", "docx", "pdf"))
    val work = File(booksDir, ".import-" + UUID.randomUUID())
    val output = File(work, "body")
    check(output.mkdirs()) { "Could not create book import directory" }
    try {
        val book = generate(output)
        val directory = File(booksDir, id)
        return synchronized(directory.canonicalPath.intern()) {
            check(directory.isDirectory || directory.mkdirs()) { "Could not create book directory" }
            check(BookDeletionPaths.existingUnredirectedChild(booksDir, File(id)) != null) { "Invalid book directory" }
            val prefix = "lr-body-$format"
            // Existing readers can still have the old path open. Never patch it in place.
            val copies = directory.listFiles { file -> isRevision(file.name, prefix) }
                ?: throw IOException("Could not inspect book directory")
            check(copies.all(File::isDirectory)) { "Book content destination is unavailable" }
            val published = copies.firstOrNull { sameFiles(output, it) } ?: run {
                // Never reuse a retired name: an earlier concurrent import may still be awaiting registration.
                val target = File(directory, "$prefix-" + UUID.randomUUID())
                check(output.renameTo(target)) { "Could not publish book chapters" }
                target
            }
            book.copy(
                extractedDir = directory.absolutePath,
                chapters = book.chapters.map { it.copy(relativePath = published.name + "/" + it.relativePath) },
                coverRelativePath = book.coverRelativePath?.let { published.name + "/" + it }
            )
        }
    } finally {
        work.deleteRecursively()
    }
}

private fun isRevision(name: String, prefix: String): Boolean =
    name.startsWith("$prefix-") && runCatching { UUID.fromString(name.removePrefix("$prefix-")) }.isSuccess

/** EPUB package-relative assets (META-INF, OPF, etc.) can also belong to a legacy flat import. */
fun Book.packageDirectory(): File = generatedRoot(this) ?: File(extractedDir)

internal fun generatedRoot(book: Book): File? {
    val path = book.chapters.firstOrNull()?.relativePath ?: return null
    val name = path.substringBefore('/')
    val prefix = "lr-body-${book.sourceFormat}"
    if (!isRevision(name, prefix)) return null
    return File(book.extractedDir, name)
}

internal fun retireGeneratedContent(previous: Book, current: Book) {
    val currentContent = generatedRoot(current) ?: return
    val directory = File(previous.extractedDir)
    if (previous.extractedDir != current.extractedDir) return
    val old = generatedRoot(previous)
    // Metadata has committed. Files locked by the OS may remain until the book is removed.
    runCatching {
        if (old != null) {
            if (old != currentContent) BookDeletionPaths.deleteChildDirectory(directory, old.name, old)
        } else if (previous.sourceFormat == "epub" && File(directory, "META-INF/container.xml").isFile) {
            retireLegacyCopies(directory, "", currentContent)
        } else if (previous.sourceFormat in setOf("fb2", "docx") &&
            previous.chapters.all { it.relativePath.startsWith(previous.sourceFormat + "/") }) {
            retireLegacyCopies(directory, previous.sourceFormat, currentContent)
        }
    }
}

/** A pre-transaction EPUB shares its root with metadata and retained source. Remove only confirmed copies. */
private fun retireLegacyCopies(directory: File, prefix: String, current: File) {
    val left = ByteArray(64 * 1024)
    val right = ByteArray(left.size)
    for (entry in current.walkBottomUp()) {
        if (entry == current) continue
        val relative = entry.relativeTo(current)
        val top = relative.invariantSeparatorsPath.substringBefore('/').lowercase()
        if (top == "metadata.json" || top.startsWith("source.") || top.startsWith("lr-body-")) continue
        val path = if (prefix.isEmpty()) relative else File(prefix, relative.path)
        val copy = BookDeletionPaths.existingUnredirectedChild(directory, path) ?: continue
        if (entry.isDirectory && copy.isDirectory || entry.isFile && equalFileBytes(entry, copy, left, right)) {
            copy.delete() // A directory is retired only when empty, retaining other application/user files.
        }
    }
}

/** Compare only on reimport. One pair of reusable buffers covers every chapter and image. */
private fun sameFiles(generated: File, existing: File): Boolean {
    val left = ByteArray(64 * 1024)
    val right = ByteArray(left.size)
    var fileCount = 0
    for (source in generated.walkTopDown().filter { it.isFile }) {
        fileCount++
        val target = File(existing, source.relativeTo(generated).path)
        if (!equalFileBytes(source, target, left, right)) return false
    }
    return existing.walkTopDown().count { it.isFile } == fileCount
}

private fun equalFileBytes(source: File, target: File, left: ByteArray, right: ByteArray): Boolean {
    var remaining = source.length()
    if (!target.isFile || target.length() != remaining) return false
    DataInputStream(source.inputStream()).use { a ->
        DataInputStream(target.inputStream()).use { b ->
            while (remaining > 0) {
                val count = minOf(remaining, left.size.toLong()).toInt()
                a.readFully(left, 0, count)
                b.readFully(right, 0, count)
                if (count == left.size) {
                    if (!left.contentEquals(right)) return false
                } else {
                    for (i in 0 until count) if (left[i] != right[i]) return false
                }
                remaining -= count
            }
        }
    }
    return true
}
