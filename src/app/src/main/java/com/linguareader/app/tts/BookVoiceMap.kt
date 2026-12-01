package com.linguareader.app.tts

import org.json.JSONArray
import org.json.JSONObject

/**
 * Per-book character → voice mapping (PLAN-MULTI-VOICE §3.3), persisted so a
 * character never changes voice between chapters or sessions (§5.3
 * 「一致性 > 单次正确」).
 *
 * - [narrator] is keyed by language ("en"/"zh") because a mixed book needs one
 *   narration voice per language;
 * - [characterVoice] is keyed by the canonical character name (lookups are
 *   case-insensitive);
 * - [userLocked] holds keys the user pinned by hand ([keyOf] / [narratorKey]);
 *   automatic assignment must never touch them;
 * - [engine] records which engine the map was computed for, so switching
 *   engines (different voice library) triggers a re-assignment that still
 *   keeps the locked entries.
 */
data class BookVoiceMap(
    val bookId: String,
    val narrator: Map<String, String> = emptyMap(),
    val characterVoice: Map<String, String> = emptyMap(),
    val userLocked: Set<String> = emptySet(),
    val engine: String = "",
    /** Locally detected character names and their languages, separate from the glossary. */
    val observedCharacters: Map<String, String> = emptyMap(),
    /** Normalized aliases pointing to the canonical names in the glossary. */
    val characterAliases: Map<String, String> = emptyMap(),
    /** Immutable designs by audio-cache identity, scoped to this book. */
    val contextVoicePrompts: Map<String, String> = emptyMap(),
    /** Previous alias pins that cannot safely be applied to one canonical role. */
    val inactiveAliasLocks: Map<String, String> = emptyMap()
) {
    val isEmpty: Boolean get() = narrator.isEmpty() && characterVoice.isEmpty()

    /**
     * Voice for a speaker tag, or null when the caller should fall back to its
     * own default (the unattributed "dialogue" marker always lands here).
     */
    fun voiceFor(speaker: String, language: String = TtsLanguage.ENGLISH): String? {
        val name = speaker.trim()
        if (name.isEmpty()) return null
        if (name.equals(SpeakerRuleTagger.NARRATOR, ignoreCase = true)) return narratorFor(language)
        return characterVoice.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }
            ?.value?.takeIf { it.isNotBlank() }
            ?: characterAliases[keyOf(name)]?.let(characterVoice::get)
                ?.takeIf { it.isNotBlank() }
    }

    /** Narration voice for [language], degrading to any configured narrator. */
    fun narratorFor(language: String): String? =
        (narrator[language] ?: narrator[language.lowercase()] ?: narrator[TtsLanguage.ENGLISH])
            ?.takeIf { it.isNotBlank() }
            ?: narrator.values.firstOrNull { it.isNotBlank() }

    fun isLocked(key: String): Boolean = userLocked.any { it.equals(key, ignoreCase = true) }

    /** Pins one speaker to a voice; user choices survive every re-assignment. */
    fun lock(speaker: String, voiceId: String): BookVoiceMap {
        val name = speaker.trim()
        if (name.isEmpty() || voiceId.isBlank()) return this
        if (name.equals(SpeakerRuleTagger.NARRATOR, ignoreCase = true)) {
            return lockNarrator(TtsLanguage.ENGLISH, voiceId)
        }
        val cleaned = characterVoice.filterKeys { !it.equals(name, ignoreCase = true) }
        return copy(
            characterVoice = cleaned + (name to voiceId),
            userLocked = userLocked + keyOf(name)
        )
    }

    fun lockNarrator(language: String, voiceId: String): BookVoiceMap {
        if (voiceId.isBlank()) return this
        return copy(
            narrator = narrator + (language to voiceId),
            userLocked = userLocked + narratorKey(language)
        )
    }

    /** Releases a pin so the assigner may move that speaker again. */
    fun unlock(speaker: String): BookVoiceMap {
        val name = speaker.trim()
        if (name.isEmpty()) return this
        val key = if (name.equals(SpeakerRuleTagger.NARRATOR, ignoreCase = true)) {
            narratorKey(TtsLanguage.ENGLISH)
        } else {
            keyOf(name)
        }
        return copy(
            userLocked = userLocked.filterNot { it.equals(key, ignoreCase = true) }.toSet(),
            inactiveAliasLocks = inactiveAliasLocks.filterKeys { !isNameOrAlias(it, key) }
        )
    }

    /** Removes a character's pin and mapping (roster entry was deleted). */
    fun removeCharacter(speaker: String): BookVoiceMap {
        val name = speaker.trim()
        if (name.isEmpty()) return this
        val cleaned = characterVoice.filterKeys { !it.equals(name, ignoreCase = true) }
        return copy(
            characterVoice = cleaned,
            userLocked = userLocked.filterNot { it.equals(keyOf(name), ignoreCase = true) }.toSet(),
            observedCharacters = observedCharacters.filterKeys { !it.equals(name, ignoreCase = true) },
            characterAliases = characterAliases.filterValues { !it.equals(name, ignoreCase = true) },
            inactiveAliasLocks = inactiveAliasLocks.filterKeys { !isNameOrAlias(it, keyOf(name)) }
        )
    }

    private fun isNameOrAlias(alias: String, name: String): Boolean =
        alias == name || characterAliases[alias]?.let(::keyOf) == name

    fun toJson(): JSONObject = JSONObject()
        .put("bookId", bookId)
        .put("narrator", JSONObject().apply { narrator.forEach { (k, v) -> put(k, v) } })
        .put("characterVoice", JSONObject().apply { characterVoice.forEach { (k, v) -> put(k, v) } })
        .put("userLocked", JSONArray().apply { userLocked.forEach { put(it) } })
        .put("engine", engine)
        .put("observedCharacters", JSONObject(observedCharacters))
        .put("characterAliases", JSONObject(characterAliases))
        .put("contextVoicePrompts", JSONObject(contextVoicePrompts))
        .put("inactiveAliasLocks", JSONObject(inactiveAliasLocks))

    companion object {
        /** Lock/lookup key of a character. */
        fun keyOf(name: String): String = name.trim().lowercase()

        /** Lock key of the narration voice of one language. */
        fun narratorKey(language: String): String = "narrator:" + language.trim().lowercase()

        fun fromJson(json: JSONObject): BookVoiceMap {
            fun stringMap(key: String): Map<String, String> {
                val obj = json.optJSONObject(key) ?: return emptyMap()
                val out = linkedMapOf<String, String>()
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val name = keys.next()
                    val value = obj.optString(name)
                    if (name.isNotBlank() && value.isNotBlank()) out[name] = value
                }
                return out
            }

            val locked = json.optJSONArray("userLocked")
            return BookVoiceMap(
                bookId = json.optString("bookId"),
                narrator = stringMap("narrator"),
                characterVoice = stringMap("characterVoice"),
                userLocked = if (locked == null) emptySet() else (0 until locked.length())
                    .mapNotNull { locked.optString(it).trim().takeIf(String::isNotBlank) }
                    .toSet(),
                engine = json.optString("engine"),
                observedCharacters = stringMap("observedCharacters"),
                characterAliases = stringMap("characterAliases"),
                contextVoicePrompts = stringMap("contextVoicePrompts"),
                inactiveAliasLocks = stringMap("inactiveAliasLocks")
            )
        }
    }
}
