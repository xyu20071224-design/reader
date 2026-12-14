package com.linguareader.app.reader

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.linguareader.app.R
import com.linguareader.app.skin.LocalDesignTokens
import com.linguareader.app.skin.SkinRegistry
import com.linguareader.shared.ai.ReadingExplanationAnchor
import com.linguareader.shared.ai.ReadingExplanationCitation
import com.linguareader.shared.ai.ReadingExplanationItem
import com.linguareader.shared.ai.ReadingExplanationResult
import com.linguareader.shared.ai.ReadingExplanationSource
import com.linguareader.shared.ui.skin.SkinBuiltIns
import org.junit.Assert.assertEquals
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
class ReaderExplanationSheetTest {
    @get:Rule val compose = createComposeRule()
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val anchor = ReadingExplanationAnchor("book", 2, 3, 0, 8, "Selected original passage")
    private val source = ReadingExplanationSource("note", "Named commentary", "Source snapshot text",
        kind = "interpreter", author = "Interpreter", version = "Edition 1901", location = "Chapter 2")
    private val item = ReadingExplanationItem("item", "Interpretation", "interpreter", "Interpreter",
        "Brief saved explanation", "Standard saved explanation", "Detailed saved explanation",
        listOf(ReadingExplanationCitation("note", "Source snapshot")), uncertainty = "A missing premise")
    private val result = ReadingExplanationResult(anchor, "", "philosophy", listOf(item),
        listOf("Insufficient parallel evidence"), sources = listOf(source))
    private val ui = mutableStateOf(ReaderExplanationUiState(anchor))
    private val generations = mutableListOf<Boolean>()
    private val followUps = mutableListOf<Pair<String, Boolean>>()
    private val preferenceChanges = mutableListOf<ReaderExplanationPreferences>()
    private val sourceToggles = mutableListOf<String>()
    private val historyOpens = mutableListOf<String>()

    private fun show(initial: ReaderExplanationUiState, lockAfterGenerate: Boolean = false) {
        ui.value = initial
        compose.setContent {
            CompositionLocalProvider(LocalDesignTokens provides SkinRegistry.toDesignTokens(SkinBuiltIns.light)) {
                MaterialTheme {
                    ReaderExplanationSheet(ui.value, {}, {
                        preferenceChanges += it
                        ui.value = ui.value.copy(preferences = it)
                    }, { id ->
                        sourceToggles += id
                        val ids = ui.value.selectedSourceIds
                        ui.value = ui.value.copy(selectedSourceIds = if (id in ids) ids - id else ids + id)
                    }, {}, {}, {}, {
                        generations += it
                        if (lockAfterGenerate) ui.value = ui.value.copy(loading = true)
                    }, { question, inference -> followUps += question to inference }, { id ->
                        historyOpens += id
                        val record = ui.value.history.first { it.id == id }
                        ui.value = ui.value.copy(result = record.result, resultSources = record.sources)
                    }, {})
                }
            }
        }
    }

    private fun clickString(id: Int) = compose.onNodeWithText(context.getString(id)).performScrollTo().performClick()

    @Test
    fun defaultDetailChangesPreferenceWithoutRequest() {
        show(ReaderExplanationUiState(anchor))
        clickString(R.string.reader_explain_short)
        assertEquals("short", preferenceChanges.single().detail)
        assertEquals(emptyList<Boolean>(), generations)
        assertEquals(emptyList<Pair<String, Boolean>>(), followUps)
    }

    @Test
    fun configuredBookStartsWithSettingsCollapsedAndCanReopenThem() {
        show(ReaderExplanationUiState(anchor, settingsConfigured = true))
        compose.onNodeWithText(context.getString(R.string.reader_explain_default_detail)).assertDoesNotExist()
        clickString(R.string.reader_explain_settings)
        compose.onNodeWithText(context.getString(R.string.reader_explain_default_detail)).assertExists()
        assertTrue(preferenceChanges.isEmpty())
        assertEquals(emptyList<Boolean>(), generations)
        assertEquals(emptyList<Pair<String, Boolean>>(), followUps)
    }

