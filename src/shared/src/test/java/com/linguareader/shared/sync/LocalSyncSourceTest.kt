package com.linguareader.shared.sync

import com.linguareader.shared.app.AppContext
import com.linguareader.shared.app.PreferencesStore
import com.linguareader.shared.data.Book
import com.linguareader.shared.data.Chapter
import com.linguareader.shared.data.LibraryRepository
import com.linguareader.shared.data.SavedWord
import com.linguareader.shared.data.VocabularyRepository
import com.linguareader.shared.data.replaceFileAtomically
import com.linguareader.shared.importer.TextImporter
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.io.File
import java.io.IOException
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * 应用级（数据层）双设备收敛：真实 LibraryRepository/VocabularyRepository + 真实落盘 + 假服务端。
 * 验证 LocalSyncSource 的 snapshot/apply 与 SyncCoordinator 的水位配合。
 */
class LocalSyncSourceTest {

    private val tempRoots = mutableListOf<File>()

    @AfterTest
    fun cleanup() {
        tempRoots.forEach { it.deleteRecursively() }
    }

    private class MemoryPrefs : PreferencesStore {
        private val values = LinkedHashMap<String, String>()
        override fun getString(key: String): String? = values[key]
        override fun putString(key: String, value: String) {
            values[key] = value
        }
    }

    private class TestAppContext(override val filesDir: File) : AppContext {
        private val stores = HashMap<String, PreferencesStore>()
        override fun prefs(name: String): PreferencesStore = stores.getOrPut(name) { MemoryPrefs() }
    }

    private class FakeServerApi : SyncApi {
        val server = LinkedHashMap<String, SyncRecord>()
        var seq = 0L
        private var tokenValue = ""
        val token: String get() = tokenValue

        override suspend fun login(username: String, password: String): String {
            tokenValue = "tok"
            return tokenValue
        }

        override fun setToken(token: String) {
            tokenValue = token
        }

        override suspend fun fullState(): PullPage = PullPage(server.values.toList(), seq, false)

        override suspend fun pull(since: Long, limit: Int): PullPage {
            val changed = server.values.filter { it.serverSeq > since }
            return PullPage(changed, changed.maxOfOrNull { it.serverSeq } ?: since, false)
        }

        override suspend fun push(records: List<SyncRecord>): PushResult {
            val applied = mutableListOf<SyncRecord>()
            val conflicts = mutableListOf<SyncRecord>()
            for (record in records) {
                val current = server[record.key]
                if (current == null || record.updatedAt > current.updatedAt) {
                    seq += 1
                    val stored = record.copy(serverSeq = seq)
                    server[record.key] = stored
                    applied.add(stored)
                } else {
                    conflicts.add(current)
                }
            }
            return PushResult(applied, conflicts, seq)
        }
    }

    private class Device(val library: LibraryRepository, val vocabulary: VocabularyRepository, val coordinator: SyncCoordinator)

    private fun device(api: FakeServerApi): Device {
        val root = File(System.getProperty("java.io.tmpdir"), "lr-device-" + System.nanoTime())
        root.mkdirs()
        tempRoots.add(root)
        val context = TestAppContext(root)
        val library = LibraryRepository(context)
        val vocabulary = VocabularyRepository(context)
        val source = LocalSyncSource(library, vocabulary)
        val coordinator = SyncCoordinator(api, source, FileSyncStateStore(File(root, "sync")), InMemorySecretStore(), clock = { 1_000_000L })
        return Device(library, vocabulary, coordinator)
    }

    private suspend fun seedBook(device: Device, chapterIndex: Int, progress: Float, updatedAt: Long) {
        val dir = File(device.library.booksDir, "book-1").apply { mkdirs() }
        device.library.registerImportedBook(
            Book(
                id = "book-1",
                title = "The Lantern Library",
                author = "Ada",
                extractedDir = dir.absolutePath,
                coverRelativePath = null,
                chapters = listOf(Chapter("One", "one.xhtml")),
                addedAt = 1L,
                chapterIndex = chapterIndex,
                progress = progress,
                progressUpdatedAt = updatedAt
            )
        )
    }

    private suspend fun seedWord(device: Device, meaning: String, level: Int, updatedAt: Long) {
        device.vocabulary.upsert(
            SavedWord(
                id = "study", headword = "study", phonetic = "", meaning = meaning,
                sentence = "He studied hard.", bookId = "book-1", bookTitle = "The Lantern Library",
                chapterTitle = "One", addedAt = 50L, reviewLevel = level, updatedAt = updatedAt
            )
        )
    }

