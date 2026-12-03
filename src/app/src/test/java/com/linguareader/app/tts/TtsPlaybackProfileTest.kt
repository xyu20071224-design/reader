package com.linguareader.app.tts

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.linguareader.shared.data.Book
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TtsPlaybackProfileTest {
    @Test fun delayedPlaybackCommandsCannotReplaceAnotherAccountsSameBook() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val controller = Robolectric.buildService(TtsPlaybackService::class.java).create()
        try {
            val id = "12345678901234567890"
            val active = Book(id, "Active copy", "", File(app.filesDir, "books/$id").path, null, emptyList(), 1)
                .copy(ttsChapterIndex = 0, ttsSentenceIndex = 7)
            val previous = active.copy(
                extractedDir = File(app.filesDir, "sync/profiles/" + "1".repeat(64) + "/books/$id").path,
                ttsSentenceIndex = 2
            )
            shadowOf(app).clearStartedServices()
            TtsPlaybackController.startStandby(app, active, 0)
            controller.get().onStartCommand(shadowOf(app).nextStartedService, 0, 1)
            val standby = TtsPlaybackController.state.value
            assertEquals(active.id, standby.bookId)
            assertEquals(7, standby.sentenceIndex)
            assertFalse(standby.isPlaying)

            TtsPlaybackController.playOfflineChapter(app, previous, 0)
            controller.get().onStartCommand(shadowOf(app).nextStartedService, 0, 2)
            assertEquals(standby, TtsPlaybackController.state.value)

            TtsPlaybackController.startStandby(app, previous, 0)
            controller.get().onStartCommand(shadowOf(app).nextStartedService, 0, 3)
            assertEquals(standby, TtsPlaybackController.state.value)
        } finally {
            controller.destroy()
        }
    }
}
