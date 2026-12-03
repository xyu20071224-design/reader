package com.linguareader.app.tts

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.os.Build
import java.io.File

/** Main-thread playback for downloaded and locally generated speech files. */
internal class SpeechFilePlayer {
    private var currentPlayer: MediaPlayer? = null

    fun play(
        file: File,
        rate: Float,
        utteranceId: String,
        events: TtsSynthesizerListener,
        stillCurrent: () -> Boolean
    ) {
        if (!stillCurrent()) return
        stop()
        val player = MediaPlayer()
        currentPlayer = player
        player.setAudioAttributes(
            AudioAttributes.Builder()
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .build()
        )
        runCatching { player.setDataSource(file.absolutePath) }
            .onFailure {
                releasePlayer(player)
                events.onError(utteranceId)
                return
            }
        player.setOnPreparedListener { prepared ->
            if (!stillCurrent() || currentPlayer !== prepared) {
                releasePlayer(prepared)
                return@setOnPreparedListener
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                runCatching {
                    prepared.playbackParams =
                        PlaybackParams().setSpeed(rate.coerceIn(0.5f, 2f))
                }
            }
            try {
                prepared.start()
                events.onStart(utteranceId)
            } catch (_: IllegalStateException) {
                releasePlayer(prepared)
                if (stillCurrent()) events.onError(utteranceId)
            }
        }
        player.setOnCompletionListener {
            releasePlayer(player)
            if (stillCurrent()) events.onDone(utteranceId)
        }
        player.setOnErrorListener { _, _, _ ->
            releasePlayer(player)
            if (stillCurrent()) events.onError(utteranceId)
            true
        }
        try {
            player.prepareAsync()
        } catch (_: IllegalStateException) {
            releasePlayer(player)
            if (stillCurrent()) events.onError(utteranceId)
        }
    }

    fun stop() {
        currentPlayer?.let { releasePlayer(it) }
    }

    private fun releasePlayer(player: MediaPlayer) {
        if (currentPlayer === player) currentPlayer = null
        runCatching {
            player.setOnCompletionListener(null)
            player.setOnErrorListener(null)
            player.setOnPreparedListener(null)
            player.release()
        }
    }
}
