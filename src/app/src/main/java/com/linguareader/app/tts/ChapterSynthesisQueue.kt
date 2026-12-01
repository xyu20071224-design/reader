package com.linguareader.app.tts

import com.linguareader.shared.tts.TtsUtterance
import java.util.TreeSet

/** Keeps only unclaimed work. Moving the start position leaves in-flight requests alone. */
internal class ChapterSynthesisQueue(private val utterances: List<TtsUtterance>) {
    private val pending = TreeSet(utterances.indices.toList())
    private var startIndex = 0

    @Synchronized
    fun prioritize(sentenceIndex: Int, segmentIndex: Int) {
        val exact = utterances.indexOfFirst {
            it.sentenceIndex == sentenceIndex && it.segmentIndex == segmentIndex
        }
        startIndex = if (exact >= 0) exact else {
            utterances.indexOfFirst { it.sentenceIndex >= sentenceIndex }.coerceAtLeast(0)
        }
    }

    @Synchronized
    fun takeNext(): TtsUtterance? {
        val index = pending.ceiling(startIndex) ?: pending.firstOrNull() ?: return null
        pending.remove(index)
        return utterances[index]
    }
}
