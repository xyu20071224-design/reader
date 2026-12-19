package com.linguareader.shared.importer

import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DocxShapesTest {
    private fun figure(content: String) = docxShapeFigure(
        Jsoup.parse("<w:p><w:r>$content</w:r></w:p>", "", Parser.xmlParser()).child(0)
    )

    private fun oval(x: Int, y: Int, w: Int, h: Int, rot: Int = 0) = """
        <mc:AlternateContent>
          <mc:Choice Requires="wps"><w:drawing><wp:anchor>
            <wp:positionH relativeFrom="column"><wp:posOffset>$x</wp:posOffset></wp:positionH>
            <wp:positionV relativeFrom="paragraph"><wp:posOffset>$y</wp:posOffset></wp:positionV>
            <wp:extent cx="$w" cy="$h"/>
            <a:graphic><a:graphicData><wps:wsp><wps:spPr>
              <a:xfrm rot="$rot"/><a:prstGeom prst="ellipse"/>
            </wps:spPr></wps:wsp></a:graphicData></a:graphic>
          </wp:anchor></w:drawing></mc:Choice>
          <mc:Fallback><w:pict><v:oval style="width:63pt;height:40pt"/></w:pict></mc:Fallback>
        </mc:AlternateContent>
    """

    @Test fun nestedEllipsesKeepTheirPositionsAndOnlyRenderOneBranch() {
        val html = figure(
            oval(854075, 127635, 253365, 342265, 16200000) +
                oval(571500, 45720, 800100, 508000)
        )!!
        val svg = Jsoup.parse(html, "", Parser.xmlParser()).child(0)
        assertEquals("svg", svg.tagName())
        assertEquals("currentColor", svg.attr("stroke"))
        assertEquals("none", svg.attr("fill"))
        val ellipses = svg.select("ellipse")
        assertEquals(2, ellipses.size)
        val inner = ellipses.first()!!
        val outer = ellipses.last()!!
        // EMU to point conversion, rotation about the shape's own centre.
        assertEquals(77.225, inner.attr("cx").toDouble(), 0.001)
        assertEquals(23.525, inner.attr("cy").toDouble(), 0.001)
        assertEquals(9.975, inner.attr("rx").toDouble(), 0.001)
        assertEquals(13.475, inner.attr("ry").toDouble(), 0.001)
        assertTrue(inner.attr("transform").startsWith("rotate(270"))
        assertEquals(76.5, outer.attr("cx").toDouble(), 0.001)
        assertEquals(23.6, outer.attr("cy").toDouble(), 0.001)
        val (x, y, width, height) = svg.attr("viewBox").split(' ').map(String::toDouble)
        assertTrue(x < 45 && y < 3.6 && x + width > 108 && y + height > 43.6)
    }

    @Test fun vmlFallbackOnlyEmitsValidatedGeometry() {
        val html = figure("""
            <mc:AlternateContent><mc:Choice Requires="foo"><foo:other/></mc:Choice>
            <mc:Fallback><w:pict>
              <v:oval id="private" style="margin-left:3pt;margin-top:-5pt;width:12pt;height:10pt;rotation:-90;fill:url(https://invalid)"/>
              <v:rect style="width:1in;height:2cm" onclick="bad()"/>
            </w:pict></mc:Fallback></mc:AlternateContent>
        """)!!
        val svg = Jsoup.parse(html, "", Parser.xmlParser())
        assertEquals("9.0", svg.selectFirst("ellipse")!!.attr("cx"))
        assertEquals("72.0", svg.selectFirst("rect")!!.attr("width"))
        for (word in listOf("private", "url(", "https:", "onclick", "bad()")) assertFalse(word in html)
    }

    @Test fun ignoresMalformedDimensionsDeletedDrawingsAndOrdinaryImages() {
        assertNull(figure("<w:del>${oval(0, 0, 12700, 12700)}</w:del>"))
        assertNull(figure("""<w:pict><v:oval style="width:NaNpt;height:4pt"/></w:pict>"""))
        assertNull(figure("""<w:pict><v:oval style="width:5pt;height:0"/></w:pict>"""))
        assertNull(figure("""<w:pict><v:rect style="width:20pt;height:4pt"><v:imagedata r:id="pic"/></v:rect></w:pict>"""))
        val withPreview = oval(0, 0, 12700, 12700).replace("<v:oval", """<v:imagedata r:id="img"/><v:oval""")
        assertNull(figure(withPreview))
        val picture = oval(0, 0, 12700, 12700).replace("wps:wsp", "pic:pic")
            .replace("<wps:spPr>", "<pic:blipFill><a:blip/></pic:blipFill><wps:spPr>")
        assertNull(figure(picture))
    }
}
