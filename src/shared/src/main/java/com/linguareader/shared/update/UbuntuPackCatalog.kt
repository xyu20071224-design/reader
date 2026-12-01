package com.linguareader.shared.update

import com.linguareader.shared.packs.PackLimits
import com.linguareader.shared.packs.PackType
import com.linguareader.shared.packs.RemotePack
import org.json.JSONObject

/** Explicitly approved HTTPS publisher. No user supplied catalog/mirror URL is accepted. */
object UbuntuPackCatalog {
    const val ORIGIN = "https://62.234.28.97:25447"
    const val ENDPOINT = "$ORIGIN/packs/index.json"
    const val RELEASE_BASE = "$ORIGIN/releases"
    const val MAX_CATALOG_BYTES = 1024 * 1024
    private val safeName = Regex("[A-Za-z0-9][A-Za-z0-9._+-]{0,170}\\.lrpack")
    private val digest = Regex("[0-9a-f]{64}")

    fun isAssetUrl(url: String, sha256: String, name: String): Boolean =
        digest.matches(sha256) && safeName.matches(name) &&
            url == "$ORIGIN/packs/files/$sha256/$name"

    fun parse(body: String, appVersionCode: Int): List<GitHubReleaseParser.PackAsset> =
        parsePacks(body, appVersionCode).map { pack ->
            GitHubReleaseParser.PackAsset(pack.name, pack.downloadUrl, pack.bytes, pack.sha256,
                GitHubReleaseParser.PackSource.APPROVED_UBUNTU_CATALOG)
        }

    fun validate(pack: RemotePack) {
        require(pack.packId?.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")) == true) { "无效资源标识" }
        require(pack.version?.matches(Regex("[0-9][A-Za-z0-9._+-]{0,63}")) == true) { "无效资源版本" }
        val type = requireNotNull(pack.type) { "无效资源类型" }
        require(pack.bytes in 1..PackLimits.of(type).maxSourceBytes) { "无效资源大小" }
        require(pack.minAppVersion >= 1) { "无效最低应用版本" }
        require(pack.mirrors.isEmpty() && isAssetUrl(pack.downloadUrl, pack.sha256.orEmpty(), pack.name)) {
            "资源地址或摘要不符合已批准的内容寻址规则"
        }
    }

    fun parsePacks(body: String, appVersionCode: Int): List<RemotePack> {
        require(body.toByteArray(Charsets.UTF_8).size <= MAX_CATALOG_BYTES) { "资源目录过大" }
        val root = JSONObject(body)
        require(integer(root, "formatVersion") == 1L) { "不支持的资源目录版本" }
        val entries = root.getJSONArray("packs")
        require(entries.length() <= 128) { "资源目录条目过多" }
        val names = mutableSetOf<String>()
        val identities = mutableSetOf<String>()
        val result = mutableListOf<RemotePack>()
        for (index in 0 until entries.length()) {
            val entry = entries.getJSONObject(index)
            val packId = entry.getString("packId")
            val version = entry.getString("version")
            val wireType = entry.getString("type")
            val type = PackType.fromWire(wireType) ?: error("无效资源类型")
            require(wireType == type.wire) { "资源类型必须使用标准 wire 值" }
            val name = entry.getString("name")
            val bytes = integer(entry, "bytes")
            val sha256 = entry.getString("sha256")
            val minimum = integer(entry, "minAppVersion")
            require(minimum in 1..Int.MAX_VALUE.toLong()) { "无效最低应用版本" }
            require(names.add(name) && identities.add("$packId@$version")) { "资源目录存在重复资产" }
            val urls = entry.getJSONArray("urls")
            require(urls.length() == 1) { "资源目录必须指定一个已批准的 HTTPS 地址" }
            val url = urls.getString(0)
            val pack = RemotePack(name, url, bytes, sha256, packId = packId, version = version,
                type = type, minAppVersion = minimum.toInt())
            validate(pack)
            if (minimum <= appVersionCode) result += pack
        }
        return result
    }

    private fun integer(json: JSONObject, key: String): Long {
        val value = json.get(key)
        require(value is Int || value is Long) { "资源目录字段 $key 必须是整数" }
        return (value as Number).toLong()
    }
}
