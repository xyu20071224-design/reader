package com.linguareader.desktop

import org.json.JSONObject
import org.json.JSONArray
import com.linguareader.shared.data.ReaderPreferences
import com.linguareader.shared.reader.ReaderScripts
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit

/** Evidence state tests only; these do not run JCEF or prove a GUI was rendered. */
class DesktopReaderAcceptanceTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun session(): Pair<DesktopReaderAcceptance, File> {
        val home = tmp.newFolder()
        val session = DesktopReaderAcceptance(home, File(home, "fixed.epub"))
        session.stage("隔离目录与固定夹具")
        session.stage("EPUB导入")
        return session to home
    }

    private fun report(home: File) = JSONObject(File(home, "reader-acceptance.json").readText())
    private fun probe(home: File) = JSONObject().put("nonce", report(home).getString("会话"))
        .put("installed", true).put("textLength", 200).put("width", 500).put("height", 400).put("visible", true)

    @Test fun nativeReadyAndDomAloneCannotPassWithoutNativeResponseAcknowledgedByJs() {
        val (session, home) = session()
        session.nativeReady(File(home, "cache"), File(home, "profile"), 1)
        val args = probe(home)
        val challenge = session.query("readerAcceptanceProbe", args)
        assertFalse(session.passed)
        assertFalse(report(home).getBoolean("运行门禁通过"))
        session.query("readerAcceptanceAck", JSONObject().put("nonce", args.getString("nonce")).put("response", "wrong"))
        assertFalse(session.passed)
        session.query("readerAcceptanceAck", JSONObject().put("nonce", args.getString("nonce")).put("response", challenge))
        assertTrue(session.passed)
        assertEquals(1, report(home).getInt("JS桥接往返次数"))
        assertFalse(report(home).getBoolean("固定延时退出"))
        assertTrue(report(home).getJSONArray("未验证范围").toString().contains("构建与回归"))
    }

    @Test fun missingOrNonVisibleDomDimensionsNeverProveRendering() {
        val (session, home) = session()
        session.nativeReady(File(home, "cache"), File(home, "profile"), 1)
        val missingWidth = probe(home).apply { remove("width") }
        assertEquals("正文尚未就绪", session.query("readerAcceptanceProbe", missingWidth))
        assertEquals("正文尚未就绪", session.query("readerAcceptanceProbe", probe(home).put("visible", false)))
        assertEquals("正文尚未就绪", session.query("readerAcceptanceProbe", probe(home).put("textLength", 0)))
        assertFalse(session.passed)
        assertEquals(0, report(home).getInt("JS桥接往返次数"))
    }

    @Test fun firstBlockerAndPlaintextFallbackStayFailedEvenIfLateBrowserMessagesArrive() {
        val (session, home) = session()
        session.fallback("内核不可用")
        val first = report(home).getString("首个阻塞点")
        session.nativeReady(File(home, "cache"), File(home, "profile"), 1)
        session.query("readerAcceptanceProbe", probe(home))
        session.fail("later failure")
        assertFalse(session.passed)
        assertEquals(first, report(home).getString("首个阻塞点"))
        assertEquals("纯文本降级", report(home).getString("模式"))
    }

    @Test fun wrongFixtureIsRejectedBeforeCreatingAcceptanceHome() {
        val source = tmp.newFile("wrong.epub").apply { writeText("not the fixed EPUB") }
        val home = File(tmp.root, "must-not-create")
        try { DesktopReaderAcceptance.prepareDirectory(source, home); fail("wrong fixture accepted") }
        catch (expected: IllegalArgumentException) { assertTrue(expected.message.orEmpty().contains("SHA-256")) }
        assertFalse(home.exists())
    }

    @Test fun reusingPriorImportOnlyProvesResumeReadinessNotFreshFullAcceptance() {
        val home = tmp.newFolder()
        val session = DesktopReaderAcceptance(home, File(home, "fixed.epub"))
        session.stage("隔离目录与固定夹具")
        session.recordImport("book", 3, reused = true)
        session.nativeReady(File(home, "cache"), File(home, "profile"), 1)
        val args = probe(home)
        val challenge = session.query("readerAcceptanceProbe", args)
        session.query("readerAcceptanceAck", JSONObject().put("nonce", args.getString("nonce")).put("response", challenge))
        assertFalse(session.passed)
        val value = report(home)
        assertEquals("冷启动续读复核", value.getString("验收类型"))
        assertFalse(value.getBoolean("本轮执行导入"))
        assertFalse(value.getBoolean("运行门禁通过"))
        assertTrue(value.getBoolean("续读运行就绪"))
        session.fail("watchdog must not fail a completed resume check")
        assertTrue(report(home).isNull("首个阻塞点"))
    }

    @Test fun probeUsesTheContentContainerFromActualSharedBootstrap() {
        val bootstrap = ReaderScripts.bootstrap(0, ReaderPreferences())
        val contentId = Regex("""content\.id\s*=\s*'([^']+)'""").find(bootstrap)!!.groupValues[1]
        val (session, home) = session()
        session.nativeReady(File(home, "cache"), File(home, "profile"), 1)
        // Only the actual shared-layout container exists. Do not adapt the DOM to the probe's selector.
        val fixture = """
            const queue=[], requests=[];
            global.requestAnimationFrame=callback=>queue.push(callback);
            global.document={visibilityState:'visible',getElementById:id=>id===${JSONObject.quote(contentId)}?
              {innerText:'Fixture chapter actual readable text. '.repeat(8),getBoundingClientRect:()=>({width:600,height:800})}:null};
            global.location={href:'file:///fixed-chapter.xhtml'};
            global.window={__linguaReaderInstalled:true,cefQuery:message=>requests.push(message.request)};
        """.trimIndent()
        val script = fixture + "\n" + session.probeScript() + "\nfor(let i=0;i<10&&queue.length;i++)queue.shift()();console.log(JSON.stringify(requests));"
        val scriptFile = tmp.newFile("reader-probe.js")
        val process = try {
            scriptFile.writeText(script, Charsets.UTF_8)
            ProcessBuilder("node", scriptFile.absolutePath).redirectErrorStream(true).start()
        } catch (failure: Exception) { scriptFile.delete(); throw failure }
        try {
            assertTrue("Node probe fixture did not finish", process.waitFor(5, TimeUnit.SECONDS))
            val output = process.inputStream.bufferedReader().readText().trim()
            assertEquals(output, 0, process.exitValue())
            val requests = JSONArray(output)
            assertEquals("Probe did not find actual shared content container", 1, requests.length())
            val message = parseDesktopBridgeMessage(requests.getString(0))!!
            assertEquals("readerAcceptanceProbe", message.method)
            assertTrue(message.args.getInt("textLength") >= 80)
            assertNotEquals("正文尚未就绪", session.query(message.method, message.args))
            assertFalse("A DOM fixture does not prove a complete native round trip", session.passed)
        } finally {
            if (process.isAlive) process.destroyForcibly()
            scriptFile.delete()
        }
    }

    @Test fun aJavaHandleWithoutNativeBrowserIdCannotProveJcefInitialization() {
        val (session, home) = session()
        session.nativeReady(File(home, "cache"), File(home, "profile"), 0)
        val value = report(home)
        val gates = value.getJSONArray("门禁")
        val nativeGate = (0 until gates.length()).map { gates.getJSONObject(it) }
            .single { it.getString("阶段") == "JCEF初始化" }
        assertEquals("未验证", nativeGate.getString("结果"))
        assertEquals("等待正常阅读器", value.getString("模式"))
        assertFalse(value.getBoolean("运行门禁通过"))
    }
}
