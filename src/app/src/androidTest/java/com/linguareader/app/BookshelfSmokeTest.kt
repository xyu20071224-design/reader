package com.linguareader.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test

class BookshelfSmokeTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private fun text(id: Int) = composeRule.activity.getString(id)

    @Test
    fun bookshelfOffersEpubImport() {
        dismissLaunchPromptIfShown()
        // 书架顶栏只放书/词计数、不放应用名，
        // 空书架才是「书架已就绪」的可见标志。
        composeRule.onNodeWithText(text(R.string.shelf_empty_title)).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(text(R.string.shelf_import)).assertIsDisplayed()
    }

    @Test
    fun bookshelfCanOpenVocabulary() {
        dismissLaunchPromptIfShown()
        composeRule.onNodeWithContentDescription(text(R.string.shelf_vocabulary)).performClick()

        composeRule.onNodeWithText(text(R.string.vocab_title)).assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.common_review)).assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.vocab_export)).assertIsDisplayed()
    }

    /**
     * 关掉启动问候 / 版本更新弹窗。
     *
     * 弹窗晚于 Activity 出现（首启要算问候时段、更新提示要读版本号），只做一次
     * `waitForIdle()` 后立刻探测会漏掉它，之后弹窗仍盖在书架上、断言随设备快慢
     * 时红时绿（PKB110 / Android 16 上实测到）。这里改成有界的「等弹窗出现再关」。
     */
    private fun dismissLaunchPromptIfShown() {
        composeRule.waitForIdle()
        val buttons = listOf(text(R.string.launch_greeting_start), text(R.string.common_got_it))
        val emptyTitle = text(R.string.shelf_empty_title)
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            if (clickAnyIfPresent(buttons)) return
            if (composeRule.onAllNodesWithText(emptyTitle).fetchSemanticsNodes().isNotEmpty()) return
            Thread.sleep(50)
        }
        throw AssertionError("启动弹窗在 5s 内既没有出现、也没有消失")
    }

    private fun clickAnyIfPresent(labels: List<String>): Boolean {
        val hit = labels.firstOrNull {
            composeRule.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty()
        } ?: return false
        composeRule.onNodeWithText(hit).performClick()
        composeRule.waitForIdle()
        return true
    }
}
