package com.linguareader.shared.sync

import com.linguareader.shared.app.AppContext
import com.linguareader.shared.app.PreferencesStore
import com.linguareader.shared.data.Book
import com.linguareader.shared.data.BookDeletionPaths
import com.linguareader.shared.data.Chapter
import com.linguareader.shared.data.LibraryRepository
import com.linguareader.shared.data.SavedWord
import com.linguareader.shared.data.VocabularyRepository
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class ScopedDeletionBootstrapTest {
    @get:Rule val temporary = TemporaryFolder()
    private class Server(initial: List<SyncRecord>) : SyncApi {
        val records = initial.mapIndexed { i, r -> r.copy(serverSeq = i + 1L) }.toMutableList()
        val pushed = mutableListOf<SyncRecord>()
        var capable = true; var probeFails = false; var stalled = false
        var endpoint = "fixture://first"; var pageSize = 500; var pulls = 0; var failOnPull = 0
        override fun endpointIdentity() = endpoint
        override suspend fun supportsScopedDeletions(): Boolean {
            if (probeFails) throw SyncException("old health endpoint", 404, SyncErrorKind.SERVER)
            return capable
        }
        override suspend fun login(username: String, password: String) = "fixture-token-$username"
        override suspend fun fullState() = PullPage(records.toList(), records.maxOfOrNull { it.serverSeq } ?: 0, false)
        override suspend fun pull(since: Long, limit: Int): PullPage {
            if (++pulls == failOnPull) throw SyncException("interrupted bootstrap")
            if (stalled) return PullPage(emptyList(), since, true)
            val remaining = records.filter { it.serverSeq > since }.sortedBy { it.serverSeq }
            val page = remaining.take(minOf(pageSize, limit))
            return PullPage(page, page.lastOrNull()?.serverSeq ?: since, remaining.size > page.size)
        }
        override suspend fun push(records: List<SyncRecord>): PushResult {
            pushed += records
            val stored = records.map { r ->
                val seq = (this.records.maxOfOrNull { it.serverSeq } ?: 0) + 1
                r.copy(serverSeq = seq).also { this.records.removeAll { old -> old.key == r.key }; this.records += it }
            }
            return PushResult(stored, emptyList(), this.records.maxOfOrNull { it.serverSeq } ?: 0)
        }
    }
    private class Device(val root: File) {
        private val context = object : AppContext {
            override val filesDir = root
            override fun prefs(name: String): PreferencesStore = error("Fixture does not use preferences")
        }
        val library = LibraryRepository(context); val vocabulary = VocabularyRepository(context)
        val state = FileSyncStateStore(File(root, "sync"))
        val source = LocalSyncSource(library, vocabulary, state)
        fun coordinator(api: SyncApi, state: SyncStateStore = this.state, secrets: SecretStore = InMemorySecretStore()) =
            SyncCoordinator(api, LocalSyncSource(library, vocabulary, state), state, secrets)
        suspend fun book(id: String): Book {
            val dir = File(library.booksDir, id).apply { mkdirs() }; File(dir, "one.xhtml").writeText("body $id")
            return library.registerImportedBook(Book(id, id, "", dir.absolutePath, null, listOf(Chapter("One", "one.xhtml")),
                77, chapterIndex = 1, progress = .5f, progressUpdatedAt = 100))
        }
        suspend fun word(book: Book, id: String, at: Long) = SavedWord(id, id, "", "version-$at", sentence = "fixture",
            bookId = book.id, bookTitle = book.title, chapterTitle = "One", addedAt = 1, updatedAt = at).also { vocabulary.upsert(it) }
    }
    private fun facts() = listOf(
        DeletionFacts.create("progress", "a", "a", 1, 300),
        DeletionFacts.create("vocabulary", "*", "a", 1, 300, true)
    )
    private fun legacy(d: Device, cursor: Long, pending: List<SyncRecord> = emptyList()) {
        val dir = File(d.root, "sync").apply { mkdirs() }
        File(dir, "cursor.json").writeText(JSONObject().put("cursor", cursor).toString())
        File(dir, "outbox.json").writeText(JSONObject().put("records", SyncRecord.listToJson(pending)).toString())
        File(dir, "synced.json").writeText(JSONObject().put("progress/a", 100).put("vocabulary/old", 100).put("sentinel/preserved", 987).toString())
    }

    @Test fun oldClientCursorPastIgnoredFactsIsRepairedWithoutLosingOtherBookOrNewEdits() = runBlocking {
        val d = Device(temporary.newFolder()); val a = d.book("a"); val b = d.book("b")
        d.word(a, "old", 100); val newer = d.word(a, "newer", 400); val other = d.word(b, "keep", 500)
        val api = Server(facts()); val ignoredByOldClient = api.fullState()
        // Old LocalSyncSource ignores this unknown collection but its engine persists nextSeq.
        assertTrue(ignoredByOldClient.records.all { DeletionFacts.isFact(it) })
        legacy(d, ignoredByOldClient.nextSeq, listOf(SyncPayloadCodec.savedWordRecord(other)))
        val pack = File(d.root, "packs/sentinel").apply { parentFile.mkdirs(); writeText("keep") }
        val coord = d.coordinator(api); coord.sync()
        assertEquals(setOf("newer", "keep"), d.vocabulary.load().map { it.id }.toSet())
        assertEquals(newer, d.vocabulary.load().first { it.id == "newer" })
        assertEquals(0f, d.library.loadBooks().first { it.id == "a" }.progress, 0f)
        assertTrue(File(a.extractedDir, "one.xhtml").isFile); assertTrue(File(b.extractedDir, "one.xhtml").isFile)
        assertEquals("keep", pack.readText()); assertEquals(987L, d.state.readSynced()["sentinel/preserved"])
        assertTrue(api.pushed.any { it.id == "keep" && it.updatedAt == 500L })
        assertNotNull(d.state.readScopedDeletionBootstrap())
        val zeroPulls = api.pulls; coord.sync()
        assertEquals(zeroPulls + 1, api.pulls) // Only ordinary incremental pull; bootstrap does not repeat.
    }

    @Test fun interruptedPageDoesNotMarkCompleteAndRestartReplaysFromZero() = runBlocking {
        val d = Device(temporary.newFolder()); val a = d.book("a"); d.word(a, "old", 100)
        val api = Server(facts()).apply { pageSize = 1; failOnPull = 2 }
        legacy(d, 2)
        val localFact = DeletionFacts.create("vocabulary", "*", "another", 9, 200, true)
        d.state.recordDeletions(listOf(localFact))
        assertThrows(SyncException::class.java) { runBlocking { d.coordinator(api).sync() } }
        assertNull(d.state.readScopedDeletionBootstrap()); assertEquals(2L, d.state.readCursor())
        assertTrue(d.state.readOutbox().any { it.key == localFact.key })
        assertEquals(987L, d.state.readSynced()["sentinel/preserved"])
        val restarted = Device(d.root); api.failOnPull = 0
        restarted.coordinator(api).sync()
        assertTrue(restarted.vocabulary.load().isEmpty()); assertNotNull(restarted.state.readScopedDeletionBootstrap())
        assertTrue(restarted.state.readDeletionFacts().any { it.key == localFact.key })
        assertTrue(File(a.extractedDir, "one.xhtml").isFile)
    }

    @Test fun finalMarkerWriteFailureRemainsRetryableAfterDomainWrites() = runBlocking {
        val d = Device(temporary.newFolder()); val a = d.book("a"); d.word(a, "old", 100)
        val api = Server(facts()); legacy(d, 2)
        val failing = FileSyncStateStore(File(d.root, "sync")) { temp, destination ->
            if (!JSONObject(temp.readText()).isNull("scopedDeletionBootstrap")) throw IOException("marker replace failed")
            BookDeletionPaths.replaceFileAtomically(temp, destination)
        }
        assertThrows(IOException::class.java) { runBlocking { d.coordinator(api, failing).sync() } }
        assertNull(d.state.readScopedDeletionBootstrap()); assertEquals(2L, d.state.readCursor())
        assertTrue(d.vocabulary.load().isEmpty())
        Device(d.root).coordinator(api).sync()
        assertNotNull(d.state.readScopedDeletionBootstrap())
    }

    @Test fun endpointAccountLogoutAndLegacyCapabilityLifecycleNeverReuseTheWrongMarker() = runBlocking {
        val d = Device(temporary.newFolder()); val a = d.book("a"); d.word(a, "old", 100)
        val api = Server(emptyList()); val secrets = InMemorySecretStore(); val coord = d.coordinator(api, secrets = secrets)
        coord.login("first", "fixture"); coord.sync(); val first = d.state.readScopedDeletionBootstrap(); assertNotNull(first)
        api.endpoint = "fixture://legacy"; api.capable = false
        d.word(a, "live", 400); coord.sync()
        assertNull(d.state.readScopedDeletionBootstrap()); assertTrue(api.pushed.any { it.id == "live" })
        api.probeFails = true; d.word(a, "live", 500); coord.sync()
        assertTrue(api.pushed.any { it.id == "live" && it.updatedAt == 500L })
        api.endpoint = "fixture://first"; api.probeFails = false; api.capable = true
        coord.login("second", "fixture"); coord.sync(); assertNotEquals(first, d.state.readScopedDeletionBootstrap())
        coord.logout(); assertNull(d.state.readScopedDeletionBootstrap())
    }

    @Test fun nonAdvancingBootstrapPageFailsClosedWithoutTouchingOrdinaryCursor() = runBlocking {
        val d = Device(temporary.newFolder()); val a = d.book("a"); d.word(a, "old", 100)
        val api = Server(facts()).apply { stalled = true }; legacy(d, 2)
        assertThrows(SyncException::class.java) { runBlocking { d.coordinator(api).sync() } }
        assertNull(d.state.readScopedDeletionBootstrap()); assertEquals(2L, d.state.readCursor())
        assertEquals(listOf("old"), d.vocabulary.load().map { it.id }); assertTrue(api.pushed.isEmpty())
    }
}
