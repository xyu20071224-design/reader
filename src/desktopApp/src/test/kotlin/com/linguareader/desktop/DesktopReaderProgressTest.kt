package com.linguareader.desktop

import com.linguareader.shared.data.Book
import com.linguareader.shared.data.Chapter
import com.linguareader.shared.data.LibraryRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DesktopReaderProgressTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun book(root: File) = Book(
        id = "reader-progress", title = "Fixture", author = "Test", extractedDir = root.absolutePath,
        coverRelativePath = null, chapters = (0..2).map { Chapter("Chapter $it", "$it.xhtml") }, addedAt = 1L,
        chapterIndex = 1, pageIndex = 7, progress = 0.7f, locusBlockIndex = 12, locusCharOffset = 9,
        ttsChapterIndex = 2, ttsSentenceIndex = 4
    )

    @Test fun returningWithoutNewMessagePreservesOriginalPosition() {
        val progress = DesktopReaderProgress(book(tmp.newFolder()))
        val value = progress.snapshot()
        assertEquals(1, value.chapter)
        assertEquals(7, value.page)
        assertEquals(0.7f, value.progress, 0f)
        assertEquals(12, value.locusBlock)
        assertEquals(9, value.locusOffset)
    }

    @Test fun earlyOnePageRestoreCannotZeroLegacyPosition() {
        val progress = DesktopReaderProgress(book(tmp.newFolder()).copy(locusBlockIndex = Book.NO_LOCUS))
        assertNull(progress.accept(progress.token, 0, 1, -1, 0, restoring = true))
        assertEquals(7, progress.snapshot().page)
        assertNotNull(progress.accept(progress.token, 7, 10, 14, 8, restoring = true))
        assertEquals(7, progress.snapshot().page)
        assertEquals(14, progress.snapshot().locusBlock)
    }

    @Test fun chapterChangeInvalidatesLateMessagesAndKeepsSemanticBoundary() {
        val progress = DesktopReaderProgress(book(tmp.newFolder()))
        val oldToken = progress.token
        val start = progress.changeChapter(2)
        assertEquals(Book.ANCHOR_CHAPTER_START, start.locusAnchor)
        assertEquals(0, start.page)
        assertNull(progress.accept(oldToken, 5, 10, 20, 30))
        assertEquals(2, progress.snapshot().chapter)
        val end = progress.changeChapter(1, atEnd = true)
        assertEquals(Book.ANCHOR_CHAPTER_END, end.locusAnchor)
        assertEquals(1f, end.progress, 0f)
        assertNotNull(progress.accept(progress.token, 4, 5, 19, 3, restoring = true))
        assertEquals(Book.ANCHOR_EXACT, progress.snapshot().locusAnchor)
        assertEquals(1f, progress.snapshot().progress, 0f)
    }

    @Test fun invalidPageAndNonFiniteProgressNeverReplaceSavedValue() {
        val progress = DesktopReaderProgress(book(tmp.newFolder()))
        val before = progress.snapshot()
        assertNull(progress.accept(progress.token, -1, 10, 0, 0))
        assertNull(progress.accept(progress.token, 10, 10, 0, 0))
        assertNull(progress.accept(progress.token, 0, 0, 0, 0))
        assertNull(progress.accept(progress.token, 1, 10, 0, 0, scrollProgress = Float.NaN))
        assertEquals(before, progress.snapshot())
    }

    @Test fun queuedWritesFlushBeforeReopenAndPreserveListeningFields() = runBlocking {
        val home = tmp.newFolder("persistent-home")
        val library = LibraryRepository(DesktopAppContext(home))
        val root = File(library.booksDir, "reader-progress").apply { mkdirs() }
        val original = book(root)
        original.chapters.forEach { File(root, it.relativePath).writeText("<html><body>Fixture</body></html>") }
        library.registerImportedBook(original)
        val progress = DesktopReaderProgress(original)
        val errors = mutableListOf<Throwable>()
        var writeNumber = 0
        val writer = DesktopProgressWriter(this, { position ->
            if (writeNumber++ == 0) delay(40)
            library.saveProgress(original, position.chapter, position.page, position.progress,
                position.locusBlock, position.locusOffset, position.locusAnchor)
        }, { errors.add(it) })
        try {
            writer.submit(progress.accept(progress.token, 8, 10, 15, 2)!!)
            writer.submit(progress.changeChapter(2))
            writer.submit(progress.accept(progress.token, 3, 5, 8, 13)!!)
            writer.flush()
            val reopened = LibraryRepository(DesktopAppContext(home)).loadBooks().single()
            assertEquals(2, reopened.chapterIndex)
            assertEquals(3, reopened.pageIndex)
            assertEquals(0.75f, reopened.progress, 0f)
            assertEquals(8, reopened.locusBlockIndex)
            assertEquals(13, reopened.locusCharOffset)
            assertEquals(2, reopened.ttsChapterIndex)
            assertEquals(4, reopened.ttsSentenceIndex)
            assertTrue(errors.isEmpty())
        } finally { writer.close() }
    }

    @Test fun persistenceFailureSurfacesAtExitBarrierAndCanBeRetried() = runBlocking {
        val progress = DesktopReaderProgress(book(tmp.newFolder()))
        val errors = mutableListOf<Throwable>()
        var failing = true
        val writer = DesktopProgressWriter(this, { if (failing) error("disk failure") }, { errors.add(it) })
        try {
            writer.submit(progress.snapshot())
            try { writer.flush(); fail("failed write must block exit") } catch (expected: IllegalStateException) {
                assertEquals("disk failure", expected.message)
            }
            failing = false
            writer.submit(progress.snapshot())
            writer.flush()
            assertEquals(1, errors.size)
        } finally { writer.close() }
    }

    @Test fun oldAcceptedMessageArrivingAfterNewChapterAndExitBarrierCannotRollDiskBack() = runBlocking {
        val home = tmp.newFolder("interleaved-home")
        val library = LibraryRepository(DesktopAppContext(home))
        val root = File(library.booksDir, "reader-progress").apply { mkdirs() }
        val original = book(root)
        original.chapters.forEach { File(root, it.relativePath).writeText("<html><body>Fixture</body></html>") }
        library.registerImportedBook(original)
        val progress = DesktopReaderProgress(original)
        val accepted = CompletableDeferred<Unit>()
        val resumeOldSubmission = CompletableDeferred<Unit>()
        val writer = DesktopProgressWriter(this, { position ->
            library.saveProgress(original, position.chapter, position.page, position.progress,
                position.locusBlock, position.locusOffset, position.locusAnchor)
        }, { throw AssertionError(it) })
        try {
            val oldBridge = launch(Dispatchers.Default) {
                val oldPosition = progress.accept(progress.token, 8, 10, 15, 2)!!
                accepted.complete(Unit)
                resumeOldSubmission.await()
                writer.submit(oldPosition)
            }
            accepted.await()
            writer.submit(progress.changeChapter(2))
            writer.flush() // Returning to the shelf would be allowed only after this barrier.
            assertEquals(2, LibraryRepository(DesktopAppContext(home)).loadBooks().single().chapterIndex)
            resumeOldSubmission.complete(Unit)
            oldBridge.join()
            writer.flush()
            val reopened = LibraryRepository(DesktopAppContext(home)).loadBooks().single()
            assertEquals(2, reopened.chapterIndex)
            assertEquals(Book.ANCHOR_CHAPTER_START, reopened.locusAnchor)
            assertEquals(0, reopened.pageIndex)
        } finally { resumeOldSubmission.complete(Unit); writer.close() }
    }
}
