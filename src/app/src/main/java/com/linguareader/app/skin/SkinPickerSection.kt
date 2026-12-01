package com.linguareader.app.skin

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.linguareader.app.R
import com.linguareader.app.components.ExpandableSettingsSection
import com.linguareader.app.components.SectionHeader
import com.linguareader.app.components.SecondaryButton
import com.linguareader.shared.ui.skin.SkinBuiltIns
import com.linguareader.shared.ui.skin.SkinOrigin
import com.linguareader.shared.ui.skin.SkinSpec

@Composable
internal fun SkinPickerSection(
    builtIns: List<SkinSpec> = SkinBuiltIns.all,
    selectedId: String?,
    customSkin: SkinSpec?,
    onSelectBuiltIn: (String) -> Unit,
    onSelectAuto: () -> Unit,
    onSelectCustom: () -> Unit,
    onPickImage: () -> Unit,
    onRemoveCustom: () -> Unit
) {
    val t = LocalDesignTokens.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(t.spacing.m)
    ) {
        SectionHeader(text = stringResource(R.string.skin_section_title))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(t.spacing.s)) {
            SkinChoice(
                label = stringResource(R.string.skin_follow_auto),
                selected = selectedId == null,
                onClick = onSelectAuto
            )
            builtIns.forEach { skin ->
                val label = when (skin.id) {
                    SkinBuiltIns.light.id -> stringResource(R.string.skin_day)
                    SkinBuiltIns.dark.id -> stringResource(R.string.reader_theme_dark)
                    SkinBuiltIns.amoled.id -> stringResource(R.string.reader_theme_amoled)
                    else -> skin.name
                }
                SkinChoice(label, selectedId == skin.id, { onSelectBuiltIn(skin.id) }, skin)
            }
            if (customSkin != null) {
                SkinChoice(customSkin.name, selectedId == customSkin.id, onSelectCustom, customSkin)
            }
        }
        if (selectedId == null) {
            Text(stringResource(R.string.skin_follow_hint),
                style = t.typography.caption, color = t.colors.inkSoft)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(t.spacing.s),
            verticalArrangement = Arrangement.spacedBy(t.spacing.s)) {
            SecondaryButton(
                text = stringResource(if (customSkin == null) R.string.skin_pick_image else R.string.skin_replace_image),
                onClick = onPickImage
            )
            if (customSkin != null) {
                SecondaryButton(text = stringResource(R.string.skin_remove_custom), onClick = onRemoveCustom)
            }
        }
        ExpandableSettingsSection(title = stringResource(R.string.settings_image_tips)) {
            Text(stringResource(R.string.skin_custom_hint),
                style = t.typography.caption, color = t.colors.inkSoft)
        }
    }
}

@Composable
private fun SkinChoice(label: String, selected: Boolean, onClick: () -> Unit, skin: SkinSpec? = null) {
    val t = LocalDesignTokens.current
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = {
            if (selected || skin == null) {
                Icon(
                    imageVector = if (selected) Icons.Default.Check else Icons.Default.BrightnessAuto,
                    contentDescription = null,
                    modifier = Modifier.size(t.spacing.l)
                )
            } else {
                Box(
                    modifier = Modifier.size(t.spacing.l).clip(CircleShape)
                        .background(Color(skin.colors.paper))
                        .border(t.hairline, t.colors.inkFaint, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Box(Modifier.size(t.spacing.s).clip(CircleShape)
                        .background(Brush.linearGradient(listOf(Color(skin.colors.ink), Color(skin.colors.accent)))))
                }
            }
        }
    )
}

/** 是否为「图片生成的皮肤」（设置页据此显示来源说明）。 */
internal fun SkinSpec.isFromImage(): Boolean = origin == SkinOrigin.IMAGE
