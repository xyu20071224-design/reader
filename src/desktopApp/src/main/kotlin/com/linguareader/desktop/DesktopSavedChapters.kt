package com.linguareader.desktop

import com.linguareader.shared.data.Book
import com.linguareader.shared.data.BookScopedStore
import com.linguareader.shared.data.replaceFileAtomically
import com.linguareader.shared.tts.TtsCacheKey
import com.linguareader.shared.tts.TtsChapter
import com.linguareader.shared.tts.TtsPipelineContract
import com.linguareader.shared.tts.TtsUtterance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID
import javax.sound.sampled.AudioSystem

internal enum class SavedChapterStatus { QUEUED, RUNNING, PARTIAL, READY, FAILED }

internal data class SavedChapterKey(val bookId: String, val index: Int)

internal data class SavedChapterItem(
    val key: SavedChapterKey,
    val addedAt: Long,
    val status: SavedChapterStatus,
    val done: Int = 0,
    val total: Int = 0,
    val bytes: Long = 0L,
    val playable: Boolean = false,
    val rebuildId: String? = null,
    val error: String? = null
)

/** A pending plan is resumable. The completed plan remains available during a rebuild. */
internal class DesktopSavedChapters(profileDirectory: File) : BookScopedStore {
    private val root = File(profileDirectory.canonicalFile, "desktop-saved-tts")

    private data class Plan(val id: String, val addedAt: Long, val content: String, val voice: String, val total: Int) {
        fun json() = JSONObject().put("pipeline", TtsPipelineContract.VERSION).put("id", id)
            .put("addedAt", addedAt).put("content", content).put("voice", voice).put("total", total)

        fun part(directory: File, index: Int) = File(directory, "$id-$index.audio")
    }

    fun hasPublished(bookId: String, index: Int) = index >= 0 &&
        File(directory(SavedChapterKey(bookId, index)), ACTIVE).isFile

    fun publishedRevision(bookId: String, index: Int): String? =
        readPlan(directory(SavedChapterKey(bookId, index)), ACTIVE)?.id

    fun open(book: Book, chapter: TtsChapter): ((TtsUtterance) -> ByteArray?)? {
        val directory = existing(directory(SavedChapterKey(book.id, chapter.chapterIndex))) ?: return null
        val plan = readPlan(directory, ACTIVE) ?: return null
        if (plan.addedAt != book.addedAt || plan.content != contentKey(chapter) || plan.total != chapter.utterances.size) return null
        if ((0 until plan.total).any { !audioExists(plan.part(directory, it)) }) return null
        val positions = chapter.utterances.withIndex().associate { it.value to it.index }
        return { utterance -> positions[utterance]?.let { readAudio(plan.part(directory, it)) } }
    }

    fun inventory(): List<SavedChapterItem> = children(root).flatMap { book ->
        children(book).mapNotNull { chapter ->
            val index = chapter.name.toIntOrNull()?.takeIf { it >= 0 } ?: return@mapNotNull null
            item(SavedChapterKey(book.name, index), verify = true)
        }
    }

    fun item(key: SavedChapterKey, verify: Boolean = false): SavedChapterItem? {
        val directory = existing(directory(key)) ?: return null
        val request = readJson(File(directory, REQUEST))
        val draft = readPlan(directory, DRAFT)
        val active = readPlan(directory, ACTIVE)
        val addedAt = request?.optLong("addedAt") ?: draft?.addedAt ?: active?.addedAt ?: return null
        val playable = active != null && active.addedAt == addedAt && completedParts(directory, active, verify) == active.total
        val progress = draft?.takeIf { it.addedAt == addedAt } ?: active?.takeIf { it.addedAt == addedAt }
        val done = progress?.let { if (it == active && playable) it.total else completedParts(directory, it, verify) } ?: 0
        val requested = SavedChapterStatus.entries.firstOrNull { it.name == request?.optString("status") }
        val rebuildId = request?.optString("rebuildId")?.takeIf(::isPlanId)
        val status = when {
            playable && draft == null && rebuildId == null -> SavedChapterStatus.READY
            requested == SavedChapterStatus.RUNNING -> SavedChapterStatus.QUEUED
            requested != null && requested != SavedChapterStatus.READY -> requested
            else -> SavedChapterStatus.PARTIAL
        }
        return SavedChapterItem(key, addedAt, status, done, progress?.total ?: 0,
            children(directory).filter { it.extension == "audio" }.sumOf { it.length() }, playable,
            rebuildId, request?.optString("error")?.takeIf(String::isNotBlank))
    }

