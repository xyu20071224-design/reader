package com.linguareader.app.tts

import com.linguareader.app.packs.hasCurrentAudio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.linguareader.app.MainActivity
import com.linguareader.app.R
import com.linguareader.app.data.Book
import com.linguareader.app.data.LibraryRepository
import com.linguareader.shared.sync.SyncProfiles
import com.linguareader.shared.tts.ProsodyConfiguration
import com.linguareader.shared.tts.ProsodyPlanner
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Collections

/**
 * Foreground media service — a thin Android shell around [TtsPlaybackEngine].
 *
 * Keeps only the Android-specific concerns: the foreground notification, the
 * media session, intent routing, the IO-backed chapter extractor and the
 * versioned progress persistence. The sentence queue and all playback state
 * live in the pure [TtsPlaybackEngine], which is unit-tested in isolation.
 */
class TtsPlaybackService : Service() {
    private val scope = CoroutineScope(
    SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, _ ->
        // 兜底：章节抽取（extractor.chapter）里 Jsoup.parse(File) 会在章节文件
        // 缺失/损坏时抛 IOException。别让前台服务进程因此崩掉——停掉这次播放即可，
        // 下次点开书时用户自会看到章节坏了的提示。
        stopSelf()
    }
)
    private val saveScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** Multi-voice M2: background speaker tagging, never on the playback path. */
    private val tagScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val extractor = TtsTextExtractor()
    // Cloud playback may refine its cached speaker tags. Offline coverage uses the local parser.
    private val offlineExtractor = TtsTextExtractor()
    private data class OfflineChapter(val generation: Int, val bookId: String, val index: Int, val recording: SavedTtsChapterAudio?)
    private val offlineMutex = Mutex()
    private var offlineChapter: OfflineChapter? = null
    private val repository by lazy { LibraryRepository(applicationContext) }
    private val profiles by lazy { SyncProfiles.forFiles(filesDir) }
    private val voicePacks by lazy { com.linguareader.app.packs.PackRepository(applicationContext) }
    private val voiceResourceGeneration = java.util.concurrent.atomic.AtomicLong()
    private val speakerTags by lazy { MultiVoiceSupport.speakerTagRepository(applicationContext) }
    /** Multi-voice M3: per-book character → voice mapping. */
    private val voiceMaps by lazy { MultiVoiceSupport.voiceMapRepository(applicationContext) }

    /** Mapping of the book being listened to; null = single-voice playback. */
    @Volatile
    private var activeVoiceMap: BookVoiceMap? = null

    /**
     * Settings snapshot for voice resolution. Reading SharedPreferences (and
     * decrypting the stored keys) for every sentence would be wasteful, so the
     * snapshot is cached and dropped on ACTION_RECONFIGURE, which is exactly
     * what the settings sheet sends after a change.
     */
    @Volatile
    private var cachedVoiceSettings: CloudTtsSettings? = null
    @Volatile
    private var voiceSettingsVersion = 0
    /**
     * Chapters whose speaker tags were already resolved this session
     * (book, chapter, settings revision). The engine reloads the chapter for every single
     * sentence, so without this the cache would be re-read - and a failed
     * request re-issued - once per sentence.
     */
    private val resolvedTagChapters: MutableSet<Triple<String, Int, Int>> =
        Collections.synchronizedSet(mutableSetOf())
    private val chapterVoiceMutex = Mutex()

    private var mediaSession: MediaSession? = null
    private var isForeground = false
    private var lastStartId = 0
    private var allowAudioPackRegeneration = false

    @Volatile
    private var progressWriteVersion = 0

    /** Serializes the version-check + disk write into one critical section. */
    private val progressWriteMutex = Mutex()
    /** Guarded by progressWriteMutex; one visible warning per consecutive failure streak. */
    private var progressSaveFailed = false

    /** BUG-009: bumped on every handlePlay/stopPlayback; stale async chapter
     *  queries compare against it before starting playback. */
    @Volatile
    private var playGeneration = 0
    private var pendingPlay: Book? = null
    private var playbackLibrary: File? = null

    private val engine: TtsPlaybackEngine by lazy {
        TtsPlaybackEngine(
            synthesizerFactory = { listener ->
                // The pre-generation path inside the cloud synthesizer must
                // resolve voices exactly like the playback path, or cached audio
                // would sit under a voice nobody asks for.
                TtsSynthesizerFactory.create(applicationContext, listener, ::resolveVoice)
            },
            chapterLoader = ::loadChapterForPlayback,
            hasOfflineAudio = { id -> voicePacks.registry().hasCurrentAudio(id) },
            offlineSynthesizerFactory = ::offlinePlayer,
            hasSavedChapter = { id, index -> OfflineChapterAudio.get(this).hasPublished(id, index) },
            isSystemEngine = { it is SystemTtsSynthesizer },
            // BUG-001: the engine's last resort — a real system engine, never
            // the settings factory (which would recreate the broken cloud one).
            fallbackSynthesizerFactory = { listener ->
                SystemTtsSynthesizer(applicationContext, listener)
            },
            onChapterRequest = { chapter -> _chapterRequests.tryEmit(chapter) },
            onBookSwitched = {
                extractor.clear()
                offlineExtractor.clear()
                resolvedTagChapters.clear()
                // The mapping is per book; never let the old one leak into the
                // new book while its own mapping is still loading.
                activeVoiceMap = null
            },
            onProgressSave = { book, chapter, sentence ->
                saveProgressNow(book, chapter, sentence)
            },
            onState = { s ->
                if (companionInstance === this) {
                    _state.value = s
                    updateMediaSession()
                    updateNotification()
                }
            },
            voiceForSpeaker = ::resolveVoice,
            dispatcher = Dispatchers.Main.immediate,
            readerLoadedChapterFor = { id ->
                readerChapterByBook?.takeIf { it.first == id }?.second
            }
        )
    }

    override fun onCreate() {
        super.onCreate()
        companionInstance = this
        createNotificationChannel()
        mediaSession = MediaSession(this, "LinguaReaderTts").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = resume()
                override fun onPause() = pause()
                override fun onSkipToNext() = nextSentence()
                override fun onSkipToPrevious() = previousSentence()
                override fun onStop() = stopPlayback()
            })
            isActive = false
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        // PLAY and STANDBY are delivered via ContextCompat.startForegroundService.
        // The framework requires startForeground() soon after, or it kills the
        // service, so satisfy the foreground contract up front on every
        // startForeground entry point instead of relying on the happy path.
        when (intent?.action) {
            ACTION_PLAY, ACTION_STANDBY -> ensureForeground()
        }
        when (intent?.action) {
            ACTION_PLAY -> handlePlay(intent)
            ACTION_STANDBY -> handleStandby(intent)
            ACTION_TOGGLE -> if (engine.isPlaying) pause() else resume()
            ACTION_PAUSE -> pause()
            ACTION_RESUME -> resume()
            ACTION_MISSING_AUDIO -> {
                if (intent.getBooleanExtra(EXTRA_USE_SYSTEM, true) || configuredCloudAvailable()) {
                    engine.resumeMissingAudio(intent.getBooleanExtra(EXTRA_USE_SYSTEM, true))
                }
            }
            ACTION_NEXT -> nextSentence()
            ACTION_PREVIOUS -> previousSentence()
            ACTION_STOP -> stopPlayback()
            ACTION_RATE -> intent.getFloatExtra(EXTRA_RATE, engine.currentSpeechRate).let(::setRate)
            ACTION_PROSODY -> applySavedProsody(allowRegeneration = intent.getBooleanExtra(EXTRA_ALLOW_PACK_REGENERATION, false))
            ACTION_RECONFIGURE -> {
                voicePacks.reload()
                PackVoiceFallbackMonitor.clear()
                allowAudioPackRegeneration = false
                reconfigureVoices(ProsodyConfiguration(
                    policy = ProsodyPlanner.Policy(mode = ProsodySettings.mode(this))
                ))
            }
            ACTION_CACHE_BOOK -> engine.cacheWholeBook()
        }
        return START_NOT_STICKY
    }

    private fun reconfigureVoices(configuration: ProsodyConfiguration? = null) {
        cachedVoiceSettings = null
        voiceSettingsVersion++
        resolvedTagChapters.clear()
        activeVoiceMap = null
        engine.currentBook?.let { refreshVoiceMap(it) }
        engine.reconfigure(configuration)
    }

    private fun belongsToActiveLibrary(book: Book): Boolean {
        val owner = profiles.dataDirForBook(book)
        return owner == null || owner == profiles.dataDir
    }

    private fun requestedBook(intent: Intent): Book? {
        val json = intent.getStringExtra(EXTRA_BOOK_JSON)
        val book = json?.let { runCatching { Book.fromJson(JSONObject(it)) }.getOrNull() }
        val active = profiles.dataDir
        val owner = book?.let(profiles::dataDirForBook)
        if (book != null && (owner == null || owner == active)) {
            if (playbackLibrary != null && playbackLibrary != active) {
                // stopService can still be pending when the next account starts the same book.
                tagScope.coroutineContext.cancelChildren()
                engine.stop()
                engine.reconfigure()
            }
            playbackLibrary = active
            return book
        }
        // A delayed command from the previous account must leave a newer session alone.
        if (engine.currentBook?.let(::belongsToActiveLibrary) != true &&
            pendingPlay?.let(::belongsToActiveLibrary) != true) {
            stopPlayback()
        }
        return null
    }

    private fun handleStandby(intent: Intent) {
        val newBook = requestedBook(intent) ?: return
        playGeneration++
        pendingPlay = null
        val requestedChapter = intent.getIntExtra(EXTRA_CHAPTER, 0)
        PackVoiceFallbackMonitor.clear()
        applySavedProsody(newBook.id)
        engine.startStandby(newBook, requestedChapter)
        refreshVoiceMap(newBook)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTaskRemoved(rootIntent: Intent?) {
        stopPlayback()
    }

    override fun onDestroy() {
        engine.shutdown()
        // Reset the process-wide static state too, so the reader never shows a
        // listening bar for a service that no longer exists.
        if (companionInstance === this) {
            _state.value = TtsPlaybackState()
            PackVoiceFallbackMonitor.clear()
            companionInstance = null
        }
        mediaSession?.isActive = false
        mediaSession?.release()
        mediaSession = null
        scope.cancel()
        tagScope.cancel()
        super.onDestroy()
    }

    // ── Multi-voice speaker tagging (M2) ─────────────────────────────────

    private suspend fun loadChapterForPlayback(book: Book, index: Int): TtsChapter =
        withContext(Dispatchers.IO) {
            chapterVoiceMutex.withLock {
                if (engine.usesOfflineVoices) {
                    return@withLock savedRecording(book, index)?.chapter ?: offlineExtractor.chapter(book, index)
                }
                val loaded = extractor.chapter(book, index)
                val key = Triple(book.id, index, voiceSettingsVersion)
                if (key in resolvedTagChapters) return@withLock loaded
                val settings = voiceSettings()
                val cached = speakerTags.cachedSpeakers(book.id, index, loaded.sentenceCount, book)
                if (cached != null) extractor.applySpeakers(book.id, index, cached)
                val chapter = if (cached == null) loaded else loaded.withSpeakers(cached)
                // Resolve local MiMo voices before the first slice is queued.
                // Optional LLM refinement starts after this and never delays playback.
                if (settings.mode == TtsEngineMode.MIMO && multiVoiceRequested(settings)) {
                    updateVoiceMap(book, settings, MultiVoiceSupport.observedCharacters(chapter))
                }
                resolvedTagChapters.add(key)
                if (cached == null) requestSpeakerTags(book, index, chapter)
                chapter
            }
        }

    /**
     * Requests LLM speaker tags for one chapter in the background.
     *
     * The result is written into the extractor cache and pushed into the
     * running engine, so the current chapter switches to per-character voices
     * mid-playback and later loads start already tagged. Every failure path
     * (disabled AI, no key, no roster, network error) simply leaves the
     * rule-layer tags in place.
     */
    private fun requestSpeakerTags(book: Book, chapterIndex: Int, chapter: TtsChapter) {
        if (!multiVoiceRequested()) return
        tagScope.launch {
            val speakers = runCatching {
                speakerTags.tagChapter(
                    bookId = book.id,
                    book = book,
                    chapterIndex = chapterIndex,
                    chapterTitle = chapter.title,
                    blocks = chapter.blocks,
                    sentenceCount = chapter.sentenceCount
                )
            }.getOrNull() ?: return@launch
            extractor.applySpeakers(book.id, chapterIndex, speakers)
            engine.applySpeakerTags(book.id, chapterIndex, speakers)
            // Fresh tags mean fresh co-occurrence data for the assigner (M3);
            // existing assignments are kept, only new characters are added.
            refreshVoiceMap(book)
        }
    }

    /**
     * The M4 switch decides whether anything multi-voice runs at all; D2 limits
     * it to the cloud engines. With it off there are no tagging requests and no
     * voice assignment - playback is exactly the pre-M1 single-voice one plus
     * the manual narrator/dialogue overrides.
     */
    private fun multiVoiceRequested(settings: CloudTtsSettings = voiceSettings()): Boolean =
        MultiVoiceSupport.multiVoiceActive(
            settings,
            if (settings.mode == TtsEngineMode.SYSTEM) {
                MultiVoiceSupport.systemUsableVoiceCount(applicationContext)
            } else {
                0
            }
        )

    private fun voiceSettings(): CloudTtsSettings =
        cachedVoiceSettings ?: CloudTtsSettings.load(applicationContext).also {
            cachedVoiceSettings = it
        }

    // ── Multi-voice voice assignment (M3) ────────────────────────────────

    /**
     * Voice for one sentence, used by both the playback queue and the cloud
     * pre-generation path.
     *
     * Book assignments take precedence over narrator and dialogue defaults;
     * unavailable package samples fall through to the next available voice.
     */
    private fun resolveVoice(bookId: String, speaker: String, text: String): String? {
        val settings = voiceSettings()
        val map = activeVoiceMap?.takeIf { it.bookId == bookId }
        val result = chapterVoiceSelection(settings, map, speaker, text) { voicePacks.packVoiceSample(it) != null }
        PackVoiceFallbackMonitor.report(result)
        return result.voiceId
    }

    /**
     * Builds (or extends) the character → voice mapping for a book in the
     * background: refresh the engine voice library, then assign every character
     * the AI profile knows about. Locked entries and existing assignments are
     * preserved by [VoiceMapRepository]; any failure just leaves playback on the
     * M1 narrator/dialogue voices.
     */
    private fun refreshVoiceMap(book: Book) {
        if (voicePacks.registry().hasCurrentAudio(book.id) ||
            (engine.currentBook?.id == book.id && engine.usesOfflineVoices)) return
        val settings = voiceSettings()
        if (!multiVoiceRequested(settings) || settings.mode == TtsEngineMode.MIMO) return
        tagScope.launch {
            updateVoiceMap(book, settings)
        }
    }

    private fun offlinePlayer(listener: TtsSynthesizerListener): TtsSynthesizer {
        return OfflinePackSynthesizer(voicePacks, listener) { ref ->
            val book = engine.currentBook
            if (book?.id != ref.bookId || ref.chapterIndex !in book.chapters.indices || !belongsToActiveLibrary(book)) null
            else savedRecording(book, ref.chapterIndex)?.fileFor(ref.sentenceIndex, ref.segmentIndex)
        }
    }

    /** Resolve and verify once per chapter/play request. Its frozen voices also define the queue's segment indices. */
    private suspend fun savedRecording(book: Book, index: Int): SavedTtsChapterAudio? = offlineMutex.withLock {
        val generation = playGeneration
        val previous = offlineChapter
        if (previous != null && previous.generation == generation && previous.bookId == book.id && previous.index == index) {
            return@withLock previous.recording
        }
        val stored = SavedTtsChapterStore(applicationContext)
        val recording = if (stored.hasPublished(book.id, index)) stored.open(book.id, offlineExtractor.chapter(book, index)) else null
        offlineChapter = OfflineChapter(generation, book.id, index, recording)
        recording
    }

    private suspend fun updateVoiceMap(
        book: Book,
        settings: CloudTtsSettings,
        observed: List<VoiceCharacter> = emptyList()
    ) {
        val map = try {
            val library = MultiVoiceSupport.library(applicationContext, settings)
            voiceMaps.ensureFor(
                bookId = book.id,
                library = library,
                narratorLanguages = MultiVoiceSupport.NARRATOR_LANGUAGES,
                reserved = MultiVoiceSupport.reservedVoices(settings),
                observedCharacters = observed,
                preferredNarrators = MultiVoiceSupport.mimoNarrators(settings)
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        withContext(Dispatchers.Main.immediate) {
            if (map != null && engine.currentBook?.id == book.id && cachedVoiceSettings === settings) {
                activeVoiceMap = map
            }
        }
    }

    /** Restore local saved intent after reinstalling resources, without fetching a voice library. */
    private fun refreshVoiceResourcesLocally() {
        voicePacks.reload()
        val bookId = _state.value.bookId ?: return
        val generation = voiceResourceGeneration.incrementAndGet()
        val playback = playGeneration
        tagScope.launch {
            val stored = voiceMaps.load(bookId)
            withContext(Dispatchers.Main.immediate) {
                if (voiceResourceGeneration.get() == generation && playGeneration == playback && engine.currentBook?.id == bookId) {
                    activeVoiceMap = stored.takeIf { multiVoiceRequested() }
                }
            }
        }
    }

    // ── Playback control (thin wrappers over the engine) ─────────────────

    private fun handlePlay(intent: Intent) {
        val newBook = requestedBook(intent) ?: return
        val requestedChapter = intent.getIntExtra(EXTRA_CHAPTER, 0)
        PackVoiceFallbackMonitor.clear()
        val blockText = intent.getStringExtra(EXTRA_BLOCK_TEXT).orEmpty()
        val blockOffset = intent.getIntExtra(EXTRA_BLOCK_OFFSET, 0)

        // BUG-009: ACTION_STOP can land while the chapter query below is still
        // running; without a generation check the query would resurrect the
        // playback it was meant to stop.
        val generation = ++playGeneration
        pendingPlay = newBook
        fun readyToPlay(): Boolean {
            if (generation != playGeneration) return false
            pendingPlay = null
            if (belongsToActiveLibrary(newBook)) return true
            if (engine.currentBook?.let(::belongsToActiveLibrary) != true) stopPlayback()
            return false
        }
        when {
            intent.getBooleanExtra(EXTRA_SAVED_POSITION, false) -> scope.launch {
                fun sameCopy(other: Book?) = other != null && other.id == newBook.id && other.extractedDir == newBook.extractedDir
                val saved = if (sameCopy(engine.currentBook) && _state.value.chapterIndex == requestedChapter)
                    _state.value.sentenceIndex
                else withContext(Dispatchers.IO) {
                    repository.loadBooks().firstOrNull { sameCopy(it) && it.ttsChapterIndex == requestedChapter }
                        ?.ttsSentenceIndex ?: newBook.ttsSentenceIndex.takeIf { newBook.ttsChapterIndex == requestedChapter } ?: 0
                }
                if (!readyToPlay()) return@launch
                applySavedProsody(newBook.id)
                engine.startPlayback(newBook, requestedChapter, saved, offlineOnly = true)
            }
            blockText.isNotEmpty() -> scope.launch {
                val chapter = withContext(Dispatchers.IO) { extractor.chapter(newBook, requestedChapter) }
                if (!readyToPlay()) return@launch
                // 点到句内的引语/旁白片段就从那一声部起读；落在句间空白退回句首。
                val (index, segment) = chapter.utteranceAt(blockText, blockOffset) ?: (0 to 0)
                applySavedProsody(newBook.id)
                engine.startPlayback(newBook, requestedChapter, index, segment)
                refreshVoiceMap(newBook)
            }

            // 没带起点（如点到空块）时从章首起播，纯防御兜底。
            else -> {
                if (!readyToPlay()) return
                applySavedProsody(newBook.id)
                engine.startPlayback(newBook, requestedChapter, 0)
                refreshVoiceMap(newBook)
            }
        }
    }

    private fun resume() {
        ensureForeground()
        engine.resume()
    }

    private fun pause() = engine.pause()

    private fun configuredCloudAvailable() = voiceSettings().let {
        it.networkAiEnabled && it.mode != TtsEngineMode.SYSTEM && it.isConfigured
    }

    private fun nextSentence() = engine.next()

    private fun previousSentence() = engine.previous()

    private fun setRate(rate: Float) = engine.setRate(rate)

    private fun applySavedProsody(newBookId: String? = null, allowRegeneration: Boolean? = null) {
        if (newBookId != null && engine.currentBook?.id != newBookId) allowAudioPackRegeneration = false
        if (allowRegeneration != null) allowAudioPackRegeneration = allowRegeneration && engine.currentBook != null
        val mode = ProsodySettings.mode(this)
        if (mode == ProsodyPlanner.Mode.ORIGINAL) allowAudioPackRegeneration = false
        engine.setProsody(ProsodyConfiguration(
            policy = ProsodyPlanner.Policy(mode = mode),
            allowAudioPackRegeneration = allowAudioPackRegeneration
        ))
    }

    private fun stopPlayback() {
        playGeneration++
        pendingPlay = null
        allowAudioPackRegeneration = false
        mediaSession?.isActive = false
        if (isForeground) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            isForeground = false
        }
        // An observer can start playback again as soon as engine.stop publishes idle.
        // Retire only this command, and do so before exposing that transition.
        stopSelfResult(lastStartId)
        engine.stop()
    }

    // ── Progress persistence ─────────────────────────────────────────────

    /**
     * Persists the latest listening position with last-write-wins ordering.
     *
     * Each dispatch is stamped with a monotonic [progressWriteVersion] and only
     * the newest stamp is allowed to reach the disk. The stamp comparison and
     * the write are serialized under [progressWriteMutex], closing the
     * check/write gap so an older snapshot can never overwrite a newer one.
     */
    private fun saveProgressNow(book: Book, chapter: Int, sentence: Int) {
        val version = ++progressWriteVersion
        saveScope.launch {
            progressWriteMutex.withLock {
                if (version != progressWriteVersion) return@withLock
                try {
                    repository.saveListeningProgress(book, chapter, sentence)
                    progressSaveFailed = false
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: IOException) {
                    if (!progressSaveFailed) {
                        progressSaveFailed = true
                        withContext(Dispatchers.Main.immediate) {
                            Toast.makeText(applicationContext, R.string.notice_progress_save_failed, Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
        }
    }

    // ── Media session / notification ──────────────────────────────────────

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "听书播放", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun ensureForeground() {
        val notification = notification()
        if (isForeground) {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
            return
        }
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            } else {
                0
            }
        )
        // BUG-003: without ever activating the session, bluetooth headsets and
        // the system media controls never see this player.
        mediaSession?.isActive = true
        isForeground = true
    }

    private fun updateNotification() {
        if (!isForeground) return
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification())
    }

    private fun notification(): Notification {
        val currentBook = engine.currentBook
        val title = currentBook?.title ?: "听书"
        val detail = engine.currentChapter?.title
            ?.takeIf { it.isNotBlank() }
            ?: _state.value.currentSentence.ifBlank { "语境阅读" }
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title)
            .setContentText(detail)
            .setContentIntent(openApp)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .addAction(
                android.R.drawable.ic_media_previous,
                "上一句",
                actionIntent(ACTION_PREVIOUS)
            )
            .addAction(
                if (engine.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                if (engine.isPlaying) "暂停" else "播放",
                actionIntent(ACTION_TOGGLE)
            )
            .addAction(
                android.R.drawable.ic_media_next,
                "下一句",
                actionIntent(ACTION_NEXT)
            )
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "停止",
                actionIntent(ACTION_STOP)
            )
            .build()
    }

    private fun actionIntent(action: String): PendingIntent =
        PendingIntent.getService(
            this,
            action.hashCode(),
            Intent(this, TtsPlaybackService::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun updateMediaSession() {
        val session = mediaSession ?: return
        val currentBook = engine.currentBook
        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, currentBook?.title ?: "听书")
                .putString(MediaMetadata.METADATA_KEY_ARTIST, engine.currentChapter?.title ?: "")
                .putString(MediaMetadata.METADATA_KEY_ALBUM, "语境阅读")
                .build()
        )
        val actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or
            PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_STOP
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(actions)
                .setState(
                    if (engine.isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    PlaybackState.PLAYBACK_POSITION_UNKNOWN,
                    engine.currentSpeechRate
                )
                .build()
        )
    }

    companion object {
        @Volatile
        private var companionInstance: TtsPlaybackService? = null

        @Volatile
        private var readerChapterByBook: Pair<String, Int>? = null

        private const val CHANNEL_ID = "tts_playback"
        private const val NOTIFICATION_ID = 0x544553

        private const val ACTION_PLAY = "com.linguareader.app.tts.PLAY"
        private const val ACTION_STANDBY = "com.linguareader.app.tts.STANDBY"
        private const val ACTION_TOGGLE = "com.linguareader.app.tts.TOGGLE"
        private const val ACTION_PAUSE = "com.linguareader.app.tts.PAUSE"
        private const val ACTION_RESUME = "com.linguareader.app.tts.RESUME"
        private const val ACTION_MISSING_AUDIO = "com.linguareader.app.tts.MISSING_AUDIO"
        private const val EXTRA_USE_SYSTEM = "use_system"
        private const val EXTRA_SAVED_POSITION = "saved_position"
        private const val ACTION_NEXT = "com.linguareader.app.tts.NEXT"
        private const val ACTION_PREVIOUS = "com.linguareader.app.tts.PREVIOUS"
        private const val ACTION_STOP = "com.linguareader.app.tts.STOP"
        private const val ACTION_RATE = "com.linguareader.app.tts.RATE"
        private const val ACTION_PROSODY = "com.linguareader.app.tts.PROSODY"
        private const val ACTION_RECONFIGURE = "com.linguareader.app.tts.RECONFIGURE"
        private const val ACTION_CACHE_BOOK = "com.linguareader.app.tts.CACHE_BOOK"

        private const val EXTRA_BOOK_JSON = "book_json"
        private const val EXTRA_CHAPTER = "chapter"
        private const val EXTRA_BLOCK_TEXT = "block_text"
        private const val EXTRA_BLOCK_OFFSET = "block_offset"
        private const val EXTRA_RATE = "rate"
        private const val EXTRA_ALLOW_PACK_REGENERATION = "allow_pack_regeneration"

        private val _state = MutableStateFlow(TtsPlaybackState())
        val state: StateFlow<TtsPlaybackState> = _state.asStateFlow()

        private val _chapterRequests = MutableSharedFlow<Int>(extraBufferCapacity = 1)
        val chapterRequests: SharedFlow<Int> = _chapterRequests.asSharedFlow()

        /** Opens listening without playing; the user picks the start point. */
        fun startStandby(
            context: Context,
            book: Book,
            chapterIndex: Int
        ) {
            val intent = Intent(context, TtsPlaybackService::class.java)
                .setAction(ACTION_STANDBY)
                .putExtra(EXTRA_BOOK_JSON, book.toJson().toString())
                .putExtra(EXTRA_CHAPTER, chapterIndex)
            ContextCompat.startForegroundService(context, intent)
        }

        fun startFromBlockOffset(
            context: Context,
            book: Book,
            chapterIndex: Int,
            blockText: String,
            blockOffset: Int
        ) {
            val intent = Intent(context, TtsPlaybackService::class.java)
                .setAction(ACTION_PLAY)
                .putExtra(EXTRA_BOOK_JSON, book.toJson().toString())
                .putExtra(EXTRA_CHAPTER, chapterIndex)
                .putExtra(EXTRA_BLOCK_TEXT, blockText)
                .putExtra(EXTRA_BLOCK_OFFSET, blockOffset)
            ContextCompat.startForegroundService(context, intent)
        }

        fun toggle(context: Context) {
            if (_state.value.bookId == null) return
            context.startService(Intent(context, TtsPlaybackService::class.java).setAction(ACTION_TOGGLE))
        }

        fun playOfflineChapter(context: Context, book: Book, chapterIndex: Int) {
            ContextCompat.startForegroundService(context, Intent(context, TtsPlaybackService::class.java)
                .setAction(ACTION_PLAY)
                .putExtra(EXTRA_BOOK_JSON, book.toJson().toString())
                .putExtra(EXTRA_CHAPTER, chapterIndex)
                .putExtra(EXTRA_SAVED_POSITION, true))
        }

        fun resumeMissingAudio(context: Context, useSystem: Boolean) {
            if (!_state.value.offlineAudioMissing) return
            context.startService(Intent(context, TtsPlaybackService::class.java).setAction(ACTION_MISSING_AUDIO)
                .putExtra(EXTRA_USE_SYSTEM, useSystem))
        }

        fun pause(context: Context) {
            if (_state.value.bookId == null) return
            context.startService(Intent(context, TtsPlaybackService::class.java).setAction(ACTION_PAUSE))
        }

        fun resume(context: Context) {
            if (_state.value.bookId == null) return
            context.startService(Intent(context, TtsPlaybackService::class.java).setAction(ACTION_RESUME))
        }

        fun next(context: Context) {
            if (_state.value.bookId == null) return
            context.startService(Intent(context, TtsPlaybackService::class.java).setAction(ACTION_NEXT))
        }

        fun previous(context: Context) {
            if (_state.value.bookId == null) return
            context.startService(Intent(context, TtsPlaybackService::class.java).setAction(ACTION_PREVIOUS))
        }

        fun stop(context: Context) {
            if (_state.value.bookId == null) return
            context.startService(Intent(context, TtsPlaybackService::class.java).setAction(ACTION_STOP))
        }

        fun setRate(context: Context, rate: Float) {
            if (_state.value.bookId == null) return
            context.startService(
                Intent(context, TtsPlaybackService::class.java)
                    .setAction(ACTION_RATE)
                    .putExtra(EXTRA_RATE, rate)
            )
        }

        fun setProsodyMode(
            context: Context,
            mode: ProsodyPlanner.Mode,
            allowAudioPackRegeneration: Boolean = false
        ) {
            ProsodySettings.saveMode(context, mode)
            if (_state.value.bookId == null) {
                // Saving a preference must not create a service or start foreground playback.
                _state.value = _state.value.copy(prosodyMode = mode, prosodyFallbackReason = null)
                return
            }
            context.startService(Intent(context, TtsPlaybackService::class.java)
                .setAction(ACTION_PROSODY)
                .putExtra(EXTRA_ALLOW_PACK_REGENERATION, allowAudioPackRegeneration))
        }

        /** Starts whole-book cache (全书缓存). No-op unless a listening session is active. */
        fun cacheWholeBook(context: Context) {
            if (_state.value.bookId == null) return
            context.startService(
                Intent(context, TtsPlaybackService::class.java).setAction(ACTION_CACHE_BOOK)
            )
        }

        /** Called by the reader whenever a chapter WebView reports ready. */
        fun onReaderChapterLoaded(bookId: String, chapterIndex: Int) {
            readerChapterByBook = bookId to chapterIndex
            companionInstance?.engine?.onReaderChapterLoaded(bookId, chapterIndex)
        }

        /** Called when the user manually switches chapters during playback. */
        fun onReaderChapterSelected(bookId: String, chapterIndex: Int) {
            companionInstance?.engine?.onReaderChapterSelected(bookId, chapterIndex)
        }

        /** Called after a manual page turn so the queue follows the reader. */
        /** Package lifecycle notification is local-only, including while no service is running. */
        fun onVoiceResourcesChanged() {
            PackVoiceFallbackMonitor.clear()
            companionInstance?.refreshVoiceResourcesLocally()
        }

        /** Called by the settings sheet after cloud TTS configuration changes. */
        fun onCloudSettingsChanged(context: Context, prosodyMode: ProsodyPlanner.Mode? = null) {
            if (prosodyMode != null) ProsodySettings.saveMode(context, prosodyMode)
            PackVoiceFallbackMonitor.clear()
            if (_state.value.bookId != null) {
                context.startService(
                    Intent(context, TtsPlaybackService::class.java).setAction(ACTION_RECONFIGURE)
                )
            } else if (prosodyMode != null) {
                _state.value = _state.value.copy(prosodyMode = prosodyMode, prosodyFallbackReason = null)
            }
        }

        internal fun onBookContextChanged(bookId: String) {
            val service = companionInstance ?: return
            service.scope.launch {
                if (service.engine.currentBook?.id != bookId) return@launch
                val settings = service.voiceSettings()
                if (service.multiVoiceRequested(settings)) {
                    service.extractor.clear()
                    service.engine.clearSpeakerTags()
                    service.reconfigureVoices()
                }
            }
        }
    }
}

/**
 * 「这条文本该用哪个音色」的**纯函数**契约（第四轮审查 3-2）。
 *
 * 三级优先级，从高到低：
 * 1. **角色映射**（M2/M3 自动分配 + M4 面板手调）——存在且非空白时优先；
 * 2. **M1 手填的旁白音色**（speaker 是 narrator）；
 * 3. **M1 手填的对白音色**。
 *
 * 抽出来是为了让这条契约有测试守着：此前它只写在 `resolveVoice` 的注释里，服务本体
 * 零测试，改优先级没有任何护栏（审查 3-2 原文）。
 */
internal fun resolveVoiceFor(
    speaker: String,
    mappingVoice: String?,
    narratorVoice: String,
    dialogueVoice: String
): String? {
    mappingVoice?.takeIf { it.isNotBlank() }?.let { return it }
    return if (speaker.equals(SpeakerRuleTagger.NARRATOR, ignoreCase = true)) {
        narratorVoice.takeIf { it.isNotBlank() }
    } else {
        dialogueVoice.takeIf { it.isNotBlank() }
    }
}

