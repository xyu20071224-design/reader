package com.linguareader.shared.importer

import com.linguareader.shared.app.AppContext
import com.linguareader.shared.app.PreferencesStore
import com.linguareader.shared.data.Book
import com.linguareader.shared.data.LibraryRepository
import kotlinx.coroutines.runBlocking
import org.jsoup.Jsoup
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class Fb2ImporterTest {
    @get:Rule val tmp = TemporaryFolder()
    private val sample = """<?xml version="1.0" encoding="UTF-8"?>
<FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0" xmlns:l="http://www.w3.org/1999/xlink">
  <description>
    <title-info>
      <book-title>Sample FB2</book-title>
      <author><first-name>Ada</first-name><last-name>Reader</last-name></author>
      <coverpage><image l:href="#cover.jpg"/></coverpage>
    </title-info>
  </description>
  <body>
    <section>
      <title><p>Chapter One</p></title>
      <p>Hello &amp; welcome.</p>
      <section>
        <title><p>Nested Part</p></title>
        <p>Nested body.</p>
      </section>
    </section>
    <section>
      <title><p>Chapter Two</p></title>
      <p>Second body.</p>
    </section>
  </body>
  <binary id="cover.jpg" content-type="image/jpeg">AAAA</binary>
</FictionBook>"""

    @Test
    fun declaredEncodingAndLinkedSupplementAreReadable() {
        val bookText = """<?xml version="1.0" encoding="windows-1251"?>
            <FictionBook xmlns:l="http://www.w3.org/1999/xlink"><description><title-info><book-title>Книга</book-title></title-info></description>
            <body><section><p>Word <a l:href="#n1">[1]</a></p></section></body>
            <body name="notes"><section id="n1"><p>Примечание</p></section></body></FictionBook>"""
        val source = tmp.newFile("notes.fb2")
        source.writeBytes(bookText.toByteArray(java.nio.charset.Charset.forName("windows-1251")))
        val book = Fb2Importer(tmp.newFolder()).import(source, "fallback")
        assertEquals("Книга", book.title)
        val main = File(book.extractedDir, book.chapters.first().relativePath)
        val href = Jsoup.parse(main, "UTF-8").selectFirst("a[href]")!!.attr("href")
        val supplement = File(main.parentFile, href.substringBefore('#'))
        val doc = Jsoup.parse(supplement, "UTF-8")
        assertTrue(doc.getElementById(href.substringAfter('#')) != null)
        assertTrue(doc.text().contains("Примечание"))
        assertEquals(supplement.canonicalFile, File(book.extractedDir, book.chapters.last().relativePath).canonicalFile)
    }

    @Test
    fun parsesMetadataCoverAndChapters() {
        val parsed = parseFb2(sample, "Fallback Title")

        assertEquals("Sample FB2", parsed.title)
        assertEquals("Ada Reader", parsed.author)
        assertNotNull(parsed.cover)
        assertEquals("image/jpeg", parsed.cover!!.contentType)
        assertEquals(2, parsed.chapters.size)
        assertEquals("Chapter One", parsed.chapters[0].title)
        assertTrue(parsed.chapters[0].bodyHtml.contains("Hello &amp; welcome."))
        assertTrue(parsed.chapters[0].bodyHtml.contains("<h1>Chapter One</h1>"))
        assertTrue(parsed.chapters[0].bodyHtml.contains("<h2>Nested Part</h2>"))
        assertEquals("Chapter Two", parsed.chapters[1].title)
    }

    /**
     * 第四轮审查 4-4：FB2 的 `<emphasis>`/`<strong>`/`<table>` 此前全丢（em/strong/
     * table 计数为 0），富文本塌成纯文本、表格拍成"表格单元甲表格单元乙"无分隔。
     */
    @Test
    fun keepsInlineFormattingAndTables() {
        val fb2 = """
            <FictionBook><body><section>
              <title><p>Rich</p></title>
              <p>Plain <emphasis>italic</emphasis> and <strong>bold</strong> text.</p>
              <table>
                <tr><th>Head A</th><th>Head B</th></tr>
                <tr><td>Cell A</td><td>Cell B</td></tr>
              </table>
            </section></body></FictionBook>
        """.trimIndent()

        val body = parseFb2(fb2, "x").chapters[0].bodyHtml
        assertTrue(body.contains("<em>italic</em>"), "emphasis 应转成 <em>，实际：$body")
        assertTrue(body.contains("<strong>bold</strong>"), "strong 应转成 <strong>，实际：$body")
        assertTrue(body.contains("<table>"), "表格应保留 <table>，实际：$body")
        assertTrue(body.contains("<th>Head A</th>"), "表头应保留 <th>，实际：$body")
        assertTrue(body.contains("<td>Cell A</td>"), "单元格应保留 <td>，实际：$body")
        assertTrue(body.contains("</td><td>"), "单元格之间必须有分隔，不能拍平成一串：$body")
    }

    @Test
    fun embeddedImagesSurviveRegistrationReopenAndLegacyReimport() = runBlocking {
        val root = tmp.root
        val context = object : AppContext {
            override val filesDir = root
            override fun prefs(name: String): PreferencesStore = error("No preferences needed")
        }
        val source = tmp.newFile("charts.fb2")
        val pixels = BufferedImage(80, 24, BufferedImage.TYPE_INT_RGB)
        val encoded = ByteArrayOutputStream().also { ImageIO.write(pixels, "png", it) }
        val png = Base64.getMimeEncoder().encodeToString(encoded.toByteArray())
        source.writeText("""
            <FictionBook xmlns:xlink="http://www.w3.org/1999/xlink"><body>
              <image xlink:href="#../figure"/><section>
                <p>Before <emphasis>A</emphasis> <image xlink:href="#../figure" alt="Curve &amp; points"/> after.</p>
                <table><tr><td>11</td><td>22</td></tr></table>
                <p><image href="#../figure"/></p>
                <image href="#broken"/><image href="#missing"/><image href="https://example.invalid/figure"/>
              </section><section><image xlink:href="#../figure"/></section>
            </body><binary id="../figure" content-type="Image/PNG">$png</binary>
            <binary id="broken" content-type="image/png">ignore?this!</binary></FictionBook>
        """.trimIndent())
        val library = LibraryRepository(context)
        val importer = BookImporter(library.booksDir)
        val imported = library.registerImportedBook(importer.import(source, source.name))

        fun checkPages(book: Book): File {
            val pages = book.chapters.map { File(book.extractedDir, it.relativePath) }
            assertEquals(2, pages.size)
            val first = Jsoup.parse(pages[0], "UTF-8")
            assertEquals(listOf("img", "p", "table", "p"), first.body().children().map { it.tagName() })
            val paragraph = first.selectFirst("p")!!
            assertEquals("Before A after.", paragraph.text())
            assertEquals(listOf("#text", "em", "#text", "img", "#text"), paragraph.childNodes().map { it.nodeName() })
            assertEquals("Curve & points", paragraph.selectFirst("img")!!.attr("alt"))
            assertEquals(listOf("11", "22"), first.select("td").map { it.text() })
            val images = pages.flatMap { page -> Jsoup.parse(page, "UTF-8").select("img").map { File(page.parentFile, it.attr("src")) } }
            assertEquals(4, images.size)
            val asset = images.distinct().single()
            assertEquals(pages.first().parentFile.canonicalFile, asset.canonicalFile.parentFile)
            assertEquals(80, ImageIO.read(asset).width)
            return asset
        }
        val asset = checkPages(imported)
        checkPages(LibraryRepository(context).loadBooks().single())

        // A pre-image FB2 used top-level chapters. Keep its metadata and other book files on upgrade.
        val directory = File(imported.extractedDir)
        val legacy = imported.copy(chapters = imported.chapters.map { it.copy(relativePath = it.relativePath.substringAfter('/')) })
        legacy.chapters.forEach { File(directory, it.relativePath).writeText("<p>legacy</p>") }
        val metadata = File(directory, "metadata.json")
        metadata.writeText(legacy.toJson().toString())
        library.saveProgress(legacy, 1, 2, 0.6f, 3, 4)
        library.saveListeningProgress(legacy, 1, 5)
        library.saveTranslation(legacy, "translation", "译本", 123)
        val saved = library.loadBooks().single()
        val metadataBefore = metadata.readText()
        val published = asset.parentFile
        val parked = File(directory, "parked")
        assertTrue(published.renameTo(parked))
        published.writeText("block destination")
        assertFailsWith<IllegalArgumentException> { importer.import(source, source.name) }
        assertEquals(saved, LibraryRepository(context).loadBooks().single())
        assertEquals("<p>legacy</p>", File(directory, legacy.chapters.first().relativePath).readText())
        assertTrue(published.delete())
        assertTrue(parked.renameTo(published))
        val damaged = asset.readBytes().also { it[0] = 0 }
        asset.writeBytes(damaged)
        val rebuilt = importer.import(source, source.name)
        assertEquals(metadataBefore, metadata.readText())
        val registered = library.registerImportedBook(rebuilt)
        assertTrue(registered.addedAt > saved.addedAt)
        assertEquals(saved.copy(chapters = rebuilt.chapters, coverRelativePath = rebuilt.coverRelativePath, addedAt = registered.addedAt), registered)
        assertFailsWith<java.io.IOException> { library.assertSameGeneration(saved) }
        assertEquals(registered, library.assertSameGeneration(registered))
        assertEquals("<p>legacy</p>", File(directory, legacy.chapters.first().relativePath).readText())
        checkPages(LibraryRepository(context).loadBooks().single())
        Unit
    }

    @Test
    fun missingBodyIsRejected() {
        assertFailsWith<IllegalArgumentException> {
            parseFb2("<FictionBook><description/></FictionBook>", "x")
        }
    }
}
