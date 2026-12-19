package com.linguareader.shared.tts

import com.linguareader.shared.data.Book
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Q2-c04b：句末固定停顿（毫秒）。用户反馈「一句同速读到底、没有应有的停顿」。 */
internal const val SENTENCE_END_PAUSE_MILLIS = 250L

/**
 * Pure-Kotlin playback state machine extracted from [TtsPlaybackService].
 *
 * Owns the sentence queue, utterance -> event dispatch and the UI-visible
 * [TtsPlaybackState]. Deliberately free of Android types so the whole
 * play/pause/skip/chapter-switch/fallback path can be driven by a fake
 * synthesizer in a plain JVM unit test.
 *
 * Everything Android-specific is injected as a plain function or type:
 *
 * - [synthesizerFactory] creates the engine (system / cloud); the
 *   engine only sees the [TtsSynthesizer] contract.
 * - [chapterLoader] produces a [TtsChapter] for a book + chapter index (the
 *   service wraps the IO-backed extractor, a test returns a fixed chapter).
 * - [isSystemEngine] isolates the remaining engine-identity decision from the
 *   queue logic.
 * - [onChapterRequest] replaces the reader chapter handshake shared flow.
 * - [onBookSwitched] lets the service clear its chapter cache on a book swap.
 * - [onProgressSave] is called with the final (book, chapter, sentence) the
 *   moment a position should be persisted (debounce + versioning stay outside).
 * - [onState] receives every [TtsPlaybackState] emission.
 *
 * The engine runs all of its coroutines on [dispatcher]; tests inject a
 * [kotlinx.coroutines.test.TestDispatcher] to control virtual time.
 */
