package com.linguareader.shared.importer

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DocxMathTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun read(body: String): Document {
        val source = tmp.newFile()
        ZipOutputStream(source.outputStream()).use { zip ->
            fun entry(path: String, value: String) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(value.toByteArray())
                zip.closeEntry()
            }
            entry("[Content_Types].xml", """<Types><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>""")
            entry("word/document.xml", """<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" xmlns:m="http://schemas.openxmlformats.org/officeDocument/2006/math"><w:body>$body</w:body></w:document>""")
        }
        val book = DocxImporter(tmp.newFolder()).import(source, "Logic")
        return Jsoup.parse(File(book.extractedDir, book.chapters.single().relativePath), "UTF-8")
    }

    @Test fun symbolOnlyParagraphSurvivesAndDifferentRelationsStayDistinct() {
        val codes = "6A 24 AE D8 22 CE 69 79 D9 46 DA BD CF CD AB AC DB 71 DE 2D 50 B9 C6 C7 B3 6C 3E"
        val symbols = codes.split(' ').joinToString("") { """<w:sym w:font="Symbol" w:char="F0$it"/>""" }
        val doc = read("""
            <w:p><w:r>$symbols<w:sym w:font="Wingdings" w:char="F04A"/></w:r></w:p>
            <w:p><w:r><w:sym w:font="Symbol" w:char="00d8"/><w:t>P(a)</w:t></w:r></w:p>
            <w:p><w:r><w:t>P(a)</w:t></w:r></w:p>
        """)
        assertTrue(doc.body().hasClass("lr-docx-v2"))
        assertEquals(listOf("ϕ∃→¬∀∈ιψ∧Φ∨⏐∉⊆↔←⇔θ⇒−Π≠∅∩≥λ>☺", "¬P(a)", "P(a)"),
            doc.select("body > p").map { it.text() })
    }

    @Test fun symbolFaceTextAndUnknownSymbolsAreEscapedWithoutChangingOrdinaryRuns() {
        val doc = read("""
            <w:p><w:r><w:rPr><w:rFonts w:ascii="SymbolPS" w:hAnsi="SymbolPS"/></w:rPr>
            <w:t>二阶句子&#xf022;&#xf024;&#xf0d9;&#xf020;&#xf028;&#xf02d;</w:t></w:r>
            <w:r><w:rPr><w:rFonts w:ascii="Symbol"/></w:rPr><w:t>abg</w:t></w:r>
            <w:r><w:t>abc&#xf022;</w:t><w:sym w:font="Cambria Math" w:char="2200"/>
            <w:sym w:font="Unknown" w:char="F0D8"/><w:sym w:font="Symbol" w:char="F03C"/><w:t>script&gt;</w:t></w:r></w:p>
        """)
        assertEquals("二阶句子∀∃∧ (−αβγabc\uF022∀[U+F0D8]<script>", doc.body().text())
        assertTrue(doc.select("script").isEmpty())
    }

    @Test fun wordEquationsKeepArgumentsGroupingAndOperators() {
        val x = "<m:d><m:dPr><m:ctrlPr/></m:dPr><m:e><m:r><m:t>x</m:t></m:r></m:e></m:d>"
        val doc = read("""
            <w:p><m:oMath><m:r><m:t>∀x(S</m:t></m:r>$x<m:r><m:t>→¬P</m:t></m:r>$x<m:r><m:t>)</m:t></m:r></m:oMath></w:p>
            <w:p><m:oMathPara><m:oMath><m:d><m:dPr><m:begChr m:val="["/><m:endChr m:val="]"/><m:sepChr m:val=","/></m:dPr>
            <m:e><m:f><m:num><m:r><m:t>1+x</m:t></m:r></m:num><m:den><m:r><m:t>y</m:t></m:r></m:den></m:f></m:e>
            <m:e><m:rad><m:deg/><m:e><m:r><m:t>x</m:t></m:r></m:e></m:rad></m:e></m:d></m:oMath></m:oMathPara></w:p>
            <w:p><m:oMath><m:d><m:dPr><m:begChr m:val="&lt;"/><m:endChr m:val=""/></m:dPr><m:e><m:r><m:t>script&gt;</m:t></m:r></m:e></m:d></m:oMath></w:p>
        """)
        assertEquals(listOf("∀x(S(x)→¬P(x))", "[(1+x)/(y),√(x)]", "<script>"),
            doc.select("body > p").map { it.text() })
        assertTrue(doc.select("script").isEmpty())
        assertEquals(1, doc.select(".lr-docx-display").size)
    }

    @Test fun scriptsAreRenderedAndFlattenedForTextConsumersOnlyInVersionedBooks() {
        val doc = read("""
            <w:p><w:r><w:t>X</w:t></w:r><w:r><w:rPr><w:i/><w:vertAlign w:val="subscript"/></w:rPr><w:t>12</w:t></w:r>
            <w:r><w:rPr><w:vertAlign w:val="superscript"/></w:rPr><w:t>3</w:t></w:r>
            <m:oMath><m:sSubSup><m:e><m:r><m:t>Y</m:t></m:r></m:e>
            <m:sub><m:r><m:t>βz</m:t></m:r></m:sub><m:sup><m:r><m:t>2</m:t></m:r></m:sup></m:sSubSup></m:oMath></w:p>
        """)
        // Android 35 serif has no subscript digit glyphs. Use baseline digits in
        // semantic script elements for the browser, not private or specialty fonts.
        assertEquals("12", doc.select("em sub").text())
        assertEquals(listOf("12", "βz"), doc.select("sub").eachText())
        assertEquals(listOf("3", "2"), doc.select("sup").eachText())
        flattenDocxScripts(doc)
        assertEquals("X₁₂³Y_(βz)²", doc.body().text())
        assertTrue(doc.select("sub,sup").isEmpty())
        val other = Jsoup.parse("<p>X<sub>12</sub></p>")
        flattenDocxScripts(other)
        assertFalse(other.select("sub").isEmpty())
    }

    @Test fun standaloneMathKeepsNestedDelimitersOperatorsLimitsAndMatrixOrder() {
        fun term(value: String) = "<m:r><m:t>$value</m:t></m:r>"
        val doc = read("""
            <m:oMathPara><m:oMath>
                <m:nary><m:naryPr><m:chr m:val="∑"/></m:naryPr>
                <m:sub>${term("i=1")}</m:sub><m:sup>${term("n")}</m:sup>
                <m:e><m:d><m:e><m:rad><m:deg>${term("3")}</m:deg>
                <m:e><m:sSub><m:e>${term("x")}</m:e><m:sub>${term("i")}</m:sub></m:sSub></m:e>
                </m:rad></m:e></m:d></m:e></m:nary>
            </m:oMath></m:oMathPara>
            <w:p><m:oMath><m:m>
                <m:mr><m:e>${term("1")}</m:e><m:e>${term("0")}</m:e></m:mr>
                <m:mr><m:e>${term("0")}</m:e><m:e>${term("1")}</m:e></m:mr>
            </m:m></m:oMath></w:p>
        """)
        assertEquals(listOf("i=1", "i"), doc.select("sub").eachText())
        flattenDocxScripts(doc)
        assertEquals(listOf("∑ᵢ₌₁ⁿ(³√(xᵢ))", "[1, 0; 0, 1]"), doc.select(".lr-docx-math").map { it.text() })
    }

    @Test fun headingAndPageBreakKeepTheirMeaning() {
        val doc = read("""
            <w:p><w:pPr><w:outlineLvl w:val="0"/></w:pPr><w:r><w:t>p</w:t>
            <w:sym w:font="Symbol" w:char="F0AE"/><w:t>q</w:t></w:r></w:p>
            <w:p><w:r><w:t>before</w:t><w:br w:type="page"/><w:t>after</w:t><w:br/></w:r></w:p>
        """)
        assertEquals("p→q", doc.title())
        assertEquals("p→q", doc.select("h1").text())
        assertEquals(1, doc.select("br.lr-docx-page-break").size)
        assertEquals(2, doc.select("br").size)
    }
}
