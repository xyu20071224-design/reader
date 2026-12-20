package com.linguareader.app.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import com.linguareader.app.R
import com.linguareader.app.SettingsStatus
import com.linguareader.app.SettingsStatusText
import com.linguareader.app.UiTags
import com.linguareader.app.ai.AiLookupResult
import com.linguareader.app.ai.SentenceTranslationResult
import com.linguareader.app.components.ExpandableSettingsSection
import com.linguareader.app.components.SheetDivider
import com.linguareader.app.components.SheetDragHandle
import com.linguareader.app.data.ContextualDictionaryEntry
import com.linguareader.app.data.DictionaryLookupResult
import com.linguareader.app.data.PartOfSpeech
import com.linguareader.app.data.ReaderDictionarySource
import com.linguareader.app.data.WordLookup
import com.linguareader.app.res.resolve
import com.linguareader.app.skin.LocalDesignTokens
import com.linguareader.app.translation.TranslationLookupResult
import com.linguareader.app.translation.TranslationMatchLevel
import com.linguareader.shared.translation.TranslationSensePresentation
import com.linguareader.shared.translation.TranslationSenseRow

/**
 * 译本对照的展示文本：词级对照命中时把中文句里对应的词着色加粗；未命中（或
 * 偏移越界）就原样显示整句 —— 宁可不高亮，不可错标。
 */
@Composable
internal fun highlightedTranslation(result: TranslationLookupResult): AnnotatedString {
    val text = result.chinese
    val alignment = result.wordAlignment
    if (alignment == null ||
        alignment.start < 0 ||
        alignment.endExclusive > text.length ||
        alignment.start >= alignment.endExclusive
    ) {
        return AnnotatedString(text)
    }
    val t = LocalDesignTokens.current
    val accent = t.colors.accent
    return buildAnnotatedString {
        append(text.substring(0, alignment.start))
        withStyle(SpanStyle(color = accent, fontWeight = FontWeight.Bold)) {
            append(text.substring(alignment.start, alignment.endExclusive))
        }
        append(text.substring(alignment.endExclusive))
    }
}

