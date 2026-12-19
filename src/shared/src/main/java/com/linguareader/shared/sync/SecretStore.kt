package com.linguareader.shared.sync

import com.linguareader.shared.data.replaceFileAtomically
import com.linguareader.shared.data.readJsonObjectStrict
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * 令牌/凭据存储接缝。**任何实现都不得把明文写进日志或普通偏好**。
 * - Android：Android Keystore 加密后落 SharedPreferences（复用既有 CloudKeyStore 能力）
 * - 桌面：优先系统凭据管理器（Windows cmdkey / macOS security / Linux secret-tool），
 *   不可用时降级为 0600 文件并在 UI 明确警告（D4）
 * - 测试：[InMemorySecretStore]
 */
interface SecretStore {
    fun get(key: String): String?
    fun put(key: String, value: String)
    fun remove(key: String)
}

class InMemorySecretStore : SecretStore {
    private val values = LinkedHashMap<String, String>()

    override fun get(key: String): String? = values[key]

    override fun put(key: String, value: String) {
        values[key] = value
    }

    override fun remove(key: String) {
        values.remove(key)
    }
}

/**
 * 兜底实现：JSON 文件 + 尽力设 0600。**安全性弱于系统凭据管理器**，
 * 只应在系统 CLI 不可用时降级使用，并在设置页明确告知用户。
 */
class FileSecretStore(private val file: File) : SecretStore {
    private val lock = file.canonicalPath.intern()

    override fun get(key: String): String? = synchronized(lock) {
        try { read()[key] } catch (_: IOException) { null }
    }

    override fun put(key: String, value: String) {
        synchronized(lock) {
            val map = read()
            map[key] = value
            write(map)
        }
    }

    override fun remove(key: String) {
        synchronized(lock) {
            val map = read()
            if (map.remove(key) != null) write(map)
        }
    }

    private fun read(): MutableMap<String, String> {
        if (!file.exists()) return LinkedHashMap()
        val json = try {
            file.readJsonObjectStrict()
        } catch (_: JSONException) {
            // Parser exceptions can contain the input. Never forward them to the UI or logs.
            throw IOException("Cannot read local account storage")
        }
        val map = LinkedHashMap<String, String>()
        for (key in json.keys()) map[key] = json.optString(key)
        return map
    }

    private fun write(map: Map<String, String>) {
        val parent = file.absoluteFile.parentFile ?: throw IOException("Missing account storage directory")
        if (!parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) {
            throw IOException("Cannot create account storage directory")
        }
        val json = JSONObject()
        for ((key, value) in map) json.put(key, value)
        val temp = File.createTempFile("account-", ".tmp", parent)
        try {
            runCatching {
                temp.setReadable(false, false)
                temp.setReadable(true, true)
                temp.setWritable(false, false)
                temp.setWritable(true, true)
            }
            temp.outputStream().use { output ->
                output.write(json.toString().toByteArray(Charsets.UTF_8))
                output.fd.sync()
            }
            replaceFileAtomically(temp, file.absoluteFile)
        } finally {
            temp.delete()
        }
    }
}
