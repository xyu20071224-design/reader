package com.linguareader.desktop

import com.linguareader.shared.packs.InstalledPack
import com.linguareader.shared.tts.TtsCacheKey
import com.linguareader.shared.tts.TtsPipelineContract
import com.linguareader.shared.tts.TtsUtterance
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes

/** Stable track selection per chapter. The player asks for the same coordinates as Android. */
internal class DesktopPackAudio(private val repository: DesktopPackRepository) {
    private data class Clip(val file: File, val bytes: Long) {
        fun available(): Boolean = file.isFile && file.length().let { it > 0 && (bytes < 0 || it == bytes) }
    }
    private data class Track(val engine: String, val voice: String)
    private data class RegistryIdentity(val key: Any?, val modified: java.nio.file.attribute.FileTime, val size: Long)
    private val registryFile = File(repository.packsRoot, "registry.json")
    private var registryIdentity: RegistryIdentity? = null
    private var index: Map<Pair<String, Int>, Map<String, List<Clip>>> = emptyMap()

    fun hasBook(bookId: String): Boolean = recordings().keys.any { it.first == bookId }

    fun hasChapter(bookId: String, chapterIndex: Int): Boolean =
        recordings().containsKey(bookId to chapterIndex)

    fun audio(utterance: TtsUtterance, utteranceId: String): ByteArray? {
        val parts = utteranceId.split(':')
        if (parts.size != 5) return null
        val chapter = parts[1].toIntOrNull() ?: return null
        val clips = recordings()[parts[0] to chapter]
            ?.get(TtsCacheKey.fileName(utterance.sentenceIndex, utterance.segmentIndex)).orEmpty()
        return clips.firstNotNullOfOrNull { clip ->
            if (clip.available()) runCatching { clip.file.readBytes() }.getOrNull()?.takeIf { it.isNotEmpty() } else null
        }
    }

    @Synchronized
    private fun recordings(): Map<Pair<String, Int>, Map<String, List<Clip>>> {
        val attributes = runCatching { Files.readAttributes(registryFile.toPath(), BasicFileAttributes::class.java) }
            .getOrNull()
        val identity = attributes?.let { RegistryIdentity(it.fileKey(), it.lastModifiedTime(), it.size()) }
        if (identity == registryIdentity) return index
        val chapters = mutableMapOf<Pair<String, Int>, MutableMap<Track, MutableMap<String, MutableList<Clip>>>>()
        for (pack in repository.snapshot().registry.packs.sortedByDescending(InstalledPack::installedAt)) {
            val payload = pack.manifest.audioPayload ?: continue
            if (payload.pipelineVersion != TtsPipelineContract.VERSION) continue
            val track = Track(payload.engineTag, payload.voice)
            val segment = TtsCacheKey.segmentDir(track.engine, track.voice, payload.pipelineVersion)
            val declaredChapters = payload.chapters.mapTo(mutableSetOf()) { it.index }
            for (entry in pack.manifest.files) {
                val path = entry.path.split('/')
                if (path.size != 4 || path[0] != "audio" || path[2] != segment || !clipName.matches(path[3])) continue
                val chapter = path[1].toIntOrNull() ?: continue
                if (chapter !in declaredChapters) continue
                chapters.getOrPut(payload.bookId to chapter) { mutableMapOf() }
                    .getOrPut(track) { mutableMapOf() }
                    .getOrPut(path[3]) { mutableListOf() }
                    .add(Clip(File(pack.root(repository.packsRoot), entry.path), entry.bytes))
            }
        }
        index = chapters.mapValues { (_, tracks) ->
            tracks.values.maxBy { clips -> clips.values.count { variants -> variants.any(Clip::available) } }
        }
        registryIdentity = identity
        return index
    }

    private companion object {
        val clipName = Regex("""s\d+-\d+\.mp3""")
    }
}
