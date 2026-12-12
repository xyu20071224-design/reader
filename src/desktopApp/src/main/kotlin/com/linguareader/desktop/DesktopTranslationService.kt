package com.linguareader.desktop

import com.linguareader.shared.ai.AiBookTranslator
import com.linguareader.shared.alignment.AlignmentChapter
import com.linguareader.shared.alignment.CorpusReviewText
import com.linguareader.shared.ai.AiLookupRequest
import com.linguareader.shared.ai.AiLookupResult
import com.linguareader.shared.ai.AiRequestException
import com.linguareader.shared.ai.AiTranslators
import com.linguareader.shared.ai.BookContextProfile
import com.linguareader.shared.ai.BookGlossary
import com.linguareader.shared.ai.GlossaryEntry
import com.linguareader.shared.ai.ManualTranslationIo
import com.linguareader.shared.ai.SentenceTranslationResult
import com.linguareader.shared.ai.TranslationBatch
import com.linguareader.shared.app.AppContext
import com.linguareader.shared.data.Book
import com.linguareader.shared.data.BookScopedStore
import com.linguareader.shared.data.LibraryRepository
import com.linguareader.shared.data.replaceFileAtomically
import com.linguareader.shared.sync.SecretStore
import com.linguareader.shared.translation.TranslationAligner
import com.linguareader.shared.translation.TranslationLookupResult
import com.linguareader.shared.translation.TranslationMemory
import com.linguareader.shared.translation.TranslationMemoryIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.time.Instant

