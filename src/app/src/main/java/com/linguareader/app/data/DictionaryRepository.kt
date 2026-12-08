package com.linguareader.app.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import com.linguareader.shared.data.DictionaryDatabase
import com.linguareader.shared.data.DictionarySql
import com.linguareader.shared.data.RawDictionaryEntry
import com.linguareader.shared.data.replaceFileAtomically
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A lookup keeps its actual opened file, including a bundled fallback, with its result. */
internal data class DictionaryFileLookup(val result: DictionaryLookupResult, val packFile: File?)

internal data class ReaderDictionarySource(
    val packId: String?,
    val name: String,
    val file: File? = null,
    val provenance: String = "",
    val license: String = ""
)

internal data class ReaderDictionaryResult(val result: DictionaryLookupResult, val source: ReaderDictionarySource)

/**
 * 词典仓库的 Android 壳（桌面迁移 M2 刀2 + 资源包 M1）。
 *
 * 查词逻辑的真相在 `com.linguareader.shared.data.DictionaryRepository`；本类只保留
 * 平台侧两件事：**决定用哪个 sqlite 文件**，以及 `SQLiteDatabase` 对 [DictionaryDatabase]
 * 接口的实现（SQL 引用 [DictionarySql] 常量）。
 *
 * 文件解析链（方案-资源包系统 §3）：
 * 1. 活动词典包（`filesDir/packs/dictionary/<packId>/<version>/…`，由 [packSource] 提供）；
 * 2. 内置 assets 的落盘副本 `filesDir/dictionary/ecdict-v2.sqlite`；
 * 3. assets 本体（首次使用时拷出）。
 *
 * **活动包存在时不创建第 2 步的副本** —— 否则白占 58 MB。包文件丢失时 [packSource]
 * 返回 null，自动回退内置，查词不会因包损坏而哑掉（离线优先）。
 *
 * **线程模型**：每个实例用 Mutex 串行执行完整语境查询，数据库和 shared LRU 不跨源共用。
 * [invalidate] 不会关闭进行中的查询句柄；下一次查询先清理旧源，切包/替换后也会检查文件快照。
 */
