package com.linguareader.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.text.font.FontWeight
import com.linguareader.app.components.PrimaryButton
import com.linguareader.app.components.SecondaryButton
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.linguareader.app.ai.AiProtocol
import com.linguareader.app.ai.AiProviderProfile
import com.linguareader.app.ai.AiTranslators
import com.linguareader.app.ai.DiscoveredModel
import com.linguareader.app.ai.discoverModels
import com.linguareader.app.ai.probeKeyUsable
import com.linguareader.app.components.ExpandableSettingsSection
import com.linguareader.app.components.LinguaTextButton
import com.linguareader.app.skin.LocalDesignTokens
import kotlinx.coroutines.launch

/** 协议常量 → 本地化标签。 */
internal fun protocolLabelRes(protocol: String): Int = when (protocol) {
    AiProtocol.ANTHROPIC -> R.string.aidrawer_protocol_anthropic
    AiProtocol.GEMINI -> R.string.aidrawer_protocol_gemini
    else -> R.string.aidrawer_protocol_openai
}

/**
 * 官方预设服务商（复刻 dsh 的 catalog route）：端点/协议/模型由目录给定，
 * 用户只需填 API Key。预设仍可在编辑卡里改——目录给的是默认值，不是锁定。
 */
data class AiProviderPreset(
    val id: String,
    val nameRes: Int,
    val baseUrl: String,
    val protocol: String,
    val defaultModel: String,
    val models: List<String> = emptyList()
)

object AiProviderPresets {
    val DEEPSEEK = AiProviderPreset(
        id = "deepseek",
        nameRes = R.string.aidrawer_preset_deepseek,
        baseUrl = "https://api.deepseek.com",
        protocol = AiProtocol.OPENAI_COMPAT,
        defaultModel = "deepseek-v4-flash",
        models = listOf("deepseek-v4-flash", "deepseek-v4-pro")
    )
    val ALL = listOf(DEEPSEEK)
}

/**
 * 「联网语境翻译」的服务商列表：每行 单选 + 名称·协议·模型 + 编辑入口，
 * 「添加服务商」拉起编辑卡。列表是草稿态——切换/编辑都只改父级的 draft
 * state，统一由底部的保存按钮落盘。
 */
@Composable
internal fun ProviderSettingsBody(
    providers: List<AiProviderProfile>,
    activeId: String,
    masterEnabled: Boolean,
    onSelectActive: (String) -> Unit,
    onEdit: (AiProviderProfile) -> Unit,
    onAdd: () -> Unit,
    onAddPreset: (AiProviderPreset) -> Unit
) {
    val t = LocalDesignTokens.current
    val noneName = stringResource(R.string.aidrawer_provider_none_name)
    // 单选圈：Material 默认取 colorScheme.primary（本项目映射到 accent，尚可），但
    // **未选中态的描边取 onSurfaceVariant / 禁用态取 onSurface 的 38%** —— 那两档在
    // 深色纸底上偏灰、在浅色纸底上偏紫。这里显式给 token，与开关/按钮同一套配色。
    val radioColors = RadioButtonDefaults.colors(
        selectedColor = t.colors.accent,
        unselectedColor = t.colors.inkFaint,
        disabledSelectedColor = t.colors.inkFaint,
        disabledUnselectedColor = t.colors.inkFaint
    )
    Column(Modifier.fillMaxWidth()) {
        providers.forEach { provider ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(enabled = masterEnabled) { onSelectActive(provider.id) },
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(
                    selected = provider.id == activeId,
                    onClick = { onSelectActive(provider.id) },
                    enabled = masterEnabled,
                    colors = radioColors
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        text = provider.displayLabel.ifBlank { noneName },
                        style = t.typography.body,
                        color = t.colors.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${stringResource(protocolLabelRes(provider.protocol))} · ${provider.model}",
                        style = t.typography.label,
                        color = t.colors.inkSoft,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                LinguaTextButton(
                    text = stringResource(R.string.aidrawer_provider_edit_action),
                    onClick = { onEdit(provider) },
                    enabled = masterEnabled
                )
            }
        }
        if (providers.isEmpty()) {
            Surface(color = t.colors.paperDeep, shape = RoundedCornerShape(14.dp)) {
                Row(Modifier.fillMaxWidth().padding(t.spacing.m), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(t.spacing.s)) {
                    Icon(Icons.Default.Dns, null, tint = t.colors.accent)
                    Column {
                        Text(stringResource(R.string.ui_provider_empty_title), style = t.typography.body,
                            fontWeight = FontWeight.SemiBold, color = t.colors.ink)
                        Text(stringResource(R.string.ui_provider_empty_hint), style = t.typography.caption, color = t.colors.inkSoft)
                    }
                }
            }
            Spacer(Modifier.height(t.spacing.m))
        }
        AiProviderPresets.ALL.filter { preset ->
            providers.none { it.baseUrl == preset.baseUrl && it.protocol == preset.protocol }
        }.forEach { preset ->
            ProviderChoiceCard(
                title = stringResource(preset.nameRes), hint = stringResource(R.string.ui_provider_quick_hint),
                action = stringResource(R.string.ui_provider_quick_action), primary = true,
                enabled = masterEnabled, onClick = { onAddPreset(preset) }
            )
            Spacer(Modifier.height(t.spacing.s))
        }
        ProviderChoiceCard(title = stringResource(R.string.ui_provider_custom_title),
            hint = stringResource(R.string.ui_provider_custom_hint),
            action = stringResource(R.string.ui_provider_manual_action), primary = false,
            enabled = masterEnabled, onClick = onAdd)
    }
}

