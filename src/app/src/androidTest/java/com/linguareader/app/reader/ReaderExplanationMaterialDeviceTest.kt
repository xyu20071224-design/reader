package com.linguareader.app.reader

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.linguareader.app.R
import com.linguareader.app.skin.LocalDesignTokens
import com.linguareader.app.skin.SkinRegistry
import com.linguareader.shared.ai.ReadingExplanationAnchor
import com.linguareader.shared.ai.ReadingExplanationSource
import com.linguareader.shared.ui.skin.SkinBuiltIns
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real window coverage: Material bottom sheet plus the material editor AlertDialog. */
@RunWith(AndroidJUnit4::class)
class ReaderExplanationMaterialDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val anchor = ReadingExplanationAnchor("book", 2, 3, 0, 8, "Selected original passage")
    private val source = ReadingExplanationSource("note", "Named commentary", "Source snapshot text",
        kind = "interpreter", author = "Interpreter", version = "Edition 1901", location = "Chapter 2")
    private val ui = mutableStateOf(ReaderExplanationUiState(anchor))
    private val generations = mutableListOf<Boolean>()

    private fun show(initial: ReaderExplanationUiState, onAddSource: (ReaderExplanationMaterialDraft) -> Unit) {
        ui.value = initial
        compose.setContent {
            CompositionLocalProvider(LocalDesignTokens provides SkinRegistry.toDesignTokens(SkinBuiltIns.light)) {
                MaterialTheme {
                    ReaderExplanationSheet(ui.value, {}, {
                        ui.value = ui.value.copy(preferences = it)
                    }, { id ->
                        val ids = ui.value.selectedSourceIds
                        ui.value = ui.value.copy(selectedSourceIds = if (id in ids) ids - id else ids + id)
                    }, {}, onAddSource, {}, { generations += it }, { _, _ -> }, {}, {})
                }
            }
        }
    }

    private fun clickString(id: Int) = compose.onNodeWithText(context.getString(id)).performScrollTo().performClick()

    @Test
    fun failingMaterialSaveKeepsAllDraftFieldsAndAllowsRetry() {
        val material = ReaderExplanationMaterialDraft("Draft title", "Draft author", "Draft edition", "Unpersisted source text", "supplementary")
        val submitted = mutableListOf<ReaderExplanationMaterialDraft>()
        show(ReaderExplanationUiState(anchor), onAddSource = { value ->
            submitted += value
            if (submitted.size == 1) ui.value = ui.value.copy(loading = true, error = null)
            else ui.value = ui.value.copy(loading = false, error = null,
                sources = listOf(source.copy(id = "saved-draft", title = value.title, text = "")))
        })
        // The document picker returns after the reader sheet has entered and settled.
        compose.runOnIdle { ui.value = ui.value.copy(importedDraft = material) }
        compose.onNodeWithText(context.getString(R.string.reader_explain_material_primary)).performScrollTo().performClick()
        compose.onNodeWithText(context.getString(R.string.reader_explain_save_material)).performClick()
        compose.onNodeWithTag("reader_explanation_material_title").assertIsNotEnabled()
        compose.runOnIdle { ui.value = ui.value.copy(loading = false, error = "Fixture save failure") }
        compose.onNodeWithTag("reader_explanation_material_editor").assertExists()
        compose.onNodeWithTag("reader_explanation_material_title").assertTextContains(material.title)
        compose.onNodeWithTag("reader_explanation_material_author").assertTextContains(material.author)
        compose.onNodeWithTag("reader_explanation_material_version").assertTextContains(material.version)
        compose.onNodeWithTag("reader_explanation_material_text").assertTextContains(material.text)
        compose.onNode(hasText("Fixture save failure") and
            hasAnyAncestor(hasTestTag("reader_explanation_material_editor"))).assertExists()
        compose.onNodeWithText(context.getString(R.string.reader_explain_cancel)).performClick()
        clickString(R.string.reader_explain_paste)
        compose.onNodeWithTag("reader_explanation_material_text").assertTextContains(material.text)
        compose.onNodeWithText(context.getString(R.string.reader_explain_save_material)).performClick()
        compose.onNodeWithTag("reader_explanation_material_editor").assertDoesNotExist()
        assertEquals(List(2) { material.copy(kind = "original") }, submitted)
        assertEquals(emptyList<Boolean>(), generations)
    }
}
