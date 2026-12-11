package com.linguareader.desktop

import com.linguareader.shared.data.Book
import com.linguareader.shared.data.BookScopedStore
import com.linguareader.shared.data.LibraryRepository
import com.linguareader.shared.data.VocabularyRepository
import com.linguareader.shared.importer.BookImporter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.UUID

class DesktopStorageTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun rechecksPreviewAndPreservesBooksStagesAndUnrecognizedFiles() = runBlocking {
        val home = tmp.newFolder("home")
        val context = DesktopAppContext(home)
        val library = LibraryRepository(context)
        val bookFile = tmp.newFile("sample.txt").apply { writeText("A reader opened this book.") }
        val book = library.registerImportedBook(BookImporter(library.booksDir).import(bookFile, bookFile.name))
        val cache = File(home, "audio")
        val store = object : BookScopedStore {
            override val storeId = "audio"
            override fun storageRoots() = listOf(cache)
            override suspend fun deleteBookData(book: Book) = Unit
        }
        fun audio(id: String) = File(cache, "$id/speech").apply { parentFile.mkdirs(); writeText("audio") }
        val keep = audio(book.id)
        val reclaimed = audio("11111111111111111111")
        val noLongerOrphan = audio("22222222222222222222")
        val stage = File(library.booksDir, ".import-" + UUID.randomUUID()).apply { mkdir() }
        val damaged = File(library.booksDir, "33333333333333333333/metadata.json").apply {
            parentFile.mkdirs(); writeText("broken index")
        }
        val revision = File(library.booksDir, "44444444444444444444/lr-body-epub-" + UUID.randomUUID())
        revision.mkdirs()
        File(revision, "page.xhtml").writeText("uncommitted")
        val storage = DesktopStorage(library, VocabularyRepository(context), File(home, "packs"), listOf(store))
        val report = storage.scan()
        assertEquals(3, report.orphans.size)
        File(library.booksDir, noLongerOrphan.parentFile.name).mkdir()
        val createdAfterScan = audio("55555555555555555555")
        assertEquals(16L, storage.clean(report))
        assertFalse(reclaimed.exists())
        assertFalse(revision.exists())
        for (item in listOf(keep, noLongerOrphan, createdAfterScan, stage, damaged)) assertTrue(item.exists())
        assertEquals(book.id, library.loadBooks().single().id)
    }
}
