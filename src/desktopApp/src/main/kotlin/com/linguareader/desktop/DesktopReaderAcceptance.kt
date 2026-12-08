package com.linguareader.desktop

import com.linguareader.shared.data.Book
import com.linguareader.shared.data.LibraryRepository
import com.linguareader.shared.importer.BookImporter
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID

/** Explicit local acceptance only. The normal application never imports or probes automatically. */
internal class DesktopReaderAcceptance(
    val home: File,
    private val fixture: File,
    private val automaticClose: Boolean = false,
    private val selectionRequested: Boolean = automaticClose && java.lang.Boolean.getBoolean("lr.readerAcceptance.selection")
) {
    private var selectionProbe: DesktopExplanationSelectionAcceptance? = null
    private val nonce = UUID.randomUUID().toString()
    private val challenge = UUID.randomUUID().toString()
    private val report = File(home, "reader-acceptance.json")
    private val events = File(home, "reader-acceptance.jsonl")
    private val stages = linkedMapOf("隔离目录与固定夹具" to false, "EPUB导入" to false,
        "JCEF初始化" to false, "章节正文渲染" to false, "JS桥接往返" to false).apply {
            if (selectionRequested) put("真实选区与证据锚点", false)
        }
    private var firstBlocker: String? = null
    private var renderProved = false
    private var bridgeTrips = 0
    private var mode = "等待正常阅读器"
    private var reusedImport = false
    private val runtimeResult = CompletableDeferred<Boolean>()
    private var automaticClosePassed: Boolean? = null
    @Volatile private var completed = false
    @Volatile var passed: Boolean = false
        private set

    @Synchronized fun stage(name: String, evidence: JSONObject = JSONObject()) {
        if (firstBlocker != null || stages[name] == true) return
        check(stages.containsKey(name))
        stages[name] = true
        emit(name, if (name == "EPUB导入" && reusedImport) "历史复用（本轮未导入）" else "通过", evidence)
    }

    @Synchronized fun recordImport(bookId: String, chapterCount: Int, reused: Boolean) {
        reusedImport = reused
        stage("EPUB导入", JSONObject().put("书ID", bookId).put("章节数", chapterCount)
            .put("本轮执行导入", !reused).put("来源", if (reused) "隔离目录中上次导入结果" else "本轮共享EPUB导入器"))
    }

    @Synchronized fun fail(reason: String) {
        if (completed || firstBlocker != null) return
        firstBlocker = reason
        try { emit("首个阻塞点", "失败", JSONObject().put("原因", reason)) }
        finally { runtimeResult.complete(false) }
    }

    suspend fun awaitRuntimeResult(): Boolean = runtimeResult.await()

    @Synchronized fun recordAutomaticClose(result: DesktopAcceptanceCloseResult): Boolean {
        check(automaticClose)
        automaticClosePassed = result.passed && passed && firstBlocker == null
        if (automaticClosePassed != true && firstBlocker == null) {
            firstBlocker = result.blocker ?: "自动关闭前五项运行门禁尚未全部通过"
            passed = false
        }
        emit("自动保存与关闭", if (automaticClosePassed == true) "通过" else "失败",
            JSONObject().put("原因", result.blocker ?: JSONObject.NULL))
        return automaticClosePassed == true
    }

    @Synchronized fun nativeReady(cache: File, profile: File, browserId: Int) {
        if (firstBlocker != null || browserId <= 0) return
        mode = "正常JCEF阅读器"
        stage("JCEF初始化", JSONObject().put("缓存目录", cache.absolutePath)
            .put("浏览器数据目录", profile.absolutePath).put("实际浏览器ID", browserId))
    }

    @Synchronized fun fallback(reason: String) {
        mode = "纯文本降级"
        fail("JCEF初始化：$reason；纯文本降级不计入完整阅读器验收")
    }

    /** The second message can only contain the native response after the JS success callback ran. */
    @Synchronized fun query(method: String, args: JSONObject): String? {
        val selection = selectionProbe
        if (selection != null && method == "readerAcceptanceSelectionFailed" && args.optString("nonce") == selection.nonce) {
            fail("真实选区：${args.optString("reason")}")
            return "已记录选区失败"
        }
        if (selection != null && method == "onExplain" && selection.accepts(args)) {
            if (firstBlocker != null || stages["JS桥接往返"] != true) return "选区验收尚未就绪"
            return try {
                stage("真实选区与证据锚点", selection.verify(args))
                completeRuntime()
                "已核对真实选区"
            } catch (failure: Exception) {
                completed = false
                passed = false
                fail("真实选区：${failure.message}")
                "选区核对失败"
            }
        }
        if (method !in setOf("readerAcceptanceProbe", "readerAcceptanceAck")) return null
        if (firstBlocker != null || args.optString("nonce") != nonce) return "无效验收会话"
        if (method == "readerAcceptanceProbe") {
            val width = args.optDouble("width")
            val height = args.optDouble("height")
            if (stages["JCEF初始化"] != true || !args.optBoolean("installed") ||
                args.optInt("textLength") < 80 || !width.isFinite() || !height.isFinite() ||
                width <= 0 || height <= 0 || !args.optBoolean("visible")) return "正文尚未就绪"
            renderProved = true
            stage("章节正文渲染", args)
            return challenge
        }
        if (renderProved && args.optString("response") == challenge) {
            try {
                bridgeTrips = 1
                stage("JS桥接往返", JSONObject().put("往返次数", bridgeTrips))
                completeRuntime()
            } catch (failure: Exception) {
                passed = false
                if (firstBlocker == null) firstBlocker = "验收证据写入失败：${failure.message}"
                runtimeResult.complete(false)
                throw failure
            }
            if (completed) runtimeResult.complete(passed)
        }
        return "已记录"
    }

    private fun completeRuntime() {
        completed = stages.values.all { it }
        passed = completed && !reusedImport
        emit("阅读器运行门禁", if (passed) "通过" else if (completed) "续读运行就绪（本轮未重复导入）" else "未完成", JSONObject())
        if (completed) runtimeResult.complete(passed)
    }

    fun probeScript(): String = """
        (function(){
          let sent = false;
          function probe(){
            if(sent) return;
            const content=document.getElementById('lingua-reader-content');
            const rect=content && content.getBoundingClientRect();
            const text=(content && content.innerText || '').trim();
            if(!window.__linguaReaderInstalled || document.visibilityState!=='visible' || !rect || rect.width<=0 || rect.height<=0 || text.length<80){
              requestAnimationFrame(probe); return;
            }
            sent=true;
            window.cefQuery({request:'readerAcceptanceProbe|'+JSON.stringify({nonce:${JSONObject.quote(nonce)},
              installed:!!window.__linguaReaderInstalled,textLength:text.length,width:rect.width,height:rect.height,
              visible:document.visibilityState==='visible',url:location.href}),onSuccess:function(response){
              window.cefQuery({request:'readerAcceptanceAck|'+JSON.stringify({nonce:${JSONObject.quote(nonce)},response:response}),onSuccess:function(){
                ${selectionProbe?.probeScript().orEmpty()}
              }});
            }});
          }
          requestAnimationFrame(probe);
        })();
    """.trimIndent()

    private fun emit(stage: String, outcome: String, evidence: JSONObject) {
        val event = JSONObject().put("时间", System.currentTimeMillis()).put("阶段", stage)
            .put("结果", outcome).put("证据", evidence)
        events.appendText(event.toString() + "\n")
        val value = JSONObject().put("会话", nonce).put("数据目录", home.canonicalPath)
            .put("固定夹具", fixture.canonicalPath).put("夹具SHA256", FIXTURE_SHA256)
            .put("模式", mode).put("固定延时退出", false).put("JS桥接往返次数", bridgeTrips)
            .put("事件驱动自动关闭", automaticClose)
            .put("启用真实选区验收", selectionRequested)
            .put("自动关闭通过", automaticClosePassed ?: JSONObject.NULL)
            .put("自动验收通过", automaticClose && automaticClosePassed == true && passed && firstBlocker == null)
            .put("验收类型", if (reusedImport) "冷启动续读复核" else "首次完整运行验收")
            .put("本轮执行导入", !reusedImport && stages["EPUB导入"] == true)
            .put("运行门禁通过", firstBlocker == null && stages.values.all { it } && !reusedImport)
            .put("续读运行就绪", firstBlocker == null && stages.values.all { it } && reusedImport)
            .put("首个阻塞点", firstBlocker ?: JSONObject.NULL)
            .put("门禁", JSONArray().apply { stages.forEach { (key, done) -> put(JSONObject().put("阶段", key).put("结果", if (done && key == "EPUB导入" && reusedImport) "历史复用（本轮未导入）" else if (done) "通过" else "未验证")) } })
            .put("未验证范围", JSONArray(listOf("本次源码构建与回归需独立留证", "macOS", "Linux", "Android实机")))
        val temp = File(home, report.name + ".tmp")
        temp.writeText(value.toString(2))
        try { Files.move(temp.toPath(), report.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE) }
        catch (_: AtomicMoveNotSupportedException) { Files.move(temp.toPath(), report.toPath(), StandardCopyOption.REPLACE_EXISTING) }
        println("READER_ACCEPTANCE " + event.toString())
    }

    companion object {
        const val FIXTURE_SHA256 = "FD5C842ED7FDA0D02D664CA4FC065F88AD36E69A45E9CFA4C6BCEEEE8A7E5BC4"
        @Volatile var active: DesktopReaderAcceptance? = null
            private set

        fun prepareDirectory(source: File, directory: File) {
            require(source.isFile) { "固定EPUB不存在：${source.absolutePath}" }
            val actualHash = MessageDigest.getInstance("SHA-256").digest(source.readBytes()).joinToString("") { "%02X".format(it) }
            require(actualHash == FIXTURE_SHA256) { "固定EPUB SHA-256不符，拒绝验收" }
            val marker = File(directory, ".reader-acceptance-home")
            require(!directory.exists() || directory.list().isNullOrEmpty() ||
                (marker.isFile && marker.readText().trim() == FIXTURE_SHA256)) { "验收必须使用全新隔离目录，拒绝覆盖已有数据" }
            directory.mkdirs()
            marker.writeText(FIXTURE_SHA256)
        }

        fun prepare(source: File, directory: File, library: LibraryRepository, automaticClose: Boolean = false): Pair<DesktopReaderAcceptance, Book> {
            check(File(directory, ".reader-acceptance-home").readText().trim() == FIXTURE_SHA256)
            val session = DesktopReaderAcceptance(directory, source, automaticClose)
            active = session
            session.stage("隔离目录与固定夹具", JSONObject().put("字节数", source.length()).put("SHA256", FIXTURE_SHA256))
            var reused = false
            val book = try {
                runBlocking {
                    library.loadBooks().firstOrNull { it.id == FIXTURE_SHA256.lowercase().take(20) }?.also { reused = true }
                        ?: BookImporter(library.booksDir).import(source, source.name).also { library.registerImportedBook(it) }
                }
            } catch (failure: Exception) {
                session.fail("EPUB导入：${failure.message}")
                throw failure
            } catch (failure: LinkageError) {
                session.fail("EPUB导入运行时依赖缺失：${failure.message}")
                throw failure
            }
            session.recordImport(book.id, book.chapters.size, reused)
            if (session.selectionRequested) session.selectionProbe = DesktopExplanationSelectionAcceptance(book)
            Thread {
                Thread.sleep(120_000)
                if (!session.completed) session.fail("120秒内未完成${session.stages.entries.firstOrNull { !it.value }?.key ?: "运行门禁"}；超时仅记录失败，不会固定延时误报成功")
            }.apply { isDaemon = true; name = "reader-acceptance-watchdog" }.start()
            return session to book
        }
    }
}

internal data class DesktopAcceptanceCloseResult(val passed: Boolean, val blocker: String?)

/** Explicit CLI only: failures (including cancellation) still release native resources, never pass. */
internal suspend fun closeDesktopReaderAcceptance(
    runtimePassed: Boolean,
    flush: (suspend () -> Unit)?,
    dispose: suspend () -> Unit
): DesktopAcceptanceCloseResult {
    var blocker: String? = if (runtimePassed) null else "五项真实运行门禁未全部通过（或本轮未导入）"
    if (flush == null) {
        if (blocker == null) blocker = "真实阅读器退出保存入口尚未就绪"
    } else {
        try { flush() }
        catch (failure: Exception) { if (blocker == null) blocker = "退出前位置确认或保存失败：${failure.message}" }
    }
    try { dispose() }
    catch (failure: Exception) { if (blocker == null) blocker = "JCEF释放失败：${failure.message}" }
    return DesktopAcceptanceCloseResult(runtimePassed && blocker == null, blocker)
}