// Keep the dictionary's own POS abbreviation without adding the same label twice.
private val sensePrefix = Regex("""^(?:n|vt|vi|v|a|adj|ad|adv)\.\s*""", RegexOption.IGNORE_CASE)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderLookupSheet(
    lookup: WordLookup,
    entry: ContextualDictionaryEntry?,
    relatedPhrase: ContextualDictionaryEntry?,
    loading: Boolean,
    saveStatus: SettingsStatus?,
    aiContext: AiLookupResult?,
    aiLoading: Boolean,
    aiFailed: Boolean,
    aiRemoteFailed: Boolean,
    sentenceTranslationReady: Boolean,
    hasTranslation: Boolean,
    translation: TranslationLookupResult?,
    translationLoading: Boolean,
    sentenceTranslation: SentenceTranslationResult?,
    sentenceTranslationError: String?,
    sentenceTranslationLoading: Boolean,
    isSaved: Boolean,
    isPhraseView: Boolean,
    showReviewEntry: Boolean,
    /** 句级重翻入口：AI 可用 + 当前命中是句级时才出现。 */
    retranslateAvailable: Boolean,
    retranslateLoading: Boolean,
    /** 每次重翻结束（无论成败）自增；编辑态据此折叠并清空反馈。 */
    retranslateDoneTick: Int,
    onRetranslate: (String) -> Unit,
    onReviewSaved: () -> Unit,
    onShowPhrase: () -> Unit,
    onShowWord: () -> Unit,
    onSpeak: () -> Unit,
    onToggleSave: () -> Unit,
    onTranslateSentence: () -> Unit,
    onDismiss: () -> Unit,
    isAiEdition: Boolean = false,
    changingVocabulary: Boolean = false,
    canShowWord: Boolean = false,
    onManageDictionary: (() -> Unit)? = null,
    onExplainSentence: (() -> Unit)? = null,
    dictionarySource: ReaderDictionarySource? = null,
    alternateSources: List<ReaderDictionarySource> = emptyList(),
    alternateExpanded: Boolean = false,
    alternateSource: ReaderDictionarySource? = null,
    alternateResult: DictionaryLookupResult? = null,
    alternateLoading: Boolean = false,
    alternateFailed: Boolean = false,
    onToggleAlternate: () -> Unit = {},
    onSelectAlternate: (ReaderDictionarySource) -> Unit = {}
) {
    val t = LocalDesignTokens.current
    val phrase = entry?.matchedPhrase
    val title = phrase ?: lookup.word
    val senses = TranslationSensePresentation.rows(entry, translation?.wordAlignment)
    val lead = senses.firstOrNull()
    val definitions = entry?.definitions.orEmpty().filter { it.isNotBlank() }.distinct()
    val contextMeaning = aiContext?.contextualMeaning.orEmpty().trim()
    val example = lookup.sentence.ifBlank { lookup.paragraph }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = t.colors.paper,
        contentColor = t.colors.ink,
        shape = t.sheetShape,
        dragHandle = { SheetDragHandle() },
        modifier = Modifier.testTag(UiTags.READER_LOOKUP_SHEET)
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = t.spacing.l).padding(bottom = t.spacing.xl)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                FlowRow(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(t.spacing.s)) {
                    Text(title, fontFamily = FontFamily.Serif, style = t.typography.display,
                        fontWeight = FontWeight.Bold, color = t.colors.ink)
                    if (!entry?.phonetic.isNullOrBlank()) {
                        Text("/${entry?.phonetic}/", style = t.typography.body, color = t.colors.inkSoft,
                            modifier = Modifier.align(Alignment.Bottom))
                    }
                }
                if (onManageDictionary != null) {
                    var menuOpen by remember(lookup) { mutableStateOf(false) }
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Filled.MoreHoriz, stringResource(R.string.review_more_options),
                                tint = t.colors.inkSoft)
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false },
                            containerColor = t.colors.cardSurface) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.pack_manage_dictionary)) },
                                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.MenuBook, null) },
                                onClick = { menuOpen = false; onManageDictionary() }
                            )
                        }
                    }
                }
            }
            val lemma = entry?.headword?.takeIf { phrase == null && !it.equals(lookup.word, ignoreCase = true) }
            val pos = lead?.sense?.takeUnless { sensePrefix.containsMatchIn(it.text) }
                ?.partOfSpeech?.takeUnless { it == PartOfSpeech.UNKNOWN }
            val subtitle = listOfNotNull(
                lemma?.let { stringResource(R.string.reader_lemma, it) },
                pos?.let { stringResource(it.labelRes.resolve()) }
            ).joinToString(" · ")
            if (subtitle.isNotBlank()) Text(subtitle, style = t.typography.label, color = t.colors.inkSoft)

            Spacer(Modifier.height(t.spacing.s))
            when {
                loading -> LinearProgressIndicator(Modifier.fillMaxWidth(), color = t.colors.accent)
                lead != null -> LookupSense(lead, primary = true)
                definitions.isNotEmpty() -> ReaderExcerpt(AnnotatedString(definitions.first()), t.typography.body,
                    t.colors.ink, 3, stringResource(R.string.reader_show_more))
                contextMeaning.isNotBlank() -> {
                    Text(stringResource(R.string.reader_current_context), style = t.typography.label, color = t.colors.accent)
                    ReaderExcerpt(AnnotatedString(contextMeaning), t.typography.title, t.colors.ink, 3,
                        stringResource(R.string.reader_show_more))
                }
                else -> Text(stringResource(
                    if (entry == null) R.string.reader_word_not_found else R.string.reader_no_senses),
                    style = t.typography.body, color = t.colors.inkSoft)
            }
            val primaryText = lead?.sense?.text ?: definitions.firstOrNull()
            if (!loading && !aiLoading && primaryText != null && contextMeaning.isNotBlank() &&
                contextMeaning != primaryText.trim().replaceFirst(sensePrefix, "")) {
                Text(stringResource(R.string.reader_current_context), style = t.typography.label, color = t.colors.accent)
                ReaderExcerpt(AnnotatedString(contextMeaning), t.typography.body, t.colors.ink, 2,
                    stringResource(R.string.reader_show_more))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(t.spacing.s)) {
                TextButton(onClick = onSpeak) {
                    Icon(Icons.AutoMirrored.Filled.VolumeUp, null, tint = t.colors.accent, modifier = Modifier.size(t.iconSize))
                    Spacer(Modifier.width(t.spacing.xs))
                    Text(stringResource(R.string.common_speak), color = t.colors.accent)
                }
                val canSave = !loading && !changingVocabulary && lookup.word.isNotBlank()
                TextButton(onClick = onToggleSave, enabled = canSave) {
                    val tint = if (canSave) t.colors.accent else t.colors.inkFaint
                    Icon(if (isSaved) Icons.Filled.Check else Icons.Filled.BookmarkAdd, null,
                        tint = tint, modifier = Modifier.size(t.iconSize))
                    Spacer(Modifier.width(t.spacing.xs))
                    Text(stringResource(if (isSaved) R.string.reader_remove_from_vocab else R.string.reader_add_to_vocab),
                        color = tint)
                }
                if (isSaved && showReviewEntry) {
                    TextButton(onClick = onReviewSaved) { Text(stringResource(R.string.common_review), color = t.colors.accent) }
                }
            }
            if (saveStatus != null) SettingsStatusText(saveStatus)
            if (isPhraseView || canShowWord) {
                TextButton(onClick = onShowWord) {
                    Text(stringResource(R.string.reader_show_word, lookup.word), color = t.colors.accent)
                }
            } else if (relatedPhrase != null) {
                TextButton(onClick = onShowPhrase) {
                    Text(stringResource(R.string.reader_related_phrase, relatedPhrase.matchedPhrase ?: relatedPhrase.headword),
                        color = t.colors.accent)
                }
            }

            // Keep a different aligned sense next to the excerpt, including a fallback word or ninth sense.
            val rest = senses.drop(1)
            rest.filter { it.aligned }.forEach { LookupSense(it) }
            if (example.isNotBlank()) {
                SheetDivider()
                Spacer(Modifier.height(t.spacing.m))
                val excerpt = buildAnnotatedString {
                    append(example)
                    val start = lookup.sentenceOffset
                    if (lookup.word.isNotBlank() && start >= 0 &&
                        example.regionMatches(start, lookup.word, 0, lookup.word.length, ignoreCase = true)) {
                        addStyle(SpanStyle(color = t.colors.accent, fontWeight = FontWeight.Bold,
                            background = t.colors.accent.copy(alpha = .12f)), start, start + lookup.word.length)
                    }
                }
                ReaderExcerpt(excerpt, t.typography.body.copy(fontFamily = FontFamily.Serif), t.colors.ink,
                    lines = 3, expandLabel = stringResource(R.string.reader_full_sentence))
            }
            if (translationLoading) {
                Text(stringResource(R.string.reader_translation_loading), style = t.typography.label, color = t.colors.inkSoft)
            }
            var pairingExpanded by remember(lookup) { mutableStateOf(false) }
            translation?.let { result ->
                Spacer(Modifier.height(t.spacing.s))
                val label = when {
                    result.matchLevel == TranslationMatchLevel.PARAGRAPH ->
                        if (isAiEdition) R.string.reader_ai_paragraph else R.string.reader_paired_paragraph
                    isAiEdition -> R.string.reader_ai_edition
                    else -> R.string.reader_translation_title
                }
                Text(stringResource(label), style = t.typography.label, color = t.colors.accent)
                ReaderExcerpt(highlightedTranslation(result), t.typography.body, t.colors.ink,
                    lines = 4, expandLabel = stringResource(R.string.reader_full_translation))
                if (pairingExpanded) {
                    Column(Modifier.padding(top = t.spacing.s), verticalArrangement = Arrangement.spacedBy(t.spacing.xs)) {
                        if (result.translationTitle.isNotBlank()) {
                            Text(result.translationTitle, style = t.typography.label, color = t.colors.inkSoft)
                        }
                        if (result.english.isNotBlank()) Text(stringResource(R.string.reader_translation_english, result.english),
                            style = t.typography.body, color = t.colors.inkSoft)
                        if (result.chineseParagraph.isNotBlank() && result.chineseParagraph != result.chinese) {
                            Text(stringResource(R.string.reader_translation_paragraph, result.chineseParagraph),
                                style = t.typography.body, color = t.colors.inkSoft)
                        }
                    }
                }
            }
            if (hasTranslation && translation == null && !translationLoading) {
                Text(stringResource(R.string.reader_translation_miss), style = t.typography.label, color = t.colors.inkSoft)
            }
            sentenceTranslation?.let {
                Spacer(Modifier.height(t.spacing.s))
                Text(stringResource(R.string.reader_ai_sentence), style = t.typography.label, color = t.colors.accent)
                ReaderExcerpt(AnnotatedString(it.text), t.typography.body, t.colors.ink, 4,
                    stringResource(R.string.reader_full_translation))
            }
            if (sentenceTranslationLoading) LinearProgressIndicator(Modifier.fillMaxWidth(), color = t.colors.accent)
            if (sentenceTranslationError != null) {
                Text(stringResource(R.string.reader_sentence_translation_failed), style = t.typography.body, color = t.colors.danger)
            }
            val canRetranslate = isAiEdition && retranslateAvailable &&
                translation?.matchLevel == TranslationMatchLevel.SENTENCE && translation.pairIndex >= 0
            var editing by remember(lookup, retranslateDoneTick) { mutableStateOf(false) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(t.spacing.xs)) {
                if (onExplainSentence != null && lookup.sentence.isNotBlank()) {
                    TextButton(onClick = onExplainSentence) {
                        Text(stringResource(R.string.reader_explain_sentence), color = t.colors.accent)
                    }
                }
                if (sentenceTranslationReady && sentenceTranslation == null && lookup.sentence.isNotBlank()) {
                    TextButton(onClick = onTranslateSentence, enabled = !sentenceTranslationLoading) {
                        Text(stringResource(R.string.translate_sentence), color = t.colors.accent)
                    }
                }
                if (translation != null) {
                    TextButton(onClick = { pairingExpanded = !pairingExpanded }) {
                        Text(stringResource(if (pairingExpanded) R.string.reader_translation_collapse
                            else R.string.reader_translation_expand), color = t.colors.accent)
                    }
                }
                if (canRetranslate && !editing && !retranslateLoading) {
                    TextButton(onClick = { editing = true }) {
                        Text(stringResource(R.string.reader_translation_retranslate), color = t.colors.accent)
                    }
                }
            }
            if (canRetranslate && (editing || retranslateLoading)) {
                RetranslateEditor(retranslateLoading, { editing = false }, onRetranslate)
            }

            if (aiLoading) {
                Text(stringResource(R.string.reader_ai_loading), style = t.typography.label, color = t.colors.inkSoft)
            } else {
                if (aiRemoteFailed || (aiFailed && aiContext == null)) {
                    Text(stringResource(if (aiContext != null) R.string.reader_ai_lookup_degraded
                        else R.string.reader_ai_lookup_failed), style = t.typography.label, color = t.colors.inkSoft)
                }
                aiContext?.phrase?.takeIf { it.isNotBlank() && !it.equals(title, true) }?.let {
                    Text(stringResource(R.string.reader_ai_phrase, it), style = t.typography.label, color = t.colors.inkSoft)
                }
                aiContext?.explanation?.takeIf { it.isNotBlank() && it.trim() != contextMeaning }?.let {
                    ExpandableSettingsSection(stringResource(R.string.reader_context_notes)) {
                        Text(it, style = t.typography.body, color = t.colors.ink)
                    }
                }
            }
            if (!loading) {
                val other = rest.filterNot { it.aligned }
                val english = if (lead == null) definitions.drop(1) else definitions
                Spacer(Modifier.height(t.spacing.s))
                SheetDivider()
                key(lookup, title) {
                    if (other.isNotEmpty() || english.isNotEmpty()) {
                        ExpandableSettingsSection(stringResource(R.string.lookup_other_senses)) {
                            other.forEach { LookupSense(it) }
                            english.forEach { Text(it, style = t.typography.body, color = t.colors.inkSoft) }
                        }
                    }
                }
                TextButton(
                    onClick = onToggleAlternate,
                    modifier = Modifier.testTag("reader.lookup.alternate.toggle")
                ) {
                    Text(stringResource(if (alternateExpanded) R.string.reader_other_dictionary_collapse
                        else R.string.reader_other_dictionary_expand), color = t.colors.accent)
                }
                if (alternateExpanded) {
                    ReaderAlternateDictionary(
                        sources = alternateSources,
                        selected = alternateSource,
                        result = alternateResult,
                        loading = alternateLoading,
                        failed = alternateFailed,
                        onSelect = onSelectAlternate,
                        onManage = onManageDictionary
                    )
                }
                ReaderDictionarySourceLabel(dictionarySource ?: ReaderDictionarySource(
                    null, stringResource(R.string.packs_dictionary_builtin_name),
                    provenance = "ECDICT", license = "MIT License"
                ), aiContext?.source, sentenceTranslation?.provider)
            }
        }
    }
}