/**
 * 服务商编辑卡：名称 / 接口地址 / API Key / 协议 / 模型，外加两项
 * 草稿探测——「获取可用模型」（仅 OpenAI 兼容协议：只有这一族有通用的
 * GET /models 列表）与「测试连接」（按协议发一条最小请求）。卡内保存
 * 回传完整档案；删除走确认弹窗后回调。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProviderEditorDialog(
    initial: AiProviderProfile,
    isNew: Boolean,
    masterEnabled: Boolean,
    onSave: (AiProviderProfile) -> Unit,
    onDelete: ((AiProviderProfile) -> Unit)?,
    onDismiss: () -> Unit
) {
    val t = LocalDesignTokens.current
    ProviderEditorContent(initial, isNew, masterEnabled, onSave, onDelete, onDismiss) { title, form, confirm, dismiss ->
        AlertDialog(
            onDismissRequest = onDismiss,
            containerColor = t.colors.cardSurface,
            shape = t.cardShape,
            title = title,
            text = form,
            confirmButton = confirm,
            dismissButton = dismiss
        )
    }
}

/** 编辑草稿与动作由此处统一持有；宿主决定对话框或页面布局。 */
@Composable
internal fun ProviderEditorContent(
    initial: AiProviderProfile,
    isNew: Boolean,
    masterEnabled: Boolean,
    onSave: (AiProviderProfile) -> Unit,
    onDelete: ((AiProviderProfile) -> Unit)?,
    onDismiss: () -> Unit,
    container: @Composable (
        title: @Composable () -> Unit,
        form: @Composable () -> Unit,
        confirm: @Composable () -> Unit,
        dismiss: @Composable () -> Unit
    ) -> Unit
) {
    val t = LocalDesignTokens.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(initial.name) }
    var baseUrl by remember { mutableStateOf(initial.baseUrl) }
    var apiKey by remember { mutableStateOf(initial.apiKey) }
    var protocol by remember {
        mutableStateOf(initial.protocol.ifBlank { AiProtocol.OPENAI_COMPAT })
    }
    var model by remember { mutableStateOf(initial.model) }
    // 「获取可用模型」瞬态（草稿探测语义：用卡里正在编辑的值，与保存无关）。
    var fetchingModels by remember { mutableStateOf(false) }
    var fetchStatus by remember { mutableStateOf<String?>(null) }
    var modelCandidates by remember { mutableStateOf<List<DiscoveredModel>?>(null) }
    // 「测试连接」瞬态。
    var testingConnection by remember { mutableStateOf(false) }
    var testStatus by remember { mutableStateOf<String?>(null) }
    var testOk by remember { mutableStateOf(false) }
    var validation by remember { mutableStateOf<String?>(null) }
    var confirmingDelete by remember { mutableStateOf(false) }

    fun draft(): AiProviderProfile = initial.copy(
        name = name.trim(),
        baseUrl = baseUrl.trim(),
        apiKey = apiKey.trim(),
        protocol = protocol,
        model = model.trim()
    )

    container(
        {
            Text(
                text = stringResource(
                    if (isNew) R.string.aidrawer_provider_new else R.string.aidrawer_provider_edit
                ),
                style = t.typography.title
            )
        },
        {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text(stringResource(R.string.ai_api_key)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(t.spacing.s))
                OutlinedTextField(
                    value = model,
                    onValueChange = { model = it },
                    label = { Text(stringResource(R.string.aidrawer_model_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                ExpandableSettingsSection(
                    title = stringResource(R.string.ai_connection_options),
                    summary = stringResource(protocolLabelRes(protocol)),
                    initiallyExpanded = isNew && initial.baseUrl.isBlank()
                ) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(stringResource(R.string.aidrawer_provider_name_label)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(t.spacing.s))
                    OutlinedTextField(
                        value = baseUrl,
                        onValueChange = { baseUrl = it },
                        label = { Text(stringResource(R.string.aidrawer_base_url_label)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(EditorFieldGap))
                    Text(
                        stringResource(R.string.aidrawer_provider_protocol_label),
                        style = t.typography.label
                    )
                    // FlowRow：放不下的 chip 整颗换行。普通 Row 会把最后一颗挤成
                    // 零宽并纵向堆叠，撑出一个隐形高块（协议与模型之间的大间隔）。
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(EditorChipGap),
                        verticalArrangement = Arrangement.spacedBy(t.spacing.xs)
                    ) {
                        AiProtocol.ALL.forEach { candidate ->
                            FilterChip(
                                selected = protocol == candidate,
                                onClick = { protocol = candidate },
                                label = { Text(stringResource(protocolLabelRes(candidate))) },
                                enabled = masterEnabled
                            )
                        }
                    }
                }
                ExpandableSettingsSection(title = stringResource(R.string.settings_setup_help)) {
                    if (protocol == AiProtocol.OPENAI_COMPAT) {
                        Text(stringResource(R.string.aidrawer_provider_local_key_hint),
                            style = t.typography.caption, color = t.colors.inkSoft)
                    } else {
                        Text(stringResource(R.string.aidrawer_provider_discovery_hint),
                            style = t.typography.caption, color = t.colors.inkSoft)
                    }
                }
                Spacer(Modifier.height(EditorProbeGap))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LinguaTextButton(
                        onClick = {
                            val probe = draft()
                            when {
                                probe.baseUrl.isEmpty() ->
                                    fetchStatus = context.getString(R.string.aidrawer_fetch_models_need_url)
                                !probeKeyUsable(probe.apiKey) ->
                                    fetchStatus = context.getString(R.string.aidrawer_fetch_models_bad_key)
                                else -> {
                                    fetchingModels = true
                                    fetchStatus = null
                                    scope.launch {
                                        val outcome = runCatching {
                                            discoverModels(probe.baseUrl, probe.apiKey)
                                        }
                                        fetchingModels = false
                                        outcome.fold(
                                            onSuccess = { found ->
                                                if (found.isEmpty()) {
                                                    fetchStatus = context.getString(
                                                        R.string.aidrawer_fetch_models_empty
                                                    )
                                                } else {
                                                    modelCandidates = found
                                                }
                                            },
                                            onFailure = {
                                                fetchStatus = context.getString(
                                                    R.string.aidrawer_fetch_models_fail,
                                                    it.message ?: ""
                                                )
                                            }
                                        )
                                    }
                                }
                            }
                        },
                        enabled = masterEnabled && !fetchingModels &&
                            protocol == AiProtocol.OPENAI_COMPAT,
                        text = stringResource(
                            if (fetchingModels) R.string.aidrawer_fetch_models_fetching
                            else R.string.aidrawer_fetch_models
                        )
                    )
                    fetchStatus?.let {
                        Spacer(Modifier.width(EditorProbeGap))
                        Text(
                            it,
                            style = t.typography.label,
                            color = t.colors.danger
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LinguaTextButton(
                        onClick = {
                            val probe = draft()
                            if (probe.apiKey.isEmpty()) {
                                testOk = false
                                testStatus =
                                    context.getString(R.string.aidrawer_deepseek_test_need_key)
                                return@LinguaTextButton
                            }
                            testingConnection = true
                            testStatus = null
                            scope.launch {
                                val outcome = runCatching {
                                    AiTranslators.forProvider(probe).verifyConnection()
                                }
                                testingConnection = false
                                outcome.fold(
                                    onSuccess = {
                                        testOk = true
                                        testStatus =
                                            context.getString(R.string.aidrawer_deepseek_test_ok)
                                    },
                                    onFailure = {
                                        testOk = false
                                        testStatus = context.getString(
                                            R.string.aidrawer_deepseek_test_fail,
                                            it.message ?: ""
                                        )
                                    }
                                )
                            }
                        },
                        enabled = masterEnabled && !testingConnection,
                        text = stringResource(R.string.aidrawer_deepseek_test)
                    )
                    val statusText = when {
                        testingConnection -> context.getString(R.string.aidrawer_deepseek_testing)
                        testStatus != null -> testStatus
                        else -> null
                    }
                    statusText?.let {
                        Spacer(Modifier.width(EditorProbeGap))
                        Text(
                            it,
                            style = t.typography.label,
                            color = when {
                                testingConnection -> t.colors.inkSoft
                                testOk -> t.colors.success
                                else -> t.colors.danger
                            }
                        )
                    }
                }
                validation?.let {
                    Text(it, style = t.typography.label, color = t.colors.danger)
                }
            }
        },
        // ⚠️ AlertDialog 的 confirm/dismiss 槽位**不换** LinguaTextButton
        // （手册「按槽位判」：页面级几何 48dp + contentPadding 与对话框的等分宽度排布硬冲突）。
        {
            TextButton(onClick = {
                val candidate = draft()
                if (candidate.baseUrl.isBlank() || candidate.apiKey.isBlank() ||
                    candidate.model.isBlank()
                ) {
                    validation = context.getString(R.string.aidrawer_provider_save_error)
                    return@TextButton
                }
                onSave(candidate)
            }) { Text(stringResource(R.string.common_save)) }
        },
        {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (onDelete != null) {
                    // 删除是破坏性动作：LinguaTextButton 只有一种主色，套上去会丢掉
                    // 「危险」语义，故保留 TextButton 但配色取 token danger
                    // （与 PacksSheet 的 DangerTextButton 同一口径）。
                    TextButton(
                        onClick = { confirmingDelete = true },
                        enabled = masterEnabled,
                        colors = ButtonDefaults.textButtonColors(contentColor = t.colors.danger)
                    ) {
                        Text(
                            text = stringResource(R.string.common_delete),
                            style = t.typography.body
                        )
                    }
                }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
            }
        }
    )
    modelCandidates?.let { found ->
        ModelPickerDialog(
            candidates = found,
            current = model.trim(),
            onPick = { picked ->
                model = picked
                fetchStatus = null
                modelCandidates = null
            },
            onDismiss = { modelCandidates = null }
        )
    }
    if (confirmingDelete) {
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            containerColor = t.colors.cardSurface,
            shape = t.cardShape,
            title = { Text(stringResource(R.string.aidrawer_provider_delete), style = t.typography.title) },
            text = {
                Text(
                    stringResource(
                        R.string.aidrawer_provider_delete_message,
                        initial.displayLabel.ifBlank {
                            context.getString(R.string.aidrawer_provider_none_name)
                        }
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = { onDelete?.invoke(initial) },
                    colors = ButtonDefaults.textButtonColors(contentColor = t.colors.danger)
                ) {
                    Text(text = stringResource(R.string.common_delete), style = t.typography.body)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingDelete = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }
}

/**
 * 模型选择弹层：搜索 + 点行即选（结构对齐 [VoicePickerDialog] 的先例）。
 * OpenRouter 之类的聚合端点动辄几百个模型，长列表必须可搜索、限高滚动。
 */
@Composable
private fun ModelPickerDialog(
    candidates: List<DiscoveredModel>,
    current: String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val t = LocalDesignTokens.current
    var query by remember { mutableStateOf("") }
    val filtered = remember(candidates, query) {
        if (query.isBlank()) candidates
        else candidates.filter { candidate ->
            candidate.id.contains(query, ignoreCase = true) ||
                candidate.name.contains(query, ignoreCase = true)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = t.colors.cardSurface,
        shape = t.cardShape,
        title = { Text(stringResource(R.string.aidrawer_model_picker_title), style = t.typography.title) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text(stringResource(R.string.aidrawer_model_picker_search)) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(t.spacing.s))
                if (filtered.isEmpty()) {
                    Text(
                        text = stringResource(R.string.aidrawer_model_picker_no_match),
                        style = t.typography.caption,
                        color = t.colors.inkSoft
                    )
                } else {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = ModelPickerMaxHeight)) {
                        items(filtered, key = { it.id }) { candidate ->
                            val selected = candidate.id.equals(current, ignoreCase = true)
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .background(if (selected) t.colors.accentSoft else t.colors.cardSurface)
                                    .clickable { onPick(candidate.id) }
                                    .padding(horizontal = ModelPickerRowHorizontalPadding, vertical = t.spacing.s)
                            ) {
                                Text(
                                    candidate.id,
                                    style = t.typography.caption,
                                    color = if (selected) t.colors.accentDeep else t.colors.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (candidate.subtitle.isNotBlank()) {
                                    Text(
                                        candidate.subtitle,
                                        style = t.typography.label,
                                        color = t.colors.inkSoft,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        }
    )
}

// ── 组件专有几何常量 ──────────────────────────────────────────────
//
// 间距梯只有 4/8/16/24/32/48；下面这些是这一屏自己的排布常量，梯子里没有对应档位，
// 硬套会改变像素。集中命名，注释写明每个值从哪里来。
private val ProviderEmptyGap = 6.dp
private val EditorFieldGap = 10.dp
private val EditorProbeGap = 2.dp
private val EditorChipGap = 6.dp
private val ModelPickerMaxHeight = 360.dp
private val ModelPickerRowHorizontalPadding = 6.dp
/** Full-screen host preserves draft state in the translation sheet underneath. */
@Composable
internal fun ProviderManagementPage(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val t = LocalDesignTokens.current
    Dialog(onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = t.colors.paper, contentColor = t.colors.ink) {
            Column(Modifier.fillMaxSize().systemBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = t.spacing.s, vertical = t.spacing.s),
                    verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_cancel))
                    }
                    Text(stringResource(R.string.ai_manage_providers), style = t.typography.title)
                }
                Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
                    .padding(t.spacing.l), content = content)
            }
        }
    }
}

@Composable
private fun ProviderChoiceCard(title: String, hint: String, action: String, primary: Boolean,
    enabled: Boolean, onClick: () -> Unit) {
    val t = LocalDesignTokens.current
    Surface(color = t.colors.cardSurface, shape = RoundedCornerShape(14.dp),
        border = BorderStroke(t.hairline, t.colors.outline)) {
        Column(Modifier.fillMaxWidth().padding(t.spacing.m), verticalArrangement = Arrangement.spacedBy(t.spacing.s)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.spacing.s)) {
                Surface(color = t.colors.paperDeep, shape = RoundedCornerShape(10.dp)) {
                    if (primary) Text("D", Modifier.padding(10.dp), style = t.typography.title, color = t.colors.accent)
                    else Icon(Icons.Default.Dns, null, Modifier.padding(10.dp), tint = t.colors.accent)
                }
                Column(Modifier.weight(1f)) {
                    Text(title, style = t.typography.body, fontWeight = FontWeight.SemiBold, color = t.colors.ink)
                    Text(hint, style = t.typography.caption, color = t.colors.inkSoft)
                }
            }
            if (primary) PrimaryButton(action + "  ›", onClick, Modifier.fillMaxWidth(), enabled)
            else SecondaryButton(action, onClick, Modifier.fillMaxWidth(), enabled, Icons.Default.Add)
        }
    }
}