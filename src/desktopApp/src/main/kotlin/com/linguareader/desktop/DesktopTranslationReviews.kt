package com.linguareader.desktop

import com.linguareader.shared.alignment.CorpusReviewText
import com.linguareader.shared.alignment.CorpusReviewText.Selection
import com.linguareader.shared.alignment.ReviewedCorpusArchive
import com.linguareader.shared.translation.TranslationLookupResult
import com.linguareader.shared.translation.TranslationMatchLevel
import com.linguareader.shared.translation.TranslationMemory
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.util.UUID

internal enum class ReviewLevel { SENTENCE, PARAGRAPH, MISS }
internal enum class ReviewStatus { ACTIVE, NEEDS_REVIEW, UNDONE }
internal enum class ReviewMethod(val key: String) {
    PERSONAL("algorithm-assisted"), INDEPENDENT("independent-review")
}

internal data class ReviewEdition(val reference: String, val title: String, val sha256: String, val origin: String) {
    fun json() = JSONObject().put("reference", reference).put("title", title).put("textSha256", sha256).put("origin", origin)
    companion object {
        fun read(json: JSONObject) = ReviewEdition(json.getString("reference"), json.getString("title"), json.getString("textSha256"), json.getString("origin"))
    }
}

internal data class TranslationReview(
    val id: String,
    val sourceEdition: ReviewEdition,
    val targetEdition: ReviewEdition,
    val source: Selection,
    val target: Selection?,
    val level: ReviewLevel,
    val reviewer: String,
    val method: ReviewMethod,
    val basis: String,
    val time: String,
    val raw: JSONObject?,
    val undoneAt: String? = null
) {
    fun json() = JSONObject().put("id", id)
        .put("sourceEdition", sourceEdition.json()).put("targetEdition", targetEdition.json())
        .put("source", source.json()).put("target", target?.json() ?: JSONObject.NULL)
        .put("level", level.name).put("reviewer", reviewer).put("method", method.key).put("basis", basis)
        .put("reviewedAt", time).put("rawCandidate", raw ?: JSONObject.NULL)
        .put("independentAttested", method == ReviewMethod.INDEPENDENT)
        .put("undoneAt", undoneAt ?: JSONObject.NULL)

    companion object {
        fun read(json: JSONObject) = TranslationReview(
            json.getString("id"), ReviewEdition.read(json.getJSONObject("sourceEdition")),
            ReviewEdition.read(json.getJSONObject("targetEdition")), json.getJSONObject("source").selection(),
            json.optJSONObject("target")?.selection(), ReviewLevel.valueOf(json.getString("level")),
            json.getString("reviewer"), ReviewMethod.entries.single { it.key == json.getString("method") },
            json.getString("basis"), json.getString("reviewedAt"), json.optJSONObject("rawCandidate"),
            if (json.isNull("undoneAt")) null else json.getString("undoneAt")
        )
    }
}

private fun Selection.json() = JSONObject().put("first", first).put("count", count).put("text", text)
private fun JSONObject.selection() = Selection(getInt("first"), getInt("count"), getString("text"))

internal data class TranslationReviewRequest(
    val sourceFirst: Int,
    val sourceLast: Int,
    val targetFirst: Int?,
    val targetLast: Int?,
    val level: ReviewLevel,
    val reviewer: String,
    val basis: String,
    val independentAttested: Boolean = false
)

internal class TranslationReviewCorpus(
    val source: CorpusReviewText,
    val target: CorpusReviewText,
    val sourceEdition: ReviewEdition,
    val targetEdition: ReviewEdition
) {
    fun status(review: TranslationReview): ReviewStatus {
        if (review.undoneAt != null) return ReviewStatus.UNDONE
        if (review.sourceEdition != sourceEdition || review.targetEdition != targetEdition) return ReviewStatus.NEEDS_REVIEW
        val sourceMatch = source.locate(review.source.text)
        val targetMatch = review.target?.let { target.locate(it.text, review.level == ReviewLevel.PARAGRAPH) }
        return if (sourceMatch == review.source && targetMatch == review.target) ReviewStatus.ACTIVE
        else ReviewStatus.NEEDS_REVIEW
    }

    fun create(request: TranslationReviewRequest, method: ReviewMethod, candidate: JSONObject?): TranslationReview {
        require(request.reviewer.isNotBlank()) { "请输入审核人" }
        require(method != ReviewMethod.INDEPENDENT ||
            (request.independentAttested && request.basis.isNotBlank() && candidate == null)) {
            "独立审核须声明未参照算法结果，并填写审核依据"
        }
        val en = source.select(request.sourceFirst, request.sourceLast)
        val zh = when (request.level) {
            ReviewLevel.MISS -> null
            ReviewLevel.PARAGRAPH -> target.paragraph(requireNotNull(request.targetFirst))
            ReviewLevel.SENTENCE -> target.select(requireNotNull(request.targetFirst), requireNotNull(request.targetLast))
        }
        return TranslationReview(UUID.randomUUID().toString(), sourceEdition, targetEdition, en, zh, request.level,
            request.reviewer.trim(), method, request.basis.trim(), Instant.now().toString(), candidate)
    }

    fun overlay(history: List<TranslationReview>, memory: TranslationMemory, chapter: Int, sentence: String, paragraph: String):
        TranslationLookupResult? {
        val position = source.chapterOccurrences(chapter, sentence, paragraph).singleOrNull() ?: return null
        val applicable = history.filter { position in it.source.indices && status(it) == ReviewStatus.ACTIVE }
        val review = applicable.lastOrNull { it.method == ReviewMethod.PERSONAL } ?: applicable.lastOrNull() ?: return null
        val zh = review.target
        return TranslationLookupResult(
            memory.translationTitle, review.source.text, zh?.text.orEmpty(),
            zh?.let { target.paragraph(it.first).text }.orEmpty(),
            if (review.level == ReviewLevel.PARAGRAPH) TranslationMatchLevel.PARAGRAPH else TranslationMatchLevel.SENTENCE,
            1f, englishParagraph = source.paragraph(position).text, manuallyReviewed = true
        )
    }
}

internal object TranslationReviewExport {
    fun write(destination: File, corpus: TranslationReviewCorpus, history: List<TranslationReview>) {
        val approved = history.filter { it.method == ReviewMethod.INDEPENDENT && corpus.status(it) == ReviewStatus.ACTIVE }
        require(approved.all { it.basis.isNotBlank() && it.reviewer.isNotBlank() && it.raw == null }) { "独立审核依据不完整" }
        ReviewedCorpusArchive.write(destination, corpus.source, corpus.target, corpus.sourceEdition.json(),
            corpus.targetEdition.json(), approved.map {
                ReviewedCorpusArchive.Sample(it.source, it.target, it.level.name, it.reviewer, it.json())
            })
    }
}
