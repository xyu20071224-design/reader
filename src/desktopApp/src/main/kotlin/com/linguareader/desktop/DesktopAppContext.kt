package com.linguareader.desktop

import com.linguareader.shared.app.AppContext
import com.linguareader.shared.app.PreferencesStore
import com.linguareader.shared.data.readJsonObjectStrict
import com.linguareader.shared.data.writeTextAtomically
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * [AppContext] 的桌面实现（迁移方案 §4 平台面，M2 刀5）。
 *
 * `filesDir` 由宿主传入（正式产品 = 用户数据目录，如 `%APPDATA%/LinguaReader`，
 * M2 桌面 UI 阶段接线；冒烟/测试传临时目录）。prefs(name) 落成
 * `<filesDir>/prefs/<name>.json`，一个名字一个文件，写穿即持久——语义对齐
 * Android 侧 `SharedPreferencesStore`（同键名、同取值行为，两端数据面一致）。
 */
class DesktopAppContext(override val filesDir: File) : AppContext {
    private val prefsDir = File(filesDir, "prefs")
    private val stores = ConcurrentHashMap<String, PreferencesStore>()

    override fun prefs(name: String): PreferencesStore =
        stores.computeIfAbsent(name) { JsonPreferencesStore(File(prefsDir, "$name.json")) }
}

/**
 * 按文件串行读改写。不同窗口可能各持有一个 Context，不能把各自缓存的旧值整份写回。
 * 语法损坏的偏好允许重新设置，读盘 I/O 失败则不得按空设置覆盖。
 */
class JsonPreferencesStore(private val file: File) : PreferencesStore {
    private val lock = file.canonicalPath.intern()

    private fun read(): JSONObject {
        if (!file.isFile) return JSONObject()
        return try {
            file.readJsonObjectStrict()
        } catch (_: JSONException) {
            JSONObject()
        }
    }

    override fun getString(key: String): String? = synchronized(lock) {
        runCatching { read().opt(key) as? String }.getOrNull()
    }

    override fun putString(key: String, value: String) {
        synchronized(lock) {
            val updated = read().put(key, value)
            writeTextAtomically(file, updated.toString(2))
        }
    }
}
