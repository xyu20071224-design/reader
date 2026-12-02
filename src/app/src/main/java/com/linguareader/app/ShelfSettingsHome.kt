package com.linguareader.app

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.linguareader.app.components.SectionHeader
import com.linguareader.app.components.SettingRow
import com.linguareader.app.skin.LocalDesignTokens

internal enum class ShelfSettingsPage(@StringRes val title: Int) {
    Home(R.string.settings_home_title),
    Appearance(R.string.settings_appearance),
    Translation(R.string.settings_translation),
    Listening(R.string.settings_listening),
    Review(R.string.settings_review),
    Sync(R.string.sync_entry),
    SyncDetail(R.string.sync_detail_title),
    Storage(R.string.settings_storage),
    Packs(R.string.packs_title),
    OnlineAi(R.string.settings_online_ai),
    Updates(R.string.settings_updates),
    DownloadSources(R.string.download_sources_title),
    ReleaseHistory(R.string.release_history_title)
}

@Composable
internal fun ShelfSettingsHome(
    onlineAiEnabled: Boolean,
    updateNotice: String?,
    hasReleaseHistory: Boolean,
    onOpen: (ShelfSettingsPage) -> Unit
) {
    val t = LocalDesignTokens.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = t.spacing.l)) {
        SectionHeader(text = stringResource(R.string.settings_reading_group))
        SettingsLink(ShelfSettingsPage.Appearance, onOpen)
        SettingsLink(ShelfSettingsPage.Translation, onOpen)
        SettingsLink(ShelfSettingsPage.Listening, onOpen)
        SettingsLink(ShelfSettingsPage.Review, onOpen)
        SectionHeader(text = stringResource(R.string.settings_data_group))
        SettingsLink(ShelfSettingsPage.Sync, onOpen)
        SettingsLink(ShelfSettingsPage.Storage, onOpen)
        OnlineAiLink(onlineAiEnabled) { onOpen(ShelfSettingsPage.OnlineAi) }
        SectionHeader(text = stringResource(R.string.settings_updates_group))
        SettingsLink(ShelfSettingsPage.Updates, onOpen, updateNotice)
        if (hasReleaseHistory) SettingsLink(ShelfSettingsPage.ReleaseHistory, onOpen)
    }
}

@Composable
internal fun OnlineAiLink(enabled: Boolean, onOpen: () -> Unit) {
    SettingsLink(
        ShelfSettingsPage.OnlineAi,
        { onOpen() },
        stringResource(if (enabled) R.string.settings_online_ai_on else R.string.settings_online_ai_off)
    )
}

@Composable
private fun SettingsLink(page: ShelfSettingsPage, onOpen: (ShelfSettingsPage) -> Unit, summary: String? = null) {
    SettingRow(
        title = stringResource(page.title),
        subtitle = summary,
        onClick = { onOpen(page) },
        trailing = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) }
    )
}
