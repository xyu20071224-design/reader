package com.linguareader.app.packs

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.util.Log
import com.linguareader.shared.data.replaceFileAtomically
import com.linguareader.shared.packs.AudioPackSource
import com.linguareader.shared.packs.DictionarySource
import com.linguareader.shared.packs.InstalledPack
import com.linguareader.shared.packs.PackFormatException
import com.linguareader.shared.packs.PackLimits
import com.linguareader.shared.packs.PackManifest
import com.linguareader.shared.packs.PackPaths
import com.linguareader.shared.packs.PackRegistry
import com.linguareader.shared.packs.PackType
import com.linguareader.shared.packs.PackValidationResult
import com.linguareader.shared.packs.PackValidator
import com.linguareader.shared.packs.PackVoice
import com.linguareader.shared.packs.SafeZip
import com.linguareader.shared.packs.VoicePackSource
import com.linguareader.shared.tts.TtsPipelineContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile
import kotlin.coroutines.coroutineContext
import com.linguareader.shared.packs.BundleMember

/**
 * 资源包的磁盘所有者：安装 / 卸载 / 启用 / 登记表读写（方案-资源包系统 §3）。
 *
 * 为什么单独成类：`filesDir/packs` 的路径、registry 的读写纪律（`*.tmp` + rename）、
 * 解压护栏的调用参数都只应该有一份。词典读取方（`DictionaryRepository`）与听书链路
 * 各自只问一句「当前该用哪个文件」，不碰安装细节。
 *
 * **线程模型**：`install` / `uninstall` / `setActiveDictionary` 都在 [mutex] 内串行；
 * 读取方（[registry] / [dictionarySource]）走内存快照，不加锁。安装过程中读取方看到的
 * 是「旧 registry」，这正是我们要的 —— 半装完的包永远不可见。
 */
