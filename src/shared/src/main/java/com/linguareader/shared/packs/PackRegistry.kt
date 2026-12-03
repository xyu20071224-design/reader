package com.linguareader.shared.packs

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 包在磁盘上的落位规则（安装器与读取方共用，别各自拼路径）。 */
object PackPaths {
    /** `<packsRoot>/<type>/<packId>/<version>`，相对 packsRoot 的路径。 */
    fun directoryFor(type: PackType, packId: String, version: String): String =
        "${type.wire}/$packId/$version"

    private val revision = Regex("[a-f0-9]{32}")

    /** The first installation uses the legacy directory. Replacements may use an immutable revision. */
    fun matches(directory: String, manifest: PackManifest): Boolean {
        val base = directoryFor(manifest.type, manifest.packId, manifest.version)
        return directory == base || (directory.startsWith("$base~") && revision.matches(directory.removePrefix("$base~")))
    }
}

/**
 * 一个已安装的包：磁盘位置 + 安装时间 + **完整 manifest**。
 *
 * 把 manifest 整份存进 registry（而不是只存几个字段）是刻意的：registry 是唯一
 * 真相源，两套平行状态体系（`AppViewModel` 与 TTS 链路）都只读它，不再各自去
 * 磁盘翻 manifest.json 一遍。
 */
data class InstalledPack(
    val dir: String,
    val installedAt: Long,
    val manifest: PackManifest
) {
    val packId: String get() = manifest.packId
    val type: PackType get() = manifest.type
    val version: String get() = manifest.version
    val nameZh: String get() = manifest.nameZh
    val nameEn: String get() = manifest.nameEn
    val schemaVersion: Int get() = manifest.schemaVersion

    /** 载荷总字节数（来自 manifest 清单，不用扫盘 —— 音频包动辄十万文件）。 */
    val bytes: Long get() = manifest.files.sumOf { it.bytes }

    fun root(packsRoot: File): File = File(packsRoot, dir)

    /** 词典包的词库文件；文件缺失时返回 null（调用方回退内置词典）。 */
    fun dictionaryFile(packsRoot: File): File? {
        val entry = manifest.dictionaryEntryFile ?: return null
        return File(root(packsRoot), entry).takeIf { it.isFile && it.length() > 0 }
    }
}

/**
 * 安装登记表 —— `filesDir/packs/registry.json` 的内存形态。
 *
 * 为什么不是「每次扫描目录」：目录里能看出有哪些包，看不出**哪个词典包是当前生效的**，
 * 也看不出安装时间与原始 manifest。扫描只能做对账，不能做状态。
 */
