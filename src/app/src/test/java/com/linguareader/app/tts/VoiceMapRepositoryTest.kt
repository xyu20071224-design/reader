package com.linguareader.app.tts

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * M3 persistence tests (PLAN-MULTI-VOICE §5.3): the mapping is sticky across
 * calls, new characters are added incrementally, locks survive re-assignment,
 * and switching engine recomputes inside the new voice library.
 */
@RunWith(RobolectricTestRunner::class)
class VoiceMapRepositoryTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private val kokoro = VoiceLibrary(
        listOf(
            VoiceInfo("af_maple", "en", "female", quality = 0.6f),
            VoiceInfo("af_sol", "en", "female"),
            VoiceInfo("am_onyx", "en", "male", quality = 0.6f),
            VoiceInfo("am_echo", "en", "male")
        ),
        engine = "server:kokoro"
    )

    private val azure = VoiceLibrary(
        listOf(
            VoiceInfo("en-US-AriaNeural", "en", "female", quality = 0.6f),
            VoiceInfo("en-US-GuyNeural", "en", "male", quality = 0.6f),
            VoiceInfo("en-US-DavisNeural", "en", "male")
        ),
        engine = "azure:chinanorth3"
    )

    private val mimo = VoiceLibrary(
        MiMoVoiceCatalog.presets.map(MiMoVoiceCatalog::asVoiceInfo),
        engine = "mimo@test"
    )

    private fun repository(characters: () -> List<VoiceCharacter>) = VoiceMapRepository(
        context,
        charactersProvider = { characters() },
        cooccurrenceProvider = { emptyMap() }
    )

    private fun gandalf() = VoiceCharacter("Gandalf", "male", importance = "major")
    private fun frodo() = VoiceCharacter("Frodo", "male", importance = "medium")

    @Test
    fun `assignment is persisted and reloaded`() = runBlocking {
        val repository = repository { listOf(gandalf()) }
        val assigned = repository.ensureFor("book-a", kokoro, narratorLanguages = listOf("en"))
        assertNotNull(assigned)
        assertEquals("am_onyx", assigned?.voiceFor("Gandalf"))

        val reloaded = repository.load("book-a")
        assertEquals(assigned, reloaded)
        assertEquals("book-a", reloaded?.bookId)
    }

    @Test
    fun `new characters do not move existing ones`() = runBlocking {
        var roster = listOf(gandalf())
        val repository = repository { roster }
        val first = repository.ensureFor("book-b", kokoro, narratorLanguages = listOf("en"))

        roster = listOf(gandalf(), frodo())
        val second = repository.ensureFor("book-b", kokoro, narratorLanguages = listOf("en"))

        assertEquals(first?.voiceFor("Gandalf"), second?.voiceFor("Gandalf"))
        assertEquals(first?.narratorFor("en"), second?.narratorFor("en"))
        assertNotNull(second?.voiceFor("Frodo"))
        assertTrue(second?.voiceFor("Frodo") != second?.voiceFor("Gandalf"))
    }

    @Test
    fun `a locked voice survives re-assignment`() = runBlocking {
        val repository = repository { listOf(gandalf(), frodo()) }
        repository.ensureFor("book-c", kokoro, narratorLanguages = listOf("en"))
        repository.lock("book-c", "Gandalf", "af_sol")

        val again = repository.ensureFor("book-c", kokoro, narratorLanguages = listOf("en"))
        assertEquals("af_sol", again?.voiceFor("Gandalf"))
        assertTrue(again?.isLocked("gandalf") == true)
    }

    @Test
    fun `switching engine recomputes inside the new library`() = runBlocking {
        val repository = repository { listOf(gandalf(), frodo()) }
        val onKokoro = repository.ensureFor("book-d", kokoro, narratorLanguages = listOf("en"))
        assertTrue(onKokoro?.characterVoice?.values?.all { kokoro.byId(it) != null } == true)

        val onAzure = repository.ensureFor("book-d", azure, narratorLanguages = listOf("en"))
        assertEquals("azure:chinanorth3", onAzure?.engine)
        assertTrue(onAzure?.characterVoice?.values?.all { azure.byId(it) != null } == true)
        assertEquals(onAzure, repository.load("book-d"))
    }

    @Test
    fun `an engine without a voice library keeps playback single voice`() = runBlocking {
        val repository = repository { listOf(gandalf()) }
        assertNull(repository.ensureFor("book-e", VoiceLibrary(emptyList(), "SYSTEM")))
        assertNull(repository.load("book-e"))
    }

    @Test
    fun `reserved voices are left to the manual settings`() = runBlocking {
        val repository = repository { listOf(gandalf()) }
        val map = repository.ensureFor(
            "book-f",
            kokoro,
            narratorLanguages = listOf("en"),
            reserved = setOf("am_onyx")
        )
        assertEquals("am_echo", map?.voiceFor("Gandalf"))
    }

    @Test
    fun `MiMo assigns observed characters and keeps their voices across chapters`() = runBlocking {
        val bookId = "observed-chapters"
        val first = repository { emptyList() }.ensureFor(
            bookId,
            mimo,
            reserved = setOf("冰糖"),
            observedCharacters = listOf(
                VoiceCharacter("林夏", language = TtsLanguage.CHINESE),
                VoiceCharacter("许言", language = TtsLanguage.CHINESE),
                VoiceCharacter(SpeakerRuleTagger.DIALOGUE)
            ),
            preferredNarrators = mapOf(TtsLanguage.CHINESE to "mimo_default")
        )!!
        assertEquals("mimo_default", first.narratorFor("zh"))
        assertEquals(setOf("林夏", "许言"), first.observedCharacters.keys)
        assertEquals(2, first.characterVoice.values.toSet().size)
        assertTrue(first.characterVoice.values.none { it == "mimo_default" || it == "冰糖" })

        val reopened = repository { emptyList() }
        val second = reopened.ensureFor(
            bookId,
            mimo,
            reserved = setOf("mimo_default", "冰糖"),
            observedCharacters = listOf(VoiceCharacter("陈舟", language = TtsLanguage.CHINESE))
        )!!
        assertEquals(first.characterVoice, second.characterVoice.filterKeys { it != "陈舟" })
        assertEquals(3, second.characterVoice.values.toSet().size)
        assertEquals(second, reopened.load(bookId))

        val otherEngine = reopened.ensureFor(bookId, azure)!!
        assertTrue(otherEngine.characterVoice.isEmpty())
        assertEquals(second.observedCharacters, otherEngine.observedCharacters)
    }

    @Test
    fun `MiMo maps aliases to manual characters and respects a locked narrator`() = runBlocking {
        val bookId = "observed-aliases"
        val repository = repository {
            listOf(
                VoiceCharacter("Gandalf", aliases = listOf("Mithrandir", "Frodo", "Guide")),
                frodo().copy(aliases = listOf("Guide"))
            )
        }
        repository.lock(bookId, "Gandalf", "Dean")
        repository.lockNarrator(bookId, "en", "Chloe")

        val map = repository.ensureFor(
            bookId,
            mimo,
            observedCharacters = listOf(
                VoiceCharacter("Mithrandir"),
                VoiceCharacter("Frodo"),
                VoiceCharacter("Guide")
            ),
            preferredNarrators = mapOf("en" to "Mia")
        )!!
        assertTrue(map.observedCharacters.isEmpty())
        assertEquals("Dean", map.voiceFor("MITHRANDIR"))
        assertEquals("Dean", repository.load(bookId)?.voiceFor("Mithrandir"))
        assertEquals("Chloe", map.narratorFor("en"))
        assertTrue(map.voiceFor("Frodo") != map.voiceFor("Gandalf"))
        assertNull(map.voiceFor("Guide"))
    }

    @Test
    fun `concurrent MiMo observations from different repositories are merged`() = runBlocking {
        val bookId = "observed-concurrent"
        val first = async {
            repository { emptyList() }.ensureFor(
                bookId, mimo, observedCharacters = listOf(VoiceCharacter("Gandalf"))
            )
        }
        val second = async {
            repository { emptyList() }.ensureFor(
                bookId, mimo, observedCharacters = listOf(VoiceCharacter("Frodo"))
            )
        }
        first.await()
        second.await()
        val reloaded = repository { emptyList() }.load(bookId)!!
        assertEquals(setOf("Gandalf", "Frodo"), reloaded.observedCharacters.keys)
        assertEquals(2, reloaded.characterVoice.values.toSet().size)
    }

    @Test
    fun `context designs upgrade presets and keep distinct audio revisions`() = runBlocking {
        val bookId = "contextual-voice"
        var character = gandalf().copy(aliases = listOf("Mithrandir"))
        val repository = repository { listOf(character, frodo()) }
        val preset = checkNotNull(repository.ensureFor(bookId, mimo))
        assertTrue(mimo.byId(checkNotNull(preset.voiceFor("Gandalf"))) != null)

        character = character.copy(voiceDesign = "Low and measured, with clear consonants.")
        val first = checkNotNull(repository.ensureFor(bookId, mimo))
        val firstVoice = checkNotNull(first.voiceFor("Mithrandir"))
        assertTrue(ContextVoiceDesign.isVoiceId(firstVoice))
        assertEquals(first, repository.ensureFor(bookId, mimo))
        assertEquals(character.voiceDesign, VoiceMapRepository(context).contextVoicePrompt(firstVoice))
        assertEquals(preset.voiceFor("Frodo"), first.voiceFor("Frodo"))

        val otherBook = checkNotNull(repository.ensureFor("other-book", mimo))
        assertTrue(otherBook.voiceFor("Gandalf") != firstVoice)
        character = character.copy(voiceDesign = "Low, dry and deliberate, with short pauses.")
        val revised = checkNotNull(repository.ensureFor(bookId, mimo))
        val revisedVoice = checkNotNull(revised.voiceFor("Gandalf"))
        assertTrue(revisedVoice != firstVoice)
        assertEquals(character.voiceDesign, repository.contextVoicePrompt(revisedVoice))
        assertEquals("Low and measured, with clear consonants.", repository.contextVoicePrompt(firstVoice))
        assertTrue(kokoro.byId(checkNotNull(repository.ensureFor(bookId, kokoro)?.voiceFor("Gandalf"))) != null)
    }

    @Test
    fun `context designs defer to manual locks and return when unlocked`() = runBlocking {
        val bookId = "context-locked"
        val repository = repository { listOf(gandalf().copy(voiceDesign = "A steady, husky voice.")) }
        repository.lock(bookId, "Gandalf", "Dean")
        assertEquals("Dean", repository.ensureFor(bookId, mimo)?.voiceFor("Gandalf"))
        repository.unlock(bookId, "Gandalf")
        val voice = checkNotNull(repository.ensureFor(bookId, mimo)?.voiceFor("Gandalf"))
        assertTrue(ContextVoiceDesign.isVoiceId(voice))
    }

    @Test
    fun `a pinned former character name becomes the canonical pin after a merge`() = runBlocking {
        val bookId = "merged-pin"
        var characters = listOf(VoiceCharacter("Gandalf"), VoiceCharacter("Mithrandir"))
        val repository = repository { characters }
        repository.lock(bookId, "Mithrandir", "Dean")

        characters = listOf(
            VoiceCharacter("Gandalf", aliases = listOf("Mithrandir"), voiceDesign = "A deep voice.")
        )
        val merged = checkNotNull(repository.ensureFor(bookId, mimo))

        assertEquals(mapOf("Gandalf" to "Dean"), merged.characterVoice)
        assertEquals(setOf("gandalf"), merged.userLocked)
        assertEquals("Dean", merged.voiceFor("Mithrandir"))
        assertEquals(merged, repository.load(bookId))
        repository.unlock(bookId, "Gandalf")
        val unlocked = checkNotNull(repository.ensureFor(bookId, mimo))
        assertTrue(ContextVoiceDesign.isVoiceId(checkNotNull(unlocked.voiceFor("Mithrandir"))))
    }

    @Test
    fun `conflicting former pins are preserved without overriding the canonical voice`() = runBlocking {
        val bookId = "conflicting-alias-pins"
        var characters = listOf(VoiceCharacter("Gandalf"), VoiceCharacter("Mithrandir"), VoiceCharacter("Greyhame"))
        val repository = repository { characters }
        repository.lock(bookId, "Mithrandir", "Dean")
        repository.lock(bookId, "Greyhame", "Milo")

        characters = listOf(
            VoiceCharacter("Gandalf", aliases = listOf("Mithrandir", "Greyhame"), voiceDesign = "A deep voice.")
        )
        val merged = checkNotNull(repository.ensureFor(bookId, mimo))
        val canonicalVoice = checkNotNull(merged.voiceFor("Gandalf"))

        assertTrue(ContextVoiceDesign.isVoiceId(canonicalVoice))
        assertEquals(canonicalVoice, merged.voiceFor("Mithrandir"))
        assertEquals(canonicalVoice, merged.voiceFor("Greyhame"))
        assertEquals(mapOf("mithrandir" to "Dean", "greyhame" to "Milo"), merged.inactiveAliasLocks)
        assertEquals(merged, repository.load(bookId))

        val limitedLibrary = mimo.copy(voices = mimo.voices.filterNot { it.id == "Milo" })
        val limited = checkNotNull(repository.ensureFor(bookId, limitedLibrary))
        assertEquals(merged.inactiveAliasLocks, limited.inactiveAliasLocks)
        assertEquals(canonicalVoice, limited.voiceFor("Gandalf"))
        assertTrue(limited.userLocked.isEmpty())

        characters = listOf(VoiceCharacter("Gandalf"), VoiceCharacter("Mithrandir"), VoiceCharacter("Greyhame"))
        val separated = checkNotNull(repository.ensureFor(bookId, mimo))
        assertEquals("Dean", separated.voiceFor("Mithrandir"))
        assertEquals("Milo", separated.voiceFor("Greyhame"))
        assertTrue(separated.inactiveAliasLocks.isEmpty())
    }

    @Test
    fun `a canonical pin wins over an old alias pin`() = runBlocking {
        val bookId = "canonical-pin"
        val repository = repository {
            listOf(VoiceCharacter("Gandalf", aliases = listOf("Mithrandir"), voiceDesign = "A deep voice."))
        }
        repository.lock(bookId, "Gandalf", "Milo")
        repository.lock(bookId, "Mithrandir", "Dean")
        val merged = checkNotNull(repository.ensureFor(bookId, mimo))
        assertEquals("Milo", merged.voiceFor("Mithrandir"))
        assertEquals(mapOf("mithrandir" to "Dean"), merged.inactiveAliasLocks)

        repository.unlock(bookId, "Gandalf")
        val unlocked = checkNotNull(repository.ensureFor(bookId, mimo))
        assertTrue(ContextVoiceDesign.isVoiceId(checkNotNull(unlocked.voiceFor("Mithrandir"))))
        assertTrue(unlocked.inactiveAliasLocks.isEmpty())
    }

    @Test
    fun `delete drops the mapping`() = runBlocking {
        val repository = repository { listOf(gandalf()) }
        repository.ensureFor("book-g", kokoro, narratorLanguages = listOf("en"))
        assertNotNull(repository.load("book-g"))

        repository.delete("book-g")
        assertNull(repository.load("book-g"))
    }
}
