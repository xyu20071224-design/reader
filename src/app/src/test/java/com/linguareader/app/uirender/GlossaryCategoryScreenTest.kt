package com.linguareader.app.uirender

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.linguareader.app.AppShapes
import com.linguareader.app.GlossaryEditorBody
import com.linguareader.app.LocalLinguaPalette
import com.linguareader.app.R
import com.linguareader.app.colorSchemeFor
import com.linguareader.app.data.Book
import com.linguareader.app.skin.provideLinguaTheme
import com.linguareader.shared.ai.BookGlossary
import com.linguareader.shared.ai.GlossaryEntry
import com.linguareader.shared.ui.skin.SkinBuiltIns
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w411dp-h891dp-mdpi")
class GlossaryCategoryScreenTest {
    @get:Rule val compose = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private fun label(id: Int) = compose.onNodeWithText(context.getString(id))

    @Test
    fun categoryCombinesWithSourceAndAliasSearchOnFullScreen() {
        val book = Book(
            id = "glossary-categories",
            title = "The Fellowship of the Ring",
            author = "J. R. R. Tolkien",
            extractedDir = "",
            coverRelativePath = null,
            chapters = emptyList(),
            addedAt = 0
        )
        val glossary = BookGlossary(book.id, listOf(
            GlossaryEntry("Bilbo Baggins", "比尔博·巴金斯", GlossaryEntry.KIND_CHARACTER, origin = "auto"),
            GlossaryEntry(
                "Bilbo", "小比", GlossaryEntry.KIND_CHARACTER_ALIAS,
                origin = "auto", aliasOf = "bilbo baggins"
            ),
            GlossaryEntry("Bag End", "袋底洞", "place", origin = "manual"),
            GlossaryEntry("Bilbo's gold", "比尔博的黄金", "glossary", origin = "auto"),
            GlossaryEntry("Mathom", kind = "unclassified", origin = "local")
        ))
        compose.setContent {
            provideLinguaTheme(SkinBuiltIns.light) {
                MaterialTheme(colorScheme = colorSchemeFor(LocalLinguaPalette.current), shapes = AppShapes) {
                    GlossaryEditorBody(
                        books = listOf(book),
                        lockedBookId = book.id,
                        onLoad = { glossary },
                        onAdd = { _, _, _ -> glossary },
                        onUpdate = { _, _ -> glossary },
                        onRemove = { _, _ -> glossary },
                        onBack = {}
                    )
                }
            }
        }

        label(R.string.glossary_filter_category).performClick()
        label(R.string.glossary_category_places).performClick()
        compose.onNodeWithText("Bag End").assertIsDisplayed()
        compose.onNodeWithText("Bilbo Baggins").assertDoesNotExist()

        label(R.string.glossary_origin_auto).performClick()
        label(R.string.glossary_no_match).assertIsDisplayed()
        label(R.string.glossary_category_places).performClick()
        label(R.string.glossary_category_characters).performClick()
        compose.onNodeWithText("Bilbo Baggins").assertIsDisplayed()
        compose.onNodeWithText("Bag End").assertDoesNotExist()

        compose.onNode(hasSetTextAction()).performTextReplacement("小比")
        compose.onNodeWithText("Bilbo Baggins").assertIsDisplayed()
        compose.onNodeWithText("Bilbo").assertDoesNotExist()
        label(R.string.glossary_no_match).assertDoesNotExist()
    }
}
