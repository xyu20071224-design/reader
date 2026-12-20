package com.linguareader.app.reader

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import com.linguareader.app.R
import com.linguareader.app.ai.AiLookupResult
import com.linguareader.app.data.ContextualDictionaryEntry
import com.linguareader.app.data.DictionarySense
import com.linguareader.app.data.PartOfSpeech
import com.linguareader.app.data.WordLookup
import com.linguareader.app.translation.TranslationLookupResult
import com.linguareader.app.translation.TranslationMatchLevel
import com.linguareader.app.skin.LocalDesignTokens
import com.linguareader.app.skin.SkinRegistry
import com.linguareader.shared.ui.skin.SkinBuiltIns
import androidx.test.core.app.ApplicationProvider
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 点击生产查词面板，守住「词典未命中也能收藏」的入口。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-mdpi")
class ReaderLookupVocabularyTest {
    @get:Rule val compose = createComposeRule()
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val lookup = WordLookup("mithril", "A mithril coat.", "A mithril coat.", 2, 0f, 0f)

    private fun showLookup(
        entry: ContextualDictionaryEntry? = null,
        aiContext: AiLookupResult? = null,
        isSaved: Boolean = false,
        loading: Boolean = false,
        translation: com.linguareader.app.translation.TranslationLookupResult? = null,
        sentence: com.linguareader.app.ai.SentenceTranslationResult? = null,
        sentenceError: String? = null,
        changingVocabulary: Boolean = false,
        onManageDictionary: (() -> Unit)? = null,
        isAiEdition: Boolean = false,
        retranslateAvailable: Boolean = false,
        onRetranslate: (String) -> Unit = { error("Unexpected retranslation") },
        onTranslateSentence: (() -> Unit)? = null,
        onExplainSentence: (() -> Unit)? = null,
        onShowWord: (() -> Unit)? = null,
        onToggleSave: () -> Unit
    ) {
        compose.setContent {
            CompositionLocalProvider(
                LocalDesignTokens provides SkinRegistry.toDesignTokens(SkinBuiltIns.light)
            ) {
                MaterialTheme {
                    ReaderLookupSheet(
                        lookup = lookup,
                        onManageDictionary = onManageDictionary,
                        entry = entry,
                        relatedPhrase = null,
                        loading = loading,
                        saveStatus = null,
                        aiContext = aiContext,
                        aiLoading = false,
                        aiFailed = false,
                        aiRemoteFailed = false,
                        sentenceTranslationReady = onTranslateSentence != null,
                        hasTranslation = translation != null,
                        isAiEdition = isAiEdition,
                        translation = translation,
                        translationLoading = false,
                        sentenceTranslation = sentence,
                        sentenceTranslationError = sentenceError,
                        sentenceTranslationLoading = false,
                        isSaved = isSaved,
                        isPhraseView = onShowWord != null,
                        showReviewEntry = true,
                        retranslateAvailable = retranslateAvailable,
                        retranslateLoading = false,
                        retranslateDoneTick = 0,
                        onRetranslate = onRetranslate,
                        onReviewSaved = {},
                        onShowPhrase = {},
                        onShowWord = onShowWord ?: {},
                        onSpeak = {},
                        onToggleSave = onToggleSave,
                        onTranslateSentence = onTranslateSentence ?: { error("Unexpected translation") },
                        onExplainSentence = onExplainSentence,
                        onDismiss = {},
                        changingVocabulary = changingVocabulary
                    )
                }
            }
        }
    }

    @Test
    fun moreOpensManagementWithoutChangingTheSelectedWord() {
        var managed = 0
        showLookup(onManageDictionary = { managed++ }) {}
        val manage = context.getString(R.string.pack_manage_dictionary)
        compose.onNodeWithText(manage).assertDoesNotExist()
        compose.onNodeWithContentDescription(context.getString(R.string.review_more_options)).performClick()
        compose.onNodeWithText(manage).assertIsDisplayed().performClick()
        assertEquals(1, managed)
        compose.onNodeWithText(manage).assertDoesNotExist()
        compose.onNodeWithText(lookup.word).assertExists()
    }

