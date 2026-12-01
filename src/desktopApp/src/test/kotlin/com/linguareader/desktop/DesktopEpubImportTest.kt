package com.linguareader.desktop

import com.linguareader.shared.data.LibraryRepository
import com.linguareader.shared.importer.BookImporter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Exercises the desktop runtime classpath, not only the shared module's richer test classpath. */
class DesktopEpubImportTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun epubImportPersistsReadableChaptersAcrossLibraryRecreation() = runBlocking {
        val home = temporary.newFolder("isolated-home")
        val epub = File(temporary.root, "阅读 样本.epub")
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
        }
        val library = LibraryRepository(DesktopAppContext(home))
        val imported = BookImporter(library.booksDir).import(epub, epub.name)
        library.registerImportedBook(imported)

        val reopened = LibraryRepository(DesktopAppContext(home)).loadBooks().single()
        assertEquals(imported.id, reopened.id)
        assertEquals("Lantern Library", reopened.title)
        assertEquals(2, reopened.chapters.size)
        val first = File(reopened.extractedDir, reopened.chapters.first().relativePath)
        val second = File(reopened.extractedDir, reopened.chapters.last().relativePath)
        assertTrue(first.readText().contains("Lantern Library begins here."))
        assertTrue(second.readText().contains("The final shelf remains readable."))
    }
}
