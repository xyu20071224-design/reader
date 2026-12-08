package com.linguareader.shared.ai

import org.json.JSONArray
import org.json.JSONObject

/** Plain text of one chapter, used as AI book-context input. */
data class ChapterText(
    val index: Int,
    val title: String,
    val text: String
)

/** One book-specific term: character, place or recurring vocabulary. */
data class ContextTerm(
    val term: String,
    val translation: String = "",
    val note: String = ""
) {
    fun toJson(): JSONObject = JSONObject()
        .put("term", term)
        .put("translation", translation)
        .put("note", note)

    companion object {
        fun fromJson(json: JSONObject) = ContextTerm(
            term = json.optString("term"),
            translation = json.optString("translation"),
            note = json.optString("note")
        )
    }
}

/**
 * Voice-facing character profile (PLAN-MULTI-VOICE §3.2).
 *
 * Produced as a by-product of the book context profile (D1: 语境档案书级生成时
 * 顺带产出角色画像表), merged into the per-book glossary so the user can edit
 * it, and consumed by the M2 speaker tagger (roster + aliases) and the M3
 * voice assigner (gender / age / style / importance).
 */
data class CharacterProfile(
    /** Canonical name, e.g. "Gandalf". */
    val name: String,
    /** Alternative names normalised onto [name], e.g. "Mithrandir". */
    val aliases: List<String> = emptyList(),
    /** male / female / unknown (blank = unknown). */
    val gender: String = "",
    /** child / young / adult / elderly / unknown (blank = unknown). */
    val ageGroup: String = "",
    /** Free-form voice hints: calm, deep, lively… */
    val style: List<String> = emptyList(),
    /** major / medium / minor — drives M3 assignment order. */
    val importance: String = IMPORTANCE_MINOR,
    /** Hard constraint for voice assignment ("en" / "zh"). */
    val language: String = "en",
    val confidence: Float = 0f,
    /** auto / local / manual — same vocabulary as [GlossaryEntry.origin]. */
    val origin: String = "auto",
    /** Stable speaking traits from the book, passed to the voice designer. */
    val voiceDesign: String = ""
) {
    /** Stable key: one profile per lowercase name. */
    val key: String get() = name.trim().lowercase()

    /** Assignment order for M3: major first, minor last. */
    val importanceRank: Int
        get() = when (importance.lowercase()) {
            IMPORTANCE_MAJOR -> 3
            IMPORTANCE_MEDIUM -> 2
            else -> 1
        }

    fun toJson(): JSONObject = JSONObject()
        .put("name", name)
        .put("aliases", jsonStringArray(aliases))
        .put("gender", gender)
        .put("ageGroup", ageGroup)
        .put("style", jsonStringArray(style))
        .put("importance", importance)
        .put("language", language)
        .put("confidence", confidence.toDouble())
        .put("origin", origin)
        .put("voiceDesign", voiceDesign)

    companion object {
        const val IMPORTANCE_MAJOR = "major"
        const val IMPORTANCE_MEDIUM = "medium"
        const val IMPORTANCE_MINOR = "minor"

        fun fromJson(json: JSONObject) = CharacterProfile(
            name = json.optString("name").trim(),
            aliases = json.stringList("aliases"),
            gender = json.optString("gender").trim(),
            ageGroup = json.optString("ageGroup").trim(),
            style = json.stringList("style"),
            importance = json.optString("importance", IMPORTANCE_MINOR).trim()
                .ifBlank { IMPORTANCE_MINOR },
            language = json.optString("language", "en").trim().ifBlank { "en" },
            confidence = json.optDouble("confidence", 0.0).toFloat(),
            origin = json.optString("origin", "auto").trim().ifBlank { "auto" },
            voiceDesign = json.voiceDesign()
        )
    }
}

/**
 * Book-level translation context generated once per book and stored locally.
 *
 * The DeepSeek implementation produces this from the book text; the local
 * lightweight implementation derives a smaller version from word statistics.
 */
