package com.linguareader.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.linguareader.shared.app.PreferencesStore
import com.linguareader.shared.data.Book
import com.linguareader.shared.data.LibraryRepository
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VoiceSettingsSection(
    saved: DesktopCloudTtsSettings,
    prefs: PreferencesStore,
    library: LibraryRepository,
    characterVoices: DesktopCharacterVoices,
    onSave: (DesktopCloudTtsSettings) -> Unit
) {
    var draft by remember(saved) { mutableStateOf(saved) }
    var notice by remember { mutableStateOf("") }
    fun edit(value: DesktopCloudTtsSettings) {
        draft = value
        notice = ""
    }

    Text("语音引擎", style = MaterialTheme.typography.titleMedium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (provider in DesktopTtsProvider.entries) {
            OutlinedButton(
                onClick = {
                    edit(if (provider == saved.provider) saved else DesktopCloudTtsSettings.fromPrefs(prefs, provider))
                },
                enabled = provider != draft.provider
            ) { Text(provider.label) }
        }
    }
    if (draft.provider == DesktopTtsProvider.SERVER) {
        OutlinedTextField(value = draft.serverUrl, onValueChange = { edit(draft.copy(serverUrl = it)) },
            label = { Text("服务地址（OpenAI 兼容）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    }
    if (draft.provider != DesktopTtsProvider.SYSTEM) {
        OutlinedTextField(value = draft.serverToken, onValueChange = { edit(draft.copy(serverToken = it)) },
            label = { Text(if (draft.provider == DesktopTtsProvider.SERVER) "访问令牌（可选）" else "API 密钥") },
            singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = draft.serverModel, onValueChange = { edit(draft.copy(serverModel = it)) },
            label = { Text("模型") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    } else if (!DesktopSystemVoice.available) {
        Text("未找到系统语音引擎。Linux 需要安装 eSpeak NG 或 eSpeak。", color = MaterialTheme.colorScheme.error)
    }
    OutlinedTextField(value = draft.voice, onValueChange = { edit(draft.copy(voice = it)) },
        label = { Text(if (draft.provider == DesktopTtsProvider.SYSTEM) "系统音色名称（留空使用默认）" else "默认音色") },
        singleLine = true, modifier = Modifier.fillMaxWidth())
    if (draft.provider == DesktopTtsProvider.MIMO || draft.serverModel.startsWith("gpt-4o-mini-tts")) {
        OutlinedTextField(value = draft.style, onValueChange = { edit(draft.copy(style = it)) },
            label = { Text("风格指令（可选）") }, modifier = Modifier.fillMaxWidth())
    }
    Button(enabled = draft != saved, onClick = {
        try {
            val value = draft.copy(
                serverUrl = draft.serverUrl.trim(), serverToken = draft.serverToken.trim(),
                serverModel = draft.serverModel.trim().ifBlank { draft.provider.model },
                voice = draft.voice.trim().ifBlank { draft.provider.defaultVoice }, style = draft.style.trim()
            )
            onSave(value)
            draft = value
            notice = "语音设置已保存"
        } catch (failure: Exception) {
            notice = "语音设置保存失败"
        }
    }) { Text("保存语音设置") }
    if (notice.isNotEmpty()) Text(notice, style = MaterialTheme.typography.labelMedium)
    CharacterVoiceSection(library, characterVoices, saved.provider)
}

@Composable
private fun CharacterVoiceSection(
    library: LibraryRepository,
    characterVoices: DesktopCharacterVoices,
    provider: DesktopTtsProvider
) {
    var books by remember(library) { mutableStateOf<List<Book>>(emptyList()) }
    var bookId by remember(library) { mutableStateOf<String?>(null) }
    var picker by remember { mutableStateOf(false) }
    LaunchedEffect(library) { books = library.loadBooks() }
    val selectedBook = books.firstOrNull { it.id == bookId } ?: books.firstOrNull()
    Text("书籍角色音色 · ${provider.label}", style = MaterialTheme.typography.titleMedium)
    if (selectedBook == null) {
        Text("导入书籍后可设置旁白、对白和角色音色。")
        return
    }
    Box {
        OutlinedButton(onClick = { picker = true }) { Text(selectedBook.title) }
        DropdownMenu(expanded = picker, onDismissRequest = { picker = false }) {
            for (book in books) {
                DropdownMenuItem(text = { Text(book.title) }, onClick = { bookId = book.id; picker = false })
            }
        }
    }
    var saved by remember(selectedBook.id, provider) { mutableStateOf(characterVoices.assignments(selectedBook.id, provider)) }
    var draft by remember(selectedBook.id, provider) { mutableStateOf(saved) }
    var name by remember(selectedBook.id, provider) { mutableStateOf("") }
    var notice by remember(selectedBook.id, provider) { mutableStateOf("") }
    Text("角色名称应与书中的对白归属一致。未识别的角色使用对白音色。")
    for (role in listOf("narrator", "dialogue") + (draft.keys - setOf("narrator", "dialogue"))) {
        val label = when (role) {
            "narrator" -> "旁白"
            "dialogue" -> "默认对白"
            else -> role
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(value = draft[role].orEmpty(), onValueChange = { draft = draft + (role to it); notice = "" },
                label = { Text("$label · 音色") }, singleLine = true, modifier = Modifier.weight(1f))
            if (role != "narrator" && role != "dialogue") {
                TextButton(onClick = { draft = draft - role; notice = "" }) { Text("删除") }
            }
        }
    }
    val normalized = name.trim().lowercase(Locale.ROOT)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("角色名") },
            singleLine = true, modifier = Modifier.weight(1f))
        OutlinedButton(enabled = normalized.isNotEmpty() && normalized !in draft && normalized !in setOf("narrator", "dialogue"),
            onClick = { draft = draft + (normalized to ""); name = ""; notice = "" }) { Text("添加角色") }
    }
    Button(enabled = draft != saved, onClick = {
        try {
            characterVoices.save(selectedBook.id, provider, draft)
            saved = characterVoices.assignments(selectedBook.id, provider)
            draft = saved
            notice = "角色音色已保存"
        } catch (_: Exception) {
            notice = "角色音色保存失败"
        }
    }) { Text("保存角色音色") }
    if (notice.isNotEmpty()) Text(notice, style = MaterialTheme.typography.labelMedium)
}
