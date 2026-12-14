package com.linguareader.app

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.linguareader.app.data.Book
import com.linguareader.app.packs.PackUiState
import com.linguareader.app.skin.provideLinguaTheme
import com.linguareader.app.tts.OfflineChapterItem
import com.linguareader.app.tts.OfflineChapterStatus
import com.linguareader.shared.data.Chapter
import com.linguareader.shared.ui.skin.SkinBuiltIns
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * F5：资源页（浏览/管理两种模式）的选章入口与离线章节状态摘要。
 *
 * 只渲染 [PacksContent] 内容体与 [OfflineChapterSummary]，不依赖 ModalBottomSheet 的 Window；
 * 选书对话框沿用真实 [ChapterCacheBookPicker]（Robolectric 可渲染 AlertDialog）。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-mdpi")
class OfflineChapterResourceEntryTest {
    @get:Rule val compose = createComposeRule()
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun item(
        index: Int,
        status: OfflineChapterStatus,
        canPlay: Boolean = false,
        bookId: String = "book-1"
    ) = OfflineChapterItem(
        bookId = bookId,
        bookTitle = "Book",
        chapterIndex = index,
        chapterTitle = "Chapter ${index + 1}",
        status = status,
        canPlay = canPlay
    )

    private fun book(id: String, title: String) = Book(
        id = id,
        title = title,
        author = "",
        extractedDir = "",
        coverRelativePath = null,
        chapters = listOf(Chapter("Opening", "1.html")),
        addedAt = 0L
    )