data class BookContextProfile(
    val bookId: String,
    val bookTitle: String,
    val summary: String = "",
    val characters: List<ContextTerm> = emptyList(),
    val places: List<ContextTerm> = emptyList(),
    val glossary: List<ContextTerm> = emptyList(),
    /** Voice-facing character profiles (multi-voice M2, D1). */
    val characterProfiles: List<CharacterProfile> = emptyList(),
    val styleNotes: List<String> = emptyList(),
    /** Backend that produced this profile ("deepseek" or "local"). */
    val source: String = "local"
) {
    fun toJson(): JSONObject = JSONObject()
        .put("bookId", bookId)
        .put("bookTitle", bookTitle)
        .put("summary", summary)
        .put("characters", JSONArray().apply { characters.forEach { put(it.toJson()) } })
        .put("places", JSONArray().apply { places.forEach { put(it.toJson()) } })
        .put("glossary", JSONArray().apply { glossary.forEach { put(it.toJson()) } })
        .put(
            "characterProfiles",
            JSONArray().apply { characterProfiles.forEach { put(it.toJson()) } }
        )
        .put("styleNotes", JSONArray().apply { styleNotes.forEach { put(it) } })
        .put("source", source)

    companion object {
        fun fromJson(json: JSONObject): BookContextProfile {
            fun terms(key: String): List<ContextTerm> {
                val array = json.optJSONArray(key) ?: return emptyList()
                return (0 until array.length()).map { ContextTerm.fromJson(array.getJSONObject(it)) }
            }

            fun strings(key: String): List<String> {
                val array = json.optJSONArray(key) ?: return emptyList()
                return (0 until array.length()).map { array.getString(it) }
            }

            return BookContextProfile(
                bookId = json.optString("bookId"),
                bookTitle = json.optString("bookTitle"),
                summary = json.optString("summary"),
                characters = terms("characters"),
                places = terms("places"),
                glossary = terms("glossary"),
                characterProfiles = json.optJSONArray("characterProfiles")?.let { array ->
                    (0 until array.length()).mapNotNull { index ->
                        array.optJSONObject(index)
                            ?.let(CharacterProfile::fromJson)
                            ?.takeIf { it.name.isNotBlank() }
                    }
                }.orEmpty(),
                styleNotes = strings("styleNotes"),
                source = json.optString("source", "local")
            ).withCanonicalCharacters()
        }
    }
}

/** Everything sent to the AI layer for one tapped-word lookup. */
data class AiLookupRequest(
    val bookId: String,
    val bookTitle: String,
    val surfaceWord: String,
    val headword: String,
    val sentence: String,
    val paragraph: String,
    val localSenses: List<String>,
    val localDefinitions: List<String>,
    val matchedPhrase: String?,
    val glossary: List<GlossaryEntry> = emptyList()
)

/** Contextual answer shown as an enhancement above the local dictionary. */
data class AiLookupResult(
    val headword: String,
    val contextualMeaning: String,
    val explanation: String = "",
    val phrase: String? = null,
    val source: String
)

/**
 * 点词 AI 查询的完整结果（2026-08-24 #3 缺陷修复）。
 *
 * [result] 为 null 表示「没有语境可显示」；[remoteFailed] 单独标记
 * 「远程 AI 尝试过但失败、已降级本地」——此前这个失败被静默吞掉，Key/端点
 * 配错的用户点词「毫无动静」。两者正交：远程失败后本地兜底可能仍有结果，
 * 也可能没有，但失败信号都必须让界面知道。
 */
data class AiLookupOutcome(
    val result: AiLookupResult?,
    val remoteFailed: Boolean = false
)

/** Provider-agnostic AI settings; stored locally, never in source control. */
/**
 * 用户配置的模型服务商（复刻 dsh 自定义服务商：URL + API Key + 协议）。
 * [apiKey] 在内存里是明文，落盘由 [com.linguareader.app.ai.AiSettingsStore]
 * 经 CloudKeyStore 加密。
 */
