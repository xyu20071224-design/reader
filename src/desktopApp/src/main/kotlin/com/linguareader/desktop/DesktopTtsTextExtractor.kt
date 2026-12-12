package com.linguareader.desktop

import com.linguareader.shared.data.Book
import com.linguareader.shared.tts.SentenceSplitter
import com.linguareader.shared.tts.SpeakerRuleTagger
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
        val blocks = document.select(DESKTOP_TTS_BLOCK_SELECTOR)
            .filter { candidate -> candidate.select(DESKTOP_TTS_BLOCK_SELECTOR).all { it === candidate } }
            .map { it.text().replace(Regex("\\s+"), " ").trim() }
            .filter { it.isNotBlank() }
        val speakers = SpeakerRuleTagger.tag(blocks, SentenceSplitter.TTS_MAX_SENTENCE_CHARS)
        TtsChapter(chapterIndex, chapter.title, blocks, speakers)
    }

internal fun TtsChapter.desktopTapLocation(blockIndex: Int, text: String, offset: Int): Pair<Int, Int>? {
    if (blocks.getOrNull(blockIndex) != text) return utteranceAt(text, offset)
    val utterancesAtBlock = utterances.filter { it.blockIndex == blockIndex }
    return (utterancesAtBlock.firstOrNull { offset < it.offset + it.length } ?: utterancesAtBlock.lastOrNull())
        ?.let { it.sentenceIndex to it.segmentIndex }
}
