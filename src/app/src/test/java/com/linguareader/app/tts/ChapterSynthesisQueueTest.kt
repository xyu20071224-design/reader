package com.linguareader.app.tts

import com.linguareader.shared.tts.TtsChapter
import org.junit.Assert.assertEquals
import org.junit.Test

class ChapterSynthesisQueueTest {
    @Test
    fun newClickReordersPendingWorkWithoutReclaimingInFlightWork() {
        val chapter = TtsChapter(0, "Chapter", List(7) { "Paragraph ${it + 1}." })
        val queue = ChapterSynthesisQueue(chapter.utterances)

        queue.prioritize(sentenceIndex = 2, segmentIndex = 0)
        assertEquals(chapter.utterances[2], queue.takeNext())
        queue.prioritize(sentenceIndex = 5, segmentIndex = 0)

        val remaining = generateSequence { queue.takeNext() }.map { it.sentenceIndex }.toList()
        assertEquals(listOf(5, 6, 0, 1, 3, 4), remaining)
    }
}
