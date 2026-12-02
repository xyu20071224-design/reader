package com.linguareader.app.sync

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.linguareader.app.data.AndroidAppContext
import com.linguareader.shared.data.Book
import com.linguareader.shared.data.Chapter
import com.linguareader.shared.data.SavedWord
import com.linguareader.shared.sync.HttpSyncApi
import com.linguareader.shared.sync.FileSyncStateStore
import com.linguareader.shared.sync.SyncCollections
import com.linguareader.shared.sync.SyncCoordinator
import com.linguareader.shared.sync.SyncException
import com.linguareader.shared.sync.SyncPayloadCodec
import com.linguareader.shared.sync.SyncProfiles
import com.linguareader.shared.sync.SyncSettings
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class AccountSyncLifecycleTest {
    @Test
    fun upgradeWithEditedUsernameKeepsTheOldOutboxUntilExplicitlyClaimed() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val base = args.getString("accountBase")
        assumeTrue("Account sync fixture was not configured", !base.isNullOrBlank())
        val first = SyncSettings(enabled = true, serverUrl = base!!, username = requireNotNull(args.getString("first")))
        val second = first.copy(username = requireNotNull(args.getString("second")))
        val password = requireNotNull(args.getString("fixturePassword"))
        val app = ApplicationProvider.getApplicationContext<Context>()
        val tag = UUID.randomUUID().toString()
        val root = File(app.cacheDir, "upgrade-$tag").apply { mkdirs() }
        val context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = root
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                app.getSharedPreferences("upgrade-$tag-$name", mode)
        }
        try {
            val local = AndroidAppContext(context)
            val firstApi = HttpSyncApi(base)
            val legacyToken = firstApi.login(first.username, password)
            val word = SavedWord(id = tag, headword = tag, phonetic = "", meaning = "legacy offline card",
                sentence = "", bookId = "legacy-book", bookTitle = "", chapterTitle = "", addedAt = System.currentTimeMillis())
            com.linguareader.shared.data.VocabularyRepository(local).upsert(word)
            FileSyncStateStore(File(root, "sync")).enqueue(listOf(SyncPayloadCodec.savedWordRecord(word)))
            AndroidSecretStore(context).put(SyncCoordinator.TOKEN_KEY, legacyToken)
            SyncSettings.save(local.prefs(SyncSettings.PREFS_NAME), second)

            val controller = AndroidSyncController(context)
            controller.login(second, password)
            controller.sync(second)
            assertFalse(controller.vocabulary.load().any { it.id == tag })
            val secondApi = HttpSyncApi(base).apply { login(second.username, password) }
            assertFalse(secondApi.fullState().records.any { it.id == tag })

            controller.login(first, password, claimLegacyData = true)
            assertTrue(controller.vocabulary.load().any { it.id == tag })
            controller.sync(first)
            firstApi.login(first.username, password)
            assertTrue(firstApi.fullState().records.any { it.id == tag })
            assertFalse(secondApi.fullState().records.any { it.id == tag })
        } finally {
            root.deleteRecursively()
            app.deleteSharedPreferences("upgrade-$tag-" + SyncSettings.PREFS_NAME)
            app.deleteSharedPreferences("upgrade-$tag-sync_secrets")
        }
    }

    /** Requires a test server with two accounts. The runner passes their names and fixture password. */
    @Test
    fun accountSwitchAndLateBookImportPreserveBothLibraries() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val base = args.getString("accountBase")
        assumeTrue("Account sync fixture was not configured", !base.isNullOrBlank())
        val first = SyncSettings(enabled = true, serverUrl = base!!, username = requireNotNull(args.getString("first")))
        val second = first.copy(username = requireNotNull(args.getString("second")))
        val password = requireNotNull(args.getString("fixturePassword"))
        val context = ApplicationProvider.getApplicationContext<Context>()
        val controller = AndroidSyncController(context)
        val suffix = UUID.randomUUID().toString()
        val content = "A cloud book for this account. " + suffix
        val bookId = HttpSyncApi.sha256Hex(content.toByteArray()).take(20)
        val wordId = "word-" + suffix
        val now = System.currentTimeMillis()
        fun book(dir: File) = Book(id = bookId, title = "Late import", author = "",
            extractedDir = dir.absolutePath, coverRelativePath = null, chapters = listOf(Chapter("One", "one.xhtml")),
            addedAt = now, progressUpdatedAt = 0)
        fun word(meaning: String) = SavedWord(id = wordId, headword = wordId, phonetic = "", meaning = meaning,
            sentence = "", bookId = bookId, bookTitle = "Late import", chapterTitle = "", addedAt = now, updatedAt = now)
        val secondApi = HttpSyncApi(base)
        secondApi.login(second.username, password)
        val source = File(context.cacheDir, "$suffix.txt")
        try {
            source.writeText(content)
            secondApi.uploadBlob(bookId, source)
        } finally {
            source.delete()
        }
        secondApi.push(listOf(
            SyncPayloadCodec.progressRecord(book(context.cacheDir).copy(pageIndex = 7, progress = 0.6f,
                ttsSentenceIndex = 4, progressUpdatedAt = now)),
            SyncPayloadCodec.savedWordRecord(word("second account"))
        ))

        controller.login(first, password)
        controller.vocabulary.upsert(word("unsent first account"))
        controller.saveSettings(first.copy(serverUrl = base + "/different-service"))
        assertFalse(controller.hasSession())
        controller.login(second, password)
        controller.sync(second)
        assertEquals("second account", controller.vocabulary.load().single { it.id == wordId }.meaning)
        assertFalse(controller.library.loadBooks().any { it.id == bookId })

        val reopened = AndroidSyncController(context)
        val importer = com.linguareader.app.data.LibraryRepository(context)
        val download = importer.downloadScratchFile()
        try {
            reopened.downloadAndImport(second, bookId, download) {
                importer.importDownloadedFile(download, "Late import.txt")
            }
        } finally {
            download.delete()
        }
        val restored = reopened.library.loadBooks().single { it.id == bookId }
        assertEquals(7, restored.pageIndex)
        assertEquals(4, restored.ttsSentenceIndex)

        reopened.vocabulary.remove(wordId)
        reopened.sync(second)
        assertFalse(secondApi.fullState().records.any { it.collection == SyncCollections.VOCABULARY && it.id == wordId })
        assertTrue(secondApi.fullState().records.any { it.collection == SyncCollections.DELETION && it.payload.optString("bookId") == bookId })
        val tokenKey = SyncCoordinator.TOKEN_KEY + "." + SyncProfiles.identity(second)
        val signedOutClient = HttpSyncApi(base, token = requireNotNull(AndroidSecretStore(context).get(tokenKey)))
        assertTrue(reopened.logout())
        assertFalse(reopened.hasSession())
        val revoked = runCatching { signedOutClient.fullState() }.exceptionOrNull() as? SyncException
        assertEquals(401, revoked?.status)

        reopened.login(first, password)
        assertEquals("unsent first account", reopened.vocabulary.load().single { it.id == wordId }.meaning)
        reopened.sync(first)
        val firstApi = HttpSyncApi(base)
        firstApi.login(first.username, password)
        assertNotNull(firstApi.fullState().records.singleOrNull {
            it.collection == SyncCollections.VOCABULARY && it.id == wordId && it.payload.optString("meaning") == "unsent first account"
        })
    }
}
