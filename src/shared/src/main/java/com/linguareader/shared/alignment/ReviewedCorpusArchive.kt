package com.linguareader.shared.alignment

import com.linguareader.shared.alignment.CorpusReviewText.Selection
import com.linguareader.shared.data.replaceFileAtomically
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * The existing evaluator consumes the complete excerpts in golden-samples.json and schema v1 corpus declarations.
 * The dictionary is an independent input supplied by the evaluation environment.
 */
object ReviewedCorpusArchive {
    data class Sample(val source: Selection, val target: Selection?, val level: String, val reviewer: String,
                      val metadata: JSONObject)
    fun write(destination: File, source: CorpusReviewText, target: CorpusReviewText, sourceEdition: JSONObject,
              targetEdition: JSONObject, approved: List<Sample>) {
        require(approved.any { it.target != null }) { "导出至少需要一条已定位且含译文的独立审核" }
        require(approved.all { sample ->
            sample.reviewer.isNotBlank() && sample.metadata.optString("method") == "independent-review" &&
                sample.metadata.optString("basis").isNotBlank() && sample.metadata.optString("reviewedAt").isNotBlank() &&
                sample.metadata.isNull("rawCandidate") && source.locate(sample.source.text) == sample.source &&
                when (sample.level) {
                    "MISS" -> sample.target == null
                    "SENTENCE", "PARAGRAPH" -> sample.target != null &&
                        target.locate(sample.target.text, sample.level == "PARAGRAPH") == sample.target
                    else -> false
                }
        }) { "独立审核依据不完整或不能唯一定位" }
        val en = source.chapters
        val zh = target.chapters
        require(en.any { chapter -> chapter.paragraphs.any { p -> p.any { it in 'a'..'z' || it in 'A'..'Z' } } } &&
            zh.any { chapter -> chapter.paragraphs.any { p -> p.any { it in '\u4E00'..'\u9FFF' } } }) { "语料须含英文原文及中文译文" }

        // The manifest loader additionally requires normalized source excerpts to be unique.
        val keys = approved.map { matchText(it.source.text) }
        require(keys.none(String::isBlank) && keys.distinct().size == keys.size &&
            approved.all { it.target == null || matchText(it.target.text).isNotBlank() }) { "审核原文有重复或空定位" }
        approved.forEachIndexed { index, review ->
            require(approved.drop(index + 1).none { other -> review.source.indices.any { it in other.source.indices } }) {
                "独立审核跨度重叠，请撤销其中一条"
            }
        }
        val golden = JSONObject().put("samples", JSONArray(approved.map { review ->
            JSONObject().put("en", review.source.text).put("verdict", "reviewed")
                .put("approved", JSONObject().put("level", review.level).apply {
                    review.target?.let { put("zh", it.text) }
                }).put("review", review.metadata)
        }))
        val version = hash((source.version + target.version).toByteArray())
        val output = destination.absoluteFile
        val temporary = Files.createTempFile(output.parentFile.toPath(), ".review-export-", ".tmp").toFile()
        try {
            ZipOutputStream(temporary.outputStream().buffered()).use { zip ->
                val goldenFile = zip.writeJson("golden-samples.json", golden).put("version", "1")
                    .put("method", "independent-review")
                    .put("approvedBy", approved.map { it.reviewer }.distinct().joinToString(", "))
                    .put("corpusVersion", version).put("sourceTextSha256", source.version)
                    .put("targetTextSha256", target.version)
                val declaration = JSONObject().put("version", version)
                    .put("source", zip.side(sourceEdition, source.version, "en", en))
                    .put("target", zip.side(targetEdition, target.version, "zh", zh)).put("golden", goldenFile)
                zip.writeJson("corpus-manifest.json", JSONObject().put("schemaVersion", 1)
                    .put("corpora", JSONObject().put("lotr", declaration)))
            }
            replaceFileAtomically(temporary, output)
        } finally {
            temporary.delete()
        }
    }

    private fun ZipOutputStream.side(edition: JSONObject, version: String, language: String, chapters: List<AlignmentChapter>) =
        JSONObject().put("language", language).put("version", version).put("edition", edition)
            .put("textSha256", version).put("paragraphCount", chapters.sumOf { it.paragraphs.size })
            .put("sentenceCount", corpusSentenceCount(chapters))
            .put("chapters", JSONArray(chapters.mapIndexed { index, chapter ->
                writeJson("$language/${index + 1}.json", JSONObject().put("paragraphs", JSONArray(chapter.paragraphs)))
                    .put("id", "$language-${index + 1}").put("title", chapter.title).put("format", "paragraphs-json")
                    .put("paragraphCount", chapter.paragraphs.size).put("sentenceCount", corpusSentenceCount(listOf(chapter)))
            }))

    private fun ZipOutputStream.writeJson(path: String, json: JSONObject): JSONObject {
        val bytes = json.toString().toByteArray(Charsets.UTF_8)
        putNextEntry(ZipEntry(path))
        write(bytes)
        closeEntry()
        return JSONObject().put("path", path).put("sha256", hash(bytes))
    }

    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private fun matchText(text: String) = text.lowercase().filter {
        it in 'a'..'z' || it in '0'..'9' || it in '\u4E00'..'\u9FFF'
    }
}

