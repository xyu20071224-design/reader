package com.linguareader.app.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import com.linguareader.app.components.ExpandableSettingsSection
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.MutableState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.linguareader.app.R
import com.linguareader.app.UiTags
import com.linguareader.app.components.LinguaSheet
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
    moreSettingsExpanded: MutableState<Boolean>? = null,
    onSelectTheme: (ReaderTheme) -> Unit = { onChange(preferences.copy(theme = it)) },
    onDismiss: () -> Unit
) {
    LinguaSheet(
        onDismiss = onDismiss,
        contentArrangement = Arrangement.Top
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.ui_reader_typography_title), modifier = Modifier.weight(1f),
                style = LocalDesignTokens.current.typography.title, fontWeight = FontWeight.Bold)
            IconButton(onClick = onDismiss) {
                Icon(Icons.Default.Close, stringResource(R.string.common_cancel), tint = LocalDesignTokens.current.colors.inkSoft)
            }
        }
        Spacer(Modifier.height(LocalDesignTokens.current.spacing.s))
        ReaderSettingsBody(
            preferences = preferences,
            reviewPace = reviewPace,
            onOpenReviewSettings = onOpenReviewSettings,
            onOpenListeningSettings = onOpenListeningSettings,
            onOpenBookVoices = onOpenBookVoices,
            scrollState = scrollState,
            moreSettingsExpanded = moreSettingsExpanded,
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
    moreSettingsExpanded: MutableState<Boolean>? = null,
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
        ExpandableSettingsSection(
            title = stringResource(R.string.ui_reader_more_settings),
            expandedState = moreSettingsExpanded
        ) {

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

    val previewColor = Color(android.graphics.Color.parseColor(preferences.theme.foreground))
    val previewBackground = if (preferences.theme == ReaderTheme.PAPER) t.colors.paperDeep else Color(android.graphics.Color.parseColor(preferences.theme.background))
    val nativeFamily = when (preferences.fontFamily) {
        ReaderFont.SERIF -> "serif"
        ReaderFont.SANS -> "sans-serif"
        ReaderFont.MONO -> "monospace"
        ReaderFont.CONDENSED -> "sans-serif-condensed"
        ReaderFont.CURSIVE -> "cursive"
    }
    val previewFont = remember(nativeFamily) { FontFamily(android.graphics.Typeface.create(nativeFamily, android.graphics.Typeface.NORMAL)) }
    Column(Modifier.fillMaxWidth().background(previewBackground, RoundedCornerShape(14.dp))
        .padding(t.spacing.m)) {
        Text(stringResource(R.string.ui_reader_preview_label), style = t.typography.label,
            color = previewColor.copy(alpha = .65f))
        Text(stringResource(R.string.ui_reader_preview_text), color = previewColor,
            fontFamily = previewFont, fontSize = (16 * fontSize / 100).sp,
            lineHeight = (16 * fontSize / 100 * lineHeight).sp)
    }
    Spacer(Modifier.height(t.spacing.m))
    TypographyValueRow(stringResource(R.string.ui_reader_size_label), "${fontSize.roundToInt()}%")
    ReaderTypographySlider(value = fontSize, onValueChange = {
        fontSize = it
        onChange(preferences.copy(fontPercent = it.roundToInt()))
    }, valueRange = 80f..150f, steps = 6)
    TypographyEndpoints("Aa", "Aa")
    Spacer(Modifier.height(t.spacing.s))
    TypographyValueRow(stringResource(R.string.ui_reader_line_label), "%.1f".format(lineHeight))
    ReaderTypographySlider(value = lineHeight, onValueChange = {
        lineHeight = it
        onChange(preferences.copy(lineHeight = it))
    }, valueRange = 1.2f..2.2f, steps = 4)
    TypographyEndpoints(stringResource(R.string.ui_reader_tight), stringResource(R.string.ui_reader_loose))
    Spacer(Modifier.height(t.spacing.s))
    SheetDivider()
    Spacer(Modifier.height(t.spacing.s))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.ui_reader_theme_label), style = t.typography.body,
            fontWeight = FontWeight.SemiBold, color = t.colors.ink, modifier = Modifier.weight(1f))
        Text(stringResource(R.string.ui_reader_all_books), style = t.typography.label, color = t.colors.inkSoft)
    }
    Spacer(Modifier.height(t.spacing.s))
    if (lantern?.appearance?.mode != null) {
        SettingRow(title = stringResource(R.string.appearance_lantern_reader_artwork),
            subtitle = stringResource(R.string.appearance_lantern_library),
            checked = lantern.appearance.readerArtwork, onCheckedChange = lantern::showReaderArtwork)
    } else {
        ReaderTheme.entries.chunked(5).forEach { themes ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                themes.forEach { theme ->
                    val selected = theme == preferences.theme
                    Column(Modifier.weight(1f).heightIn(min = 56.dp)
                        .selectable(selected, role = Role.RadioButton, onClick = { onSelectTheme(theme) }),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(32.dp).background(Color(android.graphics.Color.parseColor(theme.background)), CircleShape)
                            .border(if (selected) 2.dp else 1.dp,
                                if (selected) t.colors.accent else t.colors.outline, CircleShape),
                            contentAlignment = Alignment.Center) {
                            if (selected) Icon(Icons.Default.Check, null, Modifier.size(18.dp),
                                tint = Color(android.graphics.Color.parseColor(theme.foreground)))
                        }
                        Text(stringResource(theme.labelRes.resolve()), style = t.typography.label,
                            color = if (selected) t.colors.accent else t.colors.inkSoft,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
                    }
                }
                repeat(5 - themes.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
    Spacer(Modifier.height(t.spacing.s))
    Text(stringResource(R.string.reader_font_label), style = t.typography.body, fontWeight = FontWeight.SemiBold, color = t.colors.ink)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ReaderFont.entries.forEach { font ->
            FilterChip(selected = font == preferences.fontFamily,
                onClick = { onChange(preferences.copy(fontFamily = font)) },
                label = { Text(stringResource(font.labelRes.resolve()), style = t.typography.caption) },
                leadingIcon = if (font == preferences.fontFamily) {
                    { Icon(Icons.Default.Check, null, Modifier.size(14.dp)) }
                } else null,
                shape = t.pillShape,
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = t.colors.paper, labelColor = t.colors.accent,
                    selectedContainerColor = t.colors.accentSoft, selectedLabelColor = t.colors.accentDeep,
                    selectedLeadingIconColor = t.colors.accentDeep))
        }
    }
    Row(Modifier.fillMaxWidth().padding(vertical = t.spacing.s), horizontalArrangement = Arrangement.Center) {
        Text(stringResource(R.string.ui_reader_immediate), style = t.typography.caption, color = t.colors.inkSoft)
    }
}

