package com.linguareader.shared.importer

import org.jsoup.nodes.Element
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Preserve the shared coordinate system of shapes anchored to one Word paragraph.
 *  Rebuild outlines using only bounded numeric attributes, never Word XML or styles.
 */
internal fun docxShapeFigure(paragraph: Element): String? {
    val shapes = mutableListOf<WordShape>()
    fun collect(node: Element, depth: Int) {
        if (depth >= 128) return
        when (node.localName) {
            "AlternateContent" -> {
                // The ordinary DOCX image/chart importer owns these, including raster previews.
                if (node.selectFirst("*|blip, *|imagedata, *|chart") != null) return
                for (option in node.children()) {
                    val before = shapes.size
                    collect(option, depth + 1)
                    if (shapes.size > before) break
                }
            }
            "anchor", "inline" -> drawingShape(node)?.let(shapes::add)
            "oval", "rect" -> vmlShape(node)?.let(shapes::add)
            "p", "r", "drawing", "pict", "Choice", "Fallback", "ins", "sdt", "sdtContent",
            "hyperlink", "smartTag", "customXml" -> node.children().forEach { collect(it, depth + 1) }
        }
    }
    collect(paragraph, 0)
    if (shapes.isEmpty()) return null
    val left = shapes.minOf { it.cx - it.halfWidth }
    val top = shapes.minOf { it.cy - it.halfHeight }
    val width = shapes.maxOf { it.cx + it.halfWidth } - left
    val height = shapes.maxOf { it.cy + it.halfHeight } - top
    val stroke = maxOf(width, height) / 120
    val pad = stroke * 2
    val viewBox = "${left - pad} ${top - pad} ${width + pad * 2} ${height + pad * 2}"
    val em = (width / 12).coerceIn(10.0, 30.0)
    return buildString {
        append("""<svg xmlns="http://www.w3.org/2000/svg" class="lr-docx-shapes" viewBox="$viewBox" """)
        append("""style="display:block;margin:0.5em auto;width:${em}em;max-width:100%;height:auto;break-inside:avoid" """)
        append("""stroke="currentColor" stroke-width="$stroke" fill="none">""")
        for (shape in shapes) with(shape) {
            if (ellipse) append("""<ellipse cx="$cx" cy="$cy" rx="${w / 2}" ry="${h / 2}"""")
            else append("""<rect x="$x" y="$y" width="$w" height="$h"""")
            if (degrees != 0.0) append(""" transform="rotate($degrees $cx $cy)"""")
            append("/>")
        }
        append("</svg>")
    }
}

private class WordShape(
    val ellipse: Boolean, val x: Double, val y: Double, val w: Double, val h: Double, val degrees: Double
) {
    val cx = x + w / 2
    val cy = y + h / 2
    // Rotated bounding rectangle also encloses a rotated ellipse.
    private val c = abs(cos(Math.toRadians(degrees)))
    private val s = abs(sin(Math.toRadians(degrees)))
    val halfWidth = (c * w + s * h) / 2
    val halfHeight = (s * w + c * h) / 2
}

private fun drawingShape(frame: Element): WordShape? {
    val shape = frame.child("graphic")?.child("graphicData")?.child("wsp") ?: return null
    val props = shape.child("spPr") ?: return null
    val type = props.child("prstGeom")?.attr("prst")
    if (type != "ellipse" && type != "rect") return null
    if (shape.child("txbx") != null || props.child("blipFill") != null) return null
    val extent = frame.child("extent") ?: return null
    fun size(key: String) = extent.attr(key).toIntOrNull()?.takeIf { it > 0 }?.div(12700.0)
    fun offset(axis: String) =
        (frame.child(axis)?.child("posOffset")?.text()?.toIntOrNull() ?: 0) / 12700.0
    val degrees = (props.child("xfrm")?.attr("rot")?.toIntOrNull() ?: 0) / 60000.0
    return WordShape(type == "ellipse", offset("positionH"), offset("positionV"),
        size("cx") ?: return null, size("cy") ?: return null, degrees)
}

private fun vmlShape(shape: Element): WordShape? {
    if (shape.child("imagedata") != null || shape.child("textbox") != null) return null
    val style = shape.attr("style").split(';').associate {
        it.substringBefore(':').trim().lowercase() to it.substringAfter(':', "").trim().lowercase()
    }
    if (style["visibility"] == "hidden") return null
    fun points(key: String): Double? {
        val value = style[key] ?: return null
        val factor = when (value.takeLast(2)) {
            "pt" -> 1.0
            "px" -> 0.75
            "in" -> 72.0
            "cm" -> 72.0 / 2.54
            "mm" -> 72.0 / 25.4
            else -> return null
        }
        val pt = (value.dropLast(2).toDoubleOrNull() ?: return null) * factor
        return pt.takeIf { abs(it) in 0.001..200000.0 }
    }
    val angle = style["rotation"]?.toDoubleOrNull()?.takeIf { it.isFinite() } ?: 0.0
    return WordShape(shape.localName == "oval", points("margin-left") ?: points("left") ?: 0.0,
        points("margin-top") ?: points("top") ?: 0.0, points("width")?.takeIf { it > 0 } ?: return null,
        points("height")?.takeIf { it > 0 } ?: return null, angle % 360)
}