    @Test
    fun aPageOfWordsCommitsOnceAndReplayingItDoesNotRewriteTheFile() = runBlocking {
        val device = device(FakeServerApi())
        val home = tempRoots.single()
        var commits = 0
        val repository = VocabularyRepository(TestAppContext(home)) { temp, target ->
            replaceFileAtomically(temp, target)
            commits++
        }
        var reads = 0
        val state = object : SyncStateStore by InMemorySyncStateStore() {
            override fun readDeletionFacts(): List<SyncRecord> {
                reads++
                return emptyList()
            }
        }
        val source = LocalSyncSource(device.library, repository, state)
        val page = (1..48).map { n ->
            SyncPayloadCodec.savedWordRecord(SavedWord("item$n", "item$n", "", "meaning",
                sentence = "", bookId = "book", bookTitle = "", chapterTitle = "", addedAt = 1, updatedAt = 100))
        }
        source.apply(page)
        source.apply(page)
        assertEquals(page.map { it.id }.toSet(), repository.load().map { it.id }.toSet())
        println("48 words plus replay: commits=$commits factReads=$reads")
        assertEquals(1, commits, "one atomic replacement for all changed cards")
        assertTrue(reads <= 4, "deletion facts should be read per batch, not per card: $reads")
    }

    @Test
    fun malformedLaterRecordDoesNotCommitOnlyPartOfTheVocabularyPage() = runBlocking {
        val device = device(FakeServerApi())
        seedWord(device, "original", 2, 100)
        val original = device.vocabulary.load().single()
        val good = SyncPayloadCodec.savedWordRecord(original.copy(meaning = "new", updatedAt = 200))
        val broken = good.copy(id = "broken", payload = JSONObject())
        val source = LocalSyncSource(device.library, device.vocabulary)
        assertFailsWith<org.json.JSONException> { source.apply(listOf(good, broken)) }
        assertEquals(listOf(original), device.vocabulary.load())
        source.apply(listOf(good))
        assertEquals("new", device.vocabulary.load().single().meaning)
    }

    @Test
    fun progressAndVocabularyConvergeAcrossTwoRealDevices() = runBlocking {
        val api = FakeServerApi()
        val a = device(api)
        val b = device(api)

        seedBook(a, chapterIndex = 1, progress = 0.2f, updatedAt = 100)
        seedBook(b, chapterIndex = 5, progress = 0.6f, updatedAt = 200)
        seedWord(a, meaning = "n. 学习；研究", level = 0, updatedAt = 300)
        seedWord(b, meaning = "n. 学习", level = 3, updatedAt = 200)

        a.coordinator.sync()
        b.coordinator.sync()
        a.coordinator.sync()

        val bookA = a.library.loadBooks().single()
        val bookB = b.library.loadBooks().single()
        assertEquals(5, bookA.chapterIndex, "A 应接受 B 更晚的进度")
        assertEquals(200L, bookA.progressUpdatedAt)
        assertEquals(5, bookB.chapterIndex, "B 不应被 A 的旧进度回灌")

        val wordA = a.vocabulary.load().single()
        val wordB = b.vocabulary.load().single()
        assertEquals("n. 学习；研究", wordA.meaning, "文本取更晚的 A")
        assertEquals(3, wordA.reviewLevel, "复习等级取更大的 B")
        assertEquals(3, wordB.reviewLevel)
        assertEquals("n. 学习；研究", wordB.meaning)
    }

    @Test
    fun missingBookRestoresReadingAndListeningPositionsWhenImportedOfflineAfterRestart() = runBlocking {
        val api = FakeServerApi()
        val b = device(api)
        val a = device(api)
        val source = File(a.library.booksDir.parentFile, "reading.txt").apply {
            writeText("Chapter 1\nThe library was quiet.\n\nChapter 2\nThe lantern was still burning.\n\n" +
                "Chapter 3\nThey returned to the library. The clock struck two.")
        }
        val original = TextImporter(a.library.booksDir).import(source, "original")
        val remote = original.copy(title = "remote title", chapterIndex = 1, progress = .3f, pageIndex = 6,
            locusBlockIndex = 1, locusCharOffset = 11, ttsChapterIndex = 2, ttsSentenceIndex = 1, progressUpdatedAt = 200)
        api.push(listOf(SyncPayloadCodec.progressRecord(remote)))
        val report = b.coordinator.sync()
        assertEquals(1, report.downloaded)
        assertTrue(b.library.loadBooks().isEmpty())
        val restarted = LibraryRepository(TestAppContext(b.library.booksDir.parentFile))
        val downloaded = TextImporter(restarted.booksDir).import(source, "local import title")
        val restored = restarted.registerImportedBook(downloaded)
        val expected = downloaded.copy(
            chapterIndex = remote.chapterIndex, pageIndex = remote.pageIndex, progress = remote.progress,
            locusBlockIndex = remote.locusBlockIndex, locusCharOffset = remote.locusCharOffset, locusAnchor = remote.locusAnchor,
            ttsChapterIndex = remote.ttsChapterIndex, ttsSentenceIndex = remote.ttsSentenceIndex,
            progressUpdatedAt = remote.progressUpdatedAt
        )
        assertEquals(expected, restored)
        val persisted = restarted.loadBooks().single()
        assertEquals(expected, persisted)
        val readingChapter = File(persisted.extractedDir, persisted.chapters[persisted.chapterIndex].relativePath)
        val listeningChapter = File(persisted.extractedDir, persisted.chapters[persisted.ttsChapterIndex].relativePath)
        assertTrue("The lantern was still burning." in readingChapter.readText())
        assertTrue("They returned to the library." in listeningChapter.readText())
        val stale = SyncPayloadCodec.progressRecord(original.copy(progressUpdatedAt = 100))
        LocalSyncSource(restarted, b.vocabulary).apply(listOf(stale))
        assertEquals(expected, restarted.loadBooks().single())
        assertEquals(null, restarted.profiles.activeState().pendingProgress(original.id))
        assertEquals(0, b.coordinator.sync().uploaded)
    }

