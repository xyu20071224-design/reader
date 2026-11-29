package com.linguareader.desktop

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DesktopReaderDocumentTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun normalizedChromiumFileUrlMatchesJavaFileUriWithChineseAndSpaces() {
        val file = File(tmp.root, "中文 章节.xhtml")
        val javaUrl = file.toURI().toString()
        val chromiumUrl = file.toPath().toUri().toASCIIString()
        assertTrue(sameReaderDocumentUrl(javaUrl, chromiumUrl))
    }

    @Test fun chapterFragmentMatchesButAnotherFileAndNetworkUrlDoNot() {
        val file = File(tmp.root, "chapter.xhtml").toURI().toString()
        assertTrue(sameReaderDocumentUrl(file, file + "#paragraph-2"))
        assertFalse(sameReaderDocumentUrl(file, File(tmp.root, "other.xhtml").toURI().toString()))
        assertFalse(sameReaderDocumentUrl(file, "https://example.invalid/chapter.xhtml"))
    }

    @Test fun malformedAndEmptyUrlsAreRejected() {
        assertFalse(sameReaderDocumentUrl("", ""))
        assertFalse(sameReaderDocumentUrl("file:/valid", "file:/bad path"))
    }
}
