package com.linguareader.shared.ai

import org.json.JSONArray
import org.json.JSONObject

object ReadingExplanationDomain {
    const val CLASSICAL = "classical"
    const val PHILOSOPHY = "philosophy"
}

object ReadingExplanationPolicy {
    const val MATERIALS_ONLY = "materials_only"
    const val MATERIALS_FIRST = "materials_first"
}

object ReadingExplanationAttribution {
    const val ORIGINAL = "original"
    const val INTERPRETER = "interpreter"
    const val BACKGROUND = "background"
    const val AI_INFERENCE = "ai_inference"
}

/** A selection remains independent of the reader's later navigation. -1 means unknown. */
data class ReadingExplanationAnchor(
    val bookId: String,
    val chapterIndex: Int,
    val paragraphIndex: Int = -1,
    val startOffset: Int = -1,
    val endOffset: Int = -1,
    val originalText: String
) {
    fun toJson(): JSONObject = JSONObject().put("bookId", bookId)
        .put("chapterIndex", chapterIndex).put("paragraphIndex", paragraphIndex)
        .put("startOffset", startOffset).put("endOffset", endOffset).put("originalText", originalText)

    companion object {
        fun fromJson(json: JSONObject) = ReadingExplanationAnchor(
            bookId = json.optString("bookId"), chapterIndex = json.optInt("chapterIndex", -1),
            paragraphIndex = json.optInt("paragraphIndex", -1), startOffset = json.optInt("startOffset", -1),
            endOffset = json.optInt("endOffset", -1), originalText = json.optString("originalText")
        )
    }
}

/** Immutable evidence snapshot. Selection/priority is independent of the source's role. */
data class ReadingExplanationSource(
    val id: String,
    val title: String,
    val text: String,
    val kind: String = ReadingExplanationAttribution.ORIGINAL,
    val author: String = "",
    val version: String = "",
    val location: String = "",
    val workId: String = "",
    val priority: Int = 0,
    val selectedByUser: Boolean = true
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("title", title).put("text", text)
        .put("kind", kind).put("author", author).put("version", version).put("location", location)
        .put("workId", workId).put("priority", priority).put("selectedByUser", selectedByUser)

    companion object {
        fun fromJson(json: JSONObject) = ReadingExplanationSource(
            id = json.optString("id"), title = json.optString("title"), text = json.optString("text"),
            kind = json.optString("kind", ReadingExplanationAttribution.ORIGINAL),
            author = json.optString("author"), version = json.optString("version"),
            location = json.optString("location"), workId = json.optString("workId"),
            priority = json.optInt("priority"), selectedByUser = json.optBoolean("selectedByUser", true)
        )
    }
}

data class ReadingExplanationCitation(val sourceId: String, val quote: String) {
    fun toJson(): JSONObject = JSONObject().put("sourceId", sourceId).put("quote", quote)

    companion object {
        fun fromJson(json: JSONObject) = ReadingExplanationCitation(json.optString("sourceId"), json.optString("quote"))
    }
}

/** All three levels are generated together. Expanding a saved item never requires a new call. */
data class ReadingExplanationItem(
    val id: String,
    val title: String,
    val attribution: String,
    val attributedTo: String,
    val short: String,
    val medium: String,
    val detailed: String,
    val citations: List<ReadingExplanationCitation> = emptyList(),
    val scope: String = "",
    val uncertainty: String = "",
    val crossTextInference: Boolean = false,
    val inferenceStep: String = ""
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("title", title)
        .put("attribution", attribution).put("attributedTo", attributedTo)
        .put("short", short).put("medium", medium).put("detailed", detailed)
        .put("citations", JSONArray().apply { citations.forEach { put(it.toJson()) } })
        .put("scope", scope).put("uncertainty", uncertainty).put("crossTextInference", crossTextInference)
        .put("inferenceStep", inferenceStep)

    companion object {
        fun fromJson(json: JSONObject) = ReadingExplanationItem(
            id = json.optString("id"), title = json.optString("title"),
            attribution = json.optString("attribution"), attributedTo = json.optString("attributedTo"),
            short = json.optString("short"), medium = json.optString("medium"), detailed = json.optString("detailed"),
            citations = explanationObjects(json, "citations").map(ReadingExplanationCitation::fromJson),
            scope = json.optString("scope"), uncertainty = json.optString("uncertainty"),
            crossTextInference = json.optBoolean("crossTextInference"), inferenceStep = json.optString("inferenceStep")
        )
    }
}

