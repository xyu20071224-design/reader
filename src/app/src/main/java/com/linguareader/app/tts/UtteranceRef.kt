package com.linguareader.app.tts

internal data class UtteranceRef(
    val bookId: String,
    val chapterIndex: Int,
    val sentenceIndex: Int,
    val segmentIndex: Int
)

internal fun parseUtteranceId(id: String): UtteranceRef? {
    // 引擎生成的 utteranceId 是 5 段 "bookId:chapter:sentence:segment:attempt"
    // （见 TtsPlaybackEngine.utteranceIdFor）；末段 attempt 仅用于去重。
    val parts = id.split(":")
    if (parts.size < 5) return null
    val chapter = parts[1].toIntOrNull() ?: return null
    val sentence = parts[2].toIntOrNull() ?: return null
    val segment = parts[3].toIntOrNull() ?: return null
    return UtteranceRef(parts[0], chapter, sentence, segment)
}