    @Test fun dictionaryMeaningIsVisibleWithLongContextAndTranslation() {
        val meaning = "n. 秘银（词典释义）"
        val entry = ContextualDictionaryEntry(
            surfaceWord = "mithril", headword = "mithril", phonetic = "",
            senses = listOf(com.linguareader.app.data.DictionarySense(
                meaning, com.linguareader.app.data.PartOfSpeech.NOUN, false)),
            definitions = emptyList(), matchedPhrase = null,
            inferredPartOfSpeech = com.linguareader.app.data.PartOfSpeech.UNKNOWN)
        val translation = com.linguareader.app.translation.TranslationLookupResult(
            "title", "A mithril coat.", "一件秘银外衣。".repeat(80), "",
            com.linguareader.app.translation.TranslationMatchLevel.SENTENCE, .91f)
        showLookup(entry = entry,
            aiContext = AiLookupResult("mithril", "秘银", explanation = "这是一段很长的语境解释。".repeat(80), source = "test"),
            translation = translation) {}
        compose.onNodeWithText(meaning).assertIsDisplayed()
    }

    @Test fun aLateHighlightRemainsInTheCollapsedExcerpt() {
        val sentence = "The ship sailed on. ".repeat(48) + "A mithril coat."
        val original = buildAnnotatedString {
            append(sentence)
            val start = sentence.indexOf("mithril")
            addStyle(SpanStyle(fontWeight = FontWeight.Bold), start, start + "mithril".length)
        }
        val label = context.getString(R.string.reader_full_sentence)
        compose.setContent {
            val tokens = SkinRegistry.toDesignTokens(SkinBuiltIns.light)
            CompositionLocalProvider(LocalDesignTokens provides tokens) {
                ReaderExcerpt(original, tokens.typography.body, tokens.colors.ink, 3, label)
            }
        }
        fun checkPreview() {
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText("mithril", substring = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            val preview = layout.layoutInput.text
            val mark = preview.spanStyles.single()
            assertEquals("mithril", preview.text.substring(mark.start, mark.end))
            assertTrue(layout.lineCount <= 3)
            assertTrue(mark.end <= layout.getLineEnd(layout.lineCount - 1, visibleEnd = true))
        }
        checkPreview()
        compose.onNodeWithText(label).performClick()
        compose.onNodeWithText(sentence).assertExists()
        compose.onNodeWithText(context.getString(R.string.reader_hide_text)).performClick()
        checkPreview()
    }

    @Test fun failedTranslationShowsShortFeedbackWithoutTransportDetails() {
        showLookup(sentenceError = "HTTP 401 endpoint-diagnostic-sentinel") {}
        compose.onNodeWithText(context.getString(R.string.reader_sentence_translation_failed)).assertExists()
        compose.onNodeWithText("endpoint-diagnostic-sentinel", substring = true).assertDoesNotExist()
    }

    @Test fun lookupShowsMeaningsWithoutProviderAndMatchingMetadata() {
        val translation = com.linguareader.app.translation.TranslationLookupResult(
            "metadata-title-sentinel", "A mithril coat.", "一件秘银外衣。", "一件秘银外衣。",
            com.linguareader.app.translation.TranslationMatchLevel.SENTENCE, .91f)
        showLookup(aiContext = AiLookupResult("mithril", "秘银", source = "source-sentinel"),
            translation = translation,
            sentence = com.linguareader.app.ai.SentenceTranslationResult("整句译文", "provider-sentinel")) {}
        compose.onNodeWithText("秘银").assertExists()
        compose.onNodeWithText("一件秘银外衣。").assertExists()
        compose.onNodeWithText("整句译文").assertExists()
        compose.onNodeWithText("source-sentinel", substring = true).assertDoesNotExist()
        compose.onNodeWithText("metadata-title-sentinel", substring = true).assertDoesNotExist()
        compose.onNodeWithText("provider-sentinel", substring = true).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.reader_dict_source,
            context.getString(R.string.packs_dictionary_builtin_name))).assertExists()
        compose.onNodeWithText("A mithril coat.").assertExists()
        compose.onNodeWithText(context.getString(R.string.reader_ai_sentence)).assertExists()
        compose.onNodeWithText("MIT License").assertDoesNotExist()
        clickLabel(R.string.reader_dictionary_attribution)
        compose.onNodeWithText("MIT License").assertExists()
        compose.onNodeWithText("source-sentinel", substring = true).assertExists()
        compose.onNodeWithText("provider-sentinel", substring = true).assertExists()
        compose.onNodeWithText(context.getString(R.string.pack_close)).performClick()
        compose.onNodeWithText("MIT License").assertDoesNotExist()
    }

    private fun clickLabel(id: Int) {
        compose.onNodeWithText(context.getString(id)).performScrollTo().performClick()
    }

    private fun edition(level: TranslationMatchLevel = TranslationMatchLevel.SENTENCE) =
        TranslationLookupResult("Test edition", lookup.sentence, "一件秘银外衣。", "一件秘银外衣。它很轻。", level, .91f, pairIndex = 0)

    @Test fun secondaryMeaningsAndContextNotesAreOptional() {
        val entry = ContextualDictionaryEntry(
            surfaceWord = lookup.word, headword = lookup.word, phonetic = "",
            senses = listOf(DictionarySense("秘银", PartOfSpeech.NOUN, true),
                DictionarySense("银色金属", PartOfSpeech.NOUN, false)),
            definitions = listOf("silvery metal"), matchedPhrase = null, inferredPartOfSpeech = PartOfSpeech.NOUN)
        showLookup(entry = entry, aiContext = AiLookupResult(lookup.word, "秘银",
            explanation = "此处指外衣的材质。", source = "fixture")) {}
        compose.onNodeWithText("秘银").assertIsDisplayed()
        compose.onNodeWithText("银色金属").assertDoesNotExist()
        compose.onNodeWithText("silvery metal").assertDoesNotExist()
        compose.onNodeWithText("此处指外衣的材质。").assertDoesNotExist()
        clickLabel(R.string.lookup_other_senses)
        compose.onNodeWithText("银色金属").assertExists()
        compose.onNodeWithText("silvery metal").assertExists()
        clickLabel(R.string.lookup_other_senses)
        compose.onNodeWithText("银色金属").assertDoesNotExist()
        clickLabel(R.string.reader_context_notes)
        compose.onNodeWithText("此处指外衣的材质。").assertExists()
    }

    @Test fun comparisonDoesNotRequestAnotherTranslationOrExplanation() {
        var translated = 0
        var explained = 0
        showLookup(translation = edition(), retranslateAvailable = true,
            onTranslateSentence = { translated++ }, onExplainSentence = { explained++ }) {}
        compose.onNodeWithText(context.getString(R.string.reader_translation_title)).assertExists()
        compose.onNodeWithText(context.getString(R.string.reader_translation_retranslate)).assertDoesNotExist()
        compose.onNodeWithText("Test edition").assertDoesNotExist()
        clickLabel(R.string.reader_translation_expand)
        compose.onNodeWithText("Test edition").assertExists()
        compose.onNodeWithText("它很轻。", substring = true).assertExists()
        clickLabel(R.string.reader_translation_collapse)
        compose.onNodeWithText("Test edition").assertDoesNotExist()
        assertEquals(0, translated)
        assertEquals(0, explained)
        clickLabel(R.string.reader_explain_sentence)
        assertEquals(1, explained)
        clickLabel(R.string.translate_sentence)
        assertEquals(1, translated)
    }

    @Test fun importedParagraphIsDistinctFromAnAiTranslation() {
        showLookup(translation = edition(TranslationMatchLevel.PARAGRAPH)) {}
        compose.onNodeWithText(context.getString(R.string.reader_paired_paragraph)).assertExists()
        compose.onNodeWithText(context.getString(R.string.reader_ai_paragraph)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.reader_translation_retranslate)).assertDoesNotExist()
    }

    @Test fun aiParagraphIsLabeledAndDoesNotOfferSentenceReplacement() {
        showLookup(translation = edition(TranslationMatchLevel.PARAGRAPH),
            isAiEdition = true, retranslateAvailable = true) {}
        compose.onNodeWithText(context.getString(R.string.reader_ai_paragraph)).assertExists()
        compose.onNodeWithText(context.getString(R.string.reader_translation_retranslate)).assertDoesNotExist()
    }

    @Test fun sentenceWithoutAnEditablePairCannotBeReplaced() {
        showLookup(translation = edition().copy(pairIndex = -1),
            isAiEdition = true, retranslateAvailable = true) {}
        compose.onNodeWithText(context.getString(R.string.reader_translation_retranslate)).assertDoesNotExist()
    }

    @Test fun aiSentenceReplacementOnlySubmitsExplicitFeedback() {
        val feedback = mutableListOf<String>()
        showLookup(translation = edition(), isAiEdition = true, retranslateAvailable = true,
            onRetranslate = { feedback.add(it) }) {}
        compose.onNodeWithText(context.getString(R.string.reader_ai_edition)).assertExists()
        clickLabel(R.string.reader_translation_retranslate)
        compose.onNodeWithText(context.getString(R.string.reader_retranslate_notice)).assertExists()
        clickLabel(R.string.common_cancel)
        assertEquals(emptyList<String>(), feedback)
        clickLabel(R.string.reader_translation_retranslate)
        compose.onNode(hasSetTextAction()).performTextInput("译成外套")
        clickLabel(R.string.reader_translation_retranslate_go)
        assertEquals(listOf("译成外套"), feedback)
    }

    @Test fun phraseHeadingStillLetsReaderReturnToTheWord() {
        var returned = false
        val phrase = "mithril coat"
        val entry = ContextualDictionaryEntry(
            surfaceWord = lookup.word, headword = phrase, phonetic = "",
            senses = listOf(DictionarySense("秘银外衣", PartOfSpeech.NOUN, true)),
            definitions = emptyList(), matchedPhrase = phrase, inferredPartOfSpeech = PartOfSpeech.NOUN)
        showLookup(entry = entry, onShowWord = { returned = true }) {}
        compose.onNodeWithText(phrase).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.reader_show_word, lookup.word)).performClick()
        assertEquals(true, returned)
    }

    @Test
    fun dictionaryMissStillOffersAddToVocabulary() {
        var clicks = 0
        showLookup { clicks++ }
        compose.onNodeWithText(context.getString(R.string.reader_add_to_vocab))
            .assertIsDisplayed().performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun savedDictionaryMissStillOffersRemoval() {
        var clicks = 0
        showLookup(isSaved = true) { clicks++ }
        compose.onNodeWithText(context.getString(R.string.reader_remove_from_vocab))
            .assertIsDisplayed().performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun aiOnlyResultStillOffersAddToVocabulary() {
        var clicks = 0
        showLookup(aiContext = AiLookupResult("mithril", "秘银", source = "test")) { clicks++ }
        compose.onNodeWithText(context.getString(R.string.reader_add_to_vocab))
            .assertIsDisplayed().performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun loadingKeepsTheSaveActionVisibleButDisabled() {
        showLookup(loading = true) { error("词典查询未结束时不应收藏临时词条") }
        compose.onNodeWithText(context.getString(R.string.reader_add_to_vocab))
            .assertIsDisplayed().assertIsNotEnabled()
    }

    @Test fun persistenceInProgressKeepsTheSaveActionVisibleButDisabled() {
        showLookup(changingVocabulary = true) { error("保存完成前不应重复请求") }
        compose.onNodeWithText(context.getString(R.string.reader_add_to_vocab))
            .assertIsDisplayed().assertIsNotEnabled()
    }
}