class DesktopTranslationService(
    context: AppContext,
    private val library: LibraryRepository,
    val secrets: SecretStore = DesktopSecretStore(File(context.filesDir, "translation-credentials"))
) : BookScopedStore {
    val profiles = DesktopAiProfiles(context, secrets)
    private val mutex = Mutex()
    private var cachedArchive: File? = null
    private var cachedIndex: TranslationMemoryIndex? = null
    private var cachedReviewCorpus: TranslationReviewCorpus? = null
    private var cachedReviewHistory = emptyList<TranslationReview>()
    private var cachedMemory: TranslationMemory? = null

    private fun invalidateLookup() {
        cachedArchive = null
        cachedIndex = null
        cachedReviewCorpus = null
        cachedMemory = null
        cachedReviewHistory = emptyList()
    }

    override val storeId = "translation"
    override fun storageRoots(): List<File> = listOf(File(library.profiles.dataDir, "desktop-translation"))
    override suspend fun deleteBookData(book: Book) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val directory = bookDirectory(book)
            val path = directory.toPath().toAbsolutePath().normalize()
            if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
                val members = Files.walk(path).use { paths ->
                    paths.map { file ->
                        check(!Files.isSymbolicLink(file) && file.toRealPath() == file) { "译本目录包含重定向路径" }
                        file
                    }.sorted(Comparator.reverseOrder()).toList()
                }
                members.forEach { Files.deleteIfExists(it) }
            }
            invalidateLookup()
        }
    }

    internal suspend fun hasAttachment(book: Book): Boolean = forBook(book) { File(it, "archive.json").isFile }

    suspend fun attachedTitle(book: Book): String? = forBook(book) { directory ->
        archive(directory)?.getJSONObject("memory")?.optString("translationTitle")
    }

    suspend fun attach(book: Book, input: File) = forBook(book) { directory ->
        directory.mkdirs()
        val staging = Files.createTempDirectory(directory.toPath(), "translation-").toFile()
        try {
            val translated = importDesktopBook(staging, input)
            publish(book, directory, translated.id, translated.title, paragraphs(translated),
                targetTitles = translated.chapters.map { it.title })
        } finally {
            staging.deleteRecursively()
        }
    }

    suspend fun realign(book: Book) = forBook(book) { directory ->
        val stored = archive(directory) ?: error("请先绑定译本")
        val memory = TranslationMemory.fromJson(stored.getJSONObject("memory"))
        val chapters = stored.getJSONArray("chapters")
        val lines = stored.optJSONObject("lines") ?: JSONObject()
        publish(
            book, directory, memory.translationBookId, memory.translationTitle,
            (0 until chapters.length()).map { strings(chapters.getJSONArray(it)) },
            lines.keys().asSequence().associateWith { strings(lines.getJSONArray(it)) },
            targetTitles = stored.optJSONArray("targetTitles")?.let(::strings).orEmpty()
        )
    }

    suspend fun detach(book: Book) = forBook(book) { directory ->
        Files.deleteIfExists(File(directory, "archive.json").toPath())
        invalidateLookup()
    }

    suspend fun lookup(book: Book, chapterIndex: Int, sentence: String, paragraph: String): TranslationLookupResult? =
        forBook(book) { directory ->
            val file = File(directory, "archive.json")
            if (cachedArchive != file) {
                val stored = archive(directory)
                cachedReviewHistory = readReviews(directory)
                val memory = stored?.getJSONObject("memory")?.let(TranslationMemory::fromJson)
                cachedIndex = memory?.let(::TranslationMemoryIndex)
                cachedReviewCorpus = if (stored != null && memory != null && cachedReviewHistory.any { it.undoneAt == null }) {
                    val source = stored.optJSONArray("sourceChapters")?.let(::chapterBlocks) ?: paragraphs(book)
                    reviewCorpus(book, stored, memory, source)
                } else null
                cachedMemory = if (cachedReviewCorpus == null) null else memory
                cachedArchive = file
            }
            val corpus = cachedReviewCorpus
            val memory = cachedMemory
            if (corpus != null && memory != null && chapterIndex in corpus.source.chapters.indices &&
                loadDesktopTtsChapter(book, chapterIndex).blocks == corpus.source.chapters[chapterIndex].paragraphs) {
                corpus.overlay(cachedReviewHistory, memory, chapterIndex, sentence, paragraph)?.let { return@forBook it }
            }
            cachedIndex?.lookup(chapterIndex, sentence, paragraph)
        }

    internal class ReviewWorkspace(
        val corpus: TranslationReviewCorpus,
        val history: List<TranslationReview>,
        val canEdit: Boolean,
        private val alignment: TranslationMemoryIndex?
    ) {
        fun candidate(chapter: Int, sentence: String, paragraph: String) =
            alignment?.lookup(chapter, sentence, paragraph)
    }

    internal suspend fun reviewWorkspace(book: Book, method: ReviewMethod): ReviewWorkspace = forBook(book) { directory ->
        val stored = archive(directory) ?: error("请先绑定译本")
        val memory = TranslationMemory.fromJson(stored.getJSONObject("memory"))
        val original = paragraphs(book)
        val current = stored.optJSONArray("sourceChapters")?.let(::chapterBlocks)?.let { it == original } ?: true
        ReviewWorkspace(reviewCorpus(book, stored, memory, original), readReviews(directory).filter { it.method == method },
            current, if (method == ReviewMethod.PERSONAL && current) TranslationMemoryIndex(memory) else null)
    }

    internal suspend fun saveReview(book: Book, workspace: ReviewWorkspace, method: ReviewMethod, request: TranslationReviewRequest):
        ReviewStatus = forBook(book) { directory ->
        val stored = archive(directory) ?: error("请先绑定译本")
        val memory = TranslationMemory.fromJson(stored.getJSONObject("memory"))
        val original = paragraphs(book)
        val corpus = reviewCorpus(book, stored, memory, original)
        require(corpus.sourceEdition == workspace.corpus.sourceEdition && corpus.targetEdition == workspace.corpus.targetEdition &&
            stored.optJSONArray("sourceChapters")?.let(::chapterBlocks)?.let { it == original } != false) {
            "语料版本已改变，请重新对齐并打开审核"
        }
        val selected = corpus.source.select(request.sourceFirst, request.sourceLast)
        val raw = if (method == ReviewMethod.PERSONAL) rawCandidate(corpus, selected, memory, stored) else null
        val review = corpus.create(request, method, raw)
        val history = readReviews(directory)
        if (method == ReviewMethod.INDEPENDENT) require(history.none { previous ->
            previous.method == ReviewMethod.PERSONAL && previous.sourceEdition == review.sourceEdition &&
                previous.targetEdition == review.targetEdition && previous.reviewer.equals(review.reviewer, ignoreCase = true) &&
                previous.source.indices.any { it in review.source.indices }
        }) { "这位审核人已参照算法处理过同一跨度，请由另一位独立审核人核对" }
        val status = corpus.status(review)
        require(status != ReviewStatus.ACTIVE || history.none { previous ->
            previous.method == method && corpus.status(previous) == ReviewStatus.ACTIVE &&
                previous.source.indices.any { it in review.source.indices }
        }) { "此原文跨度已有生效审核，请先撤销该审核" }
        writeReviews(directory, history + review)
        status
    }

    internal suspend fun undoReview(book: Book, id: String) = forBook(book) { directory ->
        val history = readReviews(directory)
        require(history.any { it.id == id && it.undoneAt == null }) { "审核已撤销或不存在" }
        writeReviews(directory, history.map {
            if (it.id == id) it.copy(undoneAt = Instant.now().toString()) else it
        })
    }

    internal suspend fun exportReviews(book: Book, destination: File) = forBook(book) { directory ->
        val stored = archive(directory) ?: error("请先绑定译本")
        val memory = TranslationMemory.fromJson(stored.getJSONObject("memory"))
        TranslationReviewExport.write(destination, reviewCorpus(book, stored, memory, paragraphs(book)), readReviews(directory))
    }

    private fun rawCandidate(corpus: TranslationReviewCorpus, selected: CorpusReviewText.Selection,
                             memory: TranslationMemory, stored: JSONObject): JSONObject {
        val original = selected.indices.map { corpus.source.sentences[it] }
        val index = TranslationMemoryIndex(memory)
        val candidates = original.map { sentence ->
            val paragraph = corpus.source.chapters[sentence.chapter].paragraphs[sentence.paragraph]
            val result = index.lookup(sentence.chapter, sentence.text, paragraph)
            val pair = result?.pairIndex?.let(memory.pairs::getOrNull)
            JSONObject().put("source", sentence.text).put("paragraph", paragraph)
                .put("match", result?.matchLevel?.name ?: JSONObject.NULL)
                .put("pair", pair?.let {
                    JSONObject().put("enChapter", it.enChapter).put("zhChapter", it.zhChapter)
                        .put("enSentence", it.enSentence).put("zhSentence", it.zhSentence)
                        .put("enParagraph", it.enParagraph).put("zhParagraph", it.zhParagraph)
                        .put("confidence", it.confidence.toDouble())
                } ?: JSONObject.NULL)
        }
        return JSONObject().put("alignerVersion", memory.alignerVersion).put("archiveTime", memory.alignedAt)
            .put("candidateSource", if (stored.has("sourceChapters")) "archived-source" else "legacy-source-unavailable")
            .put("translationOrigin", if (memory.translationBookId.startsWith(Book.AI_TRANSLATION_ID_PREFIX)) "ai" else "import")
            .put("candidates", JSONArray(candidates))
    }

    private fun reviewCorpus(book: Book, stored: JSONObject, memory: TranslationMemory, original: List<List<String>>):
        TranslationReviewCorpus {
        val translated = chapterBlocks(stored.getJSONArray("chapters"))
        val titles = stored.optJSONArray("targetTitles")?.let(::strings).orEmpty()
        val source = CorpusReviewText(original.mapIndexed { i, blocks -> AlignmentChapter(book.chapters[i].title, blocks) }, true)
        val target = CorpusReviewText(translated.mapIndexed { i, blocks -> AlignmentChapter(titles.getOrNull(i).orEmpty(), blocks) }, false)
        val targetOrigin = if (memory.translationBookId.startsWith(Book.AI_TRANSLATION_ID_PREFIX)) "ai-output"
            else "imported-translation-edition"
        return TranslationReviewCorpus(source, target, ReviewEdition(book.id, book.title, source.version, "source-book"),
            ReviewEdition(memory.translationBookId, memory.translationTitle, target.version, targetOrigin))
    }

    private fun chapterBlocks(array: JSONArray) = (0 until array.length()).map { strings(array.getJSONArray(it)) }

    private fun readReviews(directory: File): List<TranslationReview> {
        val journal = readJson(File(directory, "reviews.json")) ?: return emptyList()
        require(journal.getInt("schemaVersion") == 1) { "无法读取这个版本的审核历史" }
        val reviews = journal.getJSONArray("reviews")
        return (0 until reviews.length()).map { TranslationReview.read(reviews.getJSONObject(it)) }
    }

    private fun writeReviews(directory: File, history: List<TranslationReview>) {
        writeJson(File(directory, "reviews.json"), JSONObject().put("schemaVersion", 1)
            .put("reviews", JSONArray(history.map(TranslationReview::json))))
        invalidateLookup()
    }

    suspend fun glossary(book: Book): BookGlossary = forBook(book, ::readGlossary)

    suspend fun editGlossary(book: Book, originalKey: String?, entry: GlossaryEntry?) =
        forBook(book) { directory ->
            val glossary = readGlossary(directory)
            if (entry != null) {
                require(entry.term.isNotBlank()) { "请输入原文术语" }
                require(glossary.entries.none { it.key == entry.key && it.key != originalKey }) { "该术语已存在" }
            }
            val updated = glossary.copy(entries = glossary.entries.filterNot {
                it.key == originalKey
            } + listOfNotNull(entry?.copy(updatedAt = System.currentTimeMillis()))).sanitized()
            writeJson(File(directory, "glossary.json"), updated.copy(bookId = book.id).toJson())
            updated
        }

    suspend fun translateSentence(book: Book, sentence: String): SentenceTranslationResult {
        val glossary = glossary(book)
        return withContext(Dispatchers.IO) {
            val client = activeClient()
            SentenceTranslationResult(client.translateSentence(sentence, glossary), client.displayName)
        }
    }

    suspend fun explain(book: Book, request: AiLookupRequest): AiLookupResult? {
        val glossary = glossary(book)
        return withContext(Dispatchers.IO) {
            activeClient().translate(
                BookContextProfile(bookId = book.id, bookTitle = book.title),
                request.copy(glossary = glossary.entries.filter { it.enabled })
            )
        }
    }

    data class Coverage(val done: Int, val total: Int)
    data class ImportResult(val accepted: Int, val rejected: List<String>, val coverage: Coverage)
    enum class Mode { STANDARD, POLISH }

    suspend fun coverage(book: Book): Coverage = forBook(book) { directory ->
        coverage(directory, plan(paragraphs(book)).flatten())
    }

    suspend fun exportTask(book: Book, destination: File, style: String) = forBook(book) { directory ->
        val batches = plan(paragraphs(book)).flatten().map { batch ->
            ManualTranslationIo.ManualTaskBatch(
                book.chapters[batch.chapterIndex].title, AiBookTranslator.sourceHash(batch.paragraphs),
                batch, checkpoint(directory, batch) != null
            )
        }
        writeJson(destination.absoluteFile, ManualTranslationIo.buildTask(
            book.id, book.title, readGlossary(directory).entries.filter { it.enabled }, style, batches
        ))
    }

    suspend fun importResults(book: Book, sources: List<File>): ImportResult = forBook(book) { directory ->
        val plan = plan(paragraphs(book))
        val batches = plan.flatten()
        val byKey = batches.associateBy { it.chapterIndex to it.batchIndex }
        val keepTerms = keepTerms(readGlossary(directory))
        val rejected = mutableListOf<String>()
        var accepted = 0
        for (file in sources) {
            val entries = try {
                ManualTranslationIo.parseResults(file.readText(), expectedBookId = book.id)
            } catch (error: Exception) {
                rejected += "${file.name}：${error.message}"
                continue
            }
            for (entry in entries) {
                currentCoroutineContext().ensureActive()
                val batch = byKey[entry.chapterIndex to entry.batchIndex]
                if (batch == null || entry.sourceHash != AiBookTranslator.sourceHash(batch.paragraphs)) {
                    rejected += "${file.name}：批次 ${entry.chapterIndex}-${entry.batchIndex} 的原文指纹不符"
                    continue
                }
                val texts = try {
                    AiBookTranslator.extractValidated(entry.segments, batch, keepTerms, strict = false)
                } catch (error: AiRequestException) {
                    rejected += "${file.name}：批次 ${entry.chapterIndex}-${entry.batchIndex}：${error.message}"
                    continue
                }
                storeCheckpoint(directory, batch, texts)
                accepted++
            }
        }
        val coverage = coverage(directory, batches)
        ImportResult(accepted, rejected, coverage)
    }

    suspend fun publishManual(book: Book) = forBook(book) { directory ->
        val blocks = paragraphs(book)
        publishCheckpoints(book, directory, blocks, plan(blocks), "手动 AI 译本")
    }

    suspend fun translateBook(
        book: Book, style: String, mode: Mode = Mode.STANDARD, progress: suspend (Coverage) -> Unit
    ) = forBook(book) { directory ->
        val client = activeClient()
        val blocks = paragraphs(book)
        val plan = plan(blocks)
        val batches = plan.flatten()
        require(batches.isNotEmpty()) { "本书没有可翻译的正文" }
        val glossary = readGlossary(directory)
        val preservedTerms = keepTerms(glossary)
        var previousTail: String? = null
        progress(Coverage(0, batches.size))
        batches.forEachIndexed { index, batch ->
            currentCoroutineContext().ensureActive()
            val chapterTitle = book.chapters[batch.chapterIndex].title
            val draft = checkpoint(directory, batch) ?: run {
                val result = requestBatch(batch, index, preservedTerms) { retryError ->
                    client.translateSegments(AiBookTranslator.TRANSLATION_SYSTEM_PROMPT,
                        AiBookTranslator.buildUserPrompt(
                            book.title, chapterTitle, glossary.entries, previousTail, batch, retryError, style
                        ))
                }
                currentCoroutineContext().ensureActive()
                storeCheckpoint(directory, batch, result)
                result
            }
            val translated = if (mode == Mode.STANDARD) draft else checkpoint(directory, batch, draft) ?: run {
                val result = requestBatch(batch, index, preservedTerms) { retryError ->
                    client.translateSegments(AiBookTranslator.POLISH_SYSTEM_PROMPT,
                        AiBookTranslator.buildPolishUserPrompt(
                            book.title, chapterTitle, glossary.entries, batch, draft, style, retryError
                        ))
                }
                currentCoroutineContext().ensureActive()
                storeCheckpoint(directory, batch, result, draft)
                result
            }
            previousTail = translated.lastOrNull()?.takeLast(600)
            progress(Coverage(index + 1, batches.size))
        }
        val title = if (mode == Mode.POLISH) "${client.displayName} AI 精修译本" else "${client.displayName} AI 译本"
        publishCheckpoints(book, directory, blocks, plan, title, mode)
    }

    private suspend fun requestBatch(
        batch: TranslationBatch, index: Int, preservedTerms: List<String>,
        request: suspend (String?) -> JSONObject
    ): List<String> {
        var reason: String? = null
        repeat(3) { attempt ->
            try {
                return AiBookTranslator.extractValidated(
                    request(reason), batch, preservedTerms, strict = attempt == 0
                )
            } catch (error: AiRequestException) {
                reason = error.message
                if (attempt < 2) delay(AiBookTranslator.retryDelayMillis(reason))
            }
        }
        error("批次 ${index + 1}：${reason.orEmpty()}")
    }

    private suspend fun publishCheckpoints(
        book: Book, directory: File, blocks: List<List<String>>, plan: List<List<TranslationBatch>>,
        title: String, mode: Mode = Mode.STANDARD
    ) {
        require(plan.any { it.isNotEmpty() }) { "本书没有可翻译的正文" }
        val lines = mutableMapOf<String, List<String>>()
        val chapters = plan.mapIndexed { chapter, batches ->
            val translations = batches.map {
                val draft = checkpoint(directory, it) ?: error("译文批次尚未收齐")
                if (mode == Mode.STANDARD) draft
                else checkpoint(directory, it, draft) ?: error("精修译文批次尚未收齐")
            }
            lines.putAll(AiBookTranslator.sentenceBoundariesFromBatches(batches, translations, blocks[chapter]))
            AiBookTranslator.mergeBatchTranslations(batches, translations, blocks[chapter])
        }
        publish(book, directory, Book.AI_TRANSLATION_ID_PREFIX + book.id, title, chapters, lines, blocks,
            targetTitles = book.chapters.map { it.title })
    }

    private suspend fun publish(
        book: Book, directory: File, id: String, title: String, chapters: List<List<String>>,
        lines: Map<String, List<String>> = emptyMap(), source: List<List<String>>? = null,
        targetTitles: List<String> = emptyList()
    ) {
        val isAi = id.startsWith(Book.AI_TRANSLATION_ID_PREFIX)
        val policy = TranslationAligner.ZhSplitPolicy.forAiTranslation(isAi).copy(knownSentences = lines)
        val original = source ?: paragraphs(book)
        val pairs = TranslationAligner.align(original, chapters, meaning = null, zhSplit = policy)
        require(pairs.isNotEmpty()) { "未找到可对齐的句对，请检查原书和译本正文" }
        val memory = TranslationMemory(
            book.id, book.title, id, title, System.currentTimeMillis(), pairs,
            alignerVersion = TranslationAligner.VERSION
        )
        val archive = JSONObject().put("memory", memory.toJson())
            .put("chapters", JSONArray(chapters.map { JSONArray(it) })).put("lines", JSONObject(lines))
            .put("sourceChapters", JSONArray(original.map { JSONArray(it) })).put("targetTitles", JSONArray(targetTitles))
        currentCoroutineContext().ensureActive()
        checkNotNull(library.assertSameGeneration(book)) { "本书已被删除" }
        currentCoroutineContext().ensureActive()
        writeJson(File(directory, "archive.json"), archive)
        invalidateLookup()
    }

    private fun activeClient() = profiles.load().let { settings ->
        require(settings.remoteReady && settings.activeProvider != null) { "请先在设置中配置并启用 AI 服务商" }
        AiTranslators.forSettings(settings)
    }

    private fun bookDirectory(book: Book): File {
        require(book.id.isNotBlank() && book.id !in setOf(".", "..") &&
            book.id.none { it == '/' || it == '\\' || it == ':' })
        val owner = library.profiles.dataDirForBook(book) ?: library.profiles.dataDir
        return File(owner, "desktop-translation/${book.id}/${book.addedAt}")
    }

    private suspend fun <T> forBook(book: Book, operation: suspend (File) -> T): T =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                checkNotNull(library.assertSameGeneration(book)) { "本书已被删除" }
                operation(bookDirectory(book))
            }
        }

    private suspend fun paragraphs(book: Book): List<List<String>> =
        book.chapters.indices.map { index -> loadDesktopTtsChapter(book, index).blocks }

    private fun plan(chapters: List<List<String>>): List<List<TranslationBatch>> =
        chapters.mapIndexed { index, blocks -> AiBookTranslator.groupIntoBatches(index, blocks) }

    private fun archive(directory: File): JSONObject? = readJson(File(directory, "archive.json"))
    private fun readGlossary(directory: File): BookGlossary =
        readJson(File(directory, "glossary.json"))?.let(BookGlossary::fromJson) ?: BookGlossary("")

    private fun keepTerms(glossary: BookGlossary) =
        glossary.entries.filter { it.enabled && it.translation.isBlank() }.map { it.term }

    private fun coverage(directory: File, batches: List<TranslationBatch>) =
        Coverage(batches.count { checkpoint(directory, it) != null }, batches.size)

    private fun checkpointFile(directory: File, batch: TranslationBatch, polished: Boolean = false): File {
        val folder = if (polished) "polished-batches" else "batches"
        return File(directory, "$folder/${batch.chapterIndex}-${batch.batchIndex}.json")
    }

    private fun checkpoint(directory: File, batch: TranslationBatch, draft: List<String>? = null): List<String>? =
        runCatching {
            val json = readJson(checkpointFile(directory, batch, draft != null)) ?: return null
            if (json.optString("hash") != AiBookTranslator.sourceHash(batch.paragraphs)) return null
            if (draft != null && json.optString("draftHash") != AiBookTranslator.sourceHash(draft)) return null
            strings(json.getJSONArray("text")).takeIf { it.size == batch.paragraphs.size && it.none(String::isBlank) }
        }.getOrNull()

    private fun storeCheckpoint(
        directory: File, batch: TranslationBatch, texts: List<String>, draft: List<String>? = null
    ) = writeJson(
        checkpointFile(directory, batch, draft != null),
        JSONObject().put("hash", AiBookTranslator.sourceHash(batch.paragraphs))
            .put("text", JSONArray(texts)).apply {
                if (draft != null) put("draftHash", AiBookTranslator.sourceHash(draft))
            }
    )

    private fun strings(array: JSONArray) = (0 until array.length()).map(array::getString)

    private fun readJson(file: File) = if (file.isFile) JSONObject(file.readText()) else null

    private fun writeJson(file: File, json: JSONObject) {
        file.parentFile.mkdirs()
        val temporary = Files.createTempFile(file.parentFile.toPath(), ".translation-", ".tmp").toFile()
        try {
            temporary.writeText(json.toString())
            replaceFileAtomically(temporary, file)
        } finally {
            temporary.delete()
        }
    }

}
