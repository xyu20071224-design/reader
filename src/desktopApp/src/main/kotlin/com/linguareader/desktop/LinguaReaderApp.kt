package com.linguareader.desktop

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import com.linguareader.shared.app.AppContext
import com.linguareader.shared.data.Book
import com.linguareader.shared.data.DictionaryDatabase
import com.linguareader.shared.data.LibraryRepository
import com.linguareader.shared.data.PdfWordLocation
import com.linguareader.shared.sync.BookSourceFile
import com.linguareader.shared.tts.TtsPlaybackEngine
import com.linguareader.shared.tts.TtsPlaybackState
import com.linguareader.shared.data.VocabularyRepository
import java.io.File
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * 桌面版壳（M2 起）。数据目录：`-Dlr.home=<路径>` 优先，否则
 * `%APPDATA%/LinguaReader`（无该环境变量时回退 `~/.linguareader`）——
 * 与 Android 的 filesDir 同构，里面落 books/、vocabulary.json、prefs 目录下各 .json。
 */
fun resolveHomeDir(): File {
    System.getProperty("lr.home")?.let { return File(it) }
    val appdata = System.getenv("APPDATA")
    if (appdata != null) return File(File(appdata, "LinguaReader"), "home")
    return File(File(System.getProperty("user.home"), ".linguareader"), "home")
}

/**
 * 打包产物冒烟入口（CI 用）：不建窗口，只验证「这个平台上的可执行文件能起来、
 * 自带运行时可用、能读写数据目录、能加载词典」。
 *
 * 用法：LinguaReader --selftest [数据目录]；省略目录时用 resolveHomeDir()。
 * 通过时打印 SELFTEST OK 并以 0 退出。
 *
 * 注意：它**不**证明 GUI 渲染正常（那需要在有显示会话的环境里人工/截图验证）。
 */
private fun runSelfTest(target: File?): Int {
    val home = (target ?: resolveHomeDir()).apply { mkdirs() }
    val context: AppContext = DesktopAppContext(home)
    val prefs = context.prefs("selftest")
    prefs.putString("stamp", "ok")
    if (prefs.getString("stamp") != "ok") {
        System.err.println("SELFTEST FAIL: prefs 往返失败")
        return 1
    }
    val books = kotlinx.coroutines.runBlocking { LibraryRepository(context).loadBooks() }
    val dictionary = DesktopDictionaryDatabase.resolve(home)
    println(
        "SELFTEST OK home=" + home.absolutePath +
            " books=" + books.size +
            " dictionary=" + (dictionary?.name ?: "absent") +
            " java=" + System.getProperty("java.version") +
            " os=" + System.getProperty("os.name")
    )
    return 0
}

