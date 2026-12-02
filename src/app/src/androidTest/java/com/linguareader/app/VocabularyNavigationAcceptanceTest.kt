package com.linguareader.app

import android.os.Process
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelProvider
import androidx.test.espresso.Espresso
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Q1-b08 / Q2-c08：实际 Activity 顶栏与系统返回；不删书、不改生词或复习数据。 */
class VocabularyNavigationAcceptanceTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private lateinit var viewModel: AppViewModel

    @Before
    fun arrangeBookshelf() {
        compose.runOnIdle { viewModel = ViewModelProvider(compose.activity)[AppViewModel::class.java] }
        compose.waitUntil(10_000) { compose.runOnIdle { !viewModel.state.value.loading } }
        compose.runOnIdle { viewModel.dismissLaunchPrompt() }
        compose.onNodeWithContentDescription(text(R.string.shelf_vocabulary)).assertIsDisplayed()
    }

    private fun text(id: Int) = compose.activity.getString(id)

    private fun openVocabulary() {
        compose.onNodeWithContentDescription(text(R.string.shelf_vocabulary)).performClick()
        compose.onNodeWithText(text(R.string.vocab_title)).assertIsDisplayed()
        compose.onNodeWithContentDescription(text(R.string.shelf_tab_shelf)).assertIsDisplayed()
    }

    @Test
    fun vocabularyHidesEveryBookshelfOnlyActionAndKeepsItsOwnActions() {
        listOf(UiTags.SHELF_IMPORT, UiTags.SHELF_SETTINGS, UiTags.SHELF_VOCABULARY).forEach { tag ->
            compose.onNodeWithTag(tag).assertWidthIsAtLeast(48.dp)
        }
        listOf(R.string.sync_entry, R.string.storage_title, R.string.shelf_appearance_title).forEach { id ->
            compose.onNodeWithContentDescription(text(id)).assertDoesNotExist()
        }

        openVocabulary()

        compose.onNodeWithTag(UiTags.SHELF_IMPORT).assertDoesNotExist()
        compose.onNodeWithTag(UiTags.SHELF_SETTINGS).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.common_review)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.vocab_export)).assertIsDisplayed()
    }

    @Test
    fun resourcePacksReturnToStorageThenSettingsThenBookshelf() {
        compose.onNodeWithTag(UiTags.SHELF_SETTINGS).performClick()
        compose.onNodeWithText(text(R.string.settings_storage)).performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.storage_packs_manage)).performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.packs_install)).assertIsDisplayed()
        Espresso.pressBack()
        compose.onNodeWithText(text(R.string.packs_install)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.storage_packs_manage)).assertIsDisplayed()
        Espresso.pressBack()
        compose.onNodeWithText(text(R.string.settings_storage)).assertIsDisplayed()
        Espresso.pressBack()
        compose.onNodeWithTag(UiTags.SHELF_SETTINGS).assertIsDisplayed()
    }

    @Test
    fun animationSpeedUpdatesTheOpenAppearancePage() {
        val original = storedUiAnimSpeed(compose.activity)
        val (target, label) = if (original == UiAnimSpeed.FAST) UiAnimSpeed.NORMAL to R.string.shelf_anim_speed_normal
            else UiAnimSpeed.FAST to R.string.shelf_anim_speed_fast
        val section = text(R.string.shelf_anim_speed_title)
        try {
            compose.onNodeWithTag(UiTags.SHELF_SETTINGS).performClick()
            compose.onNodeWithText(text(R.string.settings_appearance)).performScrollTo().performClick()
            compose.onNodeWithText(section).performScrollTo().performClick()
            val choice = compose.onNode(hasText(text(label)) and isSelectable())
            choice.performScrollTo().performClick()
            choice.assertIsSelected()
            compose.onNode(hasText(section) and hasText(text(label))).performScrollTo().assertIsDisplayed()
            assertEquals(target, storedUiAnimSpeed(compose.activity))
        } finally {
            saveUiAnimSpeed(compose.activity, original)
            applyUiAnimSpeed(compose.activity, original)
        }
    }

    @Test
    fun syncDetailsReturnToTheSameSettingsDraftAndScrollPosition() {
        compose.onNodeWithTag(UiTags.SHELF_SETTINGS).performClick()
        compose.onNodeWithText(text(R.string.sync_entry)).performScrollTo().performClick()
        compose.onNode(hasSetTextAction() and hasText(text(R.string.sync_username_label)))
            .performTextReplacement("draft-user")
        compose.onNodeWithText(text(R.string.sync_detail_entry)).performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.sync_detail_title)).assertIsDisplayed()
        Espresso.pressBack()
        compose.onNodeWithText(text(R.string.sync_detail_title)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.sync_detail_entry)).assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("draft-user")).assertExists()
    }

    @Test
    fun systemBackReturnsFromVocabularyToTheSameBookshelfActivityAndAllowsReentry() {
        val activity = compose.activity
        val pid = Process.myPid()
        repeat(3) {
            openVocabulary()
            Espresso.pressBack()
            compose.onNodeWithContentDescription(text(R.string.shelf_vocabulary)).assertIsDisplayed()
            compose.onNodeWithText(text(R.string.vocab_title)).assertDoesNotExist()
            compose.runOnIdle {
                assertSame(activity, compose.activity)
                assertFalse(activity.isFinishing)
                assertFalse(activity.isDestroyed)
                assertEquals(pid, Process.myPid())
                assertNull(viewModel.state.value.currentBook)
            }
        }
        openVocabulary()
    }
}
