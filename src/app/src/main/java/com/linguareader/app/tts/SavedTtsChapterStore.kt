package com.linguareader.app.tts

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import com.linguareader.app.data.Book
import com.linguareader.app.packs.PackRepository
import com.linguareader.shared.data.replaceFileAtomically
import com.linguareader.shared.packs.AudioPackSource
import com.linguareader.shared.packs.PackType
import com.linguareader.shared.tts.TtsCacheKey
import com.linguareader.shared.tts.TtsPipelineContract
import com.linguareader.shared.tts.TtsUtterance
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

internal data class SavedTtsChapterInfo(
    val bookId: String, val chapterIndex: Int, val bookTitle: String, val chapterTitle: String,
    val done: Int, val total: Int, val bytes: Long, val ready: Boolean
)

internal class SavedTtsChapterAudio(val chapter: TtsChapter, private val segments: Map<Pair<Int, Int>, File>) {
    fun fileFor(sentence: Int, segment: Int): File? = segments[sentence to segment]?.takeIf { it.isFile && it.length() > 0 }
}

internal class SavedTtsSpaceException(
    val additionalBytes: Long,
    /** 配额已满（区别于设备存储 ENOSPC）；additionalBytes 仍为超出配额的具体字节数，合成前预检时为 0。 */
    val quotaExceeded: Boolean = false
) : IOException("Not enough space for offline audio")
internal class SavedVoiceChangedException : IOException("Saved voice configuration changed")
/** 章节没有任何可朗读文本；由 UI 层映射为本地化提示，不直接展示英文异常消息。 */
internal class SavedTtsNoSpeechException : IllegalArgumentException("Chapter has no speech")