fun main(args: Array<String>) {
    if (args.contentEquals(arrayOf("--voice-smoke"))) {
        val settings = DesktopCloudTtsSettings(provider = DesktopTtsProvider.SYSTEM)
        val bytes = settings.synthesizeAudio("Testing LinguaReader system speech.")
        javax.sound.sampled.AudioSystem.getAudioInputStream(bytes.inputStream()).use { audio ->
            check(audio.frameLength > 0 && audio.format.sampleRate >= 8_000)
            check(audio.readBytes().any { it.toInt() != 0 })
            println("VOICE OK frames=${audio.frameLength} rate=${audio.format.sampleRate}")
        }
        return
    }
    if (args.isNotEmpty() && args[0] == "--selftest") {
        kotlin.system.exitProcess(runSelfTest(args.getOrNull(1)?.let { File(it) }))
    }
    val guiSmoke = args.isNotEmpty() && args[0] == "--guismoke"
    val readerAcceptanceAuto = args.firstOrNull() == "--reader-acceptance-auto"
    val readerAcceptance = args.firstOrNull() == "--reader-acceptance" || readerAcceptanceAuto
    if (readerAcceptance && args.size != 3) {
        System.err.println("用法：--reader-acceptance[-auto] <固定EPUB绝对路径> <全新隔离数据目录>")
        kotlin.system.exitProcess(2)
    }
    if (guiSmoke) {
        // 看门狗：没有显示会话时窗口起不来，别把 CI 挂死。
        Thread {
            Thread.sleep(45_000)
            System.err.println("GUISMOKE FAIL: 45 秒内没有完成首帧（缺显示会话？）")
            kotlin.system.exitProcess(1)
        }.apply { isDaemon = true }.start()
    }
    val home = if (readerAcceptance) File(args[2]) else resolveHomeDir()
    if (readerAcceptance) DesktopReaderAcceptance.prepareDirectory(File(args[1]), home)
    home.mkdirs()
    val context: AppContext = DesktopAppContext(home)
    val vocabulary = VocabularyRepository(context)
    val library = LibraryRepository(context)
    val acceptance = if (readerAcceptance) DesktopReaderAcceptance.prepare(File(args[1]), home, library, readerAcceptanceAuto) else null
    val initialBook = acceptance?.second
    val ttsState = mutableStateOf(TtsPlaybackState())
    val ttsProgressSaveFailureBookId = mutableStateOf<String?>(null)
    val ttsProgressNoticeLock = Any()
    val packAudio = DesktopPackAudio(DesktopPackRepository(home))
    val engine = createDesktopTtsEngine(context, library, packAudio = packAudio,
        onProgressSaveResult = { bookId, failed ->
            // A late save from the previous book must not replace this book's status.
            synchronized(ttsProgressNoticeLock) {
                if (ttsState.value.bookId == bookId) {
                    ttsProgressSaveFailureBookId.value = if (failed) bookId else null
                }
            }
        },
        onState = { state ->
            synchronized(ttsProgressNoticeLock) {
                if (ttsState.value.bookId != state.bookId) ttsProgressSaveFailureBookId.value = null
                ttsState.value = state
            }
        })

    var automaticExitCode = 1
    application(exitProcessOnExit = !readerAcceptanceAuto) {
        val closingScope = rememberCoroutineScope()
        var closing by remember { mutableStateOf(false) }
        val requestClose: (Boolean?) -> Unit = { runtimeResult ->
            if (!closing) {
                closing = true
                closingScope.launch {
                    if (readerAcceptanceAuto) {
                        try {
                            val session = checkNotNull(acceptance).first
                            val result = closeDesktopReaderAcceptance(
                                runtimeResult ?: session.passed,
                                DesktopReaderLifecycle.flushBeforeExit,
                                dispose = {
                                    engine.shutdown()
                                    withContext(NonCancellable + Dispatchers.IO) { DesktopCefRuntime.dispose() }
                                }
                            )
                            val closePassed = session.recordAutomaticClose(result)
                            automaticExitCode = if (closePassed) 0 else 1
                        } catch (failure: Exception) {
                            automaticExitCode = 1
                            System.err.println("自动验收关闭失败：${failure.message}")
                        } finally {
                            exitApplication()
                        }
                    } else {
                        try {
                            DesktopReaderLifecycle.flushBeforeExit?.invoke()
                            withContext(Dispatchers.IO) { DesktopCefRuntime.dispose() }
                            engine.shutdown()
                            exitApplication()
                        } catch (failure: Exception) {
                            closing = false
                            System.err.println("退出前保存失败：${failure.message}")
                        }
                    }
                }
            }
        }
        LaunchedEffect(readerAcceptanceAuto, acceptance?.first) {
            if (readerAcceptanceAuto) requestClose(checkNotNull(acceptance).first.awaitRuntimeResult())
        }
        Window(onCloseRequest = { requestClose(null) }, title = if (readerAcceptance) "语境阅读 · 真实阅读器验收" else "语境阅读 · 桌面版") {
            LinguaReaderTheme {
                AppScaffold(
                    context, vocabulary, library, engine, ttsState, home,
                    packAudio = packAudio, initialBook = initialBook,
                    ttsProgressSaveFailureBookId = ttsProgressSaveFailureBookId.value,
                    onReady = if (guiSmoke) {
                        {
                            println(
                                "GUISMOKE OK scope=bookshelf-first-frame readerE2E=false os=" + System.getProperty("os.name") +
                                    " java=" + System.getProperty("java.version")
                            )
                            kotlin.system.exitProcess(0)
                        }
                    } else {
                        null
                    }
                )
            }
        }
    }
    if (readerAcceptanceAuto) kotlin.system.exitProcess(automaticExitCode)
}

private enum class Pane(val label: String) {
    Library("书架"),
    Review("复习"),
    Listening("听书"),
    Vocabulary("生词本"),
    Packs("资源包"),
    Settings("设置")
}

@Composable
fun LinguaReaderTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    MaterialTheme(
        colorScheme = if (dark) darkColorScheme() else lightColorScheme(),
        content = content
    )
}

