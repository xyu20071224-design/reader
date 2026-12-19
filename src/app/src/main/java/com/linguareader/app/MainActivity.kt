package com.linguareader.app

import android.app.Activity
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.compositionContext
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.linguareader.app.data.ReaderTheme
import com.linguareader.app.nav.AppNavHost
import com.linguareader.app.nav.RouteKey
import com.linguareader.app.nav.overlayRegistry
import com.linguareader.app.nav.rememberAppNavState
import com.linguareader.app.nav.screenRegistry
import com.linguareader.shared.ui.nav.Route
import com.linguareader.app.state.split
import com.linguareader.app.skin.AppSkinTheme
import com.linguareader.app.skin.LanternAppearanceState
import com.linguareader.app.skin.LocalLanternAppearance
import com.linguareader.app.skin.SkinStore
import com.linguareader.app.tts.SingleWordSpeaker
import com.linguareader.app.tts.createAndroidSingleWordSpeaker

class MainActivity : ComponentActivity() {
    private val viewModel by viewModels<AppViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        // 系统开屏（Android 12+ 默认 splash）永远纸色，见 values/themes.xml；
        // 开屏结束后优先按已选皮肤确定窗口明暗，未选时跟随阅读主题，让深色主题用户
        // 不闪白、浅色阅读主题用户在系统深色下不再黑屏。
        val selectedMode = LanternAppearanceState.read(this).mode
        val dark = selectedMode?.skin?.isDark
            ?: SkinStore.selected(this)?.isDark
            ?: chromeIsDark(storedReaderTheme(this), isSystemNightMode())
        if (dark) {
            setTheme(R.style.Theme_LinguaReader_Dark)
        }
        super.onCreate(savedInstanceState)
        // 交互动画速度：Compose 自带的动画缩放只跟随系统设置，这里换成「系统 × 档位」的实现。
        // 做法等价于 Compose 内部的 createAndInstallWindowRecomposer（那个是 internal API）：
        // 自建 lifecycle-aware Recomposer，再挂到窗口根视图的 compositionContext 上——这样
        // activity-compose 的 setContent 以及弹层/弹窗都会复用它，而不是各自新建默认缩放的。
        // 必须在任何 ComposeView 建树之前完成，否则界面会先用上 Compose 自带的那一份。
        val animRecomposer = window.decorView.createLifecycleAwareWindowRecomposer(
            AndroidUiDispatcher.CurrentThread + appUiAnimDurationScale,
            lifecycle
        )
        window.decorView.compositionContext = animRecomposer
        applyUiAnimSpeed(this, storedUiAnimSpeed(this))
        setContent {
            val context = LocalContext.current
            // 外壳配色跟随正文阅读主题（「夜间」→ 整个界面变暗），
            // 用户还没设过阅读主题时跟随系统深色设置。
            var readerTheme by remember { mutableStateOf(storedReaderTheme(context)) }
            // 交互动画速度：进 App 时读缓存，书架外观弹层里可改，改完立刻作用于全局动画。
            var uiAnimSpeed by remember { mutableStateOf(storedUiAnimSpeed(context)) }
            // 显式选择的内置/图片皮肤优先；未选择时继续跟随阅读主题与系统。
            var savedSkin by remember { mutableStateOf(SkinStore.selected(context)) }
            val lantern = remember(context) { LanternAppearanceState(context) }
            val selectedSkin = lantern.appearance.mode?.skin ?: savedSkin
            val snackbar = rememberAppSnackbar()
            AppSkinTheme(selectedSkin, readerTheme, isSystemInDarkTheme()) { palette ->
                ApplySystemBars(palette)
                CompositionLocalProvider(
                    LocalAppSnackbar provides snackbar,
                    LocalLanternAppearance provides lantern
                ) {
                    LinguaReaderApp(
                        viewModel = viewModel,
                        onReaderThemeChanged = { readerTheme = it },
                        uiAnimSpeed = uiAnimSpeed,
                        onAnimSpeedChange = {
                            uiAnimSpeed = it
                            saveUiAnimSpeed(context, it)
                            applyUiAnimSpeed(context, it)
                        },
                        // 同时驱动设计 token、兼容调色板和 Material 配色。
                        onSkinChanged = { savedSkin = it }
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        com.linguareader.app.tts.OfflineChapterAudio.get(this).refresh()
        // 系统动画缩放（开发者选项 / 无障碍「移除动画」）可能在后台被改过，回前台重算一次。
        applyUiAnimSpeed(this, storedUiAnimSpeed(this))
    }

    private fun isSystemNightMode(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
}

/**
 * 状态栏/导航栏颜色与图标亮度跟随调色板，夜间不再是白条。
 *
 * 图标明暗已走 WindowCompat.getInsetsController 返回的 WindowInsetsControllerCompat
 * （迁移完毕）。窗口栏「颜色」没有对应的 compat API：targetSdk 35 强制 edge-to-edge
 * 后这两个 setter 在新系统上被忽略（栏透明、由 Compose Surface(Paper) 自己垫底），
 * 仅在 < 35 的旧系统上仍然生效，因此保留并 @Suppress 弃用告警。冷启动首帧的
 * 栏/窗口底色由 res/values(-night)/themes.xml 决定，与此处运行时值保持一致。
 */
@Composable
private fun ApplySystemBars(palette: LinguaPalette) {
    val view = LocalView.current
    if (view.isInEditMode) return
    LaunchedEffect(view, palette.isDark, palette.paper) {
        val window = (view.context as? Activity)?.window ?: return@LaunchedEffect
        @Suppress("DEPRECATION") // 见上：仅旧系统生效，新系统由 edge-to-edge + Compose 垫底
        window.statusBarColor = palette.paper.toArgb()
        @Suppress("DEPRECATION")
        window.navigationBarColor = palette.paper.toArgb()
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !palette.isDark
            isAppearanceLightNavigationBars = !palette.isDark
        }
    }
}

@Composable
private fun LinguaReaderApp(
    viewModel: AppViewModel,
    onReaderThemeChanged: (ReaderTheme) -> Unit,
    uiAnimSpeed: UiAnimSpeed,
    onAnimSpeedChange: (UiAnimSpeed) -> Unit,
    onSkinChanged: (com.linguareader.shared.ui.skin.SkinSpec?) -> Unit
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val releaseHistory by viewModel.releaseHistory.collectAsStateWithLifecycle()
    var packFocus by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<PackFocus?>(null) }
    var packBookId by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var explanationSetupBookId by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    val currentBook = state.currentBook
    var speechFailure by remember { mutableStateOf<SingleWordSpeaker.Failure?>(null) }
    val speak = rememberEnglishSpeaker { speechFailure = it }
    val snackbar = LocalAppSnackbar.current

    // ── 导航（P13 接线）──────────────────────────────────────────
    //
    // 在此之前屏幕切换是 `if (currentBook == null)` 一个隐式布尔，而 P2 建好的整套
    // 导航层（Route / NavStack / OverlayStack / AppNavHost，1000+ 行、20+ 单测）
    // **在生产代码里零调用**。这跟 P9 的图片换肤是同一类缺陷：能力建好了但没接线，
    // 于是「这套设计是否成立」永远无法被验证。
    //
    // 接法**刻意保持行为等价**：
    // - `currentBook` 仍是唯一真相源（ViewModel 拥有，跨配置变更存活）；
    // - 导航栈是它的**镜像**：书变了就同步栈，不新增状态、不产生第二真相源。
    //
    // 为什么不反过来让 Route 当真相源：`Route.Reader` 只有一个 bookId，而
    // `currentBook` 是整个书实体。改成以 Route 为准要重建当前书，会动到打开/关闭书的
    // 时机（`closeBook()` 要落盘进度）——**接线不该改行为**。
    // 状态切片（P15 接线）：AppUiState 的五个纯 Kotlin 切片在 P2 就建好了
    // （ShellState / BookshelfState / ReaderState / VocabState / SettingsState），
    // 但**在生产代码里零引用** —— 屏幕仍然各自吃整个 AppUiState。
    //
    // 这里接上第一处也是最关键的一处：**路由由 ShellState.route 提供**，
    // 而不是在这里再写一遍 `if (currentBook == null)`。
    // 那条二元判断本来就写在 AppSlices.kt 里（注释还标着「迁移期把 MainActivity:155 的
    // currentBook == null 二态判断收成一个路由」）——只是没人调用它。
    val nav = rememberAppNavState()
    val slices = state.split()
    val desiredRoute: Route = slices.shell.route
    LaunchedEffect(desiredRoute) {
        if (nav.navigator.current == desiredRoute) return@LaunchedEffect
        val current = nav.navigator.current
        when {
            // 换书：原地换页，不叠栈。
            current is Route.Reader && desiredRoute is Route.Reader ->
                nav.navigator.replaceTop(desiredRoute)
            // 开书：压栈，返回键能回书架。
            current == Route.Bookshelf && desiredRoute is Route.Reader ->
                nav.navigator.navigate(desiredRoute)
            // 关书或其它：回到以目标为根的单层栈。
            else -> nav.navigator.reset(desiredRoute)
        }
    }

    // 一次性提示（导入/删除等）统一走全局 Snackbar，弹过即清空。
    // 提示带语义（成功/失败），渲染端据此换容器配色（见 snackbarColorsFor）。
    LaunchedEffect(state.notice) {
        state.notice?.let {
            snackbar.show(it, state.noticeTone)
            viewModel.clearNotice()
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = Paper) {
        // 屏幕注册表：Route → 该屏的 Composable（P13 接线）。
        //
        // 在此之前屏幕切换是 `if (currentBook == null)` 一个隐式布尔。现在走 Route：
        // 加新屏幕时 `Route.key` 的 when 会编译失败，强制作者表态由哪屏画
        // （见 NavHostLite.kt 的 RouteKey）。**两屏的渲染内容与接线逐字未改。**
        val screens = remember(viewModel, speak, state, releaseHistory, uiAnimSpeed, packFocus) {
            screenRegistry {
                screen(RouteKey.BOOKSHELF) {
                BookshelfScreen(
                    state = state,
                    onReaderThemeChanged = onReaderThemeChanged,
                    onImport = viewModel::importBook,
                    onOpen = viewModel::openBook,
                    resourceSettingsContent = { dismiss ->
                        PackCenter(viewModel, state, PackFocus.ALL, null) {
                            viewModel.dismissPackCenter()
                            dismiss()
                        }
                    },
                    onOpenResources = { book ->
                        packBookId = book?.id
                        packFocus = if (book == null) PackFocus.ALL else PackFocus.BOOK
                    },
                    onDelete = viewModel::deleteBook,
                    onAttachTranslation = viewModel::attachTranslation,
                    onDetachTranslation = viewModel::detachTranslation,
                    onRealignTranslation = viewModel::realignTranslation,
                    onPrepareAiTranslation = viewModel::prepareAiTranslation,
                    onStartAiTranslation = viewModel::startAiTranslation,
                    onCancelAiTranslation = viewModel::cancelAiTranslation,
                    onDismissAiTranslationPrepare = viewModel::dismissAiTranslationPrepare,
                    onPrepareManualTranslation = viewModel::prepareManualTranslation,
                    onDismissManualTranslationPrepare = viewModel::dismissManualTranslationPrepare,
                    onExportManualTranslation = viewModel::buildManualExport,
                    onTakeManualExport = viewModel::takeManualExport,
                    onManualExportReady = viewModel::writeManualExport,
                    onCancelManualExport = viewModel::cancelManualExport,
                    onImportManualResults = viewModel::importManualResults,
                    onClearManualImportRejected = viewModel::clearManualImportRejected,
                    onAiSettingsChange = viewModel::setAiSettings,
                    onExplanationSetup = { book -> explanationSetupBookId = book.id },
                    onRefreshStorage = viewModel::refreshStorageReport,
                    onCleanOrphans = viewModel::deleteOrphans,
                    onLoadGlossary = viewModel::glossary,
                    onAddGlossary = viewModel::addGlossaryEntry,
                    onUpdateGlossary = viewModel::updateGlossaryEntry,
                    onRemoveGlossary = viewModel::removeGlossaryEntry,
                    onRemoveWord = viewModel::removeSavedWord,
                    onReviewModeChange = viewModel::setReviewMode,
                    onCustomReviewChange = viewModel::setCustomReview,
                    onRemindersChange = viewModel::setReminders,
                    onReviewWord = viewModel::reviewWord,
                    onExportVocabulary = viewModel::exportVocabulary,
                    onSpeak = speak,
                    update = state.update,
                    onCheckForUpdate = { viewModel.checkForUpdate(silent = false) },
                    onAutoCheckChange = viewModel::setAutoCheck,
                    onUbuntuMirrorChange = viewModel::setUbuntuMirror,
                    onDownloadUpdate = viewModel::downloadUpdate,
                    onCancelUpdateDownload = viewModel::cancelUpdateDownload,
                    onRollbackNativeUpdate = viewModel::rollbackNativeUpdate,
                    onReleaseSourceChange = viewModel::setReleaseCatalogUrl,
                    releaseHistory = releaseHistory,
                    onRefreshReleaseHistory = viewModel::refreshReleaseHistory,
                    onMarkReleaseHistoryRead = viewModel::markReleaseHistoryRead,
                    onDismissMessage = viewModel::clearMessage,
                    onSaveSyncSettings = viewModel::saveSyncSettings,
                    onSyncLogin = viewModel::syncLogin,
                    onSyncNow = viewModel::syncNow,
                    onSyncLogout = viewModel::syncLogout,
                    onRefreshCloudBooks = viewModel::refreshCloudBooks,
                    onDownloadCloudBook = viewModel::downloadCloudBook,
                    onRefreshSyncDetail = viewModel::refreshSyncDetail,
                    uiAnimSpeed = uiAnimSpeed,
                    onAnimSpeedChange = onAnimSpeedChange,
                    onSkinChanged = onSkinChanged
                )
                }
                screen(RouteKey.READER) {
                val book = currentBook ?: return@screen
                // A Reader -> Reader change must replace the WebView and book-bound effects.
                key(book.id) {
                ReaderScreen(
                    book = book,
                    viewModel = viewModel,
                    aiSettings = state.aiSettings,
                    savedWords = state.savedWords,
                    reviewPace = state.reviewPace,
                    reviewPreset = state.reviewPreset,
                    customReview = state.customReview,
                    reminders = state.reminders,
                    onReviewModeChange = viewModel::setReviewMode,
                    onCustomReviewChange = viewModel::setCustomReview,
                    onRemindersChange = viewModel::setReminders,
                    onSpeak = speak,
                    onClose = viewModel::closeBook,
                    packCenterOpen = packFocus != null,
                    onOpenResources = { focus ->
                        packBookId = book.id
                        packFocus = focus
                    },
                    onAppearanceChanged = onReaderThemeChanged
                )
                }
                }
            }
        }
        AppNavHost(
            screens = screens,
            overlays = remember { overlayRegistry { } },
            nav = nav,
            // closeBook 会先清空 currentBook；LaunchedEffect 尚未同步导航栈时，
            // 也必须立即显示书架，不能拿上一帧的 Reader 路由渲染本帧的空书籍。
            route = desiredRoute
        )
    }

    state.books.firstOrNull { it.id == explanationSetupBookId }?.let { book ->
        // A new store restarts the dialog's load effect. Keep both store and draft scoped to the owning library.
        key(viewModel, book.id, book.extractedDir) {
            com.linguareader.app.reader.ReaderExplanationSetupDialog(
                book = book,
                store = remember { viewModel.explanationStoreFor(book) },
                aiSettings = state.aiSettings,
                onDismiss = { explanationSetupBookId = null }
            )
        }
    }

    packFocus?.let { focus ->
        PackCenter(viewModel, state, focus, packBookId, browseInitially = focus == PackFocus.ALL) {
            viewModel.dismissPackCenter()
            packFocus = null
        }
    }

    // Keep pronunciation failures above lookup/review dialogs; the global Snackbar is behind them.
    speechFailure?.let { failure ->
        WordSpeechFailureDialog(failure = failure, onDismiss = { speechFailure = null })
    }

    state.launchPrompt?.let { prompt ->
        LaunchPromptDialog(prompt = prompt, onDismiss = viewModel::dismissLaunchPrompt,
            onAcknowledgeRelease = viewModel::acknowledgeReleaseNotes)
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        SnackbarHost(
            hostState = snackbar.hostState,
            modifier = Modifier.padding(bottom = 72.dp)
        ) { data ->
            // 中性提示沿用墨色容器（日深夜浅互逆）；成功/失败换语义色容器，
            // 米色纸底上不再是「米色条」，且一眼可辨结果好坏。
            val tone = (data.visuals as? AppSnackbarVisuals)?.tone ?: StatusTone.NEUTRAL
            val (container, content) = snackbarColorsFor(tone, LocalLinguaPalette.current)
            Snackbar(
                snackbarData = data,
                containerColor = container,
                contentColor = content,
                shape = SmallShape
            )
        }
    }
}

@Composable
private fun rememberEnglishSpeaker(
    onFailure: (SingleWordSpeaker.Failure) -> Unit
): (String) -> Unit {
    val context = LocalContext.current
    val currentFailure by rememberUpdatedState(onFailure)
    val speaker = remember(context) {
        createAndroidSingleWordSpeaker(context) { currentFailure(it) }
    }
    DisposableEffect(speaker) {
        speaker.start()
        onDispose { speaker.close() }
    }
    return remember(speaker) { speaker::speak }
}
