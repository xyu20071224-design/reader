package com.linguareader.app.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.linguareader.app.data.LibraryRepository
import com.linguareader.shared.importer.ImportSupport
import com.linguareader.shared.sync.BookSourceFile
import com.linguareader.shared.sync.FileSecretStore
import com.linguareader.shared.sync.SyncSettings
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** A live HTTP fallback for hosts that cannot run the Android emulator. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
class AndroidDesktopBlobRestoreTest {
    @Test
    fun restoresVerifiedEpubAndReadingPositionFromDesktop() = runBlocking {
        val proof = System.getenv("LR_PHASE2_DESKTOP_BLOB_PROOF")
        assumeTrue("Desktop EPUB fixture must be uploaded first", !proof.isNullOrBlank())
        val (bookId, rawSize, digest) = checkNotNull(proof).trim().split(" ")
        val size = rawSize.toLong()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val library = LibraryRepository(context)
        val sync = AndroidSyncController(context, FileSecretStore(File(context.filesDir, "fixture-credentials.json")))
        val settings = sync.login(
            SyncSettings(true, checkNotNull(System.getenv("LR_PHASE2_SYNC_BASE")), "phase2-reader"),
            checkNotNull(System.getenv("LR_PHASE2_SYNC_PASS"))
        )
        sync.sync(settings)
        assertTrue(library.loadBooks().isEmpty())
        val cloud = sync.listRemoteBlobs(settings).single { it.bookId == bookId }
        assertEquals(size, cloud.size)
        assertEquals(digest, cloud.sha256)
        val scratch = library.downloadScratchFile()
        try {
            sync.downloadAndImport(settings, bookId, scratch) {
                library.importDownloadedFile(scratch, "Lantern Library")
            }
        } finally {
            scratch.delete()
        }
        val reopened = LibraryRepository(context).loadBooks().single()
        assertEquals(bookId, reopened.id)
        assertEquals(1, reopened.chapterIndex)
        assertEquals(2, reopened.pageIndex)
        assertEquals(0.67f, reopened.progress, 0.001f)
        assertEquals(0, reopened.locusBlockIndex)
        assertEquals(7, reopened.locusCharOffset)
        assertTrue(File(reopened.extractedDir, reopened.chapters[1].relativePath)
            .readText().contains("The final shelf remains readable."))
        val retained = checkNotNull(BookSourceFile.locate(reopened))
        assertEquals(size, retained.length())
        assertEquals(digest, ImportSupport.sha256(retained))
    }
}
