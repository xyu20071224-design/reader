package com.linguareader.desktop

import com.linguareader.shared.tts.TtsPlaybackState
import org.junit.Assert.assertEquals
import org.junit.Test

class ListeningControlsTest {
    private val idle = TtsPlaybackState()
    private val playing = TtsPlaybackState(
        bookId = "book", isPlaying = true, chapterIndex = 0, sentenceIndex = 0, sentenceCount = 2
    )

    @Test fun idleSessionHasNoTransportCommands() {
        for (configured in listOf(true, false)) {
            assertEquals(ListeningControls(false, false, false, false, false),
                ListeningControls.forSession(idle, 0, configured))
        }
    }

    @Test fun playingAndPausedExposeOppositeActionsAtTheSamePosition() {
        val middle = playing.copy(sentenceIndex = 1)
        assertEquals(ListeningControls(true, false, true, true, true),
            ListeningControls.forSession(middle, 2, true))
        assertEquals(ListeningControls(false, true, true, true, true),
            ListeningControls.forSession(middle.copy(isPlaying = false), 2, true))
    }

    @Test fun loadingAndBookBoundariesOnlyAllowAvailableSentences() {
        assertEquals(ListeningControls(true, false, false, false, true),
            ListeningControls.forSession(playing.copy(sentenceCount = 0), 1, true))
        assertEquals(ListeningControls(true, false, false, true, true),
            ListeningControls.forSession(playing, 1, true))
        assertEquals(ListeningControls(true, false, true, false, true),
            ListeningControls.forSession(playing.copy(sentenceIndex = 1), 1, true))
        assertEquals(ListeningControls(true, false, true, false, true),
            ListeningControls.forSession(playing.copy(chapterIndex = 1, sentenceCount = 1), 2, true))
    }

    @Test fun clearedServerKeepsStopButCannotRestartSynthesis() {
        assertEquals(ListeningControls(false, false, false, false, true),
            ListeningControls.forSession(playing.copy(isPlaying = false), 2, false))
    }
}
