package com.linguareader.app.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DictionaryComparisonTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val root = File(context.cacheDir, "dictionary-comparison-${System.nanoTime()}").apply { mkdirs() }
    private val repositories = mutableListOf<DictionaryRepository>()

    @After fun clean() {
        repositories.forEach { it.invalidate() }
        root.deleteRecursively()
    }

    private fun source(id: String): ReaderDictionarySource {
        val file = File(root, "$id.sqlite")
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("CREATE TABLE entries(word TEXT PRIMARY KEY, phonetic TEXT, translation TEXT, definition TEXT)")
            db.execSQL("CREATE TABLE forms(form TEXT, lemma TEXT)")
            db.execSQL("INSERT INTO entries VALUES ('run', '', ?, '')", arrayOf("v. $id"))
            db.execSQL("INSERT INTO forms VALUES ('running', 'run')")
        }
        return ReaderDictionarySource(id, id, file, "Source $id", "License $id")
    }

    private fun repository(source: ReaderDictionarySource) = DictionaryRepository(context, source).also(repositories::add)
    private val request = WordLookup("running", "She is running fast.", "Before. She is running fast. After.", 7, 0f, 0f)

    @Test fun concurrentDictionariesKeepLemmasContextAndCachesSeparate() = runBlocking<Unit> {
        val first = repository(source("first"))
        val second = repository(source("second"))
        val results = (0 until 12).map { index ->
            async(Dispatchers.Default) {
                val id = if (index % 2 == 0) "first" else "second"
                val result = (if (index % 2 == 0) first else second).lookup(request)
                assertEquals("run", result.entry?.headword)
                assertEquals("running", result.entry?.surfaceWord)
                assertEquals(PartOfSpeech.VERB, result.entry?.inferredPartOfSpeech)
                assertEquals("v. $id", result.entry?.senses?.single()?.text)
            }
        }
        results.awaitAll()
    }

    @Test fun changingPrimaryFileCannotReuseThePreviousDictionarysCachedEntry() = runBlocking<Unit> {
        val first = source("first")
        val second = source("second")
        var selected = first.file
        val primary = DictionaryRepository(context) { selected }.also(repositories::add)
        assertEquals("v. first", primary.lookup(request).entry?.senses?.single()?.text)
        selected = second.file
        val opened = primary.lookupWithFile(request)
        assertEquals(second.file, opened.packFile)
        assertEquals("v. second", opened.result.entry?.senses?.single()?.text)
    }

    @Test fun brokenComparisonFailsInsteadOfReturningBundledMeaningsUnderItsName() = runBlocking<Unit> {
        val file = File(root, "broken.sqlite").apply { writeText("broken") }
        val strict = repository(ReaderDictionarySource("broken", "Broken dictionary", file))
        try {
            strict.lookup(request)
            fail("An unavailable comparison dictionary must not silently use ECDICT")
        } catch (_: IOException) {
            assertEquals("broken", file.readText())
        }
    }
}
