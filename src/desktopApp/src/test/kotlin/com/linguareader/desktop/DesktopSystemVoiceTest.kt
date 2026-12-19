package com.linguareader.desktop

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import javax.sound.sampled.AudioFileFormat
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem

class DesktopSystemVoiceTest {
    @Test fun alreadyCancelledRequestDoesNotRequireAnEngine() {
        val request = PlaybackRequest().also { it.cancel() }
        assertThrows(IllegalStateException::class.java) {
            DesktopSystemVoice.render("Not started", "default", request)
        }
    }

    @Test fun rejectsEmptyMalformedAndTruncatedWindowsAudio() {
        val valid = wave(64)
        DesktopSystemVoice.validateWindowsWave(valid)
        for (invalid in listOf(byteArrayOf(), ByteArray(46), wave(0), valid.copyOf(48))) {
            assertThrows(IOException::class.java) { DesktopSystemVoice.validateWindowsWave(invalid) }
        }
    }

    @Test fun concurrentWindowsRequestsKeepTheirOwnAudio() {
        org.junit.Assume.assumeTrue(System.getProperty("os.name").startsWith("Windows", true))
        val requests = List(2) { PlaybackRequest() }
        val lines = listOf("Hello.", "This is the first line.\nThis is a second, much longer line. 你好。")
        val results = lines.mapIndexed { index, text ->
            CompletableFuture.supplyAsync { DesktopSystemVoice.render(text, "default", requests[index]) }
        }
        try {
            val lengths = results.map { result ->
                AudioSystem.getAudioInputStream(result.get(95, TimeUnit.SECONDS).inputStream()).use { audio ->
                    assertTrue(audio.readBytes().any { it.toInt() != 0 })
                    audio.frameLength
                }
            }
            assertTrue(lengths[1] > lengths[0])
        } finally {
            requests.forEach { it.cancel() }
        }
    }

    private fun wave(frames: Int): ByteArray {
        val format = AudioFormat(16_000f, 16, 1, true, false)
        val data = ByteArray(2 * frames) { 42 }
        val sink = ByteArrayOutputStream()
        AudioInputStream(data.inputStream(), format, frames.toLong()).use {
            AudioSystem.write(it, AudioFileFormat.Type.WAVE, sink)
        }
        return sink.toByteArray()
    }
}
