package com.linguareader.desktop

import com.linguareader.shared.data.Book
import com.linguareader.shared.data.Chapter
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.util.concurrent.TimeUnit

class DesktopPositionBarrierTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun response(ticket: DesktopPositionBarrier.Ticket, page: Int = 5) = JSONObject()
        .put("requestId", ticket.id).put("documentToken", ticket.documentToken)
        .put("page", page).put("pageCount", 8).put("locusBlock", 9).put("locusOffset", 13)

    @Test fun actualExitScriptReadsTurnedJsPageBeforeKotlinPageChangedCallbackArrives() = runBlocking {
        val book = Book("book", "Test", "Test", "unused", null, listOf(Chapter("First", "1.xhtml")), 1,
            pageIndex = 2, progress = 0.2f)
        val progress = DesktopReaderProgress(book)
        val barrier = DesktopPositionBarrier()
        val ticket = barrier.begin(progress.token)
        // Execute the actual emitted JS in an isolated Node fixture, not a browser/UI substitute.
        // JS already turned to page 5; its ordinary Kotlin pageChanged callback is deliberately absent.
        val setup = """
            global.requestAnimationFrame=(callback)=>callback();
            global.window={__linguaReaderInstalled:true,__lrDesktopPageCount:8,__lrDesktopScrollProgress:null,
              ReaderBridge:{__documentToken:${JSONObject.quote(progress.token)},__restorePending:()=>false},
              lrGetPage:()=>5,lrLocusHere:()=>JSON.stringify({blockIndex:9,charOffset:13}),
              cefQuery:({request})=>console.log(request)};
        """.trimIndent()
        val scriptFile = tmp.newFile("reader-position.js")
        val process = try {
            scriptFile.writeText(setup + "\n" + barrier.script(ticket), Charsets.UTF_8)
            ProcessBuilder("node", scriptFile.absolutePath).redirectErrorStream(true).start()
        } catch (failure: Exception) { scriptFile.delete(); throw failure }
        try {
            assertTrue("Node position fixture did not finish", process.waitFor(5, TimeUnit.SECONDS))
            val output = process.inputStream.bufferedReader().readText().trim()
            assertEquals(output, 0, process.exitValue())
            val message = parseDesktopBridgeMessage(output)!!
            assertEquals("desktopPosition", message.method)
            assertEquals(2, progress.snapshot().page)
            assertTrue(barrier.receive(message.args))
            val actual = barrier.await(ticket)
            val final = progress.accept(actual.getString("documentToken"), actual.getInt("page"), actual.getInt("pageCount"),
                actual.getInt("locusBlock"), actual.getInt("locusOffset"))!!
            assertEquals(5, final.page)
            assertEquals(9, final.locusBlock)
            assertEquals(13, final.locusOffset)
        } finally {
            if (process.isAlive) process.destroyForcibly()
            scriptFile.delete()
        }
    }

    @Test fun staleDocumentReplyFailsInsteadOfSavingAnotherChapter() = runBlocking {
        val barrier = DesktopPositionBarrier()
        val ticket = barrier.begin("current-document")
        assertTrue(barrier.receive(response(ticket).put("documentToken", "old-document")))
        try { barrier.await(ticket); fail("stale reply accepted") }
        catch (expected: IllegalStateException) { assertTrue(expected.message.orEmpty().contains("章节")) }
    }

    @Test fun missingResponseTimesOutAndLateReplyCannotMakeExitSuccessful() = runBlocking {
        val barrier = DesktopPositionBarrier()
        val ticket = barrier.begin("document")
        try { barrier.await(ticket, timeoutMillis = 25); fail("no reply accepted") }
        catch (_: TimeoutCancellationException) { /* UI must keep reader open and show failure. */ }
        assertFalse(barrier.receive(response(ticket)))
    }

    @Test fun shutdownFailsPendingRequestAndInvalidActualPositionIsRejected() = runBlocking {
        val barrier = DesktopPositionBarrier()
        val first = barrier.begin("document")
        barrier.cancelAll()
        try { barrier.await(first); fail("shutdown request accepted") }
        catch (expected: IllegalStateException) { assertTrue(expected.message.orEmpty().contains("关闭")) }
        val invalid = barrier.begin("document")
        barrier.receive(response(invalid).put("page", 8))
        try { barrier.await(invalid); fail("out of range page accepted") }
        catch (expected: IllegalStateException) { assertTrue(expected.message.orEmpty().contains("无效")) }
    }
}
