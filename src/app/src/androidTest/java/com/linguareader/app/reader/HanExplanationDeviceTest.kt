package com.linguareader.app.reader

import android.content.Intent
import android.os.SystemClock
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.test.platform.app.InstrumentationRegistry
import com.linguareader.app.data.PdfChapter
import com.linguareader.app.data.PdfSourcePage
import com.linguareader.shared.data.ReaderPreferences
import com.linguareader.shared.reader.ReaderScripts
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HanExplanationDeviceTest {
    @Test fun pdfAndSentenceAnchors() {
        val text = "学而时习之，不亦说乎？有朋自远方来。"
        val html = PdfChapter("Probe", listOf(PdfSourcePage(0, text, notes = listOf("注释。"))))
            .xhtml("Probe", "Image")
            .replace("</body>", "<p id='longSentence'>前一句。" + "甲".repeat(4100) + "。后一句。</p></body>")
        val inst = InstrumentationRegistry.getInstrumentation()
        val activity = inst.startActivitySync(Intent(inst.targetContext, ComponentActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        lateinit var web: WebView
        val loaded = CountDownLatch(1)
        fun js(script: String): String {
            val answer = AtomicReference<String>()
            val done = CountDownLatch(1)
            inst.runOnMainSync { web.evaluateJavascript(script) { answer.set(it); done.countDown() } }
            assertTrue("WebView timeout", done.await(12, TimeUnit.SECONDS))
            return answer.get()
        }
        try {
            inst.runOnMainSync {
                web = WebView(activity)
                activity.setContentView(web)
                web.settings.javaScriptEnabled = true
                web.settings.blockNetworkLoads = true
                web.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String?) { loaded.countDown() }
                }
                web.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
            }
            assertTrue("Load timeout", loaded.await(12, TimeUnit.SECONDS))
            js("""
                window.ReaderBridge = new Proxy({}, {get: (_, name) => (text, block, start, end) => {
                    if (name === 'onReady') window.ready = true;
                    if (name === 'onExplainPassage') window.result = {text, block, start, end};
                }});
            """)
            val script = ReaderScripts.bootstrap(0, ReaderPreferences(), chromeTopPx = 12, chromeBottomPx = 12)
            js(script)
            val end = SystemClock.uptimeMillis() + 12000
            while (js("!!window.ready") != "true") {
                check(SystemClock.uptimeMillis() < end) { "Reader not ready" }
                SystemClock.sleep(50)
            }
            val raw = js("""
                (function(){
                    function tap(selector,i) {
                        const n=document.querySelector(selector).firstChild,r=document.createRange();
                        r.setStart(n,i);r.setEnd(n,i+1);
                        const b=r.getBoundingClientRect(),x=b.left+b.width*.3,y=b.top+b.height*.5;
                        const caret=document.caretRangeFromPoint(x,y);
                        window.result=null;
                        for (const type of ['pointerdown','pointerup']) {
                            n.parentElement.dispatchEvent(new PointerEvent(type, {
                                clientX:x,clientY:y,isPrimary:true,pointerType:'touch',bubbles:true
                            }));
                        }
                        const v=window.result;
                        return {onTarget:!!caret && caret.startContainer===n,
                            offset:caret && caret.startOffset, block:v && v.block,
                            start:v && v.start, end:v && v.end, length:v && v.text.length,
                            text:v && v.text.slice(0,24)};
                    }
                    return {first:tap('p[data-pdf-page]',0),second:tap('p[data-pdf-page]',7),
                        next:tap('p[data-pdf-page]',12),note:tap('aside[role=doc-footnote]',0),
                        long:tap('#longSentence',4)};
                })()
            """)
            val result = JSONObject(raw)
            for (key in listOf("first","second","next","note","long")) {
                assertTrue("Off target: $key $raw", result.getJSONObject(key).getBoolean("onTarget"))
            }
            for (key in listOf("first","second")) {
                assertEquals(raw, "学而时习之，不亦说乎", result.getJSONObject(key).getString("text"))
            }
            assertEquals(raw, "有朋自远方来", result.getJSONObject("next").getString("text"))
            assertEquals(raw, 4000, result.getJSONObject("long").getInt("length"))
            assertEquals(raw, 4, result.getJSONObject("long").getInt("start"))
            assertEquals(raw, 4004, result.getJSONObject("long").getInt("end"))
            val note = result.getJSONObject("note")
            assertEquals(raw, "注释", note.getString("text"))
            assertEquals(raw, 2, note.getInt("block"))
            assertEquals(raw, 3, result.getJSONObject("long").getInt("block"))
        } finally {
            inst.runOnMainSync {
                activity.setContentView(android.view.View(activity))
                web.destroy()
                activity.finish()
            }
        }
    }
}
