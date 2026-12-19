package com.linguareader.app.reader

import android.content.Intent
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfPhysicalPageDeviceTest {
    @Test fun mapsVisibleContentAcrossInlinePageBoundariesAndNonSpeechElements() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, ComponentActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        val ready = CountDownLatch(1)
        val controller = ReaderController()
        var browser: WebView? = null
        try {
            instrumentation.runOnMainSync {
                browser = WebView(activity).apply {
                    activity.setContentView(this)
                    controller.attach(this)
                    settings.javaScriptEnabled = true
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView, url: String?) { ready.countDown() }
                    }
                    loadDataWithBaseURL(null, """
                        <style>*{margin:0}#lr-scroller{height:80px;overflow:auto}
                        figure,aside,p>span{display:block;height:160px}</style>
                        <div id="lr-scroller">
                          <figure data-pdf-page="0">Cover</figure>
                          <p data-pdf-page="1"><span>Beginning</span><span data-pdf-page="2"><b>Continued</b></span></p>
                          <aside data-pdf-page="2">Footnote</aside>
                          <p data-pdf-page="3"><span>Next page</span></p>
                        </div>
                        <script>window.lrLocusHere=()=>({blockIndex:0,charOffset:0});</script>
                    """.trimIndent(), "text/html", "UTF-8", null)
                }
            }
            assertTrue("WebView load timed out", ready.await(10, TimeUnit.SECONDS))
            listOf(0, 1, 2, 2, 3).forEachIndexed { index, expected ->
                val actual = AtomicReference<Int?>()
                val done = CountDownLatch(1)
                instrumentation.runOnMainSync {
                    checkNotNull(browser).evaluateJavascript("document.getElementById('lr-scroller').scrollTop = ${160 * index}") {
                        controller.readPdfPage { page ->
                            actual.set(page)
                            done.countDown()
                        }
                    }
                }
                assertTrue("Page lookup timed out at $index", done.await(5, TimeUnit.SECONDS))
                assertEquals("Scroll position $index", expected, actual.get())
            }
        } finally {
            instrumentation.runOnMainSync {
                browser?.let { view ->
                    (view.parent as? android.view.ViewGroup)?.removeView(view)
                    view.destroy()
                }
                activity.finish()
            }
        }
    }
}
