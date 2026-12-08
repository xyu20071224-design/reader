package com.linguareader.app.reader

import android.content.Context
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.graphics.Rect
import android.os.SystemClock
import android.view.ActionMode
import android.view.InputDevice
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.viewinterop.AndroidView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.linguareader.app.R
import com.linguareader.app.skin.LocalDesignTokens
import com.linguareader.app.skin.SkinRegistry
import com.linguareader.shared.ai.ReadingExplanationEngine
import com.linguareader.shared.ai.ReadingExplanationRequest
import com.linguareader.shared.data.ReaderPreferences
import com.linguareader.shared.reader.ReaderScripts
import com.linguareader.shared.reader.ReadingPassageSelection
import com.linguareader.shared.ui.skin.SkinBuiltIns
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Real WebView Range, a deterministic platform menu contract, and a real touchscreen long press. */
@RunWith(AndroidJUnit4::class)
class ReaderExplanationSelectionDeviceTest {
    companion object {
        private lateinit var automation: UiAutomation

        @BeforeClass
        @JvmStatic
        fun connectAutomationBeforeComposeStartsSwitchingActivities() {
            // Acquire once, before any test rule launches an activity. Repeated
            // getUiAutomation calls during Compose's activity transitions can
            // race an in-flight platform connection on recent Android builds.
            automation = requireNotNull(InstrumentationRegistry.getInstrumentation().getUiAutomation(0))
            automation.serviceInfo = automation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
        }
    }

    @get:Rule val compose = createComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val ready = AtomicBoolean(false)
    private val selectedPayload = AtomicReference<JSONObject?>()
    private val explanation = mutableStateOf<ReaderExplanationUiState?>(null)
    private lateinit var browser: ExplanationWebView
    private val passage = "Selected passage for explanation."
    private val offlineReason = "Device offline evidence"
    private var contractActionMode: ActionMode? = null

    @After
    fun releaseSelectionUiBeforeTheNextActivity() {
        if (!::browser.isInitialized) return
        instrumentation.runOnMainSync { contractActionMode?.finish() }
        // Programmatic ranges can outlive a test method while the old activity's
        // floating windows are still being removed by WindowManager.
        runCatching {
            evaluate("window.getSelection().removeAllRanges();")
            compose.runOnIdle { explanation.value = null }
            instrumentation.waitForIdleSync()
        }.onFailure { android.util.Log.w("PassageSelectionTest", "Selection cleanup failed", it) }
    }

    private fun showReader() {
        compose.setContent {
            CompositionLocalProvider(LocalDesignTokens provides SkinRegistry.toDesignTokens(SkinBuiltIns.light)) {
                MaterialTheme {
                    AndroidView(modifier = Modifier.fillMaxSize(), factory = { activityContext ->
                        ExplanationWebView(activityContext) { payload ->
                            selectedPayload.set(payload)
                            val anchor = requireNotNull(ReadingPassageSelection.anchor("device-book", 2, payload))
                            val local = ReadingExplanationEngine.offline(ReadingExplanationRequest(anchor), offlineReason)
                            explanation.value = ReaderExplanationUiState(anchor, result = local,
                                status = context.getString(R.string.reader_explain_offline))
                        }.apply {
                            browser = this
                            settings.javaScriptEnabled = true
                            webViewClient = object : WebViewClient() {
                                override fun onPageFinished(view: WebView, url: String?) { ready.set(true) }
                            }
                            loadDataWithBaseURL("https://reader.invalid/chapter-2.xhtml",
                                """<html><head><meta name="viewport" content="width=device-width,initial-scale=1"></head>
                                <body><article id="lingua-reader-content"><p>$passage</p></article></body></html>""",
                                "text/html", "UTF-8", null)
                        }
                    })
                    explanation.value?.let { state ->
                        ReaderExplanationSheet(state, { explanation.value = null }, {}, {}, {}, {}, {},
                            { error("Viewing local evidence must not generate a request") },
                            { _, _ -> error("Viewing local evidence must not send a follow-up") }, {}, {})
                    }
                }
            }
        }
        compose.waitUntil(15_000) { ready.get() }
    }