data class AiProviderProfile(
    /** 稳定标识；新增时由 UI 生成 UUID，"default" 留给旧配置迁移。 */
    val id: String,
    val name: String = "",
    val baseUrl: String = "",
    val apiKey: String = "",
    val protocol: String = AiProtocol.OPENAI_COMPAT,
    val model: String = ""
) {
    /** 列表行的主文案：显示名缺省回退模型名。 */
    val displayLabel: String get() = name.trim().ifBlank { model.trim() }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("baseUrl", baseUrl)
        .put("apiKey", apiKey)
        .put("protocol", protocol)
        .put("model", model)

    companion object {
        /** 旧版单插槽配置迁移出来的首个服务商保留此 id。 */
        const val DEFAULT_ID = "default"

        fun fromJson(json: JSONObject): AiProviderProfile? {
            val id = json.optString("id").trim()
            if (id.isBlank()) return null
            return AiProviderProfile(
                id = id,
                name = json.optString("name"),
                baseUrl = json.optString("baseUrl"),
                apiKey = json.optString("apiKey"),
                protocol = json.optString("protocol", AiProtocol.OPENAI_COMPAT)
                    .ifBlank { AiProtocol.OPENAI_COMPAT },
                model = json.optString("model")
            )
        }
    }
}

/** 三种线路协议；取值沿用 dsh/pi-ai 的命名，便于对齐文档。 */
object AiProtocol {
    /** OpenAI 兼容 chat/completions：DeepSeek/Kimi/Qwen/GLM/OpenRouter/Ollama 等绝大多数端点。 */
    const val OPENAI_COMPAT = "openai-completions"
    /** Anthropic 官方 /v1/messages。 */
    const val ANTHROPIC = "anthropic"
    /** Google Gemini 官方 :generateContent。 */
    const val GEMINI = "google-gemini"

    val ALL = listOf(OPENAI_COMPAT, ANTHROPIC, GEMINI)
}

data class AiSettings(
    val enabled: Boolean = false,
    val apiKey: String = "",
    val baseUrl: String = "https://api.deepseek.com",
    val model: String = "deepseek-v4-flash",
    /** Master switch for all networked AI; when false the app stays fully offline. */
    val powerEnabled: Boolean = true,
    /** 已配置的服务商列表；旧字段 apiKey/baseUrl/model 始终是生效服务商的镜像值。 */
    val providers: List<AiProviderProfile> = emptyList(),
    val activeProviderId: String = ""
) {
    /** Remote AI is only used when the user enabled it and supplied a key. */
    val remoteReady: Boolean get() = enabled && apiKey.isNotBlank()

    /** 生效服务商：activeProviderId 未命中（被删/未设）时回退首个。 */
    val activeProvider: AiProviderProfile?
        get() = providers.firstOrNull { it.id == activeProviderId } ?: providers.firstOrNull()

    /**
     * 生效协议：直接构造 [AiSettings]（未带 providers 的旧路径与测试）时
     * 默认 OpenAI 兼容，与历史行为一致。
     */
    val effectiveProtocol: String
        get() = activeProvider?.protocol?.takeIf { it.isNotBlank() } ?: AiProtocol.OPENAI_COMPAT

    /** 生效服务商显示名：名称 → 模型名 → 「DeepSeek」逐级回退。 */
    val providerDisplayName: String
        get() = activeProvider?.let { it.displayLabel.ifBlank { null } } ?: "DeepSeek"

    /**
     * 把生效服务商镜像回旧字段。UI 保存与 [AiSettingsStore.save] 都走这一步，
     * 让所有只认旧字段的读者（仓库 gate、MultiVoiceSupport、降级安装）继续工作。
     */
    fun withActiveMirrored(): AiSettings {
        val active = activeProvider ?: return this
        return copy(apiKey = active.apiKey, baseUrl = active.baseUrl, model = active.model)
    }
}

/**
 * Per-book generation status shown in the UI.
 *
 * [degraded] is set when a remote backend was configured (a DeepSeek key is
 * present) but generation failed and silently fell back to the offline local
 * glossary. Such a book is *not* `ready` — showing "就绪" there would claim the
 * remote AI context works when it actually degraded to local (bad key / wrong
 * endpoint / no connectivity).
 */
data class AiBookStatus(
    val generating: Boolean = false,
    val ready: Boolean = false,
    val error: String? = null,
    val degraded: Boolean = false
)

