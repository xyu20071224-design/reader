package com.linguareader.shared.importer

/**
 * 连字占位字体的字体感知修复（纯 Kotlin，不依赖 PDFBox）。
 *
 * 证据（`kenny 2006.pdf`，pdfbox-android 2.0.27.0）：正文普通字符来自含完整大写 A-Z 的字体，
 * 而 ff/fi/fl/ffi/ffl 连字放在独立子集字体里。连字字体的 `/Encoding /Differences`
 * 只含小写字母与 `/V /W /X /Y /Z`（较小的子集可能只带其中一部分，如 `/V /W /X`），
 * 缺少正常大写 `/A`../`/U`；其 `/ToUnicode` 又把这些字形错映射成 U+0056..U+005A。
 * 实际字形对应关系为：`V`→ff、`W`→fi、`X`→fl、`Y`→ffi、`Z`→ffl。
 *
 * 只有在字体结构特征命中 [isLigaturePlaceholderFont] 时才允许替换；普通字体里的真实
 * 大写 V/W/X/Y/Z（如 `Vatican`、`William`、`Western`）必须原样保留。
 */
object PdfLigatureRepair {
    private val placeholderGlyphs = setOf("V", "W", "X", "Y", "Z")
    private val normalUppercaseGlyphs = ('A'..'U').map(Char::toString).toSet()
    private const val MIN_PLACEHOLDER_GLYPHS = 2
    private val replacements = mapOf(
        'V' to "ff",
        'W' to "fi",
        'X' to "fl",
        'Y' to "ffi",
        'Z' to "ffl"
    )

    /**
     * 依据 `/Encoding /Differences` 的字形名判断是否为连字占位字体：
     * 只含 `/V`..`/Z` 中的占位字形（至少两个，覆盖完整字体与只带局部连字的子集）、
     * 且缺 `/A`../`/U` 这些正常大写字母。只看字体结构特征，不依赖字体名或 PDF 文件名。
     */
    fun isLigaturePlaceholderFont(differences: List<String>): Boolean {
        val names = differences.asSequence()
            .map { it.trim().removePrefix("/") }
            .filter { it.isNotEmpty() }
            .toSet()
        val placeholderCount = placeholderGlyphs.count { it in names }
        if (placeholderCount < MIN_PLACEHOLDER_GLYPHS) return false
        return names.none { it in normalUppercaseGlyphs }
    }

    /** 把占位字体里的 V/W/X/Y/Z 替换为实际连字；其他字符原样保留。 */
    fun mapPlaceholderGlyphs(text: String): String {
        if (text.none { it in replacements }) return text
        return buildString(text.length) {
            for (ch in text) {
                val ligature = replacements[ch]
                if (ligature != null) append(ligature) else append(ch)
            }
        }
    }

    /** 对已知属于同一字体的整段文本，按差异表特征决定是否映射；普通字体原样返回。 */
    fun repair(text: String, differences: List<String>): String =
        if (isLigaturePlaceholderFont(differences)) mapPlaceholderGlyphs(text) else text

    /**
     * 修复一个词：每个片段对应一个 TextPosition 的 unicode 与该字体是否被判为占位字体。
     * PDFBox 会把同一词内多个 TextPosition 的 unicode 拼起来并做归一化；只有原样拼接
     * 与归一化后的 [word] 一致时才按片段修复，否则保守返回 [word] 以保留归一化结果。
     */
    fun repairWord(word: String, segments: List<Pair<String, Boolean>>): String {
        if (segments.none { it.second }) return word
        if (segments.joinToString("") { it.first } != word) return word
        return buildString(word.length) {
            for ((text, placeholderFont) in segments) {
                append(if (placeholderFont) mapPlaceholderGlyphs(text) else text)
            }
        }
    }
}