class DictionaryRepository private constructor(
    context: Context,
    private val fallbackToBuiltIn: Boolean,
    /** 当前活动词典包的文件；null = 用内置。由 `PackRepository.dictionarySource()` 提供。 */
    private val packSource: () -> File?
) {
    constructor(context: Context, packSource: () -> File? = { null }) : this(context, true, packSource)

    /** A comparison dictionary is strict: unavailable packages must not masquerade as ECDICT. */
    internal constructor(context: Context, source: ReaderDictionarySource) : this(context, false, { source.file })

    private val appContext = context.applicationContext
    private val shared = com.linguareader.shared.data.DictionaryRepository(AndroidDictionaryDatabase())
    private var database: SQLiteDatabase? = null
    private val lookupMutex = Mutex()
    private val generation = AtomicLong()
    private var openedGeneration = -1L
    private var requestedSource: File? = null
    private var actualPackFile: File? = null

    /**
     * 换源后必须调用：关掉旧句柄、丢掉旧库的词条缓存。
     *
     * 文件路径变化也会自动清缓存；同路径修复/替换仍需显式失效，避免继续使用旧句柄和词条。
     * 调用方（`AppViewModel`）在安装/卸载/切换后调用，正在执行的查询保持自己的源快照。
     */
    fun invalidate() {
        generation.incrementAndGet()
        // Never close a handle halfway through another coroutine's contextual lookup.
        // A busy reader observes the generation and clears its cache before the next query.
        if (lookupMutex.tryLock()) {
            try { closeDatabase() } finally { lookupMutex.unlock() }
        }
    }

    suspend fun lookup(lookup: WordLookup): DictionaryLookupResult =
        lookupWithFile(lookup).result

    internal suspend fun lookupWithFile(lookup: WordLookup): DictionaryFileLookup = withContext(Dispatchers.IO) {
        lookupMutex.withLock {
            val source = packSource()
            val currentGeneration = generation.get()
            if (openedGeneration != currentGeneration || requestedSource != source) {
                closeDatabase()
                requestedSource = source
                openedGeneration = currentGeneration
            }
            DictionaryFileLookup(shared.lookup(lookup), actualPackFile)
        }
    }

    private fun closeDatabase() {
        runCatching { database?.close() }
        database = null
        actualPackFile = null
        openedGeneration = -1L
        shared.clearCache()
    }

    private fun openDatabase(): SQLiteDatabase {
        // 包文件还在不代表词库可用：空表/缺表/损坏均回退，且不改写用户安装的包。
        requestedSource?.let { source ->
            openUsableDatabase(source, builtIn = false)?.let {
                actualPackFile = source
                return it
            }
            if (!fallbackToBuiltIn) throw IOException("Selected dictionary is unavailable")
        }
        actualPackFile = null
        val target = ensureBuiltInCopy()
        openUsableDatabase(target, builtIn = true)?.let { return it }
        // 旧落盘副本只是缓存。不能因它非零就永久复用一个查不到任何词的库。
        val repaired = ensureBuiltInCopy(replace = true)
        return openUsableDatabase(repaired, builtIn = true)
            ?: throw IOException("Bundled dictionary is unavailable after restoring its local copy")
    }

    /** 每次打开句柄只探测一次，正常点词不重复扫描或重拷 58 MB 词库。 */
    private fun openUsableDatabase(file: File, builtIn: Boolean): SQLiteDatabase? {
        var db: SQLiteDatabase? = null
        try {
            db = SQLiteDatabase.openDatabase(
                file.absolutePath, null,
                SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
                // 默认 corruption handler 可能删除文件；资源包由用户安装，只读探测不能删包。
                android.database.DatabaseErrorHandler { }
            )
            // 真实执行应用依赖的列投影，不能只检查文件存在或 SQLite 文件头。
            val hasEntries = db.rawQuery(
                "SELECT word, phonetic, translation, definition FROM entries " +
                    "WHERE COALESCE(translation, '') <> '' OR COALESCE(definition, '') <> '' LIMIT 1",
                null
            ).use { it.moveToFirst() }
            val formsWork = db.rawQuery(DictionarySql.LEMMA_CANDIDATES, arrayOf("carried", "carried")).use {
                // 自定义词典允许没有变形数据；内置词典应当具有已知的词形映射。
                !builtIn || (it.moveToFirst() && it.getString(0) == "carry")
            }
            val knownWordWorks = !builtIn || db.rawQuery(DictionarySql.ENTRY, arrayOf("horse")).use {
                it.moveToFirst() && !it.getString(2).isNullOrBlank()
            }
            if (hasEntries && formsWork && knownWordWorks) return db
        } catch (_: SQLiteException) {
            // 恢复来源在调用方决定。打开损坏副本失败不等于每个点击词都未收录。
        }
        db?.close()
        return null
    }

    /** 内置词典的落盘副本（首次使用时从 assets 拷出）。 */
    private fun ensureBuiltInCopy(replace: Boolean = false): File {
        val databaseDir = File(appContext.filesDir, "dictionary").apply { mkdirs() }
        val target = File(databaseDir, "ecdict-v2.sqlite")
        if (replace || !target.exists() || target.length() == 0L) {
            val temp = File.createTempFile("ecdict-v2-", ".sqlite.tmp", databaseDir)
            try {
                appContext.assets.open("dictionary/ecdict.sqlite").use { input ->
                    temp.outputStream().use { output -> input.copyTo(output) }
                }
                replaceFileAtomically(temp, target)
            } finally {
                temp.delete()
            }
        }
        return target
    }

    private inner class AndroidDictionaryDatabase : DictionaryDatabase {
        private fun db(): SQLiteDatabase = database ?: openDatabase().also { database = it }

        override fun lemmaCandidates(form: String): List<String> =
            db().rawQuery(
                DictionarySql.LEMMA_CANDIDATES,
                arrayOf(form, form)
            ).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) add(cursor.getString(0))
                }
            }

        override fun queryEntry(word: String): RawDictionaryEntry? =
            db().rawQuery(DictionarySql.ENTRY, arrayOf(word)).use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                RawDictionaryEntry(
                    word = cursor.getString(0),
                    phonetic = cursor.getString(1).orEmpty(),
                    translation = cursor.getString(2).orEmpty(),
                    definition = cursor.getString(3).orEmpty()
                )
            }
    }
}
