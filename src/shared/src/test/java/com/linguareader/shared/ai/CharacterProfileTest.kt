package com.linguareader.shared.ai

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * M2 model tests (PLAN-MULTI-VOICE §9): character-profile JSON round trips,
 * the manual-wins merge into the glossary roster, and the chapter speaker-tag
 * cache format.
 */
class CharacterProfileTest {

    private val gandalf = CharacterProfile(
        name = "Gandalf",
        aliases = listOf("Mithrandir"),
        gender = "male",
        ageGroup = "elderly",
        style = listOf("deep", "calm"),
        importance = CharacterProfile.IMPORTANCE_MAJOR,
        language = "en",
        confidence = 0.9f,
        origin = "auto",
        voiceDesign = "低音，语速从容，辅音清楚。"
    )

    @Test
    fun `character profile json round trip`() {
        assertEquals(gandalf, CharacterProfile.fromJson(JSONObject(gandalf.toJson().toString())))
    }

    @Test
    fun `character profile defaults are stable`() {
        val bare = CharacterProfile.fromJson(JSONObject("{\"name\":\"Frodo\"}"))
        assertEquals("Frodo", bare.name)
        assertEquals(CharacterProfile.IMPORTANCE_MINOR, bare.importance)
        assertEquals("en", bare.language)
        assertEquals("auto", bare.origin)
        assertEquals("", bare.voiceDesign)
        assertEquals(1, bare.importanceRank)
        assertEquals(3, gandalf.importanceRank)
    }

    @Test
    fun `book context profile carries character profiles`() {
        val profile = BookContextProfile(
            bookId = "book-1",
            bookTitle = "LOTR",
            characters = listOf(ContextTerm("Gandalf", "甘道夫")),
            characterProfiles = listOf(gandalf),
            source = "deepseek"
        )
        val restored = BookContextProfile.fromJson(JSONObject(profile.toJson().toString()))
        assertEquals(profile, restored)
        assertEquals(listOf(gandalf), restored.characterProfiles)
    }

    @Test
    fun `nameless profiles are dropped when parsing`() {
        val json = JSONObject(
            "{\"bookId\":\"b\",\"bookTitle\":\"t\"," +
                "\"characterProfiles\":[{\"name\":\"\"},{\"name\":\"Frodo\"}]}"
        )
        val restored = BookContextProfile.fromJson(json)
        assertEquals(listOf("Frodo"), restored.characterProfiles.map { it.name })
    }

    @Test
    fun `glossary entry round trips character fields`() {
        val entry = GlossaryEntry(
            term = "Gandalf",
            translation = "甘道夫",
            kind = GlossaryEntry.KIND_CHARACTER,
            origin = "auto",
            aliases = listOf("Mithrandir"),
            gender = "male",
            ageGroup = "elderly",
            style = listOf("deep"),
            importance = "major",
            language = "zh",
            voiceDesign = gandalf.voiceDesign
        )
        assertEquals(entry, GlossaryEntry.fromJson(JSONObject(entry.toJson().toString())))
    }

    @Test
    fun `auto entries take the whole profile`() {
        val entry = GlossaryEntry(term = "Gandalf", kind = "character", origin = "auto")
        val merged = entry.mergeProfile(gandalf)
        assertEquals("male", merged.gender)
        assertEquals("elderly", merged.ageGroup)
        assertEquals(listOf("deep", "calm"), merged.style)
        assertEquals("major", merged.importance)
        assertEquals(listOf("Mithrandir"), merged.aliases)
        assertEquals(gandalf.voiceDesign, merged.characterProfile()?.voiceDesign)
        assertEquals(gandalf.voiceDesign, merged.mergeProfile(gandalf.copy(voiceDesign = "")).voiceDesign)
    }

