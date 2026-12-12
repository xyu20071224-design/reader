package com.linguareader.desktop

import com.linguareader.shared.app.AppContext
import com.linguareader.shared.data.Book
import com.linguareader.shared.data.LibraryRepository
import com.linguareader.shared.tts.TtsCacheKey
import com.linguareader.shared.tts.TtsChapter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.UUID
import kotlin.coroutines.resumeWithException

/** One worker runs per profile. Closing the UI leaves unfinished work queued on disk. */
internal class DesktopChapterDownloads(
    val store: DesktopSavedChapters,
    private val library: LibraryRepository,
    context: AppContext,
    parentScope: CoroutineScope
) {
    private val owner = library.profiles.dataDir
    private val prefs = context.prefs("cloud_tts")
    private val storagePrefs = context.prefs("desktop_saved_tts")
    private val characters = DesktopCharacterVoices(owner)
    private val scope = CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]))
    private val worker = workers.computeIfAbsent(owner.path) { Mutex() }
    private val mutations = Mutex()
    private val mutableItems = MutableStateFlow<Map<SavedChapterKey, SavedChapterItem>>(emptyMap())
    val items = mutableItems.asStateFlow()
    private val mutableError = MutableStateFlow<String?>(null)
    val error = mutableError.asStateFlow()
    private val mutableStorageError = MutableStateFlow<String?>(null)
    val storageError = mutableStorageError.asStateFlow()
    private val jobs = linkedMapOf<SavedChapterKey, Job>()
    private val changing = mutableSetOf<SavedChapterKey>()
    private val retiring = mutableSetOf<Pair<String, Long>>()
    private var recovered = false
    private var storageBlocked = false
    private var resumeFirst: SavedChapterKey? = null

    init {
        store.limitBytes = storagePrefs.getString(StorageLimitKey)?.toLongOrNull()?.takeIf { it > 0 }
        scope.launch {
            try {
                val inventory = worker.withLock { withContext(Dispatchers.IO) { store.recover() } }
                mutableItems.value = inventory.associateBy { it.key } + mutableItems.value
                storageBlocked = items.value.values.any { it.status == SavedChapterStatus.PAUSED_STORAGE }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutableError.value = "无法读取离线音频列表。"
            }
            recovered = true
            resumePending()
        }
    }

    suspend fun storage() = withContext(Dispatchers.IO) { store.storage() }

    fun setStorageLimit(bytes: Long?) {
        require(bytes == null || bytes > 0)
        scope.launch {
            mutableStorageError.value = null
            try {
                mutations.withLock {
                    withContext(Dispatchers.IO) {
                        storagePrefs.putString(StorageLimitKey, bytes?.toString().orEmpty())
                        store.limitBytes = bytes
                    }
                }
            } catch (failure: java.io.IOException) {
                mutableStorageError.value = "无法保存容量上限。请检查磁盘空间。"
            }
        }
    }

    suspend fun estimate(book: Book, indices: Set<Int>): Long? {
        val settings = DesktopCloudTtsSettings.fromPrefs(prefs)
        if (indices.isEmpty() || !settings.cacheable || library.profiles.dataDir != owner) return null
        val snapshot = items.value
        return withContext(Dispatchers.IO) {
            try {
                store.estimate(indices.sorted().map { index ->
                    val key = SavedChapterKey(book.id, index)
                    val chapter = loadDesktopTtsChapter(book, index)
                    ChapterEstimateSelection(
                        key, chapter, book.addedAt, configuration(settings, voices(book, chapter, settings)),
                        snapshot[key]?.rebuildId
                    )
                })
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }
    }

    fun resumePending() {
        val settings = DesktopCloudTtsSettings.fromPrefs(prefs)
        if (!recovered || storageBlocked || jobs.isNotEmpty() || !settings.cacheable ||
            library.profiles.dataDir != owner) return
        val next = items.value.values.asSequence().filter {
            it.status == SavedChapterStatus.QUEUED && it.key !in changing && (it.key.bookId to it.addedAt) !in retiring
        }.minWithOrNull(compareBy<SavedChapterItem> { it.key != resumeFirst }.thenBy { it.key.index })
        if (next != null) {
            if (next.key == resumeFirst) resumeFirst = null
            start(next, settings)
        }
    }

    fun enqueue(book: Book, indices: Collection<Int>, rebuild: Boolean = false) {
        if (library.profiles.dataDir != owner) return
        scope.launch {
            mutableError.value = null
            mutations.withLock {
                if ((book.id to book.addedAt) in retiring) return@withLock
                for (index in indices.distinct().sorted()) {
                    if (index !in book.chapters.indices) continue
                    val key = SavedChapterKey(book.id, index)
                    val old = items.value[key]?.takeIf { it.addedAt == book.addedAt }
                    if (key in jobs || (!rebuild && old?.status == SavedChapterStatus.READY) || !changing.add(key)) continue
                    try {
                        val rebuildId = if (rebuild) UUID.randomUUID().toString() else old?.rebuildId
                        val item = (old ?: SavedChapterItem(key, book.addedAt, SavedChapterStatus.QUEUED)).copy(
                            status = SavedChapterStatus.QUEUED, rebuildId = rebuildId, error = null)
                        withContext(Dispatchers.IO) {
                            library.profiles.requireActiveBook(book)
                            store.writeRequest(item)
                        }
                        put(item)
                        if (old?.status == SavedChapterStatus.PAUSED_STORAGE) {
                            resumeFirst = key
                            storageBlocked = false
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (paused: SavedChapterStoragePause) {
                        mutableError.value = paused.message
                    } catch (_: Exception) {
                        mutableError.value = "无法保存本章的下载任务。"
                    } finally {
                        changing.remove(key)
                    }
                }
            }
            resumePending()
        }
    }

    fun cancel(key: SavedChapterKey) = change(key) {
        val old = items.value[key] ?: return@change
        val item = withContext(Dispatchers.IO) {
            val current = store.item(key) ?: old
            if (current.status == SavedChapterStatus.READY) return@withContext current
            current.copy(status = SavedChapterStatus.PARTIAL, error = null).also(store::writeRequest)
        }
        put(item)
    }

    fun delete(key: SavedChapterKey) = change(key) {
        withContext(Dispatchers.IO) { store.delete(key) }
        mutableItems.value -= key
        resumeAfterClearingPause()
    }

    private fun change(key: SavedChapterKey, action: suspend () -> Unit) {
        if (!changing.add(key)) return
        scope.launch {
            mutableError.value = null
            try {
                mutations.withLock {
                    val member = items.value[key] ?: return@withLock
                    if ((key.bookId to member.addedAt) in retiring) return@withLock
                    jobs.remove(key)?.cancelAndJoin()
                    action()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutableError.value = "无法更新本章的离线音频。"
            } finally {
                changing.remove(key)
            }
        }
    }

    suspend fun beforeBookDeletion(book: Book) = mutations.withLock {
        retiring += book.id to book.addedAt
        fun belongsToBook(item: SavedChapterItem) = item.key.bookId == book.id && item.addedAt == book.addedAt
        val keys = jobs.keys.filter { key -> items.value[key]?.let(::belongsToBook) == true }
        val queued = keys.mapNotNull(jobs::remove)
        queued.forEach { it.cancel() }
        queued.forEach { it.join() }
        mutableItems.value = items.value.filterValues { !belongsToBook(it) }
        resumeAfterClearingPause()
    }

    fun close() = scope.cancel()

    private fun resumeAfterClearingPause() {
        if (storageBlocked && items.value.values.none { it.status == SavedChapterStatus.PAUSED_STORAGE }) {
            storageBlocked = false
            resumePending()
        }
    }

    private fun start(item: SavedChapterItem, settings: DesktopCloudTtsSettings) {
        val key = item.key
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                worker.withLock {
                    if (storageBlocked || owner != library.profiles.dataDir) return@withLock
                    put(item.copy(status = SavedChapterStatus.RUNNING))
                    try {
                        val book = library.loadBooks().firstOrNull { it.id == key.bookId && it.addedAt == item.addedAt }
                            ?: throw SavedChapterFailure("书籍已经移除或重新导入。")
                        val chapter = loadDesktopTtsChapter(book, key.index)
                        val voices = voices(book, chapter, settings)
                        val configuration = configuration(settings, voices)
                        val ready = store.generate(book, chapter, configuration, item.rebuildId,
                            synthesize = { part ->
                                if (library.profiles.dataDir != owner) throw CancellationException("Library profile changed")
                                val current = DesktopCloudTtsSettings.fromPrefs(prefs)
                                if (!current.cacheable || current.profileIdentity() != settings.profileIdentity()) {
                                    throw SavedChapterFailure("语音设置已变化，恢复原设置后可续传，或重建本章。")
                                }
                                render(current, part.text, voices[part.speaker])
                            },
                            onDraft = { progress -> scope.launch {
                                if (key !in changing && items.value[key]?.status == SavedChapterStatus.RUNNING) put(progress)
                            } })
                        put(ready)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        val paused = failure is SavedChapterStoragePause
                        if (paused) storageBlocked = true
                        val status = if (paused) SavedChapterStatus.PAUSED_STORAGE else SavedChapterStatus.FAILED
                        val reason = when (failure) {
                            is SavedChapterFailure, is SavedChapterStoragePause -> failure.message
                            else -> "生成未完成，可重试本章。"
                        }
                        val failed = withContext(Dispatchers.IO) {
                            val previous = runCatching { store.item(key) }.getOrNull() ?: item
                            val failedItem = previous.copy(status = status, error = reason)
                            try {
                                store.writeRequest(failedItem)
                            } catch (_: java.io.IOException) {
                                // The prior draft still describes the durable progress.
                            }
                            failedItem
                        }
                        put(failed)
                    }
                }
            } finally {
                jobs.remove(key)
                resumePending()
            }
        }
        jobs[key] = job
        job.start()
    }

    private fun put(item: SavedChapterItem) {
        mutableItems.value += item.key to item
    }

    private fun voices(
        book: Book,
        chapter: TtsChapter,
        settings: DesktopCloudTtsSettings
    ) = chapter.utterances.map { it.speaker }.distinct().associateWith {
        characters.voiceForSpeaker(book.id, it, settings.provider)
    }

    private fun configuration(settings: DesktopCloudTtsSettings, voices: Map<String, String?>) =
        TtsCacheKey.sha256Hex(buildString {
            append(settings.profileIdentity())
            voices.toSortedMap().forEach { (speaker, value) ->
                val voice = value.orEmpty()
                append(':').append(speaker.length).append(':').append(speaker)
                append(':').append(voice.length).append(':').append(voice)
            }
        })

    private suspend fun render(settings: DesktopCloudTtsSettings, text: String, voice: String?): ByteArray =
        suspendCancellableCoroutine { result ->
            val request = PlaybackRequest()
            result.invokeOnCancellation { runCatching(request::cancel) }
            Dispatchers.IO.dispatch(result.context) {
                if (request.cancelled) return@dispatch
                try {
                    result.resumeWith(Result.success(settings.synthesizeAudio(text, voice, request)))
                } catch (failure: Exception) {
                    result.resumeWithException(failure)
                }
            }
        }

    private companion object {
        const val StorageLimitKey = "limit_bytes"
        val workers = ConcurrentHashMap<String, Mutex>()
    }
}
