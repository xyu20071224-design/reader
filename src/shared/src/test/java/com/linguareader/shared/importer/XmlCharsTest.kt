package com.linguareader.shared.importer

import org.w3c.dom.Document
import org.xml.sax.InputSource
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class XmlCharsTest {
    private val xhtmlNs = "http://www.w3.org/1999/xhtml"

    private fun parseStrictXhtml(html: String): Document =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(InputSource(StringReader(html)))

    private fun assertValidXmlChars(text: String) {
        var index = 0
        while (index < text.length) {
            val codePoint = text.codePointAt(index)
            val valid = codePoint == 0x9 || codePoint == 0xA || codePoint == 0xD ||
                codePoint in 0x20..0xD7FF || codePoint in 0xE000..0xFFFD || codePoint in 0x10000..0x10FFFF
            assertTrue(valid, "非法 XML 码点 U+%04X 出现在位置 %d".format(codePoint, index))
            index += Character.charCount(codePoint)
        }
    }

    @Test
    fun sanitizeDropsIllegalCodePointsAndKeepsValidOnes() {
        val illegalControls = buildString {
            for (c in 0..0x1F) if (c != 0x9 && c != 0xA && c != 0xD) append(c.toChar())
        }
        // 合法代理对：emoji 🙂（U+1F642）与扩展 B 汉字（U+20000）
        val valid = "\t\n\r中文🙂\uD840\uDC00"
        val input = "A" + illegalControls + "\uFFFE\uFFFF" + "\uD800X" + "Y\uDC00" + "B" + valid + "C"

        val sanitized = sanitizeXmlChars(input)

        assertEquals("AXYB$valid" + "C", sanitized)
        assertValidXmlChars(sanitized)
        assertTrue("🙂" in sanitized)
        assertTrue("\uD840\uDC00" in sanitized)
        assertEquals("", sanitizeXmlChars(""))
        assertEquals("clean\u0009\u000A\u000D", sanitizeXmlChars("clean\u0009\u000A\u000D"))
    }

    @Test
    fun escapeHtmlSanitizesThenEscapesMarkup() {
        assertEquals(
            "A &amp; B &lt;C&gt; &quot;D&quot; &#39;E&#39;",
            escapeHtml("A & B <C> \"D\" 'E'")
        )
        assertEquals(
            "keep\ttab\nand\rreturn 🙂",
            escapeHtml("keep\ttab\nand\rreturn \u0001\u0002\u0000🙂")
        )
        assertTrue(escapeHtml("\u0000\u0001\u0008\u000B\u000C\u000E\u001F\uFFFE\uFFFF").isEmpty())
        assertEquals("X", escapeHtml("\uD800X\uDC00"))
    }

    @Test
    fun chapterXhtmlStripsIllegalCharsAndStaysStrictXml() {
        val illegal = buildString {
            for (c in 0..0x1F) if (c != 0x9 && c != 0xA && c != 0xD) append(c.toChar())
            append('\uFFFE').append('\uFFFF')
        }
        val html = chapterXhtml(
            "Title \u0001&<\uD800",
            "<h1>Head\u0001</h1>\n<p>Body ${illegal}<b>bold</b> &amp; 🙂 中文</p>\n<p>\u0002</p>"
        )

        assertValidXmlChars(html)
        val document = parseStrictXhtml(html)
        val title = document.getElementsByTagNameNS(xhtmlNs, "title").item(0).textContent
        assertEquals("Title &<", title)
        val heading = document.getElementsByTagNameNS(xhtmlNs, "h1").item(0).textContent
        assertEquals("Head", heading)
        val paragraphs = document.getElementsByTagNameNS(xhtmlNs, "p")
        assertEquals(2, paragraphs.length)
        val body = paragraphs.item(0).textContent
        assertTrue(body.startsWith("Body "))
        assertTrue(body.contains("bold"))
        assertTrue(body.contains("🙂 中文"))
        assertEquals("", paragraphs.item(1).textContent)
    }

    @Test
    fun textToXhtmlWithIllegalCharsParsesAsStrictXml() {
        val html = textToXhtml("第一章 \u0001", "正文\u0002内容 & 符号\u0000。\n\n第二段\u000B\u000C。")

        assertValidXmlChars(html)
        val document = parseStrictXhtml(html)
        val heading = document.getElementsByTagNameNS(xhtmlNs, "h1").item(0).textContent
        assertEquals("第一章", heading.trim())
        val body = document.getElementsByTagNameNS(xhtmlNs, "body").item(0).textContent
        assertTrue(body.contains("正文内容 & 符号。"))
        assertTrue(body.contains("第二段。"))
    }
}
