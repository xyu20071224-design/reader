package com.linguareader.desktop

import com.linguareader.shared.sync.BlobInfo
import com.linguareader.shared.sync.CloudBook
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

class DesktopCloudBookReviewDeckTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun reviewDeckGuardsDuplicateAnswersAndKeepsSameCardOnFailure() {
        val original = ReviewDeck(listOf("first", "second"))
        val pending = original.beginAnswer("first")!!
        assertNull(pending.beginAnswer("first"))
        assertNull(pending.beginAnswer("second"))
        val afterFailure = pending.finishAnswer("first", succeeded = false)!!
        assertEquals("first", afterFailure.currentId)
        val retry = afterFailure.beginAnswer("first")!!
        val afterSuccess = retry.finishAnswer("first", succeeded = true)!!
        assertEquals("second", afterSuccess.currentId)
        assertEquals(listOf("first", "second"), afterSuccess.wordIds)
    }

    @Test fun verifiedCloudBytesImportThroughDesktopShelfImporter() = runBlocking {
        val booksDir = File(temp.root, "books").apply { mkdirs() }
        val body = "A remote book for real importer verification.".toByteArray()
        val source = File(temp.root, "download.part").apply { writeBytes(body) }
        val hash = MessageDigest.getInstance("SHA-256").digest(body).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        val id = hash.take(20)
        val cloud = CloudBook(id, body.size.toLong(), "Remote Reader Title")
        val listing = BlobInfo(id, body.size.toLong(), hash)

        val imported = importVerifiedCloudBook(booksDir, source, cloud, listing)

        assertEquals(id, imported.id)
        assertEquals("Remote Reader Title", imported.title)
        assertTrue(File(imported.extractedDir).isDirectory)
    }

    @Test fun cloudImportRejectsDigestAndSizeMismatchBeforeCreatingBook() = runBlocking {
        val booksDir = File(temp.root, "books").apply { mkdirs() }
        val body = "not the announced source".toByteArray()
        val source = File(temp.root, "download.part").apply { writeBytes(body) }
        val cloud = CloudBook("00000000000000000000", body.size.toLong(), "Bad source")
        val listing = BlobInfo(cloud.bookId, body.size.toLong(), "f".repeat(64))

        val failure = runCatching { importVerifiedCloudBook(booksDir, source, cloud, listing) }.exceptionOrNull()

        assertTrue(failure is IllegalArgumentException)
        assertTrue(booksDir.listFiles().isNullOrEmpty())
    }
}
