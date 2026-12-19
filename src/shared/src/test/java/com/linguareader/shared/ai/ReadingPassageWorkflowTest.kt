package com.linguareader.shared.ai

import com.linguareader.shared.data.Book
import com.linguareader.shared.data.Chapter
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.Closeable
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** Real XHTML -> retrieval -> existing HTTP adapter -> quote validation -> on-disk replay. */
class ReadingPassageWorkflowTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun docxBookEvidencePreservesScriptDistinctionsWithoutChangingTheSelection() = runBlocking {
        val raw = fixture("math", "Math", "", listOf("Math" to
            "<p>Formula X<sub>12</sub><sup>3</sup></p><p>Formula X123</p>"),
            "Formula", 0, ReadingExplanationDomain.CLASSICAL)
        val file = File(raw.book.extractedDir, "first.xhtml")
        file.writeText(file.readText().replace("<body>", """<body class="lr-docx-v2">"""))
        val docx = raw.copy(book = raw.book.copy(sourceFormat = "docx"))
        val result = generate(docx, null)
        assertEquals(docx.anchor, result.anchor)
        assertEquals("Formula X₁₂³", result.sources.single { it.id == "book:0:0" }.text)
        assertEquals("Formula X123", result.sources.single { it.id == "book:0:1" }.text)
        assertEquals("Formula X123", generate(raw, null).sources.single { it.id == "book:0:0" }.text)
    }

    @Test fun shijiCrossChapterEvidenceAndVersionedMaterialsSurviveOfflineReplay() = runBlocking {
        val fixture = shiji()
        val material = ReadingExplanationMaterial(
            id = "lecture", name = "读者导入的儒林列传讲义", author = "读者课堂笔记",
            versionOrLocator = "第一版，第3节", text = "此处的功令涉及学官选拔制度；“广厉学官之路”需要联系篇首功令与后文选拔议论理解。"
        )
        fixture.store.saveMaterial(fixture.book.id, material)
        LoopbackChatStub { user ->
            val sources = user.sources()
            val laterOriginal = sources.single { it.getString("id") == "book:1:0" }
            val lecture = sources.single { it.getString("id") == "material:lecture:0" }
            answer(
                item("institution", ReadingExplanationAttribution.ORIGINAL, laterOriginal.getString("id"), "请著功令。"),
                item("lecture", ReadingExplanationAttribution.INTERPRETER, lecture.getString("id"), "此处的功令涉及学官选拔制度")
            )
        }.use { stub ->
            val first = generate(fixture, stub.client())
            assertTrue(first.generatedByAi)
            assertEquals(2, first.items.size)
            assertEquals(16_384, stub.lastRequestBody().getInt("max_tokens"))
            assertEquals("广厉学官之路", first.anchor.originalText)
            assertEquals(0, first.anchor.paragraphIndex)
            assertEquals(12, first.anchor.startOffset)
            assertEquals(18, first.anchor.endOffset)
            val quoted = first.sources.single { it.id == "book:1:0" }
            assertEquals("请著功令。", quoted.text)
            assertEquals("儒林列传·博士弟子议 · 第1段", quoted.location)
            assertEquals("司马迁", quoted.author)
            assertEquals("史记", quoted.title)
            assertEquals("", quoted.version)
            assertTrue(first.items.first().attributedTo.contains("司马迁"))
            assertTrue(first.items.last().attributedTo.contains("第一版，第3节"))
            assertContextIsAuxiliaryOnly(stub.lastUser(), first)

            fixture.store.saveMaterial(fixture.book.id, material.copy(versionOrLocator = "第二版，第4节"))
            val second = generate(fixture, stub.client(), policy = ReadingExplanationPolicy.MATERIALS_FIRST)
            assertTrue(second.items.last().attributedTo.contains("第二版，第4节"))
            assertEquals(2, stub.calls.get())

            // Mutating both live inputs cannot change already generated offline results.
            fixture.store.removeMaterial(fixture.book.id, material.id)
            File(fixture.book.extractedDir, "later.xhtml").writeText("<html><body><p>正文已替换</p></body></html>")
            val replay = ReadingExplanationStore(fixture.storeDirectory).history(fixture.book.id)
            assertEquals(2, replay.size)
            val originalVersion = replay.single { it.result.materialPolicy == ReadingExplanationPolicy.MATERIALS_ONLY }
            assertEquals(first, originalVersion.result)
            assertEquals("第一版，第3节", originalVersion.materials.single().versionOrLocator)
            assertEquals("", originalVersion.materials.single().text)
            assertEquals("请著功令。", originalVersion.result.sources.single { it.id == "book:1:0" }.text)
            assertEquals(first.items.first().detailed, originalVersion.result.items.first().detailed)
            assertEquals(2, stub.calls.get())
            stub.assertHealthy()
        }
    }

    @Test fun secondMeditationUsesDesignatedChineseLectureWithoutLexicalOverlapOrImplicitInference() = runBlocking {
        val fixture = meditation()
        val note = ReadingExplanationMaterial(
            id = "meditation-note", name = "读者导入的第二沉思讲义", author = "读者材料",
            versionOrLocator = "课堂摘记，非作者原文", text = "存在判断的确定性限于此处思考活动；这一步尚未证明身体的存在。"
        )
        fixture.store.saveMaterial(fixture.book.id, note)
        LoopbackChatStub { user ->
            assertFalse(user.getBoolean("allowPhilosophicalInference"))
            val source = user.sources().single { it.getString("id") == "material:meditation-note:0" }
            assertEquals(note.text, source.getString("text"))
            assertTrue(source.getString("location").contains("待核对相关性"))
            answer(
                item("cogito", ReadingExplanationAttribution.ORIGINAL, "selection", "Ego sum, ego existo"),
                item("reader", ReadingExplanationAttribution.INTERPRETER, source.getString("id"), "这一步尚未证明身体的存在"),
                item("unpermitted", ReadingExplanationAttribution.AI_INFERENCE, "selection", "Ego sum, ego existo")
                    .put("uncertainty", "仅推测").put("inferenceStep", "从存在跨出到身体存在")
            )
        }.use { stub ->
            val result = generate(fixture, stub.client())
            assertEquals(listOf("cogito", "reader"), result.items.map { it.id })
            assertTrue(result.gaps.any { it.contains("第 3 条") })
            assertFalse(result.allowPhilosophicalInference)
            assertTrue(result.items.last().attributedTo.contains("读者材料"))
            assertFalse(result.items.last().attributedTo.contains("笛卡尔"))
            assertContextIsAuxiliaryOnly(stub.lastUser(), result)
            assertEquals(result, ReadingExplanationStore(fixture.storeDirectory).history(fixture.book.id).single().result)
            assertEquals(1, stub.calls.get())
            stub.assertHealthy()
        }
    }

    @Test fun importedPrimaryCommentaryAndBackgroundRetainTheirRolesFromLibraryToHistory() = runBlocking {
        val fixture = meditation()
        val commentary = ReadingExplanationMaterial(id = "critic", name = "异议", text = "此处的论证仍留有疑问。", author = "评论者")
        val original = commentary.copy(id = "reply", name = "作者另文答复", author = "答辩作者",
            text = "这里澄清的是前段论证的范围。", sourceKind = ReadingExplanationAttribution.ORIGINAL)
        val background = commentary.copy(id = "glossary", name = "背景资料", text = "这里列出当时的用语。",
            sourceKind = ReadingExplanationAttribution.BACKGROUND)
        val legacy = commentary.toJson().apply { remove("sourceKind") }
        assertEquals(commentary, ReadingExplanationMaterial.fromJson(legacy))
        val materials = listOf(original, commentary, background)
        materials.forEach { fixture.store.saveMaterial(fixture.book.id, it) }
        LoopbackChatStub { user ->
            assertFalse(user.getBoolean("allowPhilosophicalInference"))
            val items = materials.map { material ->
                val id = "material:${material.id}:0"
                assertEquals(material.sourceKind, user.sources().single { it.getString("id") == id }.getString("kind"))
                item(material.id, material.sourceKind, id, material.text)
            }
            answer(*items.toTypedArray())
        }.use { stub ->
            val result = generate(fixture, stub.client())
            assertEquals(materials.map { it.sourceKind }, result.items.map { it.attribution })
            assertTrue(result.items.first().attributedTo.contains("作者另文答复"))
            val record = ReadingExplanationStore(fixture.storeDirectory).history(fixture.book.id).single()
            assertEquals(materials.associate { it.id to it.sourceKind }, record.materials.associate { it.id to it.sourceKind })
            stub.assertHealthy()
        }
    }

    @Test fun forgedQuotesAndBookContextCannotBecomePersistedClaims() = runBlocking {
        val fixture = shiji()
        LoopbackChatStub {
            answer(
                item("invented", ReadingExplanationAttribution.ORIGINAL, "selection", "原文完全没有这句伪造引文"),
                item("context", ReadingExplanationAttribution.ORIGINAL, "contextOnlyNotEvidence", CONTEXT_MARKER),
                item("unknown", ReadingExplanationAttribution.ORIGINAL, "imaginary-edition", "请著功令。")
            )
        }.use { stub ->
            val result = generate(fixture, stub.client())
            assertTrue(result.generatedByAi)
            assertTrue(result.items.isEmpty())
            assertTrue(result.gaps.count { it.contains("未通过") } >= 3)
            assertContextIsAuxiliaryOnly(stub.lastUser(), result)
            val saved = fixture.store.history(fixture.book.id).single().result
            assertTrue(saved.items.isEmpty())
            assertFalse(saved.toJson().toString().contains("原文完全没有这句伪造引文"))
            stub.assertHealthy()
        }
    }

    @Test fun unconfiguredClientOnlyShowsVerbatimOfflineEvidenceAndDoesNotWriteHistory() = runBlocking {
        val fixture = shiji()
        val result = generate(fixture, null)
        assertOfflineWithoutHistory(fixture, result, OFFLINE_REASON)
        assertTrue(result.sources.any { it.id == "book:1:0" && it.text == "请著功令。" })
    }

    @Test fun actualHttpAdapterFailureReturnsRetryableOfflineEvidenceWithoutSaving() = runBlocking {
        val fixture = shiji()
        LoopbackChatStub(status = 503) { JSONObject().put("error", "test gateway unavailable") }.use { stub ->
            val result = generate(fixture, stub.client())
            assertOfflineWithoutHistory(fixture, result, FAILURE_REASON)
            assertEquals(1, stub.calls.get())
            stub.assertHealthy()
        }
    }

    @Test fun simulatedSocketTimeoutReturnsOfflineEvidenceWithoutSavingOrWaitingForRealTimeout() = runBlocking {
        val fixture = shiji()
        var calls = 0
        val timeoutClient = object : AiChatClient {
            override suspend fun chatJson(system: String, user: String): JSONObject {
                calls++
                throw SocketTimeoutException("simulated read timeout")
            }
        }
        val result = generate(fixture, timeoutClient)
        assertOfflineWithoutHistory(fixture, result, FAILURE_REASON)
        assertEquals(1, calls)
    }

    @Test fun deletionWhileActualHttpRequestIsInFlightCannotRecreateBookHistory() = runBlocking {
        val fixture = shiji()
        LoopbackChatStub {
            // Handler runs after token/material capture, before the adapter receives its response.
            ReadingExplanationStore(fixture.storeDirectory).delete(fixture.book.id)
            answer(item("valid", ReadingExplanationAttribution.ORIGINAL, "selection", fixture.anchor.originalText))
        }.use { stub ->
            try {
                generate(fixture, stub.client())
                fail("A deleted book must reject the in-flight generation")
            } catch (_: IllegalStateException) {
                assertTrue(fixture.store.history(fixture.book.id).isEmpty())
                assertFalse(fixture.store.storageRoots().single().listFiles().orEmpty().any { it.isFile })
            }
            assertEquals(1, stub.calls.get())
            stub.assertHealthy()
        }
    }

    @Test fun cancelledWorkflowPropagatesAndNeverSavesOfflineOrAiResults() = runBlocking {
        val fixture = shiji()
        val client = object : AiChatClient {
            override suspend fun chatJson(system: String, user: String): JSONObject = throw CancellationException("dismissed")
        }
        try {
            generate(fixture, client)
            fail("Cancellation must propagate")
        } catch (_: CancellationException) {
            assertTrue(fixture.store.history(fixture.book.id).isEmpty())
        }
    }

    private data class Fixture(
        val book: Book, val anchor: ReadingExplanationAnchor,
        val storeDirectory: File, val store: ReadingExplanationStore, val domain: String
    )

    private fun shiji(): Fixture = fixture(
        "shiji", "史记", "司马迁", listOf(
            "儒林列传·篇首" to "<section><p>太史公曰：余读功令，至于广厉学官之路，未尝不废书而叹也。</p></section>",
            "儒林列传·博士弟子议" to "<blockquote><p>请著功令。</p></blockquote>"
        ), "广厉学官之路", 0, ReadingExplanationDomain.CLASSICAL
    )

    private fun meditation(): Fixture = fixture(
        "meditation", "第一哲学沉思集", "René Descartes", listOf(
            "第二沉思" to "<section><p>Ego sum, ego existo, quoties a me profertur, vel mente concipitur, necessario esse verum.</p></section>"
        ), "Ego sum, ego existo, quoties a me profertur, vel mente concipitur, necessario esse verum.",
        0, ReadingExplanationDomain.PHILOSOPHY
    )

    private fun fixture(
        id: String, title: String, author: String, content: List<Pair<String, String>>,
        selection: String, paragraph: Int, domain: String
    ): Fixture {
        val extracted = temporary.newFolder()
        val chapters = content.mapIndexed { index, (chapterTitle, body) ->
            val name = if (index == 0) "first.xhtml" else "later.xhtml"
            File(extracted, name).writeText("""<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title>Ignored metadata</title></head><body>$body</body></html>""")
            Chapter(chapterTitle, name)
        }
        val book = Book(id, title, author, extracted.absolutePath, null, chapters, 1)
        val directory = temporary.newFolder()
        val paragraphText = Jsoup.parse(content.first().second).body().select("p")[paragraph].text()
        val start = paragraphText.indexOf(selection)
        check(start >= 0) { "Fixture selection must be a verbatim substring of its anchored paragraph" }
        return Fixture(book, ReadingExplanationAnchor(id, 0, paragraph, start, start + selection.length, selection), directory,
            ReadingExplanationStore(directory), domain)
    }

    private suspend fun generate(
        fixture: Fixture, client: AiChatClient?, policy: String = ReadingExplanationPolicy.MATERIALS_ONLY
    ): ReadingExplanationResult = ReadingPassageWorkflow.generate(
        book = fixture.book, anchor = fixture.anchor, question = "这里如何理解？",
        domain = fixture.domain, materialPolicy = policy, allowInference = false,
        previousQuestions = listOf(PREVIOUS_QUESTION_MARKER), bookContext = CONTEXT_MARKER,
        store = fixture.store, client = client, offlineReason = OFFLINE_REASON, failureReason = FAILURE_REASON
    )

    private fun assertOfflineWithoutHistory(fixture: Fixture, result: ReadingExplanationResult, reason: String) {
        assertFalse(result.generatedByAi)
        assertTrue(result.gaps.contains(reason))
        assertTrue(fixture.store.history(fixture.book.id).isEmpty())
        assertTrue(result.items.isNotEmpty())
        result.items.forEach { item ->
            val source = result.sources.single { it.id == item.citations.single().sourceId }
            assertEquals(source.text, item.short)
            assertEquals(source.text, item.medium)
            assertEquals(source.text, item.detailed)
            assertTrue(item.uncertainty.contains("未生成 AI 解释"))
        }
    }

    private fun assertContextIsAuxiliaryOnly(user: JSONObject, result: ReadingExplanationResult) {
        assertEquals(CONTEXT_MARKER, user.getString("contextOnlyNotEvidence"))
        assertEquals(PREVIOUS_QUESTION_MARKER, user.getJSONArray("previousQuestionsOnlyNotEvidence").getString(0))
        val withoutContext = JSONObject(user.toString()).apply {
            remove("contextOnlyNotEvidence")
            remove("previousQuestionsOnlyNotEvidence")
        }
        assertFalse(withoutContext.toString().contains(CONTEXT_MARKER))
        assertFalse(withoutContext.toString().contains(PREVIOUS_QUESTION_MARKER))
        assertFalse(result.toJson().toString().contains(CONTEXT_MARKER))
        assertFalse(result.toJson().toString().contains(PREVIOUS_QUESTION_MARKER))
        assertTrue(result.sources.none { it.id == "contextOnlyNotEvidence" })
    }

    private fun JSONObject.sources(): List<JSONObject> = getJSONArray("evidenceSources").let { array ->
        (0 until array.length()).map { array.getJSONObject(it) }
    }

    private fun item(id: String, attribution: String, sourceId: String, quote: String): JSONObject = JSONObject()
        .put("id", id).put("title", "局部解释").put("attribution", attribution).put("attributedTo", "模型不得决定来源名")
        .put("short", "本句的局部释义。").put("medium", "结合所引文字解释本句，限定于当前选区。")
        .put("detailed", "依据所列原文或读者指定材料展开分析；材料不足之处保留缺口。")
        .put("citations", JSONArray().put(JSONObject().put("sourceId", sourceId).put("quote", quote)))
        .put("scope", "当前选区").put("uncertainty", "").put("crossTextInference", false).put("inferenceStep", "")

    private fun answer(vararg items: JSONObject): JSONObject = JSONObject()
        .put("items", JSONArray(items.toList())).put("gaps", JSONArray())

    /** No public network: the real adapter uses only a randomly allocated IPv4 loopback port. */
    private class LoopbackChatStub(
        private val status: Int = 200,
        private val respond: (JSONObject) -> JSONObject
    ) : Closeable {
        val calls = AtomicInteger()
        private val failure = AtomicReference<Throwable?>()
        private val lastBody = AtomicReference<JSONObject>()
        private val executor = Executors.newCachedThreadPool { task ->
            Thread(task, "reading-workflow-loopback").apply { isDaemon = true }
        }
        private val server = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0).apply {
            this.executor = this@LoopbackChatStub.executor
            createContext("/v1/chat/completions") { exchange ->
                try {
                    calls.incrementAndGet()
                    val body = JSONObject(exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() })
                    lastBody.set(body)
                    val messages = body.getJSONArray("messages")
                    val user = JSONObject(messages.getJSONObject(1).getString("content"))
                    val answer = respond(user)
                    val payload = if (status in 200..299) JSONObject().put("choices", JSONArray().put(
                        JSONObject().put("message", JSONObject().put("role", "assistant").put("content", answer.toString()))
                    )) else answer
                    val bytes = payload.toString().toByteArray(Charsets.UTF_8)
                    exchange.responseHeaders.set("Content-Type", "application/json; charset=utf-8")
                    exchange.sendResponseHeaders(status, bytes.size.toLong())
                    exchange.responseBody.use { it.write(bytes) }
                } catch (error: Throwable) {
                    failure.set(error)
                    runCatching { exchange.sendResponseHeaders(500, -1) }
                } finally {
                    exchange.close()
                }
            }
            start()
        }

        fun client(): AiChatClient = OpenAiCompatTranslator(
            "http://127.0.0.1:${server.address.port}/v1", "loopback-only-test-key", "stub-model", "Local stub"
        )

        fun lastUser(): JSONObject = JSONObject(lastBody.get().getJSONArray("messages").getJSONObject(1).getString("content"))
        fun lastRequestBody(): JSONObject = JSONObject(lastBody.get().toString())
        fun assertHealthy() { failure.get()?.let { throw AssertionError("Loopback handler failed", it) } }

        override fun close() {
            server.stop(0)
            executor.shutdownNow()
        }
    }

    companion object {
        private const val CONTEXT_MARKER = "BOOK_PROFILE_CONTEXT_ONLY_不可作为引文"
        private const val PREVIOUS_QUESTION_MARKER = "PREVIOUS_QUESTION_ONLY_不继承推论许可"
        private const val OFFLINE_REASON = "未配置 AI；可启用后重试。"
        private const val FAILURE_REASON = "本次连接失败；可重新生成。"
    }
}