@Composable
private fun LookupSense(row: TranslationSenseRow, primary: Boolean = false) {
    val t = LocalDesignTokens.current
    if (row.supplemental) {
        Text(stringResource(R.string.reader_alignment_sense_source, row.headword),
            style = t.typography.label, color = t.colors.accent)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.spacing.s)) {
        if (!primary && row.sense.partOfSpeech != PartOfSpeech.UNKNOWN && !sensePrefix.containsMatchIn(row.sense.text)) {
            Text(stringResource(row.sense.partOfSpeech.labelRes.resolve()),
                style = t.typography.label, color = t.colors.inkSoft)
        }
        val color = if (row.aligned) t.colors.accent else t.colors.ink
        if (primary) {
            ReaderExcerpt(AnnotatedString(row.sense.text), t.typography.title.copy(fontWeight = FontWeight.Bold),
                color, 3, stringResource(R.string.reader_show_more))
        } else {
            Text(row.sense.text, Modifier.weight(1f), style = t.typography.body,
                fontWeight = if (row.aligned) FontWeight.Bold else FontWeight.Normal, color = color)
        }
    }
}

@Composable
private fun RetranslateEditor(loading: Boolean, onCancel: () -> Unit, onSubmit: (String) -> Unit) {
    val t = LocalDesignTokens.current
    if (loading) {
        LinearProgressIndicator(Modifier.fillMaxWidth(), color = t.colors.accent)
        Text(stringResource(R.string.reader_translation_retranslating), style = t.typography.label, color = t.colors.inkSoft)
        return
    }
    var feedback by remember { mutableStateOf("") }
    OutlinedTextField(value = feedback, onValueChange = { feedback = it },
        placeholder = { Text(stringResource(R.string.reader_translation_retranslate_hint), style = t.typography.caption) },
        minLines = 2, modifier = Modifier.fillMaxWidth())
    Text(stringResource(R.string.reader_retranslate_notice), style = t.typography.caption, color = t.colors.inkSoft)
    Row {
        TextButton(onClick = onCancel) { Text(stringResource(R.string.common_cancel), color = t.colors.inkSoft) }
        TextButton(onClick = { onSubmit(feedback) }) {
            Text(stringResource(R.string.reader_translation_retranslate_go), color = t.colors.accent)
        }
    }
}

