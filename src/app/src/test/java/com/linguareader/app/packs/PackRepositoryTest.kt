package com.linguareader.app.packs

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.linguareader.app.data.DictionaryRepository
import com.linguareader.app.data.WordLookup
import com.linguareader.shared.importer.ImportSupport
import com.linguareader.shared.packs.PackFormatException
import com.linguareader.shared.packs.PackHasher
import com.linguareader.shared.packs.PackManifest
import com.linguareader.shared.packs.PackType
import com.linguareader.shared.tts.TtsCacheKey
import com.linguareader.shared.tts.TtsPipelineContract
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.assertFailsWith

/**
 * M1 验收：安装 / 启用 / 卸载 / 校验的磁盘行为，以及**换源后查词真的换了词典**。
 *
 * 最后一条是本里程碑最容易「看起来对」的坑：`DictionaryRepository` 的 `database`
 * 句柄与 `:shared` 的 256 项词条 LRU 都缓存着旧库的内容，不 invalidate 就会拿旧词典
 * 回答新词典的查询 —— 这里用两个词条译文不同的包把它钉死。
 */
@RunWith(RobolectricTestRunner::class)
class PackRepositoryTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun tempDir(prefix: String): File =
        File.createTempFile(prefix, "").let { it.delete(); it.mkdirs(); it }

    private fun dictionarySqlite(file: File, word: String, translation: String) {
        file.parentFile?.mkdirs()
        val db = SQLiteDatabase.openOrCreateDatabase(file, null)
        db.execSQL(
            "CREATE TABLE entries (word TEXT PRIMARY KEY COLLATE NOCASE, phonetic TEXT NOT NULL DEFAULT '', " +
                "translation TEXT NOT NULL DEFAULT '', definition TEXT NOT NULL DEFAULT '')"
        )
        db.execSQL(
            "CREATE TABLE forms (form TEXT NOT NULL COLLATE NOCASE, lemma TEXT NOT NULL COLLATE NOCASE, " +
                "PRIMARY KEY (form, lemma))"
        )
        db.execSQL("INSERT INTO entries (word, translation) VALUES (?, ?)", arrayOf(word, translation))
        db.close()
    }

    private fun sha256(file: File) = ImportSupport.sha256(file)

    /** 造一个合法的词典包 zip（真 sqlite + manifest 清单对账）。 */
    private fun dictionaryPack(
        packId: String,
        version: String = "1.0.0",
        word: String = "hello",
        translation: String = "int. 你好",
        minAppVersion: Int = 0,
        schemaVersion: Int = 1,
        brokenHash: Boolean = false
    ): File {
        val staging = tempDir("stage-")
        val sqlite = File(staging, "dictionary.sqlite")
        dictionarySqlite(sqlite, word, translation)
        val sha = if (brokenHash) "0".repeat(64) else sha256(sqlite)
        val manifest = JSONObject()
            .put("packId", packId)
            .put("type", "dictionary")
            .put("version", version)
            .put("nameZh", "词典包 $packId")
            .put("schemaVersion", schemaVersion)
            .put("minAppVersion", minAppVersion)
            .put(
                "files",
                JSONArray().put(
                    JSONObject().put("path", "dictionary.sqlite").put("sha256", sha)
                        .put("bytes", sqlite.length())
                )
            )
            .put(
                "dictionary",
                JSONObject().put("entryFile", "dictionary.sqlite").put("wordCount", 1)
                    .put("source", "test").put("license", "MIT")
            )
        val zip = File(staging, "$packId.lrpack")
        ZipOutputStream(zip.outputStream()).use { out ->
            out.putNextEntry(ZipEntry(PackManifest.FILE_NAME))
            out.write(manifest.toString().toByteArray())
            out.closeEntry()
            out.putNextEntry(ZipEntry("dictionary.sqlite"))
            out.write(sqlite.readBytes())
            out.closeEntry()
        }
        return zip
    }

    private fun install(repo: PackRepository, zip: File) =
        runBlocking { repo.install(Uri.fromFile(zip)) }

    @Test
    fun `first dictionary pack is installed without replacing bundled default`() {
        val repo = PackRepository(context, appVersionCode = 15)
        val installed = install(repo, dictionaryPack("ecdict-zh"))

        assertEquals("ecdict-zh", installed.packId)
        assertEquals(PackType.DICTIONARY, installed.type)
        val registry = repo.registry()
        assertNull(registry.activeDictionary)
        assertNull(repo.dictionarySource())
        assertEquals("dictionary.sqlite", installed.dictionaryFile(repo.packsRoot)?.name)
        // 落位目录按 type/packId/version 组织
        assertEquals("dictionary/ecdict-zh/1.0.0", installed.dir)
        assertTrue(File(repo.packsRoot, installed.dir).isDirectory)
        // 临时区已清空（不留半装残骸）
        assertEquals(0, File(repo.packsRoot, PackRepository.TEMP_DIR).listFiles().orEmpty().size)
    }

    @Test
    fun `second dictionary pack does not steal activation`() {
        val repo = PackRepository(context, appVersionCode = 15)
        install(repo, dictionaryPack("first"))
        runBlocking { repo.setActiveDictionary("first") }
        install(repo, dictionaryPack("second", word = "world", translation = "n. 世界"))

        assertEquals("first", repo.registry().activeDictionary)
        assertEquals(2, repo.registry().packs.size)

        runBlocking { repo.setActiveDictionary("second") }
        assertEquals("second", repo.registry().activeDictionary)
        assertTrue(repo.dictionarySource()!!.path.contains("second"))

        runBlocking { repo.setActiveDictionary(null) }
        assertNull(repo.dictionarySource())
        install(repo, dictionaryPack("third"))
        assertNull("Installing after restoring ECDICT must preserve that explicit default", repo.registry().activeDictionary)
    }

    @Test
    fun `switching pack actually changes lookups`() = runBlocking {
        val repo = PackRepository(context, appVersionCode = 15)
        install(repo, dictionaryPack("a", word = "hello", translation = "int. 你好"))
        repo.setActiveDictionary("a")
        val dictionary = DictionaryRepository(context) { repo.dictionarySource() }
        val lookup = WordLookup(
            word = "hello", sentence = "hello", paragraph = "hello",
            sentenceOffset = 0, x = 0f, y = 0f
        )

        assertEquals("int. 你好", dictionary.lookup(lookup).entry?.senses?.first()?.text)

        install(repo, dictionaryPack("b", word = "hello", translation = "int. 喂"))
        repo.setActiveDictionary("b")
        // 不 invalidate 的话这里会命中旧库的 LRU，返回「你好」—— 正是要防的回归
        dictionary.invalidate()
        assertEquals("int. 喂", dictionary.lookup(lookup).entry?.senses?.first()?.text)

        repo.setActiveDictionary(null)
        dictionary.invalidate()
        assertNull(repo.dictionarySource())
    }

    @Test
    fun `corrupt registry falls back to empty but reports the reason`() {
        val repo = PackRepository(context, appVersionCode = 15)
        install(repo, dictionaryPack("ecdict-zh"))
        val registryFile = File(repo.packsRoot, PackRepository.REGISTRY_NAME)
        assertTrue(registryFile.isFile)

        // 模拟写坏：登记表存在但内容不是合法 JSON（截断/半写）
        registryFile.writeText("{\"version\":1,\"packs\":[{\"packId\"")

        val loaded = repo.reloadWithError()
        // 查词不能因此哑掉：仍按空表降级
        assertTrue(loaded.registry.packs.isEmpty())
        assertNull(loaded.registry.activeDictionary)
        // 但失败必须能被界面看见（第四轮审查 7-1：不能再静默）
        assertNotNull("登记表损坏时 error 必须非空", loaded.error)
        // 旧 API 行为不变：仍是空表回退
        assertTrue(repo.registry().packs.isEmpty())
    }

    @Test
    fun `zero byte registry is reported as damaged`() {
        val repo = PackRepository(context, appVersionCode = 15)
        install(repo, dictionaryPack("ecdict-zh"))
        File(repo.packsRoot, PackRepository.REGISTRY_NAME).writeText("")

        val loaded = repo.reloadWithError()
        assertTrue(loaded.registry.packs.isEmpty())
        assertNotNull("0 字节登记表必须报损坏，而不是静默空表", loaded.error)
    }

    @Test
    fun `missing active dictionary file is detected`() {
        val repo = PackRepository(context, appVersionCode = 15)
        val installed = install(repo, dictionaryPack("ecdict-zh"))
        runBlocking { repo.setActiveDictionary("ecdict-zh") }
        assertFalse("包完整时不应报警", repo.activeDictionaryFileMissing())

        val dictionaryFile = File(repo.packsRoot, installed.dir).walkTopDown()
            .first { it.isFile && it.name == "dictionary.sqlite" }
        assertTrue(dictionaryFile.delete())

        // registry 仍写着 active，但磁盘已缺 → 界面必须能据此降级展示（第四轮审查 7-2）
        assertTrue("活动词典包文件缺失必须被检出", repo.activeDictionaryFileMissing())
        assertNull("查词仍静默回内置（离线优先，不弄哑查词）", repo.dictionarySource())
    }

    @Test
    fun `healthy registry reports no error`() {
        val repo = PackRepository(context, appVersionCode = 15)
        val installed = install(repo, dictionaryPack("healthy-probe"))

        val loaded = repo.reloadWithError()
        assertNull(loaded.error)
        // 不断言总数：registry 落在共享的 context.filesDir 上，其它用例可能已留下登记项
        assertTrue(loaded.registry.packs.any { it.packId == "healthy-probe" })
        assertFalse(repo.activeDictionaryFileMissing())
    }

    /**
     * 第四轮审查 7-12：同 packId 装更低版本应先拒并给出原因（原来直接覆盖 = 静默降级）；
     * 升级与同版本重装仍放行。
     */
    @Test
    fun `installing a lower version is rejected with a reason`() {
        val repo = PackRepository(context, appVersionCode = 15)
        install(repo, dictionaryPack("versioned", version = "1.10.0"))

        // 降级（数字比较：1.9.0 < 1.10.0；字符串比较会误判成升级）→ 拒绝
        val error = assertFailsWith<IllegalArgumentException> {
            install(repo, dictionaryPack("versioned", version = "1.9.0"))
        }
        assertTrue(
            "拒绝原因应说明所选版本：${error.message}",
            error.message.orEmpty().contains("1.9.0")
        )
        assertEquals("被拒后登记表不得改变", "1.10.0", repo.registry().byId("versioned")?.version)
        // 升级 → 放行
        install(repo, dictionaryPack("versioned", version = "2.0.0"))
        assertEquals("2.0.0", repo.registry().byId("versioned")?.version)
    }

    @Test
    fun `reinstalling the same version is still allowed`() {
        val repo = PackRepository(context, appVersionCode = 15)
        install(repo, dictionaryPack("same", version = "1.0.0"))
        install(repo, dictionaryPack("same", version = "1.0.0"))
        assertEquals("1.0.0", repo.registry().byId("same")?.version)
    }

    @Test
    fun `upgrading a pack leaves registry pointing at the installed directory`() {
        val repo = PackRepository(context, appVersionCode = 15)
        install(repo, dictionaryPack("upgradable", version = "1.0.0"))
        runBlocking { repo.setActiveDictionary("upgradable") }
        install(repo, dictionaryPack("upgradable", version = "2.0.0"))

        val entries = repo.registry().packs.filter { it.packId == "upgradable" }
        assertEquals("同 packId 只应登记一条", 1, entries.size)
        assertEquals("2.0.0", entries.first().version)
        val dir = entries.first().root(repo.packsRoot)
        assertTrue("登记表指向的目录必须真的存在（审查 7-3）", dir.isDirectory)
        assertFalse("旧版本目录应被清理", File(repo.packsRoot, "dictionary/upgradable/1.0.0").exists())
        assertNotNull(repo.dictionarySource())
    }

    @Test
    fun `non zip source is rejected as pack format error`() {
        val repo = PackRepository(context, appVersionCode = 15)
        val bogus = File.createTempFile("not-a-pack-", ".lrpack").apply { writeText("这不是一个 zip 文件") }

        val error = assertFailsWith<PackFormatException> { install(repo, bogus) }
        assertTrue(
            "必须是 PackFormatException（复用本地化文案），不能漏出英文 ZipException",
            error.message.orEmpty().isNotBlank()
        )
    }

    @Test
    fun `oversized manifest is rejected before being parsed`() {
        val repo = PackRepository(context, appVersionCode = 15)
        val staging = tempDir("big-manifest-")
        val zip = File(staging, "huge.lrpack")
        // 1 MB 上限（PackRepository.MAX_MANIFEST_BYTES）：塞一个超大条目，内容不必是合法 JSON
        val payload = ByteArray((PackRepository.MAX_MANIFEST_BYTES + 1024).toInt()) { 'a'.code.toByte() }
        ZipOutputStream(zip.outputStream()).use { out ->
            out.putNextEntry(ZipEntry(PackManifest.FILE_NAME))
            out.write(payload)
            out.closeEntry()
        }

        val error = assertFailsWith<PackFormatException> { install(repo, zip) }
        assertTrue(
            "应报 manifest 过大，实际：${error.message}",
            error.message.orEmpty().contains("过大")
        )
    }

    @Test
    fun `uninstall removes directory and clears activation`() {
        val repo = PackRepository(context, appVersionCode = 15)
        val installed = install(repo, dictionaryPack("gone"))
        runBlocking { repo.setActiveDictionary("gone") }
        val dir = File(repo.packsRoot, installed.dir)
        assertTrue(dir.isDirectory)

        runBlocking { repo.uninstall("gone") }

        assertFalse(dir.exists())
        assertNull(repo.registry().activeDictionary)
        assertTrue(repo.registry().packs.isEmpty())
        assertNull(repo.dictionarySource())
    }

    @Test
    fun `hash mismatch is rejected and nothing is left behind`() {
        val repo = PackRepository(context, appVersionCode = 15)
        val error = runCatching { install(repo, dictionaryPack("bad", brokenHash = true)) }.exceptionOrNull()

        assertTrue("应报格式/校验错误：$error", error is PackFormatException)
        assertTrue(error?.message.orEmpty(), error!!.message.orEmpty().contains("校验失败"))
        assertTrue(repo.registry().packs.isEmpty())
        assertFalse(File(repo.packsRoot, "dictionary/bad/1.0.0").exists())
        assertEquals(0, File(repo.packsRoot, PackRepository.TEMP_DIR).listFiles().orEmpty().size)
    }

    @Test
    fun rejectedUpgradeKeepsDictionaryAfterRestart() = runBlocking {
        val repo = PackRepository(context, appVersionCode = 15)
        install(repo, dictionaryPack("offline-fallback", version = "1.0.0", translation = "离线旧版本"))
        repo.setActiveDictionary("offline-fallback")
        val originalFile = repo.dictionarySource()!!
        val originalDigest = sha256(originalFile)
        val registryFile = File(repo.packsRoot, PackRepository.REGISTRY_NAME)
        val originalRegistry = registryFile.readText()

        assertFailsWith<PackFormatException> {
            install(repo, dictionaryPack("offline-fallback", version = "2.0.0", brokenHash = true))
        }

        // 重新创建仓库，验证磁盘上的真实回退，而不是继续命中旧实例内存缓存。
        val reopened = PackRepository(context, appVersionCode = 15)
        assertEquals(originalRegistry, registryFile.readText())
        assertEquals("1.0.0", reopened.registry().byId("offline-fallback")?.version)
        assertEquals(originalFile.canonicalPath, reopened.dictionarySource()?.canonicalPath)
        assertEquals(originalDigest, sha256(reopened.dictionarySource()!!))
        assertTrue(reopened.verify("offline-fallback").ok)
        assertFalse(File(repo.packsRoot, "dictionary/offline-fallback/2.0.0").exists())
        assertEquals(0, File(repo.packsRoot, PackRepository.TEMP_DIR).listFiles().orEmpty().size)

        val dictionary = DictionaryRepository(context) { reopened.dictionarySource() }
        val lookup = WordLookup("hello", "hello", "hello", 0, 0f, 0f)
        assertEquals("离线旧版本", dictionary.lookup(lookup).entry?.senses?.first()?.text)
    }

    @Test
    fun `min app version gate blocks install`() {
        val repo = PackRepository(context, appVersionCode = 15)
        val error = runCatching { install(repo, dictionaryPack("future", minAppVersion = 16)) }.exceptionOrNull()
        assertTrue(error?.message.orEmpty(), error!!.message.orEmpty().contains("更高版本"))
    }

    @Test
    fun `schema version gate blocks install`() {
        val repo = PackRepository(context, appVersionCode = 15)
        val error = runCatching { install(repo, dictionaryPack("v99", schemaVersion = 99)) }.exceptionOrNull()
        assertTrue(error?.message.orEmpty(), error!!.message.orEmpty().contains("格式版本"))
    }

    @Test
    fun `non dictionary payload in dictionary slot is rejected`() {
        val repo = PackRepository(context, appVersionCode = 15)
        // 把 sqlite 换成普通文本：哈希对得上、manifest 也自洽，但表结构不存在
        val staging = tempDir("fake-")
        val payload = File(staging, "dictionary.sqlite").apply { writeText("not a database") }
        val manifest = JSONObject()
            .put("packId", "fake")
            .put("type", "dictionary")
            .put("version", "1.0.0")
            .put("nameZh", "假的")
            .put("schemaVersion", 1)
            .put("files", JSONArray().put(
                JSONObject().put("path", "dictionary.sqlite").put("sha256", sha256(payload))
                    .put("bytes", payload.length())
            ))
            .put("dictionary", JSONObject().put("entryFile", "dictionary.sqlite"))
        val zip = File(staging, "fake.lrpack")
        ZipOutputStream(zip.outputStream()).use { out ->
            out.putNextEntry(ZipEntry(PackManifest.FILE_NAME))
            out.write(manifest.toString().toByteArray())
            out.closeEntry()
            out.putNextEntry(ZipEntry("dictionary.sqlite"))
            out.write(payload.readBytes())
            out.closeEntry()
        }

        val error = runCatching { install(repo, zip) }.exceptionOrNull()
        assertTrue("应被表结构探针拦下：$error", error is PackFormatException)
        assertTrue(error!!.message.orEmpty(), error.message.orEmpty().contains("词典包"))
    }

    @Test
    fun `verify detects tampering`() {
        val repo = PackRepository(context, appVersionCode = 15)
        val installed = install(repo, dictionaryPack("tamper"))
        assertTrue(repo.verify("tamper").ok)

        File(File(repo.packsRoot, installed.dir), "dictionary.sqlite").appendBytes(byteArrayOf(0))
        val result = repo.verify("tamper")
        assertFalse(result.ok)
        assertTrue(
            (result as com.linguareader.shared.packs.PackValidationResult.Rejected).reason.contains("大小不符")
        )
    }


    /** 造一个合法的音频包 zip：audio/<章>/<音色目录>/s<句>-<段>.mp3。 */
    private fun audioPack(
        packId: String = "audio-1",
        bookId: String = "book-1",
        engineTag: String = "engine",
        voice: String = "default",
        pipelineVersion: Int = TtsPipelineContract.VERSION,
        brokenTree: Boolean = false
    ): File {
        val staging = tempDir("audio-stage-")
        val segment = TtsCacheKey.segmentDir(engineTag, voice, pipelineVersion)
        val contents = linkedMapOf(
            "audio/0/$segment/s0-0.mp3" to "one",
            "audio/0/$segment/s0-1.mp3" to "two",
            "audio/1/$segment/s1-0.mp3" to "three"
        )
        contents.forEach { (path, text) ->
            File(staging, path).apply { parentFile?.mkdirs(); writeText(text) }
        }
        val digests = contents.keys.associateWith { sha256(File(staging, it)) }
        fun tree(prefix: String) = PackHasher.treeSha256(prefix, digests)
        val manifest = JSONObject()
            .put("packId", packId)
            .put("type", "audio")
            .put("version", "1.0.0")
            .put("nameZh", "音频包 $packId")
            .put("schemaVersion", 1)
            .put("minAppVersion", 0)
            .put(
                "files",
                JSONArray().apply {
                    digests.entries.sortedBy { it.key }.forEach { (path, sha) ->
                        put(
                            JSONObject().put("path", path).put("sha256", sha)
                                .put("bytes", File(staging, path).length())
                        )
                    }
                }
            )
            .put(
                "audio",
                JSONObject()
                    .put("bookId", bookId)
                    .put("engineTag", engineTag)
                    .put("voice", voice)
                    .put("pipelineVersion", pipelineVersion)
                    .put(
                        "chapters",
                        JSONArray()
                            .put(
                                JSONObject().put("index", 0).put("files", 2)
                                    .put("treeSha256", if (brokenTree) "0".repeat(64) else tree("audio/0"))
                            )
                            .put(
                                JSONObject().put("index", 1).put("files", 1)
                                    .put("treeSha256", tree("audio/1"))
                            )
                    )
            )
        val zip = File(staging, "$packId.lrpack")
        ZipOutputStream(zip.outputStream()).use { out ->
            out.putNextEntry(ZipEntry(PackManifest.FILE_NAME))
            out.write(manifest.toString().toByteArray())
            out.closeEntry()
            contents.keys.sorted().forEach { path ->
                out.putNextEntry(ZipEntry(path))
                out.write(File(staging, path).readBytes())
                out.closeEntry()
            }
        }
        return zip
    }

    @Test
    fun `audio pack installs and resolves by cache key`() {
        val repo = PackRepository(context, appVersionCode = 15)
        val installed = install(repo, audioPack())

        assertEquals(PackType.AUDIO, installed.type)
        val relative = TtsCacheKey.relativePath(0, 0, 0, "engine", "default")
        val resolved = repo.audioPackFile("book-1", relative)
        assertNotNull(resolved)
        assertEquals("one", resolved!!.readText())
        // 别的书、别的音色、别的章都不命中 → 自动降级现场合成
        assertNull(repo.audioPackFile("book-2", relative))
        assertNull(repo.audioPackFile("book-1", TtsCacheKey.relativePath(0, 0, 0, "engine", "other")))
        assertNull(repo.audioPackFile("book-1", TtsCacheKey.relativePath(3, 0, 0, "engine", "default")))
    }

    @Test
    fun coverageCountsOnlyActualBookUtterancesWithPlayableRecordings() = runBlocking {
        val repo = PackRepository(context, appVersionCode = 15)
        install(repo, audioPack())
        val root = tempDir("book-recording-coverage")
        File(root, "first.html").writeText("<p>First sentence.</p>")
        File(root, "second.html").writeText("<p>First sentence.</p><p>Another sentence.</p>")
        val book = com.linguareader.app.data.Book("book-1", "Coverage", "", root.absolutePath, null,
            listOf(com.linguareader.app.data.Chapter("First", "first.html"),
                com.linguareader.app.data.Chapter("Second", "second.html")), 0L)
        val coverage = repo.offlineAudioCoverage(book)
        assertEquals(OfflineChapterCoverage(1, 1), coverage[0])
        assertEquals(OfflineChapterCoverage(1, 2), coverage[1])
        assertEquals(false, coverage[1]?.complete)
    }

    @Test
    fun offlinePlaybackKeepsMatchingVoiceAndDoesNotFillGapsFromAnotherNarrator() {
        val repo = PackRepository(context, appVersionCode = 15)
        val settings = com.linguareader.app.tts.CloudTtsSettings(
            mode = com.linguareader.app.tts.TtsEngineMode.OPENAI_COMPAT,
            serverUrl = "http://localhost", serverVoice = "chosen", dialogueVoice = "dialogue")
        val engine = com.linguareader.app.tts.VoiceLibraryLoader.engineKey(settings)
        install(repo, audioPack(packId = "chosen-audio", engineTag = engine, voice = "chosen"))
        install(repo, audioPack(packId = "dialogue-audio", engineTag = engine, voice = "dialogue"))
        install(repo, audioPack(packId = "other-audio", engineTag = "different", voice = "other"))
        val audio = OfflineAudioFiles(repo.registry(), repo.packsRoot, "book-1", settings)
        val chosen = requireNotNull(audio.file(0, 0, 0, "First.", "narrator"))
        assertTrue(chosen.invariantSeparatorsPath.contains("/chosen-audio/"))
        val dialogue = requireNotNull(audio.file(0, 0, 1, "Hello!", "Hazel"))
        assertTrue(dialogue.invariantSeparatorsPath.contains("/dialogue-audio/"))
        chosen.writeText("")
        assertNull(audio.file(0, 0, 0, "First.", "narrator"))
    }

    @Test
    fun `audio pack from another pipeline version is rejected`() {
        val repo = PackRepository(context, appVersionCode = 15)
        val error = runCatching {
            install(repo, audioPack(pipelineVersion = TtsPipelineContract.VERSION + 1))
        }.exceptionOrNull()
        assertTrue(error!!.message.orEmpty(), error.message.orEmpty().contains("朗读管线"))
        assertTrue(repo.registry().packs.isEmpty())
    }

    @Test
    fun `audio pack with tampered chapter tree is rejected`() {
        val repo = PackRepository(context, appVersionCode = 15)
        val error = runCatching { install(repo, audioPack(brokenTree = true)) }.exceptionOrNull()
        assertTrue(error!!.message.orEmpty(), error.message.orEmpty().contains("不符"))
    }

    @Test
    fun `missing manifest is rejected`() {
        val repo = PackRepository(context, appVersionCode = 15)
        val zip = File(tempDir("nomanifest-"), "x.lrpack")
        ZipOutputStream(zip.outputStream()).use { out ->
            out.putNextEntry(ZipEntry("readme.txt"))
            out.write("hi".toByteArray())
            out.closeEntry()
        }
        val error = runCatching { install(repo, zip) }.exceptionOrNull()
        assertTrue(error?.message.orEmpty(), error!!.message.orEmpty().contains("manifest"))
    }

    @Test
    fun `path traversal inside pack is rejected`() {
        val repo = PackRepository(context, appVersionCode = 15)
        val staging = tempDir("traversal-")
        val manifest = JSONObject()
            .put("packId", "evil")
            .put("type", "dictionary")
            .put("version", "1.0.0")
            .put("nameZh", "evil")
            .put("schemaVersion", 1)
            .put(
                "files",
                JSONArray().put(
                    JSONObject().put("path", "dictionary.sqlite")
                        .put("sha256", "a".repeat(64)).put("bytes", 1)
                )
            )
            .put("dictionary", JSONObject().put("entryFile", "dictionary.sqlite"))
        val zip = File(staging, "evil.lrpack")
        ZipOutputStream(zip.outputStream()).use { out ->
            out.putNextEntry(ZipEntry(PackManifest.FILE_NAME))
            out.write(manifest.toString().toByteArray())
            out.closeEntry()
            out.putNextEntry(ZipEntry("../escape.txt"))
            out.write("nope".toByteArray())
            out.closeEntry()
        }

        val error = runCatching { install(repo, zip) }.exceptionOrNull()
        assertNotNull(error)
        assertFalse(File(repo.packsRoot, "escape.txt").exists())
        assertFalse(File(repo.packsRoot.parentFile, "escape.txt").exists())
    }

    /**
     * 第四轮审查 7-9：未登记目录与 `.tmp` 崩溃残留**被 totalBytes 计入占用**，
     * 却既不在包列表也不进孤儿对账 —— 用户看得到占用、找不到可删的东西。
     */
    @Test
    fun unregisteredLeftoversAreListedAndCleanable() {
        val repo = PackRepository(context, appVersionCode = 15)
        install(repo, dictionaryPack("registered"))
        val before = repo.totalBytes()

        val ghost = File(context.filesDir, "packs/dictionary/ghost/9.9.9")
        ghost.mkdirs()
        File(ghost, "payload.bin").writeBytes(ByteArray(500))

        val staging = File(context.filesDir, "packs/.tmp/staging-123")
        staging.mkdirs()
        File(staging, "half.zip").writeBytes(ByteArray(300))

        val residuals = repo.residuals()
        val hasUnregistered = residuals.any { it.kind == PackResidual.Kind.UNREGISTERED && it.path == ghost.absolutePath }
        val hasTemp = residuals.any { it.kind == PackResidual.Kind.TEMP && it.path == staging.absolutePath }
        val residualBytes = residuals.sumOf { it.bytes }

        assertEquals(2, residuals.size)
        assertTrue(hasUnregistered)
        assertTrue(hasTemp)
        assertEquals(800L, residualBytes)
        assertEquals(before + 800L, repo.totalBytes())

        val freed = repo.cleanResiduals()
        assertEquals(800L, freed)
        assertFalse(ghost.exists())
        assertFalse(staging.exists())
        assertEquals(before, repo.totalBytes())
        assertTrue(repo.residuals().isEmpty())
    }

    /** 没有残留时两个方法都应是安全的空操作（不抛、不误删）。 */
    @Test
    fun noLeftoversMeansNoOpCleanup() {
        val repo = PackRepository(context, appVersionCode = 15)
        install(repo, dictionaryPack("only"))
        val residuals = repo.residuals()
        assertTrue(residuals.isEmpty())
        assertEquals(0L, repo.cleanResiduals())
        assertNotNull(repo.registry().byId("only"))
    }

    @Test fun corruptRegistryProtectsAndRepairsPacks() = runBlocking {
        val repo = PackRepository(context)
        val installed = repo.install(Uri.fromFile(dictionaryPack("retained")))
        val payload = installed.dictionaryFile(repo.packsRoot)!!
        val original = sha256(payload)
        val registry = File(repo.packsRoot, PackRepository.REGISTRY_NAME)
        for (broken in listOf("{", """{"version":1}""", null)) {
            if (broken == null) assertTrue(registry.delete()) else registry.writeText(broken)
            val reopened = PackRepository(context)
            assertNotNull(reopened.reloadWithError().error)
            assertTrue(reopened.residuals().isEmpty())
            assertEquals(0L, reopened.cleanResiduals())
            assertTrue(runCatching { reopened.install(Uri.fromFile(dictionaryPack("other"))) }.isFailure)
            assertEquals(original, sha256(payload))
            assertEquals(1, reopened.repairRegistry())
            assertTrue(reopened.verify("retained").ok)
            assertNull(reopened.reloadWithError().error)
            assertNull(reopened.registry().activeDictionary)
        }
    }

    @Test fun previewShowsRealEntryAndPinsArchive() = runBlocking {
        val repo = PackRepository(context)
        val selected = dictionaryPack("preview", word = "ship", translation = "船")
        val preview = repo.preview(Uri.fromFile(selected))
        val copy = File(preview.source.path!!)
        try {
            assertEquals("ship" to "船", preview.dictionaryExample)
            assertNull(preview.voiceSample)
            assertTrue(repo.registry().packs.isEmpty())
            assertTrue(selected.delete())
            assertFalse("Installing a preview adds a backup without changing the default",
                repo.installDetailed(preview.source).dictionaryChanged)
            assertNull(repo.registry().activeDictionary)
            assertTrue(repo.verify("preview").ok)
        } finally { preview.close() }
        assertFalse(copy.exists())
        assertTrue(runCatching {
            repo.preview(Uri.fromFile(dictionaryPack("bad", brokenHash = true)))
        }.isFailure)
        assertTrue(File(context.cacheDir, "pack-previews").listFiles().orEmpty().isEmpty())
    }

    // ---- Q2-c02：集合包（bundle）安装管线 ----

    /** 造一个合法集合包 zip：内含成员 .lrpack 本体 + 声明成员的 manifest。 */
    private fun bundlePack(
        member: File,
        memberPackId: String,
        memberPath: String = "members/$memberPackId.lrpack",
        brokenMemberHash: Boolean = false
    ): File {
        val staging = tempDir("stage-")
        val sha = if (brokenMemberHash) "0".repeat(64) else sha256(member)
        val manifest = JSONObject()
            .put("packId", "starter-bundle")
            .put("type", "bundle")
            .put("version", "1.0.0")
            .put("nameZh", "入门集合包")
            .put("schemaVersion", 1)
            .put("minAppVersion", 0)
            .put(
                "files",
                JSONArray().put(
                    JSONObject().put("path", memberPath).put("sha256", sha)
                        .put("bytes", member.length())
                )
            )
            .put(
                "bundle",
                JSONObject().put(
                    "members",
                    JSONArray().put(
                        JSONObject().put("type", "dictionary").put("packId", memberPackId)
                            .put("path", memberPath).put("version", "1.0.0")
                    )
                )
            )
        val zip = File(staging, "starter-bundle.lrpack")
        ZipOutputStream(zip.outputStream()).use { out ->
            out.putNextEntry(ZipEntry(PackManifest.FILE_NAME))
            out.write(manifest.toString().toByteArray())
            out.closeEntry()
            out.putNextEntry(ZipEntry(memberPath))
            out.write(member.readBytes())
            out.closeEntry()
        }
        return zip
    }

    @Test
    fun `installing a bundle also installs its member packs`() {
        val repo = PackRepository(context, appVersionCode = 15)
        val member = dictionaryPack("member-dict")

        val installed = install(repo, bundlePack(member, "member-dict"))

        assertEquals(PackType.BUNDLE, installed.type)
        val ids = repo.registry().packs.map { it.packId }
        assertTrue("集合包本身应当登记：$ids", ids.contains("starter-bundle"))
        assertTrue("成员包也应当被装上：$ids", ids.contains("member-dict"))
        // 成员目录按类型/包 id/版本落位
        assertTrue(File(repo.packsRoot, "dictionary/member-dict/1.0.0").isDirectory)
    }

    @Test fun bundleKeepsBundledDefaultAndRetrySkipsSuccess() = runBlocking {
        val repo = PackRepository(context)
        val member = dictionaryPack("bundle-dict")
        val bundle = Uri.fromFile(bundlePack(member, "bundle-dict"))
        val result = repo.installDetailed(bundle)
        assertFalse("Installing bundle members must preserve the bundled default", result.dictionaryChanged)
        assertNull(repo.registry().activeDictionary)
        assertEquals(listOf("bundle-dict"), result.members.map { it.member.packId })
        assertTrue(result.failedMembers.isEmpty())
        val installed = repo.registry().byId("bundle-dict")
        val retry = repo.retryFailedMembers(result)
        assertFalse(retry.dictionaryChanged)
        assertEquals(installed, repo.registry().byId("bundle-dict"))
    }

    @Test
    fun `bundle reports member failure instead of failing silently`() {
        val repo = PackRepository(context, appVersionCode = 15)
        // 集合包对成员**文件**的哈希是对的（所以集合包能装上是为验证下面这步），
        // 但成员包**自身内部**哈希不符 —— 于是成员安装失败。
        val member = dictionaryPack("member-dict", brokenHash = true)
        val broken = bundlePack(member, "member-dict")

        val error = runCatching { install(repo, broken) }.exceptionOrNull()

        assertNotNull("成员失败必须抛错而非静默：$error", error)
        assertTrue("错误里要指名失败成员：${error?.message}", error!!.message!!.contains("member-dict"))
        // 集合包本身已登记（不回滚），成员没装上
        val ids = repo.registry().packs.map { it.packId }
        assertTrue(ids.contains("starter-bundle"))
        assertTrue(ids.none { it == "member-dict" })
    }
}
