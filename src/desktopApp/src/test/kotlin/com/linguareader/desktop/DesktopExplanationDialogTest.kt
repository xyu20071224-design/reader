package com.linguareader.desktop

import com.linguareader.shared.ai.AiProtocol
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class DesktopExplanationDialogTest {
    @Test
    fun providerIsOfflineByDefaultAndOnlyPersistsNonSensitiveFields() {
        assertFalse(DesktopExplanationProviderSettings.fromJson(null).enabled)
        val stored = JSONObject().put("enabled", true).put("baseUrl", "https://example.invalid/v1")
            .put("model", "chosen-model").put("protocol", AiProtocol.OPENAI_COMPAT)
            .put("apiKey", "must-not-be-resaved")
        val settings = DesktopExplanationProviderSettings.fromJson(stored.toString())
        settings.validate()
        assertTrue(settings.enabled)
        assertFalse(settings.toJson().has("apiKey"))
        assertFalse(settings.toJson().toString().contains("must-not-be-resaved"))
        assertEquals(settings, DesktopExplanationProviderSettings.fromJson(settings.toJson().toString()))
    }

    @Test
    fun providerRejectsSecretBearingUrlsAndUnsupportedProtocols() {
        val invalidUrls = listOf("file:///tmp/model", "https://name:secret@example.invalid/v1",
            "https://example.invalid/v1?key=secret", "https://example.invalid/v1#secret", "not-a-url")
        invalidUrls.forEach { url ->
            expectFailure { DesktopExplanationProviderSettings(baseUrl = url, model = "model").validate() }
        }
        expectFailure { DesktopExplanationProviderSettings(baseUrl = "https://example.invalid", model = "model", protocol = "unsupported").validate() }
        expectFailure { DesktopExplanationProviderSettings(baseUrl = "https://example.invalid", model = "").validate() }
        DesktopExplanationProviderSettings(baseUrl = "http://127.0.0.1:8080/v1", model = "local").validate()
    }

    @Test
    fun textImportPreservesQuotedTextAndParagraphsAndRemovesUtf8Bom() {
        val text = "第一段：学而时习之。\n\n第二段：不亦说乎？"
        assertEquals(text, DesktopExplanationImport.decode("注释.TXT", ("\uFEFF" + text).toByteArray(Charsets.UTF_8)))
        assertEquals(text, DesktopExplanationImport.decode("注释.md", text.toByteArray(Charsets.UTF_8)))
        val html = DesktopExplanationImport.decode("注释.html", "<p>第一段原文</p><p>第二段原文</p>".toByteArray(Charsets.UTF_8))
        assertEquals(listOf("第一段原文", "第二段原文"), html.lineSequence().filter(String::isNotBlank).toList())
    }

    @Test
    fun binaryAndMalformedOrOversizedTextCannotBecomeEvidence() {
        expectFailure { DesktopExplanationImport.decode("注本.pdf", "%PDF fake".toByteArray()) }
        expectFailure { DesktopExplanationImport.decode("注本.epub", byteArrayOf(0x50, 0x4b, 0, 0)) }
        expectFailure { DesktopExplanationImport.decode("注本.txt", byteArrayOf(0xc3.toByte(), 0x28)) }
        expectFailure { DesktopExplanationImport.decode("注本.txt", "原文\u0000二进制".toByteArray()) }
        expectFailure { DesktopExplanationImport.decode("注本.txt", ByteArray(DesktopExplanationImport.MAX_BYTES + 1) { 65 }) }
        expectFailure { DesktopExplanationImport.decode("注本.txt", " \n\t".toByteArray()) }
    }

    @Test
    fun explicitParagraphNumbersAreOneBasedInUiAndZeroBasedInEvidence() {
        assertEquals(emptyList<Int>(), parseExplanationParagraphs(""))
        assertEquals(listOf(0, 2, 4), parseExplanationParagraphs("1,3，5,3"))
        listOf("0", "-1", "first", "1,", "2147483648").forEach { value ->
            expectFailure { parseExplanationParagraphs(value) }
        }
    }

    private fun expectFailure(action: () -> Unit) {
        try {
            action()
            fail("Expected invalid provider, material or paragraph input to be rejected")
        } catch (_: IllegalArgumentException) {
            // Invalid material must stay out of the evidence store.
        } catch (_: java.nio.charset.CharacterCodingException) {
            // Invalid UTF-8 must not be silently replaced in a purportedly exact quotation.
        } catch (_: java.net.URISyntaxException) {
            // Invalid service URL must not be used.
        }
    }
}
