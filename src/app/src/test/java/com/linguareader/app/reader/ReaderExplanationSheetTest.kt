package com.linguareader.app.reader

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.printToString
import androidx.test.core.app.ApplicationProvider
import com.linguareader.app.R
import com.linguareader.app.skin.LocalDesignTokens
import com.linguareader.app.skin.SkinRegistry
import com.linguareader.shared.ai.AiChatClient
import com.linguareader.shared.ai.AiSettings
import com.linguareader.shared.ai.ReadingExplanationAnchor
import com.linguareader.shared.ai.ReadingExplanationBookSettings
import com.linguareader.shared.ai.ReadingExplanationCitation
import com.linguareader.shared.ai.ReadingExplanationDefaults
import com.linguareader.shared.ai.ReadingExplanationDomain
import com.linguareader.shared.ai.ReadingExplanationEngine
import com.linguareader.shared.ai.ReadingExplanationItem
import com.linguareader.shared.ai.ReadingExplanationRecord
import com.linguareader.shared.ai.ReadingExplanationRequest
import com.linguareader.shared.ai.ReadingExplanationResult
import com.linguareader.shared.ai.ReadingExplanationSource
import com.linguareader.shared.ai.ReadingExplanationStore
import com.linguareader.shared.data.Book
import com.linguareader.shared.ui.skin.SkinBuiltIns
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-mdpi")
class ReaderExplanationSheetTest {
    @OptIn(ExperimentalTestApi::class)
    @get:Rule val compose = createComposeRule(effectContext = StandardTestDispatcher())
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val anchor = ReadingExplanationAnchor("book", 2, 3, 0, 8, "Selected original passage")
    private val source = ReadingExplanationSource("note", "Named commentary", "Source snapshot text",
        kind = "interpreter", author = "Interpreter", version = "Edition 1901", location = "Chapter 2")
    private val item = ReadingExplanationItem("item", "Interpretation", "interpreter", "Interpreter",
        "Brief saved explanation", "Standard saved explanation", "Detailed saved explanation",
        listOf(ReadingExplanationCitation("note", "Source snapshot")), uncertainty = "A missing premise")
    private val result = ReadingExplanationResult(anchor, "", "classical", listOf(item),
        listOf("Insufficient parallel evidence"), sources = listOf(source))
    private val ui = mutableStateOf(ReaderExplanationUiState(anchor))
    private val preferenceChanges = mutableListOf<ReaderExplanationPreferences>()
    private val retries = mutableListOf<Unit>()

    private fun show(initial: ReaderExplanationUiState) {
        ui.value = initial
        compose.setContent {
            CompositionLocalProvider(LocalDesignTokens provides SkinRegistry.toDesignTokens(SkinBuiltIns.light)) {
                MaterialTheme {
                    ReaderExplanationSheet(ui.value, {}, {
                        preferenceChanges += it
                        ui.value = ui.value.copy(preferences = it)
                    }, onRetry = { retries += Unit })
                }
            }
        }
    }

    private fun clickString(id: Int) = compose.onNodeWithText(context.getString(id)).performScrollTo().performClick()

    private fun replayCheckedResult(quote: String): ReadingExplanationResult {
        val note = source.copy(author = "", version = "", selectedByUser = true)
        val client = object : AiChatClient {
            override suspend fun chatJson(system: String, user: String): JSONObject {
                val response = item.copy(citations = listOf(ReadingExplanationCitation(note.id, quote)))
                return JSONObject().put("items", JSONArray().put(response.toJson()))
            }
        }
        val checked = runBlocking {
            ReadingExplanationEngine(client).generate(ReadingExplanationRequest(anchor, sources = listOf(note)))
        }
        return ReadingExplanationRecord.fromJson(ReadingExplanationRecord(checked).toJson()).result
    }

    @get:Rule val temp = TemporaryFolder()