/** Main and comparison dictionaries share the same contextual sense/POS presentation. */
@Composable
private fun ReaderDictionaryMeanings(
    entry: ContextualDictionaryEntry?,
    loading: Boolean,
    translation: TranslationLookupResult? = null
) {
    val t = LocalDesignTokens.current
    // 当前词条前八义项之外的来源单独呈现，并标明真实词条身份。
    val senseRows = TranslationSensePresentation.rows(entry, translation?.wordAlignment)
    when {
        loading -> LinearProgressIndicator(Modifier.fillMaxWidth(), color = t.colors.accent)
        entry != null || senseRows.isNotEmpty() -> {
            senseRows.forEachIndexed { index, row ->
                val sense = row.sense
                val preferred = !row.supplemental && sense.contextPreferred && index == 0
                val aligned = row.aligned
                if (row.supplemental) {
                    Text(
                        stringResource(R.string.reader_alignment_sense_source, row.headword),
                        style = t.typography.label,
                        color = t.colors.accent
                    )
                }
                Row(
                    Modifier.fillMaxWidth().padding(vertical = t.spacing.xs),
                    verticalAlignment = Alignment.Top
                ) {
                    Text(
                        when {
                            preferred -> stringResource(R.string.reader_sense_preferred)
                            else -> "•"
                        },
                        style = t.typography.label,
                        color = if (aligned || preferred) t.colors.accent
                        // 5-6：项目符号也是文字，原 .38 在浅/深最弱表面仅 2.27/3.01:1
                        else t.colors.inkFaint,
                        modifier = Modifier.width(
                            if (preferred) t.spacing.xl * 2
                            else t.spacing.gutter
                        )
                    )
                    Text(
                        sense.text,
                        style = t.typography.body,
                        // 与中文句里被着色的词同一套样式（t.colors.accent + Bold）。
                        color = if (aligned) t.colors.accent else Color.Unspecified,
                        fontWeight = if (aligned) FontWeight.Bold else null,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            if (senseRows.isEmpty()) {
                Text(
                    stringResource(R.string.reader_no_senses),
                    color = t.colors.inkSoft
                )
            }
            if (entry != null && entry.definitions.isNotEmpty()) {
                Spacer(Modifier.height(t.spacing.s))
                Text(
                    entry.definitions.take(2).joinToString("\n"),
                    color = t.colors.inkSoft,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        else -> Text(
            stringResource(R.string.reader_word_not_found),
            color = t.colors.inkSoft
        )
    }

}

@Composable
private fun ReaderAlternateDictionary(
    sources: List<ReaderDictionarySource>,
    selected: ReaderDictionarySource?,
    result: DictionaryLookupResult?,
    loading: Boolean,
    failed: Boolean,
    onSelect: (ReaderDictionarySource) -> Unit,
    onManage: (() -> Unit)?
) {
    val t = LocalDesignTokens.current
    Column(Modifier.fillMaxWidth().testTag("reader.lookup.alternate.result")) {
        if (sources.isEmpty()) {
            Text(stringResource(R.string.reader_other_dictionary_install),
                style = t.typography.body, color = t.colors.inkSoft)
        } else {
            Text(stringResource(R.string.reader_other_dictionary_choose),
                style = t.typography.label, color = t.colors.inkSoft)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(t.spacing.s)) {
                sources.forEach { source ->
                    TextButton(
                        onClick = { onSelect(source) },
                        modifier = Modifier.testTag("reader.lookup.alternate.option.${source.packId ?: "builtin"}")
                    ) {
                        if (selected?.packId == source.packId) {
                            Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(t.iconSize))
                            Spacer(Modifier.width(t.spacing.xs))
                        }
                        Text(source.name)
                    }
                }
            }
            selected?.let { source ->
                ReaderDictionarySourceLabel(source)
            }
            when {
                loading -> LinearProgressIndicator(Modifier.fillMaxWidth(), color = t.colors.accent)
                failed -> Text(stringResource(R.string.reader_other_dictionary_failed),
                    style = t.typography.body, color = t.colors.danger)
                result != null -> {
                    val entries = listOfNotNull(result.entry, result.wordEntry, result.relatedPhrase).distinct()
                    if (entries.isEmpty()) ReaderDictionaryMeanings(null, false)
                    entries.forEach { entry ->
                        Text(entry.matchedPhrase ?: entry.headword,
                            style = t.typography.label, color = t.colors.accent)
                        if (entry.phonetic.isNotBlank()) {
                            Text("/${entry.phonetic}/", style = t.typography.label, color = t.colors.inkSoft)
                        }
                        if (entry.inferredPartOfSpeech != PartOfSpeech.UNKNOWN) {
                            Text(stringResource(entry.inferredPartOfSpeech.labelRes.resolve()),
                                style = t.typography.label, color = t.colors.inkSoft)
                        }
                        ReaderDictionaryMeanings(entry, false)
                    }
                }
            }
        }
        onManage?.let { manage ->
            TextButton(onClick = manage, modifier = Modifier.testTag("reader.lookup.alternate.manage")) {
                Text(stringResource(R.string.pack_manage_dictionary))
            }
        }
    }
}

@Composable
private fun ReaderDictionarySourceLabel(
    source: ReaderDictionarySource,
    contextSource: String? = null,
    translationProvider: String? = null
) {
    val t = LocalDesignTokens.current
    var showAttribution by remember(source) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.reader_dict_source, source.name), modifier = Modifier.weight(1f),
            style = t.typography.label, color = t.colors.inkSoft)
        TextButton(onClick = { showAttribution = true }) {
            Text(stringResource(R.string.reader_dictionary_attribution), color = t.colors.accent)
        }
    }
    if (showAttribution) {
        AlertDialog(
            onDismissRequest = { showAttribution = false },
            title = { Text(source.name) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(t.spacing.s)) {
                    if (source.provenance.isNotBlank()) Text(source.provenance)
                    if (source.license.isNotBlank()) Text(source.license)
                    if (!contextSource.isNullOrBlank()) Text(stringResource(R.string.reader_context_source, contextSource))
                    if (!translationProvider.isNullOrBlank()) Text(stringResource(R.string.reader_sentence_source, translationProvider))
                }
            },
            confirmButton = {
                TextButton(onClick = { showAttribution = false }) { Text(stringResource(R.string.pack_close)) }
            }
        )
    }
}
