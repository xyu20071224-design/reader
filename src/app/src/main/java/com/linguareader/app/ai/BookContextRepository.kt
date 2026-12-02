package com.linguareader.app.ai

import com.linguareader.app.data.BookScopedStore
import com.linguareader.app.data.BookProfileFiles
import android.content.Context
import com.linguareader.app.data.Book
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * Builds a book profile, degrading to the offline glossary when the remote
 * backend fails (F-126: AI 请求失败/超时自动降级).
 */
internal suspend fun buildContextProfile(
    translator: AiTranslator,
    bookTitle: String,
    chapters: List<ChapterText>
): BookContextProfile {
    if (chapters.isEmpty()) return BookContextProfile(bookId = "", bookTitle = bookTitle)
    return try {
        translator.buildBookContext(bookTitle, chapters)
    } catch (failure: Throwable) {
        if (failure is CancellationException || translator.offline) throw failure
        LocalGlossaryTranslator().buildBookContext(bookTitle, chapters)
    }
}

/**
 * Word-lookup counterpart of [buildContextProfile]: a remote failure degrades
 * to the offline glossary, but — unlike profile generation — the degradation is
 * reported via [AiLookupOutcome.remoteFailed] so the UI can tell the user
 * (silently swallowing it was defect #3: a wrong key/endpoint made every tap
 * look like "nothing happened").
 */
internal suspend fun lookupWithContextFallback(
    translator: AiTranslator,
    profile: BookContextProfile,
    request: AiLookupRequest
): AiLookupOutcome = try {
    AiLookupOutcome(translator.translate(profile, request))
} catch (failure: Throwable) {
    if (failure is CancellationException || translator.offline) throw failure
    AiLookupOutcome(
        result = LocalGlossaryTranslator().translate(profile, request),
        remoteFailed = true
    )
}

/**
 * Owns per-book context profiles.
 *
 * Profile generation chooses the configured backend: DeepSeek when the user
 * supplied a key, otherwise the offline local glossary. Lookup never blocks
 * on network when no profile exists yet.
 */
class BookContextRepository(
    private val context: Context,
    private val settingsStore: AiSettingsStore
) : BookScopedStore {
    private val files = BookProfileFiles(context)
    private val profilesDir get() = File(files.root, "ai/book-context").apply { mkdirs() }
    private val mutex = Mutex()

    suspend fun profileFor(book: Book): BookContextProfile? = withContext(files.io(book)) {
        val file = profileFile(book.id)
        if (!file.isFile) return@withContext null
        runCatching { BookContextProfile.fromJson(JSONObject(file.readText())) }.getOrNull()
    }

    /**
     * Whether a profile file exists on disk. Feeds the shelf's ready label
     * after process death without parsing JSON (refresh checks every book).
     */
    suspend fun hasProfile(bookId: String): Boolean = withContext(files.io()) {
        profileFile(bookId).isFile
    }

    /**
     * Reads the profile's `source` ("deepseek" / "local"), or null when no
     * profile file exists. Lets the shelf seeding distinguish a genuinely-remote
     * profile from one that degraded to the offline glossary, so a misconfigured
     * key is not reported as "AI 语境：就绪" after a process restart. The file is
     * small and parsed only for books that already have a profile.
     */
    suspend fun sourceOf(bookId: String): String? = withContext(files.io()) {
        val file = profileFile(bookId)
        if (!file.isFile) return@withContext null
        runCatching {
            JSONObject(file.readText()).optString("source").ifBlank { "local" }
        }.getOrNull()
    }

    suspend fun generate(book: Book, force: Boolean = false): BookContextProfile = withContext(files.io(book)) {
        val existing = if (force) null else profileFor(book)
        if (existing != null) return@withContext existing

        val profile = withContext(Dispatchers.IO) {
            val chapters = ChapterTextExtractor().extract(book)
            if (chapters.isEmpty()) {
                BookContextProfile(bookId = book.id, bookTitle = book.title)
            } else {
                buildContextProfile(chooseTranslator(), book.title, chapters)
                    .copy(bookId = book.id, bookTitle = book.title)
            }
        }

        mutex.withLock {
            withContext(Dispatchers.IO) {
                val temp = File(profilesDir, "${book.id}.json.tmp")
                temp.writeText(profile.toJson().toString())
                if (!temp.renameTo(profileFile(book.id))) {
                    profileFile(book.id).writeText(temp.readText())
                    temp.delete()
                }
            }
        }
        profile
    }

    /**
     * Returns an outcome whose result is null when no profile is ready or the
     * backend has nothing to add. A remote failure is reported through
     * [AiLookupOutcome.remoteFailed] instead of being swallowed silently.
     */
    suspend fun translate(
        book: Book,
        request: AiLookupRequest
    ): AiLookupOutcome {
        val profile = profileFor(book) ?: return AiLookupOutcome(result = null)
        val settings = settingsStore.load()
        val translator = if (settings.powerEnabled && profile.source == "deepseek" && settings.remoteReady) {
            AiTranslators.forSettings(settings)
        } else {
            LocalGlossaryTranslator()
        }
        return lookupWithContextFallback(translator, profile, request)
    }

    override val storeId: String = "ai/book-context"

    override fun storageRoots(): List<File> = listOf(profilesDir)

    override suspend fun deleteBookData(book: Book) = withContext(files.io(book)) { delete(book.id) }

    fun delete(bookId: String) {
        profileFile(bookId).delete()
    }

    private fun chooseTranslator(): AiTranslator {
        val settings = settingsStore.load()
        return if (settings.powerEnabled && settings.remoteReady) AiTranslators.forSettings(settings)
        else LocalGlossaryTranslator()
    }

    private fun profileFile(bookId: String): File = File(profilesDir, "$bookId.json")
}
