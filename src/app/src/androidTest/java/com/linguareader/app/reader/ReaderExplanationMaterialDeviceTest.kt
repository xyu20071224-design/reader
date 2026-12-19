package com.linguareader.app.reader

import android.content.Context
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyChild
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.linguareader.app.R
import com.linguareader.app.skin.LocalDesignTokens
import com.linguareader.app.skin.SkinRegistry
import com.linguareader.shared.ai.AiSettings
import com.linguareader.shared.ai.ReadingExplanationMaterialRole
import com.linguareader.shared.ai.ReadingExplanationStore
import com.linguareader.shared.data.Book
import com.linguareader.shared.ui.skin.SkinBuiltIns
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File

/** Real window coverage: Material bottom sheet plus the material editor AlertDialog. */
@RunWith(AndroidJUnit4::class)
class ReaderExplanationMaterialDeviceTest {
    // A real Dispatchers.IO completion can resume the unconfined test recomposer on
    // its worker. Queue UI work for the Compose clock so Android dialogs have a Looper.
    @OptIn(ExperimentalTestApi::class)
    @get:Rule val compose = createComposeRule(effectContext = StandardTestDispatcher())
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    @get:Rule val temp = TemporaryFolder(context.cacheDir)
    private val book = Book("book", "Test book", "", "", null, emptyList(), 1L)

    private fun show(store: ReadingExplanationStore, document: File) {
        // Only the platform picker is faked. The production dialog imports the file itself.
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?
                ) {
                    dispatchResult(requestCode, Uri.fromFile(document))
                }
            }
        }
        compose.setContent {
            CompositionLocalProvider(
                LocalDesignTokens provides SkinRegistry.toDesignTokens(SkinBuiltIns.light),
                LocalActivityResultRegistryOwner provides owner
            ) {
                MaterialTheme {
                    ReaderExplanationSetupDialog(book, store, AiSettings(powerEnabled = false), {})
                }
            }
        }
    }

    private fun clickString(id: Int) = compose.onNodeWithText(context.getString(id)).performScrollTo().performClick()

    private fun clickChoice(id: Int) {
        // A clipped chip is already tappable. performScrollTo can loop on the horizontal
        // row inside the vertical dialog, so reveal a hidden chip with one real swipe.
        val label = context.getString(id)
        val chip = compose.onNodeWithText(label)
        if (!chip.isDisplayed()) {
            compose.onNode(hasScrollAction() and hasAnyChild(hasText(label)))
                .assertIsDisplayed().performTouchInput {
                    if (id == R.string.reader_explain_supplementary) swipeLeft() else swipeRight()
                }
        }
        chip.assertIsDisplayed().performClick()
    }

    @Test
    fun failingMaterialSaveKeepsAllDraftFieldsAndAllowsRetry() {
        val material = ReaderExplanationMaterialDraft("Draft title", "Draft author", "Draft edition", "Unpersisted source text", "supplementary")
        val submitted = mutableListOf<ReaderExplanationMaterialDraft>()
        val root = temp.newFolder()
        val store = ReadingExplanationStore(root)
        val document = temp.newFile("source.txt").apply { writeText(material.text) }
        val editor = hasTestTag("reader_explanation_material_editor")
        val error = hasText(context.getString(R.string.reader_explain_store_failed)) and hasAnyAncestor(editor)
        fun field(name: String) = compose.onNodeWithTag("reader_explanation_material_$name")
        fun text(name: String) = field(name).fetchSemanticsNode().config[SemanticsProperties.EditableText].text
        fun submit() {
            compose.onNodeWithText(context.getString(R.string.reader_explain_supplementary)).assertIsSelected()
            compose.onNodeWithText(context.getString(R.string.reader_explain_material_primary)).assertIsSelected()
            submitted += ReaderExplanationMaterialDraft(text("title"), text("author"), text("version"), text("text"),
                "supplementary", "original")
            compose.onNodeWithText(context.getString(R.string.reader_explain_save_material)).performClick()
        }
        show(store, document)
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasText(context.getString(R.string.reader_explain_import))).fetchSemanticsNodes().isNotEmpty()
        }
        clickString(R.string.reader_explain_import)
        compose.waitUntil(5_000) { compose.onAllNodes(editor).fetchSemanticsNodes().isNotEmpty() }
        field("text").assertTextContains(material.text)
        field("title").performTextReplacement(material.title)
        field("author").performTextReplacement(material.author)
        field("version").performTextReplacement(material.version)
        // Finish editing before interacting with the chip rows in the resized dialog.
        Espresso.closeSoftKeyboard()
        compose.waitForIdle()
        clickChoice(R.string.reader_explain_supplementary)
        clickChoice(R.string.reader_explain_material_primary)

        // Keep the IO worker at the real store lock while checking the pending state.
        val blocker = File(root, "books")
        assertTrue(blocker.createNewFile())
        synchronized(root.canonicalPath.intern()) {
            submit()
            compose.onNodeWithTag("reader_explanation_material_title").assertIsNotEnabled()
        }
        compose.waitUntil(5_000) { compose.onAllNodes(error).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("reader_explanation_material_editor").assertExists()
        compose.onNodeWithTag("reader_explanation_material_title").assertTextContains(material.title)
        compose.onNodeWithTag("reader_explanation_material_author").assertTextContains(material.author)
        compose.onNodeWithTag("reader_explanation_material_version").assertTextContains(material.version)
        compose.onNodeWithTag("reader_explanation_material_text").assertTextContains(material.text)
        compose.onNode(error).assertExists()
        assertTrue(store.materials(book.id).isEmpty())
        compose.onNodeWithText(context.getString(R.string.reader_explain_cancel)).performClick()
        assertTrue(blocker.renameTo(File(root, "recovered")))
        clickString(R.string.reader_explain_paste)
        compose.onNodeWithTag("reader_explanation_material_text").assertTextContains(material.text)
        submit()
        compose.waitUntil(5_000) { compose.onAllNodes(editor).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithTag("reader_explanation_material_editor").assertDoesNotExist()
        assertEquals(List(2) { material.copy(kind = "original") }, submitted)
        val reopened = ReadingExplanationStore(root)
        val saved = reopened.materials(book.id).single()
        assertEquals(ReadingExplanationMaterialRole.SUPPLEMENTARY, saved.role)
        assertEquals(material.copy(kind = "original"), ReaderExplanationMaterialDraft(
            saved.name, saved.author, saved.versionOrLocator, saved.text, "supplementary", saved.sourceKind))
        assertTrue(reopened.history(book.id).isEmpty())
    }
}
