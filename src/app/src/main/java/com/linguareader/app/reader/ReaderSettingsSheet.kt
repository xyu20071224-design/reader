package com.linguareader.app.reader

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.linguareader.app.R
import com.linguareader.app.ReaderThemePicker
import com.linguareader.app.UiTags
import com.linguareader.app.components.LinguaSheet
import com.linguareader.app.components.LinguaTextButton
import com.linguareader.app.components.SectionHeader
import com.linguareader.app.components.SettingRow
import com.linguareader.app.components.SheetDivider
import com.linguareader.app.data.ReaderFont
import com.linguareader.app.data.ReaderPreferences
import com.linguareader.app.data.ReaderTheme
import com.linguareader.app.data.ReviewPace
import com.linguareader.app.res.resolve
import com.linguareader.app.skin.LocalDesignTokens
import com.linguareader.app.skin.LocalLanternAppearance
import kotlin.math.roundToInt

/**
 * 阅读设置弹层（字号 / 行距 / 阅读主题 / 字体 + 两个二级入口）。
 *
 * ## 职责
 *
 * 把用户的排版偏好写回 `ReaderPreferences`。**没有「确定」按钮**：拖动 Slider 即写盘，
 * 由调用方的 [onChange] 落到 SharedPreferences 并重排正文 —— 这是既有交互，不是遗漏。
 *
 * ## 依赖的外部状态
 *
 * - [preferences]：当前排版偏好（字号百分比 / 行距倍数 / 主题 / 字体）；
 * - [reviewPace]：**只读**，用于在「复习节奏」那一行显示当前档位名；
 * - 四个回调：偏好变更、两个二级入口、关闭。
 *
 * 不读 `ReaderOverlays`、不碰 `ReaderController`、不参与 WebView 协议与 TTS 高亮。
 * 真正改变正文的是 `ReaderScreen.persistPreferences()`（写 prefs + `controller.applyPreferences`
 * + 通知外壳换色），那三步**全部留在 `ReaderScreen`**。
 *
 * ## 为什么可以独立
 *
 * 它只做「把用户的选择翻译成一个 `ReaderPreferences` 值」这一件事。外壳换成 [LinguaSheet]
 * 之后，调用点只剩 `if (overlays.settings) { ReaderSettingsSheet(...) }`。
 *
 * @param preferences 当前排版偏好
 * @param reviewPace 当前复习节奏（仅用于显示档位名）
 * @param onOpenReviewSettings 进入「复习节奏」设置
 * @param onOpenListeningSettings 进入「听书设置」
 * @param onChange 偏好变更（拖动即写盘）
 * @param onDismiss 关闭弹层
 */
@Composable
internal fun ReaderSettingsSheet(
    preferences: ReaderPreferences,
    reviewPace: ReviewPace,
    onOpenReviewSettings: () -> Unit,
    onOpenListeningSettings: () -> Unit,
    onChange: (ReaderPreferences) -> Unit,
    onOpenBookVoices: (() -> Unit)? = null,
    scrollState: ScrollState = rememberScrollState(),
    onSelectTheme: (ReaderTheme) -> Unit = { onChange(preferences.copy(theme = it)) },
    onDismiss: () -> Unit
) {
    LinguaSheet(
        onDismiss = onDismiss,
        title = stringResource(R.string.reader_settings_title),
        contentArrangement = Arrangement.Top
    ) {
        ReaderSettingsBody(
            preferences = preferences,
            reviewPace = reviewPace,
            onOpenReviewSettings = onOpenReviewSettings,
            onOpenListeningSettings = onOpenListeningSettings,
            onOpenBookVoices = onOpenBookVoices,
            scrollState = scrollState,
            onChange = onChange,
            onSelectTheme = onSelectTheme
        )
    }
}

