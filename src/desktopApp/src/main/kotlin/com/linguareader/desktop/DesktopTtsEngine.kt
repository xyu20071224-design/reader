package com.linguareader.desktop

import com.linguareader.shared.app.AppContext
import com.linguareader.shared.data.Book
import com.linguareader.shared.data.LibraryRepository
import com.linguareader.shared.tts.TtsChapter
import com.linguareader.shared.tts.TtsPlaybackEngine
import com.linguareader.shared.tts.TtsPlaybackState
import com.linguareader.shared.tts.TtsSynthesizer
import com.linguareader.shared.tts.TtsSynthesizerListener
import com.linguareader.shared.tts.TtsUtterance
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.awt.EventQueue
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext

fun createDesktopTtsEngine(
    context: AppContext,
    library: LibraryRepository,
    onState: (TtsPlaybackState) -> Unit
): TtsPlaybackEngine = createDesktopTtsEngine(context, library, onState = onState, packAudio = null)

fun createDesktopTtsEngine(
    context: AppContext,
    library: LibraryRepository,
    onProgressSaveResult: (bookId: String, failed: Boolean) -> Unit,
    onState: (TtsPlaybackState) -> Unit
): TtsPlaybackEngine = createDesktopTtsEngine(context, library, null, onProgressSaveResult, onState = onState)

internal fun createDesktopTtsEngine(
    context: AppContext,
    library: LibraryRepository,
    packAudio: DesktopPackAudio? = null,
    onProgressSaveResult: (bookId: String, failed: Boolean) -> Unit = { _, _ -> },
    dispatcher: CoroutineDispatcher = DesktopAudioDispatcher,
    offlinePlayer: (TtsSynthesizerListener, (TtsUtterance, String, String?) -> ByteArray?) -> TtsSynthesizer =
        { listener, lookup -> DesktopCloudTtsSynthesizer(DesktopCloudTtsSettings(), listener, lookup) },
    onState: (TtsPlaybackState) -> Unit
): TtsPlaybackEngine {
    val ttsPrefs = context.prefs("cloud_tts")
    val playbackPrefs = context.prefs("listening")
    val characters = DesktopCharacterVoices { library.profiles.dataDir }
    val loaded = AtomicReference<LoadedDesktopChapter?>()
    lateinit var engine: TtsPlaybackEngine
    engine = TtsPlaybackEngine(
        synthesizerFactory = { listener ->
            DesktopCloudTtsSynthesizer(DesktopCloudTtsSettings.fromPrefs(ttsPrefs), listener)
        },
        chapterLoader = { book, chapterIndex ->
            val profile = library.profiles.dataDir
            library.profiles.requireActiveBook(book)
            val prior = loaded.get()?.takeIf { it.profile == profile && it.book === book && it.chapter.chapterIndex == chapterIndex }
            val chapter = prior?.chapter ?: loadDesktopTtsChapter(book, chapterIndex)
            if (engine.playingOfflinePack) {
                val recording = withContext(Dispatchers.IO) {
                    val store = DesktopSavedChapters(profile)
                    val revision = store.publishedRevision(book.id, chapterIndex)
                    if (prior != null && prior.revision == revision && prior.offline) prior
                    else LoadedDesktopChapter(profile, book, chapter, revision, store.open(book, chapter), offline = true)
                }
                if (profile == library.profiles.dataDir && engine.currentBook === book) loaded.set(recording)
            } else {
                loaded.set(LoadedDesktopChapter(profile, book, chapter))
            }
            chapter
        },
        isSystemEngine = { (it as? DesktopCloudTtsSynthesizer)?.isSystemVoice == true },
        onChapterRequest = { },
        onBookSwitched = { loaded.set(null) },
        onProgressSave = { book, chapterIndex, sentenceIndex ->
            val failed = try {
                runBlocking { library.saveListeningProgress(book, chapterIndex, sentenceIndex) }
                false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IOException) {
                true
            }
            onProgressSaveResult(book.id, failed)
        },
        onState = onState,
        initialSpeechRate = playbackPrefs.getString("speech_rate")?.toFloatOrNull() ?: 1f,
        onSpeechRateChanged = { playbackPrefs.putString("speech_rate", it.toString()) },
        dispatcher = dispatcher,
        chapterReadyTimeoutMs = 0L,
        voiceForSpeaker = { book, speaker, _ ->
            characters.voiceForSpeaker(book, speaker, DesktopCloudTtsSettings.fromPrefs(ttsPrefs).provider)
        },
        hasOfflineAudio = { id -> packAudio?.hasBook(id) == true },
        hasSavedChapter = { id, index -> DesktopSavedChapters(library.profiles.dataDir).hasPublished(id, index) },
        offlineSynthesizerFactory = { listener ->
            offlinePlayer(listener) { utterance, id, _ ->
                val coordinates = id.split(':')
                val bookId = coordinates.getOrNull(0)
                val index = coordinates.getOrNull(1)?.toIntOrNull()
                val profile = library.profiles.dataDir
                val previous = loaded.get()?.takeIf {
                    it.profile == profile && it.book.id == bookId && it.chapter.chapterIndex == index
                }
                // A superseded seek may complete extraction after a newer seek was accepted.
                val audio = if (previous?.offline == true) previous.audio else {
                    val book = engine.currentBook
                    val chapter = engine.currentChapter
                    if (book != null && chapter != null && book.id == bookId && chapter.chapterIndex == index) {
                        library.profiles.requireActiveBook(book)
                        DesktopSavedChapters(profile).open(book, chapter)
                    } else null
                }
                val cached = audio?.invoke(utterance)
                cached ?: packAudio?.audio(utterance, id) ?: throw IOException("Saved audio unavailable")
            }
        }
    )
    if (engine.currentSpeechRate != 1f) onState(TtsPlaybackState(speechRate = engine.currentSpeechRate))
    return engine
}

private data class LoadedDesktopChapter(
    val profile: File,
    val book: Book,
    val chapter: TtsChapter,
    val revision: String? = null,
    val audio: ((TtsUtterance) -> ByteArray?)? = null,
    val offline: Boolean = false
)

/** Keep engine callbacks on the same event thread as the transport buttons. */
private object DesktopAudioDispatcher : CoroutineDispatcher() {
    override fun isDispatchNeeded(context: CoroutineContext) = !EventQueue.isDispatchThread()
    override fun dispatch(context: CoroutineContext, block: Runnable) = EventQueue.invokeLater(block)
}
