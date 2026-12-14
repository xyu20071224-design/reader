package com.linguareader.app.tts

import android.content.Context
import android.content.Intent
import android.text.format.Formatter
import androidx.core.content.ContextCompat
import com.linguareader.app.R
import com.linguareader.app.data.Book
import com.linguareader.app.data.LibraryRepository
import com.linguareader.app.packs.PackRepository
import com.linguareader.shared.sync.SyncProfiles
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal enum class OfflineChapterStatus { QUEUED, RUNNING, PARTIAL, READY, FAILED }

/** 已是本地化用户文案的失败（例如书籍变更、未配置引擎）；不经过异常类型映射。 */
internal class OfflineChapterNoticeException(message: String) : Exception(message)

/**
 * 按异常类型映射为用户可见的本地化失败原因。未知异常一律使用通用文案，
 * 不直接把底层/后端英文 `localizedMessage` 暴露到界面。
 */
internal fun offlineChapterErrorText(context: Context, error: Throwable): String = when (error) {
    is SavedTtsSpaceException -> when {
        error.additionalBytes > 0 -> context.getString(
            R.string.offline_chapter_space,
            Formatter.formatFileSize(context, error.additionalBytes)
        )
        error.quotaExceeded -> context.getString(R.string.offline_chapter_quota_full)
        else -> context.getString(R.string.offline_chapter_storage_full)
    }
    is SavedVoiceChangedException -> context.getString(R.string.offline_chapter_voice_changed)
    is PackVoiceUnavailableException -> context.getString(R.string.offline_chapter_voice_unavailable)
    is SavedTtsNoSpeechException -> context.getString(R.string.offline_chapter_no_speech)
    is OfflineChapterNoticeException -> error.message?.takeIf { it.isNotBlank() }
        ?: context.getString(R.string.offline_chapter_generation_error)
    else -> context.getString(R.string.offline_chapter_generation_error)
}

internal data class OfflineChapterItem(
    val bookId: String,
    val bookTitle: String,
    val chapterIndex: Int,
    val chapterTitle: String,
    val status: OfflineChapterStatus,
    val done: Int = 0,
    val total: Int = 0,
    val bytes: Long = 0,
    val canPlay: Boolean = false,
    val error: String? = null
)

/** Main-thread queue. Files and queued requests belong to the library that initiated the download. */
internal class OfflineChapterAudio private constructor(private val context: Context, internal val owner: File) {
    private data class Key(val book: String, val index: Int)
    private data class Request(val key: Key, val addedAt: Long, var rebuild: Boolean, var item: OfflineChapterItem)
    private val profiles = SyncProfiles.forFiles(context.filesDir)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val store = SavedTtsChapterStore(context)
    private val prefs = context.getSharedPreferences("offline_chapter_requests", Context.MODE_PRIVATE)
    private val requests = linkedMapOf<Key, Request>()
    private val removing = mutableSetOf<Key>()
    private val saved = linkedMapOf<Key, SavedTtsChapterInfo>()
    private val mutableItems = MutableStateFlow<List<OfflineChapterItem>>(emptyList())
    val items = mutableItems.asStateFlow()
    private var activeRequest: Request? = null
    private val activeKey: Key? get() = activeRequest?.key
    private var activeJob: Job? = null
    private var refreshVersion = 0L

    init {
        val persisted = runCatching { JSONArray(prefs.getString(owner.path, "[]")) }.getOrDefault(JSONArray())
        for (i in 0 until persisted.length()) {
            val j = persisted.optJSONObject(i) ?: continue
            val key = Key(j.optString("book"), j.optInt("index", -1))
            if (key.book.isBlank() || key.index < 0) continue
            val state = when (j.optString("status")) {
                "FAILED" -> OfflineChapterStatus.FAILED
                "PARTIAL" -> OfflineChapterStatus.PARTIAL
                else -> OfflineChapterStatus.QUEUED
            }
            val item = OfflineChapterItem(key.book, j.optString("title"), key.index, j.optString("chapter"), state,
                error = j.optString("error").takeIf(String::isNotEmpty))
            requests[key] = Request(key, j.optLong("added"), j.optBoolean("rebuild"), item)
        }
        publish()
    }

    fun canGenerate(): Boolean = CloudTtsSettings.load(context).let {
        it.networkAiEnabled && it.mode != TtsEngineMode.SYSTEM && it.isConfigured
    }

    /**
     * 播放源选择用：是否存在结构完整的已发布录音。当前章节文本是否匹配由 open()/readInventory
     * 校验；内容过期时仍先走离线源并给出缺音频提示，避免普通播放静默转为付费合成。
     */
    fun hasPublished(bookId: String, index: Int): Boolean = store.hasPublished(bookId, index)

