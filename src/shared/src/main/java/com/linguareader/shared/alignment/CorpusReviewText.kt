package com.linguareader.shared.alignment

import com.linguareader.shared.tts.SentenceSplitter
import java.io.DataOutputStream
import java.io.OutputStream
import java.security.DigestOutputStream
import java.security.MessageDigest

/** Sentence positions in the same segmentation used by the independent evaluator. */
class CorpusReviewText(val chapters: List<AlignmentChapter>, source: Boolean) {
    data class Sentence(val index: Int, val chapter: Int, val paragraph: Int, val text: String)
    data class Selection(val first: Int, val count: Int, val text: String) {
        val indices get() = first until first + count
    }

    private val side = BookSide.build(if (source) SideKind.SOURCE else SideKind.TARGET, chapters)
    val sentences = (0 until side.sentCount).map { index ->
        val paragraph = side.sentParagraph[index]
        Sentence(index, side.paraChapter[paragraph], side.paraIdxInChapter[paragraph], side.sentText[index])
    }
    val version: String by lazy { corpusTextDigest(chapters) }

    fun select(first: Int, last: Int): Selection {
        require(first in sentences.indices && last in first until sentences.size) { "请选择有效的连续句子" }
        require(sentences[first].chapter == sentences[last].chapter) { "跨度须在同一章内" }
        return Selection(first, last - first + 1, ReviewedSpanLocator.text(side, ReviewedSpan(first, last - first + 1)))
    }

    fun paragraph(index: Int): Selection {
        require(index in sentences.indices) { "请选择一个译文段落" }
        val paragraph = side.sentParagraph[index]
        return Selection(side.paraFirstSent[paragraph], side.paraSentCount[paragraph], side.paraText[paragraph])
    }

    fun locate(text: String, paragraph: Boolean = false): Selection? {
        val span = runCatching {
            if (paragraph) ReviewedSpanLocator.locateParagraph(side, text) else ReviewedSpanLocator.locate(side, text)
        }.getOrNull() ?: return null
        return Selection(span.from, span.size, text)
    }

    fun chapterOccurrences(chapter: Int, sentence: String, paragraph: String): List<Int> =
        sentences.asSequence().filter { candidate ->
            candidate.chapter == chapter && sameText(candidate.text, sentence) &&
                (paragraph.isBlank() || sameText(chapters[chapter].paragraphs[candidate.paragraph], paragraph))
        }.map { it.index }.toList()

    companion object {
        fun sameText(first: String, second: String): Boolean = ReviewedSpanLocator.sameText(first, second)
    }
}

fun corpusSentenceCount(chapters: List<AlignmentChapter>): Int = chapters.sumOf { chapter ->
    chapter.paragraphs.sumOf { paragraph -> SentenceSplitter.split(paragraph).count(String::isNotBlank) }
}

/** Format v1: big-endian chapter count followed by paragraph counts and UTF-8 length/value pairs. */
fun corpusTextDigest(chapters: List<AlignmentChapter>): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val sink = object : OutputStream() {
        override fun write(value: Int) = Unit
        override fun write(bytes: ByteArray, offset: Int, length: Int) = Unit
    }
    DataOutputStream(DigestOutputStream(sink, digest)).use { output ->
        output.writeInt(chapters.size)
        chapters.forEach { chapter ->
            output.writeInt(chapter.paragraphs.size)
            chapter.paragraphs.forEach { paragraph ->
                val bytes = paragraph.toByteArray(Charsets.UTF_8)
                output.writeInt(bytes.size)
                output.write(bytes)
            }
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

