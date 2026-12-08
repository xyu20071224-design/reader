package com.linguareader.app.tts

import com.linguareader.app.packs.OfflineAudioFiles
import com.linguareader.app.packs.PackRepository
import com.linguareader.app.packs.offlineAudioFiles
import com.linguareader.shared.packs.PackRegistry
import com.linguareader.shared.tts.TtsUtterance
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Requires no TTS engine, credentials or network connection. */
internal class OfflinePackSynthesizer(
    private val packs: PackRepository,
    private val listener: TtsSynthesizerListener,
    private val savedFile: suspend (UtteranceRef) -> java.io.File? = { null }
) : TtsSynthesizer {
    override val isReady = true
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val player = SpeechFilePlayer()
    private var request: Job? = null
    private var generation = 0L
    private var cachedRegistry: PackRegistry? = null
    private var cachedBookId: String? = null
    private var files: OfflineAudioFiles? = null

    private val indexMutex = Mutex()

    private suspend fun resolve(ref: UtteranceRef, text: String, speaker: String) = indexMutex.withLock {
        savedFile(ref)?.let { return@withLock it }
        val registry = packs.registry()
        if (registry !== cachedRegistry || cachedBookId != ref.bookId) {
            files = packs.offlineAudioFiles(ref.bookId, registry)
            cachedRegistry = registry
            cachedBookId = ref.bookId
        }
        files?.file(ref.chapterIndex, ref.sentenceIndex, ref.segmentIndex, text, speaker)
    }

    override fun speak(text: String, rate: Float, utteranceId: String, voice: String?) =
        speakRecording(text, SpeakerRuleTagger.NARRATOR, rate, utteranceId)

    override fun speakUtterance(utterance: TtsUtterance, rate: Float, utteranceId: String, voice: String?) =
        speakRecording(utterance.text, utterance.speaker, rate, utteranceId)

    private fun speakRecording(text: String, speaker: String, rate: Float, utteranceId: String) {
        stop()
        val active = generation
        request = scope.launch {
            val ref = parseUtteranceId(utteranceId)
            val file = ref?.let { withContext(Dispatchers.IO) { resolve(it, text, speaker) } }
            if (generation != active) return@launch
            if (file == null) listener.onError(utteranceId)
            else player.play(file, rate, utteranceId, listener) { generation == active }
        }
    }

    override fun stop() {
        generation++
        request?.cancel()
        player.stop()
    }

    override fun shutdown() {
        stop()
        scope.cancel()
    }
}
