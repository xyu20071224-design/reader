package com.linguareader.shared.importer

import org.jsoup.nodes.Element

/**
 * Render Word equations as grouped, selectable Unicode expressions. Structural
 * glyphs (brackets, fraction bars, radicals, etc.) are not part of m:t.
 * Only escaped content is emitted, never Word markup or arbitrary attributes.
 */
internal fun docxMath(root: Element, depth: Int, run: (Element, Int) -> String): String {
    fun render(el: Element, level: Int): String {
        require(level < 128) { "DOCX 正文嵌套过深" }
        val name = el.localName
        if (name == "r" || name == "t" || name == "sym") return run(el, level)
        if (name.endsWith("Pr") || name == "del") return ""
        fun part(child: String) = el.child(child)?.let { render(it, level + 1) }.orEmpty()
        fun contents(child: String? = null, separator: String = "") = el.children()
            .filter { child == null || it.localName == child }
            .joinToString(separator) { render(it, level + 1) }
        val properties = el.child(name + "Pr")
        // An explicit empty delimiter suppresses that side. Limit separator expansion
        // to a single code point, including non-BMP mathematical characters.
        fun character(key: String, default: String): String {
            val value = properties?.child(key)?.value("val") ?: return default
            if (value.isEmpty()) return ""
            return escapeHtml(value.substring(0, Character.charCount(value.codePointAt(0))))
        }
        fun enabled(key: String) = properties?.child(key)?.value("val")?.let { it !in setOf("0", "false", "off") } == true
        fun scripts() = buildString {
            if (!enabled("subHide")) append(docxScript(part("sub"), false))
            if (!enabled("supHide")) append(docxScript(part("sup"), true))
        }
        return when (name) {
            "oMathPara" -> "<span class=\"lr-docx-display\">${contents(separator = " ")}</span>"
            "oMath" -> contents().takeIf { it.isNotBlank() }?.let { "<span class=\"lr-docx-math\">$it</span>" }.orEmpty()
            "d" -> character("begChr", "(") + contents("e", character("sepChr", "|")) + character("endChr", ")")
            "f" -> if (properties?.child("type")?.value("val") == "noBar") "(${part("num")}¦${part("den")})"
                else "(${part("num")})/(${part("den")})"
            "rad" -> (if (enabled("degHide")) "" else docxScript(part("deg"), true)) + "√(${part("e")})"
            "sSup", "sSub", "sSubSup" -> part("e") + scripts()
            "sPre" -> scripts() + part("e")
            "nary" -> character("chr", "∫") + scripts() + part("e")
            "limLow", "limUpp" -> part("e") + docxScript(part("lim"), name == "limUpp")
            "acc" -> part("e") + character("chr", "\u0302")
            "bar" -> part("e") + if (properties?.child("pos")?.value("val") == "top") "\u0305" else "\u0332"
            "func" -> part("fName") + " " + part("e")
            "m" -> "[" + contents("mr", "; ") + "]"
            "mr" -> contents("e", ", ")
            "eqArr" -> contents("e", " ; ")
            else -> contents()
        }
    }
    return render(root, depth)
}
