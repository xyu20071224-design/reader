package com.linguareader.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.linguareader.shared.sync.SyncSettings
import com.linguareader.shared.sync.SyncItemState

/**
 * 设置页里的「云同步」区块。只负责收集输入并把动作转发给 [DesktopSyncController]；
 * 具体网络与冲突逻辑在 :shared。
 */
@Composable
fun SyncSettingsSection(sync: DesktopSyncController) {
    var serverUrl by remember { mutableStateOf(sync.settings.serverUrl) }
    var username by remember { mutableStateOf(sync.settings.username) }
    var fingerprint by remember { mutableStateOf(sync.settings.pinnedCertSha256) }
    var enabled by remember(sync.settings.enabled) { mutableStateOf(sync.settings.enabled) }
    var password by remember(serverUrl, username, fingerprint) { mutableStateOf("") }
    var claimLegacyData by remember(serverUrl, username, fingerprint, sync.canClaimLegacyData) { mutableStateOf(false) }
    val target = SyncSettings(enabled, serverUrl.trim(), username.trim(), fingerprint.trim())
    val savedTarget = target == sync.settings

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().toggleable(
                value = enabled, enabled = !sync.busy, role = Role.Checkbox,
                onValueChange = { enabled = it }
            ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(checked = enabled, onCheckedChange = null, enabled = !sync.busy)
            Text("开启云同步")
        }
        Row(
            modifier = Modifier.fillMaxWidth().toggleable(
                value = sync.autoUpload && savedTarget, enabled = sync.canUpload && savedTarget && !sync.busy,
                role = Role.Checkbox, onValueChange = sync::changeAutoUpload
            ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(checked = sync.autoUpload && savedTarget, onCheckedChange = null, enabled = sync.canUpload && savedTarget && !sync.busy)
            Text("为当前账号自动上传新导入的原文件")
        }
        Text(
            "与自托管服务器同步阅读进度和生词卡。每个账号使用独立书库。",
            style = MaterialTheme.typography.labelSmall
        )

        OutlinedTextField(
            value = serverUrl,
            onValueChange = { serverUrl = it },
            label = { Text("服务器地址（https://IP:端口）") },
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = username,
            onValueChange = { username = it },
            label = { Text("用户名") },
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("密码") },
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = fingerprint,
            onValueChange = { fingerprint = it },
            label = { Text("服务端证书 SHA-256 指纹（自签证书必填）") },
            modifier = Modifier.fillMaxWidth()
        )

        if (sync.canClaimLegacyData) {
            Row(
                modifier = Modifier.fillMaxWidth().toggleable(
                    value = claimLegacyData, enabled = !sync.busy, role = Role.Checkbox,
                    onValueChange = { claimLegacyData = it }
                ),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(checked = claimLegacyData, onCheckedChange = null, enabled = !sync.busy)
                Text("将此设备的旧书库和待上传数据归入本次登录的账号。仅在该账号尚无独立书库时可选。")
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { sync.update(target) },
                enabled = !sync.busy
            ) { Text("保存设置") }
            Button(onClick = {
                val submittedPassword = password
                val claim = claimLegacyData && sync.canClaimLegacyData
                password = ""
                claimLegacyData = false
                sync.login(submittedPassword, target, claim)
            }, enabled = !sync.busy) { Text("登录") }
            Button(onClick = { sync.syncNow() }, enabled = !sync.busy && savedTarget && sync.canUpload) { Text("立即同步") }
            OutlinedButton(onClick = { sync.logout() }, enabled = !sync.busy && savedTarget) { Text("登出") }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { sync.refreshRemoteBooks() }, enabled = !sync.busy && savedTarget) { Text("查看云端书籍") }
            sync.syncDetail?.let { detail ->
                Text("同步项目：已同步 ${detail.summary.syncedCount} · 待同步 ${detail.summary.pendingCount} · 仅本地 ${detail.summary.localOnlyCount}")
            }
        }
        if (sync.remoteBooks.isNotEmpty()) {
            Text("云端书籍", style = MaterialTheme.typography.titleMedium)
            sync.remoteBooks.forEach { book ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("${book.displayName} · ${book.sizeBytes / 1024} KB")
                    OutlinedButton(onClick = { sync.downloadRemoteBook(book) }, enabled = !sync.busy) { Text("下载") }
                }
            }
        }
        sync.syncDetail?.books?.forEach { book ->
            val sourceState = book.sourceState
            val sourceDetail = if (sourceState == null) "未检查" else "${sourceState.label()} · ${book.sourceSizeBytes} 字节"
            Text("${book.title}：阅读进度 ${book.progressState.label()} · 原书文件 $sourceDetail", style = MaterialTheme.typography.labelSmall)
        }
        sync.syncDetail?.words?.forEach { word ->
            Text("${word.headword}：${word.state.label()}", style = MaterialTheme.typography.labelSmall)
        }

        if (!sync.secureStorage) {
            Text(
                "注意：未检测到系统凭据管理器，令牌将以 0600 文件保存，安全性较弱。",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.labelSmall
            )
        }
        if (sync.status.isNotBlank()) {
            Text(sync.status, style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun SyncItemState.label(): String = when (this) {
    SyncItemState.SYNCED -> "已同步"
    SyncItemState.PENDING -> "待同步"
    SyncItemState.LOCAL_ONLY -> "仅本地"
}
