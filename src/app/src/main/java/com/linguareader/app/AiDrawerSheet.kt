package com.linguareader.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.filled.Eco
import androidx.compose.ui.text.font.FontWeight
import com.linguareader.app.components.SheetDivider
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
    LinguaSheet(onDismiss = onDismiss, contentArrangement = Arrangement.Top) {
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
    var showProviders by remember { mutableStateOf(false) }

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
        val updated = translationSettingsForSave(settings, remoteEnabled, providers, activeId)
        onSave(updated)
        savedNotice = when {
            !enabled -> savedPowerOffText
            updated.remoteReady -> savedReadyText
            remoteEnabled -> savedLocalText
            else -> savedOffText
        }
    }

    val active = providers.firstOrNull { it.id == activeId } ?: providers.firstOrNull()
    val ready = enabled && remoteEnabled && active?.let {
        it.baseUrl.isNotBlank() && it.apiKey.isNotBlank() && it.model.isNotBlank()
    } == true
    Column(Modifier.fillMaxWidth().heightIn(min = LocalConfiguration.current.screenHeightDp.dp * .60f).verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.settings_translation), style = t.typography.title,
                color = t.colors.ink, modifier = Modifier.weight(1f))
            TextButton(onClick = { persistCurrent() }) { Text(stringResource(R.string.common_save), color = t.colors.accent) }
        }
        Spacer(Modifier.height(t.spacing.m))
        Row(Modifier.fillMaxWidth().background(t.colors.paperDeep, RoundedCornerShape(14.dp))
            .padding(t.spacing.m), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(t.spacing.s)) {
            Icon(Icons.Default.Eco, contentDescription = null, tint = t.colors.accent,
                modifier = Modifier.size(28.dp))
            Column {
                Text(stringResource(if (ready) R.string.ui_provider_online_status else R.string.ui_provider_local_status),
                    style = t.typography.body, fontWeight = FontWeight.SemiBold, color = t.colors.ink)
                Text(stringResource(when {
                    !enabled -> R.string.ai_status_power_off
                    ready -> R.string.ai_status_configured
                    active != null -> R.string.ai_status_needs_setup
                    else -> R.string.ui_provider_unconfigured
                }),
                    style = t.typography.caption, color = t.colors.inkSoft)
            }
        }
        Spacer(Modifier.height(t.spacing.s))
        OnlineAiLink(enabled, onOpenOnlineAi)
        SheetDivider()
        SettingRow(
            title = stringResource(R.string.aidrawer_remote_title),
            subtitle = stringResource(R.string.ui_provider_translation_hint),
            trailing = {
                Switch(checked = remoteEnabled, onCheckedChange = { remoteEnabled = it }, enabled = enabled,
                    colors = SwitchDefaults.colors(checkedThumbColor = t.colors.onAccent,
                        checkedTrackColor = t.colors.accent, checkedBorderColor = t.colors.accent,
                        uncheckedThumbColor = t.colors.inkSoft, uncheckedTrackColor = t.colors.paperDeep,
                        uncheckedBorderColor = t.colors.outline))
            }
        )
        Spacer(Modifier.height(t.spacing.m))
        PrimaryButton(
            text = stringResource(if (providers.isEmpty()) R.string.aidrawer_provider_add else R.string.ai_manage_providers) + "  ›",
            onClick = { showProviders = true }, modifier = Modifier.fillMaxWidth(), enabled = enabled
        )
        Spacer(Modifier.height(t.spacing.s))
        Text(stringResource(R.string.aidrawer_remote_on_hint), style = t.typography.caption, color = t.colors.inkSoft)
        Spacer(Modifier.height(t.spacing.m))
        SheetDivider()
        ExpandableSettingsSection(title = stringResource(R.string.ai_translation_help)) {
            Text(stringResource(R.string.ai_translation_help_body), style = t.typography.caption, color = t.colors.inkSoft)
        }
        savedNotice?.let {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(SavedNoticeIconGap)) {
                Icon(Icons.Default.CheckCircle, null, tint = t.colors.success, modifier = Modifier.size(SavedNoticeIconSize))
                Text(it, style = t.typography.caption, color = t.colors.success)
            }
        }
    }
    if (showProviders) {
        ProviderManagementPage(onDismiss = { showProviders = false }) {
            ProviderSettingsBody(
                providers = providers, activeId = activeId, masterEnabled = enabled,
                onSelectActive = { activeId = it },
                onEdit = { editorDraft = it; editorIsNew = false },
                onAdd = { editorDraft = AiProviderProfile(id = ""); editorIsNew = true },
                onAddPreset = { preset ->
                    editorDraft = AiProviderProfile(id = "", name = context.getString(preset.nameRes),
                        baseUrl = preset.baseUrl, protocol = preset.protocol, model = preset.defaultModel)
                    editorIsNew = true
                }
            )
            savedNotice?.let {
                Spacer(Modifier.height(t.spacing.s))
                Text(it, style = t.typography.caption, color = t.colors.success)
            }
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
                    persistCurrent()
                }
            },
            onDismiss = { editorDraft = null }
        )
    }
}

internal fun translationSettingsForSave(
    settings: AiSettings,
    enabled: Boolean,
    providers: List<AiProviderProfile>,
    activeProviderId: String
): AiSettings = settings.copy(
    enabled = enabled,
    providers = providers,
    // Clearing the last profile must also clear the legacy secret, or load() migrates it back.
    apiKey = if (providers.isEmpty()) "" else settings.apiKey,
    activeProviderId = if (providers.isEmpty()) "" else activeProviderId
).withActiveMirrored()

// 「已保存」行内提示的图标尺寸与其与文字的间隙：16/6 都不是间距梯的档位
// （4/8/16/24/32/48）。16 硬套到 24 会把整行行高撑起来，6 硬套到 8 会让图标与文字松脱。
private val SavedNoticeIconSize = 16.dp
private val SavedNoticeIconGap = 6.dp
