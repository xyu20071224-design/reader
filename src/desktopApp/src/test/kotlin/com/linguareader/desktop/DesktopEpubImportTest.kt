package com.linguareader.desktop

import com.linguareader.shared.data.LibraryRepository
import com.linguareader.shared.data.VocabularyRepository
import com.linguareader.shared.importer.BookImporter
import com.linguareader.shared.importer.ImportSupport
import com.linguareader.shared.sync.BookSourceFile
import com.linguareader.shared.sync.HttpSyncApi
import com.linguareader.shared.sync.SyncBlobApi
import com.linguareader.shared.sync.SyncSettings
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Exercises the desktop runtime classpath, not only the shared module's richer test classpath. */
class DesktopEpubImportTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun epubImportPersistsReadableChaptersAcrossLibraryRecreation() = runBlocking {
        val home = temporary.newFolder("isolated-home")
        val epub = File(temporary.root, "阅读 样本.epub")
        createEpub(epub)
        val library = LibraryRepository(DesktopAppContext(home))
        val imported = importDesktopBook(library.booksDir, epub)
        library.registerImportedBook(imported)

        val reopened = LibraryRepository(DesktopAppContext(home)).loadBooks().single()
        assertEquals(imported.id, reopened.id)
        assertEquals("Lantern Library", reopened.title)
        assertEquals(2, reopened.chapters.size)
        val first = File(reopened.extractedDir, reopened.chapters.first().relativePath)
        val second = File(reopened.extractedDir, reopened.chapters.last().relativePath)
        assertTrue(first.readText().contains("Lantern Library begins here."))
        assertTrue(second.readText().contains("The final shelf remains readable."))
        assertTrue(epub.readBytes().contentEquals(BookSourceFile.locate(reopened)!!.readBytes()))
    }

    @Test fun legacyEpubOnlyAcceptsTheOriginalBytes() = runBlocking {
        val original = File(temporary.root, "original.epub").also { createEpub(it) }
        val altered = File(temporary.root, "altered.epub").also {
            original.copyTo(it)
            it.appendText("changed")
        }
        val library = LibraryRepository(DesktopAppContext(temporary.newFolder()))
        val book = library.registerImportedBook(BookImporter(library.booksDir).import(original, original.name))
        assertEquals(null, BookSourceFile.locate(book))
        assertThrows(IllegalArgumentException::class.java) { bindDesktopBookSource(book, altered) }
        assertEquals(null, BookSourceFile.locate(book))
        bindDesktopBookSource(book, original)
        assertThrows(IllegalArgumentException::class.java) { bindDesktopBookSource(book, altered) }
        assertEquals(ImportSupport.sha256(original), ImportSupport.sha256(BookSourceFile.locate(book)!!))
        assertEquals(book, library.loadBooks().single())
    }

    @Test fun desktopResumesUploadAndSeedsAndroidRestore() = runBlocking {
        val base = System.getenv("LR_PHASE2_SYNC_BASE")
        assumeTrue("Standalone fixture sync server required", !base.isNullOrBlank())
        val password = checkNotNull(System.getenv("LR_PHASE2_SYNC_PASS"))
        val user = "phase2-reader"
        val secondUser = "phase2-second"
        val firstChunk = SyncBlobApi.DEFAULT_CHUNK.toLong()
        val offsets = CopyOnWriteArrayList<Long>()
        val interrupt = AtomicBoolean(true)
        val proxy = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        proxy.createContext("/") { exchange ->
            exchange.use {
                val method = exchange.requestMethod
                val path = exchange.requestURI.toString()
                if (method == "PUT" && path.startsWith("/api/v1/blobs/")) {
                    val offset = Regex("[?&]offset=(\\d+)").find(path)!!.groupValues[1].toLong()
                    offsets.add(offset)
                    if (offset > 0 && interrupt.compareAndSet(true, false)) {
                        exchange.requestBody.readBytes()
                        exchange.sendResponseHeaders(503, -1)
                        return@use
                    }
                }
                val connection = URL(base + path).openConnection() as HttpURLConnection
                try {
                    connection.requestMethod = method
                    exchange.requestHeaders.forEach { (key, values) ->
                        if (key.equals("Authorization", true) || key.equals("Content-Type", true)) {
                            connection.setRequestProperty(key, values.single())
                        }
                    }
                    val request = exchange.requestBody.readBytes()
                    if (request.isNotEmpty()) {
                        connection.doOutput = true
                        connection.outputStream.use { it.write(request) }
                    }
                    val status = connection.responseCode
                    connection.headerFields.filterKeys { it?.startsWith("X-Blob-", ignoreCase = true) == true }
                        .forEach { (key, values) -> exchange.responseHeaders.put(key, values) }
                    val stream = if (status >= 400) connection.errorStream else connection.inputStream
                    val body = stream?.use { it.readBytes() } ?: ByteArray(0)
                    exchange.sendResponseHeaders(status, if (method == "HEAD" || body.isEmpty()) -1 else body.size.toLong())
                    if (method != "HEAD" && body.isNotEmpty()) exchange.responseBody.write(body)
                } finally {
                    connection.disconnect()
                }
            }
        }
        proxy.start()
        try {
            val direct = HttpSyncApi(checkNotNull(base))
            direct.login(user, password)
            val second = HttpSyncApi(base)
            second.login(secondUser, password)
            val home = temporary.newFolder()
            val context = DesktopAppContext(home)
            val library = LibraryRepository(context)
            val sync = DesktopSyncController(context, library, VocabularyRepository(context), home, this)
            val target = SyncSettings(true, "http://127.0.0.1:${proxy.address.port}", user)
            val epub = File(temporary.root, "cross-platform.epub").also { createEpub(it, padding = true) }

            suspend fun waitFor(predicate: () -> Boolean) = withTimeout(20_000) {
                while (!predicate()) delay(20)
            }

            sync.update(target)
            val anonymous = library.registerImportedBook(importDesktopBook(library.booksDir, epub))
            assertFalse(sync.canUpload)
            sync.uploadSource(anonymous)
            assertTrue(offsets.isEmpty())
            sync.login(password, target)
            waitFor { !sync.busy }
            assertTrue(sync.status, sync.canUpload)
            assertFalse(sync.autoUpload)

            val book = library.registerImportedBook(importDesktopBook(library.booksDir, epub))
            val source = checkNotNull(BookSourceFile.locate(book))
            direct.deleteBlob(book.id)
            second.deleteBlob(book.id)
            library.saveProgress(book, 1, 2, 0.67f, 0, 7)
            sync.syncNow()
            waitFor { !sync.busy }
            assertTrue(direct.fullState().records.any { it.id == book.id })
            sync.uploadSource(book, automatic = true)
            assertTrue(offsets.isEmpty())

            sync.update(target.copy(enabled = false))
            sync.uploadSource(book)
            assertTrue(offsets.isEmpty())
            sync.update(target)

            sync.uploadSource(book)
            waitFor { sync.uploadingBook == null }
            assertEquals(listOf(0L, firstChunk), offsets.toList())
            assertEquals(firstChunk, direct.blobStatus(book.id).uploaded)
            assertFalse(direct.blobStatus(book.id).complete)
            assertEquals(1, library.loadBooks().single().chapterIndex)
            sync.uploadSource(book)
            waitFor { sync.uploadingBook == null }
            assertEquals(listOf(0L, firstChunk, firstChunk, 2 * firstChunk), offsets.toList())
            val uploaded = direct.listBlobs().single { it.bookId == book.id }
            assertEquals(epub.length(), uploaded.size)
            assertEquals(ImportSupport.sha256(epub), uploaded.sha256)

            sync.uploadSource(book)
            waitFor { sync.uploadingBook == null }
            assertEquals(4, offsets.size)
            sync.changeAutoUpload(true)
            sync.login(password, target.copy(username = secondUser))
            waitFor { !sync.busy }
            assertTrue(sync.canUpload)
            assertFalse(sync.autoUpload)
            sync.uploadSource(book)
            assertEquals(4, offsets.size)
            assertEquals(0L, second.blobStatus(book.id).uploaded)

            sync.login(password, target)
            waitFor { !sync.busy }
            assertTrue(sync.autoUpload)
            val autoEpub = File(temporary.root, "automatic.epub").also { createEpub(it, padding = true, seed = 2) }
            val automatic = library.registerImportedBook(importDesktopBook(library.booksDir, autoEpub))
            direct.deleteBlob(automatic.id)
            sync.uploadSource(automatic, automatic = true)
            waitFor { sync.uploadingBook == null }
            assertTrue(direct.blobStatus(automatic.id).complete)
            sync.logout()
            waitFor { !sync.busy }
            assertFalse(sync.canUpload)
            val transferred = offsets.size
            sync.uploadSource(book)
            assertEquals(transferred, offsets.size)
            println("DESKTOP_BLOB_PROOF ${book.id} ${source.length()} ${uploaded.sha256}")
        } finally {
            proxy.stop(0)
        }
    }

    private fun createEpub(epub: File, padding: Boolean = false, seed: Int = 1) {
        ZipOutputStream(epub.outputStream()).use { zip ->
            fun entry(name: String, text: String, stored: Boolean = false) {
                val bytes = text.toByteArray(Charsets.UTF_8)
                val item = ZipEntry(name)
                if (stored) {
                    item.method = ZipEntry.STORED
                    item.size = bytes.size.toLong()
                    item.crc = CRC32().apply { update(bytes) }.value
                }
                zip.putNextEntry(item)
                zip.write(bytes)
                zip.closeEntry()
            }
            entry("mimetype", "application/epub+zip", stored = true)
            entry("META-INF/container.xml", """
                <container xmlns="urn:oasis:names:tc:opendocument:xmlns:container" version="1.0">
                  <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
                </container>
            """.trimIndent())
            entry("OEBPS/content.opf", """
                <package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id">
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:identifier id="id">desktop-runtime-fixture</dc:identifier>
                    <dc:title>Lantern Library</dc:title><dc:creator>Local Test</dc:creator>
                  </metadata>
                  <manifest><item id="one" href="one.xhtml" media-type="application/xhtml+xml"/>
                    <item id="two" href="two.xhtml" media-type="application/xhtml+xml"/></manifest>
                  <spine><itemref idref="one"/><itemref idref="two"/></spine>
                </package>
            """.trimIndent())
            entry("OEBPS/one.xhtml", "<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>First</title></head><body><h1>First</h1><p>Lantern Library begins here.</p></body></html>")
            entry("OEBPS/two.xhtml", "<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>Second</title></head><body><h1>Second</h1><p>The final shelf remains readable.</p></body></html>")
            if (padding) {
                zip.putNextEntry(ZipEntry("OEBPS/fixture-data.bin"))
                zip.write(Random(seed).nextBytes(2 * SyncBlobApi.DEFAULT_CHUNK + 256))
                zip.closeEntry()
            }
        }
    }
}
