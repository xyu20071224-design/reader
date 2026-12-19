package com.linguareader.app.tts

import com.linguareader.shared.data.Book
import org.jsoup.Jsoup
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** TtsChapter 真相在 :shared（刀9）；本文件经此别名继续同包使用。 */
typealias TtsChapter = com.linguareader.shared.tts.TtsChapter


/**
 * Extracts TTS chapters from the same HTML files the reader paginates.
 * Results are cached per (book id, chapter index) for a session.
 */
class TtsTextExtractor {
    // Concurrent: chapters are extracted on the IO dispatcher while the M2
    // speaker tagger writes refined tags back from its own coroutine.
    private data class Entry(val file: File, val chapter: TtsChapter)
    private val cache = ConcurrentHashMap<Pair<String, Int>, Entry>()

    fun chapter(book: Book, chapterIndex: Int): TtsChapter {
        val key = book.id to chapterIndex
        val safeIndex = chapterIndex.coerceIn(0, book.chapters.lastIndex.coerceAtLeast(0))
        val chapter = book.chapters[safeIndex]
        val file = File(book.extractedDir, chapter.relativePath)
        cache[key]?.takeIf { it.file == file }?.let { return it.chapter }
        val document = Jsoup.parse(file, "UTF-8")
        return TtsChapter.fromDocument(safeIndex, chapter.title, document, book.sourceFormat, BLOCK_SELECTOR)
            .also { cache[key] = Entry(file, it) }
    }

    fun clear() {
        cache.clear()
    }

    /**
     * Applies refined speaker tags (M2 LLM layer) to a cached chapter, so the
     * next load of that chapter already carries them. A chapter that is not
     * cached, or a tag list of the wrong length, is ignored.
     */
    fun applySpeakers(bookId: String, chapterIndex: Int, speakers: List<String>) {
        val key = bookId to chapterIndex
        val cached = cache[key] ?: return
        cache.replace(key, cached, cached.copy(chapter = cached.chapter.withSpeakers(speakers)))
    }

    companion object {
        /**
         * Must stay in sync with `TTS_BLOCK_SELECTOR` in ReaderScripts.kt.
         *
         * ⚠️ 改这里（或 JS 侧）必须 bump `TtsPipelineContract.VERSION`：块号决定句号，
         * 句号是音频缓存键与音频包清单的一部分。
         */
        const val BLOCK_SELECTOR =
            "p, li, h1, h2, h3, h4, h5, h6, blockquote, td, figcaption, pre, div, section, article, header, footer"
    }
}
