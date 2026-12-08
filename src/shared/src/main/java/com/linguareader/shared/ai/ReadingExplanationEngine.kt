package com.linguareader.shared.ai

import org.json.JSONArray
import org.json.JSONObject

/**
 * One explicit request, one existing provider call, one locally checked result.
 * This class owns no network settings, cache, book profile or mutable reader state.
 */
class ReadingExplanationEngine(private val client: AiChatClient) {
    suspend fun generate(request: ReadingExplanationRequest): ReadingExplanationResult {
        val sources = evidence(request)
        val user = userPrompt(request, sources)
        val answer = if (client is AiReadingExplanationChatClient) {
            client.explainReadingPassage(SYSTEM_PROMPT, user)
        } else {
            client.chatJson(SYSTEM_PROMPT, user)
        }
        val rawItems = answer.optJSONArray("items")
            ?: throw AiRequestException("AI 未返回完整的逐条解释")
        val gaps = mutableListOf<String>()
        val rawGaps = answer.optJSONArray("gaps")
        if (rawGaps != null) {
            for (index in 0 until rawGaps.length()) {
                val code = rawGaps.opt(index) as? String ?: continue
                if (code.isNotBlank()) gaps += gapMessage(code, request.domain)
            }
        }
        val byId = sources.associateBy { it.id }
        val seenIds = mutableSetOf<String>()
        val items = mutableListOf<ReadingExplanationItem>()
        for (index in 0 until rawItems.length()) {
            val raw = rawItems.optJSONObject(index)
            val checked = if (raw == null) null else checkedItem(raw, request, byId)
            if (checked == null || !seenIds.add(checked.id)) {
                gaps += "第 ${index + 1} 条未通过完整性、归属、引用或本次推论授权校验，已隐藏。"
            } else {
                items += checked
            }
        }
        if (items.isEmpty()) gaps += "没有可验证的解释；请补充相关原文或指定注本后重试。"
        val citedIds = items.flatMap { it.citations }.mapTo(HashSet()) { it.sourceId }
        sources.filter { source ->
            val externalWork = source.id != SELECTION_SOURCE_ID &&
                (source.workId.isBlank() || source.workId != request.anchor.bookId)
            source.id in citedIds && (source.kind != ReadingExplanationAttribution.ORIGINAL || externalWork) &&
                (source.author.isBlank() || source.version.isBlank())
        }.distinctBy { it.workId.ifBlank { it.id } }.forEach { source ->
            val missing = buildList {
                if (source.author.isBlank()) add("署名")
                if (source.version.isBlank()) add("版本或定位")
            }.joinToString("、")
            gaps += "《${source.title}》缺少${missing}，引用时请核对材料来历。"
        }
        return result(request, sources, items, gaps.distinct(), generatedByAi = true)
    }

