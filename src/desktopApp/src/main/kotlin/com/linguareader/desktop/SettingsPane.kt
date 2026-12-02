package com.linguareader.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.linguareader.shared.app.PreferencesStore
import java.io.File

internal enum class DesktopSettingsPage(val title: String) {
    Home("设置"), Review("生词与复习"), Voice("听书与语音"), Sync("云同步"), Storage("存储与资源包"), Packs("资源包")
}

@Composable
internal fun SettingsPane(
    page: DesktopSettingsPage,
    reviewPrefs: PreferencesStore,
    voiceSettings: DesktopCloudTtsSettings,
    home: File,
    sync: DesktopSyncController,
    onOpen: (DesktopSettingsPage) -> Unit,
    packs: DesktopPackController,
    onSaveVoice: (DesktopCloudTtsSettings) -> Unit,
    onBack: () -> Unit
) {
    val homeScroll = rememberScrollState()
    val detailScroll = androidx.compose.runtime.key(page) { rememberScrollState() }
    // The pack manager supplies its own scrolling content.
    val contentLayout = if (page == DesktopSettingsPage.Packs) Modifier else {
        Modifier.verticalScroll(if (page == DesktopSettingsPage.Home) homeScroll else detailScroll).padding(24.dp)
    }
    Column(
        Modifier.fillMaxSize().then(contentLayout),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (page != DesktopSettingsPage.Home) {
            val backLayout = if (page == DesktopSettingsPage.Packs) Modifier.padding(start = 24.dp) else Modifier
            TextButton(onClick = onBack, modifier = backLayout) { Text("返回") }
        }
        if (page != DesktopSettingsPage.Packs) Text(page.title, style = MaterialTheme.typography.headlineSmall)
        when (page) {
            DesktopSettingsPage.Home -> {
                Text("阅读与学习", style = MaterialTheme.typography.titleMedium)
                SettingsLink(DesktopSettingsPage.Review, onOpen)
                SettingsLink(DesktopSettingsPage.Voice, onOpen)
                Text("数据与服务", style = MaterialTheme.typography.titleMedium)
                SettingsLink(DesktopSettingsPage.Sync, onOpen)
                SettingsLink(DesktopSettingsPage.Storage, onOpen)
            }
            DesktopSettingsPage.Packs -> PacksPane(packs)
            DesktopSettingsPage.Review -> ReviewSettingsSection(reviewPrefs)
            DesktopSettingsPage.Voice -> VoiceSettingsSection(voiceSettings, onSaveVoice)
            DesktopSettingsPage.Sync -> SyncSettingsSection(sync)
            DesktopSettingsPage.Storage -> {
                Text("本机数据目录", style = MaterialTheme.typography.titleMedium)
                Text(home.absolutePath)
                OutlinedButton(onClick = { onOpen(DesktopSettingsPage.Packs) }) { Text("管理资源包") }
            }
        }
    }
}

@Composable
private fun SettingsLink(page: DesktopSettingsPage, onOpen: (DesktopSettingsPage) -> Unit) {
    OutlinedButton(onClick = { onOpen(page) }) { Text(page.title) }
}

@Composable
private fun VoiceSettingsSection(saved: DesktopCloudTtsSettings, onSave: (DesktopCloudTtsSettings) -> Unit) {
    var draft by remember(saved) { mutableStateOf(saved) }
    var notice by remember { mutableStateOf("") }
    fun edit(value: DesktopCloudTtsSettings) {
        draft = value
        notice = ""
    }
    Text("此设备上所有书籍共用以下朗读服务器和默认音色。")
    OutlinedTextField(value = draft.serverUrl, onValueChange = { edit(draft.copy(serverUrl = it)) },
        label = { Text("服务器地址（OpenAI 兼容）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(value = draft.serverToken, onValueChange = { edit(draft.copy(serverToken = it)) },
        label = { Text("Token（可选）") }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth())
    OutlinedTextField(value = draft.voice, onValueChange = { edit(draft.copy(voice = it)) },
        label = { Text("默认音色（default 自动选择）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    Button(enabled = draft != saved, onClick = {
        try {
            val value = draft.copy(serverUrl = draft.serverUrl.trim(), voice = draft.voice.trim().ifEmpty { "default" })
            onSave(value)
            draft = value
            notice = "语音设置已保存"
        } catch (failure: Exception) {
            notice = "语音设置保存失败：${failure.message.orEmpty()}"
        }
    }) { Text("保存语音设置") }
    if (notice.isNotEmpty()) Text(notice, style = MaterialTheme.typography.labelMedium)
}
