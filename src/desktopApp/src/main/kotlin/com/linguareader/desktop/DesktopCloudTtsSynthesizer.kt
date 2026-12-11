package com.linguareader.desktop

import com.linguareader.shared.app.PreferencesStore
import com.linguareader.shared.tts.TtsSynthesizer
import com.linguareader.shared.tts.TtsSynthesizerListener
import com.linguareader.shared.tts.TtsUtterance
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import java.util.Base64
import java.util.HexFormat
import java.util.concurrent.Executors
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine
import kotlin.math.roundToInt

enum class DesktopTtsProvider(val label: String, val model: String, val defaultVoice: String) {
    SERVER("自建兼容服务", "tts-1", "default"),
    OPENAI("OpenAI", "tts-1", "alloy"),
    MIMO("小米 MiMo", "mimo-v2.5-tts", "Mia"),
    SYSTEM("系统语音", "", "")
}

data class DesktopCloudTtsSettings(
    val serverUrl: String = "",
    val serverToken: String = "",
    val serverModel: String = "tts-1",
    val voice: String = "default",
    val provider: DesktopTtsProvider = DesktopTtsProvider.SERVER,
    val style: String = ""
) {
    val configured: Boolean get() = when (provider) {
        DesktopTtsProvider.SERVER -> serverUrl.isNotBlank()
        DesktopTtsProvider.OPENAI, DesktopTtsProvider.MIMO -> serverToken.isNotBlank()
        DesktopTtsProvider.SYSTEM -> DesktopSystemVoice.available
    }
    val cacheable: Boolean get() = configured && provider != DesktopTtsProvider.SYSTEM

    private val endpoint: String get() = when (provider) {
        DesktopTtsProvider.OPENAI -> "https://api.openai.com/v1/audio/speech"
        DesktopTtsProvider.MIMO -> "https://api.xiaomimimo.com/v1/chat/completions"
        DesktopTtsProvider.SERVER -> serverUrl.trim().trimEnd('/').let { base ->
            when {
                base.endsWith("/audio/speech") -> base
                base.endsWith("/v1") -> "$base/audio/speech"
                else -> "$base/v1/audio/speech"
            }
        }
        DesktopTtsProvider.SYSTEM -> ""
    }

    private val effectiveVoice: String get() = voice.trim().ifBlank { provider.defaultVoice }
    private val effectiveModel: String get() = serverModel.trim().ifBlank { provider.model }

    fun profileIdentity(): String {
        val identity = JSONArray(listOf("desktop-tts-1", provider.name, endpoint, effectiveModel, effectiveVoice, style.trim()))
        val hash = MessageDigest.getInstance("SHA-256").digest(identity.toString().toByteArray(Charsets.UTF_8))
        return HexFormat.of().formatHex(hash)
    }

    fun synthesizeAudio(text: String, voice: String? = null): ByteArray =
        synthesizeAudio(text, voice, PlaybackRequest())

    internal fun synthesizeAudio(text: String, voice: String?, request: PlaybackRequest): ByteArray {
        require(configured) { "请先配置语音引擎" }
        val requestedVoice = voice?.trim()?.takeIf(String::isNotBlank) ?: effectiveVoice
        if (provider == DesktopTtsProvider.SYSTEM) return DesktopSystemVoice.render(text, requestedVoice, request)
        val isMiMo = provider == DesktopTtsProvider.MIMO
        val body = if (isMiMo) {
            val messages = JSONArray()
            if (style.isNotBlank()) messages.put(JSONObject().put("role", "user").put("content", style.trim()))
            messages.put(JSONObject().put("role", "assistant").put("content", text))
            JSONObject().put("model", effectiveModel).put("messages", messages)
                .put("audio", JSONObject().put("format", "wav").put("voice", requestedVoice))
        } else {
            JSONObject().put("model", effectiveModel).put("input", text)
                .put("voice", requestedVoice).put("response_format", "mp3")
                .apply {
                    if (effectiveModel.startsWith("gpt-4o-mini-tts") && style.isNotBlank()) {
                        put("instructions", style.trim())
                    }
                }
        }
        val url = URI(endpoint)
        require(url.scheme in setOf("http", "https") && url.host != null && url.userInfo == null)
        val connection = url.toURL().openConnection() as HttpURLConnection
        return try {
            request.useResource({ connection.disconnect() }) {
                connection.requestMethod = "POST"
                connection.instanceFollowRedirects = false
                connection.doOutput = true
                connection.connectTimeout = 8_000
                connection.readTimeout = 180_000
                if (serverToken.isNotBlank()) {
                    if (isMiMo) connection.setRequestProperty("api-key", serverToken.trim())
                    else connection.setRequestProperty("Authorization", "Bearer ${serverToken.trim()}")
                }
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val code = connection.responseCode
                if (code != HttpURLConnection.HTTP_OK) throw IOException("语音服务返回 HTTP $code")
                val bytes = connection.inputStream.use { it.readBytes() }
                if (isMiMo) {
                    val data = JSONObject(bytes.toString(Charsets.UTF_8))
                        .getJSONArray("choices").getJSONObject(0).getJSONObject("message")
                        .getJSONObject("audio").getString("data")
                    Base64.getMimeDecoder().decode(data)
                } else bytes
            }.also { check(it.isNotEmpty()) { "语音服务返回了空音频" } }
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        fun fromPrefs(store: PreferencesStore, provider: DesktopTtsProvider = readProvider(store)): DesktopCloudTtsSettings {
            val prefix = prefix(provider)
            return DesktopCloudTtsSettings(
                serverUrl = store.getString(prefix + "server_url").orEmpty(),
                serverToken = store.getString(prefix + "server_token").orEmpty(),
                serverModel = store.getString(prefix + "server_model").orEmpty().ifBlank { provider.model },
                voice = store.getString(prefix + "voice").orEmpty().ifBlank { provider.defaultVoice },
                provider = provider,
                style = store.getString(prefix + "style").orEmpty()
            )
        }

        private fun readProvider(store: PreferencesStore): DesktopTtsProvider =
            DesktopTtsProvider.entries.firstOrNull { it.name == store.getString("provider") }
                ?: DesktopTtsProvider.SERVER

        fun write(store: PreferencesStore, settings: DesktopCloudTtsSettings) {
            val prefix = prefix(settings.provider)
            store.putString(prefix + "server_url", settings.serverUrl)
            store.putString(prefix + "server_token", settings.serverToken)
            store.putString(prefix + "server_model", settings.serverModel)
            store.putString(prefix + "voice", settings.voice)
            store.putString(prefix + "style", settings.style)
            store.putString("provider", settings.provider.name)
        }

        private fun prefix(provider: DesktopTtsProvider): String =
            if (provider == DesktopTtsProvider.SERVER) "" else provider.name.lowercase() + "_"
    }
}

/** One active utterance owns its HTTP request, system process, or audio line. */
internal class PlaybackRequest {
    @Volatile var cancelled = false
        private set
    private var release: (() -> Unit)? = null

    fun cancel() {
        val close = synchronized(this) {
            cancelled = true
            release
        }
        close?.invoke()
    }

    fun <T> useResource(close: () -> Unit, action: () -> T): T {
        synchronized(this) {
            check(!cancelled) { "Playback stopped" }
            release = close
        }
        return try {
            action()
        } finally {
            synchronized(this) { release = null }
        }
    }
}

class DesktopCloudTtsSynthesizer internal constructor(
    private val settings: DesktopCloudTtsSettings,
    private val listener: TtsSynthesizerListener,
    private val cachedAudio: ((TtsUtterance, String, String?) -> ByteArray?)?,
    private val playback: (ByteArray, Float, PlaybackRequest, () -> Unit) -> Unit
) : TtsSynthesizer {
    constructor(
        settings: DesktopCloudTtsSettings,
        listener: TtsSynthesizerListener,
        cachedAudio: ((TtsUtterance, String, String?) -> ByteArray?)? = null
    ) : this(settings, listener, cachedAudio, ::playDesktopAudio)

    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "desktop-tts").apply { isDaemon = true }
    }
    private var active: PlaybackRequest? = null
    private var closed = false
    val isSystemVoice: Boolean get() = settings.provider == DesktopTtsProvider.SYSTEM

    init {
        executor.execute { listener.onReady() }
    }

    override val isReady: Boolean get() = true

    override fun speak(text: String, rate: Float, utteranceId: String, voice: String?) =
        speakAudio(text, rate, utteranceId, voice, null)

    override fun speakUtterance(utterance: TtsUtterance, rate: Float, utteranceId: String, voice: String?) =
        speakAudio(utterance.text, rate, utteranceId, voice, utterance)

    @Synchronized
    private fun speakAudio(text: String, rate: Float, id: String, voice: String?, utterance: TtsUtterance?) {
        if (closed) return
        stop()
        val request = PlaybackRequest()
        active = request
        executor.execute {
            if (request.cancelled) return@execute
            try {
                val audio = utterance?.let { cachedAudio?.invoke(it, id, voice) }
                    ?: settings.synthesizeAudio(text, voice, request)
                if (request.cancelled) return@execute
                playback(audio, rate, request) { listener.onStart(id) }
                if (!request.cancelled) listener.onDone(id)
            } catch (_: Exception) {
                if (!request.cancelled) listener.onError(id)
            }
        }
    }

    @Synchronized
    override fun stop() {
        active?.cancel()
        active = null
    }

    @Synchronized
    override fun shutdown() {
        closed = true
        stop()
        executor.shutdownNow()
    }

}

