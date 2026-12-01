package com.linguareader.app.tts

import android.content.Context
import androidx.core.content.edit
import com.linguareader.app.packs.PackRepository
import com.linguareader.shared.packs.VoicePackSource
import com.linguareader.shared.tts.TtsCacheKey
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * MiMo-V2.5-TTS 预置音色目录（来自小米官方文档「预置音色列表」）。
 *
 * 音色 id 就是请求体 `audio.voice` 里直传的值（`mimo_default` 在中国大陆集群
 * 默认是「冰糖」，其他集群是「Mia」）。语言/性别元数据同时喂给多角色分配器
 * （M3 硬过滤），所以预置音色可以直接作为各角色的可分配音色。
 */
object MiMoVoiceCatalog {

    /** 预置音色：id、显示名（资源 key）、语言、性别、风格、年龄组。 */
    data class Preset(
        val id: String,
        val nameKey: String,
        val language: String,
        val gender: String,
        /** 风格标签：喂给分配器做风格匹配（参考官方风格；避开旁白中性词，
         *  以免旁白被角色音色抢走）。中英双语都放，兼容 AI 档案的中/英风格词。 */
        val style: List<String> = emptyList(),
        /** 年龄组：young/adult 等（避开 child，避免旁白评分被扣）。 */
        val ageGroup: String = ""
    )

    val presets: List<Preset> = listOf(
        // 官方 Voice ID：中文音色就是中文名本身（冰糖/茉莉/苏打/白桦），请求
        // audio.voice 必须发中文，发拼音/英文会返回 Unknown voice（真机实测
        // 2026-08-26）。mimo_default 是有效默认 id（大陆集群=冰糖），最中性、
        // 留给旁白，故不填风格/年龄。
        Preset("mimo_default", "tts_mimo_voice_default", "zh", "female"),
        Preset(
            "冰糖", "tts_mimo_voice_bingtang", "zh", "female",
            style = listOf("lively", "bright", "cute", "活泼", "甜美"),
            ageGroup = "young"
        ),
        Preset(
            "茉莉", "tts_mimo_voice_jasmine", "zh", "female",
            style = listOf("warm", "soft", "refined", "知性", "温柔"),
            ageGroup = "adult"
        ),
        Preset(
            "苏打", "tts_mimo_voice_soda", "zh", "male",
            style = listOf("sunny", "upbeat", "cheerful", "阳光", "开朗"),
            ageGroup = "young"
        ),
        Preset(
            "白桦", "tts_mimo_voice_birch", "zh", "male",
            style = listOf("deep", "low", "mature", "沉稳", "成熟"),
            ageGroup = "adult"
        ),
        Preset(
            "Mia", "tts_mimo_voice_mia", "en", "female",
            style = listOf("lively", "bright", "cheerful"),
            ageGroup = "young"
        ),
        Preset(
            "Chloe", "tts_mimo_voice_chloe", "en", "female",
            style = listOf("sweet", "dreamy", "soft"),
            ageGroup = "young"
        ),
        Preset(
            "Milo", "tts_mimo_voice_milo", "en", "male",
            style = listOf("sunny", "upbeat", "cheerful"),
            ageGroup = "young"
        ),
        Preset(
            "Dean", "tts_mimo_voice_dean", "en", "male",
            style = listOf("warm", "deep", "mature"),
            ageGroup = "adult"
        )
    )

    val zhVoices: List<Preset> get() = presets.filter { it.language == "zh" }
    val enVoices: List<Preset> get() = presets.filter { it.language == "en" }

    /** 查预置音色；未知 id 返回 null（用于判定请求模型与是否走预置分支）。 */
    fun byId(id: String): Preset? = presets.firstOrNull { it.id.equals(id, ignoreCase = true) }

    /** 预置音色在音色库里的条目（可以直接喂 [VoicePicker] / 分配器）。 */
    fun asVoiceInfo(preset: Preset): VoiceInfo = VoiceInfo(
        id = preset.id,
        language = preset.language,
        gender = preset.gender,
        style = preset.style,
        ageGroup = preset.ageGroup,
        quality = 0.5f,
        source = "mimo"
    )
}

/**
 * MiMo 自定义音色（多角色 F-151 / 多角色服务）：
 *
 * - **设计音色**（`mimo-v2.5-tts-voicedesign`）：用自然语言描述生成专属音色。
 *   音色 id 形如 `mimo-design:<key>`，描述文本存这里，合成时放进 user 消息。
 * - **克隆音色**（`mimo-v2.5-tts-voiceclone`）：用一段音频样本复刻音色。
 *   音色 id 形如 `mimo-clone:<key>`，样本文件存 `filesDir/mimo-voices/`，
 *   合成时以 `data:audio/mpeg;base64,…` 放进 `audio.voice`（≤10 MB，mp3/wav）。
 *
 * 两种 id 与预置音色 id 一样走音色库 → 角色分配 → 逐句 `voiceFor` 的既有管线，
 * 引擎层不感知 id 形态；只有 [MiMoTtsBackend.synthesize] 按前缀分派模型。
 */
