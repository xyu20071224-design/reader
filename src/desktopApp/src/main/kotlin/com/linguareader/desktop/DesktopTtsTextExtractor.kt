package com.linguareader.desktop

import com.linguareader.shared.data.Book
import com.linguareader.shared.tts.TtsChapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import java.io.File

// Mirror the Android extractor and the leaf block order in ReaderCoreJs.
internal const val DESKTOP_TTS_BLOCK_SELECTOR =
    "p, li, h1, h2, h3, h4, h5, h6, blockquote, td, figcaption, pre, div, section, article, header, footer"

internal suspend fun loadDesktopTtsChapter(book: Book, chapterIndex: Int): TtsChapter =
    withContext(Dispatchers.IO) {
        val chapter = book.chapters[chapterIndex]
        val document = Jsoup.parse(File(book.extractedDir, chapter.relativePath), "UTF-8")
        TtsChapter.fromDocument(chapterIndex, chapter.title, document, book.sourceFormat, DESKTOP_TTS_BLOCK_SELECTOR)
    }

internal fun TtsChapter.desktopTapLocation(blockIndex: Int, text: String, offset: Int): Pair<Int, Int>? {
    if (readerBlock(blockIndex) != text) return utteranceAt(text, offset)
    val spokenOffset = speechOffset(blockIndex, offset)
    val utterancesAtBlock = utterances.filter { it.blockIndex == blockIndex }
    return (utterancesAtBlock.firstOrNull { spokenOffset < it.offset + it.length } ?: utterancesAtBlock.lastOrNull())
        ?.let { it.sentenceIndex to it.segmentIndex }
}