@Composable
private fun TypographyValueRow(label: String, value: String) {
    val t = LocalDesignTokens.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = t.typography.body, color = t.colors.ink)
        Text(value, style = t.typography.body, fontWeight = FontWeight.SemiBold, color = t.colors.accent)
    }
}

@Composable
private fun TypographyEndpoints(start: String, end: String) {
    val t = LocalDesignTokens.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(start, style = t.typography.label, color = t.colors.inkSoft)
        Text(end, style = t.typography.label, color = t.colors.inkSoft)
    }
}
/** Keep Material slider gestures, keyboard and TalkBack semantics with a quiet paper-style track. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReaderTypographySlider(value: Float, onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>, steps: Int) {
    val t = LocalDesignTokens.current
    Slider(value = value, onValueChange = onValueChange, valueRange = valueRange, steps = steps,
        thumb = {
            Box(Modifier.size(16.dp).background(t.colors.paper, CircleShape)
                .border(2.dp, t.colors.accent, CircleShape))
        },
        track = { state ->
            val fraction = ((state.value - valueRange.start) / (valueRange.endInclusive - valueRange.start)).coerceIn(0f, 1f)
            Box(Modifier.fillMaxWidth().height(3.dp).background(t.colors.outline, CircleShape)) {
                Box(Modifier.fillMaxWidth(fraction).height(3.dp).background(t.colors.accent, CircleShape))
            }
        })
}