/** The manifest is the user's selection. Publishing a new manifest never invalidates the old one mid-save. */
internal class SavedTtsChapterStore(
    context: Context,
    /**
     * 最终 trim 时保护的播放章（正在听的书/章不能被淘汰，否则会当场触发重新合成）。
     * 默认读取播放态：暂停/待播时只要 bookId 非空同样保护；无播放会话返回 null。
     */
    private val playingChapter: () -> Pair<String, Int>? = {
        TtsPlaybackController.state.value.let { state -> state.bookId?.let { it to state.chapterIndex } }
    },
    private val hasAudioTrack: (File) -> Boolean = ::hasReadableTtsAudio
) {
    private val app = context.applicationContext
    private val cache = TtsAudioCache(app).forCurrentProfile()
    private val packs = PackRepository(app)

    private data class Part(val sentence: Int, val segment: Int, val voice: String, val identity: String) {
        fun file(dir: File) = File(dir, "audio/$identity.mp3")
    }

    private data class Plan(
        val bookTitle: String, val chapterTitle: String, val content: String,
        val engine: String, val speakers: List<String>, val parts: List<Part>
    ) {
        fun json(): String = JSONObject().put("schema", 1).put("book", bookTitle)
            .put("chapter", chapterTitle).put("content", content).put("engine", engine)
            .put("speakers", JSONArray(speakers))
            .put("parts", JSONArray().also { array ->
                parts.forEach { p -> array.put(JSONArray().put(p.sentence).put(p.segment).put(p.voice).put(p.identity)) }
            }).toString()

        fun complete(dir: File, forceHash: Boolean = false): Boolean = parts.isNotEmpty() && parts.distinctBy { it.identity }.all {
            ChapterAudioEvidence.verified(it.file(dir), it.identity, forceHash)
        }
    }

    private fun read(dir: File, manifest: String): Plan? {
        val file = File(dir, manifest)
        if (!file.isFile) return null
        return runCatching {
            val j = JSONObject(file.readText())
            require(j.getInt("schema") == 1)
            val array = j.getJSONArray("parts")
            val tags = j.getJSONArray("speakers")
            val parts = (0 until array.length()).map { i ->
                val p = array.getJSONArray(i)
                Part(p.getInt(0), p.getInt(1), p.getString(2), p.getString(3)).also {
                    require(it.sentence >= 0 && it.segment >= 0 && DIGEST.matches(it.identity))
                }
            }
            require(parts.isNotEmpty() && parts.distinctBy { it.sentence to it.segment }.size == parts.size)
            Plan(j.getString("book"), j.getString("chapter"), j.getString("content"),
                j.getString("engine"), (0 until tags.length()).map(tags::getString), parts)
        }.getOrNull()
    }

    fun list(bookId: String? = null): List<SavedTtsChapterInfo> {
        val books = if (bookId == null) cache.root.listFiles().orEmpty().asList() else {
            cache.savedDirectory(bookId, 0)
            listOf(File(cache.root, bookId))
        }
        return books.flatMap { book ->
            File(book, TtsAudioCache.SAVED_DIRECTORY).listFiles().orEmpty().mapNotNull { dir ->
                val index = dir.name.toIntOrNull() ?: return@mapNotNull null
                info(book.name, index, dir)
            }
        }.sortedWith(compareBy({ it.bookTitle }, { it.chapterIndex }))
    }

    private fun info(book: String, index: Int, dir: File): SavedTtsChapterInfo? {
        val active = read(dir, ACTIVE)
        val draft = read(dir, DRAFT)
        val activeReady = active?.complete(dir) == true
        val plan = if (activeReady) active else draft ?: active
        val bytes = File(dir, "audio").listFiles().orEmpty().filter { it.extension == "mp3" }.sumOf { it.length() }
        if (plan == null) {
            if (!dir.isDirectory) return null
            // Keep pre-v4 titles and storage usage visible without advertising playable segments.
            val legacy = read(dir, "saved.json") ?: read(dir, "pending.json")
            return SavedTtsChapterInfo(book, index, legacy?.bookTitle ?: book, legacy?.chapterTitle.orEmpty(),
                0, legacy?.parts?.size ?: 0, bytes, false)
        }
        val done = if (activeReady) plan.parts.size else plan.parts.count { ChapterAudioEvidence.verified(it.file(dir), it.identity) }
        return SavedTtsChapterInfo(book, index, plan.bookTitle, plan.chapterTitle, done, plan.parts.size, bytes, activeReady)
    }

    fun open(bookId: String, chapter: TtsChapter): SavedTtsChapterAudio? {
        val dir = cache.savedDirectory(bookId, chapter.chapterIndex)
        val plan = read(dir, ACTIVE) ?: return null
        if (plan.content != contentKey(chapter) || !plan.complete(dir, forceHash = true)) return null
        val frozen = chapter.copy(speakers = plan.speakers)
        if (frozen.utterances.map { it.sentenceIndex to it.segmentIndex } != plan.parts.map { it.sentence to it.segment }) return null
        return SavedTtsChapterAudio(frozen, plan.parts.associate { (it.sentence to it.segment) to it.file(dir) })
    }

    /**
     * 是否有可用的已发布录音：ACTIVE 计划可读且全部片段通过校验（与 list() 的 ready 一致）。
     * 只检查 ACTIVE 文件存在会在清单损坏、缺段时误报；与当前章节文本/分段是否匹配由
     * [open] / [matchesContent] 判定（[hasPublished] 的章节重载等价于 open != null）。
     */
    fun hasPublished(bookId: String, index: Int): Boolean {
        val dir = cache.savedDirectory(bookId, index)
        val plan = read(dir, ACTIVE) ?: return false
        return plan.complete(dir)
    }

    /** 与 [open] 完全一致：内容、说话人分段与完整哈希都匹配当前章节。 */
    fun hasPublished(bookId: String, chapter: TtsChapter): Boolean = open(bookId, chapter) != null

    fun completedVersion(bookId: String, chapter: TtsChapter): SavedTtsChapterInfo? {
        val dir = cache.savedDirectory(bookId, chapter.chapterIndex)
        if (File(dir, DRAFT).exists() || open(bookId, chapter) == null) return null
        return info(bookId, chapter.chapterIndex, dir)
    }

    fun matchesContent(bookId: String, chapter: TtsChapter): Boolean =
        read(cache.savedDirectory(bookId, chapter.chapterIndex), ACTIVE)?.content == contentKey(chapter)

    fun delete(bookId: String, chapterIndex: Int) {
        synchronized(TtsAudioCache.savedFilesLock) {
            val dir = cache.savedDirectory(bookId, chapterIndex)
            if (dir.exists() && !dir.deleteRecursively()) throw IOException("Unable to remove offline chapter")
            cache.invalidateSavedBytes()
        }
    }

    suspend fun save(
        book: Book, chapter: TtsChapter, backend: CloudTtsBackend, engineTag: String,
        voiceFor: (TtsUtterance) -> String, limitBytes: Long, replace: Boolean = false,
        onProgress: (Int, Int) -> Unit = { _, _ -> }
    ): SavedTtsChapterInfo {
        val dir = cache.savedDirectory(book.id, chapter.chapterIndex)
        val lock = saveLocks[(dir.absolutePath.hashCode() and Int.MAX_VALUE) % saveLocks.size]
        lock.lock()
        try {
            val content = contentKey(chapter)
            val engine = CloudSynthesisIdentity.hash(engineTag)
            val active = read(dir, ACTIVE)
            val draft = read(dir, DRAFT)
            if (!replace && draft == null && active?.content == content && active.complete(dir, forceHash = true)) {
                onProgress(active.parts.size, active.parts.size)
                return requireNotNull(info(book.id, chapter.chapterIndex, dir))
            }
            val previous = if (replace) null else (draft ?: active)?.takeIf { it.content == content }
            if (previous != null && previous.engine != engine) throw SavedVoiceChangedException()
            val frozen = if (previous == null) chapter else chapter.copy(speakers = previous.speakers)
            val utterances = frozen.utterances
            if (utterances.isEmpty()) throw SavedTtsNoSpeechException()
            val inputs = utterances.map { part -> backend.sourceFor(frozen, part) }
            val configs = mutableMapOf<String, String>()
            val parts = utterances.mapIndexed { index, part ->
                val voice = previous?.parts?.getOrNull(index)?.voice ?: voiceFor(part).ifBlank { backend.voiceFor(part.text) }
                val config = configs[voice] ?: backend.synthesisConfiguration(voice).also { configs[voice] = it }
                val identity = ChapterAudioEvidence.identity(TtsCacheKey.segmentDir(engineTag, voice), voice,
                    backend.spokenText(inputs[index]), config)
                Part(part.sentenceIndex, part.segmentIndex, voice, identity)
            }
            if (previous != null && previous.parts != parts) throw SavedVoiceChangedException()
            val plan = previous ?: Plan(book.title, chapter.title, content, engine, frozen.speakers, parts)
            currentCoroutineContext().ensureActive()
            synchronized(TtsAudioCache.savedFilesLock) {
                if (!dir.mkdirs() && !dir.isDirectory) throw IOException("Cannot create offline chapter directory")
                ChapterAudioEvidence.atomicText(File(dir, DRAFT), plan.json())
                if (draft != null && previous !== draft) pruneAudio(dir, parts + active?.parts.orEmpty())
                if (limitBytes > 0) cache.refreshSavedBytes()
            }
            cache.whileCaching(book.id, chapter.chapterIndex) {
                val packed = packSegments(book.id, chapter.chapterIndex)
                val ready = parts.map { p -> ChapterAudioEvidence.verified(p.file(dir), p.identity, forceHash = true) }
                var done = ready.count { it }
                onProgress(done, parts.size)
                parts.forEachIndexed { i, part ->
                    currentCoroutineContext().ensureActive()
                    if (!ready[i]) {
                        savePart(book.id, chapter.chapterIndex, dir, utterances[i], part, inputs[i], engineTag, backend, limitBytes, packed)
                        onProgress(++done, parts.size)
                    }
                }
            }
            currentCoroutineContext().ensureActive()
            synchronized(TtsAudioCache.savedFilesLock) {
                requireDraft(dir)
                if (!plan.complete(dir)) throw IOException("Offline chapter is incomplete")
                ChapterAudioEvidence.atomicText(File(dir, ACTIVE), plan.json())
                File(dir, DRAFT).delete()
                pruneAudio(dir, parts)
            }
            val playing = playingChapter()
            cache.trimTo(limitBytes, protectBookId = playing?.first, protectChapterIndex = playing?.second)
            return requireNotNull(info(book.id, chapter.chapterIndex, dir))
        } catch (error: IOException) {
            if (generateSequence<Throwable>(error) { it.cause }.any { cause ->
                    (cause is android.system.ErrnoException && cause.errno == android.system.OsConstants.ENOSPC) ||
                        cause.message?.contains("ENOSPC") == true || cause.message?.contains("No space left on device") == true
                }) throw SavedTtsSpaceException(0).also { it.initCause(error) }
            throw error
        } finally {
            lock.unlock()
        }
    }

    private suspend fun savePart(
        book: String, index: Int, dir: File, utterance: TtsUtterance, part: Part,
        text: String, engine: String, backend: CloudTtsBackend, limit: Long, packed: Map<String, PackSegment>
    ) {
        val relative = TtsCacheKey.relativePath(index, part.sentence, part.segment, engine, part.voice)
        val original = cache.fileFor(book, index, part.sentence, part.segment, part.voice, engine)
        val ordinary = backend.fileForSpokenText(original, utterance.text, text)
        val target = part.file(dir)
        ChapterAudioEvidence.lock(ordinary).withLock {
            if (ChapterAudioEvidence.verified(target, part.identity)) return@withLock
            // 合成前配额前置：没有旧目标字节可回收时，配额已满就不该再发起云合成（重试会重复计费）。
            if (limit > 0 && target.length() <= 0) {
                val full = synchronized(TtsAudioCache.savedFilesLock) { cache.accountedSavedBytes() >= limit }
                if (full) throw SavedTtsSpaceException(0, quotaExceeded = true)
            }
            val temp = File.createTempFile("tts-save-", ".tmp", app.cacheDir)
            try {
                val fromCache = ChapterAudioEvidence.receipt(ordinary)?.takeIf { it.identity == part.identity }
                    ?.let { PackSegment(ordinary, it.bytes, it.sha256) }
                val packedPath = relative.substringBeforeLast('/') + "/" + ordinary.name
                val packaged = packed[packedPath]?.takeIf { it.matchesPackProof(part.identity) }
                if (fromCache?.copyVerified(temp) != true && packaged?.copyVerified(temp) != true) {
                    backend.synthesize(text, part.voice, temp).getOrThrow()
                }
                currentCoroutineContext().ensureActive()
                val size = temp.length()
                if (size <= 0 || !hasAudioTrack(temp)) throw IOException("Unreadable audio segment")
                val sha = ChapterAudioEvidence.checksum(temp)
                synchronized(TtsAudioCache.savedFilesLock) {
                    requireDraft(dir)
                    val delta = size - target.length()
                    val excess = if (limit > 0) cache.accountedSavedBytes() + delta - limit else 0
                    if (excess > 0) {
                        // 已校验通过的音频不能白扔：保留为普通缓存草稿，重试时 fromCache 直接复用。
                        preserveQuotaDraft(ordinary, part.identity, sha, temp)
                        throw SavedTtsSpaceException(excess, quotaExceeded = true)
                    }
                    val audioDir = requireNotNull(target.parentFile)
                    if (!audioDir.mkdirs() && !audioDir.isDirectory) throw IOException("Cannot create offline audio directory")
                    if (!temp.renameTo(target)) {
                        val available = dir.usableSpace
                        if (available in 1 until size) throw SavedTtsSpaceException(size - available)
                        val local = File.createTempFile(".pending-", ".tmp", audioDir)
                        try {
                            temp.copyTo(local, overwrite = true)
                            replaceFileAtomically(local, target)
                        } finally { local.delete() }
                    }
                    cache.noteSavedBytes(delta)
                    ChapterAudioEvidence.record(target, part.identity, sha)
                }
            } finally { temp.delete() }
        }
    }

    /**
     * 合成后才发现超出配额时，把已校验的临时音频保留到这句的普通缓存路径并写 provenance，
     * 使同一保存重试时 savePart 的 fromCache 分支可直接复用、不再重复调用 backend。
     * 调用方已持有 ChapterAudioEvidence.lock(ordinary) 与 savedFilesLock；写入失败不得掩盖原配额异常。
     */
    private fun preserveQuotaDraft(ordinary: File, identity: String, sha: String, temp: File) {
        if (ChapterAudioEvidence.verified(ordinary, identity)) return
        runCatching {
            val parent = ordinary.parentFile ?: throw IOException("Cannot preserve audio cache")
            if (!parent.mkdirs() && !parent.isDirectory) throw IOException("Cannot create audio cache directory")
            val staged = File.createTempFile(".quota-", ".tmp", parent)
            try {
                temp.copyTo(staged, overwrite = true)
                if (staged.length() != temp.length()) throw IOException("Unable to preserve synthesized audio")
                replaceFileAtomically(staged, ordinary)
            } finally { staged.delete() }
            ChapterAudioEvidence.record(ordinary, identity, sha)
        }
    }

    private data class PackSegment(val file: File, val size: Long, val sha: String, val proofSha: String? = null) {
        fun matchesPackProof(identity: String): Boolean {
            val proofFile = File(file.parentFile, file.name + ".proof")
            val record = ChapterAudioEvidence.receipt(file) ?: return false
            return record.identity == identity && record.sha256 == sha && record.bytes == size &&
                proofSha != null && runCatching { ChapterAudioEvidence.checksum(proofFile) == proofSha }.getOrDefault(false)
        }

        fun copyVerified(target: File): Boolean {
            if (!file.isFile || file.length() != size) return false
            return try {
                file.copyTo(target, overwrite = true)
                ChapterAudioEvidence.checksum(target) == sha
            } catch (_: IOException) { false }
        }
    }

    private fun packSegments(bookId: String, chapterIndex: Int): Map<String, PackSegment> = buildMap {
        val prefix = "${AudioPackSource.PAYLOAD_DIR}/"
        val chapters = "$prefix$chapterIndex/"
        for (pack in packs.registry().ofType(PackType.AUDIO)) {
            if (pack.manifest.audioPayload?.bookId != bookId) continue
            val root = pack.root(packs.packsRoot)
            val files = pack.manifest.files.filter { it.path.startsWith(chapters) }.associateBy { it.path }
            for (entry in files.values) {
                val proof = files[entry.path + ".proof"] ?: continue
                val relative = entry.path.removePrefix(prefix)
                if (!containsKey(relative)) put(relative, PackSegment(File(root, entry.path), entry.bytes, entry.sha256, proof.sha256))
            }
        }
    }

    private fun requireDraft(dir: File) {
        // A chapter has one save owner. A concurrent delete removes this claim; writes never revive it.
        if (!File(dir, DRAFT).isFile) throw IOException("Offline chapter was removed")
    }

    private fun contentKey(chapter: TtsChapter) = CloudSynthesisIdentity.hash(
        TtsPipelineContract.VERSION.toString(), *chapter.blocks.toTypedArray()
    )

    private fun pruneAudio(dir: File, retained: List<Part>) {
        val keep = retained.mapTo(mutableSetOf()) { it.identity }
        File(dir, "audio").listFiles().orEmpty().filter { it.name.substringBefore('.') !in keep }
            .forEach { it.delete() }
        cache.invalidateSavedBytes()
    }

    private companion object {
        // Playback probes the path synchronously. Avoid parsing a full chapter on the UI thread.
        const val ACTIVE = "saved-v${TtsPipelineContract.VERSION}.json"
        const val DRAFT = "pending-v${TtsPipelineContract.VERSION}.json"
        val DIGEST = Regex("[0-9a-f]{64}")
        val saveLocks = Array(31) { Mutex() }
    }
}

private fun hasReadableTtsAudio(file: File): Boolean {
    val media = MediaExtractor()
    return try {
        media.setDataSource(file.absolutePath)
        val audioTrack = (0 until media.trackCount).firstOrNull { track ->
            media.getTrackFormat(track).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: return false
        media.selectTrack(audioTrack)
        media.sampleTime >= 0
    } catch (_: IOException) {
        false
    } catch (_: RuntimeException) {
        false
    } finally {
        media.release()
    }
}
