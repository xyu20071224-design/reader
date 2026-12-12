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

internal enum class SavedChapterStatus { QUEUED, RUNNING, PARTIAL, PAUSED_STORAGE, READY, FAILED }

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
internal class DesktopSavedChapters(
    profileDirectory: File,
    private val usableBytes: (File) -> Long = { Files.getFileStore(it.toPath()).usableSpace },
    private val writeBytes: (File, ByteArray) -> Unit = { file, bytes -> file.writeBytes(bytes) }
) : BookScopedStore {
    private val root = File(profileDirectory.canonicalFile, "desktop-saved-tts")
    private val writes = Any()
    @Volatile var limitBytes: Long? = null

    fun storage() = synchronized(writes) {
        var saved = 0L
        var unfinished = 0L
        var temporary = 0L
        for (chapter in chapterDirectories()) {
            val active = readPlan(chapter, ACTIVE)
            for (entry in chapterFiles(chapter)) {
                val bytes = entry.length()
                when {
                    isTemporary(entry) -> temporary += bytes
                    entry.name == ACTIVE || (entry.extension == "audio" && active != null &&
                        entry.name.startsWith("${active.id}-")) -> saved += bytes
                    else -> unfinished += bytes
                }
            }
        }
        ChapterStorage(saved, unfinished, temporary, limitBytes, availableBytes())
    }

    fun recover() = synchronized(writes) {
        for (chapter in chapterDirectories()) {
            val live = setOfNotNull(readPlan(chapter, ACTIVE)?.id, readPlan(chapter, DRAFT)?.id)
            if (live.isEmpty()) children(chapter).filter(::isTemporary).forEach { it.delete() }
            else prune(chapter, live)
        }
        inventory()
    }

    fun estimate(selections: List<ChapterEstimateSelection>): Long? {
        if (selections.isEmpty()) return null
        val samples = mutableMapOf<String, Pair<Long, Int>>()
        for (directory in chapterDirectories()) {
            val plans = listOfNotNull(readPlan(directory, ACTIVE), readPlan(directory, DRAFT)).distinctBy { it.id }
            for (plan in plans) {
                val configuration = plan.voice
                if (selections.none { it.configuration == configuration }) continue
                val (bytes, count) = samples[configuration] ?: (0L to 0)
                val files = children(directory).filter { it.extension == "audio" &&
                    it.name.startsWith("${plan.id}-") && audioExists(it) }
                samples[configuration] = (bytes + files.sumOf { it.length() }) to (count + files.size)
            }
        }
        return selections.sumOf { (key, chapter, addedAt, configuration, rebuildId) ->
            val directory = directory(key)
            val plan = (readPlan(directory, DRAFT) ?: readPlan(directory, ACTIVE))?.takeIf {
                (rebuildId == null || rebuildId == it.id) && it.voice == configuration &&
                    it.addedAt == addedAt && it.content == contentKey(chapter) && it.total == chapter.utterances.size
            }
            val remaining = chapter.utterances.size - (plan?.let { completedParts(directory, it, verify = false) } ?: 0)
            if (remaining == 0) return@sumOf 0L
            val (bytes, count) = samples[configuration]?.takeIf { it.second > 0 } ?: return null
            (bytes.toDouble() / count * remaining).toLong()
        }
    }

    private data class Plan(val id: String, val addedAt: Long, val content: String, val voice: String, val total: Int) {
        fun json() = JSONObject().put("pipeline", TtsPipelineContract.VERSION).put("id", id)
            .put("addedAt", addedAt).put("content", content).put("voice", voice).put("total", total)

        fun part(directory: File, index: Int) = File(directory, "$id-$index.audio")
    }

    fun hasPublished(bookId: String, index: Int) = index >= 0 &&
        publishedRevision(bookId, index) != null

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
        val bytes = children(directory).filter { it.extension == "audio" }.sumOf { it.length() }
        // A completed pre-v4 recording may still have a RUNNING request. Neither
        // that request nor its rebuild ID is valid under new segment coordinates.
        if (active == null && draft == null && request?.optInt("pipeline", -1) != TtsPipelineContract.VERSION) {
            return SavedChapterItem(key, addedAt, SavedChapterStatus.PARTIAL, bytes = bytes,
                error = "朗读版本已变化，请重建本章离线音频。")
        }
        val playable = active != null && active.addedAt == addedAt && completedParts(directory, active, verify) == active.total
        val progress = draft?.takeIf { it.addedAt == addedAt } ?: active?.takeIf { it.addedAt == addedAt }
        val done = progress?.let { if (it == active && playable) it.total else completedParts(directory, it, verify) } ?: 0
        val requested = SavedChapterStatus.entries.firstOrNull { it.name == request?.optString("status") }
        val rebuildId = request?.optString("rebuildId")?.takeIf(::isPlanId)
        val status = when {
            playable && draft == null && (rebuildId == null || rebuildId == active?.id) -> SavedChapterStatus.READY
            requested == SavedChapterStatus.RUNNING -> SavedChapterStatus.QUEUED
            requested != null && requested != SavedChapterStatus.READY -> requested
            else -> SavedChapterStatus.PARTIAL
        }
        return SavedChapterItem(key, addedAt, status, done, progress?.total ?: 0,
            bytes, playable,
            rebuildId, request?.optString("error")?.takeIf(String::isNotBlank))
    }

    fun writeRequest(item: SavedChapterItem) = synchronized(writes) {
        val dir = storageWrite { createDirectory(directory(item.key)) }
        val json = JSONObject().put("addedAt", item.addedAt).put("status", item.status.name)
            .put("pipeline", TtsPipelineContract.VERSION)
        item.rebuildId?.let { json.put("rebuildId", it) }
        item.error?.let { json.put("error", it) }
        // Request state must remain writable when the user budget prevents new audio.
        atomicWrite(File(dir, REQUEST), json.toString().toByteArray(), checkLimit = item.status == SavedChapterStatus.QUEUED)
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
        val directory = synchronized(writes) { storageWrite { createDirectory(directory(key)) } }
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
        synchronized(writes) {
            if (plan != draft) atomicWrite(File(directory, DRAFT), plan.json().toString().toByteArray())
            writeRequest(SavedChapterItem(key, book.addedAt, SavedChapterStatus.RUNNING, rebuildId = rebuildId))
            prune(directory, setOfNotNull(plan.id, active?.id))
        }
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
        synchronized(writes) {
            storageWrite { replaceFileAtomically(File(directory, DRAFT), File(directory, ACTIVE)) }
            prune(directory, setOf(plan.id))
        }
        requireNotNull(item(key)).copy(status = SavedChapterStatus.READY, error = null)
    }

    fun delete(key: SavedChapterKey): Unit = synchronized(writes) {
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
                isTemporary(it)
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

    private fun isTemporary(file: File) = file.extension == "tmp" && file.name.startsWith(".saving-")

    private fun chapterDirectories() = children(root).flatMap { children(it) }.filter { it.isDirectory }

    private fun chapterFiles(directory: File) = children(directory).filter {
        Files.isRegularFile(it.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)
    }

    private fun availableBytes(): Long {
        var path = root
        while (existing(path) == null) path = path.parentFile
        return usableBytes(path)
    }

    private fun atomicWrite(target: File, contents: ByteArray, checkLimit: Boolean = true) = synchronized(writes) {
        storageWrite {
            val limit = limitBytes
            if (checkLimit && limit != null) {
                val used = chapterDirectories().sumOf { chapter ->
                    chapterFiles(chapter).sumOf { it.length() }
                }
                if (contents.size > limit - used) {
                    throw SavedChapterStoragePause("离线音频已达到容量上限。请提高上限或删除离线音频后续传。")
                }
            }
            if (contents.size > availableBytes()) {
                throw SavedChapterStoragePause("磁盘空间不足。请释放空间后续传。")
            }
            val temp = File.createTempFile(".saving-", ".tmp", target.parentFile)
            try {
                writeBytes(temp, contents)
                replaceFileAtomically(temp, target)
            } finally {
                temp.delete()
            }
        }
    }

    private inline fun <T> storageWrite(write: () -> T): T = try {
        write()
    } catch (paused: SavedChapterStoragePause) {
        throw paused
    } catch (failure: IOException) {
        throw SavedChapterStoragePause("无法写入离线音频。请释放空间并检查磁盘可写后续传。", failure)
    }

    private companion object {
        const val ACTIVE = "saved.json"
        const val DRAFT = "pending.json"
        const val REQUEST = "request.json"
        const val SHA_BYTES = 32
    }
}

internal class SavedChapterFailure(message: String) : IOException(message)
internal class SavedChapterStoragePause(message: String, cause: IOException? = null) : IOException(message, cause)

internal data class ChapterStorage(
    val savedBytes: Long,
    val unfinishedBytes: Long,
    val temporaryBytes: Long,
    val limitBytes: Long?,
    val availableBytes: Long
) {
    val usedBytes get() = savedBytes + unfinishedBytes + temporaryBytes
}

internal data class ChapterEstimateSelection(
    val key: SavedChapterKey,
    val chapter: TtsChapter,
    val addedAt: Long,
    val configuration: String,
    val rebuildId: String?
)

private fun hasReadableAudio(bytes: ByteArray) = runCatching {
    AudioSystem.getAudioInputStream(ByteArrayInputStream(bytes)).use { input ->
        val format = input.format
        val pcm = javax.sound.sampled.AudioFormat(format.sampleRate, 16, format.channels, true, false)
        AudioSystem.getAudioInputStream(pcm, input).use { it.read(ByteArray(maxOf(pcm.frameSize, 8192))) > 0 }
    }
}.getOrDefault(false)
