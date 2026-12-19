package com.linguareader.app.uirender

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.linguareader.app.data.Book
import com.linguareader.app.shelf.ShelfBookCard
import com.linguareader.app.skin.provideLinguaTheme
import com.linguareader.shared.ui.skin.SkinBuiltIns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h891dp-mdpi")
class ShelfBookActionsLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun narrowEnglishCardOffersExplanationSetupOnlyWhenWiredAndKeepsActionsSeparate() {
        var opens = 0
        var setups = 0
        var removes = 0
        val wired = androidx.compose.runtime.mutableStateOf(false)
        val book = Book(id = "setup", title = "Test book", author = "", extractedDir = "",
            coverRelativePath = null, chapters = emptyList(), addedAt = 0)
        compose.setContent {
            provideLinguaTheme(SkinBuiltIns.light) {
                Box(Modifier.width(148.dp)) {
                    ShelfBookCard(
                        book = book, aiEnabled = false, aiStatus = null, attachingTranslation = false,
                        aiTranslationProgress = null, onOpen = { opens++ }, onGlossary = {},
                        onManageRoster = {}, onTranslation = {}, onLongPressDelete = { removes++ },
                        onExplanationSetup = if (wired.value) ({ setups++ }) else null
                    )
                }
            }
        }
        compose.onNodeWithText("Explain setup").assertDoesNotExist()
        compose.runOnIdle { wired.value = true }
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("Explain setup", useUnmergedTree = true).assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertFalse(layouts.single().hasVisualOverflow)
        compose.onNodeWithText("Explain setup").performClick()
        compose.onNodeWithText("Remove").assertIsDisplayed()
        compose.onNodeWithText("Add translation").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(1, setups)
            assertEquals(0, opens)
            assertEquals(0, removes)
        }
    }

    @Test fun narrowEnglishCardDisplaysAndActivatesTheEntireTranslationAction() {
        var translations = 0
        var opens = 0
        val book = Book(id = "layout", title = "Test book", author = "", extractedDir = "",
            coverRelativePath = null, chapters = emptyList(), addedAt = 0)
        compose.setContent {
            provideLinguaTheme(SkinBuiltIns.light) {
                Box(Modifier.width(148.dp)) {
                    ShelfBookCard(
                        book = book, aiEnabled = false, aiStatus = null, attachingTranslation = false,
                        aiTranslationProgress = null, onOpen = { opens++ }, onGlossary = {},
                        onManageRoster = {}, onTranslation = { translations++ }, onLongPressDelete = {}
                    )
                }
            }
        }
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("Add translation", useUnmergedTree = true).assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { readLayout -> readLayout(layouts) }
        val layout = layouts.single()
        assertFalse(
            "Text ${layout.layoutInput.text}, size ${layout.size}, constraints ${layout.layoutInput.constraints}, " +
                "width overflow ${layout.didOverflowWidth}, height overflow ${layout.didOverflowHeight}, " +
                "paragraph ${layout.multiParagraph.width} × ${layout.multiParagraph.height}, lines ${layout.lineCount}",
            layout.hasVisualOverflow
        )
        assertEquals(layout.layoutInput.text.length, layout.getLineEnd(layout.lineCount - 1, visibleEnd = true))
        compose.onNodeWithText("Add translation").performClick()
        compose.runOnIdle {
            assertEquals(1, translations)
            assertEquals(0, opens)
        }
    }
}
