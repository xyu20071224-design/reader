package com.linguareader.shared.importer

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PdfLigatureRepairTest {
    // 真实样本 /F3（EEPLBB+AdvP49892F）的 /Encoding /Differences 名称。
    private val ligaturePlaceholderDifferences = listOf(
        "comma", "hyphen", "two",
        "V", "W", "X", "Y", "Z",
        "a", "b", "c", "d", "e", "f", "g", "h", "i",
        "k", "l", "m", "n", "o", "p", "r", "s", "t", "u", "v", "w", "x", "y", "z"
    )

    // 真实样本 /F2（EEPLBA+AdvP45A692）的差异名称（含完整 A-Z）。
    private val normalFontDifferences = listOf(
        "A", "B", "C", "D", "E", "F", "G", "H", "I", "J", "K", "L", "M",
        "N", "O", "P", "Q", "R", "S", "T", "U", "V", "W", "X", "Y", "Z",
        "a", "b", "c", "d", "e", "f", "g", "h", "i", "j", "k", "l", "m",
        "n", "o", "p", "q", "r", "s", "t", "u", "v", "w", "x", "y", "z"
    )

    @Test
    fun detectsLigaturePlaceholderFontByDifferencesStructure() {
        assertTrue(PdfLigatureRepair.isLigaturePlaceholderFont(ligaturePlaceholderDifferences))
        assertTrue(
            PdfLigatureRepair.isLigaturePlaceholderFont(
                ligaturePlaceholderDifferences.map { "/$it" }
            )
        )
        // 只有 V..Z 等子集字形、没有任何 A..U 正常大写字母。
        assertTrue(PdfLigatureRepair.isLigaturePlaceholderFont(listOf("V", "W", "X", "Y", "Z", "a", "e")))
        // 真实样本的第二个局部占位子集（EFCFHF+AdvP498D83）只带 /V /W /X。
        assertTrue(PdfLigatureRepair.isLigaturePlaceholderFont(listOf("V", "W", "X")))
        assertTrue(PdfLigatureRepair.isLigaturePlaceholderFont(listOf("/V", "/W")))
    }

    @Test
    fun normalFontsAreNotDetectedAsLigaturePlaceholder() {
        assertFalse(PdfLigatureRepair.isLigaturePlaceholderFont(normalFontDifferences))
        assertFalse(PdfLigatureRepair.isLigaturePlaceholderFont(emptyList()))
        // 单个 V..Z 大写字母加普通小写（普通子集字体只用到 W 这类情况）不算。
        assertFalse(PdfLigatureRepair.isLigaturePlaceholderFont(listOf("W", "a", "e", "i", "l")))
        // 没有占位字形不算。
        assertFalse(PdfLigatureRepair.isLigaturePlaceholderFont(listOf("a", "b", "c")))
        // 含任一正常大写 A..U 就不算。
        assertFalse(
            PdfLigatureRepair.isLigaturePlaceholderFont(
                listOf("A", "V", "W", "X", "Y", "Z", "a", "b")
            )
        )
        assertFalse(
            PdfLigatureRepair.isLigaturePlaceholderFont(
                listOf("I", "V", "X")
            )
        )
        // 真实样本 /F7 风格的局部大写子集（不含 V..Z）。
        assertFalse(
            PdfLigatureRepair.isLigaturePlaceholderFont(
                listOf("B", "C", "D", "E", "G", "H", "K", "L", "M", "P", "R", "S", "T", "a", "e")
            )
        )
    }

    @Test
    fun mapsOnlyPlaceholderGlyphsToLigatures() {
        assertEquals("ff", PdfLigatureRepair.mapPlaceholderGlyphs("V"))
        assertEquals("fi", PdfLigatureRepair.mapPlaceholderGlyphs("W"))
        assertEquals("fl", PdfLigatureRepair.mapPlaceholderGlyphs("X"))
        assertEquals("ffi", PdfLigatureRepair.mapPlaceholderGlyphs("Y"))
        assertEquals("ffl", PdfLigatureRepair.mapPlaceholderGlyphs("Z"))
        assertEquals("ff fi fl ffi ffl", PdfLigatureRepair.mapPlaceholderGlyphs("V W X Y Z"))
        assertEquals(
            "differs effect influence officers baffling",
            PdfLigatureRepair.mapPlaceholderGlyphs("diVers eVect inXuence oYcers baZing")
        )
        assertEquals("first", PdfLigatureRepair.mapPlaceholderGlyphs("Wrst"))
        assertEquals("final", PdfLigatureRepair.mapPlaceholderGlyphs("Wnal"))
        assertEquals("unchanged lowercase", PdfLigatureRepair.mapPlaceholderGlyphs("unchanged lowercase"))
    }

    @Test
    fun repairLeavesNormalFontUppercaseLettersIntact() {
        val text = "Vatican William Western Wittenberg Word Zurich Zwingli"
        assertEquals(text, PdfLigatureRepair.repair(text, normalFontDifferences))
        assertEquals(text, PdfLigatureRepair.repair(text, listOf("B", "C", "D")))
        assertEquals("VZ", PdfLigatureRepair.repair("VZ", listOf<String>()))
    }

    @Test
    fun repairAppliesLigatureMappingOnlyForPlaceholderFont() {
        assertEquals(
            "differs",
            PdfLigatureRepair.repair("diVers", ligaturePlaceholderDifferences)
        )
        assertEquals(
            "identified scientific",
            PdfLigatureRepair.repair("identiWed scientiWc", ligaturePlaceholderDifferences)
        )
    }

    @Test
    fun repairWordUsesPerPositionFontFlags() {
        assertEquals(
            "identified",
            PdfLigatureRepair.repairWord(
                "identiWed",
                listOf("identi" to false, "W" to true, "ed" to false)
            )
        )
        assertEquals(
            "Wolff",
            PdfLigatureRepair.repairWord(
                "WolV",
                listOf("Wol" to false, "V" to true)
            )
        )
        assertEquals(
            "Vatican",
            PdfLigatureRepair.repairWord(
                "Vatican",
                listOf("Vatican" to false)
            )
        )
        assertEquals(
            "first",
            PdfLigatureRepair.repairWord(
                "Wrst",
                listOf("W" to true, "rst" to false)
            )
        )
    }

    @Test
    fun repairWordIsConservativeWhenNormalizedTextDiffersFromRawSegments() {
        // PDFBox normalizeWord 可能改写文本；原样拼接对不上时保留归一化后的文本。
        assertEquals(
            "normalized",
            PdfLigatureRepair.repairWord(
                "normalized",
                listOf("normali" to false, "V" to true, "ed" to false)
            )
        )
        assertEquals("Vatican", PdfLigatureRepair.repairWord("Vatican", emptyList()))
    }
}
