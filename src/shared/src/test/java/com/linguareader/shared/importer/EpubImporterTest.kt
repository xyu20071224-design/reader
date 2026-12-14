package com.linguareader.shared.importer

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * EPUB 导入的 JVM 覆盖（原先只有仪器测试）。
 *
 * 存在的理由：解压护栏 2026-09-08 抽到 `SafeZip` 后，EpubImporter 只剩一行委托；
 * 这条路径必须有一个能在 CI 上跑的测试守着，否则「抽公共代码」就成了没保险的搬家。
 */
class EpubImporterTest {

    private val container = """
        <?xml version="1.0"?>
        <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
          <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
        </container>
    """.trimIndent()

    private val opf = """
        <?xml version="1.0" encoding="UTF-8"?>
        <package xmlns="http://www.idpf.org/2007/opf" version="2.0" unique-identifier="id">
          <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
            <dc:title>The Lantern</dc:title>
            <dc:creator>Someone</dc:creator>
          </metadata>
          <manifest>
            <item id="c1" href="chapter1.xhtml" media-type="application/xhtml+xml"/>
          </manifest>
          <spine><itemref idref="c1"/></spine>
        </package>
    """.trimIndent()

    private val chapter = """
        <?xml version="1.0" encoding="UTF-8"?>
        <html xmlns="http://www.w3.org/1999/xhtml"><head><title>Chapter One</title></head>
        <body><h1>Chapter One</h1><p>Hello <b>world</b>.</p>
        <script>alert('x')</script></body></html>
    """.trimIndent()

    private fun epub(vararg extra: Pair<String, String>, packageXml: String = opf, chapterName: String = "chapter1.xhtml"): File {
        val file = File.createTempFile("book-", ".epub")
        file.deleteOnExit()
        ZipOutputStream(file.outputStream()).use { out ->
            fun put(name: String, text: String) {
                out.putNextEntry(ZipEntry(name))
                out.write(text.toByteArray())
                out.closeEntry()
            }
            put("mimetype", "application/epub+zip")
            put("META-INF/container.xml", container)
            put("OEBPS/content.opf", packageXml)
            put("OEBPS/$chapterName", chapter)
            extra.forEach { (name, text) -> put(name, text) }
        }
        return file
    }

    private val idpfFontObfuscation = "http://www.idpf.org/2008/embedding"
    private val adobeFontObfuscation = "http://ns.adobe.com/pdf/enc#RC"

