package com.linguareader.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.linguareader.app.ai.AiProviderProfile
import com.linguareader.app.ai.AiSettings
import com.linguareader.app.components.ExpandableSettingsSection
import com.linguareader.app.components.LinguaSheet
import com.linguareader.app.components.PrimaryButton
import com.linguareader.app.components.SettingRow
import com.linguareader.app.skin.LocalDesignTokens
import com.linguareader.app.tts.CloudTtsSettings
import com.linguareader.app.tts.TtsPlaybackController
import kotlinx.coroutines.delay

/** All online translation and cloud narration entry points share this opt-in. */
@Composable
internal fun OnlineAiSettingsSheet(settings: AiSettings, onChange: (AiSettings) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    LinguaSheet(onDismiss = onDismiss) {
        SettingRow(
            title = stringResource(R.string.settings_online_ai),
            subtitle = stringResource(R.string.aidrawer_power_hint),
            checked = settings.powerEnabled,
            onCheckedChange = { enabled ->
                onChange(settings.copy(powerEnabled = enabled))
                val tts = CloudTtsSettings.load(context).copy(networkAiEnabled = enabled)
                CloudTtsSettings.save(context, tts)
                TtsPlaybackController.onCloudSettingsChanged(context)
            }
        )
    }
}

@Composable
internal fun TranslationSettingsSheet(
    settings: AiSettings,
    onChange: (AiSettings) -> Unit,
    onOpenOnlineAi: () -> Unit,
    onDismiss: () -> Unit
) {
    LinguaSheet(onDismiss = onDismiss, title = stringResource(R.string.settings_translation)) {
        AiTranslationSettingsBody(settings, onChange, settings.powerEnabled, onOpenOnlineAi)
    }
}

/**
 * 翻译设置（模型服务商）。服务商列表/编辑卡都是草稿态，
 * 统一走底部「保存」落盘并镜像生效服务商回旧字段；[enabled] 为 false 时
 * （总开关关闭）禁用所有联网字段。
 */
