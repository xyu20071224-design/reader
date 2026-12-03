package com.linguareader.app.packs

import com.linguareader.app.data.Book
import com.linguareader.app.tts.BookVoiceMap
import com.linguareader.app.tts.CloudTtsSettings
import com.linguareader.app.tts.PackVoiceSelectionPolicy
import com.linguareader.app.tts.SpeakerRuleTagger
import com.linguareader.app.tts.TtsEngineMode
import com.linguareader.app.tts.TtsLanguage
import com.linguareader.app.tts.TtsTextExtractor
import com.linguareader.app.tts.VoiceLibraryLoader
import com.linguareader.app.tts.VoiceMapRepository
import com.linguareader.shared.packs.InstalledPack
import com.linguareader.shared.packs.PackRegistry
import com.linguareader.shared.tts.TtsCacheKey
import com.linguareader.shared.tts.TtsPipelineContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

internal fun PackRegistry.hasCurrentAudio(bookId: String): Boolean = packs.any {
    val audio = it.manifest.audioPayload
    audio?.bookId == bookId && audio.pipelineVersion == TtsPipelineContract.VERSION
}

data class OfflineChapterCoverage(val availableSegments: Int, val totalSegments: Int) {
    val complete: Boolean get() = totalSegments > 0 && availableSegments == totalSegments
}

/** Read only chapters for which the installed manifest actually declares speech files. */
suspend fun PackRepository.offlineAudioCoverage(book: Book): Map<Int, OfflineChapterCoverage> = withContext(Dispatchers.IO) {
    val files = offlineAudioFiles(book.id, registry())
    buildMap {
        for (index in files.declaredChapters) {
            ensureActive()
            if (index !in book.chapters.indices) continue
            // Each extractor caches its chapter. Release it between iterations for large audiobooks.
            val chapter = try { TtsTextExtractor().chapter(book, index) } catch (_: IOException) { continue }
            val spoken = chapter.utterances
            val available = spoken.count { u -> files.file(index, u.sentenceIndex, u.segmentIndex, u.text, u.speaker) != null }
            if (available > 0) put(index, OfflineChapterCoverage(available, spoken.size))
        }
    }
}

internal suspend fun PackRepository.offlineAudioFiles(bookId: String, snapshot: PackRegistry): OfflineAudioFiles {
    val settings = CloudTtsSettings.load(appContext)
    // Read saved preferences only. An installed recording never needs a live voice catalog.
    val voices = if (settings.multiVoiceEnabled) VoiceMapRepository(appContext).load(bookId) else null
    return OfflineAudioFiles(snapshot, packsRoot, bookId, settings, voices)
}

internal class OfflineAudioFiles(
    registry: PackRegistry,
    root: File,
    bookId: String,
    private val settings: CloudTtsSettings,
    private val voices: BookVoiceMap? = null
) {
    private data class Clip(val file: File, val bytes: Long) {
        fun available() = file.isFile && file.length().let { it > 0 && (bytes < 0 || it == bytes) }
    }
    private data class Track(val engine: String, val voice: String)
    private class Recording(val track: Track) {
        val clips = mutableMapOf<String, MutableList<Clip>>()
    }
    private val chapters = mutableMapOf<Int, MutableMap<Track, Recording>>()
    private val fallbackTracks = mutableMapOf<Int, Recording>()
    val declaredChapters: Set<Int> get() = chapters.keys
    private val engine = if (settings.mode == TtsEngineMode.SYSTEM) null else VoiceLibraryLoader.engineKey(settings)

    init {
        for (pack in registry.packs.sortedByDescending(InstalledPack::installedAt)) {
            val audio = pack.manifest.audioPayload ?: continue
            if (audio.bookId != bookId || audio.pipelineVersion != TtsPipelineContract.VERSION) continue
            val voiceDir = TtsCacheKey.segmentDir(audio.engineTag, audio.voice, audio.pipelineVersion)
            val track = Track(audio.engineTag, audio.voice)
            val declared = audio.chapters.mapTo(mutableSetOf()) { it.index }
            for (entry in pack.manifest.files) {
                val parts = entry.path.split('/')
                if (parts.size != 4 || parts[0] != "audio" || parts[2] != voiceDir) continue
                val chapter = parts[1].toIntOrNull() ?: continue
                if (chapter !in declared || !CLIP_NAME.matches(parts[3])) continue
                val tracks = chapters.getOrPut(chapter) { mutableMapOf() }
                val recording = tracks.getOrPut(track) { Recording(track) }
                recording.clips.getOrPut(parts[3]) { mutableListOf() }.add(Clip(File(pack.root(root), entry.path), entry.bytes))
            }
        }
    }

    fun file(chapter: Int, sentence: Int, segment: Int, text: String, speaker: String): File? {
        val tracks = chapters[chapter] ?: return null
        val mapped = voices?.voiceFor(speaker, TtsLanguage.of(text))
        val roleVoice = if (speaker.equals(SpeakerRuleTagger.NARRATOR, ignoreCase = true)) settings.narratorVoice else settings.dialogueVoice
        val preferred = mapped ?: roleVoice.takeIf(String::isNotBlank)
            ?: PackVoiceSelectionPolicy.defaultVoice(text, settings) { true }.voiceId
        // Keep one recording per chapter/role. A missing clip must not silently switch narrators.
        val recording = if (engine == null || preferred == null) null else tracks[Track(engine, preferred)]
        val selected = recording ?: fallbackTracks.getOrPut(chapter) {
            tracks.values.maxBy { track -> track.clips.values.count { copies -> copies.any { it.available() } } }
        }
        return selected.clips[TtsCacheKey.fileName(sentence, segment)]?.firstOrNull { it.available() }?.file
    }

    private companion object {
        val CLIP_NAME = Regex("""s\d+-\d+\.mp3""")
    }
}
