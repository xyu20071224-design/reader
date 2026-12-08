package com.linguareader.shared.importer

import com.linguareader.shared.sync.BookFormatDetector
import org.jsoup.Jsoup
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertTrue

class DocxImporterTest {
    @get:Rule val tmp = TemporaryFolder()
    private val books get() = File(tmp.root, "books")
    private val ns = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    private val manifest = """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>"""

    private fun sample(body: String, extras: Map<String, String> = emptyMap()): File {
        val source = tmp.newFile()
        ZipOutputStream(source.outputStream()).use { zip ->
            val document = """<w:document xmlns:w="$ns" xmlns:a="a" xmlns:r="r"><w:body>$body</w:body></w:document>"""
            for ((path, text) in mapOf("[Content_Types].xml" to manifest, "word/document.xml" to document) + extras) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
        }
        return source
    }

    private fun p(text: String) = "<w:p><w:r><w:t>$text</w:t></w:r></w:p>"

    @Test fun importsBookMetadataHeadingsTablesAndEmbeddedImages() {
        val left = p("左")
        val right = p("右")
        val source = sample("""
            <w:p><w:pPr><w:pStyle w:val="MyHeading"/></w:pPr><w:r><w:t>第一章</w:t></w:r></w:p>
            <w:p><w:r><w:t xml:space="preserve">Hello </w:t></w:r><w:r><w:rPr><w:b/><w:i/></w:rPr><w:t>&amp; Word</w:t></w:r></w:p>
            <w:tbl><w:tr><w:tc>$left</w:tc><w:tc>$right</w:tc></w:tr></w:tbl>
            <w:p><w:pPr><w:outlineLvl w:val="0"/></w:pPr><w:r><w:t>第二章</w:t></w:r></w:p>
            <w:sdt><w:sdtContent><w:p><w:r><w:t>可读正文</w:t></w:r></w:p></w:sdtContent></w:sdt>
            <w:p><w:r><w:drawing><a:blip r:embed="rPic"/></w:drawing></w:r></w:p>
            <w:del><w:r><w:delText>已删除</w:delText></w:r></w:del>
        """, mapOf(
            "docProps/core.xml" to """<cp:coreProperties xmlns:cp="c" xmlns:dc="d"><dc:title>样书</dc:title><dc:creator>作者</dc:creator></cp:coreProperties>""",
            "word/_rels/document.xml.rels" to """<Relationships><Relationship Id="style" Type="test/styles" Target="styles.xml"/><Relationship Id="rPic" Type="test/image" Target="media/illustration.png"/></Relationships>""",
            "word/styles.xml" to """<w:styles xmlns:w="$ns"><w:style w:styleId="MyHeading"><w:pPr><w:outlineLvl w:val="0"/></w:pPr></w:style></w:styles>""",
            "word/media/illustration.png" to "fixture image bytes"
        ))
        assertEquals(BookFormatDetector.DOCX, BookFormatDetector.detect(source))
        val book = BookImporter(books).import(source, "Document.DOCX")
        assertEquals("docx", book.sourceFormat)
        assertEquals("样书", book.title)
        assertEquals("作者", book.author)
        assertEquals(listOf("第一章", "第二章"), book.chapters.map { it.title })
        val pages = book.chapters.map { File(book.extractedDir, it.relativePath) }
        val first = Jsoup.parse(pages[0], "UTF-8")
        assertEquals("Hello & Word", first.selectFirst("p")?.text())
        assertEquals("& Word", first.selectFirst("em strong")?.text())
        assertEquals(listOf("左", "右"), first.select("td").map { it.text() })
        val second = Jsoup.parse(pages[1], "UTF-8")
        assertEquals("第二章 可读正文", second.body().text())
        val image = second.selectFirst("img")!!.attr("src")
        assertEquals("fixture image bytes", File(pages[1].parentFile, image).readText())
    }

    @Test fun preservesExistingImportAndReadsLongUnstyledDocuments() {
        val text = "word ".repeat(2200)
        val source = sample((1..22).joinToString("") { p("$it $text") })
        val importer = BookImporter(books)
        val book = importer.import(source, "Plain.DOCX")
        assertEquals("Plain", book.title)
        assertTrue(book.chapters.size > 1)
        val metadata = File(book.extractedDir, "metadata.json").apply { writeText("previous") }
        assertEquals(book.chapters, importer.import(source, "Plain.DOCX").chapters)
        assertEquals("previous", metadata.readText())
        val paragraphs = book.chapters.flatMap { Jsoup.parse(File(book.extractedDir, it.relativePath), "UTF-8").select("p").map { p -> p.text() } }
        assertEquals((1..22).map { "$it $text".trim() }, paragraphs)
    }

    @Test fun rejectsEmptyAndUnrelatedPackagesWithoutPublishingABook() {
        assertFails { BookImporter(books).import(sample(p("")), "Empty.docx") }
        val other = sample(p("text"), mapOf("[Content_Types].xml" to "<Types/>"))
        assertEquals(BookFormatDetector.UNKNOWN, BookFormatDetector.detect(other))
        assertFails { BookImporter(books).import(other, "Other.docx") }
        assertTrue(books.listFiles().isNullOrEmpty())
    }
}
