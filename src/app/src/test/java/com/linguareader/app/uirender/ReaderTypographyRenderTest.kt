package com.linguareader.app.uirender

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.linguareader.app.AppShapes
import com.linguareader.app.LocalLinguaPalette
import com.linguareader.app.R
import com.linguareader.app.colorSchemeFor
import com.linguareader.app.data.ReaderPreferences
import com.linguareader.app.data.ReviewPace
import com.linguareader.app.reader.ReaderSettingsBody
import com.linguareader.app.skin.LocalDesignTokens
import com.linguareader.app.skin.provideLinguaTheme
import com.linguareader.shared.ui.skin.SkinBuiltIns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Native Android content rendering; dialog chrome and device gestures remain device checks. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h800dp-xxhdpi")
class ReaderTypographyRenderTest {
    @get:Rule val compose = createComposeRule()
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private fun label(id: Int) = compose.onNodeWithText(context.getString(id))

    @Test fun nativeContentHasTwoQuietThinSliderTracks() {
        var accent = 0
        val bitmap = ComposeRenderHarness.renderDp("reader-typography-final", 360, 800) {
            provideLinguaTheme(SkinBuiltIns.light) {
                accent = LocalDesignTokens.current.colors.accent.toArgb()
                MaterialTheme(colorScheme = colorSchemeFor(LocalLinguaPalette.current), shapes = AppShapes) {
                    Column(Modifier.fillMaxSize().background(LocalDesignTokens.current.colors.paper)
                        .padding(horizontal = 24.dp, vertical = 20.dp)) {
                        Text(context.getString(R.string.ui_reader_typography_title),
                            style = LocalDesignTokens.current.typography.title)
                        ReaderSettingsBody(ReaderPreferences(fontPercent = 100, lineHeight = 1.6f),
                            ReviewPace.defaultCustom(), {}, {}, {}, onOpenBookVoices = {})
                    }
                }
            }
        }
        assertEquals(1080, bitmap.width)
        assertEquals(2400, bitmap.height)
        // A long uninterrupted accent run isolates tracks from glyphs and circular thumbs.
        // The previous Material tracks were ~42px high; the final 3dp tracks are <=9px.
        val bands = mutableListOf<Int>()
        var height = 0
        for (y in 0 until bitmap.height) {
            var run = 0
            var longest = 0
            for (x in 0 until bitmap.width) {
                run = if (bitmap.getPixel(x, y) == accent) run + 1 else 0
                longest = maxOf(longest, run)
            }
            if (longest >= 150) height++ else if (height > 0) {
                bands += height
                height = 0
            }
        }
        if (height > 0) bands += height
        assertEquals("Exactly two slider tracks must be visible: $bands", 2, bands.size)
        assertTrue("Slider tracks must remain 3dp thin: $bands", bands.all { it in 1..9 })
    }

    @Test fun sizeLineHeightAndCollapsedMoreSettingsRetainTheirActions() {
        var latest = ReaderPreferences(fontPercent = 100, lineHeight = 1.6f)
        var review = 0
        var listening = 0
        var voices = 0
        compose.setContent {
            provideLinguaTheme(SkinBuiltIns.light) {
                MaterialTheme(colorScheme = colorSchemeFor(LocalLinguaPalette.current), shapes = AppShapes) {
                    var preferences by remember { mutableStateOf(latest) }
                    ReaderSettingsBody(preferences, ReviewPace.defaultCustom(), { review++ }, { listening++ },
                        { preferences = it; latest = it }, onOpenBookVoices = { voices++ })
                }
            }
        }
        label(R.string.review_pace_section).assertDoesNotExist()
        val sliders = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
        sliders[0].performSemanticsAction(SemanticsActions.SetProgress) { it(140f) }
        sliders[1].performSemanticsAction(SemanticsActions.SetProgress) { it(2.0f) }
        compose.runOnIdle {
            assertEquals(140, latest.fontPercent)
            assertEquals(2.0f, latest.lineHeight, .001f)
        }
        compose.onNodeWithText("140%").assertExists()
        compose.onNodeWithText("2.0").assertExists()
        label(R.string.ui_reader_more_settings).performScrollTo().performClick()
        label(R.string.review_pace_section).performScrollTo().performClick()
        label(R.string.tts_settings_title).performScrollTo().performClick()
        label(R.string.book_voice_settings).performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(1, review)
            assertEquals(1, listening)
            assertEquals(1, voices)
        }
    }
}
