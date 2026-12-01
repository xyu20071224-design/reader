package com.linguareader.desktop

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class DesktopReaderAcceptanceAutoExitTest {
    @get:Rule val temporary = TemporaryFolder()

    private fun session(reused: Boolean = false): Pair<DesktopReaderAcceptance, File> {
        val directory = temporary.newFolder()
        val session = DesktopReaderAcceptance(directory, File(directory, "fixed.epub"), automaticClose = true)
        session.stage("隔离目录与固定夹具")
        session.recordImport("book", 3, reused)
        return session to directory
    }

    private fun report(directory: File) = JSONObject(File(directory, "reader-acceptance.json").readText())

    private fun proveDom(session: DesktopReaderAcceptance, directory: File): Pair<String, String?> {
        session.nativeReady(File(directory, "cache"), File(directory, "profile"), 1)
        val nonce = report(directory).getString("会话")
        val challenge = session.query("readerAcceptanceProbe", JSONObject().put("nonce", nonce)
            .put("installed", true).put("textLength", 200).put("width", 500).put("height", 400).put("visible", true))
        return nonce to challenge
    }

    @Test fun automaticCloseWaitsForActualAcknowledgementNotNativeOrDomOrWrongAck() = runBlocking {
        val (session, directory) = session()
        val result = async(start = CoroutineStart.UNDISPATCHED) { session.awaitRuntimeResult() }
        assertFalse(result.isCompleted)
        val (nonce, challenge) = proveDom(session, directory)
        assertFalse(result.isCompleted)
        session.query("readerAcceptanceAck", JSONObject().put("nonce", nonce).put("response", "wrong"))
        assertFalse(result.isCompleted)
        session.query("readerAcceptanceAck", JSONObject().put("nonce", nonce).put("response", challenge))
        assertTrue(result.await())
        assertFalse(report(directory).getBoolean("自动验收通过"))
        val calls = mutableListOf<String>()
        val closed = closeDesktopReaderAcceptance(true, { calls += "flush" }, { calls += "dispose" })
        assertTrue(session.recordAutomaticClose(closed))
        assertEquals(listOf("flush", "dispose"), calls)
        assertTrue(report(directory).getBoolean("自动验收通过"))
        assertFalse(report(directory).getBoolean("固定延时退出"))
    }

    @Test fun fallbackAndWatchdogFailureNeverBecomeAnAutomaticPass() = runBlocking {
        for (fallback in listOf(true, false)) {
            val (session, directory) = session()
            if (fallback) session.fallback("fixture native unavailable") else session.fail("fixture watchdog expired")
            assertFalse(session.awaitRuntimeResult())
            val (nonce, challenge) = proveDom(session, directory)
            session.query("readerAcceptanceAck", JSONObject().put("nonce", nonce).put("response", challenge))
            var disposed = false
            val closed = closeDesktopReaderAcceptance(false, null, { disposed = true })
            assertFalse(session.recordAutomaticClose(closed))
            assertTrue(disposed)
            assertFalse(report(directory).getBoolean("自动验收通过"))
        }
    }

    @Test fun reusedImportCannotBecomeFreshAutomaticAcceptance() = runBlocking {
        val (session, directory) = session(reused = true)
        val (nonce, challenge) = proveDom(session, directory)
        session.query("readerAcceptanceAck", JSONObject().put("nonce", nonce).put("response", challenge))
        assertFalse(session.awaitRuntimeResult())
        val closed = closeDesktopReaderAcceptance(false, {}, {})
        assertFalse(session.recordAutomaticClose(closed))
        assertFalse(report(directory).getBoolean("本轮执行导入"))
        assertFalse(report(directory).getBoolean("自动验收通过"))
    }

    @Test fun saveFailureStillDisposesAndCannotReportAZeroExitResult() = runBlocking {
        val calls = mutableListOf<String>()
        val closed = closeDesktopReaderAcceptance(true,
            { calls += "flush"; throw IOException("disk fixture") }, { calls += "dispose" })
        assertEquals(listOf("flush", "dispose"), calls)
        assertFalse(closed.passed)
        assertTrue(closed.blocker.orEmpty().contains("disk fixture"))
        assertFalse(closeDesktopReaderAcceptance(true, null, {}).passed)
        assertFalse(closeDesktopReaderAcceptance(true, {}, { throw IOException("dispose fixture") }).passed)
    }

    @Test fun cancelledPositionBarrierIsAFailedCliRunButNativeCleanupStillRuns() = runBlocking {
        val cancelled = CompletableDeferred<Unit>().apply { cancel() }
        var disposed = false
        val closed = closeDesktopReaderAcceptance(true, { cancelled.await() }, { disposed = true })
        assertTrue(disposed)
        assertFalse(closed.passed)
        assertNotNull(closed.blocker)
    }

    @Test fun evidenceWriteFailureCannotLeaveAnAlreadySuccessfulRuntimeResult() = runBlocking {
        val (session, directory) = session()
        val (nonce, challenge) = proveDom(session, directory)
        File(directory, "reader-acceptance.json.tmp").mkdir()
        try {
            session.query("readerAcceptanceAck", JSONObject().put("nonce", nonce).put("response", challenge))
            fail("Evidence write failure was hidden")
        } catch (_: IOException) { }
        assertFalse(session.awaitRuntimeResult())
        assertFalse(session.passed)
    }
}
