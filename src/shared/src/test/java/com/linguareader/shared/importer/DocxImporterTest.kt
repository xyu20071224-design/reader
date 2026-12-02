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

    @Test fun retainsListLabelsSpansAndNativeChartData() {
        fun numbered(label: String, level: Int) = """<w:p><w:pPr><w:numPr><w:ilvl w:val="$level"/><w:numId w:val="3"/></w:numPr></w:pPr><w:r><w:t>$label</w:t></w:r></w:p>"""
        val chart = """<c:chartSpace xmlns:c="c" xmlns:a="a"><c:chart><c:title><a:t>Sales</a:t></c:title><c:plotArea><c:barChart><c:ser><c:tx><c:v>Books</c:v></c:tx><c:cat><c:strRef><c:strCache><c:pt idx="1"><c:v>Feb</c:v></c:pt><c:pt idx="0"><c:v>Jan</c:v></c:pt></c:strCache></c:strRef></c:cat><c:val><c:numRef><c:numCache><c:pt idx="0"><c:v>13</c:v></c:pt><c:pt idx="1"><c:v>21</c:v></c:pt></c:numCache></c:numRef></c:val></c:ser></c:barChart></c:plotArea></c:chart></c:chartSpace>"""
        val numbering = """<w:numbering xmlns:w="$ns"><w:abstractNum w:abstractNumId="7"><w:lvl w:ilvl="0"><w:start w:val="1"/><w:numFmt w:val="decimal"/><w:lvlText w:val="%1."/></w:lvl><w:lvl w:ilvl="1"><w:start w:val="1"/><w:numFmt w:val="lowerLetter"/><w:lvlText w:val="%1.%2)"/></w:lvl></w:abstractNum><w:num w:numId="3"><w:abstractNumId w:val="7"/><w:lvlOverride w:ilvl="0"><w:startOverride w:val="3"/></w:lvlOverride></w:num></w:numbering>"""
        val rels = """<Relationships><Relationship Id="num" Type="test/numbering" Target="numbering.xml"/><Relationship Id="chart" Type="test/chart" Target="charts/chart1.xml"/><Relationship Id="image" Type="test/image" Target="media/chart.png"/><Relationship Id="imageAgain" Type="test/image" Target="media/chart.png"/></Relationships>"""
        fun image(ref: String) = """<w:p><w:r><w:drawing><a:blip r:embed="$ref"/></w:drawing></w:r></w:p>"""
        val region = p("Region")
        val sales = p("Sales")
        val value = p("4")
        val body = listOf(numbered("Begin", 0), numbered("Mix", 1), numbered("End", 0), numbered("Repeat", 1),
            """<w:tbl><w:tr><w:trPr><w:tblHeader/></w:trPr><w:tc><w:tcPr><w:gridSpan w:val="2"/><w:vMerge w:val="restart"/></w:tcPr>$region</w:tc><w:tc>$sales</w:tc></w:tr><w:tr><w:tc><w:tcPr><w:gridSpan w:val="2"/><w:vMerge/></w:tcPr></w:tc><w:tc>$value</w:tc></w:tr></w:tbl>""",
            """<w:p><w:r><w:drawing><c:chart xmlns:c="c" r:id="chart"/></w:drawing></w:r></w:p>""",
            image("image"), image("imageAgain"), image("image")).joinToString("")
        val source = sample(body, mapOf("word/_rels/document.xml.rels" to rels, "word/numbering.xml" to numbering,
            "word/charts/chart1.xml" to chart, "word/media/chart.png" to "original picture bytes"))
        val book = BookImporter(books).import(source, "Course.docx")
        val page = File(book.extractedDir, book.chapters.single().relativePath)
        val doc = Jsoup.parse(page, "UTF-8")
        assertEquals(listOf("3. Begin", "3.a) Mix", "4. End", "4.a) Repeat"), doc.select("body > p").take(4).map { it.text() })
        assertEquals("Region", doc.selectFirst("th[colspan=2][rowspan=2]")?.text())
        assertEquals(listOf("Jan 13", "Feb 21"), doc.select("figure tr").map { it.text() })
        assertEquals("Sales", doc.selectFirst("figcaption")?.text())
        assertEquals("Books", doc.selectFirst("caption")?.text())
        val references = doc.select("img").map { it.attr("src") }
        assertEquals(3, references.size)
        assertEquals(1, references.distinct().size)
        assertEquals("original picture bytes", File(page.parentFile, references.first()).readText())
    }

    @Test fun nativeChartUsesTheEmbeddedAlternatePreviewAndAuthorDescription() {
        val drawing = """<w:p><w:r><mc:AlternateContent xmlns:mc="mc" xmlns:c="c" xmlns:wp="wp" xmlns:v="v">
            <mc:Choice Requires="c"><w:drawing><wp:inline><wp:docPr descr="Books by year"/>
            <c:chart r:id="plot"/></wp:inline></w:drawing></mc:Choice>
            <mc:Fallback><w:pict><v:shape><v:imagedata r:id="preview"/></v:shape></w:pict></mc:Fallback>
            </mc:AlternateContent></w:r></w:p>"""
        val rels = """<Relationships><Relationship Id="plot" Type="test/chart" Target="charts/chart1.xml"/>
            <Relationship Id="preview" Type="test/image" Target="media/preview.png"/></Relationships>"""
        val chart = """<c:chartSpace xmlns:c="c"><c:chart><c:plotArea><c:lineChart><c:ser><c:val>
            <c:numLit><c:pt idx="0"><c:v>8</c:v></c:pt></c:numLit></c:val></c:ser></c:lineChart>
            </c:plotArea></c:chart></c:chartSpace>"""
        val source = sample(drawing, mapOf("word/_rels/document.xml.rels" to rels, "word/charts/chart1.xml" to chart,
            "word/media/preview.png" to "preview bytes"))
        val book = BookImporter(books).import(source, "Chart.docx")
        val page = File(book.extractedDir, book.chapters.single().relativePath)
        val figure = requireNotNull(Jsoup.parse(page, "UTF-8").selectFirst("figure"))
        assertEquals("Books by year", figure.selectFirst("figcaption")?.text())
        assertEquals("8", figure.selectFirst("td")?.text())
        assertTrue(figure.select("svg").isEmpty())
        val image = requireNotNull(figure.selectFirst("img"))
        assertEquals("preview bytes", File(page.parentFile, image.attr("src")).readText())
    }

    @Test fun rejectsEmptyAndUnrelatedPackagesWithoutPublishingABook() {
        assertFails { BookImporter(books).import(sample(p("")), "Empty.docx") }
        val other = sample(p("text"), mapOf("[Content_Types].xml" to "<Types/>"))
        assertEquals(BookFormatDetector.UNKNOWN, BookFormatDetector.detect(other))
        assertFails { BookImporter(books).import(other, "Other.docx") }
        assertTrue(books.listFiles().isNullOrEmpty())
    }
}