/** Thrown when the remote AI provider fails. */
class AiRequestException(message: String) : Exception(message)

/** One book-specific glossary entry, editable by the user. */
data class GlossaryEntry(
    val term: String,
    val translation: String = "",
    val kind: String = "custom",
    val note: String = "",
    val enabled: Boolean = true,
    val origin: String = "manual",
    val updatedAt: Long = 0L,
    // Character-profile fields (multi-voice M2, PLAN-MULTI-VOICE 3.2/7):
    // only meaningful for kind == "character"; the glossary is the single
    // editable home of the speaker roster.
    val aliases: List<String> = emptyList(),
    val gender: String = "",
    val ageGroup: String = "",
    val style: List<String> = emptyList(),
    val importance: String = "",
    val language: String = "",
    val voiceDesign: String = "",
    /** Glossary display override: null = automatic, empty = independent, otherwise the main term key. */
    val aliasOf: String? = null
) {
    /** Identity of this spelling, independent of typography and case. */
    val key: String get() = glossaryTermKey(term)

    /** Character view of this entry; null for non-character entries. */
    fun characterProfile(): CharacterProfile? {
        if (kind != KIND_CHARACTER || term.isBlank()) return null
        return CharacterProfile(
            name = term,
            aliases = aliases,
            gender = gender,
            ageGroup = ageGroup,
            style = style,
            importance = importance.ifBlank { CharacterProfile.IMPORTANCE_MINOR },
            language = language.ifBlank { "en" },
            origin = origin,
            voiceDesign = voiceDesign
        )
    }

    /**
     * Merges an auto-generated [CharacterProfile] into this entry.
     *
     * Manual entries keep every attribute the user actually filled in
     * (origin=manual wins, the same rule [BookGlossaryRepository] already
     * applies to translations); blank attributes are filled from the profile.
     * Aliases are always unioned - an extra alias only ever helps the speaker
     * tagger recognise a name.
     */
    fun mergeProfile(profile: CharacterProfile): GlossaryEntry {
        val manual = origin == "manual"
        fun pick(mine: String, theirs: String): String =
            if (manual && mine.isNotBlank()) mine else theirs.ifBlank { mine }
        val mergedAliases = (aliases + profile.aliases)
            .map(String::trim)
            .filter { it.isNotBlank() && glossaryTermKey(it) != key }
            .distinctBy(::glossaryTermKey)
        return copy(
            kind = KIND_CHARACTER,
            aliases = mergedAliases,
            gender = pick(gender, profile.gender),
            ageGroup = pick(ageGroup, profile.ageGroup),
            style = if (manual && style.isNotEmpty()) style else profile.style.ifEmpty { style },
            importance = pick(importance, profile.importance),
            language = pick(language, profile.language),
            voiceDesign = pick(voiceDesign, profile.voiceDesign)
        )
    }

    fun toJson(): JSONObject = JSONObject()
        .put("term", term)
        .put("translation", translation)
        .put("kind", kind)
        .put("note", note)
        .put("enabled", enabled)
        .put("origin", origin)
        .put("updatedAt", updatedAt)
        .put("aliases", jsonStringArray(aliases))
        .put("gender", gender)
        .put("ageGroup", ageGroup)
        .put("style", jsonStringArray(style))
        .put("importance", importance)
        .put("language", language)
        .put("voiceDesign", voiceDesign)
        .put("aliasOf", aliasOf)

    companion object {
        const val KIND_CHARACTER = "character"
        const val KIND_CHARACTER_ALIAS = "character_alias"

        fun fromJson(json: JSONObject) = GlossaryEntry(
            term = json.optString("term"),
            translation = json.optString("translation"),
            kind = json.optString("kind", "custom"),
            note = json.optString("note"),
            enabled = json.optBoolean("enabled", true),
            origin = json.optString("origin", "manual"),
            updatedAt = json.optLong("updatedAt"),
            aliases = json.stringList("aliases"),
            gender = json.optString("gender").trim(),
            ageGroup = json.optString("ageGroup").trim(),
            style = json.stringList("style"),
            importance = json.optString("importance").trim(),
            language = json.optString("language").trim(),
            voiceDesign = json.voiceDesign(),
            aliasOf = if (json.isNull("aliasOf")) null else json.optString("aliasOf")
        )
    }
}

