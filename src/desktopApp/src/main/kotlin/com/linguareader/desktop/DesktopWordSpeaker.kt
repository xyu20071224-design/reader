package com.linguareader.desktop

import com.linguareader.shared.tts.TtsSynthesizerListener
import java.util.UUID

/** Returns a reusable single-word speaker that cancels the prior preview before starting another. */
fun desktopWordSpeaker(settings: DesktopCloudTtsSettings, onStatus: (String) -> Unit = {}): (String) -> Unit {
    var active: DesktopCloudTtsSynthesizer? = null
    val lock = Any()
    return speak@{ text ->
        synchronized(lock) {
            active?.let { it.stop(); it.shutdown() }
            active = null
            if (!settings.configured) {
                onStatus("请先在语音设置中配置并测试语音引擎。")
                return@speak
            }
            if (text.isBlank()) return@speak
            var speaker: DesktopCloudTtsSynthesizer? = null
            val listener = object : TtsSynthesizerListener {
                private fun finish(message: String) {
                    val finished = speaker
                    if (finished != null) {
                        val wasActive = synchronized(lock) {
                            if (active === finished) {
                                active = null
                                true
                            } else false
                        }
                        if (!wasActive) return
                        onStatus(message)
                        finished.shutdown()
                    }
                }
                override fun onReady() = Unit
                override fun onInitFailed(status: Int) = finish("语音初始化失败（$status）。")
                override fun onStart(utteranceId: String) {
                    if (synchronized(lock) { active === speaker }) onStatus("正在朗读：$text")
                }
                override fun onDone(utteranceId: String) = finish("朗读完成。")
                override fun onError(utteranceId: String) = finish("朗读失败，请检查语音服务和网络设置。")
            }
            speaker = DesktopCloudTtsSynthesizer(settings, listener)
            active = speaker
            onStatus("正在准备朗读：$text")
            speaker?.speak(text, 1f, "word-${UUID.randomUUID()}", null)
        }
    }
}