    @Test
    fun setupCanReturnToLegacyDomainAndReopenWithDefaultSelected() {
        val store = ReadingExplanationStore(temp.newFolder())
        val book = Book("book", "Test book", "", "", null, emptyList(), 1L)
        val original = ReadingExplanationBookSettings("short", ReadingExplanationDomain.CLASSICAL,
            "materials_only", "provider", configured = true)
        store.saveDefaults(ReadingExplanationDefaults(domain = ReadingExplanationDomain.PHILOSOPHY))
        store.saveBookSettings(book.id, original)
        val visible = mutableStateOf(true)
        compose.setContent {
            CompositionLocalProvider(LocalDesignTokens provides SkinRegistry.toDesignTokens(SkinBuiltIns.light)) {
                MaterialTheme {
                    if (visible.value) ReaderExplanationSetupDialog(book, store, AiSettings(powerEnabled = false), {})
                }
            }
        }
        val defaultLabel = context.getString(R.string.reader_explain_domain_default)
        fun awaitChoices() {
            try {
                compose.waitUntil(5000) { compose.onAllNodes(hasText(defaultLabel)).fetchSemanticsNodes().isNotEmpty() }
            } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
                throw AssertionError(compose.onAllNodes(androidx.compose.ui.test.isRoot()).printToString(), e)
            }
        }
        awaitChoices()
        compose.onNodeWithText(context.getString(R.string.reader_explain_classical)).assertIsSelected()
        compose.onNodeWithText(defaultLabel).performClick()
        compose.waitUntil(5000) { store.bookSettings(book.id).useDefaultDomain }
        assertEquals(original.copy(domain = ReadingExplanationDomain.PHILOSOPHY, useDefaultDomain = true),
            store.bookSettings(book.id))
        compose.runOnIdle { visible.value = false }
        compose.runOnIdle { visible.value = true }
        awaitChoices()
        compose.onNodeWithText(defaultLabel).assertIsSelected()
        compose.onNodeWithText(context.getString(R.string.reader_explain_classical)).performClick()
        compose.waitUntil(5000) { store.bookSettings(book.id) == original }
    }

    @Test
    fun rejectedCitationHistoryExplainsEmptyResultAndAllowsOneManualRetry() {
        val saved = replayCheckedResult("Not in the supplied source")
        assertTrue(saved.generatedByAi && saved.items.isEmpty() && saved.gaps.isNotEmpty())
        show(ReaderExplanationUiState(anchor, result = saved))
        saved.gaps.forEach { compose.onNodeWithText("• $it").assertExists() }
        assertTrue(retries.isEmpty())
        clickString(R.string.reader_explain_retry)
        assertEquals(1, retries.size)
        compose.runOnIdle { ui.value = ui.value.copy(loading = true) }
        compose.onNodeWithText(context.getString(R.string.reader_explain_retry)).assertIsNotEnabled()
    }

    @Test
    fun incompleteSourceHistoryShowsWarningAlongsideValidExplanationWithoutRetry() {
        val saved = replayCheckedResult(source.text)
        assertTrue(saved.generatedByAi && saved.items.size == 1)
        val warning = saved.gaps.single { source.title in it }
        show(ReaderExplanationUiState(anchor, result = saved))
        compose.onNodeWithText(item.medium).assertExists()
        compose.onNodeWithText("• $warning").assertExists()
        compose.onNodeWithText(context.getString(R.string.reader_explain_retry)).assertDoesNotExist()
    }

    @Test
    fun onlyDetailChoiceAndExplanationContentAreShown() {
        show(ReaderExplanationUiState(anchor, result = result,
            preferences = ReaderExplanationPreferences(detail = "medium")))
        compose.onNodeWithTag("reader_explanation_sheet").assertIsDisplayed()
        compose.onNodeWithText("Selected original passage").assertExists()
        compose.onNodeWithText(context.getString(R.string.reader_explain_medium)).assertExists()
        // Configuration, privacy, history, generate/regenerate, locate and follow-up controls are gone.
        for (gone in listOf(
            R.string.reader_explain_settings,
            R.string.reader_explain_privacy,
            R.string.reader_explain_history,
            R.string.reader_explain_generate,
            R.string.reader_explain_locate,
            R.string.reader_explain_follow_up
        )) {
            compose.onNodeWithText(context.getString(gone)).assertDoesNotExist()
        }
    }

    @Test
    fun detailChoiceSwitchesDisplayedLevelWithoutRequestingGeneration() {
        show(ReaderExplanationUiState(anchor, result = result,
            preferences = ReaderExplanationPreferences(detail = "medium")))
        compose.onNodeWithText("Standard saved explanation").assertExists()
        clickString(R.string.reader_explain_short)
        compose.onNodeWithText("Brief saved explanation").assertExists()
        clickString(R.string.reader_explain_detailed)
        compose.onNodeWithText("Detailed saved explanation").assertExists()
        assertEquals(listOf("short", "detailed"), preferenceChanges.map { it.detail })
        assertTrue(retries.isEmpty())
    }

    @Test
    fun cardShowsAttributionUncertaintyAndCitationForNonShortDetail() {
        show(ReaderExplanationUiState(anchor, result = result))
        compose.onNodeWithText("Interpretation").assertExists()
        compose.onNodeWithText(context.getString(R.string.reader_explain_attribution_interpreter), substring = true).assertExists()
        compose.onNodeWithText("A missing premise").assertExists()
        compose.onNodeWithText(context.getString(R.string.reader_explain_source_label, source.title)).assertExists()
        compose.onNodeWithText("Source snapshot").assertExists()
        val card = hasAnyAncestor(hasTestTag("reader_explanation_item_item"))
        compose.onNode(hasText("Standard saved explanation") and card).assertExists()
    }

    @Test
    fun offlineResultShowsStatusGapsAndRetryWithoutExtraConfiguration() {
        val offline = result.copy(generatedByAi = false)
        show(ReaderExplanationUiState(anchor, result = offline,
            status = context.getString(R.string.reader_explain_offline)))
        compose.onNodeWithText(context.getString(R.string.reader_explain_offline)).assertExists()
        compose.onNodeWithText("• Insufficient parallel evidence").assertExists()
        clickString(R.string.reader_explain_retry)
        assertEquals(1, retries.size)
    }

    @Test
    fun materialSourceKindPickerStillSupportsIndependentRoleSelection() {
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
    }
}
