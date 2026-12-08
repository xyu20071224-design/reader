package com.linguareader.app.tts

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.linguareader.app.data.AndroidAppContext
import com.linguareader.app.data.Book
import com.linguareader.app.data.Chapter
import com.linguareader.shared.data.LibraryRepository
import com.linguareader.shared.data.VocabularyRepository
import com.linguareader.shared.sync.AccountSyncSession
import com.linguareader.shared.sync.HttpSyncApi
import com.linguareader.shared.sync.InMemorySecretStore
import com.linguareader.shared.sync.SyncApi
import com.linguareader.shared.sync.SyncProfiles
import com.linguareader.shared.sync.SyncSettings
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OfflineChapterAudioQueueTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    private fun book(): Book = Book(
        id = "queue-book",
        title = "Queue fixture",
        author = "",
        extractedDir = File(SyncProfiles.forFiles(app.filesDir).dataDir, "books/queue-book").absolutePath,
        coverRelativePath = null,
        chapters = (1..9).map { Chapter("Chapter $it", "chapter$it.xhtml") },
        addedAt = 42L,
        chapterIndex = 1
    )

    private fun session(): AccountSyncSession {
        val context = AndroidAppContext(app)
        val books = LibraryRepository(context)
        return AccountSyncSession(books.profiles, context.prefs(SyncSettings.PREFS_NAME), InMemorySecretStore(),
            books, VocabularyRepository(context)) { settings ->
            object : SyncApi by HttpSyncApi(settings.serverUrl) {
                override suspend fun login(username: String, password: String) = "test-$username"
            }
        }
    }

    private fun states(audio: OfflineChapterAudio) =
        audio.items.value.associate { it.chapterIndex to it.status }

    @Test fun nonAdjacentSelectionsStartOnlyADownloadAndPausedSelectionsDoNotRestart() {
        val audio = OfflineChapterAudio.get(app)
        val book = book()
        val services = shadowOf(app)
        services.clearStartedServices()
        audio.enqueue(book, listOf(8, 4, 7, 7, -1, 9))

        assertEquals(listOf(4, 7, 8), audio.items.value.map { it.chapterIndex })
        assertTrue(audio.items.value.all { it.status == OfflineChapterStatus.QUEUED })
        val intent = requireNotNull(services.nextStartedService)
        assertEquals(ChapterAudioDownloadService::class.java.name, intent.component?.className)
        assertEquals(audio.owner.path, intent.getStringExtra(ChapterAudioDownloadService.OWNER))
        assertNull(services.nextStartedService)
        assertNull(TtsPlaybackController.state.value.bookId)

        listOf(8, 4, 7).forEach { audio.cancel(book.id, it) }
        audio.resumePending()
        assertTrue(audio.items.value.all { it.status == OfflineChapterStatus.PARTIAL })
        assertNull(services.nextStartedService)
    }

    @Test fun rebuildingEachAccountQueueRestoresOnlyItsOwnSelectedAndCancelledChapters() = runBlocking<Unit> {
        val accounts = session()
        val first = SyncSettings(serverUrl = "http://127.0.0.1", username = "first")
        val second = first.copy(username = "second")
        accounts.login(first, "fixture")
        val firstBook = book()
        val original = OfflineChapterAudio.get(app)
        original.enqueue(firstBook, listOf(4, 7))
        original.cancel(firstBook.id, 7)

        accounts.login(second, "fixture")
        val other = OfflineChapterAudio.get(app)
        assertTrue(other.items.value.isEmpty())
        other.enqueue(firstBook, listOf(3))
        assertTrue(other.items.value.isEmpty())
        val secondBook = book()
        other.enqueue(secondBook, listOf(8))
        original.cancel(firstBook.id, 4)

        accounts.login(first, "fixture")
        val restored = OfflineChapterAudio.get(app)
        assertNotSame(original, restored)
        assertEquals(mapOf(4 to OfflineChapterStatus.QUEUED, 7 to OfflineChapterStatus.PARTIAL), states(restored))
        shadowOf(app).clearStartedServices()
        original.cancel(firstBook.id, 4)
        original.enqueue(firstBook, listOf(2))
        original.resumePending()
        assertNull(shadowOf(app).nextStartedService)
        assertEquals(mapOf(4 to OfflineChapterStatus.QUEUED, 7 to OfflineChapterStatus.PARTIAL), states(restored))
        restored.cancel(firstBook.id, 4)
        shadowOf(app).clearStartedServices()
        restored.resumePending()
        assertNull(shadowOf(app).nextStartedService)

        accounts.login(second, "fixture")
        val secondRestored = OfflineChapterAudio.get(app)
        assertEquals(mapOf(8 to OfflineChapterStatus.QUEUED), states(secondRestored))
        secondRestored.resumePending()
        val resumed = requireNotNull(shadowOf(app).nextStartedService)
        assertEquals(secondRestored.owner.path, resumed.getStringExtra(ChapterAudioDownloadService.OWNER))
    }

    @Test fun delayedBookDeletionPreservesSelectionsFromTheReimportedBook() = runBlocking<Unit> {
        val audio = OfflineChapterAudio.get(app)
        val previous = book()
        val replacement = previous.copy(addedAt = previous.addedAt + 1)
        audio.enqueue(previous, listOf(6, 7))
        audio.enqueue(replacement, listOf(4, 7, 8))

        audio.beforeBookDeletion(previous)
        assertEquals(mapOf(4 to OfflineChapterStatus.QUEUED, 7 to OfflineChapterStatus.QUEUED,
            8 to OfflineChapterStatus.QUEUED), states(audio))

        audio.beforeBookDeletion(replacement)
        assertTrue(audio.items.value.isEmpty())
    }

    @Test fun failedRequestsLeaveOtherSelectionsIntactAndOnlyExplicitRetryReturnsToTheQueue() = runBlocking<Unit> {
        val audio = OfflineChapterAudio.get(app)
        val missing = book()
        // The source disappearing after selection is a deterministic failure before synthesis.
        audio.enqueue(missing, listOf(4, 7, 8))
        audio.cancel(missing.id, 7)
        audio.drain()

        assertEquals(mapOf(4 to OfflineChapterStatus.FAILED, 7 to OfflineChapterStatus.PARTIAL,
            8 to OfflineChapterStatus.FAILED), states(audio))
        assertTrue(audio.items.value.filter { it.status == OfflineChapterStatus.FAILED }.all { !it.error.isNullOrBlank() })
        shadowOf(app).clearStartedServices()
        audio.resumePending()
        assertNull(shadowOf(app).nextStartedService)
        audio.enqueue(missing, listOf(8))
        assertEquals(mapOf(4 to OfflineChapterStatus.FAILED, 7 to OfflineChapterStatus.PARTIAL,
            8 to OfflineChapterStatus.QUEUED), states(audio))
    }
}