    private fun evaluate(script: String): String {
        val result = AtomicReference<String>()
        val done = CountDownLatch(1)
        instrumentation.runOnMainSync {
            browser.evaluateJavascript(script) { result.set(it); done.countDown() }
        }
        assertTrue("WebView JavaScript timed out", done.await(15, TimeUnit.SECONDS))
        return result.get()
    }

    private fun selectPassage() {
        val diagnostic = JSONObject(evaluate("""
            (function() {
                const paragraph = document.querySelector('#lingua-reader-content p');
                const range = document.createRange(); range.selectNodeContents(paragraph);
                const selection = window.getSelection(); selection.removeAllRanges(); selection.addRange(range);
                const rect=paragraph.getBoundingClientRect();
                return {text:selection.toString(),paragraph:paragraph.outerHTML,rangeText:range.toString(),
                    rangeCount:selection.rangeCount,collapsed:selection.isCollapsed,
                    width:rect.width,height:rect.height,display:getComputedStyle(paragraph).display,
                    readyCalls:(window.__bridgeCalls||[]).filter(function(name){return name==='onReady';}).length};
            })()
        """.trimIndent()))
        assertEquals("Selection DOM diagnostic: $diagnostic", passage, diagnostic.getString("text"))
    }

    private fun installReaderCore() {
        evaluate("window.__bridgeCalls=[];window.ReaderBridge=new Proxy({}, {get:function(_,name){return function(){window.__bridgeCalls.push(name);};}});")
        evaluate(ReaderScripts.bootstrap(0, ReaderPreferences()))
        // bootstrap first installs the scroller, then fonts/timers measure the columns.
        // A visible, measured paragraph is required before Chromium can expose its Selection.
        compose.waitUntil(15_000) {
            evaluate("""
                (function(){
                    const p=document.querySelector('#lingua-reader-content p');
                    if(!p || !window.__bridgeCalls.includes('onReady')) return false;
                    const rect=p.getBoundingClientRect();
                    return rect.width>0 && rect.height>0 && rect.top>=0 && rect.top<innerHeight;
                })()
            """.trimIndent()) == "true"
        }
        val drawn = CountDownLatch(1)
        instrumentation.runOnMainSync {
            browser.requestFocus()
            browser.postVisualStateCallback(1L, object : WebView.VisualStateCallback() {
                override fun onComplete(requestId: Long) { drawn.countDown() }
            })
        }
        assertTrue("Measured reader layout did not produce a visible frame", drawn.await(15, TimeUnit.SECONDS))
    }

    private fun selectionText(): String =
        JSONObject("{\"text\":" + evaluate("window.getSelection().toString()") + "}").getString("text")

    private fun awaitOwnedTouchTarget(x: Float, y: Float) {
        var diagnostic = ""
        compose.waitUntil(15_000) {
            var focusedAndVisible = false
            instrumentation.runOnMainSync {
                browser.requestFocus()
                val visible = Rect()
                focusedAndVisible = browser.isAttachedToWindow && browser.hasWindowFocus() &&
                    browser.rootView.hasWindowFocus() && browser.windowVisibility == View.VISIBLE &&
                    browser.getGlobalVisibleRect(visible) && visible.contains(x.toInt(), y.toInt())
            }
            val coveringWindows = automation.windows.sortedByDescending { it.layer }.filter { window ->
                val bounds = Rect().also { window.getBoundsInScreen(it) }
                bounds.contains(x.toInt(), y.toInt()) && window.root != null
            }
            val top = coveringWindows.firstOrNull()
            diagnostic = "focused=$focusedAndVisible target=($x,$y) windows=" + coveringWindows.joinToString {
                "id=${it.id},type=${it.type},layer=${it.layer},active=${it.isActive},focused=${it.isFocused},package=${it.root?.packageName}"
            }
            focusedAndVisible && top?.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                top.root?.packageName?.toString() == context.packageName
        }
        android.util.Log.i("PassageSelectionTest", "Owned real-touch target ready: $diagnostic")
    }

