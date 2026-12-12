package com.linguareader.desktop

import com.linguareader.shared.ai.AiProviderProfile
import com.linguareader.shared.ai.AiSettings
import com.linguareader.shared.app.AppContext
import com.linguareader.shared.sync.SecretStore
import org.json.JSONArray
import org.json.JSONObject

class DesktopAiProfiles(context: AppContext, private val secrets: SecretStore) {
    private val prefs = context.prefs("translation_ai")

    @Synchronized
    fun load(): AiSettings {
        val value = JSONObject(prefs.getString("settings") ?: "{}")
        val profiles = value.optJSONArray("profiles") ?: JSONArray()
        return AiSettings(
            enabled = value.optBoolean("enabled"),
            activeProviderId = value.optString("active"),
            providers = (0 until profiles.length()).mapNotNull { index ->
                AiProviderProfile.fromJson(profiles.getJSONObject(index))?.let {
                    it.copy(apiKey = secrets.get(secretKey(it.id)).orEmpty())
                }
            }
        ).withActiveMirrored()
    }

    @Synchronized
    fun save(settings: AiSettings) {
        val oldIds = load().providers.map { it.id }.toSet()
        val profiles = JSONArray()
        for (profile in settings.providers) {
            if (profile.apiKey.isBlank()) secrets.remove(secretKey(profile.id))
            else secrets.put(secretKey(profile.id), profile.apiKey)
            profiles.put(profile.copy(apiKey = "").toJson().apply { remove("apiKey") })
        }
        prefs.putString(
            "settings", JSONObject()
                .put("enabled", settings.enabled)
                .put("active", settings.activeProviderId)
                .put("profiles", profiles).toString()
        )
        (oldIds - settings.providers.map { it.id }.toSet()).forEach { secrets.remove(secretKey(it)) }
    }

    private fun secretKey(id: String) = "translation-ai-$id"
}
