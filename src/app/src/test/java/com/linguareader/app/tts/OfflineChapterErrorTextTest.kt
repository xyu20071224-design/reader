package com.linguareader.app.tts

import android.content.Context
import android.text.format.Formatter
import androidx.test.core.app.ApplicationProvider
import com.linguareader.app.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

/** F7：离线章节失败原因按异常类型映射到中英文资源，未知异常不回显英文底层消息。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OfflineChapterErrorTextTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun text(error: Throwable) = offlineChapterErrorText(context, error)

    @Test fun spaceQuotaAndStorageFailuresUseTheirOwnLocalizedText() {
        val bytes = 12_345L
        assertEquals(
            context.getString(R.string.offline_chapter_space, Formatter.formatFileSize(context, bytes)),
            text(SavedTtsSpaceException(bytes))
        )
        assertEquals(
            context.getString(R.string.offline_chapter_quota_full),
            text(SavedTtsSpaceException(0, quotaExceeded = true))
        )
        assertEquals(context.getString(R.string.offline_chapter_storage_full), text(SavedTtsSpaceException(0)))
    }

    @Test fun typedOfflineFailuresMapToLocalizedMessages() {
        assertEquals(context.getString(R.string.offline_chapter_voice_changed), text(SavedVoiceChangedException()))
        assertEquals(
            context.getString(R.string.offline_chapter_voice_unavailable),
            text(PackVoiceUnavailableException(PackVoiceUnavailableReason.MISSING_SAMPLE))
        )
        assertEquals(context.getString(R.string.offline_chapter_no_speech), text(SavedTtsNoSpeechException()))
        val notice = "这本书的版本已经改变，请重新选择章节。"
        assertEquals(notice, text(OfflineChapterNoticeException(notice)))
        assertEquals(
            context.getString(R.string.offline_chapter_generation_error),
            text(OfflineChapterNoticeException("  "))
        )
    }

    @Test fun unknownEnglishErrorsNeverLeakIntoTheUi() {
        val generic = context.getString(R.string.offline_chapter_generation_error)
        val rawMessages = listOf(
            "Chapter has no speech",
            "Unreadable audio segment",
            "upstream internal detail",
            "HTTP 503",
            "Offline chapter was removed"
        )
        val errors = listOf(
            IOException("Chapter has no speech"),
            IOException("Unreadable audio segment"),
            IllegalStateException("合成失败（HTTP 503）：upstream internal detail"),
            RuntimeException("Offline chapter was removed")
        )
        for (error in errors) {
            val message = text(error)
            assertEquals(generic, message)
            for (raw in rawMessages) {
                assertFalse("不应把底层消息原样显示：$message", message.contains(raw))
            }
        }
    }
}
