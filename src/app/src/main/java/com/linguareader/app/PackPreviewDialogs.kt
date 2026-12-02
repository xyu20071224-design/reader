package com.linguareader.app

import android.media.MediaPlayer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.linguareader.app.components.LinguaTextButton
import com.linguareader.app.data.Book
import com.linguareader.app.data.formatStorageBytes
import com.linguareader.app.packs.PackPreview
import com.linguareader.app.packs.PackUiItem
import com.linguareader.app.tts.CloudTtsSettings
import com.linguareader.app.tts.TtsEngineMode
import com.linguareader.app.tts.TtsPlaybackController
import com.linguareader.shared.packs.PackPayload
import com.linguareader.shared.packs.PackVoice
import com.linguareader.shared.packs.VoicePackSource
import java.io.File

@Composable
internal fun PackPreviewDialog(
    preview: PackPreview,
    books: List<Book>,
    targetBookId: String?,
    lookup: suspend (String?, String) -> String?,
    onInstall: () -> Unit,
    onClose: () -> Unit
) {
    val manifest = preview.manifest
    val name = if (java.util.Locale.getDefault().language == "zh") manifest.nameZh.ifBlank { manifest.nameEn }
        else manifest.nameEn.ifBlank { manifest.nameZh }
    AlertDialog(onDismissRequest = onClose, title = { Text(stringResource(R.string.pack_preview, name)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.pack_preview_meta, stringResource(packTypeLabel(manifest.type)),
                    manifest.version, formatStorageBytes(manifest.files.sumOf { it.bytes.coerceAtLeast(0) })))
                when (val content = manifest.payload) {
                    is PackPayload.Dictionary -> {
                        content.wordCount?.let { Text(stringResource(R.string.packs_dictionary_words, it)) }
                        if (content.source.isNotBlank()) Text(content.source)
                        if (content.license.isNotBlank()) Text(content.license)
                        preview.dictionaryExample?.let { (word, definition) ->
                            var current by remember(preview) { mutableStateOf<String?>(null) }
                            val missing = stringResource(R.string.pack_no_word)
                            LaunchedEffect(preview) { current = lookup(null, word) ?: missing }
                            Text(stringResource(R.string.pack_example_word, word))
                            Text(stringResource(R.string.pack_new_definition, definition))
                            current?.let { Text(stringResource(R.string.pack_current_definition, it)) }
                        }
                    }
                    is PackPayload.Audio -> {
                        val book = books.firstOrNull { it.id == content.bookId }
                        Text(book?.title ?: stringResource(R.string.packs_audio_book_missing))
                        if (targetBookId != null && targetBookId != content.bookId) {
                            Text(stringResource(R.string.pack_other_book))
                        }
                        Text(stringResource(R.string.pack_recorded_voice, content.voice))
                        Text(stringResource(R.string.pack_preview_chapters, content.chapters.joinToString(", ") { (it.index + 1).toString() }))
                    }
                    is PackPayload.Voice -> {
                        content.voices.forEach { voice ->
                            Text(stringResource(R.string.pack_voice_preview, voice.displayName.ifBlank { voice.key },
                                voice.language, stringResource(engineLabel(voice))))
                        }
                        preview.voiceSample?.let { VoiceSampleButton(it) }
                            ?: Text(stringResource(R.string.pack_no_sample))
                    }
                    is PackPayload.Bundle -> content.members.forEach { member ->
                        Text(stringResource(R.string.pack_preview_member, member.packId, member.version, stringResource(packTypeLabel(member.type))))
                    }
                }
            }
        },
        confirmButton = { LinguaTextButton(stringResource(R.string.pack_confirm_install), onClick = onInstall) },
        dismissButton = { LinguaTextButton(stringResource(R.string.packs_cancel), onClick = onClose) }
    )
}

