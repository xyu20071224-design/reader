package com.linguareader.shared.sync

import com.linguareader.shared.app.AppContext
import com.linguareader.shared.app.PreferencesStore
import com.linguareader.shared.data.Book
import com.linguareader.shared.data.BookScopedStore
import com.linguareader.shared.data.Chapter
import com.linguareader.shared.data.ContextualDictionaryEntry
import com.linguareader.shared.data.LibraryRepository
import com.linguareader.shared.data.PartOfSpeech
import com.linguareader.shared.data.SavedWord
import com.linguareader.shared.data.VocabularyRepository
import com.linguareader.shared.data.WordLookup
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class ScopedDeletionProtocolTest {
    @get:Rule val temporary = TemporaryFolder()
    private class Server : SyncApi {
        val records = linkedMapOf<String, SyncRecord>()
        val batches = mutableListOf<List<SyncRecord>>()
        var capable = true
        var afterPush: (suspend () -> Unit)? = null
        private var seq = 0L
        override suspend fun supportsScopedDeletions() = capable
        override suspend fun login(username: String, password: String) = "fixture"
        override suspend fun fullState() = PullPage(records.values.toList(), seq, false)
        override suspend fun pull(since: Long, limit: Int) = PullPage(records.values.filter { it.serverSeq > since }, seq, false)
        override suspend fun push(records: List<SyncRecord>): PushResult {
            batches += records
            val applied = mutableListOf<SyncRecord>(); val conflicts = mutableListOf<SyncRecord>()
            for (r in records) {
                val barrier = this.records.values.filter { DeletionFacts.blocks(it, r) }.maxByOrNull { it.updatedAt }
                if (barrier != null) { conflicts += barrier; continue }
                val old = this.records[r.key]
                if (old != null && old.updatedAt >= r.updatedAt) { conflicts += old; continue }
                val stored = r.copy(serverSeq = ++seq); this.records[r.key] = stored; applied += stored
                if (DeletionFacts.isFact(r)) this.records.entries.removeAll { DeletionFacts.blocks(r, it.value) }
            }
            val hook = afterPush; afterPush = null; hook?.invoke()
            return PushResult(applied, conflicts, seq)
        }
    }
    private inner class Device(val root: File = temporary.newFolder()) {
        val context = object : AppContext {
            override val filesDir = root
            override fun prefs(name: String): PreferencesStore = error("No preferences in fixture")
        }
        val library = LibraryRepository(context)
        val vocabulary = VocabularyRepository(context)
        val state = FileSyncStateStore(File(root, "sync"))
        val source = LocalSyncSource(library, vocabulary, state)
        fun coordinator(api: SyncApi) = SyncCoordinator(api, source, state, InMemorySecretStore(), clock = { 5000 })
        fun deletion(clock: Long = 299) = BookDeletionSync(library, vocabulary, state) { clock }
        suspend fun book(id: String = "a", addedAt: Long = 1, at: Long = 100): Book {
            val dir = File(library.booksDir, id).apply { mkdirs() }; File(dir, "one.xhtml").writeText("Isolated $id")
            return library.registerImportedBook(Book(id, id, "", dir.absolutePath, null,
                listOf(Chapter("One", "one.xhtml")), addedAt, chapterIndex = 1, progress = .5f, progressUpdatedAt = at))
        }
        suspend fun word(book: Book, at: Long = 100, id: String = "study") = SavedWord(id, id, "", "meaning-$at",
            sentence = "Fixture", bookId = book.id, bookTitle = book.title, chapterTitle = "One", addedAt = 1,
            updatedAt = at).also { vocabulary.upsert(it) }
        fun owners(): List<BookScopedStore> = listOf(library, vocabulary)
    }

    @Test fun offlineWordRemovalSurvivesRestartAndDeletesOnlyThatCardOnBothDevices() = runBlocking {
        val server = Server()
        val a = Device()
        val b = Device()
        val book = a.book()
        val removed = a.word(book)
        val keep = a.word(book, id = "keep")
        a.coordinator(server).sync()
        b.coordinator(server).sync()
        a.state.enqueue(listOf(SyncPayloadCodec.savedWordRecord(removed)))

        a.vocabulary.remove(removed.id)
        val fact = a.state.readOutbox().single()
        assertTrue(DeletionFacts.blocks(fact, SyncPayloadCodec.savedWordRecord(removed)))
        assertFalse(fact.payload.getBoolean("bookWide"))
        assertNull(a.state.deletionCutoff(book.id, book.addedAt))
        server.capable = false
        val restarted = Device(a.root)
        assertThrows(SyncException::class.java) { runBlocking { restarted.coordinator(server).sync() } }
        assertEquals(fact.key, restarted.state.readOutbox().single().key)
        server.capable = true
        restarted.coordinator(server).sync()
        b.coordinator(server).sync()
        assertTrue(restarted.state.readOutbox().isEmpty())
        assertFalse(server.records.containsKey("vocabulary/" + removed.id))
        assertEquals(listOf(keep.id), b.vocabulary.load().map { it.id })

        val otherSource = removed.copy(bookId = "other-book")
        val newerEdit = removed.copy(updatedAt = fact.updatedAt + 1)
        for (word in listOf(otherSource, newerEdit)) {
            val third = Device()
            third.vocabulary.upsert(word)
            third.source.apply(listOf(fact))
            assertEquals(word, third.vocabulary.load().single())
        }
    }

    @Test fun legacyWordWithoutSourceIsRemovedWithoutMaskingAnotherBooksCard() = runBlocking {
        val a = Device()
        val server = Server()
        val json = a.word(a.book()).toJson().apply { remove("bookId") }
        val legacy = SavedWord.fromJson(json)
        a.vocabulary.upsert(legacy)
        a.coordinator(server).sync()
        val b = Device()
        b.coordinator(server).sync()
        a.vocabulary.remove(legacy.id)
        val fact = a.state.readOutbox().single()
        assertEquals(DeletionFacts.UNATTRIBUTED_WORD_SCOPE, DeletionFacts.bookId(fact))
        a.coordinator(server).sync()
        b.coordinator(server).sync()
        assertTrue(b.vocabulary.load().isEmpty())
        val sourced = legacy.copy(bookId = "book-b")
        b.vocabulary.upsert(sourced)
        b.source.apply(listOf(fact))
        assertEquals(sourced, b.vocabulary.load().single())
    }

    @Test fun wordRecollectedAfterFutureDatedDeleteSurvivesStalePullAndCanBePushed() = runBlocking {
        val a = Device()
        val server = Server()
        val book = a.book()
        val word = a.word(book, at = System.currentTimeMillis() + 90_000L)
        a.vocabulary.remove(word.id)
        val fact = a.state.readOutbox().single()
        val entry = ContextualDictionaryEntry(word.id, word.id, "", emptyList(), emptyList(), null, PartOfSpeech.NOUN)
        val lookup = WordLookup(word.id, "", "", 0, 0f, 0f)
        val recollected = a.vocabulary.save(book, "", lookup, entry).single()
        assertTrue(recollected.updatedAt > fact.updatedAt)
        a.source.apply(listOf(fact, SyncPayloadCodec.savedWordRecord(word)))
        assertEquals(recollected, a.vocabulary.load().single())
        a.coordinator(server).sync()
        assertEquals(recollected.updatedAt, server.records.getValue("vocabulary/" + word.id).updatedAt)
    }

    @Test fun failedLocalWriteRetainsOneDeletionAndChangedCardCannotBeRemovedByOldSelection() = runBlocking {
        val a = Device()
        val original = a.word(a.book())
        val current = a.word(a.book("other"), at = 200)
        assertThrows(IllegalStateException::class.java) { runBlocking { a.vocabulary.remove(original.id, original) } }
        assertEquals(current, a.vocabulary.load().single())
        assertTrue(a.state.readOutbox().isEmpty())
        val failing = VocabularyRepository(a.context) { _, _ -> throw IOException("cannot replace words") }
        assertThrows(IOException::class.java) { runBlocking { failing.remove(current.id) } }
        val fact = a.state.readOutbox().single()
        assertEquals(current, a.vocabulary.load().single())
        a.vocabulary.remove(current.id)
        assertTrue(a.vocabulary.load().isEmpty())
        assertEquals(fact.updatedAt, a.state.readOutbox().single().updatedAt)
    }

    @Test fun threeDevicesKeepOtherBooksSameWordAndRemoteBodiesAndPacks() = runBlocking {
        val server = Server(); val a = Device(); val b = Device(); val c = Device()
        val aBook = a.book(); a.word(aBook, 100)
        val bA = b.book(addedAt = 77); val bBook = b.book("b"); b.word(bBook, 200)
        val pack = File(b.root, "packs/keep").apply { parentFile.mkdirs(); writeText("pack sentinel") }
        b.coordinator(server).sync()
        assertTrue(a.deletion().delete(aBook, a.owners()).isComplete)
        assertEquals(3, a.state.readDeletionFacts().size)
        // A's pending delete survives a new state/repository instance (process restart).
        val restarted = Device(a.root); restarted.coordinator(server).sync()
        b.coordinator(server).sync()
        assertEquals("b", b.vocabulary.load().single().bookId)
        assertTrue(File(bA.extractedDir, "one.xhtml").isFile)
        assertEquals(0f, b.library.loadBooks().first { it.id == "a" }.progress, 0f)
        assertEquals("pack sentinel", pack.readText())
        c.book(addedAt = 99); c.book("b"); c.coordinator(server).sync()
        assertEquals("b", c.vocabulary.load().single().bookId)
        // A250 outranks B200 but is still older than A's deletion300: server must reject it.
        val blocked = server.push(listOf(SyncPayloadCodec.savedWordRecord(a.word(aBook, 250))))
        assertTrue(blocked.conflicts.any { DeletionFacts.isFact(it) })
        assertEquals("b", server.records["vocabulary/study"]!!.payload.getString("bookId"))
        restarted.source.apply(listOf(SyncPayloadCodec.savedWordRecord(a.vocabulary.load().single())))
        assertTrue(restarted.vocabulary.load().isEmpty())
    }

    @Test fun equalTimeDeleteWinsButStrictlyNewerLegitimateEditSurvives() = runBlocking {
        val d = Device(); val book = d.book(at = 300); d.word(book, 300)
        val other = d.book("other"); d.word(other, 1, "keep")
        val fact = DeletionFacts.create("vocabulary", "*", book.id, 999, 300, true)
        val progress = DeletionFacts.create("progress", book.id, book.id, 999, 300)
        val equal = d.vocabulary.load().first { it.id == "study" }
        d.source.apply(listOf(SyncPayloadCodec.savedWordRecord(equal), fact, progress))
        assertEquals(listOf("keep"), d.vocabulary.load().map { it.id })
        assertEquals(0f, d.library.loadBooks().first { it.id == book.id }.progress, 0f)
        val newer = equal.copy(updatedAt = 301, meaning = "intentional new edit")
        d.source.apply(listOf(SyncPayloadCodec.savedWordRecord(newer)))
        d.source.apply(listOf(fact))
        assertEquals("intentional new edit", d.vocabulary.load().first { it.id == "study" }.meaning)
        assertEquals(2, d.state.readDeletionFacts().size)
        assertTrue(File(book.extractedDir, "one.xhtml").exists())
    }

    @Test fun atomicCaptureFailureKeepsAllDomainDataAndPriorOutboxBytes() = runBlocking {
        val d = Device(); val book = d.book(); val word = d.word(book)
        d.state.enqueue(listOf(SyncPayloadCodec.savedWordRecord(word)))
        val stateFile = File(d.root, "sync/state-v2.json"); val before = stateFile.readBytes()
        val failing = FileSyncStateStore(File(d.root, "sync")) { _, _ -> throw IOException("replace fixture") }
        assertThrows(IOException::class.java) { runBlocking { BookDeletionSync(d.library, d.vocabulary, failing) { 299 }.delete(book, d.owners()) } }
        assertArrayEquals(before, stateFile.readBytes())
        assertTrue(File(book.extractedDir, "one.xhtml").isFile)
        assertEquals(listOf(word), d.vocabulary.load())
        assertTrue(d.state.readDeletionFacts().isEmpty())
    }

    @Test fun corruptSyncBundleFailsClosedAndIsNotOverwritten() = runBlocking {
        val d = Device(); val book = d.book(); d.word(book)
        val file = File(d.root, "sync/state-v2.json").apply { parentFile.mkdirs(); writeText("{broken") }
        assertThrows(Exception::class.java) { runBlocking { d.deletion().delete(book, d.owners()) } }
        assertEquals("{broken", file.readText()); assertTrue(File(book.extractedDir).isDirectory)
    }

    @Test fun malformedUtf8InOutboxCannotBeRewrittenByCursorUpdate() {
        val dir = temporary.newFolder()
        val state = FileSyncStateStore(dir)
        state.enqueue(listOf(SyncRecord("progress", "target", 1, payload = JSONObject())))
        val file = File(dir, "state-v2.json")
        val json = file.readText()
        val broken = json.toByteArray().apply { this[json.indexOf("target")] = 0xff.toByte() }
        file.writeBytes(broken)
        assertThrows(IOException::class.java) { state.writeCursor(1) }
        assertArrayEquals(broken, file.readBytes())
    }

    @Test fun invalidBundleFieldsCannotBeNormalizedByAnUnrelatedCursorWrite() {
        val dir = temporary.newFolder()
        val state = FileSyncStateStore(dir)
        state.enqueue(listOf(SyncRecord("progress", "book", 12, payload = JSONObject())))
        val file = File(dir, "state-v2.json")
        val original = file.readText()
        val corruptions = listOf<(JSONObject) -> Unit>(
            { it.put("version", 1.5) },
            { it.put("intents", JSONObject().put("book/1", 21.75)) },
            { it.put("intents", "lost") },
            { it.put("needsProgressBackfill", 5) },
            { it.getJSONObject("synced").put("progress/book", -1) },
            { it.getJSONArray("outbox").apply { put(getJSONObject(0)) } }
        )
        for ((index, corrupt) in corruptions.withIndex()) {
            val bytes = JSONObject(original).apply(corrupt).toString().toByteArray()
            file.writeBytes(bytes)
            assertThrows("corruption $index", Exception::class.java) { state.writeCursor(4) }
            assertArrayEquals(bytes, file.readBytes())
        }
    }

    @Test fun trailingDocumentCannotBeDiscardedOnCursorCommit() {
        val dir = temporary.newFolder()
        val state = FileSyncStateStore(dir)
        state.writeCursor(3)
        val file = File(dir, "state-v2.json")
        file.appendText("\n" + file.readText())
        val original = file.readBytes()
        assertThrows(java.io.IOException::class.java) { state.writeCursor(4) }
        assertArrayEquals(original, file.readBytes())
    }

    @Test fun invalidLegacyCountersCannotBeMigratedToAnAuthoritativeBundle() {
        for ((name, content) in listOf("cursor" to """{"cursor":3.5}""", "synced" to """{"progress/book":-1}""")) {
            val dir = temporary.newFolder()
            val file = File(dir, "$name.json").apply { writeText(content) }
            assertThrows(Exception::class.java) { FileSyncStateStore(dir).writeCursor(5) }
            assertFalse(File(dir, "state-v2.json").exists())
            assertEquals(content, file.readText())
        }
    }

    @Test fun invalidLastFactDoesNotPartiallyDeletePendingEdits() {
        val fact = DeletionFacts.create("progress", "a", "a", 1, 40)
        val live = SyncRecord("progress", "a", 20, payload = JSONObject())
        for (state in listOf(InMemorySyncStateStore(), FileSyncStateStore(temporary.newFolder()))) {
            state.enqueue(listOf(live))
            assertThrows(IllegalArgumentException::class.java) {
                state.enqueue(listOf(fact, fact.copy(id = "wrong")))
            }
            assertTrue(state.readDeletionFacts().isEmpty())
            assertEquals(listOf("progress/a"), state.readOutbox().map { it.key })
            assertThrows(IllegalArgumentException::class.java) {
                state.writeOutbox(listOf(fact.copy(id = "wrong")))
            }
            assertEquals(listOf("progress/a"), state.readOutbox().map { it.key })
        }
    }

    @Test fun deletionIdentityMatchesPythonServerForNonAsciiNames() {
        // sync-server/server.py deletion_id("vocabulary", "café", "书架")
        val fact = DeletionFacts.create("vocabulary", "café", "书架", 5, 70)
        assertEquals("ea154127db29ee9c7f5ad349ccfa8127786edf557baec30df3b93c8508a78b18", fact.id)
        DeletionFacts.validate(fact)
    }

    @Test fun wholeBookFlagHasToBeBooleanBeforeItCanPruneOtherWords() {
        val pending = SyncRecord("vocabulary", "existing", 30, payload = JSONObject().put("bookId", "a"))
        val fact = DeletionFacts.create("vocabulary", "*", "a", 1, 50, bookWide = true)
        fact.payload.put("bookWide", "true")
        assertFalse(DeletionFacts.blocks(fact, pending))
        for (state in listOf(InMemorySyncStateStore(), FileSyncStateStore(temporary.newFolder()))) {
            state.enqueue(listOf(pending))
            assertThrows(IllegalArgumentException::class.java) { state.retainDeletionFacts(listOf(fact)) }
            assertEquals("existing", state.readOutbox().single().id)
            assertTrue(state.readDeletionFacts().isEmpty())
        }
    }

    @Test fun omittedLegacyWholeBookFlagStillOnlyCoversOneWord() {
        val fact = DeletionFacts.create("vocabulary", "existing", "a", 1, 50)
        fact.payload.remove("bookWide")
        val state = FileSyncStateStore(temporary.newFolder())
        state.enqueue(listOf("existing", "other").map {
            SyncRecord("vocabulary", it, 30, payload = JSONObject().put("bookId", "a"))
        })
        state.retainDeletionFacts(listOf(fact))
        assertEquals("other", state.readOutbox().single().id)
    }

    @Test fun mixedDeletionBatchKeepsNewerEditsOtherBooksAndNewestFactOnReplay() {
        fun word(id: String, book: String, version: Long) =
            SyncRecord("vocabulary", id, version, payload = JSONObject().put("bookId", book))
        val fact = DeletionFacts.create("vocabulary", "*", "a", 1, 40, bookWide = true)
        val earlier = DeletionFacts.create("vocabulary", "*", "a", 1, 25, bookWide = true)
        val batch = listOf(word("old", "a", 40), word("other", "b", 20), fact,
            word("new", "a", 41), earlier, word("late", "a", 39))
        for (state in listOf(InMemorySyncStateStore(), FileSyncStateStore(temporary.newFolder()))) {
            state.enqueue(listOf(word("prior", "a", 30)))
            state.enqueue(batch)
            state.enqueue(batch.reversed())
            assertEquals(40L, state.readDeletionFacts().single().updatedAt)
            assertEquals(mapOf(fact.key to 40L, "vocabulary/other" to 20L, "vocabulary/new" to 41L),
                state.readOutbox().associate { it.key to it.updatedAt })
        }
    }

    @Test fun legacyServerDoesNotReceiveDeleteAndDurableRetryIsKept() = runBlocking {
        val d = Device(); val book = d.book(); d.word(book)
        d.deletion().delete(book, d.owners())
        val server = Server().apply { capable = false }
        assertThrows(SyncException::class.java) { runBlocking { d.coordinator(server).sync() } }
        assertTrue(server.batches.isEmpty()); assertEquals(0L, d.state.readCursor())
        assertEquals(3, FileSyncStateStore(File(d.root, "sync")).readOutbox().size)
    }

    @Test fun editWhilePushIsSuspendedDoesNotBecomeSyncedWithoutUploading() = runBlocking {
        val d = Device(); val b = d.book(); val word = d.word(b, 100); val server = Server()
        server.afterPush = { d.vocabulary.upsert(word.copy(updatedAt = 200, meaning = "new edit")) }
        val coord = d.coordinator(server); coord.sync()
        assertEquals(100L, d.state.readSynced()["vocabulary/study"])
        coord.sync()
        assertTrue(server.batches.drop(1).flatten().any { it.key == "vocabulary/study" && it.updatedAt == 200L })
        assertEquals("new edit", server.records["vocabulary/study"]!!.payload.getString("meaning"))
    }

    @Test fun deleteDuringOldPushCannotBeLostByItsLateAcknowledgement() = runBlocking {
        val d = Device(); val book = d.book(); d.word(book); val server = Server()
        server.afterPush = { d.deletion().delete(book, d.owners()) }
        val coord = d.coordinator(server); coord.sync()
        assertTrue(d.state.readOutbox().all { DeletionFacts.isFact(it) })
        assertTrue(d.state.readOutbox().isNotEmpty()); assertTrue(d.vocabulary.load().isEmpty())
        coord.sync(); assertTrue(d.state.readOutbox().isEmpty())
        assertTrue(server.records.values.none { it.collection == "vocabulary" })
    }

    @Test fun conflictWhilePushIsSuspendedMergesTheCurrentRepositoryNotTheOldOutbox() = runBlocking {
        val d = Device(); val book = d.book(); val word = d.word(book, 100); val server = Server()
        server.push(listOf(SyncPayloadCodec.savedWordRecord(word.copy(updatedAt = 200, meaning = "server old"))))
        server.afterPush = { d.vocabulary.upsert(word.copy(updatedAt = 300, meaning = "user newest")) }
        d.coordinator(server).sync()
        assertEquals("user newest", d.vocabulary.load().single().meaning)
        assertEquals("user newest", server.records["vocabulary/study"]!!.payload.getString("meaning"))
    }

    @Test fun reimportDoesNotRestoreOldDataAndOldRetryCannotDeleteNewIncarnation() = runBlocking {
        val d = Device(); val old = d.book(); val oldWord = d.word(old)
        val fail = object : BookScopedStore {
            override val storeId = "fixture"
            override fun storageRoots() = emptyList<File>()
            override suspend fun deleteBookData(book: Book) { throw IOException("partial fixture") }
        }
        val result = d.deletion().delete(old, d.owners() + fail); assertFalse(result.isComplete)
        val fresh = d.book(addedAt = 1000, at = 0).copy(chapterIndex = 0, progress = 0f).also { d.library.registerImportedBook(it) }
        d.source.apply(listOf(SyncPayloadCodec.savedWordRecord(oldWord), SyncPayloadCodec.progressRecord(old)))
        assertTrue(d.vocabulary.load().isEmpty()); assertEquals(0f, d.library.loadBooks().single().progress, 0f)
        val newWord = d.word(fresh, 400)
        assertThrows(IOException::class.java) { runBlocking { d.deletion().delete(old, d.owners() + fail, result) } }
        assertEquals(listOf(newWord), d.vocabulary.load()); assertTrue(File(fresh.extractedDir, "one.xhtml").isFile)
    }

    @Test fun clockRollbackAndForeignIncarnationDoNotLowerBarrierOrChangeLocalRetryCutoff() = runBlocking {
        val d = Device(); val book = d.book(); d.word(book)
        assertEquals(300L, d.deletion().prepare(book))
        d.state.retainDeletionFacts(listOf(DeletionFacts.create("vocabulary", "*", book.id, 999, 500, true)))
        assertEquals(300L, d.deletion(1).prepare(book, retry = true))
        assertEquals(501L, d.deletion(1).prepare(book))
        assertEquals(501L, d.state.readDeletionFacts().maxOf { it.updatedAt })
        assertTrue(d.state.readOutbox().filter { DeletionFacts.isFact(it) }.all { it.updatedAt == 501L })
    }

    @Test fun lateProgressCallbackCannotRecreateDeletedDirectoryOrModifyReimport() = runBlocking {
        val d = Device(); val old = d.book()
        d.library.deleteBook(old)
        val saved = d.library.saveProgressFromRemote(old, 1, 2, .7f, 3, 0, Book.ANCHOR_EXACT, 0, 0, 999)
        assertFalse(saved); assertFalse(File(old.extractedDir).exists())
        assertThrows(IOException::class.java) { runBlocking { d.library.saveProgress(old, 1, 2, .7f) } }
        assertThrows(IOException::class.java) { runBlocking { d.library.saveListeningProgress(old, 1, 2) } }
        assertFalse(File(old.extractedDir).exists())
        val fresh = d.book(addedAt = 2, at = 0)
        assertFalse(d.library.saveProgressFromRemote(old, 1, 2, .7f, 3, 0, Book.ANCHOR_EXACT, 0, 0, 999))
        assertFalse(d.library.clearProgressFromRemote(old, 1000))
        assertThrows(IOException::class.java) { runBlocking { d.library.saveProgress(old, 1, 2, .7f) } }
        assertThrows(IOException::class.java) { runBlocking { d.library.saveListeningProgress(old, 1, 2) } }
        assertEquals(fresh, d.library.loadBooks().single())
    }

    @Test fun equalTimeDifferentPayloadConvergesToServerWithoutInventingAReadingEdit() = runBlocking {
        val d = Device(); val book = d.book(at = 100); val word = d.word(book, 100); val server = Server()
        server.push(listOf(SyncPayloadCodec.progressRecord(book.copy(chapterIndex = 0, progress = .1f)),
            SyncPayloadCodec.savedWordRecord(word.copy(meaning = "server tie"))))
        d.coordinator(server).sync()
        assertTrue(d.state.readOutbox().isEmpty())
        assertEquals(100L, d.library.loadBooks().single().progressUpdatedAt)
        assertEquals(.1f, d.library.loadBooks().single().progress, .000001f)
        assertEquals("server tie", d.vocabulary.load().single().meaning)
    }

    @Test fun partialCleanupRestartRetriesOnlyFailedOwnerWithOriginalCutoffAndIsIdempotent() = runBlocking {
        val d = Device(); val book = d.book(); d.word(book)
        var attempts = 0
        val flaky = object : BookScopedStore {
            override val storeId = "fixture-owner"
            override fun storageRoots() = emptyList<File>()
            override suspend fun deleteBookData(book: Book) { if (++attempts == 1) throw IOException("one failure") }
        }
        val partial = d.deletion().delete(book, d.owners() + flaky)
        assertEquals(setOf("fixture-owner"), partial.failedStoreIds)
        val restarted = Device(d.root)
        val complete = restarted.deletion(9999).delete(book, restarted.owners() + flaky, partial)
        assertTrue(complete.isComplete); assertEquals(2, attempts)
        assertTrue(restarted.state.readDeletionFacts().all { it.updatedAt == 300L })
        assertEquals(300L, restarted.state.deletionCutoff(book.id, book.addedAt))
        assertTrue(restarted.deletion(20000).delete(book, restarted.owners() + flaky, complete).isComplete)
        assertEquals(2, attempts); assertTrue(restarted.vocabulary.load().isEmpty())
    }
}