class PackRepository(
    context: Context,
    /** 注入是为了可测；生产走 [BuildConfig.VERSION_CODE]。 */
    private val appVersionCode: Int = com.linguareader.app.BuildConfig.VERSION_CODE
) {

    internal val appContext = context.applicationContext

    /** `filesDir/packs`。所有包都住这里，绝不外溢到别的目录。 */
    val packsRoot: File = File(appContext.filesDir, DIR_NAME)

    private val registryFile = File(packsRoot, REGISTRY_NAME)

    /** 解压/校验的临时区：与最终目录同一文件系统，rename 才是原子的。 */
    private val tempRoot = File(packsRoot, TEMP_DIR)

    private data class CachedRegistry(val stamp: Long, val generation: Long, val registry: PackRegistry)

    /** Deterministic boundary for filesystem/cancellation failure regression tests. */
    internal var beforeInstallPublication: () -> Unit = {}

    @Volatile
    private var cached: CachedRegistry? = null

    /**
     * 登记表快照。首次读盘，之后走缓存；损坏时回退空表（查词不能因此哑掉）。
     *
     * 每次调用比一次 `lastModified`：听书链路的合成器与 UI 是两个实例，装了新包
     * 必须让另一侧**立刻**看见，否则会出现「页面里有了、听书还在按老包找文件」。
     */
    fun registry(): PackRegistry {
        val stamp = stampOf(registryFile)
        val generation = registryGeneration.get()
        cached?.takeIf { it.stamp == stamp && it.generation == generation }?.let { return it.registry }
        return readRegistrySnapshot().registry.also { cached = CachedRegistry(stamp, generation, it) }
    }

    /** 强制重读（「验证完整性」与外部改动后）。 */
    fun reload(): PackRegistry = reloadWithError().registry

    /** 当前生效的词典文件；null = 用内置 assets。 */
    fun dictionarySource(): File? = DictionarySource.resolve(registry(), packsRoot)

    /** 音频包里的句子文件；null = 继续走缓存/现场合成。 */
    fun audioPackFile(bookId: String, relativePath: String): File? =
        AudioPackSource.resolve(registry(), packsRoot, bookId, relativePath)

    /** 音色包的 metadata 音色：目标音色 id → 元数据。 */
    fun voiceMetadata(): Map<String, PackVoice> = VoicePackSource.metadata(registry())

    /** 音色包的克隆音色（含已解析的样本文件）。 */
    fun cloneVoices(): List<VoicePackSource.CloneVoice> =
        VoicePackSource.cloneVoices(registry(), packsRoot)

    /** `pack:<packId>/<key>` 的克隆样本；不是音色包 id 时返回 null。 */
    fun packVoiceSample(voiceId: String): File? =
        VoicePackSource.sampleFile(registry(), packsRoot, voiceId)

    fun totalBytes(): Long = PackValidator.directoryBytes(packsRoot)

    /**
     * Keep the exact selected archive for confirmation. Only a dictionary or a voice sample
     * is needed to render the preview, so a whole audiobook is never expanded for this step.
     */
    suspend fun preview(uri: Uri): PackPreview {
        var directory: File? = null
        try {
            return withContext(Dispatchers.IO) {
                val dir = createPreviewDirectory().also { directory = it }
                val archive = File(dir, "source.lrpack")
                val ctx = coroutineContext
                val checkActive = { ctx.ensureActive() }
                copySource(uri, archive, PackLimits.of(PackType.AUDIO).maxSourceBytes, checkActive)
                val manifest = readManifest(archive, checkActive)
                val limits = PackLimits.of(manifest.type)
                require(archive.length() <= limits.maxSourceBytes) { "资源包文件过大" }
                PackValidator.validateManifest(manifest, appVersionCode).requireOk()
                checkAudioVersion(manifest)
                val voicePath = manifest.voicePayload?.voices?.firstNotNullOfOrNull { voice ->
                    voice.sample?.takeIf { sample -> manifest.files.any { it.path == sample } }
                }
                val samplePath = manifest.dictionaryEntryFile ?: voicePath
                val file = ZipFile(archive).use { zip ->
                    require(zip.size() <= limits.maxEntries) { "资源包文件条目过多" }
                    samplePath?.let { path ->
                        val metadata = manifest.files.firstOrNull { it.path == path }
                            ?: throw PackFormatException("预览文件未在清单中登记")
                        val entry = zip.getEntry(path) ?: throw PackFormatException("预览文件缺失")
                        require(metadata.bytes in 1..limits.maxUnzippedBytes && entry.size == metadata.bytes) {
                            "预览文件大小与清单不符"
                        }
                        // A fixed local name avoids trusting a package-provided path.
                        val output = File(dir, if (manifest.dictionaryEntryFile != null) "preview.db" else "sample")
                        val digest = java.security.MessageDigest.getInstance("SHA-256")
                        zip.getInputStream(entry).use { input ->
                            output.outputStream().use { out ->
                                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                                var bytes = 0L
                                while (true) {
                                    checkActive()
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    bytes += count
                                    require(bytes <= metadata.bytes) { "预览文件超过清单声明大小" }
                                    digest.update(buffer, 0, count)
                                    out.write(buffer, 0, count)
                                }
                                require(bytes == metadata.bytes) { "预览文件传输不完整" }
                            }
                        }
                        val actual = digest.digest().joinToString("") { "%02x".format(it) }
                        require(actual == metadata.sha256) { "预览文件校验失败" }
                        output
                    }
                }
                val example = if (file != null && manifest.dictionaryEntryFile != null) {
                    DictionaryPackSchema.probe(file)?.let { throw PackFormatException(it) }
                    SQLiteDatabase.openDatabase(file.absolutePath, null,
                        SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS).use { db ->
                        db.rawQuery("SELECT word, COALESCE(NULLIF(translation, ''), definition) FROM entries " +
                            "WHERE word <> '' AND (translation <> '' OR definition <> '') LIMIT 1", null).use { cursor ->
                            if (cursor.moveToFirst()) cursor.getString(0) to cursor.getString(1) else null
                        }
                    }.also { file.delete() }
                } else null
                PackPreview(manifest, Uri.fromFile(archive), example, file.takeIf { voicePath != null }, dir)
            }
        } catch (failure: Throwable) {
            directory?.deleteRecursively()
            throw failure
        }
    }

    private fun createPreviewDirectory(): File {
        val parent = File(appContext.cacheDir, PREVIEW_CACHE)
        synchronized(previewDirectories) {
            if (previewDirectories.add(parent.absolutePath)) {
                // These private copies can survive a killed process, but no preview from that process can still be open.
                parent.listFiles().orEmpty().forEach { it.deleteRecursively() }
            }
        }
        val directory = File(parent, UUID.randomUUID().toString().take(12))
        check(directory.mkdirs()) { "无法创建资源包预览目录" }
        return directory
    }

    /**
     * 未被登记表认领的残留（第四轮审查 7-9）。
     *
     * 报告原文：未登记目录与崩溃残留的 `.tmp` **既不在包列表、也不进孤儿对账**，却被
     * [totalBytes] 计入占用 —— 用户看到占用却找不到东西可删。
     *
     * 判定是**推导式**而非猜目录名：登记表里每个包按
     * [PackPaths.directoryFor] 得到一个应有的相对路径，`packsRoot/<type>/` 下即
     * `<packId>/<version>/`；不在该集合里的目录、以及 `.tmp` 下的任何临时物，
     * 都是残留。
     */
    fun residuals(): List<PackResidual> {
        if (!mutex.tryLock()) return emptyList()
        return try { residualsLocked() } finally { mutex.unlock() }
    }

    private fun residualsLocked(): List<PackResidual> {
        val out = mutableListOf<PackResidual>()
        if (!packsRoot.isDirectory) return out
        val snapshot = readRegistrySnapshot()
        if (snapshot.error != null) return emptyList()
        val registered = snapshot.registry.packs.map { it.dir }.toSet() + snapshot.registry.unrecovered.keys
        for (type in PackType.entries) {
            val typeDir = File(packsRoot, type.wire)
            if (!typeDir.isDirectory) continue
            for (packDir in typeDir.listFiles().orEmpty().filter { it.isDirectory }) {
                for (versionDir in packDir.listFiles().orEmpty().filter { it.isDirectory }) {
                    val rel = "${type.wire}/${packDir.name}/${versionDir.name}"
                    if (rel !in registered) {
                        out += PackResidual(
                            path = versionDir.absolutePath,
                            kind = PackResidual.Kind.UNREGISTERED,
                            bytes = PackValidator.directoryBytes(versionDir)
                        )
                    }
                }
            }
        }
        // 安装/写登记表崩溃留下的临时区（正常收尾时会被消费掉）
        if (tempRoot.isDirectory) {
            for (leftover in tempRoot.listFiles().orEmpty()) {
                out += PackResidual(
                    path = leftover.absolutePath,
                    kind = PackResidual.Kind.TEMP,
                    bytes = PackValidator.directoryBytes(leftover)
                )
            }
        }
        return out
    }

    /** 删除 [residuals] 列出的全部残留，返回**实际**释放的字节数（删成功才计入）。 */
    fun cleanResiduals(): Long {
        // Never treat an in-flight staging directory as a crash leftover.
        if (!mutex.tryLock()) return 0L
        try {
            return residualsLocked().sumOf { residual ->
                if (File(residual.path).deleteRecursively()) residual.bytes else 0L
            }
        } finally { mutex.unlock() }
    }

    fun verify(packId: String): PackValidationResult {
        val pack = registry().byId(packId)
            ?: return PackValidationResult.reject("资源包不存在：$packId")
        val manifestCheck = PackValidator.validateManifest(pack.manifest, appVersionCode)
        if (!manifestCheck.ok) return manifestCheck
        return try {
            val root = pack.root(packsRoot)
            val digests = PackValidator.digests(root, pack.manifest.files.map { it.path })
            val filesCheck = PackValidator.validateFiles(pack.manifest, root, digests)
            if (!filesCheck.ok) filesCheck else PackValidator.validateAudioChapters(pack.manifest, digests)
        } catch (_: java.io.IOException) {
            PackValidationResult.reject("资源包文件缺失或无法读取，请重新安装")
        } catch (_: SecurityException) {
            PackValidationResult.reject("资源包文件无法读取，请检查文件权限或重新安装")
        }
    }

    /**
     * 安装一个 `.lrpack`。
     *
     * 单包提交前失败会清掉暂存并恢复旧内容。集合包保留已成功提交的成员；
     * 取消只停止尚未提交的工作，提交完成后的包仍保留并可由重新读取列表展示。
     */
    suspend fun install(uri: Uri): InstalledPack {
        val result = installDetailed(uri)
        if (result.failedMembers.isNotEmpty()) {
            throw PackFormatException("集合包已安装，但部分成员失败：" +
                result.failedMembers.joinToString("；") { "${it.member.packId}：${it.error}" })
        }
        return result.installed
    }

    suspend fun installDetailed(uri: Uri): PackInstallOutcome = withContext(Dispatchers.IO) {
        mutex.withLock {
            val before = writableRegistry().activeDictionaryPack()
            val installed = installSingle(uri)
            val members = installed.manifest.bundlePayload?.members.orEmpty().map { member ->
                installMember(installed, member)
            }
            PackInstallOutcome(installed, members, before != registry().activeDictionaryPack())
        }
    }

    suspend fun retryFailedMembers(previous: PackInstallOutcome): PackInstallOutcome = withContext(Dispatchers.IO) {
        mutex.withLock {
            val current = writableRegistry()
            val bundle = current.byId(previous.installed.packId)
            require(bundle != null && bundle == previous.installed && bundle.type == PackType.BUNDLE) {
                "集合包已更改，请重新选择"
            }
            val before = current.activeDictionaryPack()
            val members = previous.members.map { result ->
                if (result.error == null) result else installMember(bundle, result.member, verifyArchive = true)
            }
            PackInstallOutcome(bundle, members, before != registry().activeDictionaryPack())
        }
    }

    /** Reconstruct the retry list after leaving the sheet or restarting the app. */
    fun bundleOutcome(packId: String): PackInstallOutcome? {
        val registry = registry()
        val bundle = registry.byId(packId) ?: return null
        val members = bundle.manifest.bundlePayload?.members ?: return null
        val results = members.map { member ->
            val installed = registry.byId(member.packId)
            val available = installed != null && installed.type == member.type &&
                !isVersionDowngrade(member.version, installed.version) && installed.root(packsRoot).isDirectory
            PackMemberResult(member, if (available) null else "成员尚未安装或版本较旧")
        }
        return PackInstallOutcome(bundle, results, dictionaryChanged = false)
    }

    private suspend fun installMember(
        bundle: InstalledPack,
        member: BundleMember,
        verifyArchive: Boolean = false
    ): PackMemberResult {
        coroutineContext.ensureActive()
        return try {
            val file = File(bundle.root(packsRoot), member.path)
            require(file.isFile) { "成员文件缺失" }
            if (verifyArchive) {
                val declared = bundle.manifest.files.single { it.path == member.path }
                val ctx = coroutineContext
                require(file.length() == declared.bytes && PackValidator.digests(
                    bundle.root(packsRoot), listOf(member.path)
                ) { ctx.ensureActive() }[member.path] == declared.sha256) { "成员文件校验失败" }
            }
            installSingle(Uri.fromFile(file), expectedMember = member)
            PackMemberResult(member)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            PackMemberResult(member, error.message ?: "成员安装失败")
        }
    }

    private suspend fun installSingle(uri: Uri, expectedMember: BundleMember? = null): InstalledPack {
        val context = coroutineContext
        val checkActive = { context.ensureActive() }
        packsRoot.mkdirs()
        tempRoot.mkdirs()
        val previewSource = if (uri.scheme == "file") uri.path?.let(::File)?.takeIf {
            it.name == "source.lrpack" && it.parentFile?.parentFile?.canonicalFile == File(appContext.cacheDir, PREVIEW_CACHE).canonicalFile
        } else null
        val sourceZip = previewSource ?: File.createTempFile("pack-", ".zip", tempRoot)
        val staging = File(tempRoot, "staging-" + System.nanoTime())
        try {
            // 解析前用最宽上限（AUDIO 2GB）预检并拷贝；解析出类型后再卡严格上限。
            if (previewSource == null) copySource(uri, sourceZip, PackLimits.of(PackType.AUDIO).maxSourceBytes, checkActive)
            val manifest = readManifest(sourceZip, checkActive)
            if (expectedMember != null && (manifest.type == PackType.BUNDLE ||
                manifest.packId != expectedMember.packId || manifest.type != expectedMember.type ||
                manifest.version != expectedMember.version)) {
                throw PackFormatException("集合包成员身份与声明不符：${expectedMember.packId}")
            }
            val limits = PackLimits.of(manifest.type)
            require(sourceZip.length() <= limits.maxSourceBytes) {
                "资源包文件超过 ${limits.maxSourceBytes / 1024 / 1024}MB 限制"
            }
            PackValidator.validateManifest(manifest, appVersionCode).requireOk()
            // 审查 7-12：同 packId 装**更低版本**先拒（原来直接 upsert 覆盖 = 静默降级）；
            // 升级与同版本重装仍放行。放在提取之前，被拒的包不会先解到临时区。
            registry().byId(manifest.packId)?.let { existing ->
                require(existing.type == manifest.type) { "包标识已用于另一种资源：${manifest.packId}" }
                require(!isVersionDowngrade(existing.version, manifest.version)) {
                    "已安装「${existing.manifest.nameZh.ifBlank { existing.packId }}」" +
                        "v${existing.version}，所选包是更旧的 v${manifest.version}。" +
                        "若确实要装这个版本，请先卸载已安装的包。"
                }
            }
            staging.mkdirs()
            SafeZip.extract(
                zip = sourceZip,
                destination = staging,
                maxEntries = limits.maxEntries,
                maxBytes = limits.maxUnzippedBytes,
                label = "资源包",
                checkActive = checkActive
            )
            validateContents(manifest, staging, checkActive)

            checkActive()
            val base = PackPaths.directoryFor(manifest.type, manifest.packId, manifest.version)
            val relative = if (File(packsRoot, base).exists()) {
                "$base~" + UUID.randomUUID().toString().replace("-", "")
            } else base
            val destination = File(packsRoot, relative)
            check(destination.parentFile!!.isDirectory || destination.parentFile!!.mkdirs())
            val oldPack = registry().byId(manifest.packId)
            val previousDir = oldPack?.takeIf { it.dir != relative }?.root(packsRoot)
            val installed = InstalledPack(relative, System.currentTimeMillis(), manifest)
            val next = registry().upsert(installed).let { current ->
                if (manifest.type == PackType.DICTIONARY && current.activeDictionary == null) {
                    current.withActiveDictionary(manifest.packId)
                } else current
            }
            // Prepare registry bytes before replacing any live payload. No direct-write fallback.
            val prepared = prepareRegistry(next)
            var movedNew = false
            var committed = false
            try {
                checkActive()
                check(!destination.exists()) { "资源包目标目录已存在" }
                check(staging.renameTo(destination)) { "资源包落位失败（可能是存储空间不足）" }
                movedNew = true
                beforeInstallPublication()
                checkActive()
                publishRegistry(prepared, next)
                committed = true
            } finally {
                if (!committed) {
                    if (movedNew) check(destination.deleteRecursively()) { "无法清理未登记的资源包" }
                } else {
                    previousDir?.deleteRecursively()
                }
                prepared.delete()
            }
            return installed
        } finally {
            if (previewSource == null) sourceZip.delete()
            staging.deleteRecursively()
        }
    }

    private fun checkAudioVersion(manifest: PackManifest) {
        val version = manifest.audioPayload?.pipelineVersion ?: return
        require(version == TtsPipelineContract.VERSION) {
            "音频包由不同版本的朗读管线生成（包 v$version，应用 v${TtsPipelineContract.VERSION}）"
        }
    }

    private fun validateContents(manifest: PackManifest, root: File, checkActive: () -> Unit) {
        checkAudioVersion(manifest)
        val digests = PackValidator.digests(root, manifest.files.map { it.path }, checkActive)
        PackValidator.validateFiles(manifest, root, digests).requireOk()
        PackValidator.validateAudioChapters(manifest, digests).requireOk()
        manifest.dictionaryEntryFile?.let { entry ->
            DictionaryPackSchema.probe(File(root, entry))?.let { throw PackFormatException(it) }
        }
    }

    /** 卸载：删目录 + 从登记表移除；若它是当前词典包，自动回退内置。 */
    suspend fun uninstall(packId: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val pack = writableRegistry().byId(packId) ?: return@withLock
            coroutineContext.ensureActive()
            // Failure to publish the new registry must leave the installed resource usable.
            writeRegistry(registry().remove(packId))
            if (!pack.root(packsRoot).deleteRecursively()) {
                throw IllegalStateException("资源包已停用，但文件未能完全删除，请在残留清理中重试")
            }
        }
    }

    /**
     * 切换当前词典包（null = 恢复内置）。
     *
     * **调用方必须在之后让 `DictionaryRepository.invalidate()` 生效**，否则已打开的
     * 旧库句柄与词条 LRU 还在，切了等于没切。
     */
    suspend fun setActiveDictionary(packId: String?) = withContext(Dispatchers.IO) {
        mutex.withLock {
            writeRegistry(writableRegistry().withActiveDictionary(packId))
        }
    }

    /**
     * 把 SAF 选中的包拷进临时区。
     *
     * 审查 7-6：**解析 manifest 之前先按元数据预检体积**，超上限直接拒、不拷贝。
     * 原实现在解析前无条件整份拷入（内部存储先被占满才报错）；严格上限要等 manifest
     * 解析出类型后才卡。这里先用 [ContentResolver] 的 `SIZE` 问一次，能拿到就提前拒。
     *
     * 拿不到 SIZE 时（部分 provider 不提供）回退：拷贝流程里仍保留逐块 `maxSourceBytes`
     * 兜底，因此不会无界写入。
     */
    private fun copySource(uri: Uri, target: File, maxSourceBytes: Long, checkActive: () -> Unit) {
        declaredSizeBytes(uri)?.let { declared ->
            require(declared <= maxSourceBytes) {
                "资源包文件过大：${declared / 1024 / 1024}MB 超过 ${maxSourceBytes / 1024 / 1024}MB 上限"
            }
        }
        val input = appContext.contentResolver.openInputStream(uri)
            ?: throw IllegalArgumentException("无法读取所选文件")
        input.use { source ->
            target.outputStream().use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var written = 0L
                while (true) {
                    checkActive()
                    val read = source.read(buffer)
                    checkActive()
                    if (read <= 0) break
                    written += read
                    // 类型未知时按全类型上限兜底；具体类型的上限在解析 manifest 后再卡。
                    require(written <= maxSourceBytes) { "资源包文件过大" }
                    output.write(buffer, 0, read)
                }
            }
        }
        require(target.length() > 0) { "文件内容为空" }
    }

    /** SAF 文档声明的字节数；provider 不提供时返回 null（调用方需自行兜底）。 */
    private fun declaredSizeBytes(uri: Uri): Long? = runCatching {
        appContext.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(android.provider.OpenableColumns.SIZE)
                    if (index >= 0 && !cursor.isNull(index)) cursor.getLong(index) else null
                } else null
            }
    }.getOrNull()

    private fun readManifest(zip: File, checkActive: () -> Unit = {}): PackManifest {
        val text = try {
            ZipFile(zip).use { archive ->
                val entry = archive.getEntry(PackManifest.FILE_NAME)
                    ?: archive.entries().asSequence().firstOrNull {
                        it.name.substringAfterLast('/') == PackManifest.FILE_NAME
                    }
                    ?: throw PackFormatException("这个文件不是资源包（缺少 manifest.json）")
                // 上限先于读取生效（审查 7-5）：`readBytes()` 无上限会被恶意超大条目打爆内存，
                // 而此时 SafeZip 的解压阈值还没轮到生效。
                val declared = entry.size
                if (declared > MAX_MANIFEST_BYTES) {
                    throw PackFormatException("资源包的 manifest.json 过大（${declared / 1024}KB），已拒绝")
                }
                val bytes = archive.getInputStream(entry).use { input ->
                    val output = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        checkActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        require(output.size() + count <= MAX_MANIFEST_BYTES) { "资源包的 manifest.json 过大，已拒绝" }
                        output.write(buffer, 0, count)
                    }
                    output.toByteArray()
                }
                if (bytes.size > MAX_MANIFEST_BYTES) {
                    throw PackFormatException("资源包的 manifest.json 过大（${bytes.size / 1024}KB），已拒绝")
                }
                bytes.toString(Charsets.UTF_8)
            }
        } catch (error: java.util.zip.ZipException) {
            // 非 zip / 畸形 zip：包成 PackFormatException 以复用本地化文案（审查 7-11），
            // 否则 ZipException 的英文 message 会原样进对话框。
            throw PackFormatException("这个文件不是有效的资源包（压缩包无法读取）")
        }
        return PackManifest.parse(text)
    }

    private fun stampOf(file: File): Long = if (file.isFile) file.lastModified() else -1L

    /**
     * 登记表读取结果：始终给出可用登记表（失败回退空表），另带一条**失败原因**。
     *
     * [error] 只在「文件存在但读不动」时非空——这是必须让用户看见的降级：包列表会
     * 整片变空、活动词典静默回内置，仅写 `Log.w` 等于让用户以为一切正常（第四轮
     * 审查 7-1）。查词本身仍按空表降级，不受影响。
     */
    data class RegistrySnapshot(val registry: PackRegistry, val error: String?)

    /**
     * 读登记表并**显式报告**失败原因（供 UI 展示降级提示）。
     *
     * 空文件/0 字节也算损坏：正常写出的登记表至少含 `{"version":…}`，截断成 0 字节
     * 只可能是写到一半失败，静默当空表会让全部已装包从界面消失。
     */
    fun reloadWithError(): RegistrySnapshot {
        val stamp = stampOf(registryFile)
        val generation = registryGeneration.get()
        val snapshot = readRegistrySnapshot()
        cached = CachedRegistry(stamp, generation, snapshot.registry)
        return snapshot
    }

    private fun writableRegistry(): PackRegistry {
        val snapshot = reloadWithError()
        require(snapshot.error == null) { "请先修复资源包登记表：${snapshot.error}" }
        return snapshot.registry
    }

    private fun readRegistrySnapshot(): RegistrySnapshot = runCatching {
        if (!registryFile.isFile) {
            val error = if (versionDirectories().any { File(it, PackManifest.FILE_NAME).isFile }) "资源包登记表缺失" else null
            RegistrySnapshot(PackRegistry.EMPTY, error)
        }
        else {
            val text = registryFile.readText()
            if (text.isBlank()) {
                RegistrySnapshot(PackRegistry.EMPTY, "登记表为空文件（0 字节或全空白）")
            } else {
                RegistrySnapshot(PackRegistry.parse(text), null)
            }
        }
    }.getOrElse { error ->
        Log.w(TAG, "资源包登记表读取失败，按空表处理：${error.message}")
        RegistrySnapshot(PackRegistry.EMPTY, error.message ?: error.javaClass.simpleName)
    }

    private fun versionDirectories(): Sequence<File> = PackType.entries.asSequence()
        .flatMap { File(packsRoot, it.wire).listFiles().orEmpty().asSequence() }
        .filter { it.isDirectory }
        .flatMap { it.listFiles().orEmpty().asSequence() }
        .filter { it.isDirectory }

    /** Only verified packages become usable. Keep failed candidates protected for a later retry. */
    suspend fun repairRegistry(): Int = withContext(Dispatchers.IO) {
        mutex.withLock {
            val snapshot = readRegistrySnapshot()
            val current = snapshot.registry
            if (snapshot.error == null && current.unrecovered.isEmpty()) return@withLock current.packs.size
            val candidates = if (snapshot.error != null) {
                val format = runCatching { org.json.JSONObject(registryFile.readText()).optInt("version") }.getOrNull()
                require(format == null || format <= PackRegistry.FORMAT_VERSION) {
                    "登记表由更新版本的应用写入，请升级应用后再修复"
                }
                versionDirectories().toList()
            } else {
                current.unrecovered.keys.map { File(packsRoot, it) }.filter { it.isDirectory }
            }
            val restored = current.packs.associateBy { it.packId }.toMutableMap()
            val unrecovered = mutableMapOf<String, String>()
            for (dir in candidates) {
                coroutineContext.ensureActive()
                val relative = dir.relativeTo(packsRoot).invariantSeparatorsPath
                try {
                    val descriptor = File(dir, PackManifest.FILE_NAME)
                    require(descriptor.isFile && descriptor.length() <= MAX_MANIFEST_BYTES) { "资源包清单缺失或过大" }
                    val manifest = PackManifest.parse(descriptor.readText())
                    require(PackPaths.matches(relative, manifest)) { "资源包目录与清单不符" }
                    PackValidator.validateManifest(manifest, appVersionCode).requireOk()
                    val ctx = coroutineContext
                    validateContents(manifest, dir) { ctx.ensureActive() }
                    val pack = InstalledPack(relative, dir.lastModified(), manifest)
                    val old = restored[pack.packId]
                    if (old == null || isVersionDowngrade(pack.version, old.version) ||
                        (old.version == pack.version && old.installedAt < pack.installedAt)) {
                        restored[pack.packId] = pack
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    unrecovered[relative] = failure.message ?: "无法验证该资源包"
                }
            }
            coroutineContext.ensureActive()
            writeRegistry(current.copy(packs = restored.values.sortedBy { it.packId }, unrecovered = unrecovered))
            restored.size
        }
    }

    /**
     * 活动词典包是否**真的落盘**。
     *
     * `registry.activeDictionary` 只是登记表里的一句话；目录被外部清理、卸载失败残留、
     * 或 registry 与磁盘漂移时，[dictionarySource] 会静默回内置，而界面仍把它显示为
     * 已启用（第四轮审查 7-2）。这里给 UI 一个只读校验点，不改查词降级行为。
     */
    fun activeDictionaryFileMissing(): Boolean =
        registry().activeDictionaryPack()
            ?.let { pack -> pack.dictionaryFile(packsRoot)?.isFile != true }
            ?: false

    /** Only an atomic replacement publishes state; a failed write preserves the old registry. */
    private fun prepareRegistry(registry: PackRegistry): File {
        check(packsRoot.isDirectory || packsRoot.mkdirs())
        val temporary = File(packsRoot, "$REGISTRY_NAME.tmp")
        try {
            temporary.outputStream().use { output ->
                output.write(registry.toJson().toByteArray(Charsets.UTF_8))
                output.fd.sync()
            }
            return temporary
        } catch (error: Exception) {
            if (temporary.isFile) temporary.delete()
            throw error
        }
    }

    private fun publishRegistry(temporary: File, registry: PackRegistry) {
        try {
            replaceFileAtomically(temporary, registryFile)
        } catch (error: java.io.IOException) {
            throw IllegalStateException("资源包登记失败，请检查存储空间后重试", error)
        }
        cached = CachedRegistry(stampOf(registryFile), registryGeneration.incrementAndGet(), registry)
    }

    private fun writeRegistry(registry: PackRegistry) {
        val temporary = prepareRegistry(registry)
        try { publishRegistry(temporary, registry) }
        finally { temporary.delete() }
    }

    private fun PackValidationResult.requireOk() {
        if (this is PackValidationResult.Rejected) throw PackFormatException(reason)
    }

    /**
     * 待装版本是否**低于**已装版本（审查 7-12）。
     *
     * 比较按点分段的数字做（`1.10.0 > 1.9.0`，而不是字符串比较的 `"1.10.0" < "1.9.0"`）；
     * 段数不同时缺位当 0；出现非数字段（如 `1.0.0-beta`）时退化为字符串比较，
     * 宁可放行也不要误拒升级。
     */
    private fun isVersionDowngrade(installed: String, incoming: String): Boolean {
        val a = installed.split('.')
        val b = incoming.split('.')
        val numeric = a.all { it.toIntOrNull() != null } && b.all { it.toIntOrNull() != null }
        if (!numeric) return incoming < installed
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrNull(i)?.toIntOrNull() ?: 0
            val y = b.getOrNull(i)?.toIntOrNull() ?: 0
            if (y != x) return y < x
        }
        return false
    }

    companion object {
        // The UI, player and preview code can open independent instances for the same files directory.
        private val mutex = Mutex()
        private val registryGeneration = java.util.concurrent.atomic.AtomicLong()
        private const val PREVIEW_CACHE = "pack-previews"
        private val previewDirectories = mutableSetOf<String>()
        const val DIR_NAME = "packs"
        const val REGISTRY_NAME = "registry.json"
        const val TEMP_DIR = ".tmp"

        /**
         * `manifest.json` 的读取上限。
         *
         * 正常清单是几十 KB 量级（音频包按章列文件）；这里给 1 MB 留足余量，同时挡住
         * 「导入一个声明了超大 manifest 条目的 zip」把内存打爆（第四轮审查 7-5）。
         */
        const val MAX_MANIFEST_BYTES = 1L * 1024 * 1024

        private const val TAG = "PackRepository"
    }
}
