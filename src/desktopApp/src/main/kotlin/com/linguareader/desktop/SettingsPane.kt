package com.linguareader.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.linguareader.shared.app.PreferencesStore
import com.linguareader.shared.data.LibraryRepository
import java.io.File

internal enum class DesktopSettingsPage(val title: String) {
    Home("设置"), Ai("AI 翻译服务"), Review("生词与复习"), Voice("听书与语音"), Sync("云同步"), Storage("存储与资源包"), Packs("资源包")
}

@Composable
internal fun SettingsPane(
    page: DesktopSettingsPage,
    reviewPrefs: PreferencesStore,
    voiceSettings: DesktopCloudTtsSettings,
    voicePrefs: PreferencesStore,
    characterVoices: DesktopCharacterVoices,
    library: LibraryRepository,
    home: File,
    sync: DesktopSyncController,
    onOpen: (DesktopSettingsPage) -> Unit,
    packs: DesktopPackController,
    translation: DesktopTranslationService,
    storage: DesktopStorage,
    downloads: DesktopChapterDownloads,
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
                SettingsLink(DesktopSettingsPage.Ai, onOpen)
                SettingsLink(DesktopSettingsPage.Sync, onOpen)
                SettingsLink(DesktopSettingsPage.Storage, onOpen)
            }
            DesktopSettingsPage.Packs -> PacksPane(packs)
            DesktopSettingsPage.Review -> ReviewSettingsSection(reviewPrefs)
            DesktopSettingsPage.Voice -> VoiceSettingsSection(voiceSettings, voicePrefs, library, characterVoices, onSaveVoice)
            DesktopSettingsPage.Ai -> AiProfilesSection(translation)
            DesktopSettingsPage.Sync -> SyncSettingsSection(sync)
            DesktopSettingsPage.Storage -> {
                Text("本机数据目录", style = MaterialTheme.typography.titleMedium)
                Text(home.absolutePath)
                DesktopStorageSection(storage)
                SavedChapterStorageSettings(downloads)
                OutlinedButton(onClick = { onOpen(DesktopSettingsPage.Packs) }) { Text("管理资源包") }
            }
        }
    }
}

@Composable
private fun SettingsLink(page: DesktopSettingsPage, onOpen: (DesktopSettingsPage) -> Unit) {
    OutlinedButton(onClick = { onOpen(page) }) { Text(page.title) }
}
