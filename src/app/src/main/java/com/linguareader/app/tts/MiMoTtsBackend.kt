package com.linguareader.app.tts

import android.content.Context
import android.util.Base64
import com.linguareader.app.packs.PackRepository
import com.linguareader.shared.packs.VoicePackSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap

/**
 * 小米 MiMo-V2.5-TTS 云引擎后端（文档：mimo.mi.com/docs …/speech-synthesis-v2.5）。
 *
 * 接口形态与其它云后端不同：不是 `/v1/audio/speech`，而是 OpenAI 兼容的
 * `POST {MIMO_BASE_URL}/chat/completions`，鉴权头 `api-key`，目标文本放在
 * `assistant` 消息（放在 user 消息会失败），样式指令放在 `user` 消息，音频
 * 以 base64（非流式 = wav）随 `choices[0].message.audio.data` 返回。
 *
 * 音色 id 三态分派（多角色服务的关键）：
 * - 预置音色（裸 id，如 `Mia`/`mimo_default`/`苏打`）→ `mimo-v2.5-tts`
 * - 设计音色（`mimo-design:<key>`）→ `mimo-v2.5-tts-voicedesign`，user 消息
 *   必须是音色设计描述（必填）
 * - 克隆音色（`mimo-clone:<key>`）→ `mimo-v2.5-tts-voiceclone`，`audio.voice`
 *   传 `data:audio/mpeg;base64,…` 样本（≤10 MB，mp3/wav）
 *
 * 音色 id 本身对多角色管线是透明的：分配器/音色库/试听只认「不透明 id」，
 * 这里按前缀决定模型与请求内容，所以一个书里可以有预置旁白 + 若干设计/
 * 克隆角色音色混用。
 */
