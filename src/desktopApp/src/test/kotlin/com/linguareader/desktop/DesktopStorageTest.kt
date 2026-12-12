package com.linguareader.desktop

import com.linguareader.shared.data.LibraryRepository
import com.linguareader.shared.data.VocabularyRepository
import com.linguareader.shared.importer.BookImporter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.util.UUID

class DesktopStorageTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun rechecksPreviewAndPreservesBooksStagesAndUnrecognizedFiles() = runBlocking {
        // Keep an alias in the input path even when the host temp directory is canonical.
        val home = File(tmp.newFolder("base"), "./home").apply { mkdirs() }
        val context = DesktopAppContext(home)
        val library = LibraryRepository(context)
        val bookFile = tmp.newFile("sample.txt").apply { writeText("A reader opened this book.") }
        val book = library.registerImportedBook(BookImporter(library.booksDir).import(bookFile, bookFile.name))
        val store = DesktopSavedChapters(library.profiles.dataDir)
        val cache = store.storageRoots().single()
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
        assertEquals(
            setOf(reclaimed.parentFile, noLongerOrphan.parentFile, revision.parentFile),
            report.orphans.map { it.path }.toSet()
        )
        File(library.booksDir, noLongerOrphan.parentFile.name).mkdir()
        val createdAfterScan = audio("55555555555555555555")
        assertEquals(16L, storage.clean(report))
        assertFalse(reclaimed.exists())
        assertFalse(revision.exists())
        for (item in listOf(keep, noLongerOrphan, createdAfterScan, stage, damaged)) assertTrue(item.exists())
        assertEquals(book.id, library.loadBooks().single().id)
    }

    @Test fun redirectedAudioSubtreeAfterPreviewPreservesBothProfiles() = runBlocking {
        val home = tmp.newFolder("profile")
        val context = DesktopAppContext(home)
        val library = LibraryRepository(context)
        val audio = DesktopSavedChapters(library.profiles.dataDir)
        val orphan = File(audio.storageRoots().single(), "11111111111111111111").apply { mkdirs() }
        val local = File(orphan, "local").apply { writeText("local") }
        val other = tmp.newFolder("other-profile")
        val foreign = File(other, "foreign").apply { writeText("foreign") }
        val link = File(orphan, "linked")
        val storage = DesktopStorage(library, VocabularyRepository(context), File(home, "packs"), listOf(audio))
        val preview = storage.scan()
        assertEquals(orphan, preview.orphans.single().path)
        try {
            directoryLink(link, other.canonicalFile)
            assertTrue(storage.scan().orphans.isEmpty())
            assertEquals(0L, storage.clean(preview))
            assertEquals("local", local.readText())
            assertEquals("foreign", foreign.readText())
        } finally {
            Files.deleteIfExists(link.toPath())
        }
        Unit
    }

    private fun directoryLink(link: File, target: File) {
        if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) {
            val process = ProcessBuilder("cmd.exe", "/d", "/c", "mklink", "/J", link.absolutePath, target.absolutePath)
                .redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            assertEquals(output, 0, process.waitFor())
        } else {
            Files.createSymbolicLink(link.toPath(), target.toPath())
        }
    }
}
