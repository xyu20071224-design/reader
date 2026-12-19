package com.linguareader.shared.importer

import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode

// Word stores legacy Symbol glyphs as byte indices, often with a U+F000 offset.
// Keep the distinction between relation symbols (→, ⇒), Greek variants and negation.
private val symbolGlyphs = buildMap<Int, Char> {
    fun row(first: Int, chars: String) = chars.forEachIndexed { index, c -> put(first + index, c) }
    row(0x20, " !∀#∃%&∋()∗+,−./")
    row(0x30, "0123456789:;<=>?")
    row(0x40, "≅ΑΒΧΔΕΦΓΗΙϑΚΛΜΝΟ")
    row(0x50, "ΠΘΡΣΤΥςΩΞΨΖ[∴]⊥_")
    row(0x60, "‾αβχδεφγηιϕκλμνο")
    row(0x70, "πθρστυϖωξψζ{|}∼")
    row(0xA0, "€ϒ′≤⁄∞ƒ♣♦♥♠↔←↑→↓")
    row(0xB0, "°±″≥×∝∂•÷≠≡≈…⏐⎯↵")
    row(0xC0, "ℵℑℜ℘⊗⊕∅∩∪⊃⊇⊄⊂⊆∈∉")
    row(0xD0, "∠∇®©™∏√⋅¬∧∨⇔⇐⇑⇒⇓")
    row(0xE0, "◊⟨®©™∑⎛⎜⎝⎡⎢⎣⎧⎨⎩⎪")
    row(0xF1, "⟩∫⌠⎮⌡⎞⎟⎠⎤⎥⎦⎫⎬⎭")
}

private val symbolFonts = setOf("symbol", "symbolps", "symbolmt")
private fun glyph(font: String, value: Int): String {
    val index = if (value in 0xF000..0xF0FF) value - 0xF000 else value
    if (font in symbolFonts) symbolGlyphs[index]?.let { return it.toString() }
    if (font == "wingdings" && index == 0x4A) return "☺"
    if (value in 0x20..0x10FFFF && value !in 0xD800..0xF8FF && value !in 0xFFFE..0xFFFF &&
        !(index < 256 && (font in symbolFonts || font == "wingdings"))
    ) return String(Character.toChars(value))
    return "[U+" + value.toString(16).uppercase().padStart(4, '0') + "]"
}

internal fun docxSymbol(el: Element): String {
    val code = el.value("char").takeIf { it.length in 1..6 }?.toIntOrNull(16)
        ?.takeIf { it in 0..0x10FFFF } ?: return "�"
    return escapeHtml(glyph(el.value("font").trim().lowercase(), code))
}

internal fun docxRunText(el: Element): String {
    val text = el.wholeText()
    val fonts = el.parent()?.child("rPr")?.child("rFonts") ?: return escapeHtml(text)
    val ascii = fonts.value("ascii").trim().lowercase()
    val ansi = fonts.value("hAnsi").trim().lowercase().ifBlank { ascii }
    if (ascii !in symbolFonts && ansi !in symbolFonts && ansi != "wingdings") return escapeHtml(text)
    return escapeHtml(buildString {
        for (c in text) when {
            c in '\uF000'..'\uF0FF' && (ansi in symbolFonts || ansi == "wingdings") -> append(glyph(ansi, c.code))
            c in ' '..'~' && ascii in symbolFonts -> append(glyph(ascii, c.code))
            else -> append(c)
        }
    })
}

private val subscript = "0123456789+-=()aehijklmnoprstuvx".zip("₀₁₂₃₄₅₆₇₈₉₊₋₌₍₎ₐₑₕᵢⱼₖₗₘₙₒₚᵣₛₜᵤᵥₓ").toMap()
private val superscript = "0123456789+-=()abcdefghijklmnoprstuvwxyz".zip("⁰¹²³⁴⁵⁶⁷⁸⁹⁺⁻⁼⁽⁾ᵃᵇᶜᵈᵉᶠᵍʰⁱʲᵏˡᵐⁿᵒᵖʳˢᵗᵘᵛʷˣʸᶻ").toMap()

// Some Android serif fonts display Unicode subscript digits as empty boxes.
// Let the browser position ordinary characters; convert only for plain-text consumers.
internal fun docxScript(html: String, upper: Boolean): String {
    if (html.isBlank()) return html
    return if (upper) "<sup>$html</sup>" else "<sub>$html</sub>"
}

/** Only for detached text extraction. The reader DOM retains complex script formatting. */
fun flattenDocxScripts(document: Document) = flattenDocxScripts(document, "")

/** TTS can mark extra plain-text characters to recover offsets in the rendered document. */
internal fun flattenDocxScripts(document: Document, insertionMarker: String) {
    if (!document.body().hasClass("lr-docx-v2")) return
    for (el in document.select("sub,sup").asReversed()) {
        val lower = el.tagName() == "sub"
        val glyphs = if (lower) subscript else superscript
        val value = el.text().replace("\u00ad", "")
        val text = if (value.all { it in glyphs }) buildString {
            value.forEach { append(glyphs.getValue(it)) }
        } else {
            val prefix = if (lower) "_" else "^"
            "$insertionMarker$prefix$insertionMarker($value$insertionMarker)"
        }
        el.replaceWith(TextNode(text))
    }
}