object MiMoVoiceStore {

    const val DESIGN_PREFIX = "mimo-design:"
    const val CLONE_PREFIX = "mimo-clone:"
    const val MAX_CLONE_BYTES = 10 * 1024 * 1024 // MiMo 文档：样本 base64 ≤ 10 MB

    /** 自定义音色登记项。 */
    data class CustomVoice(
        val id: String,
        val kind: Kind,
        val name: String,
        val language: String,
        val gender: String,
        /** 设计音色的描述 prompt；克隆音色为空。 */
        val prompt: String = "",
        /** 克隆音色样本文件名（相对 `mimo-voices/`）；设计音色为空。 */
        val sampleFile: String = ""
    ) {
        enum class Kind { DESIGN, CLONE }

        val isDesign: Boolean get() = kind == Kind.DESIGN
        val isClone: Boolean get() = kind == Kind.CLONE

        /** 音色库条目：id/语言/性别给分配器，质量设计 0.5、克隆 0.7（与
         *  既有 clone 音色先验一致）。 */
        fun asVoiceInfo(): VoiceInfo = VoiceInfo(
            id = id,
            language = language,
            gender = gender,
            quality = if (isClone) 0.7f else 0.5f,
            source = "mimo"
        )
    }

    private const val PREFS = "mimo_voice_store"
    private const val KEY_VOICES = "voices"

    fun installed(context: Context): List<CustomVoice> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_VOICES, null) ?: return emptyList()
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val kind = runCatching {
                CustomVoice.Kind.valueOf(item.optString("kind"))
            }.getOrNull() ?: return@mapNotNull null
            CustomVoice(
                id = item.optString("id"),
                kind = kind,
                name = item.optString("name"),
                language = item.optString("language"),
                gender = item.optString("gender"),
                prompt = item.optString("prompt"),
                sampleFile = item.optString("sampleFile")
            ).takeIf { it.id.isNotBlank() }
        }
    }

    fun find(context: Context, id: String): CustomVoice? =
        installed(context).firstOrNull { it.id == id }

    /** 设计音色/克隆音色的 description 或样本，供 backend 取用。 */
    fun designPrompt(context: Context, id: String): String =
        find(context, id)?.prompt.orEmpty()

    /** 克隆样本文件（不存在返回 null）。 */
    fun sampleFile(context: Context, id: String): File? =
        find(context, id)?.sampleFile?.takeIf { it.isNotBlank() }
            ?.let { File(sampleDir(context), it) }
            ?.takeIf { it.exists() }

    /**
     * 新建设计音色：key = 名字的 ASCII slug（若撞 key 自动加序号），
     * 登记进 SharedPreferences。校验：名字与描述非空。
     */
    fun addDesign(
        context: Context,
        name: String,
        prompt: String,
        language: String,
        gender: String
    ): Result<CustomVoice> = runCatching {
        val cleanName = name.trim()
        val cleanPrompt = prompt.trim()
        check(cleanName.isNotEmpty()) { "音色名称不能为空" }
        check(cleanPrompt.isNotEmpty()) { "音色描述不能为空" }
        val key = uniqueKey(context, slugOf(cleanName))
        val voice = CustomVoice(
            id = DESIGN_PREFIX + key,
            kind = CustomVoice.Kind.DESIGN,
            name = cleanName,
            language = normalizeLanguage(language, "zh"),
            gender = normalizeGender(gender),
            prompt = cleanPrompt
        )
        saveAll(context, installed(context) + voice)
        voice
    }

    /**
     * 导入克隆样本：校验 mp3/wav + ≤10 MB，复制到
     * `filesDir/mimo-voices/<key>.<ext>` 后登记。
     */
    fun addClone(
        context: Context,
        name: String,
        source: File,
        language: String,
        gender: String
    ): Result<CustomVoice> = runCatching {
        val cleanName = name.trim()
        check(cleanName.isNotEmpty()) { "音色名称不能为空" }
        check(source.exists() && source.isFile) { "样本文件不存在" }
        check(source.length() > 0 && source.length() <= MAX_CLONE_BYTES) {
            "样本大小需在 0–10 MB 之间"
        }
        val ext = source.extension.lowercase()
        check(ext == "mp3" || ext == "wav") { "仅支持 mp3 / wav 样本" }
        val key = uniqueKey(context, slugOf(cleanName))
        val dir = sampleDir(context).apply { mkdirs() }
        val target = File(dir, "$key.$ext")
        source.copyTo(target, overwrite = true)
        val voice = CustomVoice(
            id = CLONE_PREFIX + key,
            kind = CustomVoice.Kind.CLONE,
            name = cleanName,
            language = normalizeLanguage(language, "zh"),
            gender = normalizeGender(gender),
            sampleFile = target.name
        )
        saveAll(context, installed(context) + voice)
        voice
    }

    /** 删除自定义音色：清登记 + 删样本文件。 */
    fun remove(context: Context, id: String) {
        val current = installed(context)
        val removed = current.firstOrNull { it.id == id } ?: return
        if (removed.sampleFile.isNotBlank()) {
            sampleFile(context, id)?.delete()
        }
        saveAll(context, current - removed)
    }

    private fun saveAll(context: Context, voices: List<CustomVoice>) {
        val array = JSONArray()
        voices.forEach { voice ->
            array.put(
                JSONObject()
                    .put("id", voice.id)
                    .put("kind", voice.kind.name)
                    .put("name", voice.name)
                    .put("language", voice.language)
                    .put("gender", voice.gender)
                    .put("prompt", voice.prompt)
                    .put("sampleFile", voice.sampleFile)
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            putString(KEY_VOICES, array.toString())
        }
    }

    private fun sampleDir(context: Context): File = File(context.filesDir, "mimo-voices")

    private fun uniqueKey(context: Context, base: String): String {
        val existing = installed(context).map { it.id.substringAfter(':') }.toSet()
        if (base !in existing) return base
        var i = 2
        while ("$base-$i" in existing) i++
        return "$base-$i"
    }

    private fun slugOf(name: String): String {
        val slug = name.lowercase()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
        return slug.ifEmpty { "voice" }
    }

    private fun normalizeLanguage(language: String, fallback: String): String =
        when (language.lowercase()) {
            "zh", "cn" -> "zh"
            "en" -> "en"
            else -> when (fallback) {
                "zh" -> "zh"
                else -> "en"
            }
        }

    private fun normalizeGender(gender: String): String =
        when (gender.lowercase()) {
            "male" -> "male"
            "female" -> "female"
            else -> ""
        }
}

