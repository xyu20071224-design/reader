package com.linguareader.app

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.linguareader.app.components.LinguaSheet
import com.linguareader.app.components.LinguaTextButton
import com.linguareader.app.components.TextButtonTone
import com.linguareader.app.components.PrimaryButton
import com.linguareader.app.components.SectionHeader
import com.linguareader.app.components.StatusChip
import com.linguareader.app.components.StatusChipTone
import com.linguareader.app.data.formatStorageBytes
import com.linguareader.app.packs.LoadWarning
import com.linguareader.app.packs.PackUiItem
import com.linguareader.app.packs.PackUiState
import com.linguareader.app.skin.LocalDesignTokens
import com.linguareader.shared.packs.PackType
import com.linguareader.shared.packs.RemotePack
import com.linguareader.app.packs.RemotePackOrigin

/** 资源包文件选择器的 MIME 白名单（`.lrpack` 是 zip，但各家文件管理器报的 MIME 不一）。 */
private val PACK_MIME_TYPES = arrayOf(
    "application/zip",
    "application/octet-stream",
    "application/x-zip-compressed",
    "*/*"
)

/**
 * 资源包页面（方案-资源包系统 §5 M1）。
 *
 * 三件事：**装**（SAF 选 `.lrpack`）、**切**（词典包设为当前 / 恢复内置）、**卸**（含校验）。
 * 界面本身不做任何校验 —— 全部走 `PackRepository`，这里只负责把结果画出来。
 * 反馈遵循项目纪律：成功/切换走全局 Snackbar，装包失败走对话框（用户要看原因）。
 *
 * P3 迁移：外壳换成 [LinguaSheet]（拖柄/圆角/边距统一由组件给），分区标题换成
 * [SectionHeader]，「当前使用中」换成 [StatusChip]，按钮换成
 * [PrimaryButton]/[LinguaTextButton]，样式一律取 [LocalDesignTokens]。
 * **安装/切换/卸载/校验的语义、离线优先边界、文案零改动。**
 *
 * 标题刻意**不**进 [LinguaSheet] 的 title 槽：这一屏的标题行右侧还挂着「已安装 N 个」
 * 与「磁盘实测 X」，是一整行三段式信息条；拆成「容器标题 + 内容行」会让计数与占用
 * 失去归属，且多占一行高度。与 [AiDrawerSheet] 同一处理方式。
 */
@Composable
internal fun PacksSheet(
    state: PackUiState,
    onInstall: (Uri) -> Unit,
    onSetActiveDictionary: (String?) -> Unit,
    onUninstall: (String) -> Unit,
    onVerify: (String) -> Unit,
    /** 7-9：清理未登记目录 / `.tmp` 残留。 */
    onCleanResiduals: () -> Unit,
    /** 优先从 GitHub 获取目录，或由用户直接选择服务器；进入页面不发起请求。 */
    onLoadRemotePacks: (Boolean) -> Unit,
    /** Q2-c03：下载并安装选中的远端资源包。 */
    onInstallRemotePack: (RemotePack) -> Unit,
    onCancelRemotePacks: () -> Unit,
    ubuntuMirrorEnabled: Boolean,
    onOpenDownloadSource: () -> Unit,
    onDismiss: () -> Unit,
    introduction: @Composable () -> Unit = {},
    /** 资源页常驻入口（选章 / 离线状态摘要）；browsing 与 !browsing 两种模式都渲染。 */
    offlineChapterEntry: (@Composable () -> Unit)? = null,
    extraActions: @Composable () -> Unit = {},
    onUse: ((PackUiItem) -> Unit)? = null,
    emptyLabel: Int = R.string.packs_empty,
    showBookCompatibility: Boolean = false,
    allInstalled: List<PackUiItem> = state.items,
    browseInitially: Boolean = false
) {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onInstall(uri)
    }
    var browsing by remember { mutableStateOf(browseInitially) }
    var uninstallCandidate by remember { mutableStateOf<PackUiItem?>(null) }

    LinguaSheet(
        onDismiss = onDismiss,
        // 内容体自带显式 Spacer 排布（已迁移的两个 sheet 同一口径），关掉容器默认块间距。
        contentArrangement = Arrangement.Top
    ) {
        PacksContent(
            state = state,
            browsing = browsing,
            onBrowseChange = { browsing = it },
            onInstallClick = { launcher.launch(PACK_MIME_TYPES) },
            onSetActiveDictionary = onSetActiveDictionary,
            onVerify = onVerify,
            onUninstallRequest = { uninstallCandidate = it },
            onCleanResiduals = onCleanResiduals,
            onLoadRemotePacks = onLoadRemotePacks,
            onInstallRemotePack = onInstallRemotePack,
            onCancelRemotePacks = onCancelRemotePacks,
            ubuntuMirrorEnabled = ubuntuMirrorEnabled,
            onOpenDownloadSource = onOpenDownloadSource,
            introduction = introduction,
            offlineChapterEntry = offlineChapterEntry,
            extraActions = extraActions,
            emptyLabel = emptyLabel,
            showBookCompatibility = showBookCompatibility,
            allInstalled = allInstalled,
            onUse = onUse
        )
    }

    uninstallCandidate?.let { candidate ->
        PacksUninstallDialog(
            candidate = candidate,
            onConfirm = {
                uninstallCandidate = null
                onUninstall(candidate.packId)
            },
            onDismiss = { uninstallCandidate = null }
        )
    }
}