@Composable
internal fun AiTranslationSettingsBody(
    settings: AiSettings,
    onSave: (AiSettings) -> Unit,
    enabled: Boolean,
    onOpenOnlineAi: () -> Unit
) {
    val t = LocalDesignTokens.current
    val context = LocalContext.current
    var remoteEnabled by remember(settings.enabled) { mutableStateOf(settings.enabled) }
    var providers by remember(settings.providers) { mutableStateOf(settings.providers) }
    var activeId by remember(settings.activeProviderId) { mutableStateOf(settings.activeProviderId) }
    var editorDraft by remember { mutableStateOf<AiProviderProfile?>(null) }
    var editorIsNew by remember { mutableStateOf(false) }

    // 保存后必须有明确反馈：此前点「保存」界面毫无变化，用户会以为没响应。
    // 抽屉是独立窗口（全局 Snackbar 会被它遮住），所以确认信息放在行内。
    var savedNotice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(savedNotice) {
        if (savedNotice != null) {
            delay(3000)
            savedNotice = null
        }
    }
    // 「保存后会发生什么」文案（onClick 不是 @Composable 作用域，先取出来复用；
    // 编辑卡「保存即落盘」与底部大「保存」共用同一套持久化与提示）。
    val savedPowerOffText = stringResource(R.string.aidrawer_saved_power_off)
    val savedReadyText = stringResource(R.string.aidrawer_saved_ready)
    val savedLocalText = stringResource(R.string.aidrawer_saved_local)
    val savedOffText = stringResource(R.string.aidrawer_saved_off)

    // 用当前草稿（开关状态 + 服务商列表 + 生效项）构造完整 AiSettings 并写盘。
    // 编辑卡「保存」与底部「保存」都走这一处，保证退出重进后 Key 不丢。
    fun persistCurrent() {
        val updated = settings.copy(
            enabled = remoteEnabled,
            providers = providers,
            activeProviderId = activeId
        ).withActiveMirrored()
        onSave(updated)
        savedNotice = when {
            !enabled -> savedPowerOffText
            updated.remoteReady -> savedReadyText
            remoteEnabled -> savedLocalText
            else -> savedOffText
        }
    }

    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
        OnlineAiLink(enabled, onOpenOnlineAi)
        // 「联网语境翻译」开关行。总开关关闭时这一行必须置灰不可点（迁移前是
        // Switch(enabled = enabled)）；SettingRow 的 checked 槽不接受 enabled，
        // 因此走 trailing 槽自己画 —— 行高与配色仍由 SettingRow 统一。
        SettingRow(
            title = stringResource(R.string.aidrawer_remote_title),
            trailing = {
                Switch(
                    checked = remoteEnabled,
                    onCheckedChange = { remoteEnabled = it },
                    enabled = enabled,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = t.colors.onAccent,
                        checkedTrackColor = t.colors.accent,
                        checkedBorderColor = t.colors.accent,
                        uncheckedThumbColor = t.colors.inkSoft,
                        uncheckedTrackColor = t.colors.paperDeep,
                        uncheckedBorderColor = t.colors.outline
                    )
                )
            }
        )
        if (remoteEnabled) {
            Spacer(Modifier.height(t.spacing.s))
            val active = providers.firstOrNull { it.id == activeId } ?: providers.firstOrNull()
            val summary = active?.let {
                "${it.displayLabel.ifBlank { stringResource(R.string.aidrawer_provider_none_name) }} · ${it.model}"
            } ?: stringResource(R.string.aidrawer_provider_empty)
            Text(
                text = stringResource(when {
                    !enabled -> R.string.ai_status_power_off
                    active != null && active.baseUrl.isNotBlank() &&
                        active.apiKey.isNotBlank() && active.model.isNotBlank() -> R.string.ai_status_configured
                    else -> R.string.ai_status_needs_setup
                }),
                style = t.typography.caption,
                color = t.colors.inkSoft
            )
            ExpandableSettingsSection(
                title = stringResource(R.string.ai_manage_providers),
                summary = summary,
                initiallyExpanded = providers.isEmpty()
            ) {
                ProviderSettingsBody(
                    providers = providers,
                    activeId = activeId,
                    masterEnabled = enabled,
                    onSelectActive = { activeId = it },
                    onEdit = {
                        editorDraft = it
                        editorIsNew = false
                    },
                    onAdd = {
                        editorDraft = AiProviderProfile(id = "")
                        editorIsNew = true
                    },
                    onAddPreset = { preset ->
                        // 官方预设：端点/协议/模型按目录预填，用户只需补 Key。
                        editorDraft = AiProviderProfile(
                            id = "",
                            name = context.getString(preset.nameRes),
                            baseUrl = preset.baseUrl,
                            protocol = preset.protocol,
                            model = preset.defaultModel
                        )
                        editorIsNew = true
                    }
                )
            }
            Spacer(Modifier.height(t.spacing.s))
            Text(
                text = stringResource(R.string.aidrawer_remote_on_hint),
                style = t.typography.label,
                color = t.colors.inkSoft
            )
        } else {
            Spacer(Modifier.height(t.spacing.s))
            Text(
                text = stringResource(R.string.aidrawer_remote_off_hint),
                style = t.typography.label,
                color = t.colors.inkSoft
            )
        }
        ExpandableSettingsSection(title = stringResource(R.string.ai_translation_help)) {
            Text(stringResource(R.string.ai_translation_help_body),
                style = t.typography.caption, color = t.colors.inkSoft)
        }
        Spacer(Modifier.height(t.spacing.l))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            savedNotice?.let {
                Row(
                    Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(SavedNoticeIconGap)
                ) {
                    Icon(
                        Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = t.colors.success,
                        modifier = Modifier.size(SavedNoticeIconSize)
                    )
                    Text(
                        text = it,
                        style = t.typography.caption,
                        color = t.colors.success
                    )
                }
            } ?: Spacer(Modifier.weight(1f))
            PrimaryButton(text = stringResource(R.string.common_save), onClick = { persistCurrent() })
        }
    }
    editorDraft?.let { draft ->
        ProviderEditorDialog(
            initial = draft,
            isNew = editorIsNew,
            masterEnabled = enabled,
            onSave = { saved ->
                if (saved.id.isBlank()) {
                    val withId = saved.copy(id = java.util.UUID.randomUUID().toString())
                    providers = providers + withId
                    if (providers.none { it.id == activeId }) activeId = withId.id
                } else {
                    providers = providers.map { if (it.id == saved.id) saved else it }
                }
                editorDraft = null
                // 「卡片保存即落盘」：编辑卡里的保存直接持久化服务商 + 当前开关状态，
                // 退出重进后不再丢 Key，也无需再回到底部大「保存」二次提交。
                persistCurrent()
            },
            onDelete = if (editorIsNew) {
                null
            } else {
                { target ->
                    providers = providers.filterNot { it.id == target.id }
                    if (activeId == target.id) activeId = providers.firstOrNull()?.id.orEmpty()
                    editorDraft = null
                }
            },
            onDismiss = { editorDraft = null }
        )
    }
}

// 「已保存」行内提示的图标尺寸与其与文字的间隙：16/6 都不是间距梯的档位
// （4/8/16/24/32/48）。16 硬套到 24 会把整行行高撑起来，6 硬套到 8 会让图标与文字松脱。
private val SavedNoticeIconSize = 16.dp
private val SavedNoticeIconGap = 6.dp
