package com.linguareader.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import me.friwi.jcefmaven.CefAppBuilder
import org.cef.CefClient
import org.cef.CefApp
import org.cef.CefSettings
import org.cef.browser.CefBrowser
import org.cef.browser.CefFrame
import org.cef.browser.CefMessageRouter
import org.cef.callback.CefNative
import org.cef.callback.CefQueryCallback
import org.cef.handler.CefLoadHandlerAdapter
import org.cef.handler.CefMessageRouterHandler
import org.cef.handler.CefLifeSpanHandlerAdapter
import kotlinx.coroutines.CancellationException
import java.io.File
import java.net.URI
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

internal fun sameReaderDocumentUrl(expected: String, actual: String): Boolean = runCatching {
    fun file(value: String): File {
        val uri = URI(value)
        require(uri.scheme.equals("file", ignoreCase = true))
        return File(URI(uri.scheme, uri.authority, uri.path, null, null)).canonicalFile
    }
    file(expected) == file(actual)
}.getOrDefault(false)

internal fun configureDesktopCefProfile(home: File, settings: CefSettings): File {
    val homeRoot = home.canonicalFile
    val profileRoot = File(homeRoot, "chromium-profile").canonicalFile
    val profileCache = File(profileRoot, "Default").canonicalFile
    check(profileRoot.toPath().startsWith(homeRoot.toPath()) && profileCache.toPath().startsWith(profileRoot.toPath())) {
        "Chromium profile必须保留在本应用数据目录内"
    }
    for (directory in listOf(profileRoot, profileCache)) {
        check(directory.isDirectory || directory.mkdirs()) { "无法创建Chromium数据目录：${directory.absolutePath}" }
    }
    settings.root_cache_path = profileRoot.absolutePath
    settings.cache_path = profileCache.absolutePath
    settings.log_file = File(homeRoot, "jcef.log").absolutePath
    println("JCEF_PROFILE root=${settings.root_cache_path} cache=${settings.cache_path} log=${settings.log_file}")
    return profileRoot
}

/**
 * 桌面 JCEF 运行时单例（迁移方案路线 B，M4）。
 *
 * jcefmaven 负责下载/引导 CEF（首次运行约 100-200MB，落到 `<home>/jcef-cache`）。
 * 初始化失败（离线/平台不支持）时 [available] = false，阅读屏降级为纯文本
 * （方案 §6 的降级承诺：书架/生词本/复习/听书仍可用）。
 *
 * JS↔Java 桥对应 Android 的 `@JavascriptInterface ReaderBridge`：页面加载完成后
 * 注入 shim（见 DesktopReaderPane），shim 经 CefMessageRouter 的 cefQuery 把
 * `方法名|json` 发回 [onBridgeCall] 分发——与 Android 端同一组方法名与参数。
 */
