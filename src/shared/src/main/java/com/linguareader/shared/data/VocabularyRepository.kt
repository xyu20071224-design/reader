package com.linguareader.shared.data

import com.linguareader.shared.app.AppContext
import com.linguareader.shared.sync.SyncProfiles
import com.linguareader.shared.ai.AiLookupResult
import com.linguareader.shared.sync.DeletionFacts
import com.linguareader.shared.sync.SyncCollections
import com.linguareader.shared.sync.SyncPayloadCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.util.Locale

data class VocabularySurfaceFormsUpdate(val savedWords: List<SavedWord>, val changed: Boolean)

class VocabularyRepository(
    private val appContext: AppContext,
    private val replaceDeletionFile: (File, File) -> Unit = BookDeletionPaths::replaceFileAtomically
) : BookScopedStore {
    private val profiles = SyncProfiles.forFiles(appContext.filesDir)
    private val vocabularyFile get() = File(profiles.dataDir, "vocabulary.json")
    private val mutex = profiles.vocabularyLock

    suspend fun load(): List<SavedWord> = withContext(Dispatchers.IO) {
        mutex.withLock { read() }
    }

    internal suspend fun loadForSync(): List<SavedWord> = withContext(Dispatchers.IO) { mutex.withLock { readForDeletion() } }

    /** Version/owner predicate and write use one path-wide critical section. */
    internal suspend fun updateFromSync(id: String, transform: (SavedWord?) -> SavedWord?) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val current = readForDeletion(); val old = current.firstOrNull { it.id == id }; val next = transform(old)
            if (old == next) return@withLock
            writeForDeletion(current.filterNot { it.id == id } + listOfNotNull(next))
        }
    }

    /** Destructive confirmation must not mistake an unreadable vocabulary file for zero words. */
    suspend fun countForBook(bookId: String): Int = withContext(Dispatchers.IO) {
        mutex.withLock { readForDeletion().count { it.bookId == bookId } }
    }

    suspend fun save(
        book: Book,
        chapterTitle: String,
        lookup: WordLookup,
        entry: ContextualDictionaryEntry,
        mode: ReviewMode = ReviewMode.GENTLE,
        aiResult: AiLookupResult? = null
    ): List<SavedWord> = save(book, chapterTitle, lookup, entry, mode.toPace(), aiResult)

    suspend fun save(
        book: Book,
        chapterTitle: String,
        lookup: WordLookup,
        entry: ContextualDictionaryEntry,
        pace: ReviewPace,
        aiResult: AiLookupResult? = null,
        pdfLocation: PdfWordLocation? = null
    ): List<SavedWord> = withContext(Dispatchers.IO) {
        mutex.withLock {
            profiles.requireActiveBook(book)
            val current = read()
            val headword = entry.matchedPhrase ?: entry.headword
            val id = headword.lowercase(Locale.ROOT)
            val now = System.currentTimeMillis()
            val existing = current.firstOrNull { it.id == id }
            // 同一个词可能以不同形态被查到（study / studied / studying），逐次累积，
            // 供阅读页做整词高亮；原型本身单独传，不必重复存。
            val surfaceForms = mergeSurfaceForms(headword, existing?.surfaceForms.orEmpty(), listOf(entry.surfaceWord))
            val saved = SavedWord(
                id = id,
                headword = headword,
                phonetic = entry.phonetic,
                meaning = entry.senses.take(3).joinToString("\n") { it.text },
                aiMeaning = aiResult?.contextualMeaning.orEmpty(),
                aiSource = aiResult?.source.orEmpty(),
                aiExplanation = aiResult?.explanation.orEmpty(),
                sentence = lookup.sentence.ifBlank { lookup.paragraph },
                bookId = book.id,
                bookTitle = book.title,
                chapterTitle = chapterTitle,
                addedAt = existing?.addedAt ?: now,
                reviewLevel = existing?.reviewLevel ?: 0,
                nextReviewAt = existing?.nextReviewAt ?: now + pace.firstDelayMillis,
                reviewCount = existing?.reviewCount ?: 0,
                surfaceForms = surfaceForms,
                // 同步冲突裁决的版本戳：本次保存的时间。
                updatedAt = now,
                pdfLocation = pdfLocation
            )
            val state = profiles.activeState()
            val record = SyncPayloadCodec.savedWordRecord(saved)
            val lastDelete = state.readDeletionFacts().filter { DeletionFacts.applies(it, record) }.maxOfOrNull { it.updatedAt } ?: 0L
            val previousVersion = maxOf(existing?.updatedAt ?: 0L, existing?.addedAt ?: 0L,
                state.readSynced()[record.key] ?: 0L, lastDelete)
            val updated = current.filterNot { it.id == id } + saved.copy(updatedAt = nextVersion(now, previousVersion))
            write(updated)
            sorted(updated)
        }
    }

    /**
     * Learns real dictionary-resolved surfaces only for existing IDs, without changing their
     * meaning, original context or review progress. Callers may pass word/primary/related entries
     * together. No new valid form means no write (including no updatedAt change). `changed`
     * reports a successful write; [VocabularySurfaceFormsUpdate.savedWords] is the current snapshot
     * even on a no-op. IO failures propagate so lookup can keep its dictionary result separately.
     */
    suspend fun rememberSurfaceForms(entries: List<ContextualDictionaryEntry>): VocabularySurfaceFormsUpdate =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val current = read()
                val byId = entries.filter { (it.matchedPhrase ?: it.headword).isNotBlank() }
                    .groupBy { (it.matchedPhrase ?: it.headword).lowercase(Locale.ROOT) }
                var changed = false
                val now = System.currentTimeMillis()
                val updated = current.map { old ->
                    val candidates = byId[old.id] ?: return@map old
                    val known = (old.surfaceForms + old.headword).map(::surfaceKey).toSet()
                    val newForms = candidates.map { it.surfaceWord.trim() }
                        .filter { validSurfaceForm(old.headword, it) && surfaceKey(it) !in known }
                        .distinctBy(::surfaceKey)
                    if (newForms.isEmpty()) old else {
                        changed = true
                        old.copy(surfaceForms = mergeSurfaceForms(old.headword, old.surfaceForms, newForms),
                            updatedAt = nextVersion(now, maxOf(old.updatedAt, old.addedAt)))
                    }
                }
                if (changed) write(updated)
                VocabularySurfaceFormsUpdate(sorted(updated), changed)
            }
        }

    private fun surfaceKey(value: String): String = value.trim().replace(SURFACE_WHITESPACE, " ").lowercase(Locale.ROOT)

    private fun validSurfaceForm(headword: String, form: String): Boolean =
        form.isNotBlank() && surfaceKey(form) != surfaceKey(headword) &&
            (!headword.trim().any(Char::isWhitespace) || form.any(Char::isWhitespace))

    private fun mergeSurfaceForms(headword: String, existing: List<String>, observed: List<String>): List<String> =
        (existing + observed).map { it.trim() }.filter { validSurfaceForm(headword, it) }
            .distinctBy(::surfaceKey).takeLast(MAX_SURFACE_FORMS)

    override val storeId: String = "vocabulary"

    /** 生词本是单个 JSON 文件，不是目录；这里返回文件本身。 */
    override fun storageRoots(): List<File> = listOf(vocabularyFile)

    /**
     * 删书连带删该书生词（2026-09-01 拍板的**行为变更**）。
     *
     * 此前生词完全不随书删除：保存时记了 bookId，却只有按词 id 删的 remove(id)，
     * 于是书从书架消失后，它的生词还留在生词本里，带着一个打不开的书名，且没有
     * 任何入口能按书清掉。现在随书清理 —— 因为不可逆，删除对话框必须显示条数。
     */
    override suspend fun deleteBookData(book: Book) { removeByBook(book.id) }

    /**
     * 生词本是一个文件、不是按书命名的目录，默认的「子项名 = bookId」推断不适用。
     * 这里返回空 —— 但**存量脏数据确实存在**：D1.4 之前删掉的书，其生词至今仍留在
     * 文件里。那是「记录级孤儿」，不是文件级的，要清理得按 bookId 过滤记录，
     * 归 D2.4 的存储占用页面处理。
     */
    override fun orphans(books: List<Book>): List<File> = emptyList()

    suspend fun removeByBook(bookId: String, through: Long = Long.MAX_VALUE): List<SavedWord> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val current = readForDeletion()
            if (bookId.isBlank()) return@withLock sorted(current)
            val remaining = current.filterNot { it.bookId == bookId && maxOf(it.updatedAt, it.addedAt) <= through }
            if (remaining.size != current.size) writeForDeletion(remaining)
            sorted(remaining)
        }
    }

    /**
     * 同步落地：按 id 覆盖/插入一条生词，**保留传入的 updatedAt**（不改成 now），
     * 供远端版本原样落盘；新旧取舍由调用方（同步适配层）先做 LWW。
     */
    suspend fun upsert(word: SavedWord): List<SavedWord> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val updated = read().filterNot { it.id == word.id } + word
            write(updated)
            sorted(updated)
        }
    }

    suspend fun remove(id: String, expected: SavedWord? = null): List<SavedWord> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val current = readForDeletion()
            val word = current.firstOrNull { it.id == id } ?: return@withLock sorted(current)
            check(expected == null || expected == word) { "Vocabulary card changed before removal" }
            val state = profiles.activeState()
            val record = SyncPayloadCodec.savedWordRecord(word)
            val bookId = DeletionFacts.bookId(record)
            val pending = state.readOutbox().firstOrNull { it.key == record.key && DeletionFacts.bookId(it) == bookId }
            val version = maxOf(record.updatedAt, pending?.updatedAt ?: 0L)
            val updated = current.filterNot { it.id == id }
            val temp = File(vocabularyFile.parentFile, vocabularyFile.name + ".tmp")
            writeForDeletion(updated, temp) {
                if (!DeletionFacts.blocked(record.copy(updatedAt = version), state.readDeletionFacts())) {
                    val cutoff = maxOf(System.currentTimeMillis(), version)
                    val deletion = DeletionFacts.create(SyncCollections.VOCABULARY, id, bookId, 0L, cutoff)
                    // Prepare the replacement first. Persist the barrier before committing the removal.
                    // enqueue also drops stale live records without changing a pending whole-book cutoff.
                    state.enqueue(listOf(deletion))
                }
            }
            sorted(updated)
        }
    }

    suspend fun review(id: String, remembered: Boolean, pace: ReviewPace): List<SavedWord> =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val now = System.currentTimeMillis()
                val updated = read().map {
                    if (it.id == id) ReviewScheduler.reviewed(it, remembered, now, pace)
                        .copy(updatedAt = nextVersion(now, maxOf(it.updatedAt, it.addedAt))) else it
                }
                write(updated)
                sorted(updated)
            }
        }

    private fun nextVersion(now: Long, previous: Long): Long {
        check(previous < Long.MAX_VALUE) { "Vocabulary version exhausted" }
        return maxOf(now, previous + 1)
    }

    private fun read(): List<SavedWord> {
        if (!vocabularyFile.exists()) return emptyList()
        return runCatching {
            val array = JSONArray(vocabularyFile.readText())
            (0 until array.length()).map { SavedWord.fromJson(array.getJSONObject(it)) }
        }.getOrElse { emptyList() }
    }

    private fun readForDeletion(): List<SavedWord> {
        if (!vocabularyFile.exists()) return emptyList()
        val array = JSONArray(vocabularyFile.readText())
        return (0 until array.length()).map { SavedWord.fromJson(array.getJSONObject(it)) }
    }

    private fun writeForDeletion(
        words: List<SavedWord>,
        temp: File = File.createTempFile("vocabulary-deletion-", ".tmp", vocabularyFile.parentFile),
        beforeReplace: () -> Unit = {}
    ) {
        try {
            temp.writeText(JSONArray().apply { words.forEach { put(it.toJson()) } }.toString())
            beforeReplace()
            replaceDeletionFile(temp, vocabularyFile)
        } finally {
            if (temp.isFile) temp.delete()
        }
    }

    private fun write(words: List<SavedWord>) {
        val temp = File(vocabularyFile.parentFile, "${vocabularyFile.name}.tmp")
        temp.writeText(JSONArray().apply { words.forEach { put(it.toJson()) } }.toString())
        if (!temp.renameTo(vocabularyFile)) {
            vocabularyFile.writeText(temp.readText())
            temp.delete()
        }
    }

    private fun sorted(words: List<SavedWord>): List<SavedWord> =
        words.sortedWith(compareBy<SavedWord> { it.nextReviewAt }.thenByDescending { it.addedAt })

    companion object {
        private val SURFACE_WHITESPACE = Regex("\\s+")
        /** 每个词最多累积多少个表面形，避免高亮词表无限膨胀。 */
        private const val MAX_SURFACE_FORMS = 8

        fun csv(words: List<SavedWord>): String = buildString {
            appendLine("word,phonetic,meaning,ai_meaning,ai_source,ai_explanation,sentence,book,chapter,review_count,next_review_at")
            words.forEach { word ->
                appendLine(
                    listOf(
                        word.headword,
                        word.phonetic,
                        word.meaning,
                        word.aiMeaning,
                        word.aiSource,
                        word.aiExplanation,
                        word.sentence,
                        word.bookTitle,
                        word.chapterTitle,
                        word.reviewCount.toString(),
                        reviewDate(word.nextReviewAt)
                    ).joinToString(",") { csvCell(it) }
                )
            }
        }

        private fun reviewDate(epochMillis: Long): String =
            if (epochMillis <= 0L) "0"
            else java.text.SimpleDateFormat("yyyy-MM-dd", Locale.ROOT)
                .format(java.util.Date(epochMillis))

        private fun csvCell(value: String): String =
            "\"${value.replace("\"", "\"\"").replace("\r", " ").replace("\n", " / ")}\""
    }
}
