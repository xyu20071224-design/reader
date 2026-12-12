package com.linguareader.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.linguareader.shared.ai.AiLookupRequest
import com.linguareader.shared.ai.AiLookupResult
import com.linguareader.shared.ai.SentenceTranslationResult
import com.linguareader.shared.app.PreferencesStore
import com.linguareader.shared.data.Book
import com.linguareader.shared.data.DictionaryDatabase
import com.linguareader.shared.data.DictionaryLookupResult
import com.linguareader.shared.data.DictionaryRepository
import com.linguareader.shared.data.PdfWordLocation
import com.linguareader.shared.data.ReviewPace
import com.linguareader.shared.data.VocabularyRepository
import com.linguareader.shared.data.WordLookup
import com.linguareader.shared.translation.TranslationLookupResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DesktopReaderLookup(
    book: Book,
    chapterIndex: Int,
    request: WordLookup,
    dictionary: DictionaryDatabase?,
    packDictionary: DesktopPackDictionary,
    translation: DesktopTranslationService,
    ttsPrefs: PreferencesStore,
    vocabulary: VocabularyRepository,
    reviewPrefs: PreferencesStore,
    onClose: () -> Unit,
    onSaved: (String) -> Unit,
    pdfLocation: PdfWordLocation? = null
) {
    val scope = rememberCoroutineScope()
    val alternates = remember(packDictionary, dictionary) { packDictionary.alternates() }
    var alternate by remember { mutableStateOf<DesktopPackDictionary.Alternate?>(null) }
    val database = remember(dictionary, packDictionary, alternate) {
        alternate?.let(packDictionary::alternate) ?: dictionary
    }
    var result by remember(database) { mutableStateOf<DictionaryLookupResult?>(null) }
    var loading by remember(database) { mutableStateOf(database != null) }
    var dictionaryError by remember(database) { mutableStateOf(false) }
    var aligned by remember(request) { mutableStateOf<TranslationLookupResult?>(null) }
    var translationAttached by remember(book.id, book.addedAt) { mutableStateOf(false) }
    var reviewOpen by remember(request) { mutableStateOf(false) }
    var reviewRevision by remember(request) { mutableStateOf(0) }
    var explanation by remember { mutableStateOf<AiLookupResult?>(null) }
    var translated by remember { mutableStateOf<SentenceTranslationResult?>(null) }
    var explaining by remember { mutableStateOf(false) }
    var translating by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    var speechStatus by remember { mutableStateOf("") }
    val voice = DesktopCloudTtsSettings.fromPrefs(ttsPrefs)
    val speak = remember(voice) { desktopWordSpeaker(voice) { next -> scope.launch { speechStatus = next } } }

    LaunchedEffect(database, request) {
        if (database != null) {
            try {
                result = DictionaryRepository(database).lookup(request)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                dictionaryError = true
            } finally {
                loading = false
            }
        }
    }
    LaunchedEffect(translation, chapterIndex, request, reviewRevision) {
        if (request.sentence.isNotBlank()) {
            try {
                translationAttached = translation.hasAttachment(book)
                aligned = if (translationAttached) translation.lookup(book, chapterIndex, request.sentence, request.paragraph) else null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                notice = "无法读取对齐译文。"
            }
        }
    }

    val entry = result?.entry
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(entry?.headword ?: request.word, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = { speak(entry?.headword ?: request.word) }, enabled = voice.configured) {
                    Text("发音")
                }
                TextButton(onClick = {
                    if (entry != null) {
                        saving = true
                        scope.launch {
                            try {
                                vocabulary.save(book, book.chapters.getOrNull(chapterIndex)?.title.orEmpty(),
                                    request, entry, ReviewPace.fromPreferences(reviewPrefs),
                                    explanation?.takeIf { it.headword.equals(entry.headword, ignoreCase = true) },
                                    pdfLocation)
                                onSaved(entry.matchedPhrase ?: entry.headword)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                notice = "无法收藏这个词。"
                            } finally {
                                saving = false
                            }
                        }
                    }
                }, enabled = entry != null && !saving) { Text("收藏") }
                TextButton(onClick = onClose) { Text("关闭") }
            }
            if (speechStatus.isNotBlank()) Text(speechStatus, style = MaterialTheme.typography.labelMedium)
            Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (alternates.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(alternate == null, { alternate = null }, { Text("当前词典") })
                        alternates.forEach { source ->
                            FilterChip(alternate == source, { alternate = source }, { Text(source.label) })
                        }
                    }
                }
                when {
                    loading -> Text("正在查词…")
                    dictionaryError -> Text("无法读取所选词典。")
                    entry == null -> Text("词典无结果")
                    else -> {
                        if (entry.phonetic.isNotBlank()) Text(entry.phonetic)
                        entry.senses.forEach { Text(it.text) }
                        entry.definitions.forEach { Text(it) }
                        result?.relatedPhrase?.let { Text("相关短语  " + it.headword) }
                    }
                }
                if (request.sentence.isNotBlank()) Text(request.sentence, style = MaterialTheme.typography.bodySmall)
                aligned?.let { match ->
                    Text(match.translationTitle.ifBlank { "对齐译文" }, style = MaterialTheme.typography.labelMedium)
                    Text(match.chinese.ifBlank { "人工审核：此处无对应译文" })
                    if (match.manuallyReviewed && match.chinese.isNotBlank()) Text("已人工修订",
                        style = MaterialTheme.typography.labelMedium)
                }
                if (translationAttached && request.sentence.isNotBlank()) {
                    TextButton(onClick = { reviewOpen = true }) { Text("纠正译文") }
                }
                TextButton(enabled = !translating && request.sentence.isNotBlank(), onClick = {
                    translating = true
                    notice = ""
                    scope.launch {
                        try {
                            translated = translation.translateSentence(book, request.sentence)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            notice = "句子翻译失败。请检查 AI 设置。"
                        } finally {
                            translating = false
                        }
                    }
                }) { Text(if (translating) "正在翻译…" else "AI 翻译句子") }
                translated?.let { Text(it.text) }
                TextButton(enabled = !explaining && request.sentence.isNotBlank(), onClick = {
                    explaining = true
                    notice = ""
                    scope.launch {
                        try {
                            explanation = translation.explain(book, AiLookupRequest(
                                bookId = book.id,
                                bookTitle = book.title,
                                surfaceWord = request.word,
                                headword = entry?.headword ?: request.word,
                                sentence = request.sentence,
                                paragraph = request.paragraph,
                                localSenses = entry?.senses.orEmpty().map { it.text },
                                localDefinitions = entry?.definitions.orEmpty(),
                                matchedPhrase = entry?.matchedPhrase
                            ))
                            if (explanation == null) notice = "暂无语境解释。请检查 AI 设置。"
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            notice = "获取语境解释失败。"
                        } finally {
                            explaining = false
                        }
                    }
                }) { Text(if (explaining) "正在解释…" else "AI 语境解释") }
                explanation?.let {
                    Text(it.contextualMeaning, style = MaterialTheme.typography.titleSmall)
                    if (it.explanation.isNotBlank()) Text(it.explanation)
                }
                if (notice.isNotBlank()) Text(notice, color = MaterialTheme.colorScheme.error)
            }
        }
    }
    if (reviewOpen) TranslationReviewDialog(translation, book, ReviewMethod.PERSONAL,
        anchor = TranslationReviewAnchor(chapterIndex, request.sentence, request.paragraph),
        onClose = { reviewOpen = false }, onChanged = { reviewRevision++ })
}
