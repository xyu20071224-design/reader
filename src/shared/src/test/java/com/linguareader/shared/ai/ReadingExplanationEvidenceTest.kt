package com.linguareader.shared.ai

import org.junit.Assert.*
import org.junit.Test

class ReadingExplanationEvidenceTest {
    private val anchor = ReadingExplanationAnchor("book", 1, 1, originalText = "道可道")
    private val chapters = listOf(
        ReadingExplanationChapter("第一章", "道可道\n别章说明"),
        ReadingExplanationChapter("第二章", "开篇\n道可道\n此处上下文\n非常道\n无关内容"),
        ReadingExplanationChapter("第三章", "可道与恒常之道的区别\n其他内容")
    )

    @Test fun originalEvidenceIncludesAnchoredContextAndRelevantOtherChapters() {
        val sources = ReadingExplanationEvidence.extract(chapters, anchor, emptyList())
        assertEquals("第二章", sources.first().title)
        assertTrue(sources.any { it.id == "book:1:1" && it.location == "第二章 · 第2段" })
        assertTrue(sources.any { it.title == "第三章" && it.text.startsWith("可道") })
        assertFalse(sources.any { it.title == "第三章" && it.text == "其他内容" })
        assertTrue(sources.all { source -> chapters.any { it.text.contains(source.text) } })
    }

    @Test fun designatedOnlyExcludesSupplementaryAndDeselectedMaterials() {
        val materials = listOf(
            ReadingExplanationMaterial(id = "selected", name = "王注", text = "无关段\n道可道并非常道", versionOrLocator = "校注版"),
            ReadingExplanationMaterial(id = "background", name = "补充", text = "道可道解说", role = ReadingExplanationMaterialRole.SUPPLEMENTARY),
            ReadingExplanationMaterial(id = "disabled", name = "未选", text = "道可道解说", selected = false)
        )
        val sources = ReadingExplanationEvidence.extract(chapters, anchor, materials, ReadingExplanationPolicy.MATERIALS_ONLY)
        val imported = sources.filter { it.kind == ReadingExplanationAttribution.INTERPRETER }
        assertEquals(2, imported.size)
        val relevant = imported.single { it.id == "material:selected:1" }
        assertEquals("校注版 · 第2段", relevant.location)
        assertTrue(imported.all { it.selectedByUser })
    }

    @Test fun designatedFirstAllowsMarkedSupplementaryEvidenceAndPreservesVerbatimText() {
        val materials = listOf(
            ReadingExplanationMaterial(id = "background", name = "补充", text = "道可道，补充说明。", role = ReadingExplanationMaterialRole.SUPPLEMENTARY),
            ReadingExplanationMaterial(id = "designated", name = "指定", text = "道可道，注家说明。")
        )
        val sources = ReadingExplanationEvidence.extract(chapters, anchor, materials, ReadingExplanationPolicy.MATERIALS_FIRST)
            .filter { it.kind == ReadingExplanationAttribution.INTERPRETER }
        assertEquals(listOf("指定", "补充"), sources.map { it.title })
        assertEquals(listOf(true, false), sources.map { it.selectedByUser })
        assertTrue(sources.all { source -> materials.any { it.text.contains(source.text) } })
        assertEquals(sources, ReadingExplanationEvidence.extract(chapters, anchor, materials).filter { it.kind == ReadingExplanationAttribution.INTERPRETER })
    }

    @Test fun unrelatedMaterialsProduceNoInventedEvidence() {
        val sources = ReadingExplanationEvidence.extract(emptyList(), anchor,
            listOf(ReadingExplanationMaterial(name = "无关讲义", text = "苹果是一种水果。", role = ReadingExplanationMaterialRole.SUPPLEMENTARY)))
        assertTrue(sources.isEmpty())
    }

    @Test fun nearbyGonglingTermRetrievesLaterHanInstitutionEvidence() {
        val original = listOf(ReadingExplanationChapter("儒林列传", "太史公曰：余读功令，至于广厉学官之路，未尝不废书而叹也。\n洋洋美德乎！\n礼仪之重。\n另一段。\n另一段。\n请著功令，群臣皆以为然。"))
        val sources = ReadingExplanationEvidence.extract(original,
            ReadingExplanationAnchor("shiji", 0, 1, originalText = "洋洋美德乎！"), emptyList())
        assertTrue(sources.any { it.id == "book:0:5" && it.text == "请著功令，群臣皆以为然。" })
    }

    @Test fun readerDesignatedChineseCommentaryIsAvailableForLatinWithoutSharedTokens() {
        val chinese = ReadingExplanationMaterial(id = "comment", name = "中文讲义", text = "人的心灵通过持续反省而理解自身。")
        val latin = ReadingExplanationAnchor("latin", 0, originalText = "Mens se ipsam intelligit.")
        val sources = ReadingExplanationEvidence.extract(emptyList(), latin, listOf(chinese), ReadingExplanationPolicy.MATERIALS_ONLY)
        assertEquals(chinese.text, sources.single().text)
        assertTrue(sources.single().location.contains("待核对相关性"))
    }

    @Test fun followupWordsRetrieveEvidenceOutsideOriginalContext() {
        val original = listOf(ReadingExplanationChapter("第一章", "道可道"), ReadingExplanationChapter("第二章", "无关文本。\n功令是关于选拔博士弟子的制度。"))
        val sources = ReadingExplanationEvidence.extract(original, anchor.copy(chapterIndex = 0, paragraphIndex = 0),
            emptyList(), question = "功令是什么制度？")
        assertTrue(sources.any { it.id == "book:1:1" })
    }

    @Test fun longDesignatedWorksHaveFairBoundedFallbackAndExplicitParagraphSelection() {
        val first = ReadingExplanationMaterial(id = "first", name = "长讲义一", text = ("甲".repeat(5000) + "\n" + "乙".repeat(5000)))
        val second = ReadingExplanationMaterial(id = "second", name = "长讲义二", text = "丙".repeat(5000) + "\n" + "丁".repeat(5000))
        val sources = ReadingExplanationEvidence.extract(emptyList(), anchor, listOf(first, second))
        assertEquals(setOf("first", "second"), sources.map { it.workId }.toSet())
        assertTrue(sources.sumOf { it.text.length } <= 7200)
        assertTrue(sources.all { it.location.contains("有限回退") && it.location.contains("字符") })
        val explicit = ReadingExplanationEvidence.extract(emptyList(), anchor, listOf(first.copy(selectedParagraphIndices = listOf(1))))
        assertEquals("material:first:1", explicit.single().id)
        assertTrue(explicit.single().location.contains("用户指定段落"))
        assertTrue(first.text.contains(explicit.single().text))
    }
}
