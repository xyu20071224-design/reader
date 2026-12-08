package com.linguareader.app.reader

import android.content.Context
import android.graphics.Rect
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.webkit.WebView
import com.linguareader.app.R
import com.linguareader.shared.reader.ReadingPassageSelection
import org.json.JSONObject

/** Extends the system selection menu; the standard copy/select actions remain available. */
internal class ExplanationWebView(
    context: Context,
    private val onPassage: (JSONObject) -> Unit
) : WebView(context) {
    override fun startActionMode(callback: ActionMode.Callback): ActionMode? =
        super.startActionMode(wrap(callback))

    override fun startActionMode(callback: ActionMode.Callback, type: Int): ActionMode? =
        super.startActionMode(wrap(callback), type)

    private fun wrap(callback: ActionMode.Callback): ActionMode.Callback =
        if (callback is PassageCallback) callback else PassageCallback(callback)

    private inner class PassageCallback(private val delegate: ActionMode.Callback) : ActionMode.Callback2() {
        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean =
            delegate.onCreateActionMode(mode, menu).also { created ->
                if (created) addPassageAction(menu)
            }

        override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
            val changed = delegate.onPrepareActionMode(mode, menu)
            return addPassageAction(menu) || changed
        }

        private fun addPassageAction(menu: Menu): Boolean {
            if (menu.findItem(R.string.reader_explain_selection) != null) return false
            menu.add(Menu.NONE, R.string.reader_explain_selection, Menu.NONE, R.string.reader_explain_selection)
            return true
        }

        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
            if (item.itemId != R.string.reader_explain_selection) return delegate.onActionItemClicked(mode, item)
            val chapterUrl = url
            evaluateJavascript(ReadingPassageSelection.script) { encoded ->
                val payload = runCatching { JSONObject(encoded) }.getOrNull()
                if (url == chapterUrl && payload != null && isAttachedToWindow) {
                    onPassage(payload)
                    mode.finish()
                }
            }
            return true
        }

        override fun onGetContentRect(mode: ActionMode, view: View, outRect: Rect) {
            if (delegate is ActionMode.Callback2) delegate.onGetContentRect(mode, view, outRect)
            else super.onGetContentRect(mode, view, outRect)
        }

        override fun onDestroyActionMode(mode: ActionMode) = delegate.onDestroyActionMode(mode)
    }
}
