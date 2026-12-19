package com.linguareader.app.reader

import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.linguareader.app.R
import com.linguareader.shared.data.ReaderPreferences
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-mdpi")
class ReaderXmlErrorGuardTest {
    @get:Rule val compose = createComposeRule()
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun detectsChromiumXmlErrorPageText() {
        val errorPage = "This page contains the following errors:\n" +
            "error on line 1 at column 42: PCDATA invalid Char value 1\n" +
            "Below is a rendering of the page up to the first error."
        assertTrue(ReaderXmlErrorGuard.looksLikeErrorPage(errorPage))
        assertTrue(
            ReaderXmlErrorGuard.looksLikeErrorPage(
                "This page contains the following errors:\nerror on line 3 at column 7: not well-formed (invalid token)"
            )
        )
        assertTrue(
            ReaderXmlErrorGuard.looksLikeErrorPage(
                text = "",
                hasParserErrorElement = true
            )
        )
    }

    @Test
    fun normalChapterContentIsNotMistakenForXmlErrorPage() {
        val chapter = "Chapter One\nIt was a bright cold day in April, and the clocks were striking thirteen.\n" +
            "The prose discusses errors, parsing and even XML now and then, without being an error page."
        assertFalse(ReaderXmlErrorGuard.looksLikeErrorPage(chapter))
        assertFalse(ReaderXmlErrorGuard.looksLikeErrorPage(""))
        assertFalse(ReaderXmlErrorGuard.looksLikeErrorPage("   "))
        // 只有半句错误页标记不算。
        assertFalse(ReaderXmlErrorGuard.looksLikeErrorPage("This page contains the following errors:"))
        // 超长正文即使偶然包含错误页句子也不误判（错误页本身很短）。
        val longChapter = "This page contains the following errors: " +
            "Below is a rendering of the page up to the first error. " +
            "ordinary text ".repeat(400)
        assertFalse(ReaderXmlErrorGuard.looksLikeErrorPage(longChapter))
    }

    @Test
    fun parsesEvaluateJavascriptBooleanResultsConservatively() {
        assertTrue(ReaderXmlErrorGuard.parseDetectionResult("true"))
        assertTrue(ReaderXmlErrorGuard.parseDetectionResult("\"true\""))
        assertTrue(ReaderXmlErrorGuard.parseDetectionResult(" TRUE "))
        assertFalse(ReaderXmlErrorGuard.parseDetectionResult("false"))
        assertFalse(ReaderXmlErrorGuard.parseDetectionResult("\"false\""))
        assertFalse(ReaderXmlErrorGuard.parseDetectionResult(""))
        assertFalse(ReaderXmlErrorGuard.parseDetectionResult(null))
    }

    @Test
    fun detectionScriptUsesParserErrorAndTextMarkers() {
        val script = ReaderXmlErrorGuard.detectionScript
        assertTrue(script.contains("parsererror"))
        assertTrue(script.contains(ReaderXmlErrorGuard.INTRO_MARKER))
        assertTrue(script.contains(ReaderXmlErrorGuard.OUTRO_MARKER))
        assertTrue(script.contains(ReaderXmlErrorGuard.ERROR_LINE_MARKER))
        ReaderXmlErrorGuard.DETAIL_MARKERS.forEach { marker ->
            assertTrue("检测脚本应包含错误细节标记 $marker", script.contains(marker))
        }
    }

    @Test
    fun errorOverlayShowsFriendlyTitleAndRecoveryHint() {
        compose.setContent {
            MaterialTheme {
                ReaderXmlErrorOverlay(
                    preferences = ReaderPreferences(),
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
        compose.onNodeWithText(context.getString(R.string.reader_chapter_parse_error_title))
            .assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.reader_chapter_parse_error_message))
            .assertIsDisplayed()
    }
}
