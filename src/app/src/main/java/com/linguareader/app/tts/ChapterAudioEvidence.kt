package com.linguareader.app.tts

import com.linguareader.shared.data.replaceFileAtomically
import com.linguareader.shared.importer.ImportSupport
import com.linguareader.shared.tts.TtsUtterance
import kotlinx.coroutines.sync.Mutex
import java.io.File
import java.io.IOException

/** Shared by interactive playback and explicit saves, including different synthesizer instances. */
internal object ChapterAudioEvidence {
    private val locks = Array(127) { Mutex() }

    fun lock(file: File): Mutex = locks[(file.absolutePath.hashCode() and Int.MAX_VALUE) % locks.size]

    fun identity(segmentDirectory: String, voice: String, spoken: String, configuration: String): String =
        CloudSynthesisIdentity.hash(segmentDirectory, voice, spoken, configuration)

    fun checksum(file: File): String = ImportSupport.sha256(file)

    data class Receipt(val identity: String, val bytes: Long, val sha256: String)

    fun receipt(file: File): Receipt? {
        val proof = File(file.parentFile, file.name + ".proof")
        if (!file.isFile || !proof.isFile || proof.length() > 256) return null
        return try {
            val values = proof.readLines()
            val size = values.getOrNull(1)?.toLongOrNull() ?: return null
            if (values.size != 3 || size <= 0 || size != file.length()) return null
            Receipt(values[0], size, values[2])
        } catch (_: IOException) { null }
    }

    private data class Verified(val modified: Long, val receipt: Receipt)
    private val verifiedFiles = object : LinkedHashMap<String, Verified>(256, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Verified>?): Boolean = size > 4096
    }

    fun verified(file: File, identity: String, forceHash: Boolean = false): Boolean {
        val record = receipt(file) ?: return false
        if (record.identity != identity) return false
        val signature = Verified(file.lastModified(), record)
        val key = file.absolutePath
        if (!forceHash && synchronized(verifiedFiles) { verifiedFiles[key] == signature }) return true
        val matches = runCatching { checksum(file) == record.sha256 }.getOrDefault(false)
        synchronized(verifiedFiles) { if (matches) verifiedFiles[key] = signature else verifiedFiles.remove(key) }
        return matches
    }

    fun record(file: File, identity: String, checksum: String = checksum(file)) {
        val size = file.length()
        if (size <= 0) throw IOException("Empty audio segment")
        atomicText(File(file.parentFile, file.name + ".proof"), listOf(identity, size, checksum).joinToString("\n"))
    }

    fun atomicText(target: File, value: String) {
        val temp = File.createTempFile(".pending-", ".tmp", target.parentFile)
        try {
            temp.outputStream().use { output ->
                output.write(value.toByteArray(Charsets.UTF_8))
                output.fd.sync()
            }
            replaceFileAtomically(temp, target)
        } finally { temp.delete() }
    }
}

internal fun CloudTtsBackend.sourceFor(chapter: TtsChapter, part: TtsUtterance): String {
    val block = chapter.blocks.getOrNull(part.blockIndex) ?: return part.text
    if (part.offset < 0 || !block.startsWith(part.text, part.offset)) return part.text
    return sourceText(part.text, block, part.offset)
}

internal fun CloudTtsBackend.fileForSpokenText(file: File, original: String, source: String): File {
    val spoken = spokenText(source)
    if (spoken == original) return file
    return file.resolveSibling("${file.nameWithoutExtension}-${CloudSynthesisIdentity.hash(spoken)}.${file.extension}")
}
