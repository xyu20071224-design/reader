package com.linguareader.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test

class VocabularyEmptyStateTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun firstVisitShowsHowToSaveAWordWithoutClaimingACompletedReview() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        compose.setContent {
            MaterialTheme {
                VocabularyContent(
                    state = vocabularyUiState(emptyList(), query = "", now = 0L),
                    onQueryChange = {}, onReviewClick = {}, onExportClick = {},
                    onSettingsClick = {}, onSpeak = {}, onRemove = {}
                )
            }
        }
        compose.onNodeWithText(context.getString(R.string.vocab_empty_body)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.vocab_due_done)).assertDoesNotExist()
    }
}
