package com.linguareader.app.reader

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import com.linguareader.app.R
import com.linguareader.app.UiTags
import com.linguareader.app.ai.AiLookupResult
import com.linguareader.app.data.ContextualDictionaryEntry
import com.linguareader.app.data.WordLookup
import com.linguareader.app.skin.LocalDesignTokens
import com.linguareader.app.skin.SkinRegistry
import com.linguareader.shared.ai.ReadingExplanationAnchor
import com.linguareader.shared.ai.ReadingExplanationCitation
import com.linguareader.shared.ai.ReadingExplanationItem
import com.linguareader.shared.ai.ReadingExplanationResult
import com.linguareader.shared.ai.ReadingExplanationSource
import com.linguareader.shared.ui.skin.SkinBuiltIns
import androidx.test.core.app.ApplicationProvider
import android.content.Context
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 在设备窗口验证长 AI/译文不会挤走词典释义。 */
@RunWith(androidx.test.ext.junit.runners.AndroidJUnit4::class)
class ReaderDictionaryVisibilityTest {
    @get:Rule val compose = createComposeRule()
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val lookup = WordLookup("lantern", "A lantern glowed.", "A lantern glowed.", 2, 0f, 0f)

    private fun showLookup(
        entry: ContextualDictionaryEntry? = null,
        aiContext: AiLookupResult? = null,
        isSaved: Boolean = false,
        loading: Boolean = false,
        translation: com.linguareader.app.translation.TranslationLookupResult? = null,
        sentence: com.linguareader.app.ai.SentenceTranslationResult? = null,
        sentenceError: String? = null,
        request: WordLookup = lookup,
        aiEdition: Boolean = false,
        dark: Boolean = false,
        onToggleSave: () -> Unit
    ) {
        compose.setContent {
            CompositionLocalProvider(
                LocalDesignTokens provides SkinRegistry.toDesignTokens(if (dark) SkinBuiltIns.dark else SkinBuiltIns.light)
            ) {
                MaterialTheme {
                    ReaderLookupSheet(
                        lookup = request,
                        entry = entry,
                        relatedPhrase = null,
                        loading = loading,
                        saveStatus = null,
                        aiContext = aiContext,
                        aiLoading = false,
                        aiFailed = false,
                        aiRemoteFailed = false,
                        sentenceTranslationReady = false,
                        hasTranslation = translation != null,
                        translation = translation,
                        translationLoading = false,
                        sentenceTranslation = sentence,
                        sentenceTranslationError = sentenceError,
                        sentenceTranslationLoading = false,
                        isSaved = isSaved,
                        isPhraseView = false,
                        showReviewEntry = true,
                        isAiEdition = aiEdition,
                        retranslateAvailable = aiEdition,
                        retranslateLoading = false,
                        retranslateDoneTick = 0,
                        onRetranslate = { error("Unexpected retranslation") },
                        onReviewSaved = {},
                        onShowPhrase = {},
                        onShowWord = {},
                        onSpeak = {},
                        onToggleSave = onToggleSave,
                        onTranslateSentence = { error("Unexpected translation") },
                        onExplainSentence = { error("Unexpected explanation") },
                        onManageDictionary = { error("Unexpected navigation") },
                        onDismiss = {}
                    )
                }
            }
        }
    }

    @Test fun fallbackWordSenseShowsItsRealSourceInsideThePhrasePanel() {
        val english = "Tom paid him for the keys and walked out into the rain."
        val request = WordLookup("walked", english, english, english.indexOf("walked"), 0f, 0f)
        val entry = kotlinx.coroutines.runBlocking { com.linguareader.app.data.DictionaryRepository(context).lookup(request) }.entry!!
        org.junit.Assert.assertTrue(entry.senses.none { it.text.contains("走") })
        val book = memoryFixture("visible-fallback-sense", english, "他付了钥匙钱，走进雨中。")
        try {
            val result = kotlinx.coroutines.runBlocking {
                com.linguareader.app.translation.TranslationMemoryRepository(context.applicationContext as android.app.Application).lookup(book, 0, request)
            }!!
            org.junit.Assert.assertEquals("walk", result.wordAlignment!!.sourceHeadword)
            showLookup(entry = entry, translation = result, request = request) {}
            compose.onNodeWithText(context.getString(R.string.reader_alignment_sense_source, "walk"))
                .performScrollTo().assertIsDisplayed()
            compose.onNodeWithText(result.wordAlignment!!.sourceSense!!).performScrollTo().assertIsDisplayed()
            screenshot("dictionary-fallback-source.png")
        } finally { java.io.File(context.filesDir, "translation-memory/${book.id}.json").delete() }
    }