/**
 * 弹层的**内容体**，与弹层外壳及卸载确认框解耦。
 *
 * 理由与 `UpdateSheetContent` / `ShelfAppearanceContent` 相同：`ModalBottomSheet`
 * 在渲染台（Robolectric）里画不进位图，抽出来才能做迁移前后对比。
 *
 * ⚠️ 抽取的代价相同：**不再自带水平/底部留白、滚动与纸色底**，单独使用时调用方必须补齐
 * （渲染台用法见 `SettingsSheetRenderTest`）。安装入口由外壳给（它持有 SAF launcher），
 * 这里只负责画按钮。
 */
@Composable
internal fun PacksContent(
    state: PackUiState,
    onInstallClick: () -> Unit,
    onSetActiveDictionary: (String?) -> Unit,
    onVerify: (String) -> Unit,
    onUninstallRequest: (PackUiItem) -> Unit,
    onCleanResiduals: () -> Unit,
    onLoadRemotePacks: (Boolean) -> Unit,
    onInstallRemotePack: (RemotePack) -> Unit,
    onCancelRemotePacks: () -> Unit = {},
    ubuntuMirrorEnabled: Boolean = false,
    onOpenDownloadSource: () -> Unit = {},
    introduction: @Composable () -> Unit = {},
    offlineChapterEntry: (@Composable () -> Unit)? = null,
    extraActions: @Composable () -> Unit = {},
    onUse: ((PackUiItem) -> Unit)? = null,
    emptyLabel: Int = R.string.packs_empty,
    showBookCompatibility: Boolean = false,
    allInstalled: List<PackUiItem> = state.items,
    browsing: Boolean = false,
    onBrowseChange: (Boolean) -> Unit = {}
) {
    var moreOptions by remember(browsing) { mutableStateOf(false) }
    val scrollState = remember(browsing) { ScrollState(0) }
    val installedVersions = remember(allInstalled) { allInstalled.associate { it.packId to it.version } }
    val t = LocalDesignTokens.current

    // 这一屏的内容在 891dp 高的手机上远超一屏（四个分区 + 远端列表 + 残留），
    // 滚动**必须由内容体自己拥有**：LinguaSheet 的内容槽只是普通 Column，不给滚动；
    // 迁移前是外壳的 Column 上挂 verticalScroll，换成弹层组件后那层没了 ——
    // 若不在这里补回来，长列表会直接溢出到屏幕外且拖不动（渲染台的静态 PNG 看不出来，
    // 这是「像素对 ≠ 行为对」的典型坑，真机必现）。
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(scrollState)
    ) {
        Text(stringResource(if (browsing) R.string.pack_discover else R.string.ui_resources_manage),
            style = t.typography.title, color = t.colors.ink)
        Spacer(Modifier.height(t.spacing.m))
        if (!browsing) {
            Row(Modifier.fillMaxWidth().background(t.colors.paperDeep, t.cardShape).padding(t.spacing.m),
                horizontalArrangement = Arrangement.spacedBy(t.spacing.m)) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.ui_pack_installed), style = t.typography.caption, color = t.colors.inkSoft)
                    Text(stringResource(R.string.ui_pack_count, state.items.size), style = t.typography.title, color = t.colors.ink)
                }
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.ui_pack_storage), style = t.typography.caption, color = t.colors.inkSoft)
                    Text(formatStorageBytes(state.totalBytes), style = t.typography.title, color = t.colors.ink)
                }
            }
            Spacer(Modifier.height(t.spacing.m))
        }
        state.loadWarning?.let { warning ->
            Text(
                text = stringResource(
                    when (warning) {
                        LoadWarning.REGISTRY_DAMAGED -> R.string.packs_load_warning_registry_damaged
                        LoadWarning.ACTIVE_DICTIONARY_MISSING -> R.string.packs_load_warning_active_missing
                    }
                ),
                style = t.typography.caption,
                color = t.colors.danger
            )
            Spacer(Modifier.height(PacksSectionGap))
        }

        offlineChapterEntry?.let { entry ->
            Spacer(Modifier.height(t.spacing.s))
            entry()
            Spacer(Modifier.height(t.spacing.m))
        }

        if (!browsing) {
            PrimaryButton(stringResource(if (state.installing) R.string.packs_installing else R.string.packs_install),
                onInstallClick, enabled = !state.installing, modifier = Modifier.fillMaxWidth(), icon = Icons.Outlined.Download)
            Text(stringResource(R.string.ui_pack_import_hint), style = t.typography.caption, color = t.colors.inkSoft,
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(vertical = t.spacing.s))
            ResourceNavigationRow(stringResource(R.string.pack_discover), { onBrowseChange(true) }, Icons.Outlined.MenuBook)
        }
        // 7-9：未登记目录 / .tmp 残留 —— 它们已计入上方「磁盘实测」占用，
        // 但不在包列表里，用户看得到占用却找不到可删的东西。这里显式列出 + 给清理入口。
        if (state.residuals.isNotEmpty() && state.loadWarning != LoadWarning.REGISTRY_DAMAGED) {
            SectionHeader(text = stringResource(R.string.packs_residuals_title))
            Text(
                text = stringResource(
                    R.string.packs_residuals_found,
                    state.residuals.size,
                    formatStorageBytes(state.residuals.sumOf { it.bytes })
                ),
                style = t.typography.body,
                color = t.colors.ink
            )
            Text(
                text = stringResource(R.string.packs_residuals_hint),
                style = t.typography.label,
                color = t.colors.inkFaint
            )
            LinguaTextButton(
                text = stringResource(R.string.packs_residuals_clean),
                onClick = onCleanResiduals,
                tone = TextButtonTone.DANGER
            )
            Spacer(Modifier.height(PacksSectionGap))
        }

        if (browsing) {
            Column(Modifier.fillMaxWidth().background(t.colors.paperDeep, t.cardShape).padding(t.spacing.m),
                verticalArrangement = Arrangement.spacedBy(t.spacing.s)) {
                if (!state.remote.fetched && !state.remote.loading && state.remote.error == null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.spacing.s)) {
                        Box(Modifier.background(t.colors.outline.copy(alpha = 0.45f), CircleShape).padding(t.spacing.s)) {
                            Icon(Icons.Outlined.MenuBook, null, tint = t.colors.accent, modifier = Modifier.size(t.iconSize))
                        }
                        Text(stringResource(R.string.ui_resources_unloaded), style = t.typography.body, fontWeight = FontWeight.SemiBold, color = t.colors.ink)
                    }
                    Text(stringResource(R.string.ui_resources_hint), style = t.typography.caption, color = t.colors.inkSoft)
                }
                PrimaryButton(stringResource(if (state.remote.loading) R.string.packs_remote_loading else R.string.ui_resources_fetch),
                    onClick = { onLoadRemotePacks(false) }, enabled = !state.remote.loading && state.remote.downloading == null && !state.installing,
                    modifier = Modifier.fillMaxWidth())
            }
            if (state.remote.loading || state.remote.downloading != null) {
                LinguaTextButton(text = stringResource(R.string.common_cancel), onClick = onCancelRemotePacks)
            }
            if (state.remote.fetched) {
                Text(text = stringResource(if (state.remote.origin == RemotePackOrigin.GITHUB)
                    R.string.packs_remote_source_github else R.string.packs_remote_source_server),
                    style = t.typography.caption, color = t.colors.inkFaint)
            }
            state.remote.error?.let { error ->
                Spacer(Modifier.height(PacksHintGap))
                Text(
                    text = stringResource(R.string.packs_remote_failed, error),
                    style = t.typography.caption,
                    color = t.colors.danger
                )
            }
            if (state.remote.fetched && !state.remote.loading && state.remote.error == null && state.remote.assets.isEmpty()) {
                Spacer(Modifier.height(PacksHintGap))
                Text(
                    text = stringResource(
                        if (state.remote.fetched) R.string.packs_remote_empty else R.string.packs_remote_none_yet
                    ),
                    style = t.typography.caption,
                    color = t.colors.inkFaint
                )
            }
            state.remote.assets.forEach { asset ->
                val localVersion = asset.packId?.let(installedVersions::get)
                val installed = localVersion != null && localVersion == asset.version
                Spacer(Modifier.height(t.spacing.s))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(text = asset.packId?.let { id -> "$id · ${asset.version}" } ?: asset.name,
                            style = t.typography.body, color = t.colors.ink)
                        if (installed) {
                            StatusChip(text = stringResource(R.string.pack_remote_installed_version), tone = StatusChipTone.SUCCESS)
                        }
                        if (onUse != null) {
                            if (asset.packId != null) Text(asset.name, style = t.typography.label)
                            asset.type?.let { Text(stringResource(packTypeLabel(it)), style = t.typography.label) }
                            if (showBookCompatibility) {
                                Text(stringResource(if (asset.bookId == null) R.string.pack_check_book_preview else R.string.pack_matches_book),
                                    style = t.typography.caption)
                            }
                            if (asset.packId == "ecdict") {
                                Text(stringResource(R.string.pack_ecdict_about), style = t.typography.caption)
                            }
                        }
                        if (asset.bytes > 0) {
                            Text(
                                text = formatStorageBytes(asset.bytes),
                                style = t.typography.label,
                                color = t.colors.inkFaint
                            )
                        }
                        if (state.remote.downloading == asset.name) {
                            state.remote.downloadPercent?.let { percent ->
                                Text(text = stringResource(R.string.packs_remote_progress, percent),
                                    style = t.typography.caption, color = t.colors.inkFaint)
                            }
                        }
                    }
                    LinguaTextButton(
                        text = stringResource(
                            when {
                                state.remote.downloading == asset.name -> R.string.packs_remote_downloading
                                installed -> R.string.pack_remote_redownload
                                onUse != null -> R.string.pack_download_preview
                                else -> R.string.packs_remote_download
                            }
                        ),
                        onClick = { onInstallRemotePack(asset) },
                        enabled = state.remote.downloading == null && !state.installing
                    )
                }
            }
            Spacer(Modifier.height(t.spacing.m))
            ResourceNavigationRow(stringResource(R.string.ui_resources_import), onInstallClick, Icons.Outlined.Download, enabled = !state.installing)
        }
        ResourceNavigationRow(stringResource(R.string.download_sources_title), onOpenDownloadSource)
        ResourceNavigationRow(stringResource(if (moreOptions) R.string.ui_resources_less else R.string.ui_resources_more), { moreOptions = !moreOptions })
        if (moreOptions) {
            Text(stringResource(if (ubuntuMirrorEnabled) R.string.download_fallback_on else R.string.download_fallback_off), style = t.typography.caption, color = t.colors.inkSoft)
            LinguaTextButton(stringResource(R.string.packs_remote_server), onClick = {
                onBrowseChange(true)
                onLoadRemotePacks(true)
            },
                enabled = !state.remote.loading && state.remote.downloading == null && !state.installing)
            extraActions()
            if (browsing) ResourceNavigationRow(stringResource(R.string.ui_resources_manage), { onBrowseChange(false) })
        }
        if (!browsing) {
            introduction()
            if (state.items.isEmpty() && emptyLabel != R.string.packs_empty) {
                Text(stringResource(emptyLabel), style = t.typography.caption, color = t.colors.inkSoft)
            }
            val dictionary = state.items.filter { it.type == PackType.DICTIONARY }
            val audio = state.items.filter { it.type == PackType.AUDIO }
            val voice = state.items.filter { it.type == PackType.VOICE }
            val bundle = state.items.filter { it.type == PackType.BUNDLE }

            if (dictionary.isNotEmpty()) {
                SectionHeader(text = stringResource(R.string.packs_section_dictionary))
                dictionary.forEach { item ->
                    PackRow(item, state.verifying, onUse) {
                        DictionaryActions(
                            item = item,
                            onSetActiveDictionary = onSetActiveDictionary,
                            onVerify = onVerify,
                            onUninstall = { onUninstallRequest(item) }
                        )
                    }
                }
            }
            if (audio.isNotEmpty()) {
                SectionHeader(text = stringResource(R.string.packs_section_audio))
                audio.forEach { item ->
                    PackRow(item, state.verifying, onUse) {
                        PackActions(
                            item = item,
                            onVerify = onVerify,
                            onUninstall = { onUninstallRequest(item) }
                        )
                    }
                }
            }
            if (voice.isNotEmpty()) {
                SectionHeader(text = stringResource(R.string.packs_section_voice))
                voice.forEach { item ->
                    PackRow(item, state.verifying, onUse) {
                        PackActions(
                            item = item,
                            onVerify = onVerify,
                            onUninstall = { onUninstallRequest(item) }
                        )
                    }
                }
            }
            // Q2-c02：集合包 —— 一个包捆绑多个成员包，安装时逐个装好。
            if (bundle.isNotEmpty()) {
                SectionHeader(text = stringResource(R.string.packs_section_bundle))
                bundle.forEach { item ->
                    Column(Modifier.fillMaxWidth()) {
                        PackRow(item, state.verifying, onUse) {
                            PackActions(
                                item = item,
                                onVerify = onVerify,
                                onUninstall = { onUninstallRequest(item) }
                            )
                        }
                        item.bundleMembers?.let { count ->
                            Text(
                                text = stringResource(R.string.packs_bundle_members, count),
                                style = t.typography.label,
                                color = t.colors.inkFaint,
                                modifier = Modifier.padding(bottom = PacksHintGap)
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 一个资源包的三行小卡：名称 +（生效徽章）+ 版本 / 明细 / 占用 + 操作。
 *
 * 四种包类型共用同一布局，差异只在 [actions] 与 [packDetail] 的文案。
 */
@Composable
private fun PackRow(
    item: PackUiItem,
    verifying: String?,
    onUse: ((PackUiItem) -> Unit)?,
    actions: @Composable () -> Unit
) {
    val t = LocalDesignTokens.current
    Column(Modifier.fillMaxWidth().padding(vertical = PacksRowVerticalPadding)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = packDisplayName(item),
                style = t.typography.body,
                color = t.colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            if (item.active) {
                Spacer(Modifier.width(t.spacing.s))
                // 「当前使用中」是个状态徽章，用 StatusChip 表达比裸文字更不容易看漏
                // （全局只有一个生效词典包，看漏的后果是查词结果与预期不符）。
                StatusChip(
                    text = stringResource(R.string.packs_active),
                    tone = StatusChipTone.ACCENT
                )
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = stringResource(R.string.packs_version, item.version),
                style = t.typography.label,
                color = t.colors.inkFaint
            )
        }
        Spacer(Modifier.height(PacksRowGap))
        Text(
            text = packDetail(item),
            style = t.typography.caption,
            color = t.colors.inkFaint
        )
        PackUseButton(item, onUse)
        Spacer(Modifier.height(PacksRowGap))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = formatStorageBytes(item.bytes),
                style = t.typography.label,
                color = t.colors.inkFaint
            )
            Spacer(Modifier.weight(1f))
            if (verifying == item.packId) {
                Text(
                    text = stringResource(R.string.packs_verifying),
                    style = t.typography.label,
                    color = t.colors.inkFaint
                )
            }
            actions()
        }
    }
}

@Composable
private fun DictionaryActions(
    item: PackUiItem,
    onSetActiveDictionary: (String?) -> Unit,
    onVerify: (String) -> Unit,
    onUninstall: () -> Unit
) {
    LinguaTextButton(
        text = stringResource(R.string.packs_verify),
        onClick = { onVerify(item.packId) }
    )
    if (item.active) {
        LinguaTextButton(
            text = stringResource(R.string.packs_restore_builtin),
            onClick = { onSetActiveDictionary(null) }
        )
    } else {
        LinguaTextButton(
            text = stringResource(R.string.packs_set_active),
            onClick = { onSetActiveDictionary(item.packId) }
        )
    }
    LinguaTextButton(text = stringResource(R.string.packs_uninstall), onClick = onUninstall, tone = TextButtonTone.DANGER)
}

@Composable
private fun PackActions(
    item: PackUiItem,
    onVerify: (String) -> Unit,
    onUninstall: () -> Unit
) {
    LinguaTextButton(
        text = stringResource(R.string.packs_verify),
        onClick = { onVerify(item.packId) }
    )
    LinguaTextButton(text = stringResource(R.string.packs_uninstall), onClick = onUninstall, tone = TextButtonTone.DANGER)
}

/**
 * 卸载确认框。
 *
 * 没有「弹层确认」原语，沿用 Material `AlertDialog`，但容器色/形状/按钮配色全部取 token
 * （与 `VocabularyScreen` 的确认框同一打法）。**确认按钮是危险动作**，故走
 * [LinguaTextButton] 的 `tone = TextButtonTone.DANGER`。
 */
@Composable
private fun PacksUninstallDialog(
    candidate: PackUiItem,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val t = LocalDesignTokens.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.packs_uninstall_title), style = t.typography.title) },
        text = {
            Text(
                text = stringResource(
                    R.string.packs_uninstall_message,
                    packDisplayName(candidate),
                    formatStorageBytes(candidate.bytes)
                ),
                style = t.typography.body
            )
        },
        confirmButton = {
            LinguaTextButton(text = stringResource(R.string.packs_uninstall), onClick = onConfirm, tone = TextButtonTone.DANGER)
        },
        dismissButton = {
            LinguaTextButton(text = stringResource(R.string.packs_cancel), onClick = onDismiss)
        },
        containerColor = t.colors.cardSurface,
        shape = t.cardShape
    )
}

