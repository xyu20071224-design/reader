package com.linguareader.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.linguareader.shared.ai.ReadingExplanationAnchor
import com.linguareader.shared.app.PreferencesStore
import com.linguareader.shared.data.Book
import com.linguareader.shared.data.DictionaryDatabase
import com.linguareader.shared.data.VocabularyRepository
import com.linguareader.shared.data.WordLookup
import com.linguareader.shared.reader.ReaderScripts
import com.linguareader.shared.reader.ReadingPassageSelection
import com.linguareader.shared.tts.TtsPlaybackEngine
import com.linguareader.shared.tts.TtsPlaybackState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.cef.browser.CefBrowser
import org.json.JSONObject
import java.io.File

/**
 * 桌面 JCEF 阅读屏（M4，路线 B）：Chromium 承载与 Android WebView 同一份
 * 章节 XHTML + :shared ReaderScripts 注入 JS；`window.ReaderBridge` shim 经
 * CefMessageRouter 把 onWord/onPageChanged/onChapterRequested 等回调转回
 * Kotlin——方法名与参数与 Android `@JavascriptInterface` 契约一一对应。
 * JCEF 初始化失败时由 AppScaffold 降级到纯文本 ReadingPane。
 */
@Composable
fun DesktopReaderPane(
    book: Book,
    home: File,
    dictionary: DictionaryDatabase?,
    vocabulary: VocabularyRepository,
    reviewPrefs: PreferencesStore,
    library: com.linguareader.shared.data.LibraryRepository,
    progressScope: CoroutineScope,
    packDictionary: DesktopPackDictionary,
    readerPrefs: PreferencesStore,
    engine: TtsPlaybackEngine,
    playback: TtsPlaybackState,
    ttsConfigured: Boolean,
    ttsPrefs: PreferencesStore,
    translation: DesktopTranslationService,
    hasOfflineAudio: (Int) -> Boolean = { false },
    onExplain: (ReadingExplanationAnchor) -> Unit = {},
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val progress = remember(book.id) { DesktopReaderProgress(book) }
    var chapterIndex by remember(book.id) { mutableStateOf(progress.snapshot().chapter) }
    var pageIndex by remember(book.id) { mutableStateOf(progress.snapshot().page) }
    var pageCount by remember(book.id) { mutableStateOf(0) }
    var restoringPosition by remember(book.id) { mutableStateOf(!book.hasLocus && book.pageIndex > 0) }
    var leaving by remember(book.id) { mutableStateOf(false) }
    var exiting by remember(book.id) { mutableStateOf(false) }
    var browser by remember { mutableStateOf<CefBrowser?>(null) }
    var lookupRequest by remember { mutableStateOf<WordLookup?>(null) }
    var status by remember { mutableStateOf("") }
    var preferences by remember(readerPrefs) { mutableStateOf(loadDesktopReaderPreferences(readerPrefs)) }
    var dialog by remember { mutableStateOf<DesktopReaderDialog?>(null) }
    var pendingFragment by remember { mutableStateOf<String?>(null) }
    var choosingStart by remember { mutableStateOf(false) }
    var startJob by remember { mutableStateOf<Job?>(null) }
    val configured by rememberUpdatedState(ttsConfigured)
    val offlineAudio by rememberUpdatedState(hasOfflineAudio)
    var readyToken by remember { mutableStateOf<String?>(null) }
    var followSpeaking by remember { mutableStateOf(false) }
    var speakingOffscreen by remember { mutableStateOf(false) }
    var jumpToSpeakingOnReady by remember { mutableStateOf(false) }
    val speakingHere = playback.bookId == book.id && playback.chapterIndex == chapterIndex
    val documentReady = readyToken == progress.token && browser != null && !exiting
    var savedWords by remember { mutableStateOf<List<String>>(emptyList()) }
    val writer = remember(book.id, library, progressScope) {
        DesktopProgressWriter(progressScope, persist = { position ->
            library.saveProgress(book, position.chapter, position.page, position.progress,
                position.locusBlock, position.locusOffset, position.locusAnchor)
        }, onFailure = { status = "阅读进度保存失败：${it.message}" })
    }
    var finalSave by remember(book.id) { mutableStateOf<CompletableDeferred<Unit>?>(null) }

    fun saveBeforeExit(): CompletableDeferred<Unit> {
        finalSave?.let { return it }
        val completion = CompletableDeferred<Unit>()
        finalSave = completion
        exiting = true
        progressScope.launch {
            try {
                // A Kotlin queue barrier alone cannot include a page change still in Chromium's queue.
                if (browser != null && DesktopCefRuntime.nativeReady) {
                    val args = DesktopCefRuntime.readPosition(progress.token)
                    val actual = progress.accept(args.getString("documentToken"), args.getInt("page"),
                        args.getInt("pageCount"), args.optInt("locusBlock", -1), args.optInt("locusOffset", 0),
                        scrollProgress = if (args.has("progress")) args.optDouble("progress").toFloat() else null)
                        ?: error("当前章节位置没有完成确认，请稍后重试")
                    pageIndex = actual.page
                    pageCount = args.getInt("pageCount")
                    restoringPosition = false
                }
                leaving = true
                writer.submit(progress.snapshot())
                writer.flush()
                completion.complete(Unit)
            } catch (failure: Exception) {
                leaving = false
                exiting = false
                finalSave = null
                status = "退出前位置确认/保存失败：${failure.message}；请重试"
                completion.completeExceptionally(failure)
            }
        }
        return completion
    }

    fun chapterFile(index: Int = progress.snapshot().chapter): File = File(book.extractedDir, book.chapters[index].relativePath)

    fun jumpToFragment(fragment: String) {
        DesktopCefRuntime.executeJavaScript(desktopReaderFragmentScript(fragment))
    }

    fun changeChapter(target: Int, atEnd: Boolean = false, fromBridge: Boolean = false, fragment: String? = null) {
        if (leaving || (exiting && !fromBridge) || target !in book.chapters.indices) return
        if (target == progress.snapshot().chapter) {
            if (fragment != null) {
                if (readyToken == progress.token) jumpToFragment(fragment) else pendingFragment = fragment
            }
            return
        }
        startJob?.cancel()
        choosingStart = false
        lookupRequest = null
        speakingOffscreen = false
        readyToken = null
        pendingFragment = fragment
        val position = progress.changeChapter(target, atEnd)
        chapterIndex = position.chapter
        pageIndex = position.page
        pageCount = 0
        restoringPosition = false
        writer.submit(position)
        DesktopCefRuntime.loadUrl(chapterFile(position.chapter).toURI().toString())
    }

    fun buildScripts(): List<String> {
        val position = progress.snapshot()
        val token = JSONObject.quote(progress.token)
        val hasLocus = position.locusBlock >= 0 || position.locusAnchor != Book.ANCHOR_EXACT
        val shim = """
            (function(){
              if (window.ReaderBridge && window.ReaderBridge.__documentToken === $token) return;
              let restorePending = ${position.page > 0 && !hasLocus};
              window.__lrDesktopPageCount = ${position.page.coerceAtLeast(0) + 1};
              window.__lrDesktopScrollProgress = null;
              window.__lrDesktopMetricsReady = false;
              window.__lrDesktopLegacyRestoreSettled = false;
              const blockSelector = ${JSONObject.quote(DESKTOP_TTS_BLOCK_SELECTOR)};
              let tappedBlock = -1;
              document.addEventListener('pointerup', function(event) {
                if (!window.__lrChoosingStart) return;
                tappedBlock = -1;
                const root = document.getElementById('lingua-reader-content');
                const caret = document.caretRangeFromPoint(event.clientX, event.clientY);
                const node = caret && caret.startContainer;
                const block = node && node.parentElement && node.parentElement.closest(blockSelector);
                if (root && block && root.contains(block)) {
                  tappedBlock = Array.from(root.querySelectorAll(blockSelector)).filter(function(el) {
                    return !el.querySelector(blockSelector) && el.innerText.trim().length > 0;
                  }).indexOf(block);
                }
              }, true);
              function call(method, args){
                try {
                  args.documentToken = $token;
                  args.legacyLayoutSettled = window.__lrDesktopLegacyRestoreSettled === true;
                  if (!restorePending && window.lrLocusHere) {
                    const raw=window.lrLocusHere();
                    const locus=typeof raw==='string'?JSON.parse(raw):raw;
                    if(locus){args.locusBlock=locus.blockIndex;args.locusOffset=locus.charOffset;}
                  }
                  window.cefQuery({request: method + '|' + JSON.stringify(args)});
                } catch(e) { console.error('ReaderBridge',e); }
              }
              window.ReaderBridge = {
                __cef: true,
                onExplain: function(args){ call('onExplain', args || {}); },
                __documentToken: $token,
                __restorePending: function(){ return restorePending; },
                onReady: function(page, pageCount){
                  window.__lrDesktopPageCount=pageCount;
                  window.__lrDesktopMetricsReady=true;
                  if(pageCount > ${position.page} || page === ${position.page}) restorePending=false;
                  call('onReady', {page: page, pageCount: pageCount});
                  if(restorePending&&window.ReaderBridge.__startLegacyRestore)window.ReaderBridge.__startLegacyRestore();
                },
                onPageChanged: function(page, pageCount, origin){
                  window.__lrDesktopPageCount=pageCount;
                  if(origin!=='restore') restorePending=false;
                  call('onPageChanged', {page: page, pageCount: pageCount, origin: origin});
                },
                onChapterRequested: function(direction){ call('onChapterRequested', {direction: direction}); },
                onWord: function(word, sentence, paragraph, sentenceOffset, x, y){ call('onWord', {word: word, sentence: sentence, paragraph: paragraph, sentenceOffset: sentenceOffset, x: x, y: y}); },
                onToolbarRequested: function(){ call('onToolbarRequested', {}); },
                onSentenceTapped: function(block, blockOffset){ call('onSentenceTapped', {block: block, blockOffset: blockOffset, blockIndex: tappedBlock}); },
                onScrollModeChanged: function(active){ if(!active) window.__lrDesktopScrollProgress=null; call('onScrollModeChanged', {active: active}); },
                onSpeakingOffscreen: function(offscreen){ call('onSpeakingOffscreen', {offscreen: offscreen}); },
                onScrollProgress: function(progress, page, pageCount){ restorePending=false; window.__lrDesktopPageCount=pageCount; window.__lrDesktopScrollProgress=progress; call('onScrollProgress', {progress: progress, page: page, pageCount: pageCount}); }
              };
              ${desktopLegacyPageRestoreScript(position.page, progress.token, hasLocus)}
            })();
        """.trimIndent()
        val bootstrap = ReaderScripts.bootstrap(
            initialPage = position.page,
            preferences = preferences,
            initialLocusBlock = position.locusBlock,
            initialLocusOffset = position.locusOffset,
            initialLocusAnchor = position.locusAnchor,
            chromeTopPx = 0,
            chromeBottomPx = 0,
            scrollEndHint = "已到本章末尾 · 快滑或点击进入下一章",
            scrollStartHint = "已到本章开头 · 快滑或点击返回上一章",
            tapEdgesToTurn = true
        )
        return listOf(shim, bootstrap, ReaderScripts.savedWordsScript(savedWords))
    }

    // 桥回调分发（在 AWT 线程被 CefMessageRouter 调用；Compose 快照状态跨线程安全）。
    val bridge: (String, String) -> Unit = { method, argsJson ->
        scope.launch {
            val args = JSONObject(argsJson)
            if (leaving || args.optString("documentToken") != progress.token) return@launch
            when (method) {
                "onExplain" -> if (!exiting && !choosingStart) {
                    val anchor = ReadingPassageSelection.anchor(book.id, chapterIndex, args)
                    if (anchor != null) {
                        lookupRequest = null
                        status = ""
                        onExplain(anchor)
                    } else {
                        status = if (args.optBoolean("tooLong")) "请将选段缩短至 4000 个字符以内" else "请先在正文中拖选要解释的文字"
                    }
                }
                "onWord" -> if (!exiting) {
                    val request = WordLookup(
                        word = args.optString("word").take(120),
                        sentence = args.optString("sentence").take(1_500),
                        paragraph = args.optString("paragraph").take(4_000),
                        sentenceOffset = args.optInt("sentenceOffset").coerceIn(0, 1_500),
                        x = args.optDouble("x", 0.0).toFloat(),
                        y = args.optDouble("y", 0.0).toFloat()
                    )
                    if (request.word.isNotBlank()) lookupRequest = request
                }
                "onSentenceTapped" -> {
                    if (choosingStart && !exiting) {
                        choosingStart = false
                        val chapter = chapterIndex
                        val token = progress.token
                        val block = args.optString("block")
                        val blockIndex = args.optInt("blockIndex", -1)
                        val offset = args.optInt("blockOffset")
                        startJob?.cancel()
                        startJob = scope.launch {
                            try {
                                val location = loadDesktopTtsChapter(book, chapter).desktopTapLocation(blockIndex, block, offset)
                                if (!exiting && token == progress.token) {
                                    val offlineOnly = !configured
                                    when {
                                        offlineOnly && !offlineAudio(chapter) -> status = "本章没有可用的离线音频。"
                                        location == null -> status = "未定位到句子，请重新选取。"
                                        else -> {
                                            followSpeaking = true
                                            engine.startPlayback(book, chapter, location.first, location.second,
                                                offlineOnly = offlineOnly, singleChapter = offlineOnly)
                                        }
                                    }
                                }
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                status = "无法读取这一章的朗读文本。"
                            }
                        }
                    }
                }
                "onSpeakingOffscreen" -> speakingOffscreen = args.optBoolean("offscreen")
                "onReady", "onPageChanged", "onScrollProgress" -> {
                    if (args.optString("origin") == "user") followSpeaking = false
                    val accepted = progress.accept(args.optString("documentToken"), args.optInt("page", -1),
                        args.optInt("pageCount", 0), args.optInt("locusBlock", -1), args.optInt("locusOffset", 0),
                        restoring = method == "onReady" || args.optString("origin") == "restore",
                        scrollProgress = if (method == "onScrollProgress") args.optDouble("progress").toFloat() else null,
                        legacyLayoutSettled = args.optBoolean("legacyLayoutSettled", false))
                    if (accepted != null) {
                        pageIndex = accepted.page
                        pageCount = args.optInt("pageCount", 1)
                        restoringPosition = false
                        writer.submit(accepted)
                        if (readyToken != progress.token) {
                            readyToken = progress.token
                            pendingFragment?.let(::jumpToFragment)
                            pendingFragment = null
                        }
                    }
                }
                "onChapterRequested" -> {
                    val direction = args.optInt("direction").coerceIn(-1, 1)
                    val next = (chapterIndex + direction).coerceIn(0, book.chapters.lastIndex)
                    if (next != chapterIndex) followSpeaking = false
                    changeChapter(next, atEnd = direction < 0, fromBridge = true)
                }
            }
        }
    }

    DisposableEffect(book.id) {
        val flushOnExit: suspend () -> Unit = {
            saveBeforeExit().await()
        }
        DesktopReaderLifecycle.flushBeforeExit = flushOnExit
        // Publish the desired document before a slow initializer can return for a previously opened book.
        DesktopCefRuntime.expectDocument(chapterFile().toURI().toString())
        DesktopCefRuntime.onBridgeCall = bridge
        DesktopCefRuntime.injector = { buildScripts() }
        onDispose {
            if (DesktopReaderLifecycle.flushBeforeExit === flushOnExit) DesktopReaderLifecycle.flushBeforeExit = null
            if (DesktopCefRuntime.onBridgeCall === bridge) {
                DesktopCefRuntime.onBridgeCall = null
                DesktopCefRuntime.injector = null
            }
            writer.close()
        }
    }
    LaunchedEffect(Unit) { savedWords = vocabulary.load().map { it.headword } }
    LaunchedEffect(book.id) {
        val b = withContext(Dispatchers.IO) { DesktopCefRuntime.acquire(home, chapterFile().toURI().toString()) }
        browser = b
    }

    LaunchedEffect(documentReady, choosingStart) {
        if (documentReady) DesktopCefRuntime.executeJavaScript("window.lrSetChoosingStart?.($choosingStart);")
    }
    LaunchedEffect(documentReady, preferences) {
        if (documentReady) DesktopCefRuntime.executeJavaScript(ReaderScripts.preferenceScript(preferences))
    }
    LaunchedEffect(documentReady, savedWords) {
        if (documentReady) DesktopCefRuntime.executeJavaScript(ReaderScripts.savedWordsScript(savedWords))
    }
    LaunchedEffect(playback.bookId, playback.chapterIndex, playback.isPlaying, followSpeaking, exiting) {
        if (followSpeaking && playback.bookId == book.id && playback.isPlaying && !exiting) {
            changeChapter(playback.chapterIndex)
        }
    }
    LaunchedEffect(documentReady, speakingHere, playback.highlightBlockIndex, playback.highlightOffset,
        playback.highlightLength, playback.isPlaying, followSpeaking) {
        if (!documentReady) return@LaunchedEffect
        if (!speakingHere || playback.highlightBlockIndex < 0) {
            DesktopCefRuntime.executeJavaScript("window.lrClearHighlight?.();")
            return@LaunchedEffect
        }
        val block = playback.highlightBlockIndex
        val offset = playback.highlightOffset
        val highlight = "window.lrHighlightBlock?.($block, $offset, ${playback.highlightLength});"
        val jump = if (jumpToSpeakingOnReady) {
            jumpToSpeakingOnReady = false
            "window.lrBackToSpeaking?.($block, $offset);"
        } else ""
        if (playback.isPlaying || jump.isNotEmpty()) DesktopCefRuntime.executeJavaScript(jump + highlight)
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(onClick = {
                scope.launch {
                    runCatching { saveBeforeExit().await() }.onSuccess { onBack() }
                        .onFailure { status = "阅读进度保存失败：${it.message}"; leaving = false }
                }
            }, enabled = !exiting) { Text(if (exiting) "保存中…" else "← 书架", maxLines = 1, softWrap = false) }
            Text(book.title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f),
                maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            Text(if (!DesktopCefRuntime.nativeReady) "JCEF初始化中" else "正常JCEF阅读器",
                style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
            OutlinedButton(onClick = {
                followSpeaking = false
                changeChapter(chapterIndex - 1)
            }, enabled = chapterIndex > 0 && !exiting) { Text("上一章", maxLines = 1, softWrap = false) }
            Text("${chapterIndex + 1}/${book.chapters.size}", maxLines = 1, softWrap = false)
            OutlinedButton(onClick = {
                followSpeaking = false
                changeChapter(chapterIndex + 1)
            }, enabled = chapterIndex < book.chapters.lastIndex && !exiting) { Text("下一章", maxLines = 1, softWrap = false) }
            OutlinedButton(onClick = { DesktopCefRuntime.executeJavaScript("window.lrTurn && window.lrTurn(-1);") },
                enabled = browser != null && DesktopCefRuntime.nativeReady && !exiting) { Text("上一页", maxLines = 1, softWrap = false) }
            Text(
                when {
                    restoringPosition -> "恢复位置…"
                    pageCount <= 0 || pageIndex !in 0 until pageCount -> "页面测量中…"
                    else -> "第${pageIndex + 1}/${pageCount}页"
                },
                modifier = Modifier.width(88.dp), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis
            )
            OutlinedButton(onClick = { DesktopCefRuntime.executeJavaScript("window.lrTurn && window.lrTurn(1);") },
                enabled = browser != null && DesktopCefRuntime.nativeReady && !exiting) { Text("下一页", maxLines = 1, softWrap = false) }
        }

        DesktopReaderToolbar(
            documentReady = documentReady,
            canJump = pageCount > 0,
            exiting = exiting,
            playback = playback.takeIf { it.bookId == book.id },
            canChooseStart = ttsConfigured || hasOfflineAudio(chapterIndex),
            canResume = ttsConfigured || engine.usesOfflineVoices,
            choosingStart = choosingStart,
            canBackToSpeaking = speakingOffscreen || !speakingHere || !followSpeaking,
            onDialog = { dialog = it },
            onExplain = {
                DesktopCefRuntime.executeJavaScript(
                    "window.ReaderBridge && window.ReaderBridge.onExplain(" + ReadingPassageSelection.script + ")"
                )
            },
            onChoose = {
                startJob?.cancel()
                choosingStart = !choosingStart
                lookupRequest = null
            },
            onPauseResume = { if (playback.isPlaying) engine.pause() else engine.resume() },
            onStop = engine::stop,
            onBackToSpeaking = {
                followSpeaking = true
                if (!speakingHere) {
                    jumpToSpeakingOnReady = true
                    changeChapter(playback.chapterIndex)
                }
                else DesktopCefRuntime.executeJavaScript(
                    "window.lrBackToSpeaking?.(${playback.highlightBlockIndex}, ${playback.highlightOffset});"
                )
            }
        )
        if (playback.bookId == book.id && playback.offlineAudioMissing) {
            Text("离线音频缺失或损坏。", color = MaterialTheme.colorScheme.error)
        }

        lookupRequest?.let { request ->
            key(request) {
                DesktopReaderLookup(
                    book, chapterIndex, request, dictionary, packDictionary, translation, ttsPrefs,
                    vocabulary, reviewPrefs, onClose = { lookupRequest = null },
                    onSaved = { word ->
                        savedWords = (savedWords + word).distinct()
                        status = "已收藏「$word」"
                    }
                )
            }
        }
        if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.labelMedium)

        // browser 异步就绪后用 key 重建 SwingPanel，factory 换成真实浏览器组件。
        key(browser) {
            SwingPanel(
                modifier = Modifier.fillMaxSize().weight(1f),
                factory = {
                    val b = browser
                    if (b != null) {
                        b.uiComponent
                    } else {
                        javax.swing.JPanel().apply {
                            add(javax.swing.JLabel("Chromium 启动中…（默认仅使用离线内核）"))
                        }
                    }
                },
                update = { }
            )
        }
    }
    dialog?.let { active ->
        DesktopReaderControls(
            active, book, chapterIndex, pageIndex, pageCount, preferences,
            onDismiss = { dialog = null },
            onNavigate = { index, fragment ->
                followSpeaking = false
                jumpToSpeakingOnReady = false
                changeChapter(index, fragment = fragment)
                dialog = null
            },
            onPage = { index ->
                followSpeaking = false
                DesktopCefRuntime.executeJavaScript("window.lrSetPage?.($index, false);")
                dialog = null
            },
            onPreferences = { next ->
                preferences = next
                try {
                    saveDesktopReaderPreferences(readerPrefs, next)
                } catch (_: Exception) {
                    status = "无法保存排版设置。"
                }
            }
        )
    }
}