    @Test
    fun `manual entries keep their own values and only fill blanks`() {
        val manual = GlossaryEntry(
            term = "Gandalf",
            kind = GlossaryEntry.KIND_CHARACTER,
            origin = "manual",
            gender = "female",
            style = listOf("bright"),
            aliases = listOf("Grey Pilgrim"),
            voiceDesign = "明亮清晰的中音，轻快。"
        )
        val merged = manual.mergeProfile(gandalf)
        // User-chosen values win …
        assertEquals("female", merged.gender)
        assertEquals(listOf("bright"), merged.style)
        // … blanks are filled from the profile …
        assertEquals("elderly", merged.ageGroup)
        assertEquals("major", merged.importance)
        // … and aliases are unioned so recognition only ever improves.
        assertEquals(listOf("Grey Pilgrim", "Mithrandir"), merged.aliases)
        assertEquals(manual.voiceDesign, merged.voiceDesign)
    }

    @Test
    fun `character profile view is limited to character entries`() {
        val character = GlossaryEntry(term = "Frodo", kind = GlossaryEntry.KIND_CHARACTER)
        assertEquals("Frodo", character.characterProfile()?.name)
        assertEquals(CharacterProfile.IMPORTANCE_MINOR, character.characterProfile()?.importance)
        assertNull(GlossaryEntry(term = "Shire", kind = "place").characterProfile())
    }

    @Test
    fun `profiles from several segments merge into one`() {
        val first = CharacterProfile(name = "Gandalf", gender = "male", importance = "minor")
        val second = CharacterProfile(
            name = "Gandalf",
            aliases = listOf("Mithrandir"),
            ageGroup = "elderly",
            style = listOf("deep"),
            importance = "major",
            confidence = 0.8f,
            voiceDesign = gandalf.voiceDesign
        )
        val merged = first.mergedWith(second)
        assertEquals("male", merged.gender)
        assertEquals("elderly", merged.ageGroup)
        assertEquals(listOf("Mithrandir"), merged.aliases)
        assertEquals(listOf("deep"), merged.style)
        assertEquals("major", merged.importance)
        assertEquals(0.8f, merged.confidence)
        assertEquals(gandalf.voiceDesign, merged.voiceDesign)
        assertEquals(gandalf.voiceDesign, merged.mergedWith(second.copy(voiceDesign = "更响亮。")).voiceDesign)
    }

    @Test
    fun `book context requests and reads voice designs in the existing chat`() = runBlocking {
        val dialogue = "林舟把话说得很慢，每个字都清楚。"
        val design = "语速偏慢，逐字吐字清楚。"
        var requests = 0
        val translator = object : JsonChatTranslator("", "", "", "Context fixture") {
            override val id = "context-fixture"

            override suspend fun chat(
                system: String,
                user: String,
                jsonMode: Boolean,
                readTimeoutMs: Int,
                maxTokens: Int?
            ): JSONObject {
                requests++
                assertTrue(system.contains("\"voiceDesign\""))
                assertTrue(user.contains(dialogue))
                return JSONObject()
                    .put("characterProfiles", JSONArray()
                        .put(JSONObject().put("name", "林舟").put("voiceDesign", design))
                        .put(JSONObject().put("name", "苏雨").put("voiceDesign", JSONArray().put("假描述")))
                        .put(JSONObject().put("name", "徐白").put("voiceDesign", "啊".repeat(321))))
            }
        }
        val generated = translator.buildBookContext("Test", listOf(ChapterText(0, "First", dialogue)))
        assertEquals(1, requests)
        assertEquals(listOf(design, "", ""), generated.characterProfiles.map { it.voiceDesign })
    }

