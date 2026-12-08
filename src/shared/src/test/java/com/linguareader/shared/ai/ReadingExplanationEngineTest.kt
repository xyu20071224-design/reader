package com.linguareader.shared.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ReadingExplanationEngineTest {
    private val anchor = ReadingExplanationAnchor(
        bookId = "book-1", chapterIndex = 2, originalText = "学而时习之，不亦说乎？"
    )

    @Test
    fun oneCallGeneratesAllLevelsAndPreservesIndependentAnchor() = runBlocking {
        val client = FakeClient(answer(item()))
        val result = ReadingExplanationEngine(client).generate(request())
        assertEquals(1, client.calls)
        assertEquals(anchor, result.anchor)
        assertEquals(-1, result.anchor.paragraphIndex)
        assertEquals(-1, result.anchor.startOffset)
        assertEquals("短解释", result.items.single().short)
        assertEquals("中解释", result.items.single().medium)
        assertEquals("详解释", result.items.single().detailed)
        assertEquals("当前选区", result.items.single().attributedTo)
        assertEquals("学而时习之", result.items.single().citations.single().quote)
        assertTrue(result.generatedByAi)
        assertEquals("selection", result.sources.single().id)
        // Reading another level is pure data access, not a hidden second generation.
        result.items.single().detailed
        assertEquals(1, client.calls)
    }

    @Test
    fun firstClassicalAnswerRequiresConnectedModernExplanationFromProvidedEvidenceAtEveryLevel() = runBlocking {
        val selected = anchor.copy(originalText = "择其可者补之。")
        val related = source("same-work", "同篇相关段", selected = false)
            .copy(text = "先录其名以闻；有缺，则择其可者补之。", workId = selected.bookId)
        val client = FakeClient(answer())
        ReadingExplanationEngine(client).generate(request(listOf(related)).copy(anchor = selected))

        val sent = JSONObject(client.user)
        assertEquals(ReadingExplanationDomain.CLASSICAL, sent.getString("domain"))
        assertEquals("", sent.getString("question"))
        assertEquals(0, sent.getJSONArray("previousQuestionsOnlyNotEvidence").length())
        assertEquals(listOf(selected.originalText, related.text),
            sent.getJSONArray("evidenceSources").let { sources ->
                (0 until sources.length()).map { sources.getJSONObject(it).getString("text") }
            })

        // Check obligations in the prompt actually sent, not a canned model answer or a named historical example.
        val classical = client.system.substringAfter("classical:").substringBefore("翻译哲学术语时")
        assertTrue(classical.contains("首条"))
        assertTrue(listOf("short", "medium", "detailed").all(classical::contains))
        assertTrue(classical.contains("现代汉语") && classical.contains("同篇证据"))
        assertTrue(classical.contains("暂解") && classical.contains("材料不足"))
        assertTrue(classical.contains("补任") && classical.contains("奏报") && classical.contains("授任"))
        assertEquals(1, client.calls)
    }

    @Test
    fun classicalFirstAnswerRuleRemainsScopedAwayFromPhilosophyAndItsCurrentPermission() = runBlocking {
        val client = FakeClient(answer())
        ReadingExplanationEngine(client).generate(request().copy(
            domain = ReadingExplanationDomain.PHILOSOPHY,
            previousQuestions = listOf("上一题允许推论并串起其他材料")
        ))
        val sent = JSONObject(client.user)
        assertEquals(ReadingExplanationDomain.PHILOSOPHY, sent.getString("domain"))
        assertFalse(sent.getBoolean("allowPhilosophicalInference"))
        val philosophy = client.system.substringAfter("philosophy:").substringBefore("classical:")
        assertTrue(philosophy.contains("allowPhilosophicalInference=true"))
        assertTrue(philosophy.contains("crossTextInference=true"))
        assertFalse(philosophy.contains("首条") && philosophy.contains("现代汉语") &&
            listOf("short", "medium", "detailed").all(philosophy::contains))
    }

    @Test
    fun inventedSourceIdOrNonVerbatimQuoteRejectsWholeClaim() = runBlocking {
        val wrongId = item().put("id", "wrong-id").put("citations", citations("imaginary", "学而时习之"))
        val wrongQuote = item().put("id", "wrong-quote").put("citations", citations("selection", "学而时习之，不亦悦乎？"))
        val result = ReadingExplanationEngine(FakeClient(answer(wrongId, wrongQuote))).generate(request())
        assertTrue(result.items.isEmpty())
        assertTrue(result.gaps.any { it.contains("第 1 条") })
        assertTrue(result.gaps.any { it.contains("第 2 条") })
    }

    @Test
    fun oneGoodCitationDoesNotRescueAnotherInventedCitation() = runBlocking {
        val raw = item().put("citations", citations("selection", "学而时习之")
            .put(JSONObject().put("sourceId", "selection").put("quote", "不存在的原文")))
        val result = ReadingExplanationEngine(FakeClient(answer(raw))).generate(request())
        assertTrue(result.items.isEmpty())
    }

    @Test
    fun materialsOnlyOmitsUnselectedExternalSourcesButRetainsBookEvidence() = runBlocking {
        val selected = source("selected", "指定注本", ReadingExplanationAttribution.INTERPRETER, true)
        val external = source("external", "未指定外部材料", ReadingExplanationAttribution.BACKGROUND, false)
        val book = source("chapter", "本书相关段", ReadingExplanationAttribution.ORIGINAL, false)
            .copy(workId = anchor.bookId)
        val client = FakeClient(answer(item()))
        val result = ReadingExplanationEngine(client).generate(request(sources = listOf(external, book, selected)))
        val sent = JSONObject(client.user).getJSONArray("evidenceSources")
        val ids = (0 until sent.length()).map { sent.getJSONObject(it).getString("id") }
        assertEquals(listOf("selection", "selected", "chapter"), ids)
        assertFalse(client.user.contains("未指定外部材料"))
        assertEquals(ids, result.sources.map { it.id })
    }

    @Test
    fun designatedMaterialComesBeforeSupplementEvenWhenSupplementHasHigherPriority() = runBlocking {
        val selected = source("chosen", "指定注本", selected = true).copy(priority = -1)
        val supplement = source("extra", "补充", selected = false).copy(priority = 999)
        val client = FakeClient(answer(item()))
        ReadingExplanationEngine(client).generate(request(sources = listOf(supplement, selected))
            .copy(materialPolicy = ReadingExplanationPolicy.MATERIALS_FIRST))
        val sent = JSONObject(client.user).getJSONArray("evidenceSources")
        assertEquals("chosen", sent.getJSONObject(1).getString("id"))
        assertEquals("extra", sent.getJSONObject(2).getString("id"))
    }

    @Test
    fun modelKnowledgeWithoutCitationIsRejectedUnderBothPolicies() = runBlocking {
        val background = item(attribution = ReadingExplanationAttribution.BACKGROUND)
            .put("citations", JSONArray()).put("uncertainty", "模型常识，缺少指定材料核验。")
        val only = ReadingExplanationEngine(FakeClient(answer(background))).generate(request())
        assertTrue(only.items.isEmpty())
        val first = ReadingExplanationEngine(FakeClient(answer(background))).generate(
            request().copy(materialPolicy = ReadingExplanationPolicy.MATERIALS_FIRST)
        )
        assertTrue(first.items.isEmpty())
        val withoutCaution = background.put("uncertainty", "")
        val rejected = ReadingExplanationEngine(FakeClient(answer(withoutCaution))).generate(
            request().copy(materialPolicy = ReadingExplanationPolicy.MATERIALS_FIRST)
        )
        assertTrue(rejected.items.isEmpty())
    }

    @Test
    fun backgroundCanCiteAnActualImportedInterpreterDocument() = runBlocking {
        val annotation = source("note", "概念释义注本", ReadingExplanationAttribution.INTERPRETER)
        val raw = item(ReadingExplanationAttribution.BACKGROUND)
            .put("citations", citations("note", "解释材料原文"))
        val result = ReadingExplanationEngine(FakeClient(answer(raw))).generate(request(listOf(annotation)))
        assertEquals("概念释义注本", result.items.single().attributedTo)
        assertEquals(ReadingExplanationAttribution.BACKGROUND, result.items.single().attribution)
    }

    @Test
    fun interpreterNameComesFromArchiveAndCannotBeInventedByModel() = runBlocking {
        val annotation = source("note", "某注本", ReadingExplanationAttribution.INTERPRETER)
            .copy(author = "实际解释者", version = "校订版")
        val raw = item(attribution = ReadingExplanationAttribution.INTERPRETER)
            .put("attributedTo", "模型杜撰的学者")
            .put("citations", citations("note", "解释材料原文"))
        val result = ReadingExplanationEngine(FakeClient(answer(raw)))
            .generate(request(sources = listOf(annotation)))
        assertEquals("实际解释者 · 某注本 · 校订版", result.items.single().attributedTo)
        assertFalse(result.toJson().toString().contains("模型杜撰"))
    }

    @Test
    fun gapsReportMissingProvenanceWithoutDisplayingUncheckedModelClaims() = runBlocking {
        val note = source("note", "听课笔记", ReadingExplanationAttribution.INTERPRETER)
        val claim = item(ReadingExplanationAttribution.INTERPRETER).put("citations", citations("note", "解释材料原文"))
        val response = answer(claim).put("gaps", JSONArray().put("missing_gloss").put("未核验的学者结论"))
        val result = ReadingExplanationEngine(FakeClient(response)).generate(request(listOf(note)))
        assertEquals("听课笔记", result.items.single().attributedTo)
        assertTrue(result.gaps.any { it.contains("署名、版本或定位") })
        assertTrue(result.gaps.any { it.contains("字义或断句的注本") })
        assertFalse(result.toJson().toString().contains("未核验的学者结论"))
    }

    @Test
    fun cannotAttributeOriginalToInterpreterOrAnnotationToOriginal() = runBlocking {
        val raw = item(attribution = ReadingExplanationAttribution.INTERPRETER)
        val annotation = source("note", "注本", ReadingExplanationAttribution.INTERPRETER)
        val mislabeled = item().put("id", "annotation-as-author")
            .put("citations", citations("note", "解释材料原文"))
        val result = ReadingExplanationEngine(FakeClient(answer(raw, mislabeled)))
            .generate(request(sources = listOf(annotation)))
        assertTrue(result.items.isEmpty())
    }

    @Test
    fun sameAuthorReplyRemainsSeparatelyAttributedOriginalWithoutInferencePermission() = runBlocking {
        val reply = source("author-reply", "作者后续答复", ReadingExplanationAttribution.ORIGINAL)
            .copy(author = "原作者", version = "校订版", location = "答复第二节", workId = "separate-reply")
        val raw = item().put("citations", citations(reply.id, "解释材料原文"))
            .put("attributedTo", "选段原章中的结论")
        val req = request(listOf(reply)).copy(domain = ReadingExplanationDomain.PHILOSOPHY,
            bookTitle = "原作品", bookAuthor = "原作者", allowPhilosophicalInference = false)
        val result = ReadingExplanationEngine(FakeClient(answer(raw))).generate(req)
        assertEquals(ReadingExplanationAttribution.ORIGINAL, result.items.single().attribution)
        assertEquals("原作者 · 作者后续答复 · 校订版", result.items.single().attributedTo)
        assertFalse(result.items.single().crossTextInference)
        val archived = result.sources.single { it.id == reply.id }
        assertEquals("separate-reply", archived.workId)
        assertEquals("答复第二节", archived.location)
        assertFalse(result.items.single().attributedTo.contains("选段原章"))
    }

    @Test
    fun originalAuthorReplyCannotBeSilentlyRelabeledAsAnotherInterpreter() = runBlocking {
        val reply = source("author-reply", "作者后续答复", ReadingExplanationAttribution.ORIGINAL)
            .copy(author = "原作者", workId = "separate-reply")
        val raw = item(ReadingExplanationAttribution.INTERPRETER)
            .put("citations", citations(reply.id, "解释材料原文"))
        val result = ReadingExplanationEngine(FakeClient(answer(raw))).generate(
            request(listOf(reply)).copy(domain = ReadingExplanationDomain.PHILOSOPHY))
        assertTrue(result.items.isEmpty())
        assertTrue(result.gaps.any { it.contains("第 1 条") })
    }

    @Test
    fun copiedEvidenceKeepsNonBreakingSpacesAndRejectsTypographicRewrites() = runBlocking {
        val evidence = source("reply", "来源", ReadingExplanationAttribution.ORIGINAL)
            .copy(text = "原句\u00a0：作者的限定。", workId = "separate-reply")
        val correct = item().put("id", "exact").put("citations", citations(evidence.id, evidence.text))
        val rewritten = item().put("id", "rewritten")
            .put("citations", citations(evidence.id, evidence.text.replace('\u00a0', ' ')))
        val client = FakeClient(answer(correct, rewritten))
        val result = ReadingExplanationEngine(client).generate(request(listOf(evidence)))
        assertEquals(listOf("exact"), result.items.map { it.id })
        assertEquals(evidence.text, result.items.single().citations.single().quote)
        val transmitted = JSONObject(client.user).getJSONArray("evidenceSources").getJSONObject(1)
        assertEquals(evidence.text, transmitted.getString("text"))
    }

    @Test
    fun philosophyGrammarGapNeverUsesClassicalInstitutionalGlossMessage() = runBlocking {
        val response = answer(item()).put("gaps", JSONArray().put("missing_gloss"))
        val philosophy = ReadingExplanationEngine(FakeClient(response)).generate(
            request().copy(domain = ReadingExplanationDomain.PHILOSOPHY))
        assertEquals(1, philosophy.gaps.size)
        assertTrue(philosophy.gaps.single().contains("原文语法、术语或译法"))
        assertFalse(philosophy.gaps.single().contains("制度旁证"))
        assertFalse(philosophy.gaps.single().contains("断句的注本"))
        val classical = ReadingExplanationEngine(FakeClient(response)).generate(request())
        assertTrue(classical.gaps.single().contains("字义或断句的注本"))
    }

    @Test
    fun repeatedArchiveLabelsAreDeduplicatedWithoutDroppingAnyDistinctQuotes() = runBlocking {
        val first = source("note-a", "同一注本", ReadingExplanationAttribution.INTERPRETER)
            .copy(text = "甲句。乙句。", author = "解释者", version = "校订版", workId = "commentary")
        val second = first.copy(id = "note-b", text = "丙句。", location = "另段")
        for (role in listOf(ReadingExplanationAttribution.INTERPRETER, ReadingExplanationAttribution.BACKGROUND)) {
            val raw = item(role).put("citations", citations(first.id, "甲句。")
                .put(JSONObject().put("sourceId", first.id).put("quote", "乙句。"))
                .put(JSONObject().put("sourceId", second.id).put("quote", "丙句。")))
            val result = ReadingExplanationEngine(FakeClient(answer(raw))).generate(request(listOf(first, second)))
            assertEquals("解释者 · 同一注本 · 校订版", result.items.single().attributedTo)
            assertEquals(listOf("甲句。", "乙句。", "丙句。"), result.items.single().citations.map { it.quote })
            assertEquals(listOf(first.id, first.id, second.id), result.items.single().citations.map { it.sourceId })
        }
    }

    @Test
    fun importedOriginalFromExternalOrUnknownWorkReportsMissingProvenance() = runBlocking {
        for (workId in listOf("external-original-work", "")) {
            for ((author, version) in listOf("" to "已知版本", "已知作者" to "", "" to "")) {
                val external = source("imported-original", "读者导入原典", ReadingExplanationAttribution.ORIGINAL)
                    .copy(author = author, version = version, workId = workId)
                val uncited = external.copy(id = "uncited", title = "未使用的外部材料", workId = "uncited-work")
                val raw = item().put("citations", citations(external.id, "解释材料原文"))
                val result = ReadingExplanationEngine(FakeClient(answer(raw))).generate(request(listOf(external, uncited)))
                assertEquals(1, result.items.size)
                val gap = result.gaps.single()
                assertTrue(gap.contains("读者导入原典"))
                assertEquals(author.isBlank(), gap.contains("署名"))
                assertEquals(version.isBlank(), gap.contains("版本或定位"))
                assertFalse(gap.contains("未使用的外部材料"))
            }
        }
    }

    @Test
    fun currentBookOriginalDoesNotInventAnEditionOrWarnAboutUnspecifiedEdition() = runBlocking {
        val local = source("same-book", "本书上下文", ReadingExplanationAttribution.ORIGINAL)
            .copy(author = "原作者", version = "", location = "本章第二段", workId = anchor.bookId)
        val raw = item().put("citations", citations(local.id, "解释材料原文"))
        val result = ReadingExplanationEngine(FakeClient(answer(raw))).generate(request(listOf(local)))
        assertEquals("原作者 · 本书上下文", result.items.single().attributedTo)
        assertTrue(result.gaps.isEmpty())
        assertEquals("", result.sources.single { it.id == local.id }.version)
    }

    @Test
    fun philosophyCrossTextPermissionIsCheckedOnThisRequestDespiteHistory() = runBlocking {
        val raw = inference(crossText = true)
        val client = FakeClient(answer(raw))
        val req = request().copy(
            domain = ReadingExplanationDomain.PHILOSOPHY,
            previousQuestions = listOf("上一题允许跨文本推论"),
            bookContext = "全书画像说它与其他文本相近"
        )
        val rejected = ReadingExplanationEngine(client).generate(req)
        assertTrue(rejected.items.isEmpty())
        assertFalse(JSONObject(client.user).getBoolean("allowPhilosophicalInference"))
        val authorized = ReadingExplanationEngine(FakeClient(answer(raw)))
            .generate(req.copy(allowPhilosophicalInference = true))
        assertTrue(authorized.items.single().crossTextInference)
        assertEquals("AI 推论（非作者或解释者原意）", authorized.items.single().attributedTo)
    }

    @Test
    fun omittedCrossTextFlagCannotBypassPermissionWhenExternalWorkIsCited() = runBlocking {
        val external = source("other-work", "另一哲学著作").copy(workId = "another-book")
        val raw = inference(crossText = false).put("citations", citations("other-work", "解释材料原文"))
        val req = request(sources = listOf(external)).copy(domain = ReadingExplanationDomain.PHILOSOPHY)
        assertTrue(ReadingExplanationEngine(FakeClient(answer(raw))).generate(req).items.isEmpty())
        val allowed = ReadingExplanationEngine(FakeClient(answer(raw)))
            .generate(req.copy(allowPhilosophicalInference = true))
        assertTrue(allowed.items.single().crossTextInference)
    }

    @Test
    fun allPhilosophyInferenceNeedsCurrentPermissionEvidenceAndExplicitStep() = runBlocking {
        val req = request().copy(domain = ReadingExplanationDomain.PHILOSOPHY)
        val result = ReadingExplanationEngine(FakeClient(answer(inference(false)))).generate(req)
        assertTrue(result.items.isEmpty())
        val allowed = req.copy(allowPhilosophicalInference = true)
        val accepted = ReadingExplanationEngine(FakeClient(answer(inference(false)))).generate(allowed)
        assertFalse(accepted.items.single().crossTextInference)
        assertTrue(accepted.items.single().uncertainty.contains("推论跨出步骤"))
        val noCaution = inference(false).put("uncertainty", "")
        assertTrue(ReadingExplanationEngine(FakeClient(answer(noCaution))).generate(allowed).items.isEmpty())
        val noStep = inference(false).put("inferenceStep", "")
        assertTrue(ReadingExplanationEngine(FakeClient(answer(noStep))).generate(allowed).items.isEmpty())
        val noEvidence = inference(false).put("citations", JSONArray())
        assertTrue(ReadingExplanationEngine(FakeClient(answer(noEvidence))).generate(allowed).items.isEmpty())
    }

    @Test
    fun contextAndEarlierQuestionsCannotBeUsedAsEvidence() = runBlocking {
        val raw = item().put("citations", citations("contextOnlyNotEvidence", "全书概括"))
        val req = request().copy(bookContext = "全书概括", previousQuestions = listOf("历史问题"))
        val client = FakeClient(answer(raw))
        val result = ReadingExplanationEngine(client).generate(req)
        assertTrue(result.items.isEmpty())
        assertEquals("全书概括", JSONObject(client.user).getString("contextOnlyNotEvidence"))
        assertTrue(client.system.contains("不是证据"))
        assertTrue(client.system.contains("不生成") || client.system.contains("不要生成"))
        assertEquals(listOf("selection"), result.sources.map { it.id })
    }

    @Test
    fun allThreeLevelsAndUniqueIdsAreRequired() = runBlocking {
        val incomplete = item().put("id", "missing").put("detailed", "")
        val malformed = item().put("id", "malformed").put("medium", 12)
        val result = ReadingExplanationEngine(FakeClient(answer(item(), item(), incomplete, malformed)))
            .generate(request())
        assertEquals(1, result.items.size)
        assertEquals(3, result.gaps.size)
    }

    @Test
    fun offlineOutputContainsOnlyVerbatimEvidenceAndRetryableStatus() {
        val req = request(sources = listOf(source("note", "指定注本", ReadingExplanationAttribution.INTERPRETER)))
        val result = ReadingExplanationEngine.offline(req, "连接失败，可重试")
        assertFalse(result.generatedByAi)
        assertTrue(result.gaps.contains("连接失败，可重试"))
        assertEquals(2, result.items.size)
        result.items.forEach { item ->
            val source = result.sources.single { it.id == item.citations.single().sourceId }
            assertEquals(source.text, item.short)
            assertEquals(source.text, item.medium)
            assertEquals(source.text, item.detailed)
            assertTrue(item.uncertainty.contains("未生成 AI 解释"))
        }
    }

    @Test
    fun requestAndResultRoundTripKeepEvidenceVersionsAnchorsAndAuthorization() = runBlocking {
        val req = request(sources = listOf(source("note", "指定注本", ReadingExplanationAttribution.INTERPRETER)
            .copy(author = "解释者", version = "第二版", location = "卷一第九段")))
            .copy(question = "追问：这里为什么？", previousQuestions = listOf("前题"), bookContext = "全书辅助")
        assertEquals(req, ReadingExplanationRequest.fromJson(JSONObject(req.toJson().toString())))
        val result = ReadingExplanationEngine(FakeClient(answer(item()))).generate(req)
        assertEquals(result, ReadingExplanationResult.fromJson(JSONObject(result.toJson().toString())))
        val offline = ReadingExplanationEngine.offline(req)
        assertEquals(offline, ReadingExplanationResult.fromJson(JSONObject(offline.toJson().toString())))
    }

    @Test
    fun invalidRequestDoesNotSendNetworkRequest() = runBlocking {
        val client = FakeClient(answer(item()))
        try {
            ReadingExplanationEngine(client).generate(request(sources = listOf(source("selection", "伪选区"))))
            fail("reserved source ID must be rejected")
        } catch (_: IllegalArgumentException) {
            assertEquals(0, client.calls)
        }
        try {
            ReadingExplanationEngine(client).generate(request().copy(materialPolicy = "anything"))
            fail("unknown material policy must be rejected")
        } catch (_: IllegalArgumentException) {
            assertEquals(0, client.calls)
        }
    }

    @Test
    fun networkErrorsAndCancellationReachCallerForVisibleFallback() = runBlocking {
        val failure = AiRequestException("network unavailable")
        val client = object : AiChatClient {
            override suspend fun chatJson(system: String, user: String): JSONObject = throw failure
        }
        try {
            ReadingExplanationEngine(client).generate(request())
            fail("network failures must reach the controller")
        } catch (e: AiRequestException) {
            assertTrue(e === failure)
        }
        val cancelled = object : AiChatClient {
            override suspend fun chatJson(system: String, user: String): JSONObject = throw CancellationException("cancelled")
        }
        try {
            ReadingExplanationEngine(cancelled).generate(request())
            fail("cancellation must propagate")
        } catch (_: CancellationException) {
            // A dismissed selection must not later be replaced by a stale result.
        }
    }

    private fun request(sources: List<ReadingExplanationSource> = emptyList()) =
        ReadingExplanationRequest(anchor = anchor, sources = sources)

    private fun source(
        id: String,
        title: String,
        kind: String = ReadingExplanationAttribution.ORIGINAL,
        selected: Boolean = true
    ) = ReadingExplanationSource(id, title, "解释材料原文", kind, selectedByUser = selected)

    private fun answer(vararg items: JSONObject): JSONObject = JSONObject()
        .put("items", JSONArray().apply { items.forEach { put(it) } }).put("gaps", JSONArray())

    private fun item(attribution: String = ReadingExplanationAttribution.ORIGINAL): JSONObject = JSONObject()
        .put("id", "one").put("title", "解释点").put("attribution", attribution)
        .put("attributedTo", "模型作者名").put("short", "短解释").put("medium", "中解释").put("detailed", "详解释")
        .put("citations", citations("selection", "学而时习之")).put("scope", "模型不可信范围")
        .put("uncertainty", "").put("crossTextInference", false)

    private fun inference(crossText: Boolean) = item(ReadingExplanationAttribution.AI_INFERENCE)
        .put("uncertainty", "仅为局部推测，非作者原意。")
        .put("inferenceStep", "由所引学习行为，推至重复实践可能促进理解，后半步不在引文中。")
        .put("crossTextInference", crossText)

    private fun citations(id: String, quote: String): JSONArray = JSONArray()
        .put(JSONObject().put("sourceId", id).put("quote", quote))

    private class FakeClient(private val answer: JSONObject) : AiChatClient {
        var calls = 0
        var user = ""
        var system = ""
        override suspend fun chatJson(system: String, user: String): JSONObject {
            calls++
            this.user = user
            this.system = system
            return answer
        }
    }
}
