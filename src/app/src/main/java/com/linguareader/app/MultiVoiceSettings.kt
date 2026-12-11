package com.linguareader.app

import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import java.io.File
import kotlinx.coroutines.CoroutineScope
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.Surface
import androidx.compose.material.icons.filled.PersonOutline
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.linguareader.app.components.LinguaTextButton
import com.linguareader.app.components.SectionHeader
import com.linguareader.app.components.SettingRow
import com.linguareader.app.data.Book
import com.linguareader.app.skin.LocalDesignTokens
import com.linguareader.app.multivoice.AnnotateListMaxHeight
import com.linguareader.app.multivoice.AnnotateRowVerticalPadding
import com.linguareader.app.multivoice.FieldGap
import com.linguareader.app.multivoice.InlineIconGap
import com.linguareader.app.multivoice.LabelGap
import com.linguareader.app.multivoice.ListHeaderBottomGap
import com.linguareader.app.multivoice.ListRowHorizontalPadding
import com.linguareader.app.multivoice.LoadingSpinnerSize
import com.linguareader.app.multivoice.LockIconSize
import com.linguareader.app.multivoice.MediumIconSize
import com.linguareader.app.multivoice.MiMoPanelGap
import com.linguareader.app.multivoice.PillHorizontalPadding
import com.linguareader.app.multivoice.PillWashAlpha
import com.linguareader.app.multivoice.RowIconSize
import com.linguareader.app.multivoice.RowVerticalGap
import com.linguareader.app.multivoice.SectionGap
import com.linguareader.app.multivoice.SectionRuleGap
import com.linguareader.app.multivoice.SmallIconSize
import com.linguareader.app.multivoice.VoicePickerMaxHeight
import com.linguareader.app.multivoice.AddCharacterDialog
import com.linguareader.app.multivoice.EditCharacterDialog
import com.linguareader.app.multivoice.VoicePickerTarget
import com.linguareader.app.multivoice.VoicePickerDialog
import com.linguareader.app.multivoice.GenderPill
import com.linguareader.app.multivoice.SystemEngineGuidance
import com.linguareader.app.multivoice.SystemVoiceAnnotateDialog
import com.linguareader.app.multivoice.VoiceRow
import com.linguareader.app.multivoice.characterSubtitle
import com.linguareader.app.multivoice.statusText
import com.linguareader.app.multivoice.MiMoCustomVoicesPanel
import com.linguareader.app.tts.BookVoiceMap
import com.linguareader.app.tts.CloudTtsSettings
import com.linguareader.app.tts.ContextVoiceDesign
import com.linguareader.app.tts.MiMoVoiceStore
import com.linguareader.app.tts.MultiVoiceStatus
import com.linguareader.app.tts.MultiVoiceStatusKind
import com.linguareader.app.tts.MultiVoiceSupport
import com.linguareader.app.tts.SystemTtsEngines
import com.linguareader.app.tts.SystemTtsVoices
import com.linguareader.app.tts.SystemVoiceAnnotation
import com.linguareader.app.tts.SystemVoiceInfo
import com.linguareader.app.tts.SystemVoiceStore
import com.linguareader.app.tts.TtsEngineMode
import com.linguareader.app.tts.TtsLanguage
import com.linguareader.app.tts.TtsPlaybackController
import com.linguareader.app.tts.VoiceAudition
import com.linguareader.app.tts.VoiceCharacter
import com.linguareader.app.tts.VoiceLibrary
import com.linguareader.app.tts.VoicePicker
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 多角色音色设置（PLAN-MULTI-VOICE §8, M4）。
 *
 * 开关随听书设置一起保存；角色/旁白的音色选择是即时生效的（写入书级音色映射的
 * 锁定项并让听书服务重载），可随时「恢复自动」交回自动分配。
 */