    fun writeRequest(item: SavedChapterItem) {
        val dir = createDirectory(directory(item.key))
        val json = JSONObject().put("addedAt", item.addedAt).put("status", item.status.name)
        item.rebuildId?.let { json.put("rebuildId", it) }
        item.error?.let { json.put("error", it) }
        atomicWrite(File(dir, REQUEST), json.toString().toByteArray())
    }

    suspend fun generate(
        book: Book,
        chapter: TtsChapter,
        configuration: String,
        rebuildId: String?,
        synthesize: suspend (TtsUtterance) -> ByteArray,
        onDraft: (SavedChapterItem) -> Unit
    ): SavedChapterItem = withContext(Dispatchers.IO) {
        val key = SavedChapterKey(book.id, chapter.chapterIndex)
        val directory = createDirectory(directory(key))
        val parts = chapter.utterances
        if (parts.isEmpty()) throw SavedChapterFailure("本章没有可朗读的文字。")
        val content = contentKey(chapter)
        val active = readPlan(directory, ACTIVE)
        val draft = readPlan(directory, DRAFT)
        val previous = (draft ?: active)?.takeIf {
            (rebuildId == null || it.id == rebuildId) && it.addedAt == book.addedAt && it.content == content
        }
        if (previous != null && previous.voice != configuration) {
            throw SavedChapterFailure("语音设置已变化，恢复原设置后可续传，或重建本章。")
        }
        val freshId = rebuildId?.takeUnless { it == draft?.id || it == active?.id }
        val plan = previous?.takeIf { it.total == parts.size }
            ?: Plan(freshId ?: UUID.randomUUID().toString(), book.addedAt, content, configuration, parts.size)

        currentCoroutineContext().ensureActive()
        atomicWrite(File(directory, DRAFT), plan.json().toString().toByteArray())
        writeRequest(SavedChapterItem(key, book.addedAt, SavedChapterStatus.RUNNING))
        prune(directory, setOfNotNull(plan.id, active?.id))
        var done = (0 until plan.total).count { readAudio(plan.part(directory, it)) != null }
        val info = requireNotNull(item(key)).copy(status = SavedChapterStatus.RUNNING, done = done)
        onDraft(info)
        var bytes = info.bytes
        parts.forEachIndexed { index, part ->
            currentCoroutineContext().ensureActive()
            val file = plan.part(directory, index)
            if (readAudio(file) == null) {
                val payload = synthesize(part)
                currentCoroutineContext().ensureActive()
                if (!hasReadableAudio(payload)) throw SavedChapterFailure("语音服务返回了无法播放的音频。")
                bytes -= file.length()
                val verified = digest(file, payload) + payload
                atomicWrite(file, verified)
                bytes += verified.size
                onDraft(info.copy(done = ++done, bytes = bytes))
            }
        }
        currentCoroutineContext().ensureActive()
        replaceFileAtomically(File(directory, DRAFT), File(directory, ACTIVE))
        prune(directory, setOf(plan.id))
        requireNotNull(item(key)).copy(status = SavedChapterStatus.READY, error = null)
    }

    fun delete(key: SavedChapterKey) {
        val dir = existing(directory(key)) ?: return
        for (entry in children(dir)) {
            if (!entry.isFile) throw IOException("Unexpected entry in saved chapter")
            Files.delete(entry.toPath())
        }
        Files.delete(dir.toPath())
    }

    override val storeId = "desktop_saved_tts"
    override fun storageRoots() = listOf(root)
    override suspend fun deleteBookData(book: Book) = withContext(Dispatchers.IO) {
        val directory = existing(directory(SavedChapterKey(book.id, 0)).parentFile) ?: return@withContext
        for (item in children(directory)) {
            val index = item.name.toIntOrNull()?.takeIf { it >= 0 } ?: throw IOException("Unexpected saved chapter entry")
            delete(SavedChapterKey(book.id, index))
        }
        Files.delete(directory.toPath())
    }

    private fun directory(key: SavedChapterKey): File {
        require(key.bookId.isNotBlank() && key.bookId !in setOf(".", "..") && key.bookId.none { it in "/\\:" })
        require(key.index >= 0)
        return File(File(root, key.bookId), key.index.toString())
    }

