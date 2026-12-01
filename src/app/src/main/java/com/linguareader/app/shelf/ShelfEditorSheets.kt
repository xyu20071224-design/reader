package com.linguareader.app.shelf

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.linguareader.app.MultiVoiceSection
import com.linguareader.app.components.LinguaSheet
import com.linguareader.app.data.Book
import com.linguareader.app.tts.CloudTtsSettings
import com.linguareader.app.tts.TtsPlaybackController

/**
 * 该书的多角色/角色管理弹层（方向 A）：书卡「角色」入口打开，复用 [MultiVoiceSection]。
 *
 * 设置独立加载与保存（不与听书设置弹层抢占状态）。
 *
 * ⚠️ **滚动必须由内容体自己拥有**：`LinguaSheet` 的内容槽只是普通 Column，不给滚动，
 * 而 `MultiVoiceSection` 在手机上远超一屏。迁移前是 `ModalBottomSheet` 里手写
 * `verticalScroll` —— 换容器时最容易把它一起删掉（PacksSheet 就踩过这个坑）。
 */
@Composable
internal fun ShelfRosterSheet(
    book: Book,
    books: List<Book>,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    // 外壳换成统一弹层 LinguaSheet（纸色 / 圆角 / 拖柄 / 底部留白一并统一）。
    LinguaSheet(onDismiss = onDismiss, contentArrangement = Arrangement.Top) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
        ) {
            var settings by remember(book.id) {
                mutableStateOf(CloudTtsSettings.load(context))
            }
            MultiVoiceSection(
                settings = settings,
                onSettingsChange = { next ->
                    settings = next
                    CloudTtsSettings.save(context, next)
                    TtsPlaybackController.onCloudSettingsChanged(context)
                },
                books = books,
                preselectedBook = book
            )
        }
    }
}