@Composable
internal fun MultiVoiceSection(
    settings: CloudTtsSettings,
    onSettingsChange: (CloudTtsSettings) -> Unit = {},
    preselectedBook: Book? = null,
    onOpenListeningSettings: (() -> Unit)? = null
) {
    val t = LocalDesignTokens.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // 本区块住在 ModalBottomSheet / AI 抽屉里，全局 Snackbar 会被弹层整个盖住，
    // 所以反馈走弹层内联状态（SettingsStatus 模式），不再出 Snackbar。
    var inlineNotice by remember { mutableStateOf<SettingsStatus?>(null) }
    LaunchedEffect(inlineNotice) {
        if (inlineNotice != null) {
            delay(2500)
            inlineNotice = null
        }
    }
    fun notify(value: SettingsStatus?) {
        inlineNotice = value
    }
    val engineSupported = MultiVoiceSupport.engineSupportsMultiVoice(
        settings,
        MultiVoiceSupport.systemUsableVoiceCount(context)
    )
    // 云引擎均支持多角色；SYSTEM（M5b §13.6）条件置灰 + 标注入口。
    val systemMode = settings.mode == TtsEngineMode.SYSTEM
    val auditionFailed = stringResource(R.string.multivoice_audition_failed)

    val bookId = preselectedBook?.id.orEmpty()
    var library by remember { mutableStateOf(VoiceLibrary()) }
    var voiceMap by remember { mutableStateOf<BookVoiceMap?>(null) }
    var characters by remember { mutableStateOf<List<VoiceCharacter>>(emptyList()) }
    var status by remember { mutableStateOf<MultiVoiceStatus?>(null) }
    var playingVoice by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    val unavailableVoiceLabel = stringResource(R.string.voice_pack_unavailable_preserved)
    val loadingVoiceLabel = stringResource(R.string.voice_pack_loading_selection)
    fun preservedVoiceLabel(id: String): String? =
        if (com.linguareader.shared.packs.VoicePackSource.isPackVoice(id) && library.byId(id) == null)
            if (loading) loadingVoiceLabel else unavailableVoiceLabel
        else null
    var reloadToken by remember { mutableIntStateOf(0) }
    var picker by remember { mutableStateOf<VoicePickerTarget?>(null) }
    var annotating by remember { mutableStateOf(false) }
    var addingCharacter by remember { mutableStateOf(false) }
    // 只记名字：增删别名/改属性后 characters 会整体刷新，弹层从最新列表取数据。
    var editTargetName by remember { mutableStateOf<String?>(null) }
    var deleteTarget by remember { mutableStateOf<VoiceCharacter?>(null) }
    val editTarget = characters.firstOrNull { it.name == editTargetName }

    suspend fun reload() {
        if (!settings.multiVoiceEnabled || !engineSupported || bookId.isBlank()) return
        loading = true
        val loadedLibrary = runCatching { MultiVoiceSupport.library(context, settings) }
            .getOrDefault(VoiceLibrary())
        val roster = runCatching { MultiVoiceSupport.characters(context, bookId) }
            .getOrDefault(emptyList())
        val map = runCatching {
            val repository = MultiVoiceSupport.voiceMapRepository(context)
            val effective = repository.ensureFor(
                bookId = bookId,
                library = loadedLibrary,
                narratorLanguages = MultiVoiceSupport.NARRATOR_LANGUAGES,
                reserved = MultiVoiceSupport.reservedVoices(settings),
                preferredNarrators = MultiVoiceSupport.mimoNarrators(settings)
            )
            // Settings shows the user's retained choices; playback uses the effective map.
            repository.load(bookId) ?: effective
        }.getOrNull()
        library = loadedLibrary
        characters = roster + if (settings.mode == TtsEngineMode.MIMO) {
            map?.observedCharacters.orEmpty().map { (name, language) ->
                VoiceCharacter(name, language = language)
            }
        } else {
            emptyList()
        }
        voiceMap = map
        status = MultiVoiceSupport.status(
            taggingReady = MultiVoiceSupport.taggingReady(context),
            rosterSize = roster.size,
            library = loadedLibrary,
            map = map,
            mimo = settings.mode == TtsEngineMode.MIMO
        )
        loading = false
    }

    LaunchedEffect(bookId, settings.mode, settings.multiVoiceEnabled, reloadToken) {
        reload()
    }

    /** 选定音色 = 锁定该说话人；服务重载后下一句生效。 */
    fun applyVoice(target: VoicePickerTarget, voiceId: String) {
        scope.launch {
            val repository = MultiVoiceSupport.voiceMapRepository(context)
            voiceMap = if (target.narratorLanguage != null) {
                repository.lockNarrator(bookId, target.narratorLanguage, voiceId)
            } else {
                repository.lock(bookId, target.speaker, voiceId)
            }
            TtsPlaybackController.onCloudSettingsChanged(context)
            notify(SettingsStatus.success(context.getString(R.string.multivoice_locked_notice, target.title)))
            reloadToken++
        }
    }

    /** 恢复自动：解除锁定并立刻重跑一次分配。 */
    fun releaseVoice(target: VoicePickerTarget) {
        scope.launch {
            val repository = MultiVoiceSupport.voiceMapRepository(context)
            val speaker = target.narratorLanguage?.let { BookVoiceMap.narratorKey(it) } ?: target.speaker
            repository.unlock(bookId, speaker)
            TtsPlaybackController.onCloudSettingsChanged(context)
            notify(SettingsStatus.success(context.getString(R.string.multivoice_released_notice, target.title)))
            reloadToken++
        }
    }

    fun audition(speaker: String, voiceId: String, speakerLanguage: String? = null) {
        if (voiceId.isBlank()) return
        if (playingVoice == voiceId) {
            VoiceAudition.stop()
            playingVoice = null
            return
        }
        playingVoice = voiceId
        scope.launch {
            val voiceLanguage = if (ContextVoiceDesign.isVoiceId(voiceId)) {
                speakerLanguage ?: TtsLanguage.ENGLISH
            } else {
                library.byId(voiceId)?.language ?: TtsLanguage.ENGLISH
            }
            val text = MultiVoiceSupport.sampleText(speaker, voiceLanguage)
            VoiceAudition.play(
                context = context,
                settings = settings,
                voiceId = voiceId,
                text = text,
                onFinished = { if (playingVoice == voiceId) playingVoice = null }
            ).onFailure {
                notify(SettingsStatus.danger(packVoiceFailureText(context, it) ?: it.message ?: auditionFailed))
                playingVoice = null
            }
        }
    }

    /** 标注对话框里的逐音色试听：语言取音色 locale 归一化结果（未知则按英文）。 */
    fun auditionSystemVoice(voice: SystemVoiceInfo) {
        if (playingVoice == voice.name) {
            VoiceAudition.stop()
            playingVoice = null
            return
        }
        playingVoice = voice.name
        scope.launch {
            val language = voice.assignerLanguage.ifBlank { TtsLanguage.ENGLISH }
            val text = MultiVoiceSupport.sampleText("", language)
            VoiceAudition.play(
                context = context,
                settings = settings,
                voiceId = voice.name,
                text = text,
                onFinished = { if (playingVoice == voice.name) playingVoice = null }
            ).onFailure {
                notify(SettingsStatus.danger(packVoiceFailureText(context, it) ?: it.message ?: auditionFailed))
                playingVoice = null
            }
        }
    }

    /** 手动添加角色：写进术语表（origin=manual），成功后刷新角色列表。 */
    fun addCharacter(name: String, gender: String): Boolean {
        if (bookId.isBlank()) {
            notify(SettingsStatus.danger(context.getString(R.string.multivoice_book_required)))
            return false
        }
        val clean = name.trim()
        if (clean.isEmpty()) {
            notify(SettingsStatus.danger(context.getString(R.string.multivoice_name_required)))
            return false
        }
        if (characters.any { it.name.equals(clean, ignoreCase = true) }) {
            notify(SettingsStatus.danger(context.getString(R.string.multivoice_character_exists, clean)))
            return false
        }
        scope.launch {
            val created = runCatching {
                MultiVoiceSupport.glossaryRepository(context)
                    .addManualCharacter(bookId, clean, gender)
            }.getOrNull()
            if (created == null) {
                notify(SettingsStatus.danger(context.getString(R.string.multivoice_add_failed)))
                return@launch
            }
            TtsPlaybackController.onCloudSettingsChanged(context)
            notify(SettingsStatus.success(context.getString(R.string.multivoice_character_added, clean)))
            reloadToken++
        }
        return true
    }

    /** 给角色加别名：写进术语表条目，LLM 标注的角色表随之更新。 */
    fun addAlias(character: VoiceCharacter, alias: String): Boolean {
        val clean = alias.trim()
        if (clean.isEmpty()) {
            notify(SettingsStatus.danger(context.getString(R.string.multivoice_alias_required)))
            return false
        }
        if (clean.equals(character.name, ignoreCase = true) ||
            character.aliases.any { it.equals(clean, ignoreCase = true) }
        ) {
            notify(SettingsStatus.danger(context.getString(R.string.multivoice_alias_exists)))
            return false
        }
        scope.launch {
            val updated = runCatching {
                MultiVoiceSupport.glossaryRepository(context)
                    .addAlias(bookId, character.name, clean)
            }.getOrNull()
            if (updated == null) {
                notify(SettingsStatus.danger(context.getString(R.string.multivoice_add_failed)))
                return@launch
            }
            notify(SettingsStatus.success(context.getString(R.string.multivoice_alias_added, clean)))
            reloadToken++
        }
        return true
    }

    /** 删除角色的一个别名。 */
    fun removeAlias(character: VoiceCharacter, alias: String) {
        scope.launch {
            val updated = runCatching {
                MultiVoiceSupport.glossaryRepository(context)
                    .removeAlias(bookId, character.name, alias)
            }.getOrNull()
            if (updated == null) {
                notify(SettingsStatus.danger(context.getString(R.string.multivoice_add_failed)))
                return@launch
            }
            notify(SettingsStatus.success(context.getString(R.string.multivoice_alias_removed, alias.trim())))
            reloadToken++
        }
    }

    /** 编辑角色：更新 性别/年龄组/风格/重要性，成功后刷新角色表。 */
    fun updateCharacterProperties(
        character: VoiceCharacter,
        gender: String,
        ageGroup: String,
        style: List<String>,
        importance: String
    ): Boolean {
        if (characters.none { it.name.equals(character.name, ignoreCase = true) }) {
            notify(SettingsStatus.danger(context.getString(R.string.multivoice_edit_failed)))
            return false
        }
        scope.launch {
            val updated = runCatching {
                MultiVoiceSupport.glossaryRepository(context)
                    .updateCharacter(bookId, character.name, gender, ageGroup, style, importance)
            }.getOrNull()
            if (updated == null) {
                notify(SettingsStatus.danger(context.getString(R.string.multivoice_edit_failed)))
                return@launch
            }
            notify(SettingsStatus.success(context.getString(R.string.multivoice_character_updated, character.name)))
            editTargetName = null
            reloadToken++
        }
        return true
    }

    /** 删除角色：清 glossary 条目 + 音色映射（含锁定），自动分配随之释放。 */
    fun deleteCharacter(character: VoiceCharacter) {
        scope.launch {
            val removedGlossary = runCatching {
                MultiVoiceSupport.glossaryRepository(context).remove(bookId, character.name)
            }.getOrNull()
            val clearedMap = runCatching {
                MultiVoiceSupport.voiceMapRepository(context)
                    .removeCharacter(bookId, character.name)
            }.getOrNull()
            if (removedGlossary == null) {
                notify(SettingsStatus.danger(context.getString(R.string.multivoice_delete_failed)))
                return@launch
            }
            TtsPlaybackController.onCloudSettingsChanged(context)
            notify(SettingsStatus.success(context.getString(R.string.multivoice_character_deleted, character.name)))
            deleteTarget = null
            reloadToken++
        }
    }

    if (preselectedBook == null) {
        Spacer(Modifier.height(SectionRuleGap))
        HorizontalDivider(color = t.colors.outline)
    }
    Spacer(Modifier.height(SectionGap))
    inlineNotice?.let {
        Spacer(Modifier.height(LabelGap))
        SettingsStatusText(it)
    }

    if (preselectedBook == null) {
        SettingRow(
            title = stringResource(R.string.multivoice_title),
            subtitle = when {
                settings.mode == TtsEngineMode.MIMO -> stringResource(R.string.multivoice_mimo_local_hint)
                engineSupported -> stringResource(R.string.multivoice_subtitle)
                systemMode -> stringResource(R.string.multi_voice_annotate_hint)
                else -> stringResource(R.string.multivoice_unsupported)
            },
            trailing = {
                Switch(
                    checked = settings.multiVoiceEnabled && engineSupported,
                    enabled = engineSupported,
                    onCheckedChange = { onSettingsChange(settings.copy(multiVoiceEnabled = it)) },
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

        // M5c（§13.5）：SYSTEM 模式三态引导（推荐 / 可切换 / 未安装），纯提示不自动切换。
        if (systemMode) {
            val openSettingsFailed = stringResource(R.string.multi_voice_system_settings_open_failed)
            SystemEngineGuidance(
                onOpenSettingsFailed = { notify(SettingsStatus.danger(openSettingsFailed)) }
            )
        }

        if (systemMode && !engineSupported) {
            LinguaTextButton(
                text = stringResource(R.string.multi_voice_annotate_entry),
                onClick = { annotating = true }
            )
        }

        // 标注对话框必须放在提前 return 之前：SYSTEM 引擎未完成标注时 engineSupported == false，
        // 否则入口按钮点了也不会弹出对话框。
        if (annotating) {
            SystemVoiceAnnotateDialog(
                playingVoice = playingVoice,
                onAudition = { voice -> auditionSystemVoice(voice) },
                onSave = { annotations ->
                    scope.launch {
                        val enginePackage = SystemTtsVoices.currentEngine(context)
                        if (enginePackage.isNotBlank()) {
                            // 以 voiceName 为 key 覆盖合并（对话框已把存量标注并入草稿）。
                            SystemVoiceStore.saveAnnotations(context, enginePackage, annotations)
                            SystemVoiceStore.setCurrentEngine(context, enginePackage)
                        }
                        notify(SettingsStatus.success(context.getString(R.string.multi_voice_saved)))
                        annotating = false
                        reloadToken++
                    }
                },
                onDismiss = { annotating = false }
            )
        }
        Text(stringResource(R.string.book_voice_location), style = t.typography.caption, color = t.colors.inkSoft)
        return
    }

    if (!engineSupported || !settings.multiVoiceEnabled) {
        Text(stringResource(R.string.book_voice_needs_setup), style = t.typography.caption, color = t.colors.inkSoft)
        if (onOpenListeningSettings != null) {
            LinguaTextButton(text = stringResource(R.string.tts_settings_title), onClick = onOpenListeningSettings)
        }
        return
    }

    status?.takeIf { it.kind == MultiVoiceStatusKind.NO_LIBRARY || it.kind == MultiVoiceStatusKind.NO_MAP }?.let {
        Spacer(Modifier.height(LabelGap))
        Text(statusText(it), style = t.typography.label, color = t.colors.inkSoft)
    }

    if (loading) {
        Spacer(Modifier.height(FieldGap))
        CircularProgressIndicator(color = t.colors.accent, modifier = Modifier.size(LoadingSpinnerSize))
        return
    }

    val map = voiceMap
    if (map == null) return

    Spacer(Modifier.height(t.spacing.l))
    Text(stringResource(R.string.ui_book_roles), style = t.typography.body, fontWeight = FontWeight.Bold, color = t.colors.ink)
    Spacer(Modifier.height(t.spacing.s))
    if (characters.isEmpty()) {
        Surface(color = t.colors.paperDeep, contentColor = t.colors.ink, shape = t.cardShape, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(t.spacing.m), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.spacing.s)) {
                Icon(Icons.Default.PersonOutline, null, tint = t.colors.accent)
                Column {
                    Text(stringResource(R.string.ui_book_characters_empty), style = t.typography.body, fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.ui_book_characters_body), style = t.typography.caption, color = t.colors.inkSoft)
                }
            }
        }
    }
    Button(onClick = { addingCharacter = true }, modifier = Modifier.fillMaxWidth().padding(top = t.spacing.s), shape = t.pillShape,
        colors = ButtonDefaults.buttonColors(containerColor = t.colors.accent, contentColor = t.colors.onAccent)) {
        Icon(Icons.Default.Add, null)
        Spacer(Modifier.width(t.spacing.s))
        Text(stringResource(R.string.multivoice_add_character))
    }
    if (addingCharacter) {
        AddCharacterDialog(
            onConfirm = { name, gender ->
                if (addCharacter(name, gender)) addingCharacter = false
            },
            onDismiss = { addingCharacter = false }
        )
    }
    characters
        .sortedWith(compareByDescending<VoiceCharacter> { it.importanceRank }.thenBy { it.key })
        .forEach { character ->
            val current = map.voiceFor(character.name).orEmpty()
            val target = VoicePickerTarget(
                speaker = character.name,
                title = character.name,
                language = character.language,
                gender = character.gender,
                narratorLanguage = null
            )
            VoiceRow(
                title = character.name,
                subtitle = characterSubtitle(character),
                currentVoice = current,
                currentVoiceLabel = if (ContextVoiceDesign.isVoiceId(current)) {
                    stringResource(R.string.multivoice_context_design)
                } else {
                    preservedVoiceLabel(current)
                },
                locked = map.isLocked(character.key),
                playing = playingVoice != null && playingVoice == current,
                onOpenPicker = { picker = target },
                onAudition = { audition(character.name, current, character.language) },
                onRelease = { releaseVoice(target) },
                onEdit = if (character.name in map.observedCharacters) null else {
                    { editTargetName = character.name }
                },
                onDelete = if (character.name in map.observedCharacters) null else {
                    { deleteTarget = character }
                }
            )
        }
    // 分区标题换成 SectionHeader：它的上下留白就是这一屏原本「区块间 12dp + 标题」的
    // token 版（spacing.l / spacing.s），不再另外叠 Spacer。
    Spacer(Modifier.height(t.spacing.l))
    Text(stringResource(R.string.multivoice_narrator_section), style = t.typography.body, fontWeight = FontWeight.Bold, color = t.colors.ink)
    MultiVoiceSupport.NARRATOR_LANGUAGES.forEach { language ->
        val target = VoicePickerTarget(
            speaker = "narrator",
            title = if (language == TtsLanguage.CHINESE) {
                stringResource(R.string.multivoice_narrator_zh)
            } else {
                stringResource(R.string.multivoice_narrator_en)
            },
            language = language,
            gender = null,
            narratorLanguage = language
        )
        VoiceRow(
            title = target.title,
            currentVoice = map.narratorFor(language).orEmpty(),
            currentVoiceLabel = preservedVoiceLabel(map.narratorFor(language).orEmpty()),
            locked = map.isLocked(BookVoiceMap.narratorKey(language)),
            playing = playingVoice != null && playingVoice == map.narratorFor(language),
            onOpenPicker = { picker = target },
            onAudition = { audition("narrator", map.narratorFor(language).orEmpty()) },
            onRelease = { releaseVoice(target) }
        )
    }

    if (settings.mode == TtsEngineMode.MIMO) {
        var customExpanded by remember { mutableStateOf(false) }
        HorizontalDivider(color = t.colors.outline)
        Row(Modifier.fillMaxWidth().clickable { customExpanded = !customExpanded }.padding(vertical = t.spacing.m), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.GraphicEq, null, tint = t.colors.accent)
            Column(Modifier.weight(1f).padding(horizontal = t.spacing.s)) {
                Text(stringResource(R.string.ui_book_custom), style = t.typography.body)
                Text(stringResource(R.string.ui_book_custom_body), style = t.typography.caption, color = t.colors.inkSoft)
            }
            Icon(Icons.Default.ChevronRight, null, tint = t.colors.inkSoft)
        }
        if (customExpanded) {
            MiMoCustomVoicesPanel(context, scope, { reloadToken++ }, { notify(it) }, playingVoice, { voice -> audition(voice.name, voice.id) })
        }
    }
    if (characters.isNotEmpty()) {
    Spacer(Modifier.height(LabelGap))
    Text(
        stringResource(R.string.multivoice_lock_hint),
        style = t.typography.label,
        color = t.colors.inkFaint
    )
    Spacer(Modifier.height(t.spacing.xs))
    // PLAN-MULTI-VOICE §12.3 红线：克隆音色的素材来源与 AI 合成标识。
    Text(
        stringResource(R.string.multivoice_clone_notice),
        style = t.typography.label,
        color = t.colors.inkFaint
    )

    }

    picker?.let { target ->
        val current = target.narratorLanguage?.let { map.narratorFor(it) }
            ?: map.voiceFor(target.speaker).orEmpty()
        VoicePickerDialog(
            target = target,
            library = library,
            currentVoice = current,
            locked = if (target.narratorLanguage != null) {
                map.isLocked(BookVoiceMap.narratorKey(target.narratorLanguage))
            } else {
                map.isLocked(BookVoiceMap.keyOf(target.speaker))
            },
            playingVoice = playingVoice,
            onAudition = { voice -> audition(target.speaker, voice, target.language) },
            onPick = { voice ->
                applyVoice(target, voice)
                picker = null
            },
            onRelease = {
                releaseVoice(target)
                picker = null
            },
            onDismiss = { picker = null },
            contextVoiceDesign = map.contextVoicePrompts[current]
        )
    }

    editTarget?.let { character ->
        EditCharacterDialog(
            character = character,
            onSave = { gender, ageGroup, style, importance ->
                if (updateCharacterProperties(character, gender, ageGroup, style, importance)) {
                    editTargetName = null
                }
            },
            onAddAlias = { alias -> addAlias(character, alias) },
            onRemoveAlias = { alias -> removeAlias(character, alias) },
            onDismiss = { editTargetName = null }
        )
    }

    deleteTarget?.let { character ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = t.colors.cardSurface,
            title = { Text(stringResource(R.string.multivoice_confirm_delete_title)) },
            text = { Text(stringResource(R.string.multivoice_confirm_delete_body, character.name)) },
            confirmButton = {
                // 删除是破坏性动作：刻意不是 LinguaTextButton（原语只有一种主色 accent），
                // 保留 Material TextButton 但配色取 token 的 danger —— 与 PacksSheet 的
                // DangerTextButton 同一打法，不写裸色值。文案与确认逻辑零改动。
                TextButton(
                    onClick = { deleteCharacter(character) },
                    colors = ButtonDefaults.textButtonColors(contentColor = t.colors.danger)
                ) {
                    Text(
                        stringResource(R.string.multivoice_delete_confirm),
                        color = t.colors.danger
                    )
                }
            },
            dismissButton = {
                LinguaTextButton(
                    text = stringResource(R.string.common_cancel),
                    onClick = { deleteTarget = null }
                )
            }
        )
    }
}
