package com.linguareader.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.linguareader.shared.ai.AiProtocol
import com.linguareader.shared.ai.AiProviderProfile
import com.linguareader.shared.ai.AiSettings
import com.linguareader.shared.ai.AiTranslators
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URI
import java.util.UUID

@Composable
fun AiProfilesSection(service: DesktopTranslationService) {
    val scope = rememberCoroutineScope()
    var settings by remember(service) { mutableStateOf<AiSettings?>(null) }
    var draft by remember(service) { mutableStateOf<AiProviderProfile?>(null) }
    var saving by remember(service) { mutableStateOf(false) }
    var status by remember(service) { mutableStateOf("") }
    var draftStatus by remember(service) { mutableStateOf("") }

    fun load() {
        scope.launch {
            try {
                settings = withContext(Dispatchers.IO) { service.profiles.load() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                status = "无法读取 AI 服务商配置"
            }
        }
    }

    fun save(updated: AiSettings, closeDraft: Boolean = false) {
        saving = true
        scope.launch {
            try {
                settings = withContext(Dispatchers.IO) {
                    service.profiles.save(updated)
                    service.profiles.load()
                }
                status = "AI 设置已保存"
                if (closeDraft) draft = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (closeDraft) draftStatus = "无法保存 AI 设置"
                else status = "无法保存 AI 设置"
            } finally {
                saving = false
            }
        }
    }

    LaunchedEffect(service) { load() }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("AI 服务商", style = MaterialTheme.typography.titleMedium)
        val current = settings
        if (current != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Switch(
                    checked = current.enabled, enabled = !saving && current.providers.isNotEmpty(),
                    onCheckedChange = { save(current.copy(enabled = it)) }
                )
                Text("启用在线 AI")
            }
            Text("在线 AI 仅在主动查询或开始翻译时向选定服务商发送内容。")
            if ((service.secrets as? DesktopSecretStore)?.secure == false) {
                Text("此系统未启用系统凭据存储，API Key 将存放于本机凭据文件。")
            }
            current.providers.forEach { profile ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(profile.displayLabel, Modifier.weight(1f))
                    if (current.activeProvider?.id == profile.id) Text("当前服务商")
                    else TextButton(enabled = !saving, onClick = {
                        save(current.copy(activeProviderId = profile.id))
                    }) { Text("设为当前") }
                    TextButton(enabled = !saving, onClick = { draftStatus = ""; draft = profile }) { Text("编辑") }
                }
            }
            OutlinedButton(enabled = !saving, onClick = {
                draftStatus = ""
                draft = AiProviderProfile(
                    id = UUID.randomUUID().toString(), baseUrl = "https://api.deepseek.com", model = "deepseek-v4-flash"
                )
            }) { Text("添加服务商") }
        }
        if (status.isNotBlank()) Text(status)
    }

    val current = settings
    val editing = draft
    if (current != null && editing != null) {
        val clean = editing.copy(
            name = editing.name.trim(), baseUrl = editing.baseUrl.trim(), apiKey = editing.apiKey.trim(),
            model = editing.model.trim()
        )
        val canSave = clean.apiKey.isNotBlank() && clean.model.isNotBlank() &&
            runCatching {
                URI(clean.baseUrl).let { it.scheme in listOf("http", "https") && it.host != null && it.userInfo == null }
            }.getOrDefault(false)
        AlertDialog(
            onDismissRequest = { if (!saving) draft = null },
            title = { Text("AI 服务商") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(editing.name, { draft = editing.copy(name = it) },
                        Modifier.fillMaxWidth(), enabled = !saving, label = { Text("名称") }, singleLine = true)
                    OutlinedTextField(editing.baseUrl, { draft = editing.copy(baseUrl = it) },
                        Modifier.fillMaxWidth(), enabled = !saving, label = { Text("服务地址") }, singleLine = true)
                    OutlinedTextField(editing.model, { draft = editing.copy(model = it) },
                        Modifier.fillMaxWidth(), enabled = !saving, label = { Text("模型") }, singleLine = true)
                    OutlinedTextField(editing.apiKey, { draft = editing.copy(apiKey = it) },
                        Modifier.fillMaxWidth(), enabled = !saving, label = { Text("API Key") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation())
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        AiProtocol.ALL.zip(listOf("OpenAI", "Anthropic", "Gemini")).forEach { (protocol, label) ->
                            FilterChip(
                                selected = editing.protocol == protocol, enabled = !saving,
                                onClick = { draft = editing.copy(protocol = protocol) },
                                label = { Text(label) }
                            )
                        }
                    }
                    TextButton(enabled = canSave && !saving, onClick = {
                        saving = true
                        draftStatus = "正在测试连接…"
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) { AiTranslators.forProvider(clean).verifyConnection() }
                                draftStatus = "连接成功"
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                draftStatus = "连接失败。请检查地址、协议、模型和 API Key。"
                            } finally {
                                saving = false
                            }
                        }
                    }) { Text("测试连接") }
                    if (draftStatus.isNotBlank()) Text(draftStatus)
                }
            },
            confirmButton = {
                TextButton(enabled = canSave && !saving, onClick = {
                    val profiles = if (current.providers.any { it.id == clean.id }) {
                        current.providers.map { if (it.id == clean.id) clean else it }
                    } else current.providers + clean
                    save(current.copy(
                        providers = profiles, activeProviderId = current.activeProvider?.id ?: clean.id
                    ), closeDraft = true)
                }) { Text("保存") }
            },
            dismissButton = {
                Row {
                    if (current.providers.any { it.id == editing.id }) {
                        TextButton(enabled = !saving, onClick = {
                            val remaining = current.providers.filterNot { it.id == editing.id }
                            save(current.copy(
                                providers = remaining,
                                enabled = current.enabled && remaining.isNotEmpty(),
                                activeProviderId = remaining.firstOrNull { it.id == current.activeProviderId }?.id
                                    ?: remaining.firstOrNull()?.id.orEmpty()
                            ), closeDraft = true)
                        }) { Text("删除") }
                    }
                    TextButton(enabled = !saving, onClick = { draft = null }) { Text("取消") }
                }
            }
        )
    }
}
