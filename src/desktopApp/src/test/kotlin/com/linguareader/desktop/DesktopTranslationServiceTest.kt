package com.linguareader.desktop

import com.linguareader.shared.ai.AiProviderProfile
import com.linguareader.shared.ai.AiSettings
import com.linguareader.shared.ai.AiBookTranslator
import com.linguareader.shared.ai.GlossaryEntry
import com.linguareader.shared.ai.ManualTranslationIo
import com.linguareader.shared.data.LibraryRepository
import com.linguareader.shared.sync.InMemorySecretStore
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopTranslationServiceTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun attachRealignAndDetachKeepBookOnShelf() = runBlocking {
        val context = DesktopAppContext(temporary.newFolder())
        val library = LibraryRepository(context)
        val original = File(temporary.root, "Original.txt").apply { writeText("I bought 2 books today.") }
        val translation = File(temporary.root, "Translation.txt").apply { writeText("我今天买了2本书。") }
        val book = library.registerImportedBook(importDesktopBook(library.booksDir, original))
        val service = DesktopTranslationService(context, library, InMemorySecretStore())

        service.attach(book, translation)
        val restarted = DesktopTranslationService(context, library, InMemorySecretStore())
        assertNotNull(restarted.attachedTitle(book))
        assertEquals("我今天买了2本书。", restarted.lookup(
            book, 0, "I bought 2 books today.", "I bought 2 books today."
        )?.chinese)
        restarted.realign(book)
        restarted.detach(book)
        assertNull(restarted.attachedTitle(book))
        assertEquals(listOf(book.id), library.loadBooks().map { it.id })
    }

    @Test fun manualTaskRoundTripChecksBookAndSourceHashes() = runBlocking {
        val context = DesktopAppContext(temporary.newFolder())
        val library = LibraryRepository(context)
        val source = File(temporary.root, "Original.txt").apply { writeText("I bought 2 books today.") }
        val book = library.registerImportedBook(importDesktopBook(library.booksDir, source))
        val service = DesktopTranslationService(context, library, InMemorySecretStore())
        service.editGlossary(book, null, GlossaryEntry("books", "书"))
        val taskFile = File(temporary.root, "task.json")
        service.exportTask(book, taskFile, "直译")
        val task = JSONObject(taskFile.readText())
        assertEquals("书", task.getJSONArray("glossary").getJSONObject(0).getString("translation"))
        assertEquals("直译", task.getString("styleNotes"))
        val batch = task.getJSONArray("batches").getJSONObject(0)
        val translated = JSONObject()
            .put("chapterIndex", batch.getInt("chapterIndex"))
            .put("batchIndex", batch.getInt("batchIndex"))
            .put("sourceHash", "wrong")
            .put("segments", JSONArray().put(JSONObject()
                .put("i", batch.getJSONArray("paragraphIndices").getInt(0)).put("t", "我今天买了2本书。")))
        val payload = JSONObject()
            .put("kind", ManualTranslationIo.RESULT_KIND)
            .put("bookId", "wrong")
            .put("translations", JSONArray().put(translated))
        val result = File(temporary.root, "result.json").apply { writeText(payload.toString()) }
        assertEquals(0, service.importResults(book, listOf(result)).accepted)
        payload.put("bookId", book.id)
        result.writeText(payload.toString())
        assertEquals(0, service.importResults(book, listOf(result)).accepted)
        translated.put("sourceHash", batch.getString("sourceHash"))
        result.writeText(payload.toString())
        assertEquals(DesktopTranslationService.Coverage(1, 1), service.importResults(book, listOf(result)).coverage)
        service.publishManual(book)
        assertTrue(service.attachedTitle(book) != null)
    }

    @Test fun aiProfilesKeepKeysOutOfPreferences() {
        val context = DesktopAppContext(temporary.newFolder())
        val secrets = InMemorySecretStore()
        val profiles = DesktopAiProfiles(context, secrets)
        assertFalse(profiles.load().enabled)
        val first = AiProviderProfile("first", baseUrl = "https://example.com", model = "first", apiKey = "fake-key")
        val second = first.copy(id = "second", model = "second", apiKey = "other-key")
        profiles.save(AiSettings(enabled = true, providers = listOf(first, second), activeProviderId = second.id))
        assertEquals(second, profiles.load().activeProvider)
        assertEquals("other-key", profiles.load().apiKey)
        val preference = context.prefs("translation_ai").getString("settings").orEmpty()
        assertFalse(preference.contains("fake-key"))
        assertFalse(preference.contains("other-key"))
        assertTrue(profiles.load().remoteReady)
    }

    @Test fun cancelBookTranslationWhileProviderResponseIsPending() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/chat/completions") { exchange ->
            exchange.use {
                exchange.requestBody.readBytes()
                started.complete(Unit)
                release.await(10, TimeUnit.SECONDS)
            }
        }
        server.start()
        try {
            val context = DesktopAppContext(temporary.newFolder())
            val library = LibraryRepository(context)
            val source = File(temporary.root, "Original.txt").apply { writeText("I bought 2 books today.") }
            val book = library.registerImportedBook(importDesktopBook(library.booksDir, source))
            val service = DesktopTranslationService(context, library, InMemorySecretStore())
            service.profiles.save(AiSettings(enabled = true, providers = listOf(
                AiProviderProfile(
                    "fixture", baseUrl = "http://127.0.0.1:${server.address.port}", apiKey = "fixture", model = "fixture"
                )
            )))
            val translation = launch { service.translateBook(book, "") {} }
            withTimeout(5_000) { started.await() }
            withTimeout(2_000) { translation.cancelAndJoin() }
            assertEquals(DesktopTranslationService.Coverage(0, 1), service.coverage(book))
            assertNull(service.attachedTitle(book))
        } finally {
            release.countDown()
            server.stop(0)
        }
    }

    @Test fun wholeBookTranslationAndPolishResumeIndependentlyAfterRejectedBatches() = runBlocking {
        val secondBatchReady = AtomicBoolean(false)
        val secondPolishReady = AtomicBoolean(false)
        val firstRequests = AtomicInteger()
        val secondRequests = AtomicInteger()
        val firstPolishRequests = AtomicInteger()
        val secondPolishRequests = AtomicInteger()
        val polishReceivedDraft = AtomicBoolean(false)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/chat/completions") { exchange ->
            exchange.use {
                val body = JSONObject(exchange.requestBody.bufferedReader().readText())
                val messages = body.getJSONArray("messages")
                val prompt = messages.getJSONObject(1).getString("content")
                val polish = messages.getJSONObject(0).getString("content") == AiBookTranslator.POLISH_SYSTEM_PROMPT
                val second = prompt.contains("本章标题：Chapter 2")
                when {
                    polish && second -> secondPolishRequests.incrementAndGet()
                    polish -> firstPolishRequests.incrementAndGet()
                    second -> secondRequests.incrementAndGet()
                    else -> firstRequests.incrementAndGet()
                }
                if (polish && prompt.contains("初稿：她今天买了3本书。")) polishReceivedDraft.set(true)
                val segments = JSONArray()
                val ready = if (polish) secondPolishReady.get() else secondBatchReady.get()
                if (!second || ready) {
                    val line = if (polish) """(?m)^\[(\d+)] 原文：(.+)$""" else """(?m)^\[(\d+)] (.+)$"""
                    Regex(line).findAll(prompt).forEach { segment ->
                        val source = segment.groupValues[2]
                        val translated = when {
                            source.startsWith("Chapter") -> "第 ${if (second) 2 else 1} 章"
                            polish && second -> "今天她买了3本书。"
                            polish -> "今天我买了2本书。"
                            second -> "她今天买了3本书。"
                            else -> "我今天买了2本书。"
                        }
                        segments.put(JSONObject().put("i", segment.groupValues[1].toInt()).put("t", translated))
                    }
                }
                val content = JSONObject().put("segments", segments).toString()
                val result = JSONObject().put("choices", JSONArray().put(
                    JSONObject().put("message", JSONObject().put("content", content))
                )).toString().toByteArray(Charsets.UTF_8)
                exchange.sendResponseHeaders(200, result.size.toLong())
                exchange.responseBody.write(result)
            }
        }
        server.start()
        try {
            val context = DesktopAppContext(temporary.newFolder())
            val library = LibraryRepository(context)
            val source = File(temporary.root, "Original.txt").apply {
                writeText("Chapter 1\n\nI bought 2 books today.\n\nChapter 2\n\nShe bought 3 books today.")
            }
            val book = library.registerImportedBook(importDesktopBook(library.booksDir, source))
            assertEquals(2, book.chapters.size)
            val secrets = InMemorySecretStore()
            val service = DesktopTranslationService(context, library, secrets)
            service.profiles.save(AiSettings(enabled = true, providers = listOf(
                AiProviderProfile("test", baseUrl = "http://127.0.0.1:${server.address.port}",
                    apiKey = "fixture", model = "fixture")
            )))
            assertFailsWith<IllegalStateException> { service.translateBook(book, "") {} }
            assertEquals(1, firstRequests.get())
            assertEquals(3, secondRequests.get())
            val restarted = DesktopTranslationService(context, library, secrets)
            assertEquals(DesktopTranslationService.Coverage(1, 2), restarted.coverage(book))
            assertNull(restarted.attachedTitle(book))
            assertFailsWith<IllegalStateException> { restarted.publishManual(book) }
            assertEquals(3, secondRequests.get())

            secondBatchReady.set(true)
            val progress = mutableListOf<DesktopTranslationService.Coverage>()
            restarted.translateBook(book, "") { progress += it }
            assertEquals(1, firstRequests.get())
            assertEquals(4, secondRequests.get())
            assertEquals(DesktopTranslationService.Coverage(2, 2), progress.last())
            assertEquals("她今天买了3本书。", restarted.lookup(
                book, 1, "She bought 3 books today.", "She bought 3 books today."
            )?.chinese)

            assertFailsWith<IllegalStateException> {
                restarted.translateBook(book, "", DesktopTranslationService.Mode.POLISH) {}
            }
            assertEquals(1, firstPolishRequests.get())
            assertEquals(3, secondPolishRequests.get())
            assertTrue(polishReceivedDraft.get())
            assertFalse(restarted.attachedTitle(book).orEmpty().contains("精修"))

            secondPolishReady.set(true)
            val polishRestart = DesktopTranslationService(context, library, secrets)
            polishRestart.translateBook(book, "", DesktopTranslationService.Mode.POLISH) {}
            assertEquals(1, firstPolishRequests.get())
            assertEquals(4, secondPolishRequests.get())
            assertEquals(1, firstRequests.get())
            assertEquals(4, secondRequests.get())
            assertEquals("今天她买了3本书。", polishRestart.lookup(
                book, 1, "She bought 3 books today.", "She bought 3 books today."
            )?.chinese)
            polishRestart.publishManual(book)
            assertEquals("她今天买了3本书。", polishRestart.lookup(
                book, 1, "She bought 3 books today.", "She bought 3 books today."
            )?.chinese)
        } finally {
            server.stop(0)
        }
    }
}