    private fun clickNativeExplanationAction() {
        val title = context.getString(R.string.reader_explain_selection)
        fun roots(): List<AccessibilityNodeInfo> =
            automation.windows.mapNotNull { it.root } + listOfNotNull(automation.rootInActiveWindow)
        fun find(node: AccessibilityNodeInfo, predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
            if (predicate(node)) return node
            for (index in 0 until node.childCount) node.getChild(index)?.let { child ->
                find(child, predicate)?.let { return it }
            }
            return null
        }
        fun clickNode(node: AccessibilityNodeInfo): Boolean {
            var target: AccessibilityNodeInfo? = node
            while (target != null) {
                if (target.isClickable && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                target = target.parent
            }
            return false
        }
        var openedOverflow = false
        val deadline = SystemClock.uptimeMillis() + 5_000
        while (SystemClock.uptimeMillis() < deadline) {
            val action = roots().firstNotNullOfOrNull { root -> find(root) { it.text?.toString() == title } }
            if (action != null && clickNode(action)) return
            if (!openedOverflow) {
                val overflow = roots().firstNotNullOfOrNull { root -> find(root) {
                    Regex("more|overflow|更多|展开", RegexOption.IGNORE_CASE)
                        .containsMatchIn(it.contentDescription?.toString().orEmpty())
                } }
                if (overflow != null) openedOverflow = clickNode(overflow)
            }
            SystemClock.sleep(100)
        }
        val surface = buildString {
            fun dump(node: AccessibilityNodeInfo, indent: String) {
                val bounds = Rect().also { node.getBoundsInScreen(it) }
                appendLine("$indent${node.className} text=${node.text} description=${node.contentDescription} clickable=${node.isClickable} visible=${node.isVisibleToUser} bounds=$bounds")
                for (index in 0 until node.childCount) node.getChild(index)?.let { dump(it, "$indent  ") }
            }
            roots().forEachIndexed { index, root -> appendLine("WINDOW $index"); dump(root, "") }
        }
        java.io.File(context.getExternalFilesDir(null), "passage-native-menu.txt").writeText(surface)
        automation.takeScreenshot()?.let { bitmap ->
            java.io.File(context.getExternalFilesDir(null), "passage-native-menu.png").outputStream().use {
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        error("Native explanation action absent after real long press. Opened overflow=$openedOverflow\n$surface")
    }

    @Test
    fun nativeSelectionMenuExtractsRealRangeAndOpensOfflineExplanation() {
        showReader()
        selectPassage()
        val actionMode = AtomicReference<ActionMode?>()
        instrumentation.runOnMainSync {
            actionMode.set(browser.startActionMode(object : ActionMode.Callback {
                override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                    menu.add(Menu.NONE, android.R.id.copy, Menu.NONE, android.R.string.copy)
                    return true
                }
                override fun onPrepareActionMode(mode: ActionMode, menu: Menu) = false
                override fun onActionItemClicked(mode: ActionMode, item: MenuItem) = false
                override fun onDestroyActionMode(mode: ActionMode) = Unit
            }, ActionMode.TYPE_FLOATING))
            contractActionMode = actionMode.get()
            val mode = actionMode.get()
            assertNotNull("The platform floating selection menu must open", mode)
            assertNotNull("Copy must remain in the native menu", mode!!.menu.findItem(android.R.id.copy))
            assertEquals(context.getString(R.string.reader_explain_selection),
                mode.menu.findItem(R.string.reader_explain_selection)?.title?.toString())
            assertTrue(mode.menu.performIdentifierAction(R.string.reader_explain_selection, 0))
        }
        compose.waitUntil(15_000) { selectedPayload.get() != null }
        assertEquals(passage, selectedPayload.get()!!.getString("text"))
        assertEquals(0, selectedPayload.get()!!.getInt("block"))
        assertEquals(0, selectedPayload.get()!!.getInt("start"))
        assertEquals(passage.length, selectedPayload.get()!!.getInt("end"))
        compose.onNodeWithTag("reader_explanation_sheet").assertIsDisplayed()
        // This is fixture data, not an application resource string.
        val expectedGap = "• $offlineReason"
        compose.onNodeWithText(expectedGap).assertExists()
        assertEquals(false, explanation.value!!.result!!.generatedByAi)
    }

    @Test
    fun selectedRangeSurvivesProductionPageTurnAndLookupHandlers() {
        showReader()
        installReaderCore()
        selectPassage()
        val result = JSONObject(evaluate("""
            (function() {
                window.__bridgeCalls=[];
                const paragraph=document.querySelector('#lingua-reader-content p');
                const rect=paragraph.getBoundingClientRect();
                const x=rect.left+80, y=rect.top+10;
                ['pointerdown','pointermove','pointerup'].forEach(function(type,index){
                    paragraph.dispatchEvent(new PointerEvent(type, {bubbles:true,cancelable:true,
                        pointerType:'touch',isPrimary:true,button:0,clientX:x-index*60,clientY:y}));
                });
                return {text:window.getSelection().toString(),calls:window.__bridgeCalls};
            })()
        """.trimIndent()))
        assertEquals(passage, result.getString("text"))
        assertEquals("Selection must not call word lookup, pagination, or toolbar bridges", 0, result.getJSONArray("calls").length())
    }

    @Test
    fun realLongPressOpensNativeExplanationMenuAndOfflineSheet() {
        showReader()
        installReaderCore()
        // Measure letters inside the first word, rather than long-pressing blank paragraph space.
        val target = JSONObject(evaluate("""
            (function(){
                const p=document.querySelector('#lingua-reader-content p');
                const range=document.createRange(); range.setStart(p.firstChild,1); range.setEnd(p.firstChild,5);
                const rect=range.getBoundingClientRect();
                window.__bridgeCalls=[];
                return {x:rect.left+rect.width/2,y:rect.top+rect.height/2,viewport:innerWidth,
                    width:rect.width,height:rect.height};
            })()
        """.trimIndent()))
        assertTrue("Long-press target must have real text geometry: $target", target.getDouble("width") > 0 && target.getDouble("height") > 0)
        val screen = IntArray(2)
        var scale = 1f
        instrumentation.runOnMainSync {
            browser.getLocationOnScreen(screen)
            scale = browser.width / target.getDouble("viewport").toFloat()
        }
        val x = screen[0] + target.getDouble("x").toFloat() * scale
        val y = screen[1] + target.getDouble("y").toFloat() * scale
        awaitOwnedTouchTarget(x, y)
        val downTime = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0).apply {
            source = InputDevice.SOURCE_TOUCHSCREEN
        }
        try {
            // Instrumentation.sendPointerSync uses UID-targeted injection on
            // recent Android releases; the platform selection toolbar has its
            // own window. UiAutomation supplies a real system touch stream.
            assertTrue("Real touchscreen DOWN was rejected", automation.injectInputEvent(down, true))
            SystemClock.sleep(maxOf(1000L, ViewConfiguration.getLongPressTimeout().toLong() + 300L))
            val up = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y, 0).apply {
                source = InputDevice.SOURCE_TOUCHSCREEN
            }
            try {
                assertTrue("Real touchscreen UP was rejected", automation.injectInputEvent(up, true))
            } finally {
                up.recycle()
            }
        } finally {
            down.recycle()
        }
        compose.waitUntil(10_000) { selectionText().isNotBlank() }
        val selected = selectionText()
        assertTrue("A real long press must select text from the passage: $selected", passage.contains(selected))
        clickNativeExplanationAction()
        compose.waitUntil(15_000) { selectedPayload.get() != null }
        assertEquals(selected, selectedPayload.get()!!.getString("text"))
        compose.onNodeWithTag("reader_explanation_sheet").assertIsDisplayed()
        assertEquals(false, explanation.value!!.result!!.generatedByAi)
    }
}
