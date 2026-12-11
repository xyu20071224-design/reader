package com.linguareader.app.shelf

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Group
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
    onDismiss: () -> Unit,
    onOpenListeningSettings: () -> Unit
) {
    val context = LocalContext.current
    var voiceSettings by remember(context) { mutableStateOf(CloudTtsSettings.load(context)) }
    DisposableEffect(context) {
        val prefs = context.getSharedPreferences(CloudTtsSettings.PREFS, Context.MODE_PRIVATE)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            voiceSettings = CloudTtsSettings.load(context)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    // 外壳换成统一弹层 LinguaSheet（纸色 / 圆角 / 拖柄 / 底部留白一并统一）。
    LinguaSheet(onDismiss = onDismiss, contentArrangement = Arrangement.Top) {
        Column(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.7f)
                .verticalScroll(rememberScrollState())
        ) {
            val t = com.linguareader.app.skin.LocalDesignTokens.current
            com.linguareader.app.BookPanelHeader(androidx.compose.ui.res.stringResource(com.linguareader.app.R.string.book_voice_settings), onDismiss, androidx.compose.material.icons.Icons.Default.Group)
            androidx.compose.material3.Text(book.title, style = t.typography.title.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Serif, fontWeight = androidx.compose.ui.text.font.FontWeight.Normal))
            androidx.compose.foundation.layout.Spacer(Modifier.height(t.spacing.s))
            androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(com.linguareader.app.R.string.ui_book_voices_hint), style = t.typography.caption, color = t.colors.inkSoft)
            MultiVoiceSection(
                settings = voiceSettings,
                preselectedBook = book,
                onOpenListeningSettings = onOpenListeningSettings
            )
        }
    }
}