/** 共用正文排版控件，书内另附复习、听书和本书角色入口。 */
@Composable
internal fun ReaderSettingsBody(
    preferences: ReaderPreferences,
    reviewPace: ReviewPace,
    onOpenReviewSettings: () -> Unit,
    onOpenListeningSettings: () -> Unit,
    onChange: (ReaderPreferences) -> Unit,
    onOpenBookVoices: (() -> Unit)? = null,
    scrollState: ScrollState = rememberScrollState(),
    modifier: Modifier = Modifier,
    onSelectTheme: (ReaderTheme) -> Unit = { onChange(preferences.copy(theme = it)) }
) {
    val t = LocalDesignTokens.current
    // READER_SETTINGS_SHEET 原本挂在 ModalBottomSheet 上（LinguaSheet 不收 modifier）；
    // 内容体是它的子树，语义查找照样命中。
    // 滚动容器在这里：这一屏在手机上会超出弹层可视高度，丢了它真机就拖不动。
    Column(
        modifier
            .fillMaxWidth()
            .verticalScroll(scrollState)
            .testTag(UiTags.READER_SETTINGS_SHEET)
    ) {
        ReaderTypographyControls(preferences, onChange, onSelectTheme)

        Spacer(Modifier.height(t.spacing.s))
        SheetDivider()
        // 整行（文字 + 右侧值/箭头）都是命中区：此前只有箭头按钮可点，
        // 真机两次点文字均无反应。
        SettingRow(
            title = stringResource(R.string.review_pace_section),
            onClick = onOpenReviewSettings,
            trailing = {
                Text(
                    text = "${stringResource(reviewPace.labelRes.resolve())} ›",
                    style = t.typography.caption,
                    color = t.colors.accent
                )
            }
        )
        SettingRow(
            title = stringResource(R.string.tts_settings_title),
            onClick = onOpenListeningSettings,
            trailing = {
                Text(text = "›", style = t.typography.caption, color = t.colors.accent)
            }
        )
        if (onOpenBookVoices != null) {
            SettingRow(title = stringResource(R.string.book_voice_settings), onClick = onOpenBookVoices)
        }
    }
}

@Composable
internal fun ReaderTypographyControls(
    preferences: ReaderPreferences,
    onChange: (ReaderPreferences) -> Unit,
    onSelectTheme: (ReaderTheme) -> Unit
) {
    val t = LocalDesignTokens.current
    val lantern = LocalLanternAppearance.current
    var fontSize by remember(preferences.fontPercent) {
        mutableFloatStateOf(preferences.fontPercent.toFloat())
    }
    var lineHeight by remember(preferences.lineHeight) { mutableFloatStateOf(preferences.lineHeight) }

    Text(
        text = stringResource(R.string.reader_font_size, fontSize.roundToInt()),
        style = t.typography.caption,
        color = t.colors.inkSoft
    )
    Spacer(Modifier.height(t.spacing.xs))
    Slider(
        value = fontSize,
        onValueChange = {
            fontSize = it
            onChange(preferences.copy(fontPercent = it.roundToInt()))
        },
        valueRange = 80f..150f,
        steps = 6,
        colors = SliderDefaults.colors(
            thumbColor = t.colors.accent,
            activeTrackColor = t.colors.accent,
            inactiveTrackColor = t.colors.paperDeep
        )
    )
    Text(
        text = stringResource(R.string.reader_line_height, "%.1f".format(lineHeight)),
        style = t.typography.caption,
        color = t.colors.inkSoft
    )
    Spacer(Modifier.height(t.spacing.xs))
    Slider(
        value = lineHeight,
        onValueChange = {
            lineHeight = it
            onChange(preferences.copy(lineHeight = it))
        },
        valueRange = 1.2f..2.2f,
        steps = 4,
        colors = SliderDefaults.colors(
            thumbColor = t.colors.accent,
            activeTrackColor = t.colors.accent,
            inactiveTrackColor = t.colors.paperDeep
        )
    )

    SectionHeader(text = stringResource(R.string.reader_theme_label))
    if (lantern?.appearance?.mode != null) {
        SettingRow(
            title = stringResource(R.string.appearance_lantern_reader_artwork),
            subtitle = stringResource(R.string.appearance_lantern_library),
            checked = lantern.appearance.readerArtwork,
            onCheckedChange = lantern::showReaderArtwork
        )
    } else {
        ReaderThemePicker(preferences.theme, onSelectTheme)
    }

    SectionHeader(text = stringResource(R.string.reader_font_label))
    // 五款字体横向可滚：窄屏放不下，滚动容器是内容体自己带的（不依赖外壳）。
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(t.spacing.xs)
    ) {
        ReaderFont.entries.forEach { font ->
            val fontLabel = stringResource(font.labelRes.resolve())
            val selected = font == preferences.fontFamily
            // 选中标记「●」本来就在 reader_font_selected 这条文案里，
            // 所以这里**不能**再加图标（会变成「● ✓ 字体」双标记）。
            LinguaTextButton(
                text = if (selected) {
                    stringResource(R.string.reader_font_selected, fontLabel)
                } else {
                    fontLabel
                },
                onClick = { onChange(preferences.copy(fontFamily = font)) }
            )
        }
    }
}