/** Per-book glossary, stored separately from the AI context profile. */
data class BookGlossary(
    val bookId: String,
    val entries: List<GlossaryEntry> = emptyList()
) {
    /**
     * 历史脏数据清理：旧版 [LocalGlossaryTranslator] 把句首大写的功能词
     * （And/As/At…）当成了专名，随语境档案导进术语表，在多角色面板里显示为
     * 「角色」。读取时按同一张停用词表过滤；用户手动添加的条目永远保留。
     */
    fun sanitized(): BookGlossary {
        val byKey = entries
            .filterNot { it.origin != "manual" && it.key in LocalGlossaryTranslator.STOP_WORDS }
            .groupBy { it.key }
        return copy(entries = byKey.values.map { spellings ->
            val preferred = spellings.maxWith(compareBy<GlossaryEntry> { it.origin == "manual" }
                .thenBy { it.updatedAt }
                .thenBy { it.translation.isNotBlank() })
            val parent = preferred.aliasOf?.let(::glossaryTermKey)
                ?: spellings.mapNotNull { it.aliasOf?.let(::glossaryTermKey) }.distinct().singleOrNull()
            preferred.copy(
                aliases = spellings.flatMap { it.aliases }
                    .filter { it.isNotBlank() && glossaryTermKey(it) != preferred.key }
                    .distinctBy(::glossaryTermKey),
                aliasOf = parent?.takeUnless { it == preferred.key }
            )
        })
    }

    fun toJson(): JSONObject = JSONObject()
        .put("bookId", bookId)
        .put("entries", JSONArray().apply { entries.forEach { put(it.toJson()) } })

    companion object {
        fun fromJson(json: JSONObject): BookGlossary {
            val array = json.optJSONArray("entries") ?: return BookGlossary(json.optString("bookId"))
            return BookGlossary(
                bookId = json.optString("bookId"),
                entries = (0 until array.length()).map { GlossaryEntry.fromJson(array.getJSONObject(it)) }
            )
        }
    }
}

/** Fold only typographic variants. Keep the spelling saved for display. */
fun glossaryTermKey(term: String): String = term.glossarySpelling().lowercase()

/** When supplied, [sourceOffsets] maps each normalized character back to its original index. */
private fun String.glossarySpelling(sourceOffsets: IntArray? = null): String = buildString(length) {
    var space = -1
    for (index in this@glossarySpelling.indices) {
        val char = this@glossarySpelling[index]
        if (char.isWhitespace()) {
            if (isNotEmpty() && space == -1) space = index
            continue
        }
        if (space >= 0) {
            sourceOffsets?.set(length, space)
            append(' ')
            space = -1
        }
        sourceOffsets?.set(length, index)
        append(when (char) {
            '\u2018', '\u2019' -> '\''
            '\u2010', '\u2011' -> '-'
            in '\uFF01'..'\uFF5E' -> char - 0xFEE0
            else -> char
        })
    }
}

/** A glossary term found inside a sentence, with its original surface text. */
data class GlossaryMatch(
    val entry: GlossaryEntry,
    val text: String,
    val start: Int,
    val endExclusive: Int
)

/**
 * Longest-first, non-overlapping matches of enabled glossary entries.
 *
 * Azure's dynamic dictionary markup is case-sensitive, so we keep the exact
 * surface text from the sentence while matching case-insensitively. Every
 * non-overlapping occurrence of a term is returned (BUG-020: stopping at the
 * first hit left repeated terms unmarked).
 */
