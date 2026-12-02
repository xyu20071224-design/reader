package com.linguareader.app

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.linguareader.app.data.ReviewMode
import com.linguareader.app.data.ReviewPace
import com.linguareader.app.data.ReviewReminders
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ReviewReminderPersistenceTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val prefs = app.getSharedPreferences("review_settings", Context.MODE_PRIVATE)

    @Test fun legacyPresetKeepsItsReminderChannelsAfterChangingPaceAndReopening() {
        prefs.edit().putString(ReviewMode.PREFERENCE_KEY, ReviewMode.IMMERSIVE.name).apply()

        AppViewModel(app).setReviewMode(ReviewMode.DILIGENT)

        val reopened = AppViewModel(app).state.value
        assertEquals(ReviewMode.DILIGENT, reopened.reviewPreset)
        assertEquals(ReviewMode.IMMERSIVE.defaultReminders(), reopened.reminders)
    }

    @Test fun manualOnlySurvivesBothPresetAndCustomPaces() {
        val manualOnly = ReviewReminders(false, false, false, false)
        val model = AppViewModel(app)
        model.setReminders(manualOnly)
        model.setReviewMode(ReviewMode.DILIGENT)
        model.setCustomReview(ReviewPace.defaultCustom())

        assertEquals(manualOnly, AppViewModel(app).state.value.reminders)
    }
}