    private fun importedBook(library: LibraryRepository): Book {
        val dir = File(library.booksDir, "downloaded-book").apply { mkdirs() }
        return Book("downloaded-book", "local title", "", dir.absolutePath, null,
            listOf(Chapter("Local chapter", "local.xhtml")), addedAt = 1_000L)
    }

    @Test
    fun deletionBeforeImportDropsTheCachedPositionAndBlocksOldReplays() = runBlocking {
        val device = device(FakeServerApi())
        val book = importedBook(device.library)
        val source = LocalSyncSource(device.library, device.vocabulary)
        val record = SyncPayloadCodec.progressRecord(book.copy(pageIndex = 5, progressUpdatedAt = 100))
        source.apply(listOf(record))
        source.apply(listOf(DeletionFacts.create(SyncCollections.PROGRESS, book.id, book.id, 10, 150)))
        source.apply(listOf(record))
        assertEquals(book, device.library.registerImportedBook(book))
    }

    @Test
    fun olderCachedOrReplayedPositionPreservesNewerLocalPosition() = runBlocking {
        val device = device(FakeServerApi())
        val book = importedBook(device.library)
        val source = LocalSyncSource(device.library, device.vocabulary)
        val record = SyncPayloadCodec.progressRecord(book.copy(pageIndex = 5, progressUpdatedAt = 100))
        source.apply(listOf(record))
        val newer = book.copy(pageIndex = 10, progressUpdatedAt = 300)
        assertEquals(newer, device.library.registerImportedBook(newer))
        source.apply(listOf(record))
        assertEquals(newer, device.library.loadBooks().single())
    }

    @Test
    fun upgradedClientBackfillsProgressThatAnOlderCursorAlreadySkipped() = runBlocking {
        val api = FakeServerApi()
        val device = device(api)
        val book = importedBook(device.library)
        val remote = book.copy(pageIndex = 4, progressUpdatedAt = 100)
        val seq = api.push(listOf(SyncPayloadCodec.progressRecord(remote))).nextSeq
        val syncDir = File(device.library.booksDir.parentFile, "sync").apply { mkdirs() }
        File(syncDir, "cursor.json").writeText(JSONObject().put("cursor", seq).toString())
        File(syncDir, "synced.json").writeText(JSONObject().put("progress/" + book.id, 100).toString())

        assertEquals(1, device.coordinator.sync().downloaded)
        assertEquals(remote, device.library.registerImportedBook(book))
        assertEquals(0, device.coordinator.sync().downloaded)
    }

    @Test
    fun switchedAccountCannotConsumePriorAccountsPositionOrRegisterAnInFlightImport() = runBlocking {
        val device = device(FakeServerApi())
        val profiles = device.library.profiles
        val first = SyncProfiles.identity(SyncSettings(serverUrl = "https://example.test", username = "first"))!!
        val second = SyncProfiles.identity(SyncSettings(serverUrl = "https://example.test", username = "second"))!!
        profiles.activate(first)
        val original = importedBook(device.library)
        val remote = original.copy(pageIndex = 8, progressUpdatedAt = 200)
        LocalSyncSource(device.library, device.vocabulary).apply(listOf(SyncPayloadCodec.progressRecord(remote)))

        profiles.activate(second)
        assertFailsWith<IOException> { device.library.registerImportedBook(original) }
        val newImport = importedBook(device.library)
        assertEquals(newImport, device.library.registerImportedBook(newImport))
        profiles.activate(first)
        assertEquals(remote, device.library.registerImportedBook(original))
    }

    @Test
    fun waterMarkStopsRepushingUnchangedData() = runBlocking {
        val api = FakeServerApi()
        val a = device(api)
        seedBook(a, chapterIndex = 2, progress = 0.4f, updatedAt = 100)
        seedWord(a, meaning = "n. 学习", level = 1, updatedAt = 100)

        a.coordinator.sync()
        val serverAfterFirst = api.server.size
        a.coordinator.sync()

        assertEquals(2, serverAfterFirst)
        assertEquals(2, api.server.size, "第二次同步不应新增记录")
    }
}