@Composable
internal fun packDisplayName(item: PackUiItem): String {
    val zh = java.util.Locale.getDefault().language.startsWith("zh")
    return if (zh) item.nameZh.ifBlank { item.nameEn } else item.nameEn.ifBlank { item.nameZh }
}

@Composable
private fun packDetail(item: PackUiItem): String = when {
    item.dictionary != null -> {
        val words = item.dictionary.wordCount?.let {
            stringResource(R.string.packs_dictionary_words, it)
        } ?: stringResource(R.string.packs_dictionary_words_unknown)
        listOf(words, item.dictionary.source, item.dictionary.license)
            .filter(String::isNotBlank).joinToString(" · ")
    }

    item.audio != null -> {
        val book = item.audio.bookTitle
            ?: stringResource(R.string.packs_audio_book_missing)
        stringResource(
            R.string.packs_audio_detail,
            book,
            item.audio.chapters,
            item.audio.voice,
            item.audio.pipelineVersion
        )
    }

    item.voice != null -> stringResource(
        R.string.packs_voice_detail,
        item.voice.count,
        item.voice.cloneCount
    )

    else -> ""
}

// ── 组件专有几何常量 ──────────────────────────────────────────────
//
// 这一屏的纵向节奏沿用迁移前的实测值。间距梯只有 4/8/16/24/32/48，下面这些档位
// （10/12/6/14/18/2）在梯子里没有对应值，硬套会改变像素，而 P3 的验收前提是
// 「迁移前后视觉等价」。它们又都是这一屏自己的排布常量（不是「同一语义跨屏」的间距），
// 所以集中命名，而不是往梯子里塞 —— 梯子一旦被塞满特例，就没人能判断某个值该取哪档了。
//
// 唯一走 token 的是 8dp（= spacing.s）：它**在**梯子里，没有理由不用。
private val PacksTitleGap = 10.dp
private val PacksHeaderGap = 12.dp
private val PacksHintGap = 6.dp
private val PacksSectionGap = 10.dp
private val PacksEmptyGap = 14.dp
private val PacksBigGap = 18.dp
private val PacksRowGap = 2.dp
private val PacksRowVerticalPadding = 6.dp