class TtsPlaybackEngine(
    private val synthesizerFactory: (TtsSynthesizerListener) -> TtsSynthesizer,
    private val chapterLoader: suspend (Book, Int) -> TtsChapter,
    private val isSystemEngine: (TtsSynthesizer) -> Boolean,
    private val onChapterRequest: (Int) -> Unit,
    private val onBookSwitched: () -> Unit,
    private val onProgressSave: (Book, Int, Int) -> Unit,
    private val onState: (TtsPlaybackState) -> Unit,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val readerLoadedChapterFor: (String) -> Int? = { null },
    private val chapterReadyTimeoutMs: Long = 2_000L,
    private val progressSaveDelayMs: Long = 5_000L,
    /** Creates the system engine used when the configured engine fails
     *  mid-playback (BUG-001). Null = no fallback engine available (tests). */
    private val fallbackSynthesizerFactory: ((TtsSynthesizerListener) -> TtsSynthesizer)? = null,
    /** Maps the book id, speaker tag ("narrator" / name / "dialogue"), and
     *  utterance text to a voice; null keeps the engine default. */
    private val voiceForSpeaker: (String, String, String) -> String? = { _, _, _ -> null },
    private val hasOfflineAudio: (String) -> Boolean = { false },
    private val offlineSynthesizerFactory: ((TtsSynthesizerListener) -> TtsSynthesizer)? = null,
    private val hasSavedChapter: (String, Int) -> Boolean = { _, _ -> false },
    initialSpeechRate: Float = 1f,
    private val onSpeechRateChanged: (Float) -> Unit = {}
) {
    /**
     * 注意 [CoroutineExceptionHandler]：`SupervisorJob` 只负责「兄弟协程互不牵连」，
     * **不会**吞掉未捕获异常——没有 handler 时它会一路冒到线程默认处理器，
     * 而本引擎默认跑在 `Dispatchers.Main.immediate` 上，等于直接崩掉进程。
     * 而 [chapterLoader] 最终会走到 `Jsoup.parse(File(...))`：章节文件缺失或损坏
     * （导入残缺、外部存储被清理）就抛 IOException。那本该降级成暂停，不该是崩溃。
     */
    private val scope = CoroutineScope(
        SupervisorJob() + dispatcher + CoroutineExceptionHandler { _, _ -> pause() }
    )

    private var synthesizer: TtsSynthesizer? = null
    private enum class Source { CONFIGURED, PACK, SYSTEM }
    private var source = Source.CONFIGURED
    private var offlineBookId: String? = null
    var singleChapterPlayback: Boolean = false
        private set
    private data class ChapterAlternative(val bookId: String, val chapter: Int, val source: Source)
    private var chapterAlternative: ChapterAlternative? = null
    val playingOfflinePack: Boolean get() = source == Source.PACK
    val usesOfflineVoices: Boolean get() = source != Source.CONFIGURED
    private val pendingReady = mutableListOf<() -> Unit>()
    private var book: Book? = null
    private var chapter: TtsChapter? = null
    private var chapterIndex = 0
    private var sentenceIndex = 0
    private var clampSavedSentence = false
    /** 句内朗读片段序号（发言/旁白分离）：进度/跳句仍以句为单位，片段只是
     *  句内细分——一句话拆成旁白段+引语段时逐段换声。句推进时归零。 */
    private var segmentIndex = 0
    private var speechRate = initialSpeechRate.takeIf(Float::isFinite)?.coerceIn(0.5f, 2f) ?: 1f
    private var playing = false
    private var lastLoadedChapter: Int? = null
    private var requestedChapter: Int? = null
    private var chapterReadyDeferred: CompletableDeferred<Int>? = null
    private var consecutiveErrors = 0
    private var progressSaveJob: Job? = null
    private var preparedChapterKey: String? = null
    private var speakAttempt = 0
    private var state = TtsPlaybackState(speechRate = speechRate)
    /** True while playback runs on the BUG-001 fallback engine; guards
     *  re-entering [fallbackToSystemTts]. */
    private var fallbackActive = false
    /** Bumped by every control entry; async work captures the value at start
     *  and aborts when it went stale (BUG-006/009: rapid skips / stop races
     *  must not resurrect an outdated load). */
    private var navigationVersion = 0
    private var prosodyConfiguration = ProsodyConfiguration()
    private var prosodyContextBlocks: List<String>? = null
    private var prosodyContext: ProsodyPlanningContext? = null
    private var bookPreparationVersion = 0L
    /** Refined (M2 LLM) speaker tags per chapter index of the current book. */
    private val refinedSpeakers = mutableMapOf<Int, List<String>>()
    private var refinedSpeakersBookId: String? = null

    /** Listener handed to [synthesizerFactory]; routes engine callbacks here. */
    val synthesizerListener: TtsSynthesizerListener = object : TtsSynthesizerListener {
        override fun onReady() { scope.launch { handleSynthesizerReady() } }
        override fun onInitFailed(status: Int) { scope.launch { handleInitFailed() } }
        override fun onStart(utteranceId: String) { scope.launch { handleUtteranceStart(utteranceId) } }
        override fun onDone(utteranceId: String) { scope.launch { handleUtteranceDone(utteranceId) } }
        override fun onError(utteranceId: String) { scope.launch { handleUtteranceError(utteranceId) } }
        override fun onCapabilitiesChanged() { scope.launch { refreshCacheCapability() } }
        override fun onProsody(utteranceId: String, mode: ProsodyPlanner.Mode, reason: ProsodyFallbackReason?) {
            scope.launch {
                if (utteranceId == utteranceIdFor(chapterIndex, sentenceIndex, segmentIndex, speakAttempt) && playing) {
                    updateState { it.copy(prosodyEffectiveMode = mode, prosodyFallbackReason = reason) }
                }
            }
        }
        override fun onPlannedRange(utteranceId: String, blockIndex: Int, offset: Int, length: Int) {
            scope.launch {
                if (utteranceId == utteranceIdFor(chapterIndex, sentenceIndex, segmentIndex, speakAttempt) && playing) {
                    val start = chapter?.readerOffset(blockIndex, offset) ?: offset
                    val end = chapter?.readerOffset(blockIndex, offset + length) ?: (offset + length)
                    updateState { it.copy(highlightBlockIndex = blockIndex, highlightOffset = start, highlightLength = end - start) }
                }
            }
        }
    }

    // Read-only views for the shell (media session / notification metadata).
    val currentBook: Book? get() = book
    val currentChapter: TtsChapter? get() = chapter
    val isPlaying: Boolean get() = playing
    val currentSpeechRate: Float get() = speechRate

    // ── Playback control ──────────────────────────────────────────────────

    fun startPlayback(
        newBook: Book,
        requestedChapter: Int,
        requestedSentence: Int,
        requestedSegment: Int = 0,
        offlineOnly: Boolean = false,
        singleChapter: Boolean = false,
        clampSavedSentence: Boolean = false
    ) {
        val switchedBook = book?.id != newBook.id
        if (switchedBook || singleChapterPlayback) offlineBookId = null
        singleChapterPlayback = singleChapter
        if (offlineOnly) {
            offlineBookId = newBook.id
            chapterAlternative = null
            clearPackRegenerationPermission()
        }
        if (switchedBook) clearPackRegenerationPermission()
        navigationVersion++
        clearFallbackState()
        synthesizer?.stop()
        if (switchedBook) {
            onBookSwitched()
            forgetSpeakerTags()
        }
        book = newBook
        chapter = null
        chapterIndex = requestedChapter.coerceIn(0, newBook.chapters.lastIndex.coerceAtLeast(0))
        sentenceIndex = requestedSentence.coerceAtLeast(0)
        this.clampSavedSentence = clampSavedSentence
        segmentIndex = requestedSegment.coerceAtLeast(0)
        preparedChapterKey = null
        lastLoadedChapter = readerLoadedChapterFor(newBook.id)
        playing = true
        consecutiveErrors = 0
        setState(
            TtsPlaybackState(
                bookId = newBook.id,
                chapterIndex = chapterIndex,
                sentenceIndex = sentenceIndex,
                sentenceCount = 0,
                currentSentence = "",
                isPlaying = true,
                speechRate = speechRate
            )
        )
        ensureSynthesizer { loadAndSpeakCurrent() }
    }

    fun startStandby(newBook: Book, requestedChapter: Int) {
        clampSavedSentence = false
        val switchedBook = book?.id != newBook.id
        if (switchedBook || singleChapterPlayback) offlineBookId = null
        singleChapterPlayback = false
        if (switchedBook) clearPackRegenerationPermission()
        navigationVersion++
        clearFallbackState()
        synthesizer?.stop()
        if (switchedBook) {
            onBookSwitched()
            forgetSpeakerTags()
        }
        book = newBook
        chapter = null
        consecutiveErrors = 0
        chapterIndex = requestedChapter.coerceIn(0, newBook.chapters.lastIndex.coerceAtLeast(0))
        sentenceIndex = if (newBook.ttsChapterIndex == chapterIndex) {
            newBook.ttsSentenceIndex.coerceAtLeast(0)
        } else {
            0
        }
        segmentIndex = 0
        preparedChapterKey = null
        lastLoadedChapter = readerLoadedChapterFor(newBook.id)
        playing = false
        setState(
            TtsPlaybackState(
                bookId = newBook.id,
                chapterIndex = chapterIndex,
                sentenceIndex = sentenceIndex,
                sentenceCount = 0,
                currentSentence = "",
                isPlaying = false,
                speechRate = speechRate
            )
        )
    }

    fun resume() {
        if (book == null) return
        navigationVersion++
        playing = true
        updateState { it.copy(isPlaying = true) }
        ensureSynthesizer { loadAndSpeakCurrent() }
        scheduleProgressSave()
    }

    /** A missing recording is never billed or skipped automatically. Consent applies to this chapter. */
    fun resumeMissingAudio(useSystem: Boolean) {
        val id = book?.id ?: return
        if (!state.offlineAudioMissing) return
        chapterAlternative = ChapterAlternative(id, chapterIndex, if (useSystem) Source.SYSTEM else Source.CONFIGURED)
        updateState { it.copy(offlineAudioMissing = false) }
        resume()
    }

    fun pause() {
        if (book == null) return
        navigationVersion++
        playing = false
        synthesizer?.stop()
        saveProgressNow()
        updateState { it.copy(isPlaying = false) }
    }

    fun next() {
        if (book == null) return
        clampSavedSentence = false
        navigationVersion++
        playing = true
        synthesizer?.stop()
        sentenceIndex++
        segmentIndex = 0
        preparedChapterKey = null
        loadAndSpeakCurrent()
    }

    fun previous() {
        val currentBook = book ?: return
        clampSavedSentence = false
        navigationVersion++
        playing = true
        synthesizer?.stop()
        preparedChapterKey = null
        if (sentenceIndex > 0) {
            // 回退到上一句的**句首**（听书的自然语义），不是上一片段。
            sentenceIndex--
            segmentIndex = 0
            loadAndSpeakCurrent()
        } else if (chapterIndex > 0 && !singleChapterPlayback) {
            // BUG-007/015: walk backwards to the previous non-blank sentence.
            // Landing on a blank tail sentence used to bounce playback back to
            // the chapter the user just left, and calling speakCurrent() here
            // skipped the old chapter's prepare entirely (cloud engines then
            // waited minutes for a file nobody was generating). Reusing
            // loadAndSpeakCurrent() triggers the normal prepare for the old
            // chapter; the version check aborts if the queue moved on again.
            val version = navigationVersion
            scope.launch {
                var target = chapterIndex - 1
                while (true) {
                    val previous = chapterLoader(currentBook, target)
                    if (version != navigationVersion || book !== currentBook) return@launch
                    val lastSpoken = previous.sentences.indexOfLast { it.isNotBlank() }
                    if (lastSpoken >= 0) {
                        chapterIndex = target
                        sentenceIndex = lastSpoken
                        segmentIndex = 0
                        lastLoadedChapter = null
                        loadAndSpeakCurrent()
                        return@launch
                    }
                    if (target <= 0) {
                        // Everything before this point is blank — restart at
                        // the very beginning instead of looping forever.
                        chapterIndex = 0
                        sentenceIndex = 0
                        segmentIndex = 0
                        lastLoadedChapter = null
                        loadAndSpeakCurrent()
                        return@launch
                    }
                    target--
                }
            }
        } else {
            loadAndSpeakCurrent()
        }
    }

    fun setRate(rate: Float) {
        if (!rate.isFinite()) return
        val clamped = rate.coerceIn(0.5f, 2f)
        if (clamped == speechRate) return
        speechRate = clamped
        onSpeechRateChanged(clamped)
        updateState { it.copy(speechRate = clamped) }
        if (playing && book != null && chapter != null && lastLoadedChapter == chapterIndex) {
            navigationVersion++
            synthesizer?.stop()
            speakCurrent()
        }
    }

    fun setProsody(configuration: ProsodyConfiguration) {
        if (prosodyConfiguration == configuration) return
        navigationVersion++
        bookPreparationVersion++
        prosodyConfiguration = configuration
        synthesizer?.stop()
        (synthesizer as? PlannedTtsSynthesizer)?.configureProsody(configuration)
        preparedChapterKey = null
        updateState { it.copy(
            prosodyEffectiveMode = configuration.policy.mode, prosodyFallbackReason = null,
            isCachingBook = false, cachedSentences = 0, cachedTotal = 0
        ) }
        if (playing && book != null) loadAndSpeakCurrent()
    }

    /** Starts whole-book pre-generation (全书缓存); no-op for non-cloud engines. */
    fun cacheWholeBook() {
        if (book == null || state.isCachingBook) return
        ensureSynthesizer { cacheWholeBookNow() }
    }

    private fun cacheWholeBookNow() {
        val currentBook = book ?: return
        val preparer = synthesizer as? BookTtsPreparer ?: return
        val requestVersion = ++bookPreparationVersion
        fun currentRequest() = requestVersion == bookPreparationVersion && book?.id == currentBook.id && state.isCachingBook
        updateState { it.copy(isCachingBook = true, cachedSentences = 0, cachedTotal = 0) }
        preparer.prepareBook(
            currentBook,
            currentBook.chapters.size,
            chapterProvider = { index -> chapterLoader(currentBook, index) },
            onProgress = { done, total ->
                scope.launch {
                    if (!currentRequest()) return@launch
                    updateState {
                        it.copy(isCachingBook = true, cachedSentences = done, cachedTotal = total)
                    }
                }
            },
            onComplete = { success ->
                scope.launch {
                    if (!currentRequest()) return@launch
                    updateState {
                        it.copy(
                            isCachingBook = false,
                            cachedSentences = if (success) it.cachedTotal else it.cachedSentences,
                            cachedTotal = it.cachedTotal
                        )
                    }
                }
            }
        )
    }

    fun stop() {
        chapterAlternative = null
        offlineBookId = null
        singleChapterPlayback = false
        navigationVersion++
        clearPackRegenerationPermission()
        clearFallbackState()
        saveProgressNow()
        playing = false
        synthesizer?.stop()
        setState(TtsPlaybackState(speechRate = speechRate))
        book = null
        chapter = null
        chapterIndex = 0
        sentenceIndex = 0
        segmentIndex = 0
        preparedChapterKey = null
        lastLoadedChapter = null
        requestedChapter = null
        chapterReadyDeferred?.complete(-1)
        chapterReadyDeferred = null
        pendingReady.clear()
    }

    fun reconfigure(configuration: ProsodyConfiguration? = null) {
        navigationVersion++
        bookPreparationVersion++
        clearFallbackState()
        val wasPlaying = playing
        synthesizer?.stop()
        synthesizer?.shutdown()
        synthesizer = null
        // Apply together with the replacement backend: never prepare the old backend first.
        if (configuration != null) prosodyConfiguration = configuration
        pendingReady.clear()
        preparedChapterKey = null
        updateState {
            it.copy(
                isCachingBook = false,
                cachedSentences = 0,
                cachedTotal = 0,
                canCacheBook = false,
                prosodyEffectiveMode = prosodyConfiguration.policy.mode,
                prosodyFallbackReason = null
            )
        }
        if (wasPlaying && book != null) {
            playing = true
            ensureSynthesizer { loadAndSpeakCurrent() }
        }
    }

    fun shutdown() {
        saveProgressNow()
        synthesizer?.shutdown()
        synthesizer = null
        chapterReadyDeferred?.complete(-1)
        chapterReadyDeferred = null
        progressSaveJob?.cancel()
        progressSaveJob = null
        scope.cancel()
    }

    // ── Multi-voice ───────────────────────────────────────────────────────

    /**
     * Upgrades the loaded chapter with refined speaker tags (M2: the LLM
     * tagger answers a few seconds after playback started).
     *
     * Keep the current sentence's segments until they have finished playing.
     * The next chapter load applies the revised tags and rebuilds preparation
     * from the next playback position.
     */
    fun applySpeakerTags(bookId: String, taggedChapter: Int, speakers: List<String>) {
        scope.launch {
            if (book?.id != bookId || speakers.isEmpty() || playingOfflinePack) return@launch
            // Remembered per chapter, so a chapter reload (every sentence goes
            // through the loader) keeps the refined tags instead of falling back
            // to the rule layer.
            rememberSpeakerTags(bookId, taggedChapter, speakers)
            if (chapterIndex != taggedChapter) return@launch
            val loaded = chapter ?: return@launch
            if (speakers.size == loaded.sentenceCount && speakers != loaded.speakers) {
                preparedChapterKey = null
            }
        }
    }

    private fun rememberSpeakerTags(
        bookId: String,
        taggedChapter: Int,
        speakers: List<String>
    ) {
        if (refinedSpeakersBookId != bookId) {
            refinedSpeakers.clear()
            refinedSpeakersBookId = bookId
        }
        refinedSpeakers[taggedChapter] = speakers
    }

    /** Re-applies remembered speaker tags to a freshly loaded chapter. */
    private fun withRefinedSpeakers(loaded: TtsChapter): TtsChapter {
        if (refinedSpeakersBookId != book?.id) return loaded
        val speakers = refinedSpeakers[chapterIndex] ?: return loaded
        return if (speakers == loaded.speakers) loaded else loaded.withSpeakers(speakers)
    }

    private fun forgetSpeakerTags() {
        refinedSpeakers.clear()
        refinedSpeakersBookId = null
    }

    /** The active book's character roster changed. */
    fun clearSpeakerTags() {
        forgetSpeakerTags()
    }

    // ── Reader handshake ──────────────────────────────────────────────────

    fun onReaderChapterLoaded(bookId: String, loadedChapter: Int) {
        if (book?.id != bookId) return
        if (loadedChapter == chapterIndex) {
            lastLoadedChapter = loadedChapter
        }
        if (chapterReadyDeferred != null && loadedChapter == chapterIndex) {
            chapterReadyDeferred?.complete(loadedChapter)
        }
    }

    fun onReaderChapterSelected(bookId: String, selectedChapter: Int) {
        if (book?.id != bookId) return
        if (singleChapterPlayback && selectedChapter != chapterIndex) {
            stop()
            return
        }
        navigationVersion++
        clampSavedSentence = false
        // BUG-014: a pending chapter handshake for the old chapter must not
        // linger — waitingForChapter() would drop speaker-tag upgrades and
        // page-follow until the next speak replaces the deferred.
        chapterReadyDeferred?.complete(-1)
        chapterReadyDeferred = null
        chapterIndex = selectedChapter.coerceIn(0, book?.chapters?.lastIndex?.coerceAtLeast(0) ?: 0)
        sentenceIndex = 0
        segmentIndex = 0
        preparedChapterKey = null
        lastLoadedChapter = null
        chapter = null
        updateState {
            it.copy(
                chapterIndex = chapterIndex,
                sentenceIndex = 0,
                sentenceCount = 0,
                currentSentence = ""
            )
        }
        scheduleProgressSave()
        if (playing) loadAndSpeakCurrent()
    }

    // 「阅读器翻页 → 拽动朗读队列」这条路已删除（2026-09-01，方案 §8.1 拍板 (b)）。
    // 原因：它无条件把朗读拉到新页首块的**首句**，用户翻一页回看就丢掉正在念的
    // 位置（BUG-034），章末更会与阅读器位置回报形成回路。现在的契约反过来：
    // **页面跟朗读**（听书跟随，见 ReaderScripts.followRangeIntoView），用户自己
    // 翻页则由「用户接管窗口」让位若干秒，并由听书条的「回到朗读处」手动跟回。
    // 换章仍然跟随，那条走 onReaderChapterSelected。

    // ── Queue / synthesis ─────────────────────────────────────────────────

    private fun finishPlayback() {
        // Keep progress on the last sentence actually spoken instead of the
        // out-of-range index used to detect the end of the queue.
        val lastSpoken = (chapter?.sentenceCount ?: 0) - 1
        if (lastSpoken >= 0) {
            sentenceIndex = lastSpoken
            segmentIndex = 0
        }
        stop()
    }

    private fun requestedSource(): Source {
        val id = book?.id ?: return Source.CONFIGURED
        val alternative = chapterAlternative
        if (alternative != null) {
            if (alternative.bookId == id && alternative.chapter == chapterIndex) return alternative.source
            chapterAlternative = null
        }
        if (offlineSynthesizerFactory == null || prosodyConfiguration.allowAudioPackRegeneration) return Source.CONFIGURED
        if (hasSavedChapter(id, chapterIndex)) return Source.PACK
        if (offlineBookId != id && hasOfflineAudio(id)) offlineBookId = id
        return if (offlineBookId == id) Source.PACK else Source.CONFIGURED
    }

    private fun ensureSynthesizer(onReady: () -> Unit) {
        val requested = requestedSource()
        if (requested != source) {
            synthesizer?.shutdown()
            synthesizer = null
            pendingReady.clear()
            preparedChapterKey = null
            source = requested
            updateState { it.copy(offlineAudioMissing = false) }
        }
        val existing = synthesizer
        if (existing != null) {
            if (existing.isReady) onReady() else pendingReady += onReady
            return
        }
        val factory = when (source) {
            Source.PACK -> requireNotNull(offlineSynthesizerFactory)
            Source.SYSTEM -> fallbackSynthesizerFactory ?: synthesizerFactory
            Source.CONFIGURED -> synthesizerFactory
        }
        val created = factory(synthesizerListener)
        synthesizer = created
        (created as? PlannedTtsSynthesizer)?.configureProsody(prosodyConfiguration)
        updateState { it.copy(canCacheBook = canCacheWholeBook(created)) }
        if (created.isReady) onReady() else pendingReady += onReady
    }

    private fun canCacheWholeBook(s: TtsSynthesizer?): Boolean =
        (s as? BookTtsPreparer)?.supportsWholeBookCache == true

    /** Re-evaluates [TtsPlaybackState.canCacheBook] after a capability probe. */
    private fun refreshCacheCapability() {
        updateState { it.copy(canCacheBook = canCacheWholeBook(synthesizer)) }
    }

    private fun loadAndSpeakCurrent() {
        val currentBook = book ?: return
        if (!playing) return
        if (synthesizer == null || requestedSource() != source) {
            ensureSynthesizer { loadAndSpeakCurrent() }
            return
        }
        val version = navigationVersion
        if (chapterIndex !in currentBook.chapters.indices) {
            finishPlayback()
            return
        }
        scope.launch {
            val extracted = chapterLoader(currentBook, chapterIndex)
            val loadedChapter = if (playingOfflinePack) extracted else withRefinedSpeakers(extracted)
            if (version != navigationVersion) return@launch
            chapter = loadedChapter
            if (clampSavedSentence) {
                clampSavedSentence = false
                sentenceIndex = sentenceIndex.coerceAtMost((loadedChapter.sentenceCount - 1).coerceAtLeast(0))
            }
            if (sentenceIndex >= loadedChapter.sentenceCount) {
                if (singleChapterPlayback || chapterIndex >= currentBook.chapters.lastIndex) {
                    finishPlayback()
                    return@launch
                }
                chapterIndex++
                sentenceIndex = 0
                segmentIndex = 0
                loadAndSpeakCurrent()
                return@launch
            }
            val preparer = synthesizer as? ChapterTtsPreparer
            val chapterKey = currentBook.id + ":" + chapterIndex
            if (preparer != null && preparedChapterKey != chapterKey) {
                preparedChapterKey = chapterKey
                preparer.prepareChapter(
                    currentBook,
                    loadedChapter,
                    startSentenceIndex = sentenceIndex,
                    startSegmentIndex = segmentIndex,
                    onProgress = { _, _ -> },
                    onComplete = { success ->
                        scope.launch {
                            if (version != navigationVersion || book?.id != currentBook.id || chapterIndex != loadedChapter.chapterIndex) return@launch
                            if (!success) fallbackToSystemTts()
                        }
                    }
                )
            }
            updateState {
                it.copy(
                    sentenceCount = loadedChapter.sentenceCount,
                    chapterIndex = chapterIndex,
                    sentenceIndex = sentenceIndex
                )
            }
            speakCurrent()
        }
    }

    private fun speakCurrent() {
        val currentChapter = chapter ?: return
        if (!playing) return
        if (sentenceIndex !in currentChapter.sentences.indices) {
            loadAndSpeakCurrent()
            return
        }
        if (currentChapter.sentences[sentenceIndex].isBlank()) {
            sentenceIndex++
            segmentIndex = 0
            loadAndSpeakCurrent()
            return
        }
        if (lastLoadedChapter != chapterIndex) {
            requestedChapter = chapterIndex
            onChapterRequest(chapterIndex)
            val deferred = CompletableDeferred<Int>()
            chapterReadyDeferred = deferred
            val version = navigationVersion
            scope.launch {
                val loaded = withTimeoutOrNull(chapterReadyTimeoutMs) { deferred.await() }
                if (chapterReadyDeferred !== deferred) return@launch
                if (version != navigationVersion) {
                    chapterReadyDeferred = null
                    return@launch
                }
                if (chapter !== currentChapter) {
                    // BUG-014: the queue moved to another chapter while this
                    // handshake waited — complete and drop the stale deferred
                    // instead of leaving waitingForChapter() stuck true.
                    chapterReadyDeferred?.complete(-1)
                    chapterReadyDeferred = null
                    return@launch
                }
                chapterReadyDeferred = null
                when {
                    loaded == chapterIndex && playing -> speakNow()
                    loaded != chapterIndex && loaded != null && playing -> {
                        lastLoadedChapter = loaded
                        loadAndSpeakCurrent()
                    }
                    else -> {
                        lastLoadedChapter = chapterIndex
                        if (playing) speakNow()
                    }
                }
            }
        } else {
            speakNow()
        }
    }

    /** 朗读当前句的当前**片段**（发言/旁白分离：一句话逐段换声）。 */
    private fun speakNow() {
        val currentBook = book ?: return
        val currentChapter = chapter ?: return
        val segments = currentChapter.segmentsOf(sentenceIndex)
        if (segmentIndex !in segments.indices) segmentIndex = 0
        val utterance = segments.getOrNull(segmentIndex) ?: run {
            // 防御：该句没有任何片段（不应发生）——跳到下一句。
            sentenceIndex++
            segmentIndex = 0
            loadAndSpeakCurrent()
            return
        }
        val attempt = ++speakAttempt
        val utteranceId = utteranceIdFor(chapterIndex, sentenceIndex, segmentIndex, attempt)
        val planned = synthesizer as? PlannedTtsSynthesizer
        val mode = prosodyConfiguration.policy.mode
        val unsupported = mode == ProsodyPlanner.Mode.PHRASES && planned == null
        val start = currentChapter.readerOffset(utterance.blockIndex, utterance.offset)
        val end = currentChapter.readerOffset(utterance.blockIndex, utterance.offset + utterance.length)
        updateState {
            it.copy(
                bookId = currentBook.id,
                chapterIndex = chapterIndex,
                sentenceIndex = sentenceIndex,
                sentenceCount = currentChapter.sentenceCount,
                currentSentence = currentChapter.sentences[sentenceIndex],
                highlightBlockIndex = utterance.blockIndex,
                highlightOffset = start,
                highlightLength = end - start,
                isPlaying = true,
                prosodyEffectiveMode = if (unsupported) ProsodyPlanner.Mode.ORIGINAL else mode,
                prosodyFallbackReason = when {
                    unsupported && playingOfflinePack -> ProsodyFallbackReason.AUDIO_PACK_ORIGINAL
                    unsupported -> ProsodyFallbackReason.UNSUPPORTED_BACKEND
                    else -> null
                },
                offlineAudioMissing = false
            )
        }
        scheduleProgressSave()
        val voice = if (source == Source.CONFIGURED) voiceForSpeaker(currentBook.id, utterance.speaker, utterance.text) else null
        if (mode == ProsodyPlanner.Mode.PHRASES && planned != null) {
            if (prosodyContextBlocks !== currentChapter.blocks) {
                prosodyContextBlocks = currentChapter.blocks
                prosodyContext = ProsodyPlanningContext(currentChapter.blocks)
            }
            val units = ProsodyPlanner.plan(
                utterance, speechRate, prosodyConfiguration.policy,
                prosodyContext?.protectedRanges(utterance).orEmpty()
            )
            planned.speakPlanned(PlannedSpeechRequest(utterance, units, prosodyConfiguration), utteranceId, voice)
        } else synthesizer?.speakUtterance(utterance, speechRate, utteranceId, voice)
    }

    private fun fallbackToSystemTts() {
        val current = synthesizer ?: return
        if (fallbackActive || isSystemEngine(current)) return
        // BUG-001: the fallback must create a *system* engine. Rebuilding via
        // the settings factory just recreated the same broken cloud engine in
        // an endless (and billable) loop.
        val factory = fallbackSynthesizerFactory ?: return
        synthesizer?.stop()
        synthesizer?.shutdown()
        synthesizer = null
        pendingReady.clear()
        preparedChapterKey = null
        fallbackActive = true
        val created = factory(synthesizerListener)
        synthesizer = created
        (created as? PlannedTtsSynthesizer)?.configureProsody(prosodyConfiguration)
        updateState {
            it.copy(
                canCacheBook = canCacheWholeBook(created),
                // 6-6：把"已回退系统语音"告诉用户 —— 音色会变，否则他只察觉声音突然不同。
                degradedReason = DegradedReason.FALLBACK_TO_SYSTEM
            )
        }
        if (created.isReady) loadAndSpeakCurrent() else pendingReady += { loadAndSpeakCurrent() }
    }

    /**
     * BUG-002: an engine that failed to initialize used to just pause() while
     * the dead instance kept occupying `synthesizer`, so every later resume()
     * queued its callback behind a ready that never came — playback was stuck
     * until the service restarted. Non-system engines fall back (BUG-001);
     * a system/fallback engine that itself fails is dropped so the next
     * resume() rebuilds a fresh one.
     */
    private fun handleInitFailed() {
        val current = synthesizer ?: return
        if (fallbackSynthesizerFactory != null && !fallbackActive && !isSystemEngine(current)) {
            fallbackToSystemTts()
            return
        }
        synthesizer?.stop()
        synthesizer?.shutdown()
        synthesizer = null
        pendingReady.clear()
        if (playing) pause()
    }

    private fun handleSynthesizerReady() {
        updateState {
            it.copy(canCacheBook = canCacheWholeBook(synthesizer))
        }
        pendingReady.toList().forEach { it() }
        pendingReady.clear()
    }

    private fun handleUtteranceStart(utteranceId: String) {
        if (!playing) return
        if (utteranceId == utteranceIdFor(chapterIndex, sentenceIndex, segmentIndex, speakAttempt)) {
            // Only a successful start clears the error streak.
            consecutiveErrors = 0
            updateState { it.copy(isPlaying = true) }
        }
    }

    private suspend fun handleUtteranceDone(utteranceId: String) {
        if (utteranceId != utteranceIdFor(chapterIndex, sentenceIndex, segmentIndex, speakAttempt) || !playing) return
        val version = navigationVersion
        // 句内还有片段（旁白段→引语段）就继续；片段读完推进到下一句。
        val segmentCount = chapter?.segmentsOf(sentenceIndex)?.size ?: 0
        if (segmentIndex + 1 < segmentCount) {
            segmentIndex++
            speakNow()
        } else {
            // Q2-c04b：整句读完才停；句内片段（旁白→引语）之间不停，
            // 否则多声片段会被切得一顿一顿。
            delay(SENTENCE_END_PAUSE_MILLIS)
            // Controls and another completion may have superseded this request during the pause.
            if (version != navigationVersion || !playing ||
                utteranceId != utteranceIdFor(chapterIndex, sentenceIndex, segmentIndex, speakAttempt)) return
            sentenceIndex++
            segmentIndex = 0
            loadAndSpeakCurrent()
        }
    }

    private fun handleUtteranceError(utteranceId: String) {
        if (utteranceId != utteranceIdFor(chapterIndex, sentenceIndex, segmentIndex, speakAttempt) || !playing) return
        if (playingOfflinePack) {
            pause()
            updateState { it.copy(offlineAudioMissing = true) }
            return
        }
        consecutiveErrors++
        if (consecutiveErrors >= 25) {
            pause()
            // 6-6：连续失败导致静默暂停是最费解的状态（"突然停了、没原因"），必须显式说明。
            updateState { it.copy(degradedReason = DegradedReason.PAUSED_AFTER_ERRORS) }
            return
        }
        val segmentCount = chapter?.segmentsOf(sentenceIndex)?.size ?: 0
        if (segmentIndex + 1 < segmentCount) {
            segmentIndex++
            speakNow()
        } else {
            sentenceIndex++
            segmentIndex = 0
            loadAndSpeakCurrent()
        }
    }

    private fun waitingForChapter(): Boolean = chapterReadyDeferred != null

    // ── Progress ──────────────────────────────────────────────────────────

    private fun scheduleProgressSave() {
        progressSaveJob?.cancel()
        progressSaveJob = scope.launch {
            delay(progressSaveDelayMs)
            saveProgressNow()
        }
    }

    private fun saveProgressNow() {
        val currentBook = book ?: return
        val chapter = chapterIndex
        val sentence = sentenceIndex
        progressSaveJob?.cancel()
        progressSaveJob = null
        if (clampSavedSentence) return
        onProgressSave(currentBook, chapter, sentence)
    }

    // ── State / helpers ───────────────────────────────────────────────────

    private fun setState(newState: TtsPlaybackState) {
        state = newState.copy(prosodyMode = prosodyConfiguration.policy.mode)
        onState(state)
    }

    private fun clearPackRegenerationPermission() {
        if (!prosodyConfiguration.allowAudioPackRegeneration) return
        prosodyConfiguration = prosodyConfiguration.copy(allowAudioPackRegeneration = false)
        (synthesizer as? PlannedTtsSynthesizer)?.configureProsody(prosodyConfiguration)
    }

    /**
     * 退出降级态：引擎不再用系统语音兜底，同时清掉给用户看的降级原因
     * （第四轮审查 6-6）。开始/切换播放、待机、显式停止、重配引擎都算"重新来"。
     */
    private fun clearFallbackState() {
        fallbackActive = false
        if (state.degradedReason != null) {
            updateState { it.copy(degradedReason = null) }
        }
    }

    private fun updateState(transform: (TtsPlaybackState) -> TtsPlaybackState) {
        state = transform(state).copy(prosodyMode = prosodyConfiguration.policy.mode)
        onState(state)
    }

    private fun utteranceIdFor(chapter: Int, sentence: Int, segment: Int, attempt: Int): String =
        (book?.id.orEmpty()) + ":" + chapter + ":" + sentence + ":" + segment + ":" + attempt
}
