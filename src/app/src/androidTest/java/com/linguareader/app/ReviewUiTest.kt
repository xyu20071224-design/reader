package com.linguareader.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.linguareader.app.data.ReviewMode
import com.linguareader.app.review.ReviewPromptBanner
import com.linguareader.app.data.ReviewPace
import com.linguareader.app.data.ReviewReminders
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ReviewUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private fun text(id: Int) = composeRule.onNodeWithText(context.getString(id))

    @Test
    fun reviewSettingsSheetListsReminderChannelsPresetsAndCustom() {
        composeRule.setContent {
            ReviewSettingsSheet(
                preset = ReviewMode.GENTLE,
                custom = ReviewPace.defaultCustom(),
                reminders = ReviewReminders.DEFAULT,
                onChangePreset = {},
                onChangeCustom = {},
                onChangeReminders = {},
                onDismiss = {}
            )
        }

        text(R.string.review_reminder_context_title).assertIsDisplayed()
        text(R.string.review_reminder_manual_title).assertExists()
        text(R.string.review_mode_immersive).assertExists()
        text(R.string.review_mode_gentle).assertExists()
        text(R.string.review_mode_diligent).assertExists()
        text(R.string.review_default_badge).assertExists()
        text(R.string.review_pace_custom).assertExists()
    }

    @Test
    fun changingToDiligentPreservesManualOnlyWithoutRequestingNotifications() {
        var selected: ReviewMode? = null
        val manual = ReviewReminders(false, false, false, false)
        composeRule.setContent {
            ReviewSettingsSheet(
                preset = ReviewMode.GENTLE,
                custom = ReviewPace.defaultCustom(),
                reminders = manual,
                onChangePreset = { selected = it },
                onChangeCustom = {},
                onChangeReminders = { throw AssertionError("Changing pace modified reminder channels") },
                onDismiss = {}
            )
        }

        text(R.string.review_mode_diligent).performScrollTo().performClick()

        composeRule.runOnIdle { assertEquals(ReviewMode.DILIGENT, selected) }
    }

    @Test
    fun customEditorShowsCurveAndSaveApplies() {
        var saved: ReviewPace? = null
        composeRule.setContent {
            ReviewSettingsSheet(
                preset = null,
                custom = ReviewPace.defaultCustom(),
                reminders = ReviewReminders.DEFAULT,
                onChangePreset = {},
                onChangeCustom = { saved = it },
                onChangeReminders = {},
                onDismiss = {}
            )
        }

        text(R.string.review_reminder_context_title).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.review_retention_label, 85)).performScrollTo().assertIsDisplayed()
        text(R.string.review_reminder_notification_title).performScrollTo().assertIsDisplayed()
        text(R.string.review_save_enable).performScrollTo().performClick()

        assertEquals(ReviewPace.defaultCustom(), saved)
    }

    @Test
    fun reminderSwitchesCombineIndependently() {
        var updated: ReviewReminders? = null
        composeRule.setContent {
            ReviewSettingsSheet(
                preset = ReviewMode.GENTLE,
                custom = ReviewPace.defaultCustom(),
                reminders = ReviewReminders.DEFAULT,
                onChangePreset = {},
                onChangeCustom = {},
                onChangeReminders = { updated = it },
                onDismiss = {}
            )
        }

        text(R.string.review_reminder_context_title).performClick()
        assertEquals(
            ReviewReminders(
                contextHighlight = false,
                pausePrompt = true,
                toolbarBadge = true,
                notifications = false
            ),
            updated
        )

        text(R.string.review_reminder_manual_title).performScrollTo().performClick()
        assertEquals(
            ReviewReminders(
                contextHighlight = false,
                pausePrompt = false,
                toolbarBadge = false,
                notifications = false
            ),
            updated
        )
    }

    @Test
    fun pausePromptShowsDueCountAndStartAction() {
        var started = false
        composeRule.setContent {
            ReviewPromptBanner(
                count = 3,
                dwellMillis = 60_000L,
                onStart = { started = true },
                onDismiss = {}
            )
        }

        composeRule.onNodeWithText(context.resources.getQuantityString(R.plurals.review_banner_due, 3, 3)).assertIsDisplayed()
        text(R.string.review_banner_start).performClick()
        assertEquals(true, started)
    }
}
