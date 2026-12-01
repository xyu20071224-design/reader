package com.linguareader.app.data

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.test.core.app.ApplicationProvider
import com.linguareader.shared.sync.BookSourceFile
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class DocxBookImportTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    private fun sample(): File {
        val source = File(context.cacheDir, "Sample.DOCX")
        val mainType = "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"
        ZipOutputStream(source.outputStream()).use { zip ->
            for ((path, xml) in mapOf(
                "[Content_Types].xml" to """<Types><Override PartName="/word/document.xml" ContentType="$mainType"/></Types>""",
                "word/document.xml" to """<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body><w:p><w:r><w:t>Reading from Word.</w:t></w:r></w:p></w:body></w:document>"""
            )) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(xml.toByteArray())
                zip.closeEntry()
            }
        }
        return source
    }

    @Test fun localImportAndCloudDownloadOpenTheSameBook() = runBlocking {
        val source = sample()
        val library = LibraryRepository(context)
        val book = library.importBook(Uri.fromFile(source))
        assertEquals("Sample", book.title)
        assertEquals("docx", book.sourceFormat)
        assertContentEquals(source.readBytes(), BookSourceFile.locate(book)!!.readBytes())
        val blob = source.copyTo(File(context.cacheDir, "blob"))
        val downloaded = library.importDownloadedFile(blob, "Sample")
        assertEquals(book.id, downloaded.id)
        val stored = library.loadBooks().single { it.id == book.id }
        assertTrue(File(stored.extractedDir, stored.chapters.single().relativePath).readText().contains("Reading from Word."))
        assertEquals("source.docx", BookSourceFile.locate(stored)!!.name)
    }

    @Test fun opensDocumentsWithOpaqueProviderUris() = runBlocking {
        val file = sample()
        val library = LibraryRepository(context)
        val authority = "test.reader.documents"
        val names = listOf("Word book", "Word book.DOCX", "Word book")
        val types = listOf(com.linguareader.shared.importer.DocxImporter.MIME, "application/octet-stream", "application/zip")
        val provider = object : ContentProvider() {
            override fun onCreate() = true
            override fun getType(uri: Uri) = types[uri.lastPathSegment!!.toInt()]
            override fun openFile(uri: Uri, mode: String) = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): MatrixCursor {
                val columns = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
                return MatrixCursor(columns).apply {
                    val row = newRow()
                    for (column in columns) row.add(if (column == OpenableColumns.SIZE) file.length() else names[uri.lastPathSegment!!.toInt()])
                }
            }
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
            override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
        }
        provider.attachInfo(context, android.content.pm.ProviderInfo().apply { this.authority = authority })
        ShadowContentResolver.registerProviderInternal(authority, provider)
        for (id in names.indices) {
            val book = library.importBook(Uri.parse("content://" + authority + "/document/" + id))
            assertEquals("Word book", book.title)
            assertEquals("docx", book.sourceFormat)
        }
    }
}
