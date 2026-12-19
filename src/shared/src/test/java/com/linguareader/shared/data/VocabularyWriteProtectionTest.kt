package com.linguareader.shared.data

import com.linguareader.shared.app.AppContext
import com.linguareader.shared.app.PreferencesStore
import kotlinx.coroutines.runBlocking
import org.json.JSONException
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class VocabularyWriteProtectionTest {
    @get:Rule val temporary = TemporaryFolder()
    private val context = object : AppContext {
        override val filesDir: File get() = temporary.root
        override fun prefs(name: String): PreferencesStore = error("No preferences required")
    }
    private val file get() = File(context.filesDir, "vocabulary.json")
    private val pace = ReviewMode.GENTLE.toPace()
    private val word = SavedWord("go", "go", "", "move", sentence = "Go.", bookId = "book",
        bookTitle = "Book", chapterTitle = "One", addedAt = 1, reviewCount = 3)

    private fun withBrokenWords(action: suspend (VocabularyRepository) -> Unit) = runBlocking {
        // The first card is recoverable. A second incomplete record must block rewriting the array.
        val bytes = "[${word.toJson()},{}]".toByteArray()
        file.writeBytes(bytes)
        val repository = VocabularyRepository(context)
        val failure = runCatching { action(repository) }.exceptionOrNull()
        assertContentEquals(bytes, file.readBytes(), "original vocabulary bytes")
        assertTrue(failure is JSONException, "expected a parse failure, got $failure")
    }

    @Test fun savingDoesNotReplaceUnreadableWords() = withBrokenWords { repository ->
        val book = Book("book", "Book", "", context.filesDir.path, null, listOf(Chapter("One", "a")), 1)
        val lookup = WordLookup("read", "I read.", "", 0, 0f, 0f)
        val entry = ContextualDictionaryEntry("read", "read", "", emptyList(), emptyList(), null, PartOfSpeech.VERB)
        repository.save(book, "One", lookup, entry)
    }

    @Test fun reviewingDoesNotReplaceUnreadableWords() = withBrokenWords {
        it.review(word.id, true, pace)
    }

    @Test fun upsertingDoesNotReplaceUnreadableWords() = withBrokenWords {
        it.upsert(word.copy(id = "other"))
    }

    @Test fun observationReportsReadFailure() = withBrokenWords {
        it.rememberSurfaceForms(listOf(ContextualDictionaryEntry(
            "went", "go", "", emptyList(), emptyList(), null, PartOfSpeech.VERB)))
    }

    @Test fun failedReviewReplacementKeepsAllBytesAndCanBeRetriedOnce() = runBlocking {
        val repository = VocabularyRepository(context)
        repository.upsert(word)
        val original = file.readBytes()
        val failing = VocabularyRepository(context) { _, _ -> throw IOException("replacement refused") }
        assertFailsWith<IOException> { failing.review(word.id, true, pace) }
        assertContentEquals(original, file.readBytes())
        assertEquals(4, repository.review(word.id, true, pace).single().reviewCount)
    }

    @Test fun missingCardCannotBeReportedAsReviewedOrWriteAnEmptyFile() = runBlocking {
        val repository = VocabularyRepository(context)
        assertFailsWith<IllegalStateException> { repository.review(word.id, true, pace) }
        assertTrue(!file.exists())
    }

    @Test fun trailingDocumentOrRawNulCannotBeLostOnReview() = runBlocking {
        val first = "[${word.toJson()}]"
        val second = "[${word.copy(id = "other").toJson()}]"
        for (separator in listOf("\n", "\u0000")) {
            val original = (first + separator + second).toByteArray()
            file.writeBytes(original)
            val failure = runCatching { VocabularyRepository(context).review(word.id, true, pace) }.exceptionOrNull()
            assertContentEquals(original, file.readBytes())
            assertTrue(failure is IOException)
        }
    }

    @Test fun invalidUtf8InsideAnOtherwiseValidCardBlocksMutation() = runBlocking {
        val json = "[${word.toJson()}]"
        val bytes = json.toByteArray().apply { this[json.indexOf("move")] = 0xff.toByte() }
        file.writeBytes(bytes)
        val result = runCatching { VocabularyRepository(context).review(word.id, true, pace) }
        assertContentEquals(bytes, file.readBytes())
        assertTrue(result.exceptionOrNull() is IOException)
    }

    @Test fun preexistingTemporaryFileIsNeverTruncatedBySaveOrRemove() = runBlocking {
        val reserved = File(context.filesDir, "vocabulary.json.tmp").apply { writeText("unrelated bytes") }
        val repository = VocabularyRepository(context)
        repository.upsert(word)
        assertEquals("unrelated bytes", reserved.readText())
        repository.remove(word.id)
        assertEquals("unrelated bytes", reserved.readText())
        assertTrue(repository.load().isEmpty())
    }
}
