package com.linguareader.app.ai

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.linguareader.app.AppUiState
import com.linguareader.app.data.Book
import com.linguareader.app.data.Chapter
import com.linguareader.app.data.LibraryRepository
import com.linguareader.app.data.WordLookup
import com.linguareader.app.translation.TranslationMatchLevel
import com.linguareader.app.translation.TranslationMemoryRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * AI 整本翻译编排层：批次翻译落检查点、续跑复用、指纹失效重翻、
 * 失败带原因重试一次，以及「译文 → 合成译本 → attachGenerated 对齐」端到端。
 */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(shadows = [com.linguareader.app.translation.ShadowAtomicRename::class])
class AiTranslationRepositoryTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val sourceBookId = "src-ai-test"

    /** 从 prompt 里抽编号段落并「翻译」（原文前加 译N：），保证数字锚点保留。 */
    private class FakeChat : AiTranslationChatClient {
        var calls = 0
        val prompts = mutableListOf<String>()
        val systems = mutableListOf<String>()
        var failNextCall = false
        /** 句级重翻（system 命中 RETRANSLATE_SYSTEM_PROMPT）时返回的译文。 */
        var retranslateReply: String? = null

        override suspend fun translateSegments(system: String, user: String): JSONObject {
            calls++
            prompts += user
            systems += system
            if (failNextCall) {
                failNextCall = false
                throw AiRequestException("网络断了")
            }
            if (system == AiBookTranslator.RETRANSLATE_SYSTEM_PROMPT) {
                return JSONObject().put("translation", retranslateReply.orEmpty())
            }
            val array = JSONArray()
            Regex("\\[(\\d+)] (.+)").findAll(user).forEach { match ->
                array.put(
                    JSONObject()
                        .put("i", match.groupValues[1].toInt())
                        .put("t", "译${match.groupValues[1]}：${match.groupValues[2]}")
                )
            }
            return JSONObject().put("segments", array)
        }
    }

    private fun makeSourceBook(): Book {
        val dir = File(context.filesDir, "books-src/$sourceBookId")
        dir.deleteRecursively()
        dir.mkdirs()
        File(dir, "chapter_000.xhtml").writeText(
            "<html><body><p>Hello world.</p><p>In 1926 he left the town.</p></body></html>"
        )
        File(dir, "chapter_001.xhtml").writeText(
            "<html><body><p>Harry walked to Hogwarts alone.</p></body></html>"
        )
        return Book(
            id = sourceBookId,
            title = "Test Book",
            author = "Author",
            extractedDir = dir.absolutePath,
            coverRelativePath = null,
            chapters = listOf(
                Chapter(title = "One", relativePath = "chapter_000.xhtml"),
                Chapter(title = "Two", relativePath = "chapter_001.xhtml")
            ),
            addedAt = 0L
        )
    }

    private fun repository(chat: AiTranslationChatClient): AiTranslationRepository =
        AiTranslationRepository(
            context,
            AiSettingsStore(context),
            BookGlossaryRepository(context)
        ) { chat }

    /** N 章书，每章一段独立文字（每章 1 批），供断路器测试凑批数。 */
    private fun makeBatchBook(chapterCount: Int): Book {
        val dir = File(context.filesDir, "books-src/$sourceBookId-breaker")
        dir.deleteRecursively()
        dir.mkdirs()
        val chapters = (0 until chapterCount).map { index ->
            val name = "chapter_%03d.xhtml".format(index)
            File(dir, name).writeText(
                "<html><body><p>Paragraph $index of the breaker book.</p></body></html>"
            )
            Chapter(title = "C$index", relativePath = name)
        }
        return Book(
            id = "$sourceBookId-breaker",
            title = "Breaker Book",
            author = "Author",
            extractedDir = dir.absolutePath,
            coverRelativePath = null,
            chapters = chapters,
            addedAt = 0L
        )
    }

    /** 与 FakeChat 同款「翻译」：从 prompt 抽编号段落，原文前加 译N：。 */
    private fun segmentsReply(user: String): JSONObject {
        val array = JSONArray()
        Regex("\\[(\\d+)] (.+)").findAll(user).forEach { match ->
            array.put(
                JSONObject()
                    .put("i", match.groupValues[1].toInt())
                    .put("t", "译${match.groupValues[1]}：${match.groupValues[2]}")
            )
        }
        return JSONObject().put("segments", array)
    }

    /** 记录退避时长而不真的睡，单测才跑得快。 */
    private fun repository(
        chat: AiTranslationChatClient,
        delays: MutableList<Long>
    ): AiTranslationRepository =
        AiTranslationRepository(
            context,
            AiSettingsStore(context),
            BookGlossaryRepository(context),
            retryDelay = { delays += it }
        ) { chat }

    @Test
    fun `translates all batches, writes chapters and checkpoints`() = runBlocking {
        val book = makeSourceBook()
        val chat = FakeChat()
        val repo = repository(chat)
        val percents = mutableListOf<Int>()

        val translation = repo.translateBook(book) { percent -> percents += percent }

        // 两个短章各 1 批。
        assertEquals(2, chat.calls)
        assertEquals(listOf(50, 100), percents)
        assertEquals(AiTranslationRepository.translationId(sourceBookId), translation.id)
        // 译文目录与合成章节就位，每段一个 <p>。
        val dir = File(context.filesDir, "translations/ai-$sourceBookId")
        val chapter0 = File(dir, "chapter_000.xhtml").readText()
        assertTrue("<p>译0：Hello world.</p>" in chapter0)
        assertTrue("<p>译1：In 1926 he left the town.</p>" in chapter0)
        assertEquals(2, translation.chapters.size)
        // 每批一个检查点文件。
        assertTrue(File(context.filesDir, "ai/ai-translations/$sourceBookId/0-0.json").isFile)
        assertTrue(File(context.filesDir, "ai/ai-translations/$sourceBookId/1-0.json").isFile)
    }

    @Test
    fun `rerun reuses checkpoints without any request`() = runBlocking {
        val book = makeSourceBook()
        val chat = FakeChat()
        val repo = repository(chat)
        repo.translateBook(book) { _ -> }
        val callsAfterFirst = chat.calls

        // 同一本书重跑：全部批次命中检查点，零出网。
        repo.translateBook(book) { _ -> }
        assertEquals(callsAfterFirst, chat.calls)
    }

    @Test
    fun `stale checkpoint hash triggers retranslation`() = runBlocking {
        val book = makeSourceBook()
        repository(FakeChat()).translateBook(book) { _ -> }

        // 篡改一个检查点的指纹 → 该批作废重翻，另一批仍命中。
        val stale = File(context.filesDir, "ai/ai-translations/$sourceBookId/0-0.json")
        val json = JSONObject(stale.readText()).put("sourceHash", "outdated")
        stale.writeText(json.toString())
        val second = FakeChat()
        repository(second).translateBook(book) { _ -> }
        assertEquals(1, second.calls)
    }

    @Test
    fun `batch failure retries once with the reason then succeeds`() = runBlocking {
        val book = makeSourceBook()
        val chat = FakeChat()
        chat.failNextCall = true
        val repo = repository(chat)

        repo.translateBook(book) { _ -> }

        assertEquals(3, chat.calls) // 失败 1 次 + 带原因重试 1 次 + 第二批 1 次
        assertTrue("请求失败：网络断了" in chat.prompts[1])
    }

    @Test
    fun `wrong segment count in reply is retried with feedback`() = runBlocking {
        val book = makeSourceBook()
        val chat = object : AiTranslationChatClient {
            var calls = 0
            val prompts = mutableListOf<String>()
            override suspend fun translateSegments(system: String, user: String): JSONObject {
                calls++
                prompts += user
                if (calls == 1) {
                    // 少回一段：缺编号 1。
                    return JSONObject().put(
                        "segments",
                        JSONArray().put(JSONObject().put("i", 0).put("t", "译0：Hello world."))
                    )
                }
                val array = JSONArray()
                Regex("\\[(\\d+)] (.+)").findAll(user).forEach { match ->
                    array.put(
                        JSONObject()
                            .put("i", match.groupValues[1].toInt())
                            .put("t", "译${match.groupValues[1]}：${match.groupValues[2]}")
                    )
                }
                return JSONObject().put("segments", array)
            }
        }
        repository(chat).translateBook(book) { _ -> }
        // 第 1 批坏响应 1 次 + 带原因重试 1 次 + 第二章 1 次。
        assertEquals(3, chat.calls)
        assertTrue("缺少编号" in chat.prompts[1])
    }

    @Test
    fun `a batch that exhausts retries keeps source text instead of aborting the book`() = runBlocking {
        val book = makeSourceBook()
        val delays = mutableListOf<Long>()
        // 前两次调用（第一批的初翻 + 带原因重试）都失败，之后恢复正常。
        val chat = object : AiTranslationChatClient {
            var calls = 0
            override suspend fun translateSegments(system: String, user: String): JSONObject {
                calls++
                if (calls <= 2) throw AiRequestException("AI 接口返回 HTTP 503：busy")
                val array = JSONArray()
                Regex("\\[(\\d+)] (.+)").findAll(user).forEach { match ->
                    array.put(
                        JSONObject()
                            .put("i", match.groupValues[1].toInt())
                            .put("t", "译${match.groupValues[1]}：${match.groupValues[2]}")
                    )
                }
                return JSONObject().put("segments", array)
            }
        }
        val failedParagraphs = mutableListOf<Int>()

        val translation = repository(chat, delays).translateBook(
            book,
            onBatchFailed = { batch, _ -> failedParagraphs += batch.paragraphs.size }
        ) { _ -> }

        // 整本书没有因为一批失败而中止：第二章照常翻完。
        assertEquals(listOf(2), failedParagraphs)
        val first = File(translation.extractedDir, "chapter_000.xhtml").readText()
        val second = File(translation.extractedDir, "chapter_001.xhtml").readText()
        // 失败批保留英文原文占位，段数与英文侧仍严格 1:1，否则整章对照错位。
        assertTrue("Hello world." in first)
        assertTrue("In 1926 he left the town." in first)
        assertEquals(2, Regex("<p>").findAll(first).count())
        assertTrue("译0：Harry walked to Hogwarts alone." in second)
        // 重试前退避过，且 5xx 走的是较长那档。
        assertTrue(delays.isNotEmpty())
        assertTrue(delays.all { it >= 4_000L })
    }

    @Test
    fun `polish mode runs a second pass per batch and records mode in checkpoint`() = runBlocking {
        val book = makeSourceBook()
        val chat = FakeChat()
        val repo = repository(chat)
        repo.translateBook(book, mode = AiTranslationRepository.MODE_POLISH) { _ -> }

        // 每批两遍：初翻 → 精修，且系统提示词按遍切换。
        assertEquals(4, chat.calls)
        assertEquals(AiBookTranslator.TRANSLATION_SYSTEM_PROMPT, chat.systems[0])
        assertEquals(AiBookTranslator.POLISH_SYSTEM_PROMPT, chat.systems[1])
        assertEquals(AiBookTranslator.TRANSLATION_SYSTEM_PROMPT, chat.systems[2])
        assertEquals(AiBookTranslator.POLISH_SYSTEM_PROMPT, chat.systems[3])
        // 精修请求能拿到初稿。
        assertTrue("初稿：" in chat.prompts[1])

        // 检查点带 mode；精译检查点在精译模式下重跑零出网。
        val checkpoint = File(context.filesDir, "ai/ai-translations/$sourceBookId/0-0.json")
        assertEquals("polish", JSONObject(checkpoint.readText()).optString("mode"))
        val second = FakeChat()
        repository(second).translateBook(book, mode = AiTranslationRepository.MODE_POLISH) { _ -> }
        assertEquals(0, second.calls)
    }

    @Test
    fun `style notes persist and round trip`() = runBlocking {
        val repo = repository(FakeChat())
        assertEquals(null, repo.loadStyle(sourceBookId))
        repo.saveStyle(sourceBookId, "对话用『』")
        assertEquals("对话用『』", repo.loadStyle(sourceBookId))
        // 空白说明读回为 null（= 不注入）。
        repo.saveStyle(sourceBookId, "   ")
        assertEquals(null, repo.loadStyle(sourceBookId))
    }

    @Test
    fun `retranslate replaces the sentence pair and lookups return the new text`() = runBlocking {
        val book = makeSourceBook()
        val chat = FakeChat()
        val repo = repository(chat)
        val translation = repo.translateBook(book) { _ -> }
        val memoryRepo = TranslationMemoryRepository(ApplicationProvider.getApplicationContext())
        memoryRepo.attachGenerated(book, translation)
        val hit = memoryRepo.lookup(
            book, 0,
            WordLookup("left", "In 1926 he left the town.", "In 1926 he left the town.", 12, 0f, 0f)
        )!!
        assertEquals(TranslationMatchLevel.SENTENCE, hit.matchLevel)
        assertTrue(hit.pairIndex >= 0)

        chat.retranslateReply = "1926年，他离开了那座小镇。"
        val newZh = repo.retranslateText(
            book, hit.english, hit.englishParagraph, hit.chinese, feedback = "用「那座小镇」"
        )
        assertEquals("1926年，他离开了那座小镇。", newZh)
        // 重翻请求带反馈与段落上下文。
        assertTrue("用「那座小镇」" in chat.prompts.last())
        assertTrue(hit.englishParagraph in chat.prompts.last())

        assertTrue(memoryRepo.replaceSentenceTranslation(book.id, hit.pairIndex, newZh) != null)
        val after = memoryRepo.lookup(
            book, 0,
            WordLookup("left", "In 1926 he left the town.", "In 1926 he left the town.", 12, 0f, 0f)
        )!!
        assertEquals("1926年，他离开了那座小镇。", after.chinese)
        assertEquals(hit.pairIndex, after.pairIndex)
        // 同段其它句对不受影响（仍是初翻产物）。
        val neighbour = memoryRepo.lookup(
            book, 0,
            WordLookup("Hello", "Hello world.", "Hello world.", 0, 0f, 0f)
        )
        assertEquals("译0：Hello world.", neighbour?.chinese)
    }

    @Test
    fun unwritableSentencePairDoesNotReportSuccess() = runBlocking {
        val book = makeSourceBook().copy(translationBookId = Book.AI_TRANSLATION_ID_PREFIX + sourceBookId)
        val chat = FakeChat().apply { retranslateReply = "1926年，他离开了那座小镇。" }
        val repository = repository(chat)
        val memory = TranslationMemoryRepository(ApplicationProvider.getApplicationContext())
        memory.attachGenerated(book, repository.translateBook(book) { })
        val lookup = WordLookup("left", "In 1926 he left the town.", "In 1926 he left the town.", 12, 0f, 0f)
        val hit = requireNotNull(memory.lookup(book, 0, lookup))
        val testScope = this
        val host = object : TranslationHost {
            override val scope = testScope
            override fun snapshot() = AppUiState(aiSettings = AiSettings(enabled = true, apiKey = "fixture"))
            override fun updateState(transform: (AppUiState) -> AppUiState) = error("Unexpected state change")
            override fun refreshLibrary() = error("Unexpected refresh")
        }
        val coordinator = TranslationCoordinator(context, LibraryRepository(context),
            BookContextRepository(context, AiSettingsStore(context)), BookGlossaryRepository(context),
            repository, memory, host)
        suspend fun replace(index: Int): Boolean {
            val result = CompletableDeferred<Boolean>()
            coordinator.retranslateTranslation(book, hit.copy(pairIndex = index), null) { result.complete(it) }
            return withTimeout(5_000) { result.await() }
        }
        val calls = chat.calls
        assertEquals(false, replace(Int.MAX_VALUE))
        assertEquals(hit.chinese, memory.lookup(book, 0, lookup)?.chinese)
        assertEquals(true, replace(hit.pairIndex))
        assertEquals(chat.retranslateReply, memory.lookup(book, 0, lookup)?.chinese)
        assertEquals(calls + 2, chat.calls)
    }

    @Test
    fun `retranslate validation failure throws and keeps archive untouched`() = runBlocking {
        val book = makeSourceBook()
        val chat = FakeChat()
        val repo = repository(chat)
        val translation = repo.translateBook(book) { _ -> }
        val memoryRepo = TranslationMemoryRepository(ApplicationProvider.getApplicationContext())
        memoryRepo.attachGenerated(book, translation)
        val hit = memoryRepo.lookup(
            book, 0,
            WordLookup("left", "In 1926 he left the town.", "In 1926 he left the town.", 12, 0f, 0f)
        )!!

        // 空回复 → 自检失败抛异常。
        chat.retranslateReply = ""
        assertThrows(AiRequestException::class.java) {
            runBlocking {
                repo.retranslateText(book, hit.english, hit.englishParagraph, hit.chinese, feedback = null)
            }
        }
        // 数字锚点丢失同样拒绝。
        chat.retranslateReply = "他离开了小镇。"
        assertThrows(AiRequestException::class.java) {
            runBlocking {
                repo.retranslateText(book, hit.english, hit.englishParagraph, hit.chinese, feedback = null)
            }
        }
        // 档案未被破坏：重查还是旧译文。
        val after = memoryRepo.lookup(
            book, 0,
            WordLookup("left", "In 1926 he left the town.", "In 1926 he left the town.", 12, 0f, 0f)
        )!!
        assertEquals(hit.chinese, after.chinese)
    }

    @Test
    fun `generated translation attaches and aligns end to end`() = runBlocking {
        val book = makeSourceBook()
        val repo = repository(FakeChat())
        val translation = repo.translateBook(book) { _ -> }

        val memoryRepo = TranslationMemoryRepository(ApplicationProvider.getApplicationContext())
        val result = memoryRepo.attachGenerated(book, translation)

        assertTrue(result.memory.pairs.isNotEmpty())
        assertEquals(book.id, result.memory.sourceBookId)
        assertTrue(memoryRepo.hasMemory(book.id))
        // 查询侧能命中句级对照。
        val lookup = memoryRepo.lookup(
            book,
            chapterIndex = 0,
            lookup = WordLookup(
                word = "left",
                sentence = "In 1926 he left the town.",
                paragraph = "In 1926 he left the town.",
                sentenceOffset = 12,
                x = 0f,
                y = 0f
            )
        )
        assertNotNull(lookup)
        assertNotEquals("", result.translationBook.title)
    }

    @Test
    fun `synthetic translation title and author follow the active provider`() = runBlocking {
        val book = makeSourceBook()
        // 默认配置（无服务商列表）回退 DeepSeek。
        val fallback = repository(FakeChat()).translateBook(book) { _ -> }
        assertEquals("DeepSeek", fallback.author)

        // 换生效服务商后重新生成：检查点全部复用（零出网），标题与作者跟着换。
        AiSettingsStore(context).save(
            AiSettings(
                enabled = true,
                apiKey = "key",
                providers = listOf(
                    AiProviderProfile(
                        id = "p1", name = "Kimi",
                        baseUrl = "https://example.com", apiKey = "key", model = "m1"
                    )
                ),
                activeProviderId = "p1"
            )
        )
        val chat = FakeChat()
        val regen = repository(chat).translateBook(book) { _ -> }
        assertEquals(0, chat.calls)
        assertEquals("Kimi", regen.author)
        // 标题以服务商名开头（zh「Kimi AI 译本」/ en「Kimi AI translation」通吃）。
        assertTrue(regen.title.startsWith("Kimi"))
    }

    @Test
    fun `three consecutive failed batches abort the book`() = runBlocking {
        val book = makeBatchBook(4)
        val delays = mutableListOf<Long>()
        val chat = object : AiTranslationChatClient {
            var calls = 0
            override suspend fun translateSegments(system: String, user: String): JSONObject {
                calls++
                throw AiRequestException("AI 接口返回 HTTP 401：invalid api key")
            }
        }
        val failedChapters = mutableListOf<Int>()
        assertThrows(AiTranslationAbortedException::class.java) {
            runBlocking {
                repository(chat, delays).translateBook(
                    book,
                    onBatchFailed = { batch, _ -> failedChapters += batch.chapterIndex }
                ) { _ -> }
            }
        }
        // 每批重试耗尽要 2 次请求；第 3 批失败即中止，第 4 批不再碰。
        assertEquals(6, chat.calls)
        assertEquals(listOf(0, 1, 2), failedChapters)
        // 中止不落译文正文、不 attach：加译本入口保持可用，检查点（这里没有
        // 成功批）之外的状态干净。
        assertTrue(!File(context.filesDir, "translations/ai-${book.id}").exists())
    }

    @Test
    fun `a successful batch resets the consecutive failure counter`() = runBlocking {
        val book = makeBatchBook(4)
        val delays = mutableListOf<Long>()
        // 调用序（失败批 = 初试+带原因重试共 2 次，成功批 = 1 次）：
        // 批 1 败败、批 2 成、批 3 成、批 4 败败 = 6 次。
        // 成功重置计数 → 批 4 的单批失败不触发中止（按累计语义这里会误中止）。
        val chat = object : AiTranslationChatClient {
            var calls = 0
            override suspend fun translateSegments(system: String, user: String): JSONObject {
                calls++
                if (calls <= 2 || calls in 5..6) {
                    throw AiRequestException("AI 接口返回 HTTP 503：busy")
                }
                return segmentsReply(user)
            }
        }
        val failedChapters = mutableListOf<Int>()
        repository(chat, delays).translateBook(
            book,
            onBatchFailed = { batch, _ -> failedChapters += batch.chapterIndex }
        ) { _ -> }
        assertEquals(6, chat.calls)
        assertEquals(listOf(0, 3), failedChapters)
    }

    @Test
    fun `cancel after a paid response still stores the checkpoint`() = runBlocking {
        val book = makeSourceBook()
        val chat = object : AiTranslationChatClient {
            var calls = 0
            /** 测试侧注入的外层 launch Job：fake 直接对它 cancel/ensureActive。 */
            var outerJob: Job? = null
            override suspend fun translateSegments(system: String, user: String): JSONObject {
                calls++
                if (calls == 1) {
                    // 模拟「响应刚到手、调用方已取消」：先取消外层 job 再正常返回译文。
                    outerJob?.cancel()
                } else {
                    // 模拟真实线路：withContext(IO) 在已取消的调用方 job 上立即抛出。
                    outerJob?.ensureActive()
                }
                return segmentsReply(user)
            }
        }
        val job = launch { repository(chat).translateBook(book) { _ -> } }
        chat.outerJob = job
        job.join()
        // 已付费的批次必须落检查点（NonCancellable），否则恢复时重复计费。
        assertTrue(File(context.filesDir, "ai/ai-translations/$sourceBookId/0-0.json").isFile)
        // 取消即时生效：第二批的第一请求即被拦下。
        assertEquals(2, chat.calls)
    }

    @Test
    fun `estimate reports oversized paragraphs and injected glossary count`() = runBlocking {
        // 两章：第一章 = 超长段（15,100 字符，按上限切成 3 个译块）+ 普通段，
        // 第二章 = 普通段（1 批）。
        val dir = File(context.filesDir, "books-src/$sourceBookId-estimate")
        dir.deleteRecursively()
        dir.mkdirs()
        val longText = "x".repeat(AiBookTranslator.OVERSIZED_PARAGRAPH_CHARS + 100)
        File(dir, "chapter_000.xhtml").writeText(
            "<html><body><p>$longText</p><p>Short one.</p></body></html>"
        )
        File(dir, "chapter_001.xhtml").writeText("<html><body><p>Another.</p></body></html>")
        val book = Book(
            id = "$sourceBookId-estimate",
            title = "Estimate Book",
            author = "Author",
            extractedDir = dir.absolutePath,
            coverRelativePath = null,
            chapters = listOf(
                Chapter(title = "0", relativePath = "chapter_000.xhtml"),
                Chapter(title = "1", relativePath = "chapter_001.xhtml")
            ),
            addedAt = 0L
        )

        val estimate = repository(FakeChat()).estimate(book)
        assertEquals(1, estimate.oversizedParagraphs)
        // 超长段不再整段独占一批：15,100 字符 = 6000 + 6000 + 3100 三个译块，
        // 普通段与最后一块合成一批 → 第一章 3 批、全书 4 批。
        assertEquals(4, estimate.batches)
        // 空术语表：规模 0，注入 0。
        assertEquals(0, estimate.glossaryTerms)
        assertEquals(0, estimate.glossaryInjected)
    }
}
