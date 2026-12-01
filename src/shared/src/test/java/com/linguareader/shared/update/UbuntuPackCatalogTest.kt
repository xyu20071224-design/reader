package com.linguareader.shared.update

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class UbuntuPackCatalogTest {
    private val sha = "a1".repeat(32)
    private fun sample(): JSONObject = JSONObject("""{
        "formatVersion":1,"packs":[{
          "packId":"ecdict","version":"1.0.0","type":"dictionary",
          "name":"ecdict-1.0.0.lrpack","minAppVersion":1,"bytes":26738571,
          "sha256":"$sha","urls":["${UbuntuPackCatalog.ORIGIN}/packs/files/$sha/ecdict-1.0.0.lrpack"]
        }],"publishedVersions":{},"updatedAt":"2026-11-25T07:54:06Z"
    }""")

    @Test fun parsesApprovedContentAddressedPackAndCompatibility() {
        val body = sample().toString()
        val pack = UbuntuPackCatalog.parse(body, 1).single()
        assertEquals("ecdict-1.0.0.lrpack", pack.name)
        assertEquals(26738571L, pack.bytes)
        assertEquals(sha, pack.sha256)
        assertEquals(GitHubReleaseParser.PackSource.APPROVED_UBUNTU_CATALOG, pack.source)
        val newer = sample().apply { getJSONArray("packs").getJSONObject(0).put("minAppVersion", 2) }
        assertTrue(UbuntuPackCatalog.parse(newer.toString(), 1).isEmpty())
    }

    @Test fun rejectsNonHttpsForeignOriginsAndNonContentAddressedUrls() {
        val valid = "${UbuntuPackCatalog.ORIGIN}/packs/files/$sha/ecdict-1.0.0.lrpack"
        for (url in listOf(valid.replace("https:", "http:"), valid.replace(":25447", ":25080"),
            valid.replace("62.234.28.97", "evil.example"), valid.replace("/packs/files/", "/packs/"),
            valid.replace(sha, "b".repeat(64)), valid + "?token=x", valid + "#fragment",
            valid.replace("ecdict-1.0.0.lrpack", "%2fecdict-1.0.0.lrpack"))) {
            val body = sample().apply { getJSONArray("packs").getJSONObject(0).getJSONArray("urls").put(0, url) }
            rejects(body)
        }
    }

    @Test fun rejectsMalformedDigestsSizesVersionsNamesAndTypes() {
        for ((key, value) in listOf(
            "sha256" to "", "sha256" to "g".repeat(64), "bytes" to 0, "bytes" to -1,
            "bytes" to "26738571", "bytes" to 2_147_483_648L, "bytes" to 12.5,
            "name" to "../ecdict.lrpack", "packId" to "../other", "version" to "../1",
            "minAppVersion" to 0, "minAppVersion" to "1", "type" to "executable")) {
            val body = sample().apply { getJSONArray("packs").getJSONObject(0).put(key, value) }
            rejects(body)
        }
    }

    @Test fun rejectsMissingSchemaDuplicateAssetsAndOversizeCatalog() {
        rejects(sample().apply { remove("formatVersion") })
        rejects(sample().apply { put("formatVersion", 2) })
        rejects(sample().apply { getJSONArray("packs").put(getJSONArray("packs").getJSONObject(0)) })
        rejects(sample().apply { getJSONArray("packs").getJSONObject(0).remove("sha256") })
        val tooLarge = sample().apply { put("unused", "x".repeat(UbuntuPackCatalog.MAX_CATALOG_BYTES)) }
        rejects(tooLarge)
    }

    private fun rejects(body: JSONObject) {
        try { UbuntuPackCatalog.parse(body.toString(), 100); fail("unsafe catalog accepted: $body") }
        catch (_: IllegalArgumentException) { }
        catch (_: org.json.JSONException) { }
        catch (_: IllegalStateException) { }
    }
}