    private fun setThemedContent(content: @Composable () -> Unit) {
        compose.setContent {
            provideLinguaTheme(SkinBuiltIns.light) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) { content() }
            }
        }
    }

    private fun packsContent(
        browsing: Boolean,
        offlineChapterEntry: @Composable () -> Unit
    ) {
        setThemedContent {
            PacksContent(
                state = PackUiState(),
                onInstallClick = {},
                onSetActiveDictionary = {},
                onVerify = {},
                onUninstallRequest = {},
                onCleanResiduals = {},
                onLoadRemotePacks = {},
                onInstallRemotePack = {},
                browsing = browsing,
                offlineChapterEntry = offlineChapterEntry
            )
        }
    }

    @Test fun offlineChapterCountsCoversReadyActiveFailedPartialAndEmpty() {
        assertEquals(OfflineChapterCounts(0, 0, 0, 0), offlineChapterCounts(emptyList()))

        val counts = offlineChapterCounts(listOf(
            item(0, OfflineChapterStatus.READY),
            item(1, OfflineChapterStatus.READY, canPlay = true),
            item(2, OfflineChapterStatus.PARTIAL, canPlay = true),
            item(3, OfflineChapterStatus.PARTIAL),
            item(4, OfflineChapterStatus.QUEUED),
            item(5, OfflineChapterStatus.RUNNING),
            item(6, OfflineChapterStatus.FAILED)
        ))
        // READY 与 canPlay 重叠只算一次；已有可播放版本的 PARTIAL 算 ready，不算 partial。
        assertEquals(OfflineChapterCounts(ready = 3, active = 2, failed = 1, partial = 1), counts)

        // 已有旧录音可播放、但同时排队重建或失败的章节仍同时进入对应状态计数。
        assertEquals(OfflineChapterCounts(ready = 1, active = 1, failed = 0, partial = 0),
            offlineChapterCounts(listOf(item(0, OfflineChapterStatus.QUEUED, canPlay = true))))
        assertEquals(OfflineChapterCounts(ready = 1, active = 0, failed = 1, partial = 0),
            offlineChapterCounts(listOf(item(0, OfflineChapterStatus.FAILED, canPlay = true))))
    }

    @Test fun needsAttentionIgnoresReadyOnlyEntries() {
        assertEquals(false, offlineChapterNeedsAttention(OfflineChapterCounts(ready = 3, active = 0, failed = 0, partial = 0)))
        assertEquals(true, offlineChapterNeedsAttention(OfflineChapterCounts(ready = 1, active = 1, failed = 0, partial = 0)))
        assertEquals(true, offlineChapterNeedsAttention(OfflineChapterCounts(ready = 0, active = 0, failed = 1, partial = 0)))
        assertEquals(true, offlineChapterNeedsAttention(OfflineChapterCounts(ready = 0, active = 0, failed = 0, partial = 1)))
    }

    @Test fun browsingPacksContentShowsChapterPickerAndOfflineSummary() {
        val first = book("first", "First book")
        val second = book("second", "Second book")
        val selected = mutableListOf<String>()
        var summaryOpens = 0
        val entries = listOf(
            item(0, OfflineChapterStatus.READY, canPlay = true),
            item(1, OfflineChapterStatus.RUNNING)
        )
        packsContent(browsing = true) {
            ChapterCacheBookPicker(listOf(first, second)) { selected += it.id }
            OfflineChapterSummary(entries, onOpen = { summaryOpens++ })
        }

        compose.onNodeWithText(context.getString(R.string.offline_chapter_select)).assertIsDisplayed().performClick()
        compose.onNodeWithText(first.title).performClick()
        compose.runOnIdle { assertEquals(listOf(first.id), selected) }

        val expected = listOf(
            context.getString(R.string.offline_chapter_summary_ready, 1),
            context.getString(R.string.offline_chapter_summary_active, 1)
        ).joinToString(" · ")
        compose.onNodeWithText(expected).assertIsDisplayed()
        compose.onNodeWithTag("offline-chapter-summary").assertIsDisplayed()
        compose.onNodeWithTag("offline-chapter-summary-open").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, summaryOpens) }
    }

    @Test fun managePacksContentAlsoShowsChapterPickerAndOfflineSummary() {
        val first = book("first", "First book")
        var summaryOpens = 0
        val entries = listOf(item(0, OfflineChapterStatus.FAILED))
        packsContent(browsing = false) {
            ChapterCacheBookPicker(listOf(first)) {}
            OfflineChapterSummary(entries, onOpen = { summaryOpens++ })
        }

        compose.onNodeWithText(context.getString(R.string.offline_chapter_select)).assertIsDisplayed()
        compose.onNodeWithTag("offline-chapter-summary").assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.offline_chapter_summary_failed, 1)).assertIsDisplayed()
        compose.onNodeWithTag("offline-chapter-summary-open").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, summaryOpens) }
    }

    @Test fun summaryComponentRendersReadyOnlyAndOpens() {
        var opens = 0
        setThemedContent {
            OfflineChapterSummary(listOf(item(0, OfflineChapterStatus.READY, canPlay = true)), onOpen = { opens++ })
        }
        compose.onNodeWithTag("offline-chapter-summary").assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.offline_chapter_library)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.offline_chapter_summary_ready, 1)).assertIsDisplayed()
        compose.onNodeWithTag("offline-chapter-summary-open").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, opens) }
    }

    @Test fun summaryComponentFormatsActiveFailedAndPartialInOrder() {
        val entries = listOf(
            item(0, OfflineChapterStatus.READY, canPlay = true),
            item(1, OfflineChapterStatus.QUEUED),
            item(2, OfflineChapterStatus.RUNNING),
            item(3, OfflineChapterStatus.FAILED),
            item(4, OfflineChapterStatus.PARTIAL)
        )
        setThemedContent { OfflineChapterSummary(entries, onOpen = {}) }
        val expected = listOf(
            context.getString(R.string.offline_chapter_summary_ready, 1),
            context.getString(R.string.offline_chapter_summary_active, 2),
            context.getString(R.string.offline_chapter_summary_failed, 1),
            context.getString(R.string.offline_chapter_summary_partial, 1)
        ).joinToString(" · ")
        compose.onNodeWithText(expected).assertIsDisplayed()
    }

    @Test fun summaryComponentRendersNothingWhenEmpty() {
        setThemedContent { OfflineChapterSummary(emptyList(), onOpen = {}) }
        compose.onNodeWithTag("offline-chapter-summary").assertDoesNotExist()
        compose.onNodeWithTag("offline-chapter-summary-open").assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.offline_chapter_library)).assertDoesNotExist()
    }
}
