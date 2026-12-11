package com.linguareader.desktop

import com.linguareader.shared.app.AppContext
import com.linguareader.shared.data.Book
import com.linguareader.shared.data.LibraryRepository
import com.linguareader.shared.tts.TtsCacheKey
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
    private val characters = DesktopCharacterVoices(owner)
    private val scope = CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]))
    private val worker = workers.computeIfAbsent(owner.path) { Mutex() }
    private val mutations = Mutex()
    private val mutableItems = MutableStateFlow<Map<SavedChapterKey, SavedChapterItem>>(emptyMap())
    val items = mutableItems.asStateFlow()
    private val mutableError = MutableStateFlow<String?>(null)
    val error = mutableError.asStateFlow()
    private val jobs = linkedMapOf<SavedChapterKey, Job>()
    private val changing = mutableSetOf<SavedChapterKey>()
    private val retiring = mutableSetOf<Pair<String, Long>>()

    init {
        scope.launch {
            try {
                val recovered = worker.withLock { withContext(Dispatchers.IO) { store.inventory() } }
                mutableItems.value = recovered.associateBy { it.key } + mutableItems.value
                resumePending()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutableError.value = "无法读取离线音频列表。"
            }
        }
    }

    fun resumePending() {
        val settings = DesktopCloudTtsSettings.fromPrefs(prefs)
        if (!settings.cacheable || library.profiles.dataDir != owner) return
        for (item in items.value.values) {
            if (item.status == SavedChapterStatus.QUEUED && item.key !in changing && item.key !in jobs &&
                (item.key.bookId to item.addedAt) !in retiring) {
                start(item, settings)
            }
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
                    } catch (cancelled: CancellationException) {
                        throw cancelled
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
    }

    fun close() = scope.cancel()

    private fun start(item: SavedChapterItem, settings: DesktopCloudTtsSettings) {
        val key = item.key
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                worker.withLock {
                    if (owner != library.profiles.dataDir) return@withLock
                    put(item.copy(status = SavedChapterStatus.RUNNING))
                    try {
                        val book = library.loadBooks().firstOrNull { it.id == key.bookId && it.addedAt == item.addedAt }
                            ?: throw SavedChapterFailure("书籍已经移除或重新导入。")
                        val chapter = loadDesktopTtsChapter(book, key.index)
                        val voices = chapter.utterances.map { it.speaker }.distinct().associateWith {
                            characters.voiceForSpeaker(book.id, it, settings.provider)
                        }
                        val configuration = TtsCacheKey.sha256Hex(buildString {
                            append(settings.profileIdentity())
                            voices.toSortedMap().forEach { (speaker, value) ->
                                val voice = value.orEmpty()
                                append(':').append(speaker.length).append(':').append(speaker)
                                append(':').append(voice.length).append(':').append(voice)
                            }
                        })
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
                        val reason = (failure as? SavedChapterFailure)?.message ?: "生成未完成，可重试本章。"
                        val failed = withContext(Dispatchers.IO) {
                            val previous = runCatching { store.item(key) }.getOrNull() ?: item
                            val failedItem = previous.copy(status = SavedChapterStatus.FAILED, error = reason)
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
            }
        }
        jobs[key] = job
        job.start()
    }

    private fun put(item: SavedChapterItem) {
        mutableItems.value += item.key to item
    }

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
        val workers = ConcurrentHashMap<String, Mutex>()
    }
}
