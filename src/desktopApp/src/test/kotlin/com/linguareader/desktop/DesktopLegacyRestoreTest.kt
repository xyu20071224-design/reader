package com.linguareader.desktop

import com.linguareader.shared.data.Book
import com.linguareader.shared.data.Chapter
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.TimeUnit

class DesktopLegacyRestoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun runResolver(scenario: String): JSONObject {
        val setup = """
            let restorePending=true, page=7, measuredCount=1, changing=false, frame=0;
            const queue=[],calls=[];
            const image={complete:false,addEventListener:()=>{}};
            const scroller={scrollWidth:800,scrollHeight:300,clientWidth:400,clientHeight:300};
            global.requestAnimationFrame=callback=>queue.push(callback);
            global.document={readyState:'complete',fonts:{status:'loading',ready:{then:()=>{}},addEventListener:()=>{}},
              images:[image],getElementById:id=>id==='lr-scroller'?scroller:null};
            global.window={innerWidth:400,innerHeight:300,__linguaReaderInstalled:true,__lrDesktopMetricsReady:false,
              __lrDesktopPageCount:1,__lrDesktopLegacyRestoreSettled:false,
              ReaderBridge:{__documentToken:'legacy-token'},addEventListener:()=>{},
              lrSyncPage:()=>requestAnimationFrame(()=>{window.__lrDesktopPageCount=measuredCount;scroller.scrollWidth=(measuredCount+1)*400;}),
              lrSetPage:value=>{page=value;calls.push(value);}};
            function advance(count){
              for(let i=0;i<count&&queue.length;i++){
                frame++;if(changing)scroller.clientHeight=300+(frame%2);
                const batch=queue.splice(0);batch.forEach(callback=>callback());
              }
            }
        """.trimIndent()
        val source = setup + "\n(function(){\n" + desktopLegacyPageRestoreScript(7, "legacy-token", false) + "\n})();\n" + scenario +
            "\nconsole.log(JSON.stringify({page,pending:restorePending,calls,settled:window.__lrDesktopLegacyRestoreSettled,queued:queue.length}));"
        val scriptFile = tmp.newFile("legacy-${System.nanoTime()}.js")
        val process = try {
            scriptFile.writeText(source, Charsets.UTF_8)
            ProcessBuilder("node", scriptFile.absolutePath).redirectErrorStream(true).start()
        } catch (failure: Exception) { scriptFile.delete(); throw failure }
        try {
            assertTrue("Node legacy fixture timed out", process.waitFor(5, TimeUnit.SECONDS))
            val output = process.inputStream.bufferedReader().readText().trim()
            assertEquals(output, 0, process.exitValue())
            return JSONObject(output)
        } finally { if (process.isAlive) process.destroyForcibly(); scriptFile.delete() }
    }

    @Test fun transientSinglePageDoesNotDestroyOldPositionAndFinalThreePagesClampToLastPage() {
        val value = runResolver("""
            window.ReaderBridge.__startLegacyRestore();advance(8);
            if(page!==7||!restorePending||calls.length)throw Error('early one-page measurement destroyed progress');
            document.fonts.status='loaded';image.complete=true;window.__lrDesktopMetricsReady=true;measuredCount=3;
            window.ReaderBridge.__startLegacyRestore();advance(10);
        """.trimIndent())
        assertEquals(2, value.getInt("page"))
        assertFalse(value.getBoolean("pending"))
        assertTrue(value.getBoolean("settled"))
        assertEquals("[2]", value.getJSONArray("calls").toString())
    }

    @Test fun aTargetStillPresentAfterRealMeasurementIsNeverClampedToEarlyPageZero() {
        val value = runResolver("""
            document.fonts.status='loaded';image.complete=true;window.__lrDesktopMetricsReady=true;measuredCount=10;
            window.ReaderBridge.__startLegacyRestore();advance(10);
        """.trimIndent())
        assertEquals(7, value.getInt("page"))
        assertEquals(0, value.getJSONArray("calls").length())
        assertFalse(value.getBoolean("settled"))
    }

    @Test fun continuouslyChangingLayoutStopsObservingWithoutOverwritingSavedPage() {
        val value = runResolver("""
            document.fonts.status='loaded';image.complete=true;window.__lrDesktopMetricsReady=true;measuredCount=3;changing=true;
            window.ReaderBridge.__startLegacyRestore();advance(180);
        """.trimIndent())
        assertEquals(7, value.getInt("page"))
        assertTrue(value.getBoolean("pending"))
        assertFalse(value.getBoolean("settled"))
        assertEquals(0, value.getJSONArray("calls").length())
        assertEquals(0, value.getInt("queued"))
    }

    @Test fun smallerLegacyPageIsAcceptedOnlyAfterExplicitSettledLayoutProofAndKeepsChapter() {
        val book = Book("legacy", "Test", "Test", "unused", null,
            listOf(Chapter("First", "1.xhtml"), Chapter("Second", "2.xhtml")), 1,
            chapterIndex = 1, pageIndex = 7, progress = 0.7f)
        val progress = DesktopReaderProgress(book)
        assertNull(progress.accept(progress.token, 0, 1, -1, 0, restoring = true))
        assertNull(progress.accept(progress.token, 2, 3, 8, 3, restoring = true))
        val settled = progress.accept(progress.token, 2, 3, 8, 3, restoring = true, legacyLayoutSettled = true)!!
        assertEquals(1, settled.chapter)
        assertEquals(2, settled.page)
        assertEquals(8, settled.locusBlock)
        assertEquals(3, settled.locusOffset)
    }
}