fun BookGlossary.matchesIn(sentence: String): List<GlossaryMatch> {
    val offsets = IntArray(sentence.length)
    val spelling = sentence.glossarySpelling(offsets)
    val occupied = mutableListOf<IntRange>()
    val matches = mutableListOf<GlossaryMatch>()
    entries.asSequence()
        .filter { it.enabled }
        .map { it to it.term.glossarySpelling() }
        .filter { (_, term) -> term.isNotEmpty() }
        .sortedByDescending { (_, term) -> term.length }
        .forEach { (entry, term) ->
            var searchFrom = 0
            while (true) {
                val index = spelling.indexOf(term, searchFrom, ignoreCase = true)
                if (index < 0) break
                val start = offsets[index]
                val end = offsets[index + term.length - 1] + 1
                if (occupied.none { start < it.last + 1 && end > it.first } &&
                    boundaryOk(sentence, start, end)
                ) {
                    occupied += start until end
                    matches += GlossaryMatch(
                        entry = entry,
                        text = sentence.substring(start, end),
                        start = start,
                        endExclusive = end
                    )
                }
                searchFrom = index + 1
            }
        }
    return matches.sortedBy { it.start }
}

private fun boundaryOk(sentence: String, start: Int, end: Int): Boolean {
    val before = if (start == 0) ' ' else sentence[start - 1]
    val after = if (end >= sentence.length) ' ' else sentence[end]
    return !before.isLetter() && !after.isLetter()
}

/**
 * Cached per-chapter speaker tags (PLAN-MULTI-VOICE 4.2, incremental cache).
 *
 * One file per (book, chapter); [speakers] is parallel to the chapter sentence
 * list, so a cache whose length no longer matches the extracted chapter is
 * simply ignored (re-tagged on demand) instead of shifting voices.
 */
data class ChapterSpeakerTags(
    val chapterIndex: Int,
    val speakers: List<String>,
    /** Which layer produced the tags: "llm" (DeepSeek) or "rule" (fallback). */
    val source: String = SOURCE_RULE,
    val updatedAt: Long = 0L
) {
    fun toJson(): JSONObject = JSONObject()
        .put("chapterIndex", chapterIndex)
        .put("speakers", jsonStringArray(speakers))
        .put("source", source)
        .put("updatedAt", updatedAt)

    companion object {
        const val SOURCE_LLM = "llm"
        const val SOURCE_RULE = "rule"

        fun fromJson(json: JSONObject): ChapterSpeakerTags {
            val array = json.optJSONArray("speakers")
            val speakers = if (array == null) emptyList()
            else (0 until array.length()).map { array.optString(it) }
            return ChapterSpeakerTags(
                chapterIndex = json.optInt("chapterIndex", -1),
                speakers = speakers,
                source = json.optString("source", SOURCE_RULE).ifBlank { SOURCE_RULE },
                updatedAt = json.optLong("updatedAt")
            )
        }
    }
}

/**
 * Combines two profiles of the same character coming from different requests
 * (the context profile is built per chapter segment, so the same name shows up
 * several times with partial attributes).
 */
internal fun CharacterProfile.mergedWith(other: CharacterProfile): CharacterProfile =
    copy(
        aliases = (aliases + other.aliases)
            .map(String::trim)
            .filter { it.isNotBlank() && !it.equals(name, ignoreCase = true) }
            .distinctBy { it.lowercase() },
        gender = gender.ifBlank { other.gender },
        ageGroup = ageGroup.ifBlank { other.ageGroup },
        style = (style + other.style).map(String::trim).filter(String::isNotBlank)
            .distinctBy { it.lowercase() }.take(4),
        importance = if (other.importanceRank > importanceRank) other.importance else importance,
        language = language.ifBlank { other.language },
        confidence = maxOf(confidence, other.confidence),
        voiceDesign = voiceDesign.ifBlank { other.voiceDesign }
    )

// --- small JSON helpers shared by the models above -------------------------

internal fun jsonStringArray(values: List<String>): JSONArray =
    JSONArray().apply { values.forEach { put(it) } }

internal fun JSONObject.stringList(key: String): List<String> {
    val array = optJSONArray(key) ?: return emptyList()
    return (0 until array.length())
        .mapNotNull { array.optString(it).trim().takeIf(String::isNotBlank) }
}

private fun JSONObject.voiceDesign(): String =
    (opt("voiceDesign") as? String)
        ?.trim()
        ?.takeIf { it.length <= 320 && !it.equals("unknown", ignoreCase = true) && it != "未知" }
        .orEmpty()
