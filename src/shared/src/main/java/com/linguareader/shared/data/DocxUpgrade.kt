package com.linguareader.shared.data

import com.linguareader.shared.importer.DocxImporter
import com.linguareader.shared.importer.ImportSupport
import com.linguareader.shared.sync.BookSourceFile
import com.linguareader.shared.tts.TtsChapter
import org.jsoup.Jsoup
import java.io.File
import java.text.Normalizer

// Called under the same book lock as metadata registration. Publish a new body before switching
// metadata; never patch the old files while another reader may still be using them.
internal fun upgradeDocx(books: File, old: Book): Book? {
    val root = BookDeletionPaths.existingUnredirectedChild(books, File(old.id)) ?: return null
    if (root.canonicalFile != File(old.extractedDir).canonicalFile) return null
    val first = chapterFile(root, old, 0) ?: return null
    if (hasCurrentDocxLayout(first)) return null
    val source = BookDeletionPaths.existingUnredirectedChild(root, File(BookSourceFile.fileNameFor("docx")))
        ?.takeIf { it.isFile && it.length() in 1..ImportSupport.MAX_SOURCE_BYTES } ?: return null
    if (ImportSupport.sha256(source).take(20) != old.id) return null
    val fresh = DocxImporter(books).import(source, old.title)
    check(fresh.id == old.id && hasCurrentDocxLayout(checkNotNull(chapterFile(root, fresh, 0))))
    return moveDocxPositions(old, fresh)
}

private fun chapterFile(root: File, book: Book, index: Int): File? {
    val chapter = book.chapters.getOrNull(index) ?: return null
    return BookDeletionPaths.existingUnredirectedChild(root, File(chapter.relativePath))?.takeIf { it.isFile }
}

private fun hasCurrentDocxLayout(file: File): Boolean = file.bufferedReader().use { reader ->
    val prefix = CharArray(4096)
    val n = reader.read(prefix)
    n > 0 && String(prefix, 0, n).contains("<body class=\"lr-docx-v2\">")
}

private const val LEAVES = "p, li, h1, h2, h3, h4, h5, h6, blockquote, td, figcaption, pre, div, section, article, header, footer"
private val whitespace = Regex("\\s+")

private fun Book.parts(index: Int, listening: Boolean): List<String> {
    val file = chapterFile(File(extractedDir), this, index) ?: return emptyList()
    val blocks = Jsoup.parse(file, "UTF-8").select(LEAVES)
        .filter { e -> e.select(LEAVES).all { it === e } }
        .map { it.text().replace(whitespace, " ").trim() }.filter(String::isNotEmpty)
    return if (listening) TtsChapter(index, "", blocks).sentences else blocks
}

private data class Match(val chapter: Int, val index: Int, val offset: Int)

private fun key(text: String) =
    Normalizer.normalize(text, Normalizer.Form.NFKC).filter(Char::isLetterOrDigit)

// Chapter cuts depend on generated XHTML size. Prefer exact text near the previous location,
// then compare the letters and digits that survived the old importer. Keep offsets in UTF-16.
private fun relocate(old: Book, fresh: Book, chapter: Int, index: Int, offset: Int, listening: Boolean): Match? {
    val before = old.parts(chapter, listening)
    val original = before.getOrNull(index) ?: return null
    val originalKey = key(original)
    var best: Match? = null
    var distance = Long.MAX_VALUE
    for (c in fresh.chapters.indices.sortedBy { kotlin.math.abs(it - chapter) }) {
        val after = fresh.parts(c, listening)
        for ((i, text) in after.withIndex()) {
            val exact = original == text
            if (!exact && (originalKey.isEmpty() || originalKey != key(text))) continue
            val context = listOf(-1, 1).count { delta ->
                val neighbor = before.getOrNull(index + delta)
                neighbor != null && neighbor == after.getOrNull(i + delta)
            }
            val score = kotlin.math.abs(c - chapter) * 1_000_000L + kotlin.math.abs(i - index) +
                (2 - context) * 100 + if (exact) 0 else 5
            if (score >= distance) continue
            val start = offset.coerceIn(0, original.length)
            val moved = if (exact || start == 0) start else if (text.endsWith(original.substring(start))) {
                text.length - (original.length - start)
            } else {
                val count = original.take(start).count(Char::isLetterOrDigit)
                var seen = 0
                text.indexOfFirst { it.isLetterOrDigit() && ++seen > count }.takeIf { it >= 0 } ?: text.length
            }
            best = Match(c, i, moved)
            distance = score
        }
        if (best != null) break
    }
    return best
}

internal fun moveDocxPositions(old: Book, fresh: Book): Book {
    val reading = if (old.locusBlockIndex >= 0 && old.locusAnchor == Book.ANCHOR_EXACT)
        relocate(old, fresh, old.chapterIndex, old.locusBlockIndex, old.locusCharOffset, false) else null
    val listening = if (old.listeningPositionRecorded == true || old.ttsSentenceIndex > 0 || old.ttsChapterIndex > 0)
        relocate(old, fresh, old.ttsChapterIndex, old.ttsSentenceIndex, 0, true) else null
    return old.copy(chapters = fresh.chapters, coverRelativePath = fresh.coverRelativePath,
        chapterIndex = reading?.chapter ?: old.chapterIndex.coerceIn(fresh.chapters.indices),
        locusBlockIndex = reading?.index ?: old.locusBlockIndex, locusCharOffset = reading?.offset ?: old.locusCharOffset,
        ttsChapterIndex = listening?.chapter ?: old.ttsChapterIndex.coerceIn(fresh.chapters.indices),
        ttsSentenceIndex = listening?.index ?: old.ttsSentenceIndex)
}
