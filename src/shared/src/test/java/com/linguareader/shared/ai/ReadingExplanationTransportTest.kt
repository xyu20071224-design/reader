package com.linguareader.shared.ai

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference

class ReadingExplanationTransportTest {
    @Test
    fun explanationGetsItsOwnBudgetWhileSmallChatAndBookTranslationKeepTheirs() = runBlocking {
        val client = RecordingTranslator()
        client.chatJson("small", "request")
        client.explainReadingPassage("explanation", "request")
        client.translateSegments("translation", "request")
        client.chatJson("small again", "request")
        assertEquals(listOf(
            Parameters(60_000, null, true), Parameters(240_000, 16_384, true),
            Parameters(300_000, 8_192, true), Parameters(60_000, null, true)
        ), client.parameters)
    }

    @Test
    fun engineUsesOptionalLongAnswerCapabilityAndThePackagedUtf8Prompt() = runBlocking {
        var smallCalls = 0
        var explanationCalls = 0
        var capturedSystem = ""
        val client = object : AiChatClient, AiReadingExplanationChatClient {
            override suspend fun chatJson(system: String, user: String): JSONObject {
                smallCalls++
                error("Reading explanation must use the optional long-answer capability")
            }
            override suspend fun explainReadingPassage(system: String, user: String): JSONObject {
                explanationCalls++
                capturedSystem = system
                return JSONObject().put("items", JSONArray()).put("gaps", JSONArray())
            }
        }
        ReadingExplanationEngine(client).generate(ReadingExplanationRequest(
            anchor = ReadingExplanationAnchor("book", 0, originalText = "学而时习之")
        ))
        val resource = checkNotNull(javaClass.getResourceAsStream(
            "/com/linguareader/shared/ai/reading-explanation-system.txt"
        )).bufferedReader(Charsets.UTF_8).use { it.readText() }.trimEnd()
        assertEquals(resource, capturedSystem)
        assertTrue(capturedSystem.contains("missing_gloss"))
        assertFalse(capturedSystem.startsWith("\uFEFF"))
        assertEquals(0, smallCalls)
        assertEquals(1, explanationCalls)
    }

    @Test
    fun allProductProtocolsSendTheExplanationBudgetOnBothJsonParseAttempts() = runBlocking {
        for (protocol in AiProtocol.ALL) {
            val budgets = CopyOnWriteArrayList<Int?>()
            val handlerFailure = AtomicReference<Throwable?>()
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.createContext("/") { exchange ->
                try {
                    val body = JSONObject(exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() })
                    assertEquals("POST", exchange.requestMethod)
                    val budget = when (protocol) {
                        AiProtocol.GEMINI -> body.getJSONObject("generationConfig").getInt("maxOutputTokens")
                        AiProtocol.ANTHROPIC -> body.getInt("max_tokens")
                        else -> if (body.has("max_tokens")) body.getInt("max_tokens") else null
                    }
                    budgets += budget
                    // First small chat succeeds. The first explanation answer cannot parse and retries.
                    val text = if (budgets.size == 2) "this is not JSON" else "{\"status\":\"ok\"}"
                    val response = when (protocol) {
                        AiProtocol.ANTHROPIC -> JSONObject().put("content", JSONArray().put(
                            JSONObject().put("type", "text").put("text", text)
                        ))
                        AiProtocol.GEMINI -> JSONObject().put("candidates", JSONArray().put(JSONObject().put(
                            "content", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", text)))
                        )))
                        else -> JSONObject().put("choices", JSONArray().put(JSONObject().put(
                            "message", JSONObject().put("content", text)
                        )))
                    }
                    val bytes = response.toString().toByteArray(Charsets.UTF_8)
                    exchange.sendResponseHeaders(200, bytes.size.toLong())
                    exchange.responseBody.use { it.write(bytes) }
                } catch (failure: Throwable) {
                    handlerFailure.set(failure)
                    runCatching { exchange.sendResponseHeaders(500, -1) }
                } finally {
                    exchange.close()
                }
            }
            server.start()
            try {
                val client = AiTranslators.forProvider(AiProviderProfile(
                    id = "loopback", baseUrl = "http://127.0.0.1:${server.address.port}",
                    apiKey = "loopback-only", model = "test-model", protocol = protocol
                ))
                assertEquals("ok", client.chatJson("system", "small").getString("status"))
                assertEquals("ok", client.explainReadingPassage("system", "explanation").getString("status"))
                assertEquals(protocol, listOf(if (protocol == AiProtocol.OPENAI_COMPAT) null else 4_096,
                    16_384, 16_384), budgets.toList())
                handlerFailure.get()?.let { throw AssertionError("Loopback handler failed: $protocol", it) }
            } finally {
                server.stop(0)
            }
        }
    }

    private data class Parameters(val readTimeoutMs: Int, val maxTokens: Int?, val jsonMode: Boolean)

    private class RecordingTranslator : JsonChatTranslator("http://unused.invalid", "", "test", "test") {
        override val id = "recording"
        val parameters = mutableListOf<Parameters>()
        override suspend fun chat(system: String, user: String, jsonMode: Boolean, readTimeoutMs: Int, maxTokens: Int?): JSONObject {
            parameters += Parameters(readTimeoutMs, maxTokens, jsonMode)
            return JSONObject()
        }
    }
}
