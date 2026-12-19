package com.linguareader.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.linguareader.app.data.LaunchPromptPolicy
import com.linguareader.app.data.updateNoteFor
import org.junit.Rule
import org.junit.Test

class LaunchPromptUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val context get() = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun greetingDialogShowsSceneCardForMorning() {
        composeRule.setContent {
            LaunchPromptDialog(
                prompt = LaunchPromptUi.GreetingPrompt(LaunchPromptPolicy.greetingForHour(6)),
                onDismiss = {}
            )
        }

        composeRule.onNodeWithText(context.getString(R.string.launch_greeting_dawn_title)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.launch_greeting_hours_dawn)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.launch_greeting_dawn_message)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.launch_greeting_start)).assertIsDisplayed()
    }

    @Test
    fun greetingDialogShowsSceneCardForLateNight() {
        composeRule.setContent {
            LaunchPromptDialog(
                prompt = LaunchPromptUi.GreetingPrompt(LaunchPromptPolicy.greetingForHour(23)),
                onDismiss = {}
            )
        }

        composeRule.onNodeWithText(context.getString(R.string.launch_greeting_night_title)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.launch_greeting_hours_night)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.launch_greeting_night_message)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.launch_greeting_start)).assertIsDisplayed()
    }

    @Test
    fun updateDialogShowsOneTimeReleaseNotes() {
        val note = updateNoteFor(5, "1.2.0")
        composeRule.setContent {
            LaunchPromptDialog(
                prompt = LaunchPromptUi.UpdatePrompt(note),
                onDismiss = {}
            )
        }

        composeRule.onNodeWithText(context.getString(R.string.launch_update_note_title, note.versionName)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.common_got_it)).assertIsDisplayed()
        for (item in note.items) {
            composeRule.onNodeWithText("· " + context.getString(item), substring = true).assertExists()
        }
    }
}
