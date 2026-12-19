package com.linguareader.shared.importer

// Work on the importer's own one-block-per-line XHTML, never arbitrary input HTML.
private val proofBar = Regex("—{2,}|[─━]{2,}|_{3,}|-{4,}")
private val proofSymbol = Regex("[¬∧∨→↔⇒⇔⊃≡⊕∀∃∈∉⊆⊨⊢α-ωΑ-Ωϕϑ┇⋮□◇⋄]|[A-Z]\\(")
private val proofGap = Regex(" {3,}")
private val proofWord = Regex("[a-zA-Z]{3,}")

internal val docxInlineTag = Regex("""</?(?:em|strong|sub|sup)>|<span class="lr-docx-math">|</span>""")

/** Close and reopen inline styles when a single Word run spans multiple columns. */
internal fun splitDocxColumns(html: String, gap: Regex): List<String> {
    val open = mutableListOf<String>()
    return html.split(gap).map { part ->
        buildString {
            for (tag in open) append(tag)
            append(part)
            for (tag in docxInlineTag.findAll(part)) {
                if (tag.value[1] != '/') open.add(tag.value)
                else if (open.isNotEmpty()) open.removeAt(open.lastIndex)
            }
            for (tag in open.asReversed()) {
                append("</").append(tag.substring(1).substringBefore(' ').removeSuffix(">")).append('>')
            }
        }
    }.filter { docxInlineTag.replace(it, "").isNotBlank() }
}

private data class ProofLine(val html: String, val bars: Int, val symbolic: Boolean)

private fun proofLine(line: String): ProofLine? {
    if (line.length !in 8..1536 || !line.startsWith("<p>") || !line.endsWith("</p>")) return null
    val html = line.removeSurrounding("<p>", "</p>").replace("&#160;", " ").trim()
    val text = docxInlineTag.replace(html, "").trim()
    if (text.isBlank() || text.length > 100 || '<' in text) return null
    val bars = proofBar.findAll(text).count()
    if (bars > 0) return if (proofBar.matchesAt(text, 0)) ProofLine(html, bars, false) else null
    // Exclude rule titles, prose and section dividers. A line containing just a
    // variable can join its neighbours but cannot by itself establish a proof.
    if (text.any { it in "，。；：？！、" || it in '\u4e00'..'\u9fff' } || proofWord.containsMatchIn(text)) return null
    return ProofLine(html, 0, proofSymbol.containsMatchIn(text))
}

/** Match both halves of parallel introductions/eliminations across all three rows. */
private fun pairedLine(line: ProofLine): String? {
    val parts = splitDocxColumns(line.html, proofGap)
    if (parts.size != 2 && !(parts.size == 3 && parts[1] == "和")) return null
    return parts.joinToString(" ", "<p class=\"lr-pair\">", "</p>") { "<span>$it</span>" }
}

internal fun formatDocxProofs(body: String): String {
    if (!proofBar.containsMatchIn(body)) return body
    val lines = body.split('\n')
    val candidates = lines.map(::proofLine)
    return buildString(body.length) {
        var start = 0
        while (start < lines.size) {
            var end = start
            var symbolic = false
            var ruled = false
            while (end < lines.size) {
                val row = candidates[end] ?: break
                symbolic = symbolic || row.symbolic
                ruled = ruled || row.bars > 0
                end++
            }
            if (end == start) end++
            if (symbolic && ruled) {
                append("<div class=\"lr-proof\">")
                var i = start
                while (i < end) {
                    if (i + 2 < end && candidates[i + 1]!!.bars == 2 &&
                        candidates[i]!!.bars == 0 && candidates[i + 2]!!.bars == 0) {
                        val paired = (i..i + 2).mapNotNull { pairedLine(candidates[it]!!) }
                        if (paired.size == 3) {
                            paired.forEach { append(it) }
                            i += 3
                            continue
                        }
                    }
                    append("<p>").append(candidates[i]!!.html).append("</p>")
                    i++
                }
                append("</div>")
            } else {
                for (i in start until end) {
                    if (i != start) append('\n')
                    append(lines[i])
                }
            }
            start = end
            if (start < lines.size) append('\n')
        }
    }
}
