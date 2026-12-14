package com.linguareader.app

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.linguareader.app.components.LinguaTextButton
import com.linguareader.app.components.SectionHeader
import com.linguareader.app.data.Book
import com.linguareader.app.packs.LoadWarning
import com.linguareader.app.packs.OfflineChapterCoverage
import com.linguareader.app.packs.PackInstallOutcome
import com.linguareader.app.packs.PackPreview
import com.linguareader.app.packs.PackUiItem
import com.linguareader.app.packs.PackUiState
import com.linguareader.app.skin.LocalDesignTokens
import com.linguareader.app.tts.TtsPlaybackController
import com.linguareader.shared.packs.PackType

internal enum class PackFocus { ALL, DICTIONARY, BOOK }

internal data class PackDialogState(
    val preview: PackPreview? = null,
    val outcome: PackInstallOutcome? = null,
    val recovered: Int? = null,
    val error: String? = null
)

internal fun PackUiState.forFocus(focus: PackFocus, bookId: String?): PackUiState {
    if (focus == PackFocus.ALL) return this
    val type = if (focus == PackFocus.DICTIONARY) PackType.DICTIONARY else PackType.AUDIO
    return copy(
        items = items.filter { it.type == type && (type != PackType.AUDIO || it.audio?.bookId == bookId) },
        remote = remote.copy(assets = remote.assets.filter { pack ->
            (pack.type == null || pack.type == type || pack.type == PackType.BUNDLE) &&
                (focus != PackFocus.BOOK || pack.bookId == null || pack.bookId == bookId)
        })
    )
}

internal fun packTypeLabel(type: PackType): Int = when (type) {
    PackType.DICTIONARY -> R.string.packs_section_dictionary
    PackType.AUDIO -> R.string.packs_section_audio
    PackType.VOICE -> R.string.packs_section_voice
    PackType.BUNDLE -> R.string.packs_section_bundle
}

@Composable
internal fun PackUseButton(item: PackUiItem, onUse: ((PackUiItem) -> Unit)?) {
    if (onUse == null) return
    val label = when (item.type) {
        PackType.DICTIONARY -> R.string.pack_try_word
        PackType.AUDIO -> R.string.pack_chapters
        PackType.VOICE -> R.string.pack_choose_voice
        PackType.BUNDLE -> R.string.pack_member_details
    }
    LinguaTextButton(stringResource(label), onClick = { onUse(item) },
        enabled = item.type != PackType.AUDIO || item.audio?.bookTitle != null)
}

@Composable
internal fun ChapterCacheBookPicker(books: List<Book>, onSelect: (Book) -> Unit) {
    if (books.isEmpty()) return
    var choosing by rememberSaveable { mutableStateOf(false) }
    LinguaTextButton(stringResource(R.string.offline_chapter_select), onClick = { choosing = true })
    if (choosing) {
        AlertDialog(
            onDismissRequest = { choosing = false },
            title = { Text(stringResource(R.string.tts_chapter_cache_book)) },
            text = {
                Column {
                    Text(stringResource(R.string.tts_chapter_cache_hint))
                    LazyColumn(Modifier.heightIn(max = 320.dp)) {
                        itemsIndexed(books, key = { _, book -> book.id }) { _, book ->
                            LinguaTextButton(book.title, modifier = Modifier.fillMaxWidth(),
                                enabled = book.chapters.isNotEmpty(), onClick = {
                                    choosing = false
                                    onSelect(book)
                                })
                        }
                    }
                }
            },
            confirmButton = {
                LinguaTextButton(stringResource(R.string.pack_close), onClick = { choosing = false })
            }
        )
    }
}