/** A book-specific MiMo design. The prompt revision is part of the audio cache key. */
internal data class ContextVoiceDesign private constructor(val voiceId: String, val prompt: String) {
    companion object {
        private const val PREFIX = MiMoVoiceStore.DESIGN_PREFIX + "context-v1."
        private val bookKey = Regex("[A-Za-z0-9_-]{1,100}")
        private val revisionKey = Regex("[a-f0-9]{24}")

        fun forCharacter(bookId: String, character: VoiceCharacter): ContextVoiceDesign? {
            val prompt = character.voiceDesign.trim()
            if (!bookKey.matches(bookId) || character.key.isBlank() || prompt.isBlank()) return null
            val revision = TtsCacheKey.sha256Hex(character.key + "\u0000" + prompt).take(24)
            return ContextVoiceDesign(PREFIX + bookId + "." + revision, prompt)
        }

        fun isVoiceId(voiceId: String): Boolean = bookId(voiceId) != null

        fun bookId(voiceId: String): String? {
            if (!voiceId.startsWith(PREFIX)) return null
            val suffix = voiceId.removePrefix(PREFIX)
            val bookId = suffix.substringBefore('.')
            val revision = suffix.substringAfter('.', "")
            return bookId.takeIf { bookKey.matches(it) && revisionKey.matches(revision) }
        }
    }
}

/** MiMo 引擎的音色库：预置 + 自定义（设计/克隆）+ 音色包的克隆音色（M4）。 */
fun MiMoVoiceCatalog.library(context: Context): List<VoiceInfo> {
    val presetItems = presets.map { MiMoVoiceCatalog.asVoiceInfo(it) }
    val customs = MiMoVoiceStore.installed(context).map { it.asVoiceInfo() }
    return withPackVoices(presetItems + customs, usableCloneVoices(PackRepository(context).cloneVoices()))
}

/**
 * 样本缺失的克隆音色不能进库（审查 7-10）。
 *
 * 否则多角色分配器会挑到一个**必然合成失败**的音色（样本文件不存在，`pack:` id 到合成时
 * 才报错）。抽成纯函数是为了可测：只读磁盘判存在性，不依赖 Context。
 */
internal fun usableCloneVoices(
    clones: List<VoicePackSource.CloneVoice>
): List<VoicePackSource.CloneVoice> = clones.filter { it.sampleFile != null }

/**
 * 音色包的克隆音色并进音色库（M4，纯函数便于单测）。
 *
 * id 带 `pack:<packId>/<key>` 命名空间，与 MiMo 预置/自建音色的 id 天然不撞；
 * 质量给 0.7（与既有 clone 先验一致），多角色分配器照常参与打分。
 *
 * 注意：调用方需先经 [usableCloneVoices] 剔除样本缺失者；本函数不碰磁盘，保持纯函数可测。
 */
internal fun withPackVoices(
    base: List<VoiceInfo>,
    clones: List<VoicePackSource.CloneVoice>
): List<VoiceInfo> = (base + clones.map { clone ->
    VoiceInfo(
        id = clone.id,
        language = clone.voice.language,
        gender = clone.voice.gender,
        style = clone.voice.style,
        quality = 0.7f,
        source = "pack"
    )
}).distinctBy { it.id }