    @Test
    fun `later context segments use prior names and merge an explicitly identified alias`() = runBlocking {
        val design = "音色低沉，停顿清楚。"
        val prompts = mutableListOf<String>()
        val translator = object : JsonChatTranslator("", "", "", "Context fixture") {
            override val id = "context-fixture"

            override suspend fun chat(
                system: String,
                user: String,
                jsonMode: Boolean,
                readTimeoutMs: Int,
                maxTokens: Int?
            ): JSONObject {
                prompts += user
                assertTrue(system.contains("相同头衔合并"))
                val first = prompts.size == 1
                val role = if (first) {
                    CharacterProfile("老周", gender = "male", voiceDesign = design)
                } else {
                    CharacterProfile("周明", aliases = listOf("老周", "周师傅"), gender = "male")
                }
                return BookContextProfile(
                    bookId = "",
                    bookTitle = "",
                    characters = listOf(ContextTerm(role.name, note = "渡口的船工")),
                    characterProfiles = listOf(role)
                ).toJson()
            }
        }

        val profile = translator.buildBookContext(
            "Test",
            listOf(
                ChapterText(0, "First", "老周在渡口等船。" + "风".repeat(13_000)),
                ChapterText(1, "Second", "船工周明就是大家称呼的老周。" + "雨".repeat(13_000))
            )
        )
        assertEquals(2, prompts.size)
        assertTrue(prompts[1].contains("老周 | 渡口的船工"))
        assertEquals(listOf("周明"), profile.characters.map { it.term })
        val role = profile.characterProfiles.single()
        assertEquals("周明", role.name)
        assertEquals(setOf("老周", "周师傅"), role.aliases.toSet())
        assertEquals(design, role.voiceDesign)
    }

    @Test
    fun `older profiles resolve chained names and keep the canonical translation`() {
        val saved = BookContextProfile(
            bookId = "saved",
            bookTitle = "Test",
            characters = listOf(
                ContextTerm("Wren", "小鹪鹩"),
                ContextTerm("Ari", "阿里"),
                ContextTerm("Ari Bell", "阿里·贝尔")
            ),
            characterProfiles = listOf(
                CharacterProfile("Wren", voiceDesign = "语速快、吐字清楚。"),
                CharacterProfile("Ari", aliases = listOf("Wren"), style = listOf("lively")),
                CharacterProfile("Ari Bell", aliases = listOf("Ari"), gender = "female")
            )
        )
        val restored = BookContextProfile.fromJson(saved.toJson())
        assertEquals(listOf(ContextTerm("Ari Bell", "阿里·贝尔")), restored.characters)
        assertEquals("Ari Bell", restored.characterProfiles.single().name)
        assertEquals(setOf("Ari", "Wren"), restored.characterProfiles.single().aliases.toSet())
        assertEquals("语速快、吐字清楚。", restored.characterProfiles.single().voiceDesign)
        assertEquals(restored, BookContextProfile.fromJson(restored.toJson()))
    }

    @Test
    fun `shared aliases and conflicting identities keep distinct roles`() {
        val profile = BookContextProfile(
            bookId = "",
            bookTitle = "Test",
            characters = emptyList(),
            places = listOf(ContextTerm("北岸")),
            characterProfiles = listOf(
                CharacterProfile("周明", aliases = listOf("老周", "北岸"), gender = "male"),
                CharacterProfile("周亮", aliases = listOf("老周", "吴瑶"), gender = "male"),
                CharacterProfile("老周"),
                CharacterProfile("吴瑶", gender = "female"),
                CharacterProfile("周明远")
            )
        )
        val fixed = profile.withCanonicalCharacters()
        assertEquals(profile.characterProfiles.map { it.name }, fixed.characterProfiles.map { it.name })
        assertTrue(fixed.characterProfiles.all { it.aliases.isEmpty() })
        assertEquals(fixed, fixed.withCanonicalCharacters())
    }

    @Test
    fun `chapter speaker tags json round trip`() {
        val tags = ChapterSpeakerTags(
            chapterIndex = 3,
            speakers = listOf("narrator", "Gandalf", "dialogue"),
            source = ChapterSpeakerTags.SOURCE_LLM,
            updatedAt = 1_700_000_000_000L
        )
        assertEquals(tags, ChapterSpeakerTags.fromJson(JSONObject(tags.toJson().toString())))
    }

    @Test
    fun `broken tag json degrades to an empty rule entry`() {
        val tags = ChapterSpeakerTags.fromJson(JSONObject("{}"))
        assertEquals(-1, tags.chapterIndex)
        assertTrue(tags.speakers.isEmpty())
        assertEquals(ChapterSpeakerTags.SOURCE_RULE, tags.source)
    }
}