object DesktopCefRuntime {
    private class NativeResources(val app: CefApp, val client: CefClient, val browser: CefBrowser) : AutoCloseable {
        private val closed = AtomicBoolean(false)
        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            try { browser.close(true) } finally { try { client.dispose() } finally { app.dispose() } }
        }
    }
    private val lifetime = DesktopNativeLifetime<NativeResources>()
    private val positions = DesktopPositionBarrier()
    var available: Boolean by mutableStateOf(true)
        private set
    var failureMessage: String by mutableStateOf("")
        private set
    var nativeReady: Boolean by mutableStateOf(false)
        private set
    @Volatile private var expectedUrl: String = ""

    /** 分发 `方法名|json` 桥调用；由 DesktopReaderPane 在装配时设置。 */
    @Volatile var onBridgeCall: ((method: String, argsJson: String) -> Unit)? = null

    /** 每次页面加载完成时要注入的 JS 队列（shim/bootstrap/生词），由阅读屏设置。 */
    @Volatile var injector: (() -> List<String>)? = null

    private val initializationLock = Any()

    /** 创建（或复用）浏览器；加载完成后回调当前 URL，供注入 bootstrap。 */
    fun acquire(home: File, startUrl: String): CefBrowser? = synchronized(initializationLock) {
        val ticket = lifetime.ticket() ?: return null
        var newApp: CefApp? = null
        var newClient: CefClient? = null
        var created: NativeResources? = null
        try {
            if (lifetime.current() == null) {
                val builder = CefAppBuilder()
                val profile = configureDesktopCefProfile(home, builder.cefSettings)
                val cache = System.getProperty("lr.jcef.cache")?.let(::File) ?: File(home, "jcef-cache")
                builder.setInstallDir(cache)
                // Do not bypass JCEFMaven's installation checks. An empty mirror list prevents network
                // downloads while still allowing an existing cache or classpath native bundle offline.
                if (!java.lang.Boolean.getBoolean("lr.jcef.allowDownload")) builder.setMirrors(emptyList())
                builder.setProgressHandler { step, percent ->
                    if (!lifetime.isActive(ticket)) throw CancellationException("工作台窗口已关闭，取消JCEF初始化")
                    println("JCEF_INSTALL $step $percent")
                }
                builder.cefSettings.windowless_rendering_enabled = false
                val cefApp = builder.build()
                newApp = cefApp
                if (!lifetime.isActive(ticket)) { cefApp.dispose(); return null }
                val cefClient = cefApp.createClient()
                newClient = cefClient
                val router = CefMessageRouter.create()
                router.addHandler(BridgeHandler(), true)
                cefClient.addMessageRouter(router)
                cefClient.addLifeSpanHandler(object : CefLifeSpanHandlerAdapter() {
                    override fun onAfterCreated(browser: CefBrowser?) {
                        val current = browser ?: return
                        if (lifetime.isActive(ticket) && current === lifetime.current()?.browser && current.identifier > 0) {
                            nativeReady = true
                            DesktopReaderAcceptance.active?.nativeReady(cache, profile, current.identifier)
                            current.loadURL(expectedUrl.ifBlank { startUrl })
                        }
                    }
                })
                cefClient.addLoadHandler(object : CefLoadHandlerAdapter() {
                    override fun onLoadEnd(browser: CefBrowser?, frame: CefFrame?, httpStatusCode: Int) {
                        val b = browser ?: return
                        if (!lifetime.isActive(ticket)) return
                        if (b !== lifetime.current()?.browser) return
                        if (frame?.isMain == true && sameReaderDocumentUrl(expectedUrl, frame.url)) {
                            injector?.invoke()?.forEach { js -> b.executeJavaScript(js, b.url, 0) }
                            DesktopReaderAcceptance.active?.let { b.executeJavaScript(it.probeScript(), b.url, 0) }
                        }
                    }
                })
                // A Java browser handle is not proof that Chromium created a native browser.
                created = NativeResources(cefApp, cefClient, cefClient.createBrowser("about:blank", false, false))
                if (!lifetime.publish(ticket, created)) return null
                if (created.browser.identifier > 0) {
                    nativeReady = true
                    DesktopReaderAcceptance.active?.nativeReady(cache, profile, created.browser.identifier)
                }
            }
            if (!lifetime.isActive(ticket)) return null
            lifetime.current()?.browser?.also {
                // A windowed CEF browser may not exist natively until SwingPanel attaches its component.
                if (it.identifier > 0) it.loadURL(expectedUrl.ifBlank { startUrl })
            }
        } catch (failure: Throwable) {
            if (created != null) lifetime.discard(created)
            else { try { newClient?.dispose() } finally { newApp?.dispose() } }
            if (!lifetime.isActive(ticket)) return null
            nativeReady = false
            failureMessage = (failure.message ?: failure.javaClass.simpleName) +
                if (!java.lang.Boolean.getBoolean("lr.jcef.allowDownload")) "（本次未允许下载内核；可配置已安装缓存，或显式启用 lr.jcef.allowDownload）" else ""
            available = false
            DesktopReaderAcceptance.active?.fallback(failureMessage)
            println("JCEF 初始化失败，阅读屏降级为纯文本：$failureMessage")
            null
        }
    }

    fun executeJavaScript(js: String) {
        lifetime.current()?.browser?.let { it.executeJavaScript(js, it.url, 0) }
    }

    fun loadUrl(url: String) {
        expectedUrl = url
        lifetime.current()?.browser?.loadURL(url)
    }

    fun expectDocument(url: String) { expectedUrl = url }

    suspend fun readPosition(documentToken: String): JSONObject {
        val ticket = positions.begin(documentToken)
        try {
            val browser = lifetime.current()?.browser ?: error("JCEF尚未就绪，无法确认当前位置")
            browser.executeJavaScript(positions.script(ticket), browser.url, 0)
            return positions.await(ticket)
        } catch (failure: Exception) {
            positions.cancel(ticket, failure)
            throw failure
        }
    }

    fun dispose() {
        onBridgeCall = null
        injector = null
        positions.cancelAll()
        nativeReady = false
        // Does not acquire initializationLock; slow downloads cannot block the window thread.
        lifetime.close()
    }

    private class BridgeHandler : CefMessageRouterHandler {
        override fun onQuery(
            browser: CefBrowser?, frame: CefFrame?, queryId: Long,
            request: String?, persistent: Boolean, callback: CefQueryCallback?
        ): Boolean {
            if (lifetime.ticket() == null) return false
            if (browser !== lifetime.current()?.browser) return false
            if (frame?.isMain != true || !sameReaderDocumentUrl(expectedUrl, frame.url)) return false
            try {
                val message = parseDesktopBridgeMessage(request) ?: return false
                if (message.method == "desktopPosition") {
                    if (!positions.receive(message.args)) callback?.failure(-1, "没有等待中的位置请求")
                    else callback?.success("已取得实际位置")
                    return true
                }
                val acceptanceReply = DesktopReaderAcceptance.active?.query(message.method, message.args)
                if (acceptanceReply == null) DesktopCefRuntime.onBridgeCall?.invoke(message.method, message.args.toString())
                callback?.success(acceptanceReply ?: "")
            } catch (failure: Exception) {
                callback?.failure(-1, "桥接消息无效：${failure.message}")
            }
            return true
        }

        override fun onQueryCanceled(browser: CefBrowser?, frame: CefFrame?, queryId: Long) {}

        // CefNative：纯 JVM 侧由 jcefmaven 接管 native 引用计数，保持空实现即可。
        override fun setNativeRef(identifer: String?, nativeRef: Long) {}
        override fun getNativeRef(identifer: String?): Long = 0
    }
}
