package com.linguareader.app.reader

import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.linguareader.app.tts.TtsTextExtractor
import com.linguareader.shared.ai.ChapterTextExtractor
import com.linguareader.shared.data.ReaderPreferences
import com.linguareader.shared.importer.DocxImporter
import com.linguareader.shared.reader.ReaderScripts
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DocxLogicDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    @get:Rule val tmp = TemporaryFolder(instrumentation.targetContext.cacheDir)
    private lateinit var browser: WebView

    private fun evaluate(script: String): String {
        val done = CountDownLatch(1)
        val result = AtomicReference<String>()
        instrumentation.runOnMainSync {
            browser.evaluateJavascript(script) { result.set(it); done.countDown() }
        }
        assertTrue("WebView callback timed out for ${script.take(60)}", done.await(30, TimeUnit.SECONDS))
        return result.get()
    }

    private fun fixture(): File {
        fun p(text: String) = "<w:p><w:r><w:t>$text</w:t></w:r></w:p>"
        fun row(left: String, right: String) =
            "<w:tr><w:tc>${p(left)}</w:tc><w:tc>${p(right)}</w:tc></w:tr>"
        val source = tmp.newFile()
        ZipOutputStream(source.outputStream()).use { zip ->
            fun part(path: String, text: String) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
            part("[Content_Types].xml", """<Types><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>""")
            part("word/document.xml", """
                <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
                    xmlns:m="http://schemas.openxmlformats.org/officeDocument/2006/math"><w:body>
                <w:p><w:r><w:sym w:font="Symbol" w:char="F0D8"/><w:t>P(a)</w:t></w:r>
                <m:oMath><m:r><m:t>∀x(S(x)→P(x))</m:t></m:r></m:oMath></w:p>
                <w:tbl>${row("p   q","p 或 q    p → q    p当且仅当q")}
                ${row("T   T","T     T     T")}${row("T   F","T     F     F")}
                ${row("F   T","T     T     F")}${row("F   F","F     T     T")}</w:tbl>
                ${p("ϕ ∧ ψ       ϕ ∧ ψ")}${p("———     和     ———")}${p("ϕ       ψ")}
                </w:body></w:document>
            """.trimIndent())
        }
        return source
    }

    private fun capture(name: String, selector: String) {
        evaluate("""
            (function(){
              const el=document.querySelector('$selector'), s=document.getElementById('lr-scroller');
              if (!el || !s) return false;
              window.done=false;
              window.lrSetPage(Math.floor((el.getBoundingClientRect().left+s.scrollLeft)/innerWidth));
            })()
        """)
        awaitReady()
        val found = evaluate("""
            (function(){
              const el=document.querySelector('$selector');
              const r=el.getBoundingClientRect();
              return r.width>0 && r.left>=0 && r.right<=innerWidth+1 && r.bottom>0 && r.top<innerHeight;
            })()
        """)
        assertEquals(name, "true", found)
        val drawn = CountDownLatch(1)
        instrumentation.runOnMainSync {
            browser.postVisualStateCallback(1L, object : WebView.VisualStateCallback() {
                override fun onComplete(requestId: Long) { drawn.countDown() }
            })
        }
        assertTrue(drawn.await(15, TimeUnit.SECONDS))
        val bitmap = android.graphics.Bitmap.createBitmap(browser.width, browser.height, android.graphics.Bitmap.Config.ARGB_8888)
        instrumentation.runOnMainSync { browser.draw(android.graphics.Canvas(bitmap)) }
        File(instrumentation.targetContext.cacheDir, "logic-$name.png").outputStream().use {
            check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
        }
        bitmap.recycle()
    }

    @Test fun realWebViewKeepsMathTruthColumnsAndProofs() {
        // Optionally supply an external acceptance sample in the isolated test package's cache.
        val full = InstrumentationRegistry.getArguments().getString("logicSample") == "true"
        val source = if (full) File(instrumentation.targetContext.cacheDir, "logic.docx") else fixture()
        val book = DocxImporter(tmp.newFolder()).import(source, "Logic")
        val chapter = book.chapters.first()
        val file = File(book.extractedDir, chapter.relativePath)
        val text = ChapterTextExtractor().extract(book).first().text
        val spoken = TtsTextExtractor().chapter(book, 0).blocks
        for (formula in listOf("¬P(a)", "∀x(S(x)→P(x))")) {
            assertTrue(formula, text.contains(formula))
            assertTrue(formula, spoken.any { formula in it })
        }
        val loaded = CountDownLatch(1)
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                browser = WebView(activity).apply {
                    settings.javaScriptEnabled = true
                    settings.blockNetworkLoads = true
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView, url: String?) { loaded.countDown() }
                    }
                    settings.allowFileAccess = true
                }
                activity.setContentView(browser)
                browser.loadUrl(android.net.Uri.fromFile(file).toString())
            }
            assertTrue("chapter did not load", loaded.await(30, TimeUnit.SECONDS))
            checkLayout(full)
            scenario.onActivity { activity ->
                activity.setContentView(android.view.View(activity))
                browser.destroy()
            }
        }
    }

    private fun awaitReady() {
        val deadline = android.os.SystemClock.uptimeMillis() + 20_000
        while (evaluate("!!window.done") != "true") {
            check(android.os.SystemClock.uptimeMillis() < deadline) {
                evaluate("({loaded:document.readyState,content:!!document.getElementById('lingua-reader-content'),width:innerWidth})")
            }
            android.os.SystemClock.sleep(60)
        }
    }

    private fun checkLayout(full: Boolean) {
        evaluate("window.ReaderBridge=new Proxy({}, {get:(_,name)=>()=>{if(name==='onReady') window.done=true;}});")
        // Match the app's small system insets instead of the legacy toolbar defaults.
        evaluate(ReaderScripts.bootstrap(0, ReaderPreferences(), chromeTopPx = 24, chromeBottomPx = 24))
        awaitReady()
        for (percent in listOf(100, 145)) {
            evaluate("window.done=false")
            evaluate(ReaderScripts.preferenceScript(ReaderPreferences(fontPercent = percent)))
            awaitReady()
            val metrics = JSONObject(evaluate("""
                (function(){
                    const all = s => [...document.querySelectorAll(s)];
                    const tables = all('table.lr-truth');
                    const t = tables.find(t => t.rows[0].cells.length===5);
                    const pair = document.querySelector('.lr-proof .lr-pair');
                    const cols = [...t.rows[0].cells].map(c=>c.getBoundingClientRect());
                    const valid = [...t.rows].every(row=>[...row.cells].every((c,i)=>{
                      const r=c.getBoundingClientRect();
                      return Math.abs(cols[i].left-r.left)<1 && r.width>0 && c.scrollWidth<=c.clientWidth+2;
                    }));
                    const scroller = document.getElementById('lr-scroller');
                    return {pages:Math.ceil(scroller.scrollWidth / innerWidth) - 1,
                      columns:getComputedStyle(document.getElementById('lingua-reader-content')).columnWidth,
                      tables:tables.length,aligned:valid,math:all('.lr-docx-math').length,
                      circles:all('svg ellipse').filter(e=>e.getBoundingClientRect().width>0).length,
                      pair:getComputedStyle(pair).display,tableWidth:t.offsetWidth,viewport:innerWidth,
                      pua:/[\uE000-\uF8FF]/.test(document.body.textContent),
                      proof:pair.lastElementChild.getBoundingClientRect().left>=pair.firstElementChild.getBoundingClientRect().right};
                })()
            """))
            android.util.Log.i("DocxLogic", "font=$percent $metrics")
            assertTrue(metrics.toString(), metrics.getString("columns") != "auto")
            if (full) assertTrue(metrics.toString(), metrics.getInt("pages") > 1)
            assertEquals(if (full) 5 else 1, metrics.getInt("tables"))
            assertEquals(if (full) 11 else 1, metrics.getInt("math"))
            assertEquals(if (full) 2 else 0, metrics.getInt("circles"))
            assertTrue(metrics.toString(), metrics.getBoolean("aligned") && metrics.getBoolean("proof"))
            assertTrue(metrics.toString(), metrics.getInt("tableWidth") <= metrics.getInt("viewport") - 55)
            assertEquals("grid", metrics.getString("pair"))
            assertTrue(!metrics.getBoolean("pua"))
            if (full && percent == 100) {
                capture("truth", "table.lr-truth th:nth-child(5)")
                capture("proof", ".lr-proof .lr-pair")
                capture("math", ".lr-docx-math")
                capture("sets", "svg.lr-docx-shapes")
            }
        }
    }
}