@Composable
internal fun AppScaffold(
    context: AppContext,
    vocabulary: VocabularyRepository,
    library: LibraryRepository,
    engine: TtsPlaybackEngine,
    ttsState: androidx.compose.runtime.MutableState<TtsPlaybackState>,
    home: File,
    packAudio: DesktopPackAudio,
    initialBook: Book? = null,
    ttsProgressSaveFailureBookId: String? = null,
    /** 首帧就绪回调（--guismoke 用）：窗口真正渲染出来后执行。 */
    onReady: (() -> Unit)? = null
) {
    if (onReady != null) {
        androidx.compose.runtime.LaunchedEffect(Unit) {
            kotlinx.coroutines.delay(800)
            onReady()
        }
    }
    var pane by remember { mutableStateOf(Pane.Library) }
    var settingsPage by remember(pane) { mutableStateOf(DesktopSettingsPage.Home) }
    val voicePrefs = remember(context) { context.prefs("cloud_tts") }
    var voiceSettings by remember(voicePrefs) { mutableStateOf(DesktopCloudTtsSettings.fromPrefs(voicePrefs)) }

    val reviewPrefs = remember { context.prefs("review_settings") }
    val passagePrefs = remember(context) { context.prefs("reading_explanation_provider") }
    val syncScope = rememberCoroutineScope()
    val sync = remember { DesktopSyncController(context, library, vocabulary, home, syncScope) }
    val passageStore = remember(library, sync.activeProfile) {
        com.linguareader.shared.ai.ReadingExplanationStore(File(library.profiles.dataDir, "ai/reading-explanations"))
    }
    val translation = remember(context, library, sync.activeProfile) { DesktopTranslationService(context, library) }
    val savedChapters = remember(library, sync.activeProfile) { DesktopSavedChapters(library.profiles.dataDir) }
    val downloads = remember(savedChapters) { DesktopChapterDownloads(savedChapters, library, context, syncScope) }
    DisposableEffect(downloads) { onDispose { downloads.close() } }
    val characterVoices = remember(library, sync.activeProfile) { DesktopCharacterVoices(library.profiles.dataDir) }
    val extras = remember(translation, savedChapters, characterVoices, passageStore) {
        listOf(translation, savedChapters, characterVoices, passageStore)
    }
    val storage = remember(extras) { DesktopStorage(library, vocabulary, File(home, "packs"), extras) }
    val readerPrefs = remember(context) { context.prefs("reader") }
    var wordSpeechStatus by remember(voiceSettings, sync.activeProfile, pane) { mutableStateOf("") }
    val speakWord = remember(voiceSettings, sync.activeProfile, pane) {
        desktopWordSpeaker(voiceSettings) { wordSpeechStatus = it }
    }
    DisposableEffect(speakWord) { onDispose { speakWord("") } }
    val initialProfile = remember { sync.activeProfile }
    var reading by remember(sync.activeProfile) { mutableStateOf(initialBook.takeIf { initialProfile == sync.activeProfile }) }
    var passage by remember(sync.activeProfile, reading?.id) {
        mutableStateOf<com.linguareader.shared.ai.ReadingExplanationAnchor?>(null)
    }
    var pdfLocation by remember(sync.activeProfile) { mutableStateOf<PdfWordLocation?>(null) }
    DisposableEffect(sync.activeProfile) {
        val profile = sync.activeProfile
        onDispose { if (sync.activeProfile != profile) engine.stop() }
    }
    val packRepository = remember(home) { DesktopPackRepository(home) }
    val packs = remember(packRepository) {
        DesktopPackController(packRepository, syncScope, context.prefs("pack_catalog"))
    }
    val packState by packs.state.collectAsState()
    val packDictionary = remember(packRepository) { DesktopPackDictionary(packRepository) }
    val dictionary: DictionaryDatabase? = remember(packState.registry) {
        packDictionary.takeIf { it.available() }
    }
    val deletion = remember(library, vocabulary, engine, sync.activeProfile, extras, downloads) {
        DesktopBookDeletionController(library, vocabulary, extras, beforeDeletion = { book ->
            sync.beforeBookDeletion(book)
            downloads.beforeBookDeletion(book)
            if (ttsState.value.bookId == book.id) engine.stop()
        })
    }

    Scaffold { padding ->
        if (reading != null) {
            passage?.let { anchor ->
                DesktopExplanationDialog(checkNotNull(reading), anchor, passageStore, passagePrefs) { passage = null }
            }
            Surface(Modifier.fillMaxSize().padding(padding)) {
                if (reading!!.sourceFormat.equals("pdf", ignoreCase = true)) {
                    val book = checkNotNull(reading)
                    DesktopPdfPane(book, library, syncScope, initialLocation = pdfLocation,
                        onBack = { reading = null; pdfLocation = null },
                        lookup = { index, request, locator, close, saved ->
                            DesktopReaderLookup(book, index, request, dictionary, packDictionary, translation,
                                voicePrefs, vocabulary, reviewPrefs, close, saved, pdfLocation = locator)
                        })
                } else if (DesktopCefRuntime.available) {
                    val currentBook = checkNotNull(reading)
                    val savedRows by downloads.items.collectAsState()
                    DesktopReaderPane(
                        book = reading!!,
                        home = home,
                        packDictionary = packDictionary, readerPrefs = readerPrefs, ttsPrefs = voicePrefs,
                        engine = engine, playback = ttsState.value, ttsConfigured = voiceSettings.configured,
                        hasOfflineAudio = { index ->
                            val row = savedRows[SavedChapterKey(currentBook.id, index)]
                            (row?.addedAt == currentBook.addedAt && row.playable) || packAudio.hasChapter(currentBook.id, index)
                        },
                        translation = translation,
                        dictionary = dictionary,
                        vocabulary = vocabulary,
                        reviewPrefs = reviewPrefs,
                        library = library,
                        progressScope = syncScope,
                        onExplain = { passage = it },
                        onBack = { reading = null; pane = Pane.Library }
                    )
                } else {
                    Column {
                        Text("纯文本降级 · 不计入真实JCEF验收：${DesktopCefRuntime.failureMessage}",
                            modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.labelMedium)
                        ReadingPane(
                        book = reading!!,
                        onExplain = { passage = it },
                        dictionary = dictionary,
                        vocabulary = vocabulary,
                        reviewPrefs = reviewPrefs,
                        onBack = { reading = null; pane = Pane.Library }
                        )
                    }
                }
            }
        } else {
            Row(Modifier.fillMaxSize().padding(padding)) {
                NavigationRail {
                    for (p in Pane.entries) {
                        NavigationRailItem(
                            selected = pane == p,
                            onClick = { pane = p },
                            icon = {},
                            label = { Text(p.label) }
                        )
                    }
                }
                Surface(Modifier.fillMaxSize().weight(1f)) {
                    key(sync.activeProfile) {
                        when (pane) {
                            Pane.Library -> LibraryPane(library, deletion, translation, sync) {
                                pdfLocation = null
                                reading = it
                            }
                            Pane.Review, Pane.Vocabulary -> Column {
                                if (wordSpeechStatus.isNotBlank()) Text(wordSpeechStatus, Modifier.padding(horizontal = 24.dp))
                                if (pane == Pane.Review) ReviewPane(vocabulary, reviewPrefs,
                                    onOpenLibrary = { pane = Pane.Library }, onSpeakWord = speakWord)
                                else VocabularyPane(vocabulary, onSpeakWord = speakWord, onOpenPdf = { word ->
                                    val book = library.loadBooks().firstOrNull {
                                        it.id == word.bookId && it.sourceFormat.equals("pdf", ignoreCase = true)
                                    }
                                    if (book != null && word.pdfLocation != null && BookSourceFile.locate(book) != null) {
                                        pdfLocation = word.pdfLocation
                                        reading = book
                                        true
                                    } else false
                                })
                            }
                            Pane.Packs -> PacksPane(packs)
                            Pane.Settings, Pane.Listening -> {
                                if (pane == Pane.Listening && settingsPage == DesktopSettingsPage.Home) {
                                    ListeningPane(
                                        library, engine, ttsState.value, voiceSettings.configured, ttsProgressSaveFailureBookId,
                                        downloads = downloads, cacheable = voiceSettings.cacheable,
                                        hasOfflineAudio = { book, index -> packAudio.hasChapter(book.id, index) },
                                        onVoiceSettings = { settingsPage = DesktopSettingsPage.Voice },
                                        onOpenLibrary = { pane = Pane.Library }
                                    )
                                } else {
                                    SettingsPane(
                                        page = settingsPage, reviewPrefs = reviewPrefs, voiceSettings = voiceSettings, home = home, sync = sync,
                                        onOpen = { settingsPage = it }, packs = packs,
                                        translation = translation, storage = storage, voicePrefs = voicePrefs, downloads = downloads,
                                        characterVoices = characterVoices, library = library,
                                        onSaveVoice = { updated ->
                                            DesktopCloudTtsSettings.write(voicePrefs, updated)
                                            voiceSettings = updated
                                            downloads.resumePending()
                                            if (!updated.configured && !engine.usesOfflineVoices && ttsState.value.isPlaying) engine.pause()
                                            engine.reconfigure()
                                        },
                                        onBack = {
                                            settingsPage = if (settingsPage == DesktopSettingsPage.Packs) {
                                                DesktopSettingsPage.Storage
                                            } else DesktopSettingsPage.Home
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