private fun playDesktopAudio(audio: ByteArray, rate: Float, request: PlaybackRequest, onStart: () -> Unit) {
    AudioSystem.getAudioInputStream(ByteArrayInputStream(audio)).use { encoded ->
        val format = AudioFormat(encoded.format.sampleRate, 16, encoded.format.channels, true, false)
        AudioSystem.getAudioInputStream(format, encoded).use { pcm ->
            val samples = changePlaybackRate(pcm.readBytes(), format.channels, rate)
            val line = AudioSystem.getSourceDataLine(format)
            line.use {
                request.useResource({ closeLine(line) }) {
                    if (request.cancelled) return@useResource
                    line.open(format)
                    if (request.cancelled) return@useResource
                    line.start()
                    onStart()
                    var offset = 0
                    while (!request.cancelled && offset < samples.size) {
                        val chunk = minOf(samples.size - offset, 2048 * format.frameSize)
                        val written = line.write(samples, offset, chunk)
                        if (written <= 0) break
                        offset += written
                    }
                    if (!request.cancelled) line.drain()
                }
            }
        }
    }
}

private fun closeLine(line: SourceDataLine) {
    runCatching { line.stop() }
    runCatching { line.flush() }
    runCatching { line.close() }
}

/** Resample at the existing output sample rate so every mixer applies the requested duration. */
internal fun changePlaybackRate(samples: ByteArray, channels: Int, rate: Float): ByteArray {
    val speed = rate.takeIf { it.isFinite() }?.coerceIn(0.5f, 2f) ?: 1f
    val frameBytes = channels * 2
    val frames = samples.size / frameBytes
    if (speed == 1f || frames == 0) return samples
    val outputFrames = (frames / speed).roundToInt().coerceAtLeast(1)
    val output = ByteArray(outputFrames * frameBytes)
    fun sample(offset: Int): Int = (samples[offset].toInt() and 0xff) or (samples[offset + 1].toInt() shl 8)
    for (frame in 0 until outputFrames) {
        val position = frame * speed
        val left = position.toInt().coerceAtMost(frames - 1)
        val right = (left + 1).coerceAtMost(frames - 1)
        for (channel in 0 until channels) {
            val channelOffset = channel * 2
            val first = sample(left * frameBytes + channelOffset)
            val second = sample(right * frameBytes + channelOffset)
            val mixed = (first + (second - first) * (position - left)).roundToInt()
            val offset = frame * frameBytes + channelOffset
            output[offset] = mixed.toByte()
            output[offset + 1] = (mixed shr 8).toByte()
        }
    }
    return output
}