class MiMoTtsBackend(
    private val settings: CloudTtsSettings,
    context: Context
) : CloudTtsBackend {

    private val appContext = context.applicationContext
    private val voiceDataDir = com.linguareader.shared.sync.SyncProfiles.forFiles(appContext.filesDir).dataDir
    private val voiceMaps by lazy { VoiceMapRepository(appContext) }
    private val contextPrompts = ConcurrentHashMap<String, String>()

    override fun isConfigured(): Boolean = settings.mimoApiKey.isNotBlank()

    override fun spokenText(text: String): String = prepareSpokenText(text)

    override fun sourceText(text: String, block: String, offset: Int): String {
        val end = offset + text.length
        if (text.isEmpty() || offset < 0 || end > block.length) return text
        val endsBeforeMark = text.last().isDigit() && block.getOrNull(end) == '"'
        val hasNumericMark = text.indices.any { i ->
            (text[i] == '\'' || text[i] == '"') && block.getOrNull(offset + i - 1)?.isDigit() == true
        }
        if ((!endsBeforeMark && !hasNumericMark) || !block.regionMatches(offset, text, 0, text.length)) return text

        // Sentence and role boundaries may split 6' 2" at the space or before the last quote.
        // Only a complete measurement in the original block establishes that these marks are units.
        val spoken = StringBuilder(text)
        var skipLeadingInchMark = false
        for (measurement in asciiMeasurement.findAll(block)) {
            if (measurement.range.first >= end) break
            val inch = measurement.range.last
            if (inch < offset) continue
            val foot = measurement.range.first + measurement.groupValues[1].length
            if (foot in offset until end) spoken[foot - offset] = '′'
            when (inch) {
                offset -> skipLeadingInchMark = true
                end -> spoken.append('″')
                in offset until end -> spoken[inch - offset] = '″'
            }
        }
        return if (skipLeadingInchMark) spoken.substring(1).trimStart() else spoken.toString()
    }

    override suspend fun synthesisConfiguration(voice: String): String = withContext(Dispatchers.IO) {
        requirePackVoiceAvailable(voice)
        val sample = if (isCloneVoice(voice)) cloneSampleFile(voice) else null
        CloudSynthesisIdentity.hash(
            "mimo-chat-audio-v1", CloudTtsSettings.MIMO_BASE_URL + "/chat/completions",
            modelFor(voice), voice, styleInstructionFor(voice), "wav",
            sample?.let { sampleMime(it) }.orEmpty(),
            sample?.let { com.linguareader.shared.importer.ImportSupport.sha256(it) }.orEmpty()
        )
    }

    private suspend fun styleInstructionFor(voice: String): String = when {
        ContextVoiceDesign.isVoiceId(voice) -> contextPrompts[voice]
            ?: voiceMaps.contextVoicePrompt(voice, voiceDataDir)?.also { contextPrompts[voice] = it }.orEmpty()
        voice.startsWith(MiMoVoiceStore.DESIGN_PREFIX) -> MiMoVoiceStore.designPrompt(appContext, voice)
        else -> settings.mimoStyleInstruction.trim()
    }

    /** Shared by the actual HTTP request and its model/style regression tests. */
    internal suspend fun requestBody(text: String, voice: String, sampleDataUri: String? = null): String =
        buildRequestBody(text, voice, styleInstructionFor(voice), sampleDataUri, modelFor(voice))

    /** 模型固定：预置音色用 settings 里的模型（默认 mimo-v2.5-tts），
     *  设计/克隆各自独立模型（文档规定）。 */
    internal fun modelFor(voiceId: String): String = when {
        voiceId.startsWith(MiMoVoiceStore.DESIGN_PREFIX) -> MODEL_VOICE_DESIGN
        isCloneVoice(voiceId) -> MODEL_VOICE_CLONE
        else -> settings.mimoModel.ifBlank { CloudTtsSettings.DEFAULT_MIMO_MODEL }
    }

    /** 按句语言路由：中文 → 中文预置音色，其余 → 英文预置音色。 */
    override fun voiceFor(text: String): String {
        val result = PackVoiceSelectionPolicy.defaultVoice(text, settings.copy(mode = TtsEngineMode.MIMO)) {
            PackRepository(appContext).packVoiceSample(it) != null
        }
        PackVoiceFallbackMonitor.report(result)
        return result.voiceId ?: CloudTtsSettings.DEFAULT_MIMO_EN_VOICE
    }

    override suspend fun synthesize(
        text: String,
        voice: String,
        outputFile: File
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            // Keep the source utterance and its completion callback, even if its only
            // visible characters are punctuation or scene dividers.
            if (spokenText(text).isBlank()) {
                return@runCatching writeAudioAtomically(outputFile) { it.writeBytes(silentPause) }
            }
            val body = requestBodyFor(text, voice)
            val endpoint = CloudTtsSettings.MIMO_BASE_URL + "/chat/completions"
            val connection = URL(endpoint).openConnection() as HttpURLConnection
            try {
                connection.requestMethod = "POST"
                connection.connectTimeout = 10_000
                connection.readTimeout = 120_000
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                // MiMo 鉴权：api-key 头（非 Authorization: Bearer）。
                connection.setRequestProperty("api-key", settings.mimoApiKey)
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                    val error = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    error("MiMo 合成失败（HTTP ${connection.responseCode}）：${error.take(200)}")
                }
                val json = connection.inputStream.bufferedReader().use { it.readText() }
                val audioBytes = decodeAudioData(json)
                check(audioBytes.isNotEmpty()) { "MiMo 合成结果为空" }
                // 原子写：同上，避免半截文件被当缓存命中。
                writeAudioAtomically(outputFile) { temp -> temp.writeBytes(audioBytes) }
            } finally {
                connection.disconnect()
            }
        }
    }

    private fun requirePackVoiceAvailable(voice: String) {
        PackVoiceSelectionPolicy.unavailableReason(voice, TtsEngineMode.MIMO) {
            PackRepository(appContext).packVoiceSample(it) != null
        }?.let {
            PackVoiceFallbackMonitor.reject(it)
            throw PackVoiceUnavailableException(it)
        }
    }

    internal suspend fun requestBodyFor(text: String, voice: String): String {
        requirePackVoiceAvailable(voice)
        val sampleDataUri = if (isCloneVoice(voice)) loadCloneSampleUri(voice) else null
        return requestBody(text, voice, sampleDataUri)
    }

    /**
     * 克隆样本 → `data:<mime>;base64,<data>`（文档要求的前缀格式）。
     *
     * 样本来源两处：用户在本机导入的（`MiMoVoiceStore`）与音色包自带的（M4，只读）。
     */
    private fun loadCloneSampleUri(voice: String): String {
        val sample = cloneSampleFile(voice) ?: error("克隆音色样本缺失：$voice")
        val mime = sampleMime(sample)
        val base64 = Base64.encodeToString(sample.readBytes(), Base64.NO_WRAP)
        return "data:$mime;base64,$base64"
    }

    private fun cloneSampleFile(voice: String): File? = MiMoVoiceStore.sampleFile(appContext, voice)
        ?: PackRepository(appContext).packVoiceSample(voice)

    private fun sampleMime(sample: File): String = when (sample.extension.lowercase()) {
            "wav" -> "audio/wav"
            "mp3" -> "audio/mpeg"
            else -> "application/octet-stream"
        }

    companion object {
        const val MODEL_VOICE_DESIGN = "mimo-v2.5-tts-voicedesign"
        const val MODEL_VOICE_CLONE = "mimo-v2.5-tts-voiceclone"

        private const val SINGLE_QUOTES = "'‘’"
        // Only these characters are silent when they form the whole utterance.
        // A lone arithmetic operator or currency symbol can be meaningful.
        private const val LAYOUT_MARKS = ".,!?…:;。！？、，：；\"“”＇＂「」『』«»‹›()（）[]【】{}《》〈〉—–―※•\u2060"
        private val sceneBreak = Regex("""(?:\*(?:[\s\p{Z}]*\*){2,}|-(?:[\s\p{Z}]*-){2,})""")
        // Require both numeric components and both unit marks. Preserve spacing so
        // the notation also works for angles; do not infer units from a word or an incomplete fragment.
        private val asciiMeasurement = Regex("""(?<![\p{IsLatin}\p{M}\p{N}_.'‘’])([0-9]+)'([ \t\u00a0]*[0-9]+(?:\.[0-9]+)?)["]""")
        private val wordApostrophe = Regex("""[\p{IsLatin}\p{M}\d]['’][\p{IsLatin}\p{M}\d]""")
        private val leadingElision = Regex(
            """['’](?:tis|twas|twere|twill|twould|em|til|cause|bout|neath|tween|\d{2}s)\b""",
            RegexOption.IGNORE_CASE
        )

        private fun prepareSpokenText(text: String): String {
            val measured = if ('\'' in text) asciiMeasurement.replace(text) { match ->
                match.groupValues[1] + "′" + match.groupValues[2] + "″"
            } else text
            val spoken = withoutDialogueQuotes(measured)
            if (spoken.all { it.isWhitespace() || it in LAYOUT_MARKS } || sceneBreak.matches(spoken.trim())) return ""
            return spoken
        }

        private fun withoutDialogueQuotes(text: String): String {
            if (text.none { it in SINGLE_QUOTES }) return text
            val spoken = buildString(text.length) {
                text.forEachIndexed { index, char ->
                    if (char !in SINGLE_QUOTES ||
                        (index > 0 && wordApostrophe.matchesAt(text, index - 1)) ||
                        leadingElision.matchesAt(text, index)
                    ) append(char)
                }
            }
            return if (spoken == text) text else spoken.trim()
        }

        // A 40 ms, mono PCM WAV. Existing playback and audition paths both consume a file.
        private val silentPause: ByteArray by lazy {
            val sampleRate = 16_000
            val bytesPerSample = 2
            val dataSize = sampleRate * 40 / 1_000 * bytesPerSample
            ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray(Charsets.US_ASCII))
                putInt(36 + dataSize)
                put("WAVEfmt ".toByteArray(Charsets.US_ASCII))
                putInt(16)
                putShort(1) // PCM
                putShort(1) // mono
                putInt(sampleRate)
                putInt(sampleRate * bytesPerSample)
                putShort(bytesPerSample.toShort())
                putShort(16)
                put("data".toByteArray(Charsets.US_ASCII))
                putInt(dataSize)
                // The remaining bytes are zero-initialized PCM samples.
            }.array()
        }

        /**
         * 构造 chat/completions 请求体（纯函数，可单测）：
         * messages = [user(样式/设计描述，可空时省略), assistant(目标文本)]，
         * audio = {format:"wav", voice?}（克隆音色由 [sampleDataUri] 提供）。
         */
        internal fun buildRequestBody(
            text: String,
            voice: String,
            styleInstruction: String = "",
            sampleDataUri: String? = null,
            model: String = modelForVoice(voice)
        ): String {
            val messages = JSONArray()
            if (voice.startsWith(MiMoVoiceStore.DESIGN_PREFIX)) {
                val prompt = styleInstruction // 设计音色的描述在 store 里按 key 存，
                // 由调用方（synthesize 上层）负责解析；这里仅保证非空。
                check(prompt.isNotBlank()) { "设计音色缺少描述（user 消息必填）" }
                messages.put(JSONObject().put("role", "user").put("content", prompt))
            } else if (styleInstruction.isNotBlank()) {
                messages.put(JSONObject().put("role", "user").put("content", styleInstruction))
            }
            messages.put(JSONObject().put("role", "assistant").put("content", prepareSpokenText(text)))
            val audio = JSONObject().put("format", "wav")
            when {
                isCloneVoice(voice) -> {
                    check(!sampleDataUri.isNullOrBlank()) { "克隆音色缺少样本" }
                    audio.put("voice", sampleDataUri)
                }
                voice.startsWith(MiMoVoiceStore.DESIGN_PREFIX) -> {
                    // voicedesign 无需 audio.voice，user 消息即音色描述。
                }
                else -> audio.put("voice", voice.ifBlank { "mimo_default" })
            }
            return JSONObject()
                .put("model", model)
                .put("messages", messages)
                .put("audio", audio)
                .toString()
        }

        /** 从响应 JSON 取 base64 音频并解码（纯函数，可单测）。 */
        internal fun decodeAudioData(responseJson: String): ByteArray {
            val root = JSONObject(responseJson)
            val choices = root.optJSONArray("choices")
                ?: throw IllegalArgumentException("MiMo 响应缺少 choices")
            if (choices.length() == 0) throw IllegalArgumentException("MiMo 响应 choices 为空")
            val message = choices.optJSONObject(0)?.optJSONObject("message")
                ?: throw IllegalArgumentException("MiMo 响应缺少 message")
            val audio = message.optJSONObject("audio")
                ?: throw IllegalArgumentException("MiMo 响应缺少 message.audio")
            val data = audio.optString("data")
            if (data.isBlank()) throw IllegalArgumentException("MiMo 响应音频数据为空")
            val bytes = Base64.decode(data, Base64.DEFAULT)
            check(bytes.isNotEmpty()) { "MiMo 音频 base64 解码为空" }
            return bytes
        }

        internal fun modelForVoice(voice: String): String = when {
            voice.startsWith(MiMoVoiceStore.DESIGN_PREFIX) -> MODEL_VOICE_DESIGN
            isCloneVoice(voice) -> MODEL_VOICE_CLONE
            else -> CloudTtsSettings.DEFAULT_MIMO_MODEL
        }

        /** 克隆音色：本机导入的 `mimo-clone:` 或音色包自带的 `pack:`（M4）。 */
        internal fun isCloneVoice(voice: String): Boolean =
            voice.startsWith(MiMoVoiceStore.CLONE_PREFIX) || VoicePackSource.isPackVoice(voice)
    }
}