    @Test
    fun temporaryDetailAndSourceSnapshotNeverGenerateOrChangeDefault() {
        show(ReaderExplanationUiState(anchor, result = result))
        val card = hasAnyAncestor(hasTestTag("reader_explanation_item_item"))
        compose.onNode(hasText(context.getString(R.string.reader_explain_detailed)) and card)
            .performScrollTo().performClick()
        compose.onNodeWithText("Detailed saved explanation").assertExists()
        compose.onNode(hasText(context.getString(R.string.reader_explain_short)) and card)
            .performScrollTo().performClick()
        compose.onNodeWithText("Brief saved explanation").assertExists()
        clickString(R.string.reader_explain_view_source)
        compose.onNodeWithText("Source snapshot text").assertExists()
        compose.onNodeWithText("Interpreter · Edition 1901 · Chapter 2").assertExists()
        assertEquals(emptyList<ReaderExplanationPreferences>(), preferenceChanges)
        assertEquals(emptyList<Boolean>(), generations)
        assertEquals(emptyList<Pair<String, Boolean>>(), followUps)
    }

    @Test
    fun briefDetailHidesVerbatimQuoteButKeepsAttributionLimitsAndSourceAction() {
        show(ReaderExplanationUiState(anchor, preferences = ReaderExplanationPreferences(detail = "short"), result = result))
        compose.onNodeWithText("Source snapshot").assertDoesNotExist()
        compose.onNodeWithText("Brief saved explanation").assertExists()
        compose.onNodeWithText("A missing premise").assertExists()
        compose.onNodeWithText(context.getString(R.string.reader_explain_source_label, source.title)).assertExists()
        compose.onNodeWithText(context.getString(R.string.reader_explain_view_source)).assertExists()
        compose.onNodeWithText("Interpreter", substring = true).assertExists()
        compose.onNodeWithTag("reader_explanation_quotes_item").performScrollTo().performClick()
        compose.onNodeWithText("Source snapshot").assertExists()
        compose.onNodeWithTag("reader_explanation_quotes_item").performClick()
        compose.onNodeWithText("Source snapshot").assertDoesNotExist()
        assertEquals(emptyList<Boolean>(), generations)
        assertEquals(emptyList<ReaderExplanationPreferences>(), preferenceChanges)
    }

    @Test
    fun catalogShowsDesignatedAndSupplementaryRolesAndOpensLocalSource() {
        show(ReaderExplanationUiState(anchor, sources = listOf(source,
            source.copy(id = "background", title = "Supplementary archive", text = "", selectedByUser = false))))
        compose.onNodeWithText(context.getString(R.string.reader_explain_designated)).assertExists()
        compose.onNodeWithText(context.getString(R.string.reader_explain_supplementary)).assertExists()
        clickString(R.string.reader_explain_view_source)
        compose.onNodeWithText("Source snapshot text").assertExists()
        assertEquals(emptyList<Boolean>(), generations)
        assertEquals(emptyList<Pair<String, Boolean>>(), followUps)
    }

    @Test
    fun philosophicalPermissionIsConsumedByEachGenerateAndFollowUp() {
        show(ReaderExplanationUiState(anchor, preferences = ReaderExplanationPreferences(domain = "philosophy"), result = result))
        compose.onNodeWithTag("reader_explanation_inference").performScrollTo().assertIsOff().performClick()
        clickString(R.string.reader_explain_regenerate)
        compose.onNodeWithTag("reader_explanation_inference").assertIsOff()
        clickString(R.string.reader_explain_regenerate)
        assertEquals(listOf(true, false), generations)
        compose.onNodeWithTag("reader_explanation_inference").performScrollTo().performClick()
        compose.onNodeWithTag("reader_explanation_follow_up").performScrollTo().performTextInput("Why?")
        clickString(R.string.reader_explain_send_follow_up)
        compose.onNodeWithTag("reader_explanation_inference").assertIsOff()
        compose.onNodeWithTag("reader_explanation_follow_up").performScrollTo().performTextInput("What follows?")
        clickString(R.string.reader_explain_send_follow_up)
        assertEquals(listOf("Why?" to true, "What follows?" to false), followUps)
    }

    @Test
    fun changingSelectionClearsPhilosophicalPermission() {
        show(ReaderExplanationUiState(anchor, preferences = ReaderExplanationPreferences(domain = "philosophy")))
        compose.onNodeWithTag("reader_explanation_inference").performScrollTo().performClick()
        compose.runOnIdle { ui.value = ui.value.copy(anchor = anchor.copy(originalText = "A different selection")) }
        compose.onNodeWithTag("reader_explanation_inference").assertIsOff()
        clickString(R.string.reader_explain_generate)
        assertEquals(listOf(false), generations)
    }

