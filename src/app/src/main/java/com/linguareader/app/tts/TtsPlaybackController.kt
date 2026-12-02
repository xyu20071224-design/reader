package com.linguareader.app.tts

import android.content.Context
import com.linguareader.app.data.Book
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import com.linguareader.shared.tts.ProsodyPlanner

/**
 * Thin UI-facing facade over [TtsPlaybackService]. The reader screen talks to
 * this object; the service owns the queue, synthesizer and media session.
 */
object TtsPlaybackController {
    val state: StateFlow<TtsPlaybackState> get() = TtsPlaybackService.state

    val packVoiceFallback: StateFlow<PackVoiceFallbackNotice?> get() = PackVoiceFallbackMonitor.state

    fun onVoiceResourcesChanged() = TtsPlaybackService.onVoiceResourcesChanged()

    val chapterRequests: SharedFlow<Int> get() = TtsPlaybackService.chapterRequests

    /** Opens the listening session without playing; the user picks the start. */
    fun startStandby(
        context: Context,
        book: Book,
        chapterIndex: Int
    ) = TtsPlaybackService.startStandby(context, book, chapterIndex)

    fun startFromBlockOffset(
        context: Context,
        book: Book,
        chapterIndex: Int,
        blockText: String,
        blockOffset: Int
    ) = TtsPlaybackService.startFromBlockOffset(
        context,
        book,
        chapterIndex,
        blockText,
        blockOffset
    )

    fun toggle(context: Context) = TtsPlaybackService.toggle(context)

    fun playOfflineChapter(context: Context, book: Book, chapterIndex: Int) =
        TtsPlaybackService.playOfflineChapter(context, book, chapterIndex)

    fun resumeMissingAudio(context: Context, useSystem: Boolean) =
        TtsPlaybackService.resumeMissingAudio(context, useSystem)

    fun pause(context: Context) = TtsPlaybackService.pause(context)

    fun resume(context: Context) = TtsPlaybackService.resume(context)

    fun next(context: Context) = TtsPlaybackService.next(context)

    fun previous(context: Context) = TtsPlaybackService.previous(context)

    fun stop(context: Context) = TtsPlaybackService.stop(context)

    fun setRate(context: Context, rate: Float) = TtsPlaybackService.setRate(context, rate)

    fun prosodyMode(context: Context): ProsodyPlanner.Mode = ProsodySettings.mode(context)

    fun setProsodyMode(
        context: Context,
        mode: ProsodyPlanner.Mode,
        allowAudioPackRegeneration: Boolean = false
    ) = TtsPlaybackService.setProsodyMode(context, mode, allowAudioPackRegeneration)

    fun cacheWholeBook(context: Context) = TtsPlaybackService.cacheWholeBook(context)

    fun onReaderChapterLoaded(bookId: String, chapterIndex: Int) =
        TtsPlaybackService.onReaderChapterLoaded(bookId, chapterIndex)

    fun onReaderChapterSelected(bookId: String, chapterIndex: Int) =
        TtsPlaybackService.onReaderChapterSelected(bookId, chapterIndex)

    /** Settings-sheet save: one replacement action, without preparing the old backend first. */
    fun onCloudSettingsChanged(context: Context, prosodyMode: ProsodyPlanner.Mode? = null) =
        TtsPlaybackService.onCloudSettingsChanged(context, prosodyMode)

    internal fun onBookContextChanged(bookId: String) =
        TtsPlaybackService.onBookContextChanged(bookId)
}
