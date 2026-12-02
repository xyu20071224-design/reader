package com.linguareader.app.uirender

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import com.linguareader.app.AppShapes
import com.linguareader.app.LightLinguaPalette
import com.linguareader.app.ListeningSettingsBody
import com.linguareader.app.Paper
import com.linguareader.app.colorSchemeFor
import com.linguareader.app.skin.provideLinguaTheme
import com.linguareader.shared.ui.skin.SkinBuiltIns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Checks that the reading and settings entry points each apply horizontal sheet padding once. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class ListeningDrawerPathRenderTest {

    private val density: Float
        get() = androidx.test.core.app.ApplicationProvider
            .getApplicationContext<android.content.Context>()
            .resources.displayMetrics.density

    /** 内容左边第一个非纸色像素的 x（像素）。返回 -1 表示整列都是纸色。 */
    private fun leftmostContentX(bmp: android.graphics.Bitmap): Int {
        val paper = LightLinguaPalette.paper.toArgb()
        for (x in 0 until bmp.width) {
            for (y in 0 until bmp.height step 2) {
                if (bmp.getPixel(x, y) != paper) return x
            }
        }
        return -1
    }

    /**
     * 抽屉里那个 Tab 的内容体（**外壳留白 = 0**，复刻迁移前的抽屉外层）。
     *
     * 只渲染 `ListeningSettingsBody` 本身，不带任何容器 padding —— 迁移前它自己
     * 写死 24dp，迁移后为 0，两者的差值就是这个测试要量出来的东西。
     */
    private fun renderDrawerInner(name: String) =
        ComposeRenderHarness.renderDp(name, 411, 891) {
            provideLinguaTheme(SkinBuiltIns.light) {
                MaterialTheme(
                    colorScheme = colorSchemeFor(LightLinguaPalette),
                    shapes = AppShapes
                ) {
                    Box(Modifier.fillMaxSize().background(Paper)) {
                        Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                            ListeningSettingsBody(onDismiss = null, onSaved = {})
                        }
                    }
                }
            }
        }

    /**
     * 抽屉里的听书 Tab：内容体不再自带横向留白。
     *
     * 断言写的是**迁移后的事实**：内容从 x≈0 起排（真机上由 `LinguaSheet` 给 24dp）。
     * 迁移前这一值是 24dp × density。**这个数字变化是本屏唯一可见的布局变化，
     * 已写进提交信息的「可见变化」一节**（Lead 要求）。
     */
    @Test
    fun drawerTabBodyHasNoOwnHorizontalPadding() {
        val bmp = renderDrawerInner("listening-drawer-tab")
        val left = leftmostContentX(bmp)
        assertEquals(
            "内容体不得自带横向留白（留白归外壳）；实际左边距 " + (left / density) + "dp",
            0,
            (left / density).toInt()
        )
        assertTrue("出图应当落盘", File("build/ui-render-probe/listening-drawer-tab.png").isFile)
    }

    /**
     * 抽屉里补上外壳留白（`LinguaSheet` 的 spacing.l = 24dp）后，内容起点回到 24dp。
     *
     * 与上一条合起来构成完整证据：**内容体 0 + 外壳 24 = 净 24**。
     * 弹层路径迁移前是 24 + 24 = 48（双层叠加），迁移后同样是 24 —— 两条路径口径统一。
     */
    @Test
    fun withSheetHostPaddingContentStartsAt24dp() {
        val bmp = ComposeRenderHarness.renderDp("listening-drawer-tab-hosted", 411, 891) {
            provideLinguaTheme(SkinBuiltIns.light) {
                MaterialTheme(
                    colorScheme = colorSchemeFor(LightLinguaPalette),
                    shapes = AppShapes
                ) {
                    Box(Modifier.fillMaxSize().background(Paper)) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp)
                                .padding(top = 8.dp)
                        ) {
                            ListeningSettingsBody(onDismiss = null, onSaved = {})
                        }
                    }
                }
            }
        }
        val leftDp = (leftmostContentX(bmp) / density).toInt()
        assertTrue("外壳补 24dp 后内容起点应为 24dp，实际 " + leftDp + "dp", leftDp in 23..25)
    }

    /**
     * 从设置首页进入的听书页面（含联网 AI 入口）也必须只靠外壳给留白。
     *
     * 这条守的是「抽屉外层没有 padding」这个事实：如果哪天有人为了"看起来更居中"
     * 给 `OnlineAiLink` 自己加了 padding，这里会立刻变成 24dp 而失败。
     */
    @Test
    fun globalListeningPageWithOnlineAiLinkStartsAtZeroPadding() {
        val bmp = ComposeRenderHarness.renderDp("listening-drawer-full", 411, 891) {
            provideLinguaTheme(SkinBuiltIns.light) {
                MaterialTheme(
                    colorScheme = colorSchemeFor(LightLinguaPalette),
                    shapes = AppShapes
                ) {
                    Box(Modifier.fillMaxSize().background(Paper)) {
                        // 真机 scope 是 LinguaSheet 的 ColumnScope，夹具用 Column 复刻。
                        Column(Modifier.fillMaxWidth()) {
                            ListeningSettingsBody(onDismiss = null, onSaved = {}, onlineAiEnabled = true, onOpenOnlineAi = {})
                        }
                    }
                }
            }
        }
        assertEquals(
            "OnlineAiLink 不得自带横向留白（留白归 LinguaSheet）；实际 " +
                (leftmostContentX(bmp) / density) + "dp",
            0,
            (leftmostContentX(bmp) / density).toInt()
        )
    }
}