data class ReadingExplanationRequest(
    val anchor: ReadingExplanationAnchor,
    val domain: String = ReadingExplanationDomain.CLASSICAL,
    val question: String = "",
    val sources: List<ReadingExplanationSource> = emptyList(),
    val materialPolicy: String = ReadingExplanationPolicy.MATERIALS_ONLY,
    /** Per-request permission. Never copied implicitly from history or book context. */
    val allowPhilosophicalInference: Boolean = false,
    val bookContext: String = "",
    val previousQuestions: List<String> = emptyList(),
    val bookTitle: String = "",
    val bookAuthor: String = ""
) {
    fun toJson(): JSONObject = JSONObject().put("anchor", anchor.toJson()).put("domain", domain)
        .put("question", question).put("sources", JSONArray().apply { sources.forEach { put(it.toJson()) } })
        .put("materialPolicy", materialPolicy).put("allowPhilosophicalInference", allowPhilosophicalInference)
        .put("bookContext", bookContext).put("previousQuestions", JSONArray(previousQuestions))
        .put("bookTitle", bookTitle).put("bookAuthor", bookAuthor)

    companion object {
        fun fromJson(json: JSONObject) = ReadingExplanationRequest(
            anchor = ReadingExplanationAnchor.fromJson(json.getJSONObject("anchor")),
            domain = json.optString("domain", ReadingExplanationDomain.CLASSICAL), question = json.optString("question"),
            sources = explanationObjects(json, "sources").map(ReadingExplanationSource::fromJson),
            materialPolicy = json.optString("materialPolicy", ReadingExplanationPolicy.MATERIALS_ONLY),
            allowPhilosophicalInference = json.optBoolean("allowPhilosophicalInference"),
            bookContext = json.optString("bookContext"), previousQuestions = explanationStrings(json, "previousQuestions"),
            bookTitle = json.optString("bookTitle"), bookAuthor = json.optString("bookAuthor")
        )
    }
}

data class ReadingExplanationResult(
    val anchor: ReadingExplanationAnchor,
    val question: String,
    val domain: String,
    val items: List<ReadingExplanationItem> = emptyList(),
    val gaps: List<String> = emptyList(),
    val scope: String = "",
    val materialPolicy: String = ReadingExplanationPolicy.MATERIALS_ONLY,
    val allowPhilosophicalInference: Boolean = false,
    val sources: List<ReadingExplanationSource> = emptyList(),
    val generatedByAi: Boolean = true
) {
    fun toJson(): JSONObject = JSONObject().put("schemaVersion", 1).put("anchor", anchor.toJson())
        .put("question", question).put("domain", domain)
        .put("items", JSONArray().apply { items.forEach { put(it.toJson()) } })
        .put("gaps", JSONArray(gaps)).put("scope", scope).put("materialPolicy", materialPolicy)
        .put("allowPhilosophicalInference", allowPhilosophicalInference)
        .put("generatedByAi", generatedByAi)
        .put("sources", JSONArray().apply { sources.forEach { put(it.toJson()) } })

    companion object {
        fun fromJson(json: JSONObject) = ReadingExplanationResult(
            anchor = ReadingExplanationAnchor.fromJson(json.getJSONObject("anchor")), question = json.optString("question"),
            domain = json.optString("domain", ReadingExplanationDomain.CLASSICAL),
            items = explanationObjects(json, "items").map(ReadingExplanationItem::fromJson),
            gaps = explanationStrings(json, "gaps"), scope = json.optString("scope"),
            materialPolicy = json.optString("materialPolicy", ReadingExplanationPolicy.MATERIALS_ONLY),
            allowPhilosophicalInference = json.optBoolean("allowPhilosophicalInference"),
            sources = explanationObjects(json, "sources").map(ReadingExplanationSource::fromJson),
            generatedByAi = json.optBoolean("generatedByAi", true)
        )
    }
}

private fun explanationObjects(json: JSONObject, key: String): List<JSONObject> {
    val array = json.optJSONArray(key) ?: return emptyList()
    return (0 until array.length()).map { array.getJSONObject(it) }
}

private fun explanationStrings(json: JSONObject, key: String): List<String> {
    val array = json.optJSONArray(key) ?: return emptyList()
    return (0 until array.length()).map { array.getString(it) }
}