@Composable
internal fun PackCenter(vm: AppViewModel, state: AppUiState, initial: PackFocus, bookId: String?, browseInitially: Boolean = false, onClose: () -> Unit) {
    val context = LocalContext.current
    val dialog by vm.packDialog.collectAsStateWithLifecycle()
    var focus by rememberSaveable(initial) { mutableStateOf(initial) }
    var showDownloadSources by rememberSaveable { mutableStateOf(false) }
    var showBookPacks by rememberSaveable(bookId) { mutableStateOf(false) }
    var showChapterCache by rememberSaveable(bookId) { mutableStateOf(false) }
    var showAudioLibrary by rememberSaveable { mutableStateOf(false) }
    val book = state.books.firstOrNull { it.id == bookId } ?: state.currentBook?.takeIf { it.id == bookId }
    var audioBookId by rememberSaveable { mutableStateOf<String?>(null) }
    var trialId by rememberSaveable { mutableStateOf<String?>(null) }
    var voiceId by rememberSaveable { mutableStateOf<String?>(null) }
    var voiceSettings by rememberSaveable { mutableStateOf(false) }
    var onlineAiSettings by rememberSaveable { mutableStateOf(false) }
    var memberDetails by rememberSaveable { mutableStateOf<String?>(null) }
    val audioBook = state.books.firstOrNull { it.id == audioBookId } ?: book?.takeIf { it.id == audioBookId }
    val coverageBook = audioBook ?: book?.takeIf { focus == PackFocus.BOOK }
    var refreshCoverage by remember { mutableIntStateOf(0) }
    val coverage by produceState<Result<Map<Int, OfflineChapterCoverage>>?>(null, coverageBook, state.packs.items, refreshCoverage) {
        value = null
        val target = coverageBook ?: return@produceState
        value = try {
            Result.success(vm.packAudioCoverage(target))
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (error: Exception) { Result.failure(error) }
    }
    val cachedAudio = com.linguareader.app.tts.OfflineChapterAudio.get(context)
    val cachedEntries by cachedAudio.items.collectAsStateWithLifecycle()
    LaunchedEffect(cachedAudio, bookId) { cachedAudio.refresh() }
    val preview = dialog.preview
    LaunchedEffect(Unit) { vm.refreshPacks() }

    fun play(target: Book, index: Int) {
        if (vm.openPackChapter(target, index)) {
            onClose()
            TtsPlaybackController.playOfflineChapter(context, target, index)
        }
    }
    fun use(item: PackUiItem) {
        when (item.type) {
            PackType.DICTIONARY -> trialId = item.packId
            PackType.AUDIO -> {
                showChapterCache = false
                audioBookId = item.audio?.bookId
            }
            PackType.VOICE -> voiceId = item.packId
            PackType.BUNDLE -> { memberDetails = item.packId; vm.showBundleMembers(item.packId) }
        }
    }
    val selected = state.packs.forFocus(focus, bookId)
    if (showDownloadSources) {
        DownloadSourceSheet(
            update = state.update,
            onDismiss = { showDownloadSources = false },
            onSourceChange = vm::setReleaseCatalogUrl,
            sourceChangeEnabled = !state.packs.installing,
            onUbuntuMirrorChange = vm::setUbuntuMirror
        )
        return
    }
    if (focus == PackFocus.BOOK && book != null && !showBookPacks) {
        val recorded = cachedEntries.filter { it.bookId == book.id && it.canPlay }.map { it.chapterIndex }.toSet() +
            coverage?.getOrNull().orEmpty().filterValues { it.complete }.keys
        if (audioBook == null) BookAudioHome(book, recorded.size,
            onChapters = { audioBookId = book.id }, onPacks = { showBookPacks = true }, onDismiss = onClose)
    } else PacksSheet(
        browseInitially = browseInitially,
        ubuntuMirrorEnabled = state.update.ubuntuMirrorEnabled,
        onOpenDownloadSource = { showDownloadSources = true },
        emptyLabel = when (focus) {
            PackFocus.ALL -> R.string.packs_empty
            PackFocus.BOOK -> R.string.pack_empty_book
            PackFocus.DICTIONARY -> R.string.pack_empty_dictionary
        },
        showBookCompatibility = focus == PackFocus.BOOK,
        allInstalled = state.packs.items,
        state = selected, onInstall = vm::previewPack, onSetActiveDictionary = vm::setActiveDictionary,
        onUninstall = vm::uninstallPack, onVerify = vm::verifyPack, onCleanResiduals = vm::cleanPackResiduals,
        onLoadRemotePacks = vm::loadRemotePacks, onInstallRemotePack = vm::installRemotePack,
        onCancelRemotePacks = vm::cancelRemotePacks, onDismiss = onClose, onUse = ::use,
        offlineChapterEntry = if (focus == PackFocus.ALL && (state.books.isNotEmpty() || cachedEntries.isNotEmpty())) {
            {
                val t = LocalDesignTokens.current
                Column(verticalArrangement = Arrangement.spacedBy(t.spacing.s)) {
                    if (state.books.isNotEmpty()) {
                        ChapterCacheBookPicker(state.books) { selectedBook ->
                            audioBookId = selectedBook.id
                            showChapterCache = true
                        }
                    }
                    if (cachedEntries.isNotEmpty()) {
                        OfflineChapterSummary(cachedEntries, onOpen = {
                            showChapterCache = false
                            audioBookId = null
                            showAudioLibrary = true
                        })
                    }
                }
            }
        } else null,
        extraActions = {
            LinguaTextButton(stringResource(R.string.pack_demo), enabled = !state.packs.installing,
                onClick = { vm.startPackDemo { play(it, it.ttsChapterIndex.takeIf(it.chapters.indices::contains) ?: it.chapterIndex) } })
        },
        introduction = {
            if (focus == PackFocus.BOOK && book != null) {
                SectionHeader(book.title)
                coverage?.getOrNull()?.let { Text(stringResource(R.string.pack_chapter_total, it.values.count { chapter -> chapter.complete }, book.chapters.size)) }
                LinguaTextButton(stringResource(R.string.pack_chapters), onClick = { audioBookId = book.id })
            } else if (focus == PackFocus.DICTIONARY) {
                SectionHeader(stringResource(R.string.pack_manage_dictionary))
            }
            if (focus != PackFocus.ALL) {
                LinguaTextButton(stringResource(R.string.pack_show_all), onClick = { focus = PackFocus.ALL })
            }
            if (state.packs.unrecovered.isNotEmpty()) {
                SectionHeader(stringResource(R.string.pack_unrecovered))
                state.packs.unrecovered.forEach { (directory, reason) -> Text("$directory · $reason") }
            }
            if (state.packs.loadWarning == LoadWarning.REGISTRY_DAMAGED || state.packs.unrecovered.isNotEmpty()) {
                LinguaTextButton(stringResource(R.string.pack_repair), enabled = !state.packs.installing,
                    onClick = vm::repairPackRegistry)
            }
            dialog.recovered?.let { Text(stringResource(R.string.pack_recovered, it)) }
            dialog.outcome?.let { result ->
                val item = state.packs.items.firstOrNull { it.packId == result.installed.packId }
                if (item != null) {
                    SectionHeader(stringResource(R.string.packs_installed, packDisplayName(item)))
                    if (item.type == PackType.BUNDLE) {
                        BundleReceipt(result, !state.packs.installing, vm::retryPackMembers)
                    } else PackUseButton(item, ::use)
                }
            }
        }
    )
    dialog.error?.let { error ->
        AlertDialog(onDismissRequest = vm::clearPackError, title = { Text(stringResource(R.string.packs_title)) },
            text = { Text(error) }, confirmButton = { LinguaTextButton(stringResource(R.string.pack_close), onClick = vm::clearPackError) })
    }
    dialog.outcome?.takeIf { it.installed.packId == memberDetails }?.let { receipt ->
        AlertDialog(onDismissRequest = { memberDetails = null }, title = { Text(stringResource(R.string.pack_member_details)) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { BundleReceipt(receipt, !state.packs.installing, vm::retryPackMembers) } },
            confirmButton = { LinguaTextButton(stringResource(R.string.pack_close), onClick = { memberDetails = null }) })
    }
    if (state.currentBook != null) state.message?.let { message ->
        com.linguareader.app.shelf.ShelfMessageDialog(message, state.messageTitle, vm::clearMessage)
    }
    if (preview != null) PackPreviewDialog(preview, state.books, if (focus == PackFocus.BOOK) bookId else null,
        vm::tryPackWord, vm::confirmPackPreview, vm::discardPackPreview)
    if (showAudioLibrary) {
        OfflineAudioLibrarySheet(state.books, onDismiss = { showAudioLibrary = false })
    } else if (audioBook != null) {
        val bookEntries = cachedEntries.filter { it.bookId == audioBook.id }
        if (showChapterCache) OfflineChapterAudioSheet(audioBook, onDismiss = { showChapterCache = false },
            onPlay = { play(audioBook, it) }, currentChapter = audioBook.chapterIndex)
        else BookAudioChapters(audioBook, coverage?.getOrNull(),
            bookEntries.filter { it.canPlay }.map { it.chapterIndex }.toSet(),
            coverage == null, coverage?.isFailure == true,
            retry = { refreshCoverage++ }, onCache = { showChapterCache = true }, onPlay = { index ->
                val hasRecording = bookEntries.any { it.chapterIndex == index && it.canPlay } ||
                    coverage?.getOrNull()?.get(index)?.complete == true
                if (hasRecording) play(audioBook, index)
                else if (vm.openPackChapter(audioBook, index)) {
                    onClose()
                    TtsPlaybackController.startFromBlockOffset(context, audioBook, index, "", 0)
                }
            }, onClose = { audioBookId = null }, entries = bookEntries)
    }
    state.packs.items.firstOrNull { it.packId == trialId }?.let { item ->
        DictionaryTrialDialog(item, vm::tryPackWord) { trialId = null }
    }
    state.packs.items.firstOrNull { it.packId == voiceId }?.let { item ->
        if (!voiceSettings) PackVoiceDialog(item, onSettings = { voiceSettings = true }, onClose = { voiceId = null })
    }
    if (voiceSettings) {
        if (onlineAiSettings) {
            OnlineAiSettingsSheet(state.aiSettings, vm::setAiSettings) { onlineAiSettings = false }
        } else {
            ListeningSettingsSheet(
                onDismiss = { voiceSettings = false },
                onlineAiEnabled = state.aiSettings.powerEnabled,
                onOpenOnlineAi = { onlineAiSettings = true },
                onOpenAudio = book?.let { selectedBook ->
                    {
                        voiceSettings = false
                        voiceId = null
                        audioBookId = selectedBook.id
                    }
                }
            )
        }
    }
}

@Composable
private fun BundleReceipt(result: PackInstallOutcome, enabled: Boolean, retry: () -> Unit) {
    val failed = result.failedMembers.size
    Text(stringResource(R.string.pack_install_count, result.members.size - failed, failed))
    result.members.forEach { item ->
        Text(stringResource(if (item.error == null) R.string.pack_member_ok else R.string.pack_member_fail,
            item.member.packId, item.error.orEmpty()))
    }
    if (failed > 0) LinguaTextButton(stringResource(R.string.pack_retry), enabled = enabled, onClick = retry)
}
