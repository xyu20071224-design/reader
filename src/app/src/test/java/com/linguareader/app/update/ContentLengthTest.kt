package com.linguareader.app.update

import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.URL
import java.net.URLConnection

class ContentLengthTest {
    @Test
    fun retainsLengthsBeyondTheIntRangeWithoutUsingApi24Getter() {
        val connection = response("3221225472")

        assertEquals(3L * 1024 * 1024 * 1024, connection.compatibleContentLength())
    }

    @Test
    fun absentMalformedNegativeOrOverflowLengthRemainsUnknown() {
        listOf(null, "", "chunked", "-1", "9223372036854775808").forEach { header ->
            assertEquals("header=$header", -1L, response(header).compatibleContentLength())
        }
    }

    @Test
    fun acceptsZeroAndWhitespaceWrappedLength() {
        assertEquals(0L, response("0").compatibleContentLength())
        assertEquals(4096L, response(" 4096 ").compatibleContentLength())
    }

    private fun response(length: String?) = object : URLConnection(URL("https://example.invalid/resource")) {
        override fun connect() = Unit
        override fun getHeaderField(name: String?): String? =
            if (name.equals("Content-Length", ignoreCase = true)) length else null

        override fun getContentLength(): Int = error("Int getter would truncate large resource lengths")
        override fun getContentLengthLong(): Long = error("API 24 getter must not be used on API 23")
    }
}
