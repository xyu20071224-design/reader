package com.linguareader.desktop

import com.linguareader.shared.data.LibraryRepository
import com.linguareader.shared.sync.InMemorySecretStore
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipFile
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopTranslationReviewTest {
    @get:Rule val temporary = TemporaryFolder()
    private val first = "The owl left at dawn."
    private val second = "The cottage was quiet."
    private val third = "Rain fell in the garden."
    private val merged = "猫头鹰破晓离开，屋里也安静下来。"
    private val rain = "花园下起了雨。"

    @Test fun correctionsSurviveReopenAndRealignButUndoAndEditionChangeStopCoverage() = runBlocking {
        val source = "$first $second $third"
        val fixture = fixture(source, "$merged$rain")
        val (book, service) = fixture
        val opened = service.reviewWorkspace(book, ReviewMethod.PERSONAL)
        val group = TranslationReviewRequest(0, 1, 0, 0, ReviewLevel.SENTENCE, "Reader", "Matching clause group")
        assertEquals(ReviewStatus.ACTIVE, service.saveReview(book, opened, ReviewMethod.PERSONAL, group))
        assertEquals(ReviewStatus.ACTIVE,
            service.saveReview(book, opened, ReviewMethod.PERSONAL, group.copy(sourceFirst = 2, sourceLast = 2,
                targetFirst = 1, targetLast = 1)))
        val restarted = fixture.restart()
        assertEquals(merged, restarted.lookup(book, 0, first, source)?.chinese)
        assertTrue(restarted.lookup(book, 0, second, source)!!.manuallyReviewed)
        assertEquals(rain, restarted.lookup(book, 0, third, source)?.chinese)
        restarted.realign(book)
        val history = restarted.reviewWorkspace(book, ReviewMethod.PERSONAL).history
        assertEquals(2, history[0].raw!!.getJSONArray("candidates").length())
        assertTrue(restarted.lookup(book, 0, second, source)!!.manuallyReviewed)
        restarted.undoReview(book, history[0].id)
        assertFalse(restarted.lookup(book, 0, second, source)?.manuallyReviewed ?: false)
        restarted.attach(book, file("new-target.txt", "${merged}花园今晨迎来一场降雨。"))
        val edition = restarted.reviewWorkspace(book, ReviewMethod.PERSONAL)
        assertEquals(listOf(ReviewStatus.UNDONE, ReviewStatus.NEEDS_REVIEW), edition.history.map(edition.corpus::status))
        assertFalse(restarted.lookup(book, 0, third, source)?.manuallyReviewed ?: false)
    }

    @Test fun ambiguityAndPersonalNotesNeverEnterIndependentExport() = runBlocking {
        val (book, service) = fixture("$first $first $third", "$merged$rain")
        val opened = service.reviewWorkspace(book, ReviewMethod.PERSONAL)
        val request = TranslationReviewRequest(0, 0, 0, 0, ReviewLevel.SENTENCE, "Reader", "Personal correction")
        assertEquals(ReviewStatus.NEEDS_REVIEW, service.saveReview(book, opened, ReviewMethod.PERSONAL, request))
        assertEquals(ReviewStatus.ACTIVE,
            service.saveReview(book, opened, ReviewMethod.PERSONAL, request.copy(sourceFirst = 2, sourceLast = 2)))
        val output = File(temporary.root, "review.zip")
        assertFailsWith<IllegalArgumentException> { service.exportReviews(book, output) }
        assertFalse(output.exists())

        val blind = service.reviewWorkspace(book, ReviewMethod.INDEPENDENT)
        assertTrue(blind.history.isEmpty())
        assertNull(blind.candidate(0, third, ""))
        val originalReviewFixture = request.copy(sourceFirst = 2, sourceLast = 2, targetFirst = 1, targetLast = 1,
            reviewer = "Fixture author", basis = "Independent sentence relation written for this original test")
        assertFailsWith<IllegalArgumentException> { service.saveReview(book, blind, ReviewMethod.INDEPENDENT, originalReviewFixture) }
        assertEquals(ReviewStatus.ACTIVE, service.saveReview(book, blind, ReviewMethod.INDEPENDENT,
            originalReviewFixture.copy(independentAttested = true)))
        service.exportReviews(book, output)
        ZipFile(output).use { zip ->
            val golden = JSONObject(zip.getInputStream(zip.getEntry("golden-samples.json")).bufferedReader().use { it.readText() })
            val rows = golden.getJSONArray("samples")
            assertEquals(1, rows.length())
            val review = rows.getJSONObject(0)
            assertEquals(third, review.getString("en"))
            assertEquals(rain, review.getJSONObject("approved").getString("zh"))
            assertTrue(review.getJSONObject("review").isNull("rawCandidate"))
            assertTrue(zip.getEntry("corpus-manifest.json") != null)
        }
    }

    private suspend fun fixture(source: String, target: String): Fixture {
        val context = DesktopAppContext(temporary.newFolder())
        val library = LibraryRepository(context)
        val book = library.registerImportedBook(importDesktopBook(library.booksDir, file("source.txt", source)))
        val service = DesktopTranslationService(context, library, InMemorySecretStore())
        service.attach(book, file("target.txt", target))
        return Fixture(book, service, context, library)
    }

    private fun file(name: String, text: String) = temporary.newFile(name).apply { writeText(text) }

    private data class Fixture(val book: com.linguareader.shared.data.Book, val service: DesktopTranslationService,
        val context: DesktopAppContext, val library: LibraryRepository) {
        fun restart() = DesktopTranslationService(context, library, InMemorySecretStore())
    }
}

