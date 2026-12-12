package com.linguareader.desktop

import com.linguareader.shared.data.DictionaryRepository
import com.linguareader.shared.data.PartOfSpeech
import com.linguareader.shared.data.WordLookup
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DesktopDictionaryLookupTest {
    @Test
    fun bundledFormsUseTheSameLemmasAsAndroid() = runBlocking {
        DesktopDictionaryDatabase.open(File("../app/src/main/assets/dictionary/ecdict.sqlite")).use { db ->
            val repository = DictionaryRepository(db)
            for ((surface, lemma) in listOf("studied" to "study", "making" to "make", "running" to "run", "went" to "go")) {
                val sentence = "$surface."
                val result = repository.lookup(WordLookup(surface, sentence, sentence, 0, 0f, 0f))
                assertEquals(lemma, result.wordEntry?.headword, surface)
                assertEquals(surface, result.wordEntry?.surfaceWord)
            }
        }
    }
}

/** Run explicitly with the checksum-verified KOReader archive in the acceptance workflow. */
fun main(args: Array<String>) = runBlocking {
    DesktopDictionaryDatabase.open(File(args.single())).use { db ->
        val repository = DictionaryRepository(db)
        suspend fun verify(word: String, sentence: String, headword: String, pos: PartOfSpeech? = null) {
            val offset = sentence.indexOf(word).coerceAtLeast(0)
            val entry = checkNotNull(repository.lookup(WordLookup(word, sentence, sentence, offset, 0f, 0f)).wordEntry)
            val first = entry.senses.first()
            println("KOReader [$sentence] $word -> ${entry.headword} (${first.partOfSpeech})")
            assertEquals(headword, entry.headword.lowercase(), sentence)
            if (pos != null) assertEquals(pos, first.partOfSpeech, sentence)
            if (pos == PartOfSpeech.NOUN) assertTrue("傍晚" in first.text, sentence)
        }
        verify("evening", "Till the evening after the visit.", "evening", PartOfSpeech.NOUN)
        verify("evening", "Good evening.", "evening", PartOfSpeech.NOUN)
        verify("evening", "", "evening", PartOfSpeech.NOUN)
        verify("evening", "They are evening out the surface.", "even", PartOfSpeech.VERB)
        verify("made", "Bennet made no answer.", "make")
    }
}
