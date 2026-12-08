package com.linguareader.app.reader

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.linguareader.app.R
import com.linguareader.app.skin.LocalDesignTokens
import com.linguareader.shared.ai.AiSettings

/** Only the chosen ID is persisted here; credentials remain in the existing AI settings store. */
internal class ReaderExplanationProviderStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("reading_explanation_provider", Context.MODE_PRIVATE)

    fun load(): String = preferences.getString("provider_id", "").orEmpty()

    fun save(providerId: String) {
        check(preferences.edit().putString("provider_id", providerId).commit()) { "Cannot save explanation provider selection" }
    }
}

/** An absent pinned ID never falls through to a different provider without another user choice. */
internal fun resolveReaderExplanationSettings(settings: AiSettings, providerId: String): AiSettings? {
    if (!settings.powerEnabled || !settings.enabled) return null
    if (providerId.isBlank()) return settings.takeIf { it.remoteReady }
    val provider = settings.providers.singleOrNull { it.id == providerId } ?: return null
    if (provider.apiKey.isBlank()) return null
    return settings.copy(providers = listOf(provider), activeProviderId = provider.id).withActiveMirrored()
}

@Composable
internal fun ReaderExplanationProviderPicker(
    settings: AiSettings,
    selectedProviderId: String,
    enabled: Boolean,
    onSelect: (String) -> Unit
) {
    val tokens = LocalDesignTokens.current
    var expanded by remember { mutableStateOf(false) }
    val selected = settings.providers.singleOrNull { it.id == selectedProviderId }
    val missing = selectedProviderId.isNotBlank() && selected == null
    val followLabel = stringResource(R.string.reader_explain_provider_follow, settings.providerDisplayName)
    val label = when {
        selectedProviderId.isBlank() -> followLabel
        missing -> stringResource(R.string.reader_explain_provider_unavailable)
        else -> selected!!.displayLabel.ifBlank { selected.id }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(tokens.spacing.xs)) {
        Text(stringResource(R.string.reader_explain_provider_title), style = tokens.typography.caption, color = tokens.colors.inkSoft)
        Box {
            TextButton(enabled = enabled, onClick = { expanded = true },
                modifier = Modifier.testTag("reader_explanation_provider_menu")) { Text(label) }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                DropdownMenuItem(text = { Text(followLabel) }, enabled = enabled,
                    modifier = Modifier.testTag("reader_explanation_provider_follow"),
                    onClick = { expanded = false; onSelect("") })
                settings.providers.forEach { provider ->
                    DropdownMenuItem(text = { Text(provider.displayLabel.ifBlank { provider.id }) }, enabled = enabled,
                        modifier = Modifier.testTag("reader_explanation_provider_${provider.id}"),
                        onClick = { expanded = false; onSelect(provider.id) })
                }
            }
        }
        Text(stringResource(R.string.reader_explain_provider_hint), style = tokens.typography.caption, color = tokens.colors.inkSoft)
        when {
            missing -> Text(stringResource(R.string.reader_explain_provider_missing), style = tokens.typography.caption,
                color = tokens.colors.danger, modifier = Modifier.testTag("reader_explanation_provider_missing"))
            !settings.powerEnabled || !settings.enabled -> Text(stringResource(R.string.reader_explain_provider_offline),
                style = tokens.typography.caption, color = tokens.colors.inkSoft)
            selectedProviderId.isNotBlank() && selected?.apiKey.isNullOrBlank() -> Text(stringResource(R.string.reader_explain_provider_unconfigured),
                style = tokens.typography.caption, color = tokens.colors.inkSoft)
        }
        if (settings.providers.isEmpty()) Text(stringResource(R.string.reader_explain_provider_empty),
            style = tokens.typography.caption, color = tokens.colors.inkSoft)
    }
}
