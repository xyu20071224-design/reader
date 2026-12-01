package com.linguareader.app.skin

import android.content.Context
import com.linguareader.shared.ui.skin.SkinBuiltIns
import com.linguareader.shared.ui.skin.SkinSpec

/**
 * 分别保存当前选择和最近导入的图片配色。空选择表示自动，内置配色按 id 读取当前版本。
 * 两个键沿用已有偏好，升级后仍能读取已保存的图片皮肤。
 */
object SkinStore {

    private const val PREFS = "app_skin"
    private const val KEY_SELECTED_ID = "selected_skin_id"
    private const val KEY_CUSTOM_JSON = "selected_skin_json"

    /** 未显式选择或自定义数据损坏时返回 null，外壳继续跟随阅读主题/系统。 */
    fun selected(context: Context): SkinSpec? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val id = prefs.getString(KEY_SELECTED_ID, null) ?: return null
        SkinBuiltIns.byId(id)?.let { return it }
        return currentCustom(context)?.takeIf { it.id == id }
    }

    /** 兼容需要非空皮肤的调用方。 */
    fun load(context: Context): SkinSpec = selected(context) ?: SkinBuiltIns.light

    /** 选中一个内置皮肤。 */
    fun selectBuiltIn(context: Context, id: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_SELECTED_ID, id)
            .apply()
    }

    fun selectAuto(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(KEY_SELECTED_ID)
            .apply()
    }

    /** 选中一个自定义（图片）皮肤，连同它的 JSON 一起存。 */
    fun selectCustom(context: Context, spec: SkinSpec) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_SELECTED_ID, spec.id)
            .putString(KEY_CUSTOM_JSON, spec.toJson())
            .apply()
    }

    /** 移除保存的图片配色。若它正在使用，应用同时恢复自动配色。 */
    fun clearCustom(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val edit = prefs.edit().remove(KEY_CUSTOM_JSON)
        if (SkinBuiltIns.byId(prefs.getString(KEY_SELECTED_ID, null)) == null) {
            edit.remove(KEY_SELECTED_ID)
        }
        edit.apply()
    }

    /** 最近保存的图片配色，切换到内置或自动配色后仍可重新选择。 */
    fun currentCustom(context: Context): SkinSpec? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val json = prefs.getString(KEY_CUSTOM_JSON, null) ?: return null
        return runCatching { SkinSpec.fromJson(json) }.getOrNull()
    }
}