    private fun encryptionXml(vararg algorithms: String?): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8"?>""")
        append("""<encryption xmlns="urn:oasis:names:tc:opendocument:xmlns:container" xmlns:enc="http://www.w3.org/2001/04/xmlenc#">""")
        algorithms.forEachIndexed { index, algorithm ->
            append("<enc:EncryptedData>")
            if (algorithm != null) append("""<enc:EncryptionMethod Algorithm="$algorithm"/>""")
            append("""<enc:CipherData><enc:CipherReference URI="OEBPS/fonts/font$index.otf"/></enc:CipherData>""")
            append("</enc:EncryptedData>")
        }
        append("</encryption>")
    }

    private fun rejectedImport(file: File): String {
        val booksDir = File.createTempFile("books-", "").let { it.delete(); it.mkdirs(); it }
        val error = assertFailsWith<IllegalArgumentException> {
            EpubImporter(booksDir).import(file)
        }
        assertTrue(booksDir.listFiles().orEmpty().isEmpty(), "失败后不应留下半成品目录")
        return error.message.orEmpty()
    }

    @Test
    fun rootLevelTitlePageIsUsedOnlyWhenTheDeclaredBareChapterIsMissing() {
        val importer = EpubImporter(kotlin.io.path.createTempDirectory().toFile())
        val rootPage = "titlepage.xhtml" to chapter
        val xml = opf.replace("chapter1.xhtml", "titlepage.xhtml")
        fun chapterPath(file: File): String {
            val book = importer.import(file)
            val actual = File(book.extractedDir, book.chapters.single().relativePath)
            assertTrue(actual.isFile)
            return actual.relativeTo(book.packageDirectory()).invariantSeparatorsPath
        }
        assertEquals("titlepage.xhtml", chapterPath(epub(rootPage, packageXml = xml)))
        assertEquals("OEBPS/chapter1.xhtml", chapterPath(epub("chapter1.xhtml" to chapter)))
        assertFailsWith<IllegalArgumentException> {
            importer.import(epub(rootPage, packageXml = opf.replace("chapter1.xhtml", "missing/titlepage.xhtml")))
        }
        assertFailsWith<IllegalArgumentException> {
            importer.import(epub(rootPage, packageXml = opf.replace("chapter1.xhtml", "../../titlepage.xhtml")))
        }
    }

    @Test
    fun keepsPlusPathsAndEveryNavigationFragment() {
        val xml = opf.replace("chapter1.xhtml", "chapter+%231.xhtml")
            .replace("</manifest>", """<item id="nav" href="nav/toc.xhtml" properties="nav" media-type="application/xhtml+xml"/></manifest>""")
        val nav = """<html><body><nav epub:type="toc"><a href="../chapter+%231.xhtml#one">First section</a><a href="../chapter+%231.xhtml#a%2Bb">Second section</a></nav></body></html>"""
        val book = EpubImporter(kotlin.io.path.createTempDirectory().toFile()).import(
            epub("OEBPS/nav/toc.xhtml" to nav, packageXml = xml, chapterName = "chapter+#1.xhtml")
        )
        val ch = book.chapters.single()
        assertEquals("chapter+#1.xhtml", File(ch.relativePath).name)
        assertEquals(listOf("First section", "Second section"), ch.sections.map { it.title })
        assertEquals(listOf("one", "a+b"), ch.sections.map { it.fragment })
        assertEquals(ch, com.linguareader.shared.data.Chapter.fromJson(ch.toJson()))
    }

    @Test
    fun rootLevelTitlePageUsesNavigationTitleAndFragment() {
        val nav = """<html><body><nav epub:type="toc"><a href="titlepage.xhtml">Title Page</a><a href="titlepage.xhtml#start">Start Reading</a></nav></body></html>"""
        val xml = opf.replace("chapter1.xhtml", "titlepage.xhtml")
            .replace("</manifest>", """<item id="nav" href="toc.xhtml" properties="nav" media-type="application/xhtml+xml"/></manifest>""")
        val book = EpubImporter(kotlin.io.path.createTempDirectory().toFile()).import(
            epub("titlepage.xhtml" to chapter, "OEBPS/toc.xhtml" to nav, packageXml = xml)
        )
        val ch = book.chapters.single()
        val chapterFile = File(book.extractedDir, ch.relativePath)
        assertTrue(chapterFile.isFile)
        assertEquals("titlepage.xhtml", chapterFile.relativeTo(book.packageDirectory()).invariantSeparatorsPath)
        assertEquals("Title Page", ch.title)
        assertEquals(listOf("Title Page", "Start Reading"), ch.sections.map { it.title })
        assertEquals(listOf("", "start"), ch.sections.map { it.fragment })
    }

    @Test
    fun encodedTraversalNavigationTargetsAreIgnored() {
        val nav = """<html><body><nav epub:type="toc"><a href="..%2F..%2Fescape.xhtml#bad">Escaped slash</a><a href="%2e%2e%2f%2e%2e%2fescape.xhtml#bad">Encoded dots</a><a href="chapter1.xhtml#good">Good Section</a><a href="chapter1.xhtml">Nav Chapter</a></nav></body></html>"""
        val xml = opf.replace(
            "</manifest>",
            """<item id="nav" href="toc.xhtml" properties="nav" media-type="application/xhtml+xml"/></manifest>"""
        )
        val book = EpubImporter(kotlin.io.path.createTempDirectory().toFile()).import(
            epub("OEBPS/toc.xhtml" to nav, packageXml = xml)
        )
        val ch = book.chapters.single()
        assertEquals("Nav Chapter", ch.title)
        assertEquals(listOf("Good Section", "Nav Chapter"), ch.sections.map { it.title })
        assertEquals(listOf("good", ""), ch.sections.map { it.fragment })
    }

    @Test
    fun rootLevelNavigationDocumentFallsBackToRoot() {
        val nav = """<html><body><nav epub:type="toc"><a href="OEBPS/chapter1.xhtml">Nav Chapter</a><a href="OEBPS/chapter1.xhtml#sec">Section One</a></nav></body></html>"""
        val xml = opf.replace(
            "</manifest>",
            """<item id="nav" href="toc.xhtml" properties="nav" media-type="application/xhtml+xml"/></manifest>"""
        )
        val book = EpubImporter(kotlin.io.path.createTempDirectory().toFile()).import(
            epub("toc.xhtml" to nav, packageXml = xml)
        )
        val ch = book.chapters.single()
        assertEquals("Nav Chapter", ch.title)
        assertEquals(listOf("Nav Chapter", "Section One"), ch.sections.map { it.title })
        assertEquals(listOf("", "sec"), ch.sections.map { it.fragment })
    }

    @Test
    fun rootLevelNcxFallsBackToRoot() {
        val ncx = """<?xml version="1.0" encoding="UTF-8"?><ncx><navMap><navPoint><navLabel><text>NCX Chapter</text></navLabel><content src="OEBPS/chapter1.xhtml"/></navPoint><navPoint><navLabel><text>NCX Section</text></navLabel><content src="OEBPS/chapter1.xhtml#n1"/></navPoint></navMap></ncx>"""
        val xml = opf
            .replace("<spine>", """<spine toc="ncx">""")
            .replace("</manifest>", """<item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/></manifest>""")
        val book = EpubImporter(kotlin.io.path.createTempDirectory().toFile()).import(
            epub("toc.ncx" to ncx, packageXml = xml)
        )
        val ch = book.chapters.single()
        assertEquals("NCX Chapter", ch.title)
        assertEquals(listOf("NCX Chapter", "NCX Section"), ch.sections.map { it.title })
        assertEquals(listOf("", "n1"), ch.sections.map { it.fragment })
    }

    @Test
    fun rejectsMissingChapterInsteadOfPublishingPartialBook() {
        val xml = opf.replace("</spine>", """<itemref idref="missing"/></spine>""")
        assertFailsWith<IllegalArgumentException> {
            EpubImporter(kotlin.io.path.createTempDirectory().toFile()).import(epub(packageXml = xml))
        }
    }

    @Test
    fun `imports chapters and strips scripts`() {
        val booksDir = File.createTempFile("books-", "").let { it.delete(); it.mkdirs(); it }
        val book = EpubImporter(booksDir).import(epub())

        assertEquals("The Lantern", book.title)
        assertEquals("Someone", book.author)
        assertEquals(1, book.chapters.size)
        assertEquals("Chapter One", book.chapters.first().title)

        val html = File(book.extractedDir, book.chapters.first().relativePath).readText()
        assertTrue("alert" !in html, "script 应被清掉：$html")
        assertTrue("Hello" in html)
    }

    @Test
    fun `path traversal inside epub is rejected`() {
        val booksDir = File.createTempFile("books-", "").let { it.delete(); it.mkdirs(); it }
        val error = assertFailsWith<IllegalArgumentException> {
            EpubImporter(booksDir).import(epub("../escape.txt" to "nope"))
        }
        assertTrue(error.message.orEmpty().contains("EPUB"), error.message.orEmpty())
        assertTrue(!File(booksDir.parentFile, "escape.txt").exists())
    }

    @Test
    fun `fixed layout rendition layout meta is rejected`() {
        val xml = opf.replace(
            "</metadata>",
            """<meta property=" RENDITION:LAYOUT "> Pre-Paginated </meta></metadata>"""
        )
        val message = rejectedImport(epub(packageXml = xml))
        assertTrue("固定排版" in message, message)
    }

    @Test
    fun `apple fixed layout meta is rejected`() {
        val xml = opf.replace(
            "</metadata>",
            """<meta name="Fixed-Layout" content=" True "/></metadata>"""
        )
        val message = rejectedImport(epub(packageXml = xml))
        assertTrue("固定排版" in message, message)
    }

    @Test
    fun `manifest item fixed layout property is rejected`() {
        val xml = opf.replace(
            """<item id="c1" href="chapter1.xhtml" media-type="application/xhtml+xml"/>""",
            """<item id="c1" href="chapter1.xhtml" media-type="application/xhtml+xml" properties="custom  rendition:layout-pre-paginated"/>"""
        )
        val message = rejectedImport(epub(packageXml = xml))
        assertTrue("固定排版" in message, message)
    }

    @Test
    fun `reflowable rendition is still imported`() {
        val xml = opf.replace(
            "</metadata>",
            """<meta property="rendition:layout">reflowable</meta><meta name="fixed-layout" content="false"/></metadata>"""
        )
        val booksDir = File.createTempFile("books-", "").let { it.delete(); it.mkdirs(); it }
        val book = EpubImporter(booksDir).import(epub(packageXml = xml))
        assertEquals("The Lantern", book.title)
        assertEquals("Chapter One", book.chapters.single().title)
    }

    @Test
    fun `drm encrypted chapter is rejected`() {
        val aes = """<?xml version="1.0" encoding="UTF-8"?>
            <encryption xmlns="urn:oasis:names:tc:opendocument:xmlns:container" xmlns:enc="http://www.w3.org/2001/04/xmlenc#">
              <enc:EncryptedData>
                <enc:EncryptionMethod Algorithm="http://www.w3.org/2001/04/xmlenc#aes256-cbc"/>
                <enc:CipherData><enc:CipherReference URI="OEBPS/chapter1.xhtml"/></enc:CipherData>
              </enc:EncryptedData>
            </encryption>""".trimIndent()
        val message = rejectedImport(epub("META-INF/encryption.xml" to aes))
        assertTrue("DRM" in message, message)
        assertTrue("受 DRM 保护" in message, message)
    }

    @Test
    fun `drm mixed with font obfuscation is rejected`() {
        val xml = encryptionXml(idpfFontObfuscation, "http://www.w3.org/2001/04/xmlenc#aes128-cbc")
        val message = rejectedImport(epub("META-INF/encryption.xml" to xml))
        assertTrue("DRM" in message, message)
    }

    @Test
    fun `font obfuscation only encryption is still imported`() {
        val booksDir = File.createTempFile("books-", "").let { it.delete(); it.mkdirs(); it }
        val book = EpubImporter(booksDir).import(
            epub("META-INF/encryption.xml" to encryptionXml(idpfFontObfuscation, adobeFontObfuscation))
        )
        assertEquals("The Lantern", book.title)
        assertEquals("Chapter One", book.chapters.single().title)
    }

    @Test
    fun `missing encryption algorithm is rejected`() {
        val xml = """<?xml version="1.0" encoding="UTF-8"?>
            <encryption xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
              <EncryptedData>
                <CipherData><CipherReference URI="OEBPS/chapter1.xhtml"/></CipherData>
              </EncryptedData>
            </encryption>""".trimIndent()
        val message = rejectedImport(epub("META-INF/encryption.xml" to xml))
        assertTrue("无法解析 EPUB 加密信息" in message, message)
    }

    @Test
    fun `malformed encryption xml is rejected`() {
        val xml = """<?xml version="1.0" encoding="UTF-8"?>
            <encryption xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
              <EncryptedData><EncryptionMethod Algorithm="http://www.idpf.org/2008/embedding"
            """.trimIndent()
        val message = rejectedImport(epub("META-INF/encryption.xml" to xml))
        assertTrue("无法解析 EPUB 加密信息" in message, message)
    }

    @Test
    fun `empty encryption xml is rejected`() {
        val xml = """<?xml version="1.0" encoding="UTF-8"?>
            <encryption xmlns="urn:oasis:names:tc:opendocument:xmlns:container"/>
            """.trimIndent()
        val message = rejectedImport(epub("META-INF/encryption.xml" to xml))
        assertTrue("无法解析 EPUB 加密信息" in message, message)
    }

    @Test
    fun `unknown encryption algorithm is rejected`() {
        val message = rejectedImport(
            epub("META-INF/encryption.xml" to encryptionXml("http://example.com/custom-encryption"))
        )
        assertTrue("DRM" in message, message)
    }
}