@Composable
private fun VoiceSampleButton(file: File) {
    var player by remember(file) { mutableStateOf<MediaPlayer?>(null) }
    var failed by remember(file) { mutableStateOf(false) }
    DisposableEffect(file) { onDispose { player?.release() } }
    fun stop() { player?.release(); player = null }
    LinguaTextButton(stringResource(if (player == null) R.string.pack_preview_sample else R.string.pack_stop_sample), onClick = {
        if (player != null) stop() else {
            failed = false
            val next = MediaPlayer()
            player = next
            try {
                next.setDataSource(file.absolutePath)
                next.setOnPreparedListener { if (player === it) it.start() }
                next.setOnCompletionListener { if (player === it) stop() }
                next.setOnErrorListener { current, _, _ ->
                    if (player === current) { failed = true; stop() }
                    true
                }
                next.prepareAsync()
            } catch (_: Exception) { failed = true; stop() }
        }
    })
    if (failed) Text(stringResource(R.string.pack_sample_error))
}

@Composable
internal fun DictionaryTrialDialog(item: PackUiItem, lookup: suspend (String?, String) -> String?, onClose: () -> Unit) {
    var word by rememberSaveable(item.packId) { mutableStateOf("") }
    var requested by rememberSaveable(item.packId) { mutableStateOf("") }
    var result by remember(item, requested) { mutableStateOf<String?>(null) }
    val missing = stringResource(R.string.pack_no_word)
    LaunchedEffect(item, requested) { if (requested.isNotBlank()) result = lookup(item.packId, requested) ?: missing }
    AlertDialog(onDismissRequest = onClose, title = { Text(packDisplayName(item)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(word, { word = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.pack_word_prompt)) })
                result?.let { Text(it) }
            }
        },
        confirmButton = { LinguaTextButton(stringResource(R.string.pack_try_word), modifier = Modifier.testTag("pack-trial-query"), enabled = word.isNotBlank(),
            onClick = { requested = word.trim() }) },
        dismissButton = { LinguaTextButton(stringResource(R.string.pack_close), onClick = onClose) })
}

private fun engineLabel(voice: PackVoice): Int =
    if (voice.mode == PackVoice.MODE_CLONE) R.string.pack_engine_mimo else R.string.pack_engine_server

@Composable
internal fun PackVoiceDialog(item: PackUiItem, onSettings: () -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val settings = remember { CloudTtsSettings.load(context) }
    var applied by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = onClose, title = { Text(stringResource(R.string.pack_choose_voice)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                item.voice?.voices.orEmpty().forEach { voice ->
                    val clone = voice.mode == PackVoice.MODE_CLONE
                    val engine = if (clone) TtsEngineMode.MIMO else TtsEngineMode.OPENAI_COMPAT
                    val name = voice.displayName.ifBlank { voice.key }
                    val canUse = settings.mode == engine && settings.isConfigured && settings.networkAiEnabled
                    Text(stringResource(R.string.pack_voice_preview, name, voice.language, stringResource(engineLabel(voice))))
                    if (canUse) {
                        LinguaTextButton(stringResource(R.string.pack_set_voice, name), onClick = {
                            val id = if (clone) VoicePackSource.idFor(item.packId, voice.key) else voice.key
                            val zh = voice.language.startsWith("zh", ignoreCase = true)
                            val current = CloudTtsSettings.load(context)
                            val updated = if (clone && zh) current.copy(mimoZhVoice = id)
                                else if (clone) current.copy(mimoEnVoice = id)
                                else if (zh) current.copy(serverZhVoice = id) else current.copy(serverEnVoice = id)
                            CloudTtsSettings.save(context, updated)
                            TtsPlaybackController.onCloudSettingsChanged(context)
                            applied = name
                        })
                    }
                }
                applied?.let { Text(stringResource(R.string.pack_voice_selected, it)) }
                LinguaTextButton(stringResource(R.string.pack_voice_settings), onClick = onSettings)
            }
        },
        confirmButton = { LinguaTextButton(stringResource(R.string.pack_close), onClick = onClose) })
}
