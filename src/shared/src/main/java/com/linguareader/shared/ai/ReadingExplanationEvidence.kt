package com.linguareader.shared.ai

import java.util.Locale

data class ReadingExplanationChapter(val title: String, val text: String)

/** Lexical retrieval only: every returned text is an exact substring of an imported source. */
object ReadingExplanationEvidence {
    private data class Paragraph(val chapter: Int, val index: Int, val text: String)
    private data class Excerpt(val text: String, val locationSuffix: String = "")
    private val ignored = setOf("一个", "这个", "那个", "我们", "你们", "他们", "可以", "因为", "所以", "什么", "就是", "不是", "the", "and", "that", "this", "with")

    fun extract(
        chapters: List<ReadingExplanationChapter>,
        anchor: ReadingExplanationAnchor,
        materials: List<ReadingExplanationMaterial>,
        materialPolicy: String = ReadingExplanationPolicy.MATERIALS_FIRST,
        question: String = ""
    ): List<ReadingExplanationSource> {
        val primaryQuery = tokens(anchor.originalText + "\n" + question)
        val paragraphs = chapters.flatMapIndexed { chapterIndex, chapter ->
            splitParagraphs(chapter.text).mapIndexed { index, text -> Paragraph(chapterIndex, index, text) }
        }
        val inChapter = paragraphs.filter { it.chapter == anchor.chapterIndex }
        val firstSelectedParagraph = splitParagraphs(anchor.originalText).firstOrNull().orEmpty()
        // Explicit anchors disambiguate repeated sentences. Multi-paragraph selections use their first paragraph.
        val current = if (firstSelectedParagraph.isBlank()) null else
            inChapter.getOrNull(anchor.paragraphIndex)?.takeIf { it.text.contains(firstSelectedParagraph) }
                ?: inChapter.firstOrNull { it.text.contains(firstSelectedParagraph) }
        val nearby = if (current == null) emptyList() else inChapter.filter { kotlin.math.abs(it.index - current.index) <= 2 }
        val contextualQuery = tokens(nearby.joinToString("\n") { it.text }) - primaryQuery
        fun relevance(text: String): Double = score(text, anchor.originalText, primaryQuery) * 3 + score(text, "", contextualQuery)
        val related = paragraphs.asSequence().filter { it !in nearby }
            .map { it to relevance(it.text) }.filter { it.second > 0 }
            .sortedWith(compareByDescending<Pair<Paragraph, Double>> { it.second }
                .thenBy { it.first.chapter }.thenBy { it.first.index }).take(5).map { it.first }.toList()
        val original = (nearby + related).distinct().map {
            val excerpt = excerpt(it.text, 2400, anchor.originalText, primaryQuery + contextualQuery)
            ReadingExplanationSource(
                id = "book:${it.chapter}:${it.index}", title = chapters[it.chapter].title,
                text = excerpt.text, kind = ReadingExplanationAttribution.ORIGINAL,
                location = "${chapters[it.chapter].title} · 第${it.index + 1}段${excerpt.locationSuffix}", workId = anchor.bookId,
                priority = if (it in nearby) 100 else 80, selectedByUser = false
            )
        }
        val selected = materials.filter { it.selected }
            .filter { materialPolicy != ReadingExplanationPolicy.MATERIALS_ONLY || it.role == ReadingExplanationMaterialRole.DESIGNATED }
        // Every material receives a share, so a long first import cannot starve later selected works.
        val perMaterialBudget = if (selected.isEmpty()) 0 else 24000 / selected.size
        val imported = selected.flatMap { material ->
            val parts = splitParagraphs(material.text)
            val explicit = material.selectedParagraphIndices.filter { it in parts.indices }.distinct().sorted()
            val ranked = parts.mapIndexed { index, text -> index to relevance(text) }
                .filter { it.second > 0 }.sortedWith(compareByDescending<Pair<Int, Double>> { it.second }.thenBy { it.first })
            val isDesignated = material.role == ReadingExplanationMaterialRole.DESIGNATED
            val isShort = material.text.length <= 2400 && parts.size <= 6
            val fallback = explicit.isEmpty() && ranked.isEmpty() && isDesignated
            val indices = when {
                explicit.isNotEmpty() -> explicit
                isDesignated && isShort -> parts.indices.toList()
                ranked.isNotEmpty() -> ranked.take(4).map { it.first }
                fallback && parts.isNotEmpty() -> listOf(0, parts.lastIndex).distinct()
                else -> emptyList()
            }
            val paragraphBudget = if (indices.isEmpty()) 0 else minOf(3600, perMaterialBudget) / indices.size
            indices.filter { paragraphBudget > 0 }.map { index ->
                val excerpt = excerpt(parts[index], paragraphBudget, anchor.originalText, primaryQuery + contextualQuery)
                val retrievalNote = when {
                    explicit.isNotEmpty() -> "（用户指定段落）"
                    fallback && isShort -> "（短篇指定材料，待核对相关性）"
                    fallback -> "（未命中关键词，首尾有限回退，待核对相关性）"
                    else -> ""
                }
                ReadingExplanationSource(
                    id = "material:${material.id}:$index", title = material.name, text = excerpt.text,
                    kind = material.sourceKind, author = material.author,
                    version = material.versionOrLocator,
                    location = listOf(material.versionOrLocator, "第${index + 1}段${excerpt.locationSuffix}$retrievalNote")
                        .filter { it.isNotBlank() }.joinToString(" · "),
                    workId = material.id, priority = if (isDesignated) 100 else 20, selectedByUser = isDesignated
                )
            }
        }.sortedByDescending { it.priority }
        return original + imported
    }

    private fun splitParagraphs(text: String): List<String> = text.split(Regex("\\r?\\n+"))
        .map { it.trim() }.filter { it.isNotBlank() }

    private fun excerpt(text: String, budget: Int, selected: String, query: Set<String>): Excerpt {
        if (text.length <= budget) return Excerpt(text)
        val lowered = text.lowercase(Locale.ROOT)
        val exact = if (selected.isNotBlank()) text.indexOf(selected) else -1
        val hit = if (exact >= 0) exact else query.map { lowered.indexOf(it) }.filter { it >= 0 }.minOrNull() ?: 0
        val start = (hit - minOf(150, budget / 4)).coerceAtLeast(0).coerceAtMost(text.length - budget)
        return Excerpt(text.substring(start, start + budget), "（字符${start + 1}–${start + budget}节选）")
    }

    private fun score(text: String, selected: String, query: Set<String>): Double {
        val lowered = text.lowercase(Locale.ROOT)
        val exact = if (selected.isNotBlank() && text.contains(selected)) 20.0 else 0.0
        if (query.isEmpty()) return exact
        return exact + query.count { lowered.contains(it) }.toDouble() / query.size
    }

    private fun tokens(text: String): Set<String> = buildSet {
        Regex("[\\p{IsHan}]+").findAll(text).forEach { match ->
            val value = match.value
            if (value.length == 1) add(value) else value.windowed(2).filterNot { it in ignored }.forEach(::add)
        }
        Regex("[\\p{L}\\p{N}]+").findAll(text.lowercase(Locale.ROOT))
            .map { it.value }.filter { it.none { char -> Character.UnicodeScript.of(char.code) == Character.UnicodeScript.HAN } }
            .filter { it.length > 2 && it !in ignored }.forEach(::add)
    }
}
