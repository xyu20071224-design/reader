package com.linguareader.app.reader

import com.linguareader.app.data.ContextualDictionaryEntry
import com.linguareader.app.data.DictionaryLookupResult
import com.linguareader.app.data.PartOfSpeech
import com.linguareader.app.data.ReaderDictionaryResult
import com.linguareader.app.data.ReaderDictionarySource
import com.linguareader.app.data.WordLookup
import org.junit.Assert.*
import org.junit.Test

class ReaderAlternateDictionaryTest {
    private val builtin = ReaderDictionarySource(null, "ECDICT")
    private val first = ReaderDictionarySource("first", "First dictionary")
    private val second = ReaderDictionarySource("second", "Second dictionary")
    private val entry = ContextualDictionaryEntry("harbor", "harbor", "", emptyList(), emptyList(), null, PartOfSpeech.NOUN)
    private val primary = DictionaryLookupResult(entry, null)
    private val alternate = DictionaryLookupResult(null, null)
    private val lookup = WordLookup("harbor", "The harbor is quiet.", "The harbor is quiet.", 4, 0f, 0f)

    private fun session(source: ReaderDictionarySource = builtin): ReaderLookupSession {
        val request = ReaderLookupSession.empty().begin(primary, false, lookup.sentence)
        return request.finishDictionaryLookup(request, primary, source, listOf(builtin, first, second))
    }

    @Test fun availableChoicesExcludeActualPrimaryAndIncludeBuiltinWhenPackIsDefault() {
        assertEquals(listOf(first, second), session().alternateSources)
        assertEquals(listOf(builtin, second), session(first).alternateSources)
    }

    @Test fun comparisonNeverChangesPrimaryEntryOrVocabularyIdentity() {
        val request = session().startAlternateDictionary(first)
        val completed = request.finishAlternateDictionary(request, ReaderDictionaryResult(alternate, first))
        assertSame(primary, completed.dictionaryResult)
        assertSame(entry, completed.displayedEntry)
        assertSame(entry, completed.vocabularyEntry(lookup))
        assertSame(alternate, completed.alternateResult)
        assertEquals(builtin, completed.dictionarySource)
        assertFalse(completed.alternateLoading)
    }

    @Test fun switchingComparisonSourceRejectsThePreviousSourcesLateCompletion() {
        val old = session().startAlternateDictionary(first)
        val current = old.startAlternateDictionary(second)
        assertSame(current, current.finishAlternateDictionary(old, ReaderDictionaryResult(alternate, first)))
        assertEquals(second, current.alternateSource)
        assertTrue(current.alternateLoading)
        assertNull(current.alternateResult)
    }

    @Test fun newWordAndReopeningSameSentenceRejectOldComparisonAndFailure() {
        val old = session().startAlternateDictionary(first)
        val current = old.begin(primary, false, lookup.sentence)
        assertSame(current, current.finishAlternateDictionary(old, ReaderDictionaryResult(alternate, first)))
        assertSame(current, current.finishAlternateDictionary(old, null))
        assertFalse(current.alternateExpanded)
        assertNull(current.alternateSource)
        assertNull(current.alternateResult)
        assertFalse(current.alternateFailed)
    }

    @Test fun collapsingComparisonInvalidatesPendingCompletion() {
        val request = session().startAlternateDictionary(first)
        val collapsed = request.collapseAlternateDictionary()
        assertSame(collapsed, collapsed.finishAlternateDictionary(request, ReaderDictionaryResult(alternate, first)))
        assertFalse(collapsed.alternateLoading)
        assertFalse(collapsed.alternateExpanded)
    }

    @Test fun currentFailureStaysInComparisonAndFreshSelectionClearsIt() {
        val request = session().startAlternateDictionary(first)
        val failed = request.finishAlternateDictionary(request, null)
        assertTrue(failed.alternateFailed)
        assertFalse(failed.alternateLoading)
        assertSame(primary, failed.dictionaryResult)
        val retry = failed.startAlternateDictionary(second)
        assertFalse(retry.alternateFailed)
        assertTrue(retry.alternateLoading)
    }
}