    @Test
    fun importedAuthorReplyKeepsItsSourceKindIndependentOfSupplementaryPriority() {
        val draft = ReaderExplanationMaterialDraft("Replies", "Author", "Edition", "Source text", "supplementary")
        val saved = mutableListOf<ReaderExplanationMaterialDraft>()
        compose.setContent {
            CompositionLocalProvider(LocalDesignTokens provides SkinRegistry.toDesignTokens(SkinBuiltIns.light)) {
                MaterialTheme {
                    androidx.compose.foundation.layout.Column {
                        MaterialSourceKindPicker(draft, true) { saved += it }
                    }
                }
            }
        }
        compose.onNodeWithText(context.getString(R.string.reader_explain_material_primary)).performClick()
        assertEquals(listOf(draft.copy(kind = "original")), saved)
        assertEquals(emptyList<Boolean>(), generations)
    }

    @Test
    fun materialSelectionAndPolicyChangesOnlyAffectNextRequest() {
        show(ReaderExplanationUiState(anchor, sources = listOf(source)))
        compose.onNodeWithTag("reader_explanation_source_note").performScrollTo().assertIsOff().performClick().assertIsOn()
        clickString(R.string.reader_explain_allow_background)
        assertEquals(listOf("note"), sourceToggles)
        assertEquals("materials_first", preferenceChanges.single().materialPolicy)
        assertEquals(emptyList<Boolean>(), generations)
    }

    @Test
    fun offlineHistoryOpensOldSnapshotWithoutGeneratingAndResetsPermission() {
        val historical = result.copy(question = "Previously saved question", allowPhilosophicalInference = true)
        show(ReaderExplanationUiState(anchor, preferences = ReaderExplanationPreferences(domain = "philosophy"),
            result = result, status = context.getString(R.string.reader_explain_offline),
            history = listOf(ReaderExplanationHistoryEntry("old", "Saved offline record", historical, listOf(source)))))
        compose.onNodeWithTag("reader_explanation_inference").performScrollTo().performClick()
        compose.onNodeWithText("Saved offline record").performScrollTo().performClick()
        compose.onNodeWithText("Previously saved question").assertExists()
        val expectedHistoryGap = "• ${historical.gaps.single()}"
        compose.onNodeWithText(expectedHistoryGap).assertExists()
        compose.onNodeWithText("A missing premise").assertExists()
        compose.onNodeWithTag("reader_explanation_inference").assertIsOff()
        assertEquals(listOf("old"), historyOpens)
        assertEquals(emptyList<Boolean>(), generations)
        assertEquals(emptyList<Pair<String, Boolean>>(), followUps)
    }

    @Test
    fun loadingDisablesGenerateMaterialChangesAndInference() {
        show(ReaderExplanationUiState(anchor, sources = listOf(source), loading = true,
            preferences = ReaderExplanationPreferences(domain = "philosophy")))
        compose.onNodeWithText(context.getString(R.string.reader_explain_generate)).assertIsNotEnabled()
        compose.onNodeWithTag("reader_explanation_source_note").assertIsNotEnabled()
        compose.onNodeWithTag("reader_explanation_inference").assertIsNotEnabled()
        assertEquals(emptyList<Boolean>(), generations)
    }

    @Test
    fun settingsUpdatesAndClosingWhileLoadingNeverStartASecondRequest() {
        show(ReaderExplanationUiState(anchor), lockAfterGenerate = true)
        clickString(R.string.reader_explain_generate)
        compose.runOnIdle {
            ui.value = ui.value.copy(preferences = ReaderExplanationPreferences(detail = "short", domain = "philosophy"))
        }
        compose.onNodeWithText(context.getString(R.string.reader_explain_generate)).assertIsNotEnabled()
        clickString(R.string.reader_explain_close)
        assertEquals(listOf(false), generations)
        assertEquals(emptyList<Pair<String, Boolean>>(), followUps)
    }

    @Test
    fun resultSettingsDescribeTheSavedVersionAfterPreferencesChange() {
        show(ReaderExplanationUiState(anchor, result = result,
            preferences = ReaderExplanationPreferences(domain = "classical", materialPolicy = "materials_first")))
        val expected = context.getString(R.string.reader_explain_result_settings,
            context.getString(R.string.reader_explain_philosophy), context.getString(R.string.reader_explain_only_materials))
        compose.onNodeWithTag("reader_explanation_result_settings").assertTextContains(expected)
        compose.runOnIdle { ui.value = ui.value.copy(preferences = ui.value.preferences.copy(domain = "philosophy")) }
        compose.onNodeWithTag("reader_explanation_result_settings").assertTextContains(expected)
        assertEquals(emptyList<Boolean>(), generations)
    }

}