    @Test fun aNinthSenseCanBeScrolledIntoViewWithoutLosingItsSource() {
        val file = java.io.File(context.cacheDir, "ninth-sense-fixture.sqlite")
        file.delete()
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("CREATE TABLE entries(word TEXT PRIMARY KEY, phonetic TEXT, translation TEXT, definition TEXT)")
            db.execSQL("CREATE TABLE forms(form TEXT, lemma TEXT)")
            db.execSQL("INSERT INTO entries VALUES ('walk', '', ?, '')", arrayOf(
                listOf("v. 农耕", "v. 烹饪", "v. 建造", "v. 绘画", "v. 修理", "v. 演奏", "v. 编织", "v. 跳舞", "v. 走").joinToString("\n")))
        }
        val english = "We walk."
        val request = WordLookup("walk", english, english, 3, 0f, 0f)
        val book = memoryFixture("visible-ninth-sense", english, "我们走。")
        try {
            val entry = kotlinx.coroutines.runBlocking { com.linguareader.app.data.DictionaryRepository(context) { file }.lookup(request) }.entry!!
            val result = kotlinx.coroutines.runBlocking {
                com.linguareader.app.translation.TranslationMemoryRepository(context.applicationContext as android.app.Application) { file }.lookup(book, 0, request)
            }!!
            org.junit.Assert.assertEquals(entry.senses[8].text, result.wordAlignment!!.sourceSense)
            showLookup(entry = entry, translation = result, request = request) {}
            // A real drag expands the partially open sheet before its child can scroll the last rows into view.
            compose.onNodeWithTag(UiTags.READER_LOOKUP_SHEET).performTouchInput { swipeUp() }
            compose.onNodeWithText(context.getString(R.string.reader_alignment_sense_source, "walk"))
                .performScrollTo().assertIsDisplayed()
            compose.onNodeWithText(entry.senses[8].text).performScrollTo().assertIsDisplayed()
            screenshot("dictionary-ninth-source.png")
        } finally {
            file.delete()
            java.io.File(context.filesDir, "translation-memory/${book.id}.json").delete()
        }
    }

    private fun memoryFixture(id: String, english: String, chinese: String): com.linguareader.app.data.Book {
        val memory = com.linguareader.shared.translation.TranslationMemory(id, "Sense fixture", "zh-$id", "译本", 0L,
            listOf(com.linguareader.shared.translation.AlignedSentencePair(0, 0, english, chinese, english, chinese, .9f)),
            alignerVersion = com.linguareader.shared.translation.TranslationAligner.VERSION)
        java.io.File(context.filesDir, "translation-memory/$id.json").apply { parentFile!!.mkdirs(); writeText(memory.toJson().toString()) }
        return com.linguareader.app.data.Book(id, "Sense fixture", "", context.cacheDir.path, null, emptyList(), 0L)
    }

    private fun screenshot(name: String) {
        compose.waitForIdle()
        // 语义树更新可能早于系统合成最后一帧，截图要等窗口动画结束。
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        android.os.SystemClock.sleep(500)
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot().let { bitmap ->
            java.io.File(context.getExternalFilesDir(null), name).outputStream().use {
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
            bitmap.recycle()
        }
    }

    @Test fun passageAndExplanationAreVisibleBeforeOpeningEvidence() {
        val passage = "学而时习之，不亦说乎？"
        val anchor = ReadingExplanationAnchor("sample", 0, 0, 0, passage.length, passage)
        val source = ReadingExplanationSource("source", "读书札记", "“时习”指按时温习。",
            kind = "interpreter", author = "编者", version = "示例版", location = "学而篇")
        val explanation = ReadingExplanationItem("note", "时习", "interpreter", "编者",
            "按时温习。", "学过的内容，时常温习，也是一件快乐的事。",
            "“习”有反复练习的意思。学过以后按时温习，就能感受到进步的快乐。",
            listOf(ReadingExplanationCitation(source.id, source.text)))
        val result = ReadingExplanationResult(anchor, "", "classical", listOf(explanation),
            emptyList(), sources = listOf(source))
        compose.setContent {
            CompositionLocalProvider(LocalDesignTokens provides SkinRegistry.toDesignTokens(SkinBuiltIns.light)) {
                MaterialTheme {
                    ReaderExplanationSheet(ReaderExplanationUiState(anchor, result = result), {},
                        onRetry = { error("Unexpected request") })
                }
            }
        }
        compose.onNodeWithText(passage).assertIsDisplayed()
        compose.onNodeWithText(explanation.medium).assertIsDisplayed()
        compose.onNodeWithText(source.text).assertDoesNotExist()
        screenshot("explanation-first-screen.png")
        compose.onNodeWithText(context.getString(R.string.reader_explain_expand)).performClick()
        compose.onNodeWithText(explanation.detailed).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.reader_explain_evidence)).performClick()
        compose.onNodeWithText(source.text).assertIsDisplayed()
        screenshot("explanation-evidence.png")
        compose.onNodeWithText(context.getString(R.string.reader_explain_close)).performClick()
        compose.onNodeWithText(explanation.detailed).assertIsDisplayed()
    }

    @Test fun shortOriginalAndImportedTranslationAreVisibleWithoutOpeningComparison() {
        val entry = requireNotNull(kotlinx.coroutines.runBlocking {
            com.linguareader.app.data.DictionaryRepository(context).lookup(lookup)
        }.entry)
        val translation = com.linguareader.app.translation.TranslationLookupResult(
            "夜读译本", lookup.sentence, "一盏灯笼发着光。", "一盏灯笼发着光。四周一片寂静。",
            com.linguareader.app.translation.TranslationMatchLevel.SENTENCE, .91f)
        showLookup(entry = entry, translation = translation) {}
        compose.onNodeWithText(entry.senses.first().text).assertIsDisplayed()
        compose.onNodeWithText(lookup.sentence).assertIsDisplayed()
        compose.onNodeWithText(translation.chinese).assertIsDisplayed()
        compose.onNodeWithText(translation.translationTitle).assertDoesNotExist()
        screenshot("lookup-translation.png")
        compose.onNodeWithTag(UiTags.READER_LOOKUP_SHEET).performTouchInput { swipeUp() }
        compose.onNodeWithText(context.getString(R.string.reader_translation_expand)).performScrollTo().performClick()
        compose.onNodeWithText(translation.translationTitle).performScrollTo().assertIsDisplayed()
        screenshot("lookup-comparison.png")
    }

    @Test fun aiParagraphHasItsOwnLabelAndCanExpandWithoutRetranslating() {
        val entry = requireNotNull(kotlinx.coroutines.runBlocking {
            com.linguareader.app.data.DictionaryRepository(context).lookup(lookup)
        }.entry)
        val passage = "一盏灯笼发着光。小船慢慢穿过桥洞，水面上的倒影摇晃着，渐渐消失在夜色里。".repeat(6)
        val translation = com.linguareader.app.translation.TranslationLookupResult(
            "夜读", lookup.sentence, passage, passage,
            com.linguareader.app.translation.TranslationMatchLevel.PARAGRAPH, .91f, pairIndex = 0)
        showLookup(entry = entry, translation = translation, aiEdition = true, dark = true) {}
        compose.onNodeWithText(context.getString(R.string.reader_ai_paragraph)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.reader_translation_retranslate)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.reader_full_translation)).assertIsDisplayed()
        screenshot("ai-paragraph-dark.png")
        compose.onNodeWithText(context.getString(R.string.reader_full_translation)).performClick()
        compose.onNodeWithText(passage).assertIsDisplayed()
        compose.onNodeWithTag(UiTags.READER_LOOKUP_SHEET).performTouchInput { swipeUp() }
        compose.onNodeWithText(context.getString(R.string.reader_hide_text)).performScrollTo().performClick()
        compose.onNodeWithText(context.getString(R.string.reader_full_translation)).assertExists()
        compose.onNodeWithText(context.getString(R.string.reader_hide_text)).assertDoesNotExist()
    }

    @Test fun dictionaryMeaningIsVisibleWithLongContextAndTranslation() {
        val sentence = "A lantern glowed."
        val entry = requireNotNull(kotlinx.coroutines.runBlocking {
            com.linguareader.app.data.DictionaryRepository(context).lookup(
                WordLookup("lantern", sentence, sentence, 2, 0f, 0f))
        }.entry)
        val meaning = entry.senses.first().text
        org.junit.Assert.assertTrue(meaning.contains("灯笼"))
        val translation = com.linguareader.app.translation.TranslationLookupResult(
            "title", sentence, "一盏灯笼发着光。".repeat(80), "",
            com.linguareader.app.translation.TranslationMatchLevel.SENTENCE, .91f)
        showLookup(entry = entry,
            aiContext = AiLookupResult("lantern", "灯笼", explanation = "这是一段很长的语境解释。".repeat(80), source = "test"),
            translation = translation) {}
        compose.onNodeWithText(meaning).assertIsDisplayed()
        screenshot("dictionary-first-screen.png")

    }

}