    private fun readPlan(directory: File, name: String): Plan? = runCatching {
        val json = readJson(File(directory, name)) ?: return null
        require(json.getInt("pipeline") == TtsPipelineContract.VERSION)
        val id = json.getString("id")
        require(isPlanId(id))
        Plan(id, json.getLong("addedAt"), json.getString("content"), json.getString("voice"), json.getInt("total"))
            .takeIf { it.total > 0 }
    }.getOrNull()

    private fun isPlanId(id: String) = runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false)

    private fun readJson(file: File): JSONObject? = runCatching {
        existing(file)?.let { JSONObject(it.readText()) }
    }.getOrNull()

    private fun contentKey(chapter: TtsChapter) = TtsCacheKey.sha256Hex(buildString {
        append(TtsPipelineContract.VERSION)
        for (part in chapter.utterances) {
            append(':').append(part.sentenceIndex).append(':').append(part.segmentIndex)
            append(':').append(part.speaker.length).append(':').append(part.speaker)
            append(':').append(part.text.length).append(':').append(part.text)
        }
    })

    private fun completedParts(directory: File, plan: Plan, verify: Boolean) = children(directory).count { file ->
        if (file.extension != "audio" || !file.name.startsWith("${plan.id}-")) return@count false
        val index = file.nameWithoutExtension.substringAfterLast('-').toIntOrNull() ?: return@count false
        if (index !in 0 until plan.total || file != plan.part(directory, index)) return@count false
        if (verify) readAudio(file) != null else audioExists(file)
    }

    private fun audioExists(file: File) = file.isFile && file.length() > SHA_BYTES

    private fun readAudio(file: File): ByteArray? = runCatching {
        val bytes = existing(file)?.readBytes() ?: return null
        if (bytes.size <= SHA_BYTES) return null
        bytes.copyOfRange(SHA_BYTES, bytes.size).takeIf {
            MessageDigest.isEqual(digest(file, it), bytes.copyOf(SHA_BYTES))
        }
    }.getOrNull()

    private fun digest(file: File, bytes: ByteArray) = MessageDigest.getInstance("SHA-256").run {
        update(file.name.toByteArray(Charsets.UTF_8))
        digest(bytes)
    }

    private fun prune(directory: File, keep: Set<String>) {
        children(directory).filter {
            (it.extension == "audio" && it.name.substringBeforeLast('-') !in keep) ||
                (it.extension == "tmp" && it.name.startsWith(".saving-"))
        }
            .forEach { it.delete() }
    }

    private fun children(directory: File): List<File> = existing(directory)?.listFiles()?.asList().orEmpty()

    private fun existing(file: File): File? {
        if (!Files.exists(file.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) return null
        if (file.toPath().toRealPath() != file.toPath()) throw IOException("Redirected saved chapter path")
        return file
    }

    private fun createDirectory(directory: File): File {
        if (existing(directory) == null) {
            // Create one level at a time so a redirected parent cannot create files outside the profile.
            createDirectory(directory.parentFile)
            Files.createDirectory(directory.toPath())
        }
        if (!directory.isDirectory) throw IOException("Cannot create saved chapter directory")
        return directory
    }

    private fun atomicWrite(target: File, contents: ByteArray) {
        val temp = File.createTempFile(".saving-", ".tmp", target.parentFile)
        try {
            temp.writeBytes(contents)
            replaceFileAtomically(temp, target)
        } finally {
            temp.delete()
        }
    }

    private companion object {
        const val ACTIVE = "saved.json"
        const val DRAFT = "pending.json"
        const val REQUEST = "request.json"
        const val SHA_BYTES = 32
    }
}

internal class SavedChapterFailure(message: String) : IOException(message)

private fun hasReadableAudio(bytes: ByteArray) = runCatching {
    AudioSystem.getAudioInputStream(ByteArrayInputStream(bytes)).use { input ->
        val format = input.format
        val pcm = javax.sound.sampled.AudioFormat(format.sampleRate, 16, format.channels, true, false)
        AudioSystem.getAudioInputStream(pcm, input).use { it.read(ByteArray(maxOf(pcm.frameSize, 8192))) > 0 }
    }
}.getOrDefault(false)
