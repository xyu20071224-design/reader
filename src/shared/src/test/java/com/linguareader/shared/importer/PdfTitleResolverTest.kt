package com.linguareader.shared.importer

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PdfTitleResolverTest {
    @Test
    fun fallsBackToImportNameWhenMetadataLooksLikeFileOrIdentifier() {
        assertEquals("kenny 2006", PdfTitleResolver.resolve("0198752776.pdf", "kenny 2006"))
        assertEquals("kenny 2006", PdfTitleResolver.resolve("  0198752776.pdf  ", "  kenny 2006  "))
        assertEquals("kenny 2006", PdfTitleResolver.resolve("Notes.DOCX", "kenny 2006"))
        assertEquals("kenny 2006", PdfTitleResolver.resolve("reading.txt", "kenny 2006"))
        assertEquals("kenny 2006", PdfTitleResolver.resolve("book.epub", "kenny 2006"))
        assertEquals("kenny 2006", PdfTitleResolver.resolve("0198752776", "kenny 2006"))
        assertEquals("kenny 2006", PdfTitleResolver.resolve("978-0-19-875277-6", "kenny 2006"))
        assertEquals("kenny 2006", PdfTitleResolver.resolve("9780198752776", "kenny 2006"))
        assertEquals("kenny 2006", PdfTitleResolver.resolve("0-8044-2957-X", "kenny 2006"))
    }

    @Test
    fun fallsBackWhenMetadataTitleIsBlank() {
        assertEquals("kenny 2006", PdfTitleResolver.resolve(null, "kenny 2006"))
        assertEquals("kenny 2006", PdfTitleResolver.resolve("", " kenny 2006 "))
        assertEquals("kenny 2006", PdfTitleResolver.resolve("   \t\n", "kenny 2006"))
    }

    @Test
    fun keepsNormalMetadataTitles() {
        assertEquals("Sample PDF", PdfTitleResolver.resolve("Sample PDF", "kenny 2006"))
        assertEquals("1984", PdfTitleResolver.resolve("1984", "kenny 2006"))
        assertEquals("2001: A Space Odyssey", PdfTitleResolver.resolve("2001: A Space Odyssey", "fallback"))
        assertEquals("The 7 Habits of Highly Effective People", PdfTitleResolver.resolve("The 7 Habits of Highly Effective People", "fallback"))
        assertEquals("Catch-22", PdfTitleResolver.resolve("Catch-22", "fallback"))
        assertEquals("Normal Title 123", PdfTitleResolver.resolve("  Normal Title 123  ", "fallback"))
        assertEquals("The Rise of Modern Philosophy", PdfTitleResolver.resolve("The Rise of Modern Philosophy", "fallback"))
    }

    @Test
    fun usesMetadataThenUnnamedWhenFallbackIsAlsoBlank() {
        assertEquals("0198752776.pdf", PdfTitleResolver.resolve("0198752776.pdf", "   "))
        assertEquals("未命名图书", PdfTitleResolver.resolve("", ""))
        assertEquals("未命名图书", PdfTitleResolver.resolve(null, null))
        assertEquals("未命名图书", PdfTitleResolver.resolve("   ", "   "))
    }

    @Test
    fun autoIdentifierDetectionMatchesOnlySuspiciousShapes() {
        assertTrue(PdfTitleResolver.looksLikeAutoIdentifier("0198752776.pdf"))
        assertTrue(PdfTitleResolver.looksLikeAutoIdentifier("0198752776"))
        assertTrue(PdfTitleResolver.looksLikeAutoIdentifier("01234567"))
        assertFalse(PdfTitleResolver.looksLikeAutoIdentifier("1984"))
        assertFalse(PdfTitleResolver.looksLikeAutoIdentifier("Sample PDF"))
        assertFalse(PdfTitleResolver.looksLikeAutoIdentifier("2001: A Space Odyssey"))
        assertFalse(PdfTitleResolver.looksLikeAutoIdentifier("Catch-22"))
    }
}
