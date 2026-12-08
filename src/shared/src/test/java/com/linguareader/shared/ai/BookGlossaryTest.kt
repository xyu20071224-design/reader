package com.linguareader.shared.ai

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BookGlossaryTest {
    @Test
    fun `glossary json round trip`() {
        val glossary = BookGlossary(
            bookId = "book-1",
            entries = listOf(
                GlossaryEntry(
                    term = "Harry Potter",
                    translation = "哈利·波特",
                    kind = "character",
                    origin = "auto"
                ),
                GlossaryEntry(
                    term = "Hermione",
                    translation = "",
                    kind = "character",
                    origin = "manual",
                    enabled = false
                )
            )
        )

        assertEquals(glossary, BookGlossary.fromJson(JSONObject(glossary.toJson().toString())))
    }

    @Test
    fun `matchesIn prefers longest term and avoids overlap`() {
        val glossary = BookGlossary(
            bookId = "book-1",
            entries = listOf(
                GlossaryEntry(term = "Ministry", translation = "部"),
                GlossaryEntry(term = "Ministry of Magic", translation = "魔法部"),
                GlossaryEntry(term = "Hogwarts", translation = "霍格沃茨")
            )
        )

        val matches = glossary.matchesIn("The Ministry of Magic is near Hogwarts.")
        val matched = matches.map { it.entry.term }

        assertTrue(matched.contains("Ministry of Magic"))
        assertTrue(!matched.contains("Ministry"))
        assertTrue(matched.contains("Hogwarts"))
    }

    @Test
    fun `matchesIn keeps original surface casing`() {
        val glossary = BookGlossary(
            bookId = "book-1",
            entries = listOf(GlossaryEntry(term = "Harry Potter", translation = "哈利·波特"))
        )

        val match = glossary.matchesIn("harry potter opened the door").single()

        assertEquals("harry potter", match.text)
    }

    @Test
    fun `typographic matching preserves every original text range`() {
        val glossary = BookGlossary("book-1", listOf(GlossaryEntry("Bilbo's gold", "比尔博的黄金")))
        val sentence = "  ＢＩＬＢＯ’s\u00A0  gold and Bilbo's gold."

        val matches = glossary.matchesIn(sentence)

        assertEquals(listOf("ＢＩＬＢＯ’s\u00A0  gold", "Bilbo's gold"), matches.map { it.text })
        assertEquals(2, matches.first().start)
        assertEquals(sentence.indexOf(" and"), matches.first().endExclusive)
        matches.forEach { assertEquals(it.text, sentence.substring(it.start, it.endExclusive)) }
        assertTrue(glossary.matchesIn("Underbilbo’s gold.").isEmpty())
    }

    @Test
    fun `older typographic duplicates keep a manual edit and normalize alias links`() {
        val manual = GlossaryEntry("Bilbo’s\u00A0 gold", "手动译法", enabled = false, updatedAt = 10L)
        val glossary = BookGlossary("book-1", listOf(
            GlossaryEntry("BILBO'S GOLD", "自动译法", origin = "auto", updatedAt = 20L),
            manual,
            GlossaryEntry("Baggins", aliasOf = "bilbo’s\u00A0 gold")
        ))

        val cleaned = glossary.sanitized()

        assertEquals(listOf(manual, GlossaryEntry("Baggins", aliasOf = manual.key)), cleaned.entries)
        assertEquals(cleaned, cleaned.sanitized())
    }

    @Test
    fun `formatting normalization does not remove meaningful punctuation`() {
        val spellings = listOf("Baggins, Bilbo", "Baggins Bilbo", "Baggins–Bilbo", "Baggins-Bilbo")
        val glossary = BookGlossary("book-1", spellings.map { GlossaryEntry(it) })

        assertEquals(spellings, glossary.sanitized().entries.map { it.term })
    }

    @Test
    fun `disabled entries are ignored`() {
        val glossary = BookGlossary(
            bookId = "book-1",
            entries = listOf(
                GlossaryEntry(term = "Hogwarts", translation = "霍格沃茨", enabled = false)
            )
        )

        assertTrue(glossary.matchesIn("Hogwarts is far away.").isEmpty())
    }

    @Test
    fun `sanitized drops auto-imported function words that used to become characters`() {
        val glossary = BookGlossary(
            bookId = "book-1",
            entries = listOf(
                GlossaryEntry(term = "And", kind = "character", origin = "local"),
                GlossaryEntry(term = "As", kind = "character", origin = "auto"),
                GlossaryEntry(term = "At", kind = "character", origin = "auto"),
                GlossaryEntry(term = "Frodo", kind = "character", origin = "auto")
            )
        )

        val kept = glossary.sanitized().entries.map { it.term }

        assertEquals(listOf("Frodo"), kept)
    }

    @Test
    fun `sanitized never touches manual entries`() {
        val glossary = BookGlossary(
            bookId = "book-1",
            entries = listOf(
                GlossaryEntry(term = "So", kind = "character", origin = "manual")
            )
        )

        assertEquals(listOf("So"), glossary.sanitized().entries.map { it.term })
    }
}