    private fun checkedItem(
        raw: JSONObject,
        request: ReadingExplanationRequest,
        sources: Map<String, ReadingExplanationSource>
    ): ReadingExplanationItem? {
        // Required text is never coerced from a number, array, null or missing property.
        val required = listOf("id", "title", "attribution", "short", "medium", "detailed")
        if (required.any { (raw.opt(it) as? String).isNullOrBlank() }) return null
        val item = try {
            ReadingExplanationItem.fromJson(raw)
        } catch (_: Exception) {
            return null
        }
        if (item.attribution !in ATTRIBUTIONS) return null
        // Validate every citation; silently discarding a bad citation could leave an unsupported claim.
        val citations = item.citations
        if (citations.any { it.quote.isBlank() || sources[it.sourceId]?.text?.contains(it.quote) != true }) return null
        val cited = citations.map { sources.getValue(it.sourceId) }
        if (cited.isEmpty()) return null
        if (item.attribution == ReadingExplanationAttribution.ORIGINAL &&
            cited.any { it.kind != ReadingExplanationAttribution.ORIGINAL }) return null
        if (item.attribution == ReadingExplanationAttribution.INTERPRETER &&
            cited.none { it.kind == ReadingExplanationAttribution.INTERPRETER }) return null
        // A bibliography's role is independent of this explanation's role: an imported
        // commentator may provide background about a concept without speaking for the author.
        if (item.crossTextInference && item.attribution != ReadingExplanationAttribution.AI_INFERENCE) return null
        // Unknown external work IDs are conservative: they cannot bypass the request's permission.
        val crossesTexts = item.crossTextInference ||
            (item.attribution == ReadingExplanationAttribution.AI_INFERENCE && cited.any {
                it.id != SELECTION_SOURCE_ID && (it.workId.isBlank() || it.workId != request.anchor.bookId)
            })
        if (request.domain == ReadingExplanationDomain.PHILOSOPHY &&
            item.attribution == ReadingExplanationAttribution.AI_INFERENCE &&
            !request.allowPhilosophicalInference) return null
        val inference = item.attribution == ReadingExplanationAttribution.AI_INFERENCE
        if (inference && (item.uncertainty.isBlank() || item.inferenceStep.isBlank())) return null
        // Attribution names come from the supplied archive, never a model-invented scholar.
        val attributedTo = when (item.attribution) {
            ReadingExplanationAttribution.AI_INFERENCE -> "AI 推论（非作者或解释者原意）"
            ReadingExplanationAttribution.BACKGROUND -> sourceLabels(cited)
            else -> sourceLabels(cited.filter { it.kind == item.attribution })
        }
        return item.copy(
            attributedTo = attributedTo,
            scope = SCOPE,
            citations = citations.distinct(),
            crossTextInference = crossesTexts,
            uncertainty = if (inference) "推论跨出步骤：${item.inferenceStep}\n${item.uncertainty}" else item.uncertainty
        )
    }

