package com.linguareader.shared.sync

import com.linguareader.shared.app.AppContext
import com.linguareader.shared.app.PreferencesStore
import com.linguareader.shared.data.Book
import com.linguareader.shared.data.Chapter
import com.linguareader.shared.data.LibraryRepository
import com.linguareader.shared.data.SavedWord
import com.linguareader.shared.data.VocabularyRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AccountSyncSessionTest {
    private val dir = Files.createTempDirectory("sync-profile-test-").toFile()
    private val preferences = object : PreferencesStore {
        val values = mutableMapOf<String, String>()
        override fun getString(key: String) = values[key]
        override fun putString(key: String, value: String) { values[key] = value }
    }
    private val context = object : AppContext {
        override val filesDir = dir
        override fun prefs(name: String): PreferencesStore = preferences
    }
    private val library = LibraryRepository(context)
    private val words = VocabularyRepository(context)
    private val profiles = library.profiles
    private val secrets = InMemorySecretStore()
    private val servers = mutableMapOf<SyncSettings, Server>()
    private val alice = SyncSettings(true, "https://one.example", "alice")
    private val bob = alice.copy(username = "bob")

    private class Server(val target: SyncSettings) : SyncApi {
        val expectedToken = target.serverUrl + "/" + target.username
        val credentials = mutableListOf<String>()
        val records = mutableListOf<SyncRecord>()
        override suspend fun login(username: String, password: String): String {
            if (password != "ok") throw SyncException("bad credentials", 401)
            return expectedToken
        }
        var revoked = 0
        var revokeStatus = 200
        override suspend fun revokeSession() {
            revoked++
            if (revokeStatus != 200) throw SyncException("revoke", revokeStatus)
        }
        override fun setToken(token: String) { credentials += token }
        override suspend fun pull(since: Long, limit: Int): PullPage {
            val page = records.filter { it.serverSeq > since }
            return PullPage(page, page.lastOrNull()?.serverSeq ?: since, false)
        }
        override suspend fun push(records: List<SyncRecord>): PushResult {
            val applied = records.map { record ->
                record.copy(serverSeq = this.records.size + 1L).also { this.records += it }
            }
            return PushResult(applied, emptyList(), this.records.size.toLong())
        }
        override suspend fun fullState() = pull(0)
    }

    private fun session() = AccountSyncSession(profiles, preferences, secrets, library, words) {
        servers.getOrPut(it) { Server(it) }
    }

    private fun word(owner: String, at: Long) = SavedWord(
        id = "same", headword = "same", phonetic = "", meaning = owner, sentence = owner,
        bookId = "book", bookTitle = owner, chapterTitle = "one", addedAt = 1, updatedAt = at
    )

    private suspend fun book(owner: String, at: Long): Book {
        val body = File(library.booksDir, "book").apply { mkdirs() }
        return library.registerImportedBook(Book("book", owner, "", body.absolutePath, null,
            listOf(Chapter("one", "one.xhtml")), 1L, pageIndex = 2, progressUpdatedAt = at))
    }

    @AfterTest fun cleanup() { dir.deleteRecursively() }

    @Test fun savedWrongUsernameNeverClaimsLegacyQueueUntilItsOwnerExplicitlySignsIn() = runBlocking {
        // The previous app allowed users to save Bob's settings while Alice's queue was still on disk.
        SyncSettings.save(preferences, bob)
        secrets.put(SyncCoordinator.TOKEN_KEY, "unbound-token")
        val oldBook = book("Alice", 900)
        words.upsert(word("Alice", 900))
        val original = FileSyncStateStore(File(dir, "sync"))
        original.writeCursor(200)
        original.enqueue(listOf(SyncPayloadCodec.savedWordRecord(word("Alice", 900))))
        val oldFact = DeletionFacts.create(SyncCollections.VOCABULARY, "old", "book", 1, 12)
        original.retainDeletionFacts(listOf(oldFact))
        original.writeSynced(mapOf("progress/book" to 850L))

        val sessions = session()
        assertTrue(sessions.canClaimLegacyData)
        assertFalse(sessions.hasSession(bob))
        sessions.login(bob, "ok")
        assertTrue(words.load().isEmpty())
        assertTrue(library.loadBooks().isEmpty())
        val nested = oldBook.copy(extractedDir = File(oldBook.extractedDir, "content").absolutePath)
        assertEquals(dir.canonicalFile, profiles.dataDirForBook(nested))
        assertFailsWith<java.io.IOException> { profiles.requireActiveBook(nested) }
        assertTrue(profiles.activeState().readDeletionFacts().isEmpty())
        assertTrue(profiles.activeState().readSynced().isEmpty())
        assertEquals(0L, profiles.activeState().readCursor())
        servers.getValue(bob).push(listOf(SyncPayloadCodec.savedWordRecord(word("Bob", 10))))
        sessions.withSession(bob) { _, coordinator -> coordinator.sync() }
        assertEquals(listOf("Bob"), words.load().map { it.meaning })
        assertEquals(1, servers.getValue(bob).records.size)
        book("Bob", 15)

        val reopened = session()
        assertTrue(reopened.canClaimLegacyData)
        assertFailsWith<IllegalStateException> { reopened.login(bob, "ok", claimLegacyData = true) }
        assertEquals("Bob", words.load().single().meaning)
        assertFailsWith<SyncException> { reopened.login(alice, "wrong", claimLegacyData = true) }
        assertTrue(reopened.canClaimLegacyData)
        assertEquals("Bob", words.load().single().meaning)
        reopened.login(alice, "ok", claimLegacyData = true)
        assertFalse(reopened.canClaimLegacyData)
        assertEquals(200L, profiles.activeState().readCursor())
        assertEquals(850L, profiles.activeState().readSynced()["progress/book"])
        assertEquals(listOf(oldFact.key), profiles.activeState().readDeletionFacts().map { it.key })
        assertEquals("Alice", profiles.activeState().readOutbox().single().payload.getString("meaning"))
        assertEquals("Alice", words.load().single().meaning)
        assertEquals("Alice", library.loadBooks().single().title)
        reopened.login(bob, "ok")
        assertEquals("Bob", words.load().single().meaning)
        assertEquals("Bob", library.loadBooks().single().title)
    }

    @Test fun neverSyncedOfflineLibraryContinuesWithFirstSuccessfulLogin() = runBlocking {
        book("offline", 20)
        words.upsert(word("offline", 20))
        val sessions = session()
        assertFalse(sessions.canClaimLegacyData)
        assertFailsWith<SyncException> { sessions.login(alice, "wrong") }
        sessions.login(alice, "ok")
        assertEquals(dir.canonicalFile, profiles.dataDir)
        sessions.withSession(alice) { _, coordinator -> coordinator.sync() }
        assertEquals("offline", servers.getValue(alice).records.single { it.collection == SyncCollections.VOCABULARY }.payload.getString("meaning"))
        sessions.login(bob, "ok")
        assertTrue(words.load().isEmpty())
    }

    @Test fun legacyStateWithoutSavedSettingsOrBearerRemainsUnclaimed() = runBlocking {
        FileSyncStateStore(File(dir, "sync")).writeCursor(71)
        val sessions = session()
        assertTrue(sessions.canClaimLegacyData)
        sessions.login(bob, "ok")
        assertEquals(0L, profiles.activeState().readCursor())
        sessions.login(alice, "ok", claimLegacyData = true)
        assertEquals(71L, profiles.activeState().readCursor())
    }

    @Test fun editedDestinationAndFailedLoginNeverRestoreAnotherTargetsBearer() = runBlocking {
        val sessions = session()
        sessions.login(alice, "ok")
        val changed = alice.copy(serverUrl = "https://two.example")
        SyncSettings.save(preferences, changed)
        assertFailsWith<SyncException> { sessions.withSession(changed) { _, _ -> } }
        assertFailsWith<SyncException> { sessions.withSession(alice) { _, _ -> } }
        assertFalse(sessions.hasSession(changed))
        assertFailsWith<SyncException> { sessions.login(changed, "wrong") }
        assertTrue(servers.getValue(changed).credentials.isEmpty())
        sessions.login(changed, "ok")
        sessions.withSession(changed) { _, _ -> }
        assertEquals(listOf(servers.getValue(changed).expectedToken), servers.getValue(changed).credentials)
        assertFalse(sessions.hasSession(alice))
        val differentPin = changed.copy(pinnedCertSha256 = "aa".repeat(32))
        SyncSettings.save(preferences, differentPin)
        assertFalse(sessions.hasSession(differentPin))
        assertFailsWith<SyncException> { sessions.withSession(differentPin) { _, _ -> } }
        assertFalse(servers.containsKey(differentPin))
    }

    @Test fun logoutUsesAuthenticatedEndpointAndReportsUnconfirmedRevocation() = runBlocking {
        val sessions = session()
        assertTrue(sessions.logout())
        sessions.login(alice, "ok")
        val changed = alice.copy(serverUrl = "https://two.example")
        SyncSettings.save(preferences, changed)
        val server = servers.getValue(alice)
        server.revokeStatus = 503
        assertFalse(sessions.logout())
        assertEquals(1, server.revoked)
        assertFalse(servers.containsKey(changed))
        assertFalse(sessions.hasSession(alice))
        assertTrue(sessions.logout())
        assertEquals(1, server.revoked)
        sessions.login(alice, "ok")
        server.revokeStatus = 401
        assertTrue(sessions.logout())
        assertFalse(sessions.hasSession(alice))
    }

    @Test fun switchWaitsForAlreadyAuthorizedNetworkAndRepositoryOperation() = runBlocking {
        val sessions = session()
        sessions.login(alice, "ok")
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val sync = async {
            sessions.withSession(alice) { _, _ ->
                started.complete(Unit)
                finish.await()
                words.upsert(word("Alice", 50))
            }
        }
        started.await()
        val switching = async { sessions.login(bob, "ok") }
        yield()
        assertFalse(switching.isCompleted)
        finish.complete(Unit)
        sync.await()
        switching.await()
        assertTrue(words.load().isEmpty())
        sessions.login(alice, "ok")
        assertEquals("Alice", words.load().single().meaning)
    }
}
