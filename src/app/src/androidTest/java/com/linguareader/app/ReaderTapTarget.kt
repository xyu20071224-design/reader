package com.linguareader.app

import android.graphics.Rect
import android.webkit.WebView
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.math.roundToInt

/** DOM lookup can be ready before reflow and the WebView's screen bounds have settled. */
internal class ReaderTapTarget {
    private var previous: Pair<Int, Int>? = null

    fun sample(web: WebView, raw: String?): Pair<Int, Int>? {
        val value = JSONTokener(raw ?: "null").nextValue()
        val point = if (value is String && web.hasWindowFocus() && web.isShown && web.width > 0) {
            val hit = JSONObject(value)
            val width = hit.getDouble("visualWidth")
            if (width > 0) {
                val origin = IntArray(2).also(web::getLocationOnScreen)
                val scale = web.width / width
                val x = (hit.getDouble("x") * scale).roundToInt()
                val y = (hit.getDouble("y") * scale).roundToInt()
                val visible = Rect()
                if (web.getLocalVisibleRect(visible) && visible.contains(x, y)) {
                    (origin[0] + x) to (origin[1] + y)
                } else null
            } else null
        } else null
        val stable = point != null && point == previous
        previous = point
        return if (stable) point else null
    }
}