    companion object {
        const val SELECTION_SOURCE_ID = "selection"
        private const val SCOPE = "仅解释本次固定选区；不将局部材料泛化为作者的完整立场。"
        private val GAP_MESSAGES = mapOf(
            "missing_source" to "缺少能直接支持这处解释的原典或注本。",
            "missing_context" to "现有上下文不足以确定本句所指，可补充相邻篇章。",
            "missing_gloss" to "尚缺能辨别此处字义或断句的注本；原文和制度旁证只能支持暂释。",
            "unclear_attitude" to "材料记载了作者的反应，仍缺少能判定其态度的直接表述。",
            "later_argument_needed" to "选段留下的进一步结论，须在作者后续论证中另行核对。",
            "uncertain_provenance" to "材料的署名、版本或定位待核实。",
            "conflicting_readings" to "所给材料中有不同读法，现有证据不足以裁定。",
            "ambiguous_text" to "此处的断句、指代或术语含义仍有歧义。"
        )
        private fun gapMessage(code: String, domain: String): String = when {
            code == "missing_gloss" && domain == ReadingExplanationDomain.PHILOSOPHY ->
                "尚缺能澄清此处原文语法、术语或译法的材料；相关译解仍待核对。"
            else -> GAP_MESSAGES[code] ?: "材料仍有缺口，可补充针对本段的资料后再试。"
        }
        private val ATTRIBUTIONS = setOf(
            ReadingExplanationAttribution.ORIGINAL, ReadingExplanationAttribution.INTERPRETER,
            ReadingExplanationAttribution.BACKGROUND, ReadingExplanationAttribution.AI_INFERENCE
        )

        /** Offline output contains exact excerpts, never a fabricated local AI explanation. */
        fun offline(
            request: ReadingExplanationRequest,
            reason: String = "AI 未启用；仅展示原文证据，尚未生成解释。"
        ): ReadingExplanationResult {
            val sources = evidence(request)
            val items = sources.mapIndexed { index, source ->
                ReadingExplanationItem(
                    id = "evidence-$index", title = source.title,
                    attribution = source.kind, attributedTo = sourceLabel(source),
                    short = source.text, medium = source.text, detailed = source.text,
                    citations = listOf(ReadingExplanationCitation(source.id, source.text)),
                    scope = SCOPE, uncertainty = "仅原文摘录，未生成 AI 解释。"
                )
            }
            return result(request, sources, items, listOf(reason, "仅原文摘录，未生成 AI 解释；可重新生成。"), false)
        }

        private fun evidence(request: ReadingExplanationRequest): List<ReadingExplanationSource> {
            require(request.anchor.originalText.isNotBlank()) { "解释选区不能为空" }
            require(request.domain in setOf(ReadingExplanationDomain.CLASSICAL, ReadingExplanationDomain.PHILOSOPHY)) {
                "不支持的解释领域"
            }
            require(request.materialPolicy in setOf(ReadingExplanationPolicy.MATERIALS_ONLY, ReadingExplanationPolicy.MATERIALS_FIRST)) {
                "不支持的材料范围"
            }
            require(request.sources.none { it.id == SELECTION_SOURCE_ID }) { "selection 为选区保留来源 ID" }
            require(request.sources.map { it.id }.distinct().size == request.sources.size) { "材料来源 ID 重复" }
            require(request.sources.all { it.id.isNotBlank() && it.text.isNotBlank() &&
                it.kind in ATTRIBUTIONS - ReadingExplanationAttribution.AI_INFERENCE }) { "材料来源缺少内容或可靠角色" }
            val selected = ReadingExplanationSource(
                id = SELECTION_SOURCE_ID, title = request.bookTitle.ifBlank { "当前选区" },
                author = request.bookAuthor, text = request.anchor.originalText,
                workId = request.anchor.bookId, location = buildString {
                    if (request.anchor.chapterIndex >= 0) append("chapter:${request.anchor.chapterIndex}")
                    if (request.anchor.paragraphIndex >= 0) append(" paragraph:${request.anchor.paragraphIndex}")
                    if (request.anchor.startOffset >= 0 && request.anchor.endOffset >= request.anchor.startOffset) {
                        append(" offsets:${request.anchor.startOffset}-${request.anchor.endOffset}")
                    }
                }, priority = Int.MAX_VALUE
            )
            val allowed = request.sources.filter { source ->
                request.materialPolicy == ReadingExplanationPolicy.MATERIALS_FIRST || source.selectedByUser ||
                    (source.kind == ReadingExplanationAttribution.ORIGINAL && request.anchor.bookId.isNotBlank() &&
                        source.workId == request.anchor.bookId)
            }.sortedWith(compareByDescending<ReadingExplanationSource> { it.selectedByUser }.thenByDescending { it.priority })
            return listOf(selected) + allowed
        }

        private fun result(
            request: ReadingExplanationRequest,
            sources: List<ReadingExplanationSource>,
            items: List<ReadingExplanationItem>,
            gaps: List<String>,
            generatedByAi: Boolean
        ) = ReadingExplanationResult(
            anchor = request.anchor, question = request.question, domain = request.domain,
            items = items, gaps = gaps, scope = SCOPE, materialPolicy = request.materialPolicy,
            allowPhilosophicalInference = request.allowPhilosophicalInference,
            sources = sources, generatedByAi = generatedByAi
        )

        private fun sourceLabel(source: ReadingExplanationSource): String =
            listOf(source.author, source.title, source.version).filter(String::isNotBlank).joinToString(" · ")

        private fun sourceLabels(sources: List<ReadingExplanationSource>): String =
            sources.map(::sourceLabel).distinct().joinToString("；")

        private fun userPrompt(request: ReadingExplanationRequest, sources: List<ReadingExplanationSource>): String =
            JSONObject().put("domain", request.domain).put("question", request.question)
                .put("anchor", request.anchor.toJson()).put("scope", SCOPE)
                .put("materialPolicy", request.materialPolicy)
                .put("allowPhilosophicalInference", request.allowPhilosophicalInference)
                .put("evidenceSources", JSONArray().apply { sources.forEach { put(it.toJson()) } })
                .put("contextOnlyNotEvidence", request.bookContext)
                .put("previousQuestionsOnlyNotEvidence", JSONArray(request.previousQuestions)).toString()

        private val SYSTEM_PROMPT: String by lazy {
            checkNotNull(ReadingExplanationEngine::class.java.getResourceAsStream(
                "/com/linguareader/shared/ai/reading-explanation-system.txt"
            )) { "Reading explanation system prompt resource is missing" }
                .bufferedReader(Charsets.UTF_8).use { it.readText() }.trimEnd()
        }
    }
}
