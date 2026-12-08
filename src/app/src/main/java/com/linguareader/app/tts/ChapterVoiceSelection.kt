package com.linguareader.app.tts

/** Both playback and downloaded recordings use the same per-character and per-language defaults. */
internal fun chapterVoiceSelection(
    settings: CloudTtsSettings,
    map: BookVoiceMap?,
    speaker: String,
    text: String,
    hasSample: (String) -> Boolean
): PackVoiceResolution {
    val language = TtsLanguage.of(text)
    val defaults = if (settings.mode == TtsEngineMode.MIMO && MultiVoiceSupport.multiVoiceActive(settings)) {
        val narrator = map?.narratorFor(language) ?: MultiVoiceSupport.mimoNarrators(settings).getValue(language)
        settings.copy(narratorVoice = narrator, dialogueVoice = settings.dialogueVoice.ifBlank {
            MultiVoiceSupport.mimoDialogueVoice(language, narrator).orEmpty()
        })
    } else settings
    return PackVoiceSelectionPolicy.resolve(speaker, text, map?.voiceFor(speaker, language), defaults, hasSample)
}