    fun refresh() {
        if (!selected()) return
        val version = ++refreshVersion
        scope.launch {
            val stored = try {
                withContext(Dispatchers.IO) { readInventory() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("OfflineChapterAudio", "Could not refresh saved chapters", e)
                return@launch
            }
            if (version == refreshVersion) {
                saved.clear()
                stored.forEach { saved[Key(it.bookId, it.chapterIndex)] = it }
                publish()
            }
        }
        resumePending()
    }

    private suspend fun readInventory(): List<SavedTtsChapterInfo> {
        val rows = store.list()
        if (rows.none { it.ready }) return rows
        val books = LibraryRepository(context).loadBooks().associateBy { it.id }
        val extractor = TtsTextExtractor()
        return rows.map { row ->
            val book = books[row.bookId]
            if (!row.ready || book == null) return@map row
            val matches = row.chapterIndex in book.chapters.indices && runCatching {
                store.matchesContent(book.id, extractor.chapter(book, row.chapterIndex))
            }.getOrDefault(false)
            if (matches) row else row.copy(ready = false, done = 0)
        }
    }

    fun resumePending() {
        if (selected() && activeJob == null && requests.values.any { it.item.status == OfflineChapterStatus.QUEUED }) {
            startService()
        }
    }

    fun enqueue(book: Book, indices: List<Int>, rebuild: Boolean = false) {
        if (!owns(book)) return
        for (index in indices.distinct().filter { it in book.chapters.indices }) {
            val key = Key(book.id, index)
            val previous = requests[key]?.takeIf { it.addedAt == book.addedAt }
            if (key in removing || previous?.item?.status in setOf(OfflineChapterStatus.RUNNING, OfflineChapterStatus.QUEUED)) continue
            if (activeRequest?.let { it.key == key && it.addedAt != book.addedAt } == true) activeJob?.cancel()
            val chapter = book.chapters[index]
            requests[key] = Request(key, book.addedAt, rebuild || previous?.rebuild == true,
                OfflineChapterItem(book.id, book.title, index, chapter.title, OfflineChapterStatus.QUEUED))
        }
        persist()
        publish()
        if (requests.values.any { it.item.status == OfflineChapterStatus.QUEUED }) startService()
    }

    fun play(book: Book, index: Int) {
        if (owns(book) && index in book.chapters.indices) TtsPlaybackController.playOfflineChapter(context, book, index)
    }

    fun cancel(bookId: String, index: Int) {
        if (!selected()) return
        val key = Key(bookId, index)
        val r = requests[key] ?: return
        r.item = r.item.copy(status = OfflineChapterStatus.PARTIAL, error = null)
        if (key == activeKey) activeJob?.cancel()
        persist()
        publish()
    }

    fun remove(bookId: String, index: Int) {
        if (!selected()) return
        val key = Key(bookId, index)
        if (!removing.add(key)) return
        val running = activeJob.takeIf { activeKey == key }
        val original = requests.remove(key)
        running?.cancel()
        persist()
        scope.launch {
            try {
                running?.join()
                withContext(Dispatchers.IO) { store.delete(bookId, index) }
                saved.remove(key)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val previous = original?.item ?: items.value.firstOrNull { it.bookId == bookId && it.chapterIndex == index }
                if (previous != null) {
                    requests[key] = Request(key, original?.addedAt ?: 0, false, previous.copy(
                        status = OfflineChapterStatus.FAILED, error = context.getString(R.string.offline_chapter_delete_error)))
                    persist()
                }
            } finally {
                removing.remove(key)
                refresh()
                publish()
            }
        }
    }

    suspend fun beforeBookDeletion(book: Book) {
        if (!owns(book)) return
        requests.entries.removeAll { it.key.book == book.id && it.value.addedAt == book.addedAt }
        persist()
        if (activeRequest?.let { it.key.book == book.id && it.addedAt == book.addedAt } == true) activeJob?.cancelAndJoin()
        publish()
    }

    private fun selected(): Boolean = current === this && profiles.dataDir == owner
    private fun owns(book: Book): Boolean = selected() && profiles.dataDirForBook(book).let { it == null || it == owner }

    private fun startService() {
        try {
            ContextCompat.startForegroundService(context, Intent(context, ChapterAudioDownloadService::class.java)
                .putExtra(ChapterAudioDownloadService.OWNER, owner.path))
        } catch (e: IllegalStateException) {
            // Android may defer a foreground start while the app is backgrounded; retry on its next visible refresh.
        }
    }

    internal suspend fun drain() = coroutineScope {
        while (selected()) {
            val r = requests.values.firstOrNull { it.item.status == OfflineChapterStatus.QUEUED && it.key !in removing } ?: break
            activeRequest = r
            val job = launch(start = CoroutineStart.LAZY) {
                r.item = r.item.copy(status = OfflineChapterStatus.RUNNING, error = null)
                publish()
                try {
                    val result = withContext(Dispatchers.IO) {
                        val book = LibraryRepository(context).loadBooks().firstOrNull { it.id == r.key.book && it.addedAt == r.addedAt && owns(it) }
                            ?: throw OfflineChapterNoticeException(context.getString(R.string.offline_chapter_book_changed))
                        generate(book, r.key.index, r.rebuild) { done, total ->
                            scope.launch {
                                if (requests[r.key] === r && r.item.status == OfflineChapterStatus.RUNNING) {
                                    // The draft and its voice snapshot are durable before the first progress callback.
                                    if (r.rebuild) {
                                        r.rebuild = false
                                        persist()
                                    }
                                    r.item = r.item.copy(done = done, total = total)
                                    publish()
                                }
                            }
                        }
                    }
                    if (requests[r.key] === r && r.item.status == OfflineChapterStatus.RUNNING) {
                        refreshVersion++
                        saved[r.key] = result
                        requests.remove(r.key)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (requests[r.key] === r) r.item = r.item.copy(status = OfflineChapterStatus.FAILED,
                        error = offlineChapterErrorText(context, e))
                    if (e !is SavedTtsSpaceException && e !is SavedVoiceChangedException &&
                        e !is PackVoiceUnavailableException && e !is SavedTtsNoSpeechException && e !is OfflineChapterNoticeException) {
                        android.util.Log.w("OfflineChapterAudio", "Offline chapter save failed", e)
                    }
                } finally {
                    if (requests[r.key] === r && r.item.status == OfflineChapterStatus.RUNNING) {
                        r.item = r.item.copy(status = OfflineChapterStatus.QUEUED)
                    }
                    persist()
                    publish()
                    if (requests[r.key] === r && r.item.status in setOf(OfflineChapterStatus.FAILED, OfflineChapterStatus.PARTIAL)) {
                        refresh()
                    }
                }
            }
            activeJob = job
            try { job.start(); job.join() } finally { activeJob = null; activeRequest = null }
        }
    }

    private suspend fun generate(book: Book, index: Int, rebuild: Boolean, progress: (Int, Int) -> Unit): SavedTtsChapterInfo {
        var chapter = TtsTextExtractor().chapter(book, index)
        if (!rebuild) store.completedVersion(book.id, chapter)?.let { return it }
        val settings = CloudTtsSettings.load(context)
        val backend = configuredCloudBackend(context, settings)
            ?: throw OfflineChapterNoticeException(context.getString(R.string.offline_chapter_engine_required))
        val useMap = MultiVoiceSupport.multiVoiceActive(settings)
        val map = if (useMap) {
            val tags = MultiVoiceSupport.speakerTagRepository(context).cachedSpeakers(book.id, index, chapter.sentenceCount, book)
            if (tags != null) chapter = chapter.withSpeakers(tags)
            val maps = MultiVoiceSupport.voiceMapRepository(context)
            val voices = MultiVoiceSupport.library(context, settings)
            profiles.withSelectedLibrary(owner) {
                maps.ensureFor(book.id, voices, MultiVoiceSupport.NARRATOR_LANGUAGES,
                    MultiVoiceSupport.reservedVoices(settings), observedCharacters = MultiVoiceSupport.observedCharacters(chapter),
                    preferredNarrators = MultiVoiceSupport.mimoNarrators(settings))
            }
        } else null
        val packs = PackRepository(context)
        val tag = VoiceLibraryLoader.engineKey(settings)
        return store.save(book, chapter, backend, tag, { segment ->
            val selection = chapterVoiceSelection(settings, map, segment.speaker, segment.text) { packs.packVoiceSample(it) != null }
            selection.voiceId?.takeIf { it.isNotBlank() } ?: backend.voiceFor(segment.text)
        }, settings.cacheLimitMb.toLong() * 1024 * 1024, rebuild, progress)
    }

    private fun persist() {
        if (current !== this && current?.owner == owner) return
        val array = JSONArray()
        requests.values.forEach { r ->
            val i = r.item
            array.put(JSONObject().put("book", i.bookId).put("title", i.bookTitle).put("index", i.chapterIndex)
                .put("chapter", i.chapterTitle).put("added", r.addedAt).put("rebuild", r.rebuild)
                .put("status", i.status.name).put("error", i.error.orEmpty()))
        }
        prefs.edit().putString(owner.path, array.toString()).apply()
    }

    private fun publish() {
        val merged = saved.mapValues { (_, s) ->
            OfflineChapterItem(s.bookId, s.bookTitle, s.chapterIndex, s.chapterTitle,
                if (s.ready) OfflineChapterStatus.READY else OfflineChapterStatus.PARTIAL,
                s.done, s.total, s.bytes, s.ready)
        }.toMutableMap()
        for ((key, r) in requests) {
            val s = saved[key]
            merged[key] = r.item.copy(done = if (r.item.total > 0) r.item.done else s?.done ?: 0,
                total = r.item.total.takeIf { it > 0 } ?: s?.total ?: 0, bytes = s?.bytes ?: 0, canPlay = s?.ready == true)
        }
        mutableItems.value = merged.values.sortedWith(compareBy({ it.bookTitle }, { it.chapterIndex }))
    }

    companion object {
        @Volatile private var current: OfflineChapterAudio? = null
        @Synchronized fun get(context: Context): OfflineChapterAudio {
            val app = context.applicationContext
            val owner = SyncProfiles.forFiles(app.filesDir).dataDir
            return current?.takeIf { it.context === app && it.owner == owner } ?: run {
                current?.activeJob?.cancel()
                current?.scope?.cancel()
                OfflineChapterAudio(app, owner).also { current = it }
            }
        }
    }
}
