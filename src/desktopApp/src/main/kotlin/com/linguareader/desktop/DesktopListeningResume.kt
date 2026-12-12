package com.linguareader.desktop

import com.linguareader.shared.data.Book
import com.linguareader.shared.data.LibraryRepository
import com.linguareader.shared.tts.TtsPlaybackEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

internal data class DesktopListeningPosition(val chapter: Int, val sentence: Int)

internal val Book.hasDesktopListeningPosition: Boolean
    get() = listeningPositionRecorded ?: (ttsChapterIndex != 0 || ttsSentenceIndex != 0)

internal fun Book.desktopListeningPosition(): DesktopListeningPosition? {
    if (chapters.isEmpty()) return null
    if (!hasDesktopListeningPosition) return DesktopListeningPosition(chapterIndex.coerceIn(chapters.indices), 0)
    val chapter = ttsChapterIndex.coerceIn(chapters.indices)
    val sentence = if (chapter == ttsChapterIndex) ttsSentenceIndex.coerceAtLeast(0) else 0
    return DesktopListeningPosition(chapter, sentence)
}

/** Returns the requested chapter when offline playback is unavailable, or null after starting. */
internal suspend fun startDesktopBookPlayback(
    library: LibraryRepository,
    engine: TtsPlaybackEngine,
    selectedBook: Book,
    configured: Boolean,
    hasPackedChapter: (Book, Int) -> Boolean
): Int? {
    val profile = library.profiles.dataDir
    val book = library.latestBook(selectedBook) ?: throw IOException("Book changed before playback")
    val position = book.desktopListeningPosition() ?: throw IOException("Book has no chapters")
    val offlineOnly = !configured
    if (offlineOnly) {
        val available = withContext(Dispatchers.IO) {
            DesktopSavedChapters(profile).item(SavedChapterKey(book.id, position.chapter), verify = true)
                ?.let { it.playable && it.addedAt == book.addedAt } == true ||
                hasPackedChapter(book, position.chapter)
        }
        if (!available) return position.chapter
    }

    if (library.profiles.dataDir != profile) throw IOException("Profile changed before playback")
    if (engine.currentBook?.id == book.id) return null
    if (engine.currentBook != null) engine.stop()
    engine.startPlayback(
        book, position.chapter, position.sentence,
        offlineOnly = offlineOnly,
        singleChapter = offlineOnly,
        clampSavedSentence = true
    )
    return null
}