data class PackRegistry(
    /** 当前生效的词典包 id；null = 用内置词典。 */
    val activeDictionary: String? = null,
    val packs: List<InstalledPack> = emptyList(),
    /** Unverified directories retained after a partial repair, mapped to their last diagnostic. */
    val unrecovered: Map<String, String> = emptyMap()
) {
    fun ofType(type: PackType): List<InstalledPack> = packs.filter { it.type == type }

    fun byId(packId: String): InstalledPack? = packs.firstOrNull { it.packId == packId }

    fun activeDictionaryPack(): InstalledPack? = activeDictionary
        ?.let { id -> packs.firstOrNull { it.packId == id && it.type == PackType.DICTIONARY } }

    /** 同 packId 覆盖（升级场景）；不同 id 追加。 */
    fun upsert(pack: InstalledPack): PackRegistry =
        copy(packs = packs.filterNot { it.packId == pack.packId } + pack)

    fun remove(packId: String): PackRegistry = copy(
        packs = packs.filterNot { it.packId == packId },
        activeDictionary = activeDictionary.takeIf { it != packId }
    )

    fun withActiveDictionary(packId: String?): PackRegistry {
        if (packId != null && byId(packId)?.type != PackType.DICTIONARY) return this
        return copy(activeDictionary = packId)
    }

    fun toJson(): String = JSONObject()
        .put("version", FORMAT_VERSION)
        .apply { activeDictionary?.let { put("activeDictionary", it) } }
        .apply {
            if (unrecovered.isNotEmpty()) {
                put("unrecovered", JSONObject().apply { unrecovered.forEach { (dir, reason) -> put(dir, reason) } })
            }
        }
        .put("packs", JSONArray().apply {
            packs.forEach { pack ->
                put(
                    JSONObject()
                        .put("dir", pack.dir)
                        .put("installedAt", pack.installedAt)
                        .put("manifest", JSONObject(pack.manifest.toJson()))
                )
            }
        })
        .toString(2)

    companion object {
        const val FORMAT_VERSION = 1

        val EMPTY = PackRegistry()

        fun parse(text: String): PackRegistry {
            val root = runCatching { JSONObject(text) }.getOrElse {
                throw PackFormatException("资源包登记表损坏（不是合法 JSON）")
            }
            if (root.optInt("version", -1) != FORMAT_VERSION) {
                throw PackFormatException("资源包登记表格式版本不受支持，请保留文件并升级应用")
            }
            val packs = root.optJSONArray("packs")?.let { array ->
                (0 until array.length()).map { index ->
                    val item = array.optJSONObject(index)
                        ?: throw PackFormatException("登记表第 ${index + 1} 项不是对象")
                    val dir = PackManifest.normalizePath(item.optString("dir").trim())
                    val manifest = PackManifest.parse(
                        (item.optJSONObject("manifest") ?: throw PackFormatException("登记表缺少 manifest"))
                            .toString()
                    )
                    // 审查 7-8：dir 必须与内嵌 manifest 的 type/packId/version 推导值一致。
                    // 漂移时按「登记表损坏」处理（R1 的错误位会向用户暴露），否则会静默读错目录 ——
                    // 界面展示的版本与实际加载的内容不是同一个包。
                    val expectedDir = PackPaths.directoryFor(manifest.type, manifest.packId, manifest.version)
                    if (!PackPaths.matches(dir, manifest)) {
                        throw PackFormatException(
                            "登记表第 ${index + 1} 项的目录与清单不符（登记 $dir，清单推导 $expectedDir）"
                        )
                    }
                    InstalledPack(
                        dir = dir,
                        installedAt = item.optLong("installedAt", 0L),
                        manifest = manifest
                    )
                }
            } ?: throw PackFormatException("资源包登记表缺少包列表")
            if (packs.distinctBy { it.packId }.size != packs.size) {
                throw PackFormatException("资源包登记表中有重复的包标识")
            }
            val unrecovered = if (root.has("unrecovered")) {
                val errors = root.getJSONObject("unrecovered")
                errors.keys().asSequence().associate { raw ->
                    val dir = PackManifest.normalizePath(raw)
                    val parts = dir.split('/')
                    require(parts.size == 3 && PackType.fromWire(parts.first()) != null) { "待修复目录格式有误" }
                    dir to errors.getString(raw)
                }
            } else emptyMap()
            return PackRegistry(
                activeDictionary = root.optString("activeDictionary").trim().takeIf { it.isNotEmpty() },
                packs = packs,
                unrecovered = unrecovered
            )
        }
    }
}

/**
 * 词典文件解析链（方案 §3）：**活动包 → null（=内置）**。
 *
 * `filesDir/dictionary/` 那份既有拷贝不在这里出现：它只是内置 assets 的落盘副本，
 * 活动包存在时根本不该被创建（否则白占 58 MB）。包文件缺失时返回 null 让调用方
 * 回退内置 —— 离线优先意味着「包坏了也不能把查词弄哑」，宁可静默降级。
 */
object DictionarySource {
    fun resolve(registry: PackRegistry, packsRoot: File): File? =
        registry.activeDictionaryPack()?.dictionaryFile(packsRoot)
}

/**
 * 音频包解析链（M3）：包（只读，永不淘汰）优先于 `tts_cache`。
 *
 * 同一本书可能装了多个音色/引擎的包，[relativePath] 里含引擎与音色段，所以按序
 * 试到第一个命中的文件即可；都没命中返回 null，调用方继续走缓存/现场合成。
 *
 * 审查 6-8：加载时原来只判 `isFile && length > 0`，文件被截断/替换也照样播。
 * 现在**若 manifest 声明了该文件**，就额外校验实际大小与声明一致 —— 不命中即当作
 * 缺失、继续试下一个包（最终降级现场合成），不会把坏音频交出去。只校大小不校哈希：
 * 全量哈希会让每次取文件都变慢，逐文件哈希仍由手动「验证完整性」承担。
 */
object AudioPackSource {
    const val PAYLOAD_DIR = "audio"

    fun resolve(
        registry: PackRegistry,
        packsRoot: File,
        bookId: String,
        relativePath: String
    ): File? {
        val candidates = registry.ofType(PackType.AUDIO).filter { pack ->
            pack.manifest.audioPayload?.bookId == bookId
        }
        for (pack in candidates) {
            val payloadPath = "$PAYLOAD_DIR/$relativePath"
            val file = File(pack.root(packsRoot), payloadPath)
            if (!file.isFile || file.length() <= 0) continue
            val declared = pack.manifest.files.firstOrNull { it.path == payloadPath }?.bytes
            // declared < 0 = 清单没给字节数（旧包/合成夹具），此时保持原判据不误伤。
            if (declared != null && declared >= 0 && file.length() != declared) continue
            return file
        }
        return null
    }
}
