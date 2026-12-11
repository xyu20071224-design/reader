package com.linguareader.desktop

import com.linguareader.shared.data.Book
import com.linguareader.shared.data.Chapter
import com.linguareader.shared.data.LibraryRepository
import com.linguareader.shared.sync.SyncPayloadCodec
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class DesktopListeningResumeTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun legacyDefaultsUseReadingChapterButAnActualFirstSentenceSurvivesRestartAndSync() = runBlocking {
        val library = LibraryRepository(DesktopAppContext(temporary.root))
        val book = library.registerImportedBook(book(library))
        assertFalse(book.hasDesktopListeningPosition)
        assertEquals(DesktopListeningPosition(7, 0), book.desktopListeningPosition())

        library.saveListeningProgress(book, 0, 0)
        val latest = LibraryRepository(DesktopAppContext(temporary.root)).latestBook(book)!!
        assertTrue(latest.hasDesktopListeningPosition)
        assertEquals(DesktopListeningPosition(0, 0), latest.desktopListeningPosition())
        assertEquals(7, latest.chapterIndex)
        assertEquals(3, latest.pageIndex)
        val synced = SyncPayloadCodec.bookFromProgress(SyncPayloadCodec.progressRecord(latest))
        assertEquals(true, synced.listeningPositionRecorded)
    }

    @Test fun legacyPositionAndInvalidChapterHaveDeterministicFallbacks() {
        val library = LibraryRepository(DesktopAppContext(temporary.root))
        val book = book(library)
        assertEquals(DesktopListeningPosition(2, 11), book.copy(
            ttsChapterIndex = 2, ttsSentenceIndex = 11
        ).desktopListeningPosition())
        assertEquals(DesktopListeningPosition(7, 0), book.copy(
            ttsChapterIndex = 21, ttsSentenceIndex = 11
        ).desktopListeningPosition())
        assertEquals(DesktopListeningPosition(2, 0), book.copy(
            ttsChapterIndex = 2, ttsSentenceIndex = -11
        ).desktopListeningPosition())
        assertNull(book.copy(chapters = emptyList()).desktopListeningPosition())
    }

    @Test fun aStaleBookSelectionCannotReadOrSaveProgressForAReimportedCopy() = runBlocking {
        val library = LibraryRepository(DesktopAppContext(temporary.root))
        val previous = library.registerImportedBook(book(library))
        val reimported = library.registerImportedBook(previous.copy(addedAt = previous.addedAt + 1))
        assertNull(library.latestBook(previous))
        assertThrows(IOException::class.java) { runBlocking { library.saveListeningProgress(previous, 0, 0) } }
        assertEquals(reimported, library.latestBook(reimported))
    }

    private fun book(library: LibraryRepository): Book {
        val root = File(library.booksDir, "resume-book").apply { mkdirs() }
        return Book("resume-book", "Resume Book", "", root.path, null,
            List(8) { Chapter("Chapter ${it + 1}", "${it + 1}.xhtml") },
            1L, chapterIndex = 7, pageIndex = 3, progress = .75f)
    }
}
