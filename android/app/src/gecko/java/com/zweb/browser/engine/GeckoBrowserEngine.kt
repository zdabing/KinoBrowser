package com.zweb.browser.engine

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import com.zweb.browser.bridge.CoreBridge
import com.zweb.browser.browser.AdBlockFilter
import com.zweb.browser.browser.SnifferCallbacks
import com.zweb.browser.model.ActivePageVideoState
import com.zweb.browser.model.DetectedMedia
import com.zweb.browser.model.MediaKind
import com.zweb.browser.model.PrivacyShieldConfig
import com.zweb.browser.model.QualityOption
import com.zweb.browser.model.SubtitleOption
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.MediaSession
import org.mozilla.geckoview.StorageController
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController

object BrowserEngineFactory : EngineCreateBridge {
    override fun create(
        context: Context,
        callbacks: SnifferCallbacks,
        onPopupStateChanged: (Boolean, String) -> Unit,
    ): BrowserEngineAdapter = GeckoBrowserEngine(context.applicationContext, callbacks, onPopupStateChanged)
}

class GeckoBrowserEngine(
    private val appContext: Context,
    private val callbacks: SnifferCallbacks,
    private val onPopupStateChanged: (Boolean, String) -> Unit,
) : BrowserEngineAdapter {

    override val engineName: String = "GeckoView 138 (WebExtensions)"
    override val supportsNativeExtensions: Boolean = true

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newCachedThreadPool()

    private data class TabHolder(
        val session: GeckoSession,
        val view: GeckoView,
        var currentUrl: String = "about:blank",
        var currentTitle: String = "",
        var canBack: Boolean = false,
        var canForward: Boolean = false,
        var isLoading: Boolean = false,
        var progress: Int = 0,
        var mediaSession: MediaSession? = null,
        var scrollY: Int = 0,
        var isWebFullscreen: Boolean = false,
        var onScrollDelta: (Int) -> Unit = {},
        var onPullProgress: (Float, Boolean) -> Unit = { _, _ -> },
        var onPullRefreshTriggered: () -> Unit = {},
        val controlPorts: CopyOnWriteArrayList<WebExtension.Port> = CopyOnWriteArrayList(),
    )

    private val tabs = ConcurrentHashMap<String, TabHolder>()
    private val pendingUrls = ConcurrentHashMap<String, String>()
    private val extensionActions = ConcurrentHashMap<String, WebExtension.Action>()
    private val seenStreams = ConcurrentHashMap<String, Long>()
    private val fallbackControlPorts = CopyOnWriteArrayList<WebExtension.Port>()
    private val oneShotAllowedUrls = ConcurrentHashMap.newKeySet<String>()
    private val snifferDelegate = SnifferMessageDelegate()

    @Volatile
    private var snifferExtension: WebExtension? = null

    @Volatile
    private var activeTabId: String? = null

    @Volatile
    private var lastPositiveVideoAtMs: Long = 0L

    @Volatile
    private var lastVideoState: ActivePageVideoState = ActivePageVideoState()

    @Volatile
    private var lastTopRect: IntArray = intArrayOf(0, 0, 0, 0)

    @Volatile
    private var popupSession: GeckoSession? = null

    @Volatile
    private var privacyConfig: PrivacyShieldConfig = PrivacyShieldConfig()

    private val runtime: GeckoRuntime by lazy {
        val cb = ContentBlocking.Settings.Builder()
            .antiTracking(ContentBlocking.AntiTracking.DEFAULT)
            .build()
        val settings = GeckoRuntimeSettings.Builder()
            .extensionsProcessEnabled(true)
            .extensionsWebAPIEnabled(true)
            .contentBlocking(cb)
            .consoleOutput(false)
            .build()
        GeckoRuntime.create(appContext, settings).also { rt ->
            setupExtensionRuntime(rt)
        }
    }

    init {
        // Trigger runtime + built-in sniffer extension initialization early
        runtime
    }

    private fun setupExtensionRuntime(rt: GeckoRuntime) {
        val controller = rt.webExtensionController
        controller.promptDelegate = object : WebExtensionController.PromptDelegate {
            override fun onInstallPromptRequest(
                extension: WebExtension,
                permissions: Array<String>,
                origins: Array<String>,
            ): GeckoResult<WebExtension.PermissionPromptResponse> {
                return GeckoResult.fromValue(
                    WebExtension.PermissionPromptResponse(true, true)
                )
            }
        }

        controller.ensureBuiltIn(SNIFFER_EXT_URI, SNIFFER_EXT_ID).accept(
            { ext ->
                if (ext != null) {
                    Log.i(TAG, "Built-in sniffer extension loaded: ${ext.id}")
                    snifferExtension = ext
                    mainHandler.post {
                        ext.setMessageDelegate(snifferDelegate, SNIFFER_NATIVE_APP)
                        tabs.values.forEach { holder ->
                            holder.session.webExtensionController.setMessageDelegate(
                                ext,
                                snifferDelegate,
                                SNIFFER_NATIVE_APP,
                            )
                        }
                    }
                }
            },
            { err ->
                Log.e(TAG, "Failed to load built-in sniffer extension", err)
            },
        )
    }

    override fun createBrowserSurfaceView(
        context: Context,
        tabId: String,
        isIncognito: Boolean,
        onScrollDelta: (Int) -> Unit,
        onPullProgress: (Float, Boolean) -> Unit,
        onPullRefreshTriggered: () -> Unit,
    ): View {
        val existing = tabs[tabId]
        if (existing != null) {
            existing.onScrollDelta = onScrollDelta
            existing.onPullProgress = onPullProgress
            existing.onPullRefreshTriggered = onPullRefreshTriggered
            (existing.view.parent as? ViewGroup)?.removeView(existing.view)
            return existing.view
        }

        val sessionSettings = GeckoSessionSettings.Builder()
            .usePrivateMode(isIncognito)
            .build()
        val session = GeckoSession(sessionSettings)
        val geckoView = GeckoView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        val holder = TabHolder(
            session = session,
            view = geckoView,
            onScrollDelta = onScrollDelta,
            onPullProgress = onPullProgress,
            onPullRefreshTriggered = onPullRefreshTriggered,
        )
        tabs[tabId] = holder

        val density = context.resources.displayMetrics.density
        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat().coerceAtLeast(16f * density)
        val triggerPx = 110f * density
        var downX = 0f
        var downY = 0f
        var lastY = 0f
        var pullEligible = false
        var pullActive = false
        var lastPullProgress = 0f

        geckoView.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.x
                    downY = ev.y
                    lastY = ev.y
                    pullEligible = holder.scrollY <= 2 &&
                        !holder.isWebFullscreen &&
                        holder.currentUrl != "about:blank" &&
                        ev.pointerCount == 1
                    pullActive = false
                    lastPullProgress = 0f
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    if (pullActive) {
                        holder.onPullProgress(0f, false)
                    }
                    pullEligible = false
                    pullActive = false
                    lastPullProgress = 0f
                }
                MotionEvent.ACTION_MOVE -> {
                    val dyStep = (lastY - ev.y).toInt()
                    if (kotlin.math.abs(dyStep) > 12) {
                        holder.onScrollDelta(dyStep)
                        lastY = ev.y
                    }
                    if (ev.pointerCount > 1 || holder.scrollY > 4 || holder.isWebFullscreen) {
                        if (pullActive) {
                            holder.onPullProgress(0f, false)
                        }
                        pullEligible = false
                        pullActive = false
                        lastPullProgress = 0f
                    } else if (pullEligible) {
                        val dx = ev.x - downX
                        val dy = ev.y - downY
                        if (!pullActive) {
                            if (dy < -12f || kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.15f) {
                                pullEligible = false
                            } else if (dy > touchSlop && dy > kotlin.math.abs(dx) * 1.4f) {
                                pullActive = true
                            }
                        }
                        if (pullActive) {
                            val rawPull = (dy - touchSlop).coerceAtLeast(0f)
                            val damped = if (rawPull <= triggerPx) {
                                rawPull / triggerPx
                            } else {
                                1f + ((rawPull - triggerPx) / (triggerPx * 3f)).coerceAtMost(0.32f)
                            }
                            lastPullProgress = damped
                            holder.onPullProgress(damped, true)
                            if (rawPull <= 0f) {
                                pullActive = false
                                lastPullProgress = 0f
                                holder.onPullProgress(0f, false)
                            }
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val shouldRefresh = pullActive &&
                        ev.actionMasked == MotionEvent.ACTION_UP &&
                        lastPullProgress >= 1.0f
                    if (pullActive) {
                        holder.onPullProgress(0f, false)
                    }
                    pullActive = false
                    pullEligible = false
                    lastPullProgress = 0f
                    if (shouldRefresh) {
                        geckoView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        holder.onPullRefreshTriggered()
                    }
                }
            }
            false
        }

        session.scrollDelegate = object : GeckoSession.ScrollDelegate {
            override fun onScrollChanged(session: GeckoSession, scrollX: Int, scrollY: Int) {
                holder.scrollY = scrollY
            }
        }

        session.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                holder.currentUrl = url
                holder.scrollY = 0
                holder.isLoading = true
                holder.progress = 15
                seenStreams.clear()
                lastPositiveVideoAtMs = 0L
                lastTopRect = intArrayOf(0, 0, 0, 0)
                lastVideoState = ActivePageVideoState()
                mainHandler.post { callbacks.onPageNavigationStarted(url) }
                notifyTab(tabId, holder)
            }

            override fun onProgressChange(session: GeckoSession, progress: Int) {
                holder.progress = progress
                holder.isLoading = progress < 100
                notifyTab(tabId, holder)
            }

            override fun onPageStop(session: GeckoSession, success: Boolean) {
                holder.isLoading = false
                holder.progress = 100
                notifyTab(tabId, holder)
            }
        }

        session.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLocationChange(
                session: GeckoSession,
                url: String?,
                perms: List<GeckoSession.PermissionDelegate.ContentPermission>,
                hasUserGesture: Boolean,
            ) {
                holder.currentUrl = url ?: holder.currentUrl
                notifyTab(tabId, holder)
            }

            override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
                holder.canBack = canGoBack
                notifyTab(tabId, holder)
            }

            override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) {
                holder.canForward = canGoForward
                notifyTab(tabId, holder)
            }

            override fun onLoadRequest(
                session: GeckoSession,
                request: GeckoSession.NavigationDelegate.LoadRequest,
            ): GeckoResult<AllowOrDeny>? {
                val uri = request.uri
                val trigger = request.triggerUri.orEmpty()
                val sourceUrl = trigger.takeIf {
                    it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
                } ?: holder.currentUrl
                Log.d(
                    TAG,
                    "onLoadRequest uri=$uri trigger=$trigger cur=${holder.currentUrl} direct=${request.isDirectNavigation} redir=${request.isRedirect} target=${request.target}",
                )
                if (oneShotAllowedUrls.remove(uri)) {
                    return GeckoResult.fromValue(AllowOrDeny.ALLOW)
                }
                if (AdBlockFilter.isBlockedAppScheme(uri)) {
                    mainHandler.post { callbacks.onPopupBlocked(uri) }
                    return GeckoResult.fromValue(AllowOrDeny.DENY)
                }
                val isAppInitiated = request.isDirectNavigation && trigger.isBlank() && !request.isRedirect
                if (isAppInitiated) {
                    return GeckoResult.fromValue(AllowOrDeny.ALLOW)
                }
                if (AdBlockFilter.shouldPromptExternalRedirect(uri, sourceUrl, privacyConfig)) {
                    val sourceHost = AdBlockFilter.extractHost(sourceUrl)
                    val isKnownAd = AdBlockFilter.isLikelyPopunderOrAd(uri, sourceHost, privacyConfig.customAdRules)
                    if (isKnownAd) {
                        mainHandler.post { callbacks.onAdBlocked(uri) }
                    } else {
                        mainHandler.post { callbacks.onPopupBlocked(uri) }
                    }
                    return GeckoResult.fromValue(AllowOrDeny.DENY)
                }
                return GeckoResult.fromValue(AllowOrDeny.ALLOW)
            }

            override fun onSubframeLoadRequest(
                session: GeckoSession,
                request: GeckoSession.NavigationDelegate.LoadRequest,
            ): GeckoResult<AllowOrDeny>? {
                val pageHost = AdBlockFilter.extractHost(holder.currentUrl)
                if (AdBlockFilter.shouldBlockAd(request.uri, pageHost, privacyConfig)) {
                    mainHandler.post { callbacks.onAdBlocked(request.uri) }
                    return GeckoResult.fromValue(AllowOrDeny.DENY)
                }
                return GeckoResult.fromValue(AllowOrDeny.ALLOW)
            }

            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? {
                Log.d(TAG, "onNewSession uri=$uri cur=${holder.currentUrl}")
                if (uri.isBlank() || uri == "about:blank" || uri.startsWith("javascript:", ignoreCase = true)) {
                    return GeckoResult.fromValue(null)
                }
                if (oneShotAllowedUrls.remove(uri)) {
                    oneShotAllowedUrls.add(uri)
                    session.loadUri(uri)
                    return GeckoResult.fromValue(null)
                }
                if (AdBlockFilter.isBlockedAppScheme(uri)) {
                    mainHandler.post { callbacks.onPopupBlocked(uri) }
                    return GeckoResult.fromValue(null)
                }
                if (AdBlockFilter.shouldPromptExternalRedirect(uri, holder.currentUrl, privacyConfig)) {
                    val sourceHost = AdBlockFilter.extractHost(holder.currentUrl)
                    val isKnownAd = AdBlockFilter.isLikelyPopunderOrAd(uri, sourceHost, privacyConfig.customAdRules)
                    if (isKnownAd) {
                        mainHandler.post { callbacks.onAdBlocked(uri) }
                    } else {
                        mainHandler.post { callbacks.onPopupBlocked(uri) }
                    }
                    return GeckoResult.fromValue(null)
                }
                oneShotAllowedUrls.add(uri)
                session.loadUri(uri)
                return GeckoResult.fromValue(null)
            }
        }

        session.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) {
                holder.currentTitle = title.orEmpty()
                notifyTab(tabId, holder)
            }

            override fun onFullScreen(session: GeckoSession, fullScreen: Boolean) {
                holder.isWebFullscreen = fullScreen
                mainHandler.post { callbacks.onWebFullScreenChanged(fullScreen) }
            }
        }

        session.permissionDelegate = object : GeckoSession.PermissionDelegate {
            override fun onContentPermissionRequest(
                session: GeckoSession,
                perm: GeckoSession.PermissionDelegate.ContentPermission,
            ): GeckoResult<Int> {
                val decision = when (perm.permission) {
                    GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_AUDIBLE,
                    GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE,
                    GeckoSession.PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS,
                    GeckoSession.PermissionDelegate.PERMISSION_STORAGE_ACCESS,
                    GeckoSession.PermissionDelegate.PERMISSION_PERSISTENT_STORAGE,
                    -> GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW
                    else -> GeckoSession.PermissionDelegate.ContentPermission.VALUE_PROMPT
                }
                return GeckoResult.fromValue(decision)
            }
        }

        session.mediaSessionDelegate = object : MediaSession.Delegate {
            override fun onActivated(session: GeckoSession, mediaSession: MediaSession) {
                holder.mediaSession = mediaSession
            }

            override fun onDeactivated(session: GeckoSession, mediaSession: MediaSession) {
                if (holder.mediaSession === mediaSession) {
                    holder.mediaSession = null
                }
            }

            override fun onPlay(session: GeckoSession, mediaSession: MediaSession) {
                holder.mediaSession = mediaSession
            }

            override fun onPause(session: GeckoSession, mediaSession: MediaSession) {
                holder.mediaSession = mediaSession
            }
        }

        snifferExtension?.let { ext ->
            session.webExtensionController.setMessageDelegate(ext, snifferDelegate, SNIFFER_NATIVE_APP)
        }

        session.open(runtime)
        geckoView.setSession(session)
        runtime.webExtensionController.setTabActive(session, true)
        activeTabId = tabId
        pendingUrls.remove(tabId)?.let { session.loadUri(it) }
        return geckoView
    }

    private fun notifyTab(tabId: String, holder: TabHolder) {
        if (activeTabId != tabId) return
        callbacks.onPageStateChanged(
            url = holder.currentUrl,
            title = holder.currentTitle,
            progress = holder.progress,
            isLoading = holder.isLoading,
            canBack = holder.canBack,
            canForward = holder.canForward,
        )
    }

    override fun loadUrl(tabId: String, url: String) {
        oneShotAllowedUrls.add(url)
        val holder = tabs[tabId]
        if (holder != null) {
            holder.session.loadUri(url)
        } else {
            pendingUrls[tabId] = url
        }
    }

    override fun stopAndBlank(tabId: String) {
        tabs[tabId]?.session?.apply {
            stop()
            loadUri("about:blank")
        }
    }

    override fun reload(tabId: String) {
        tabs[tabId]?.session?.reload()
    }

    override fun goBack(tabId: String): Boolean {
        val holder = tabs[tabId] ?: return false
        return if (holder.canBack) {
            holder.session.goBack()
            true
        } else {
            false
        }
    }

    override fun goForward(tabId: String): Boolean {
        val holder = tabs[tabId] ?: return false
        return if (holder.canForward) {
            holder.session.goForward()
            true
        } else {
            false
        }
    }

    override fun findInPage(tabId: String, query: String) {
        val session = tabs[tabId]?.session ?: return
        if (query.isBlank()) {
            session.finder.clear()
        } else {
            session.finder.find(query, 0)
        }
    }

    override fun clearFindInPage(tabId: String) {
        tabs[tabId]?.session?.finder?.clear()
    }

    override fun clearBrowsingData(clearCookies: Boolean, clearCache: Boolean, onDone: () -> Unit) {
        var flags = 0L
        if (clearCookies) flags = flags or StorageController.ClearFlags.COOKIES
        if (clearCache) flags = flags or StorageController.ClearFlags.ALL_CACHES or StorageController.ClearFlags.SITE_DATA
        if (flags == 0L) {
            onDone()
            return
        }
        runtime.storageController.clearData(flags).accept(
            { mainHandler.post(onDone) },
            { mainHandler.post(onDone) },
        )
    }

    override fun applyPrivacyConfig(config: PrivacyShieldConfig) {
        privacyConfig = config
        setAdBlockEnabled(config.adBlockEnabled)
        val refreshPayload = JSONObject().apply { put("action", "refreshAdConfig") }
        mainHandler.post {
            tabs.values.flatMap { it.controlPorts }.plus(fallbackControlPorts).distinct().forEach { port ->
                runCatching { port.postMessage(refreshPayload) }
            }
        }
    }

    override fun setDesktopMode(tabId: String, enabled: Boolean) {
        val holder = tabs[tabId] ?: return
        holder.session.settings.userAgentMode = if (enabled) {
            GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
        } else {
            GeckoSessionSettings.USER_AGENT_MODE_MOBILE
        }
        holder.session.reload()
    }

    override fun setAdBlockEnabled(enabled: Boolean) {
        val level = if (enabled) ContentBlocking.AntiTracking.DEFAULT else ContentBlocking.AntiTracking.NONE
        runtime.settings.contentBlocking.setAntiTracking(level)
    }

    override fun setActiveTab(tabId: String) {
        activeTabId = tabId
        tabs.forEach { (id, holder) ->
            runtime.webExtensionController.setTabActive(holder.session, id == tabId)
        }
    }

    override fun destroyTab(tabId: String) {
        tabs.remove(tabId)?.let {
            it.view.releaseSession()
            it.session.close()
        }
    }

    override fun pauseActiveVideo(tabId: String) {
        tabs[tabId]?.mediaSession?.pause()
        controlActiveVideo(tabId, "pause")
    }

    override fun controlActiveVideo(
        tabId: String,
        action: String,
        value: Double,
        text: String,
    ) {
        val payload = JSONObject().apply {
            put("action", action)
            put("value", value)
            put("text", text)
        }
        mainHandler.post {
            val targets = tabs[tabId]?.controlPorts.orEmpty() + fallbackControlPorts
            targets.distinct().forEach { port ->
                runCatching { port.postMessage(payload) }
            }
        }
    }

    override fun exitWebFullScreen(tabId: String) {
        tabs[tabId]?.session?.exitFullScreen()
    }

    override fun allowOneShotRedirect(tabId: String, url: String) {
        oneShotAllowedUrls.add(url)
        tabs[tabId]?.session?.loadUri(url)
    }

    override fun releaseAll() {
        dismissPopup()
        tabs.values.forEach {
            it.view.releaseSession()
            it.session.close()
        }
        tabs.clear()
    }

    override fun listExtensions(onResult: (List<InstalledExtensionItem>) -> Unit) {
        runtime.webExtensionController.list().accept(
            { list ->
                val items = (list ?: emptyList())
                    .filter { it.id != SNIFFER_EXT_ID }
                    .map { ext ->
                        attachActionDelegate(ext)
                        val meta = ext.metaData
                        InstalledExtensionItem(
                            id = ext.id,
                            name = meta?.name ?: ext.id,
                            version = meta?.version ?: "1.0",
                            description = meta?.description ?: "",
                            enabled = meta?.enabled ?: true,
                            hasPopup = extensionActions.containsKey(ext.id) || meta != null,
                            optionsPageUrl = meta?.optionsPageUrl,
                        )
                    }
                mainHandler.post { onResult(items) }
            },
            { _ -> mainHandler.post { onResult(emptyList()) } },
        )
    }

    private fun attachActionDelegate(ext: WebExtension) {
        ext.setActionDelegate(object : WebExtension.ActionDelegate {
            override fun onBrowserAction(
                extension: WebExtension,
                session: GeckoSession?,
                action: WebExtension.Action,
            ) {
                extensionActions[extension.id] = action
            }

            override fun onPageAction(
                extension: WebExtension,
                session: GeckoSession?,
                action: WebExtension.Action,
            ) {
                extensionActions.putIfAbsent(extension.id, action)
            }

            override fun onTogglePopup(
                extension: WebExtension,
                action: WebExtension.Action,
            ): GeckoResult<GeckoSession>? {
                return openExtensionPopupSession(extension)
            }

            override fun onOpenPopup(
                extension: WebExtension,
                action: WebExtension.Action,
            ): GeckoResult<GeckoSession>? {
                return openExtensionPopupSession(extension)
            }
        })
    }

    private fun openExtensionPopupSession(extension: WebExtension): GeckoResult<GeckoSession> {
        popupSession?.close()
        val session = GeckoSession()
        session.open(runtime)
        popupSession = session
        val title = extension.metaData?.name ?: extension.id
        mainHandler.post { onPopupStateChanged(true, title) }
        return GeckoResult.fromValue(session)
    }

    override fun installFromUrlOrCrx(urlOrStoreLink: String, onResult: (Boolean, String) -> Unit) {
        val trimmed = urlOrStoreLink.trim()
        if (trimmed.isBlank()) {
            onResult(false, "请输入扩展链接或 Chrome 扩展 ID")
            return
        }

        if (trimmed.lowercase().endsWith(".xpi") || trimmed.contains("addons.mozilla.org")) {
            runtime.webExtensionController.install(trimmed).accept(
                { ext ->
                    ext?.let { attachActionDelegate(it) }
                    mainHandler.post { onResult(true, "已安装扩展：${ext?.metaData?.name ?: "完成"}") }
                },
                { err ->
                    mainHandler.post { onResult(false, "XPI 安装失败：${err?.message ?: "未知错误"}") }
                },
            )
            return
        }

        ioExecutor.submit {
            runCatching {
                val downloadUrl = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                    runCatching { CoreBridge.resolveChromeCrxUrl(trimmed) }.getOrDefault(trimmed)
                } else {
                    CoreBridge.resolveChromeCrxUrl(trimmed)
                }
                val conn = (URL(downloadUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 30000
                    instanceFollowRedirects = true
                    setRequestProperty(
                        "User-Agent",
                        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131.0.0.0 Safari/537.36",
                    )
                }
                val bytes = conn.inputStream.use { it.readBytes() }
                conn.disconnect()
                installConvertedArchiveBytes(bytes, null, onResult)
            }.onFailure { err ->
                mainHandler.post { onResult(false, "下载 CRX 失败：${err.message ?: "网络错误"}") }
            }
        }
    }

    override fun installFromLocalBytes(bytes: ByteArray, fileName: String, onResult: (Boolean, String) -> Unit) {
        ioExecutor.submit {
            if (fileName.endsWith(".xpi", ignoreCase = true)) {
                val tmp = File(appContext.cacheDir, "ext_${System.currentTimeMillis()}.xpi")
                tmp.writeBytes(bytes)
                runtime.webExtensionController.install("file://${tmp.absolutePath}").accept(
                    { ext ->
                        ext?.let { attachActionDelegate(it) }
                        mainHandler.post { onResult(true, "已安装 XPI：${ext?.metaData?.name ?: fileName}") }
                    },
                    {
                        installConvertedArchiveBytes(bytes, fileName.substringBeforeLast('.'), onResult)
                    },
                )
            } else {
                installConvertedArchiveBytes(bytes, fileName.substringBeforeLast('.'), onResult)
            }
        }
    }

    private fun installConvertedArchiveBytes(
        bytes: ByteArray,
        hintId: String?,
        onResult: (Boolean, String) -> Unit,
    ) {
        runCatching {
            val extRoot = File(appContext.filesDir, "extensions").apply { mkdirs() }
            val info = CoreBridge.convertExtensionArchive(bytes, extRoot.absolutePath, hintId)
            val uri = "file://${info.unpackedDir.trimEnd('/')}/"
            runtime.webExtensionController.ensureBuiltIn(uri, info.extensionId).accept(
                { ext ->
                    ext?.let { attachActionDelegate(it) }
                    mainHandler.post { onResult(true, "已转换并安装：${info.name}") }
                },
                { err ->
                    mainHandler.post { onResult(false, "加载扩展失败：${err?.message ?: "未知错误"}") }
                },
            )
        }.onFailure { err ->
            mainHandler.post { onResult(false, "CRX/ZIP 解析失败：${err.message ?: "格式不支持"}") }
        }
    }

    override fun setExtensionEnabled(extensionId: String, enabled: Boolean, onDone: () -> Unit) {
        runtime.webExtensionController.list().accept(
            { list ->
                val target = list?.firstOrNull { it.id == extensionId }
                if (target == null) {
                    mainHandler.post(onDone)
                    return@accept
                }
                val op = if (enabled) {
                    runtime.webExtensionController.enable(target, WebExtensionController.EnableSource.USER)
                } else {
                    runtime.webExtensionController.disable(target, WebExtensionController.EnableSource.USER)
                }
                op.accept({ mainHandler.post(onDone) }, { mainHandler.post(onDone) })
            },
            { mainHandler.post(onDone) },
        )
    }

    override fun uninstallExtension(extensionId: String, onDone: () -> Unit) {
        runtime.webExtensionController.list().accept(
            { list ->
                val target = list?.firstOrNull { it.id == extensionId }
                if (target == null) {
                    mainHandler.post(onDone)
                    return@accept
                }
                runtime.webExtensionController.uninstall(target).accept(
                    {
                        extensionActions.remove(extensionId)
                        mainHandler.post(onDone)
                    },
                    { mainHandler.post(onDone) },
                )
            },
            { mainHandler.post(onDone) },
        )
    }

    override fun triggerExtensionPopup(extensionId: String) {
        val action = extensionActions[extensionId]
        if (action != null) {
            mainHandler.post { action.click() }
            return
        }
        runtime.webExtensionController.list().accept(
            { list ->
                val target = list?.firstOrNull { it.id == extensionId } ?: return@accept
                val optionsUrl = target.metaData?.optionsPageUrl
                if (!optionsUrl.isNullOrBlank()) {
                    mainHandler.post {
                        activeTabId?.let { tabs[it]?.session?.loadUri(optionsUrl) }
                    }
                }
            },
            { _ -> },
        )
    }

    override fun createPopupView(context: Context): View? {
        val session = popupSession ?: return null
        return GeckoView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setSession(session)
        }
    }

    override fun dismissPopup() {
        popupSession?.close()
        popupSession = null
        mainHandler.post { onPopupStateChanged(false, "") }
    }

    private inner class SnifferMessageDelegate : WebExtension.MessageDelegate {
        override fun onConnect(port: WebExtension.Port) {
            val holder = port.sender.session?.let { s ->
                tabs.values.firstOrNull { it.session === s }
            }
            val list = holder?.controlPorts ?: fallbackControlPorts
            list.add(port)
            Log.d(TAG, "Control port connected tabMatched=${holder != null}")
            port.setDelegate(object : WebExtension.PortDelegate {
                override fun onDisconnect(p: WebExtension.Port) {
                    holder?.controlPorts?.remove(p)
                    fallbackControlPorts.remove(p)
                }
            })
        }

        override fun onMessage(
            nativeApp: String,
            message: Any,
            sender: WebExtension.MessageSender,
        ): GeckoResult<Any>? {
            val obj = message as? JSONObject ?: return null
            val type = obj.optString("type")
            if (type != "videoState") {
                Log.d(TAG, "Sniffer native message type=$type")
            }
            when (type) {
                "media" -> obj.optJSONObject("data")?.let { handleSniffedMedia(it) }
                "subtitles" -> obj.optJSONArray("data")?.let { handleSubtitles(it) }
                "videoState" -> obj.optJSONObject("data")?.let { handleVideoState(it) }
                "videoRect" -> obj.optJSONObject("data")?.let { handleVideoRect(it) }
                "adBlocked" -> obj.optJSONObject("data")?.optString("url")?.let { url ->
                    if (url.isNotBlank()) mainHandler.post { callbacks.onAdBlocked(url) }
                }
                "popupBlocked" -> obj.optJSONObject("data")?.optString("url")?.let { url ->
                    if (url.isNotBlank()) mainHandler.post { callbacks.onPopupBlocked(url) }
                }
                "externalRedirect" -> obj.optJSONObject("data")?.let { data ->
                    val targetUrl = data.optString("targetUrl")
                    val sourceHost = data.optString("sourceHost").ifBlank {
                        activeTabId?.let { AdBlockFilter.extractHost(tabs[it]?.currentUrl) }.orEmpty()
                    }
                    if (targetUrl.isNotBlank() && AdBlockFilter.shouldPromptExternalRedirect(targetUrl, "https://$sourceHost/", privacyConfig)) {
                        val isKnownAd = AdBlockFilter.isLikelyPopunderOrAd(targetUrl, sourceHost, privacyConfig.customAdRules)
                        if (isKnownAd) {
                            mainHandler.post { callbacks.onAdBlocked(targetUrl) }
                        } else {
                            mainHandler.post { callbacks.onPopupBlocked(targetUrl) }
                        }
                    }
                }
                "extReady" -> {
                    val blocking = obj.optJSONObject("data")?.optBoolean("blocking", false) ?: false
                    Log.i(TAG, "Sniffer extension ready webRequestBlocking=$blocking")
                }
                "extError" -> {
                    val msg = obj.optJSONObject("data")?.optString("message").orEmpty()
                    Log.e(TAG, "Sniffer extension error: $msg")
                }
                "getAdBlockConfig" -> {
                    val cfg = privacyConfig
                    val payload = JSONObject().apply {
                        put("adBlockEnabled", cfg.adBlockEnabled)
                        put("popupBlockerEnabled", cfg.popupBlockerEnabled)
                        put("adExemptHosts", JSONArray(cfg.adExemptHosts))
                        put("popupExemptHosts", JSONArray(cfg.popupExemptHosts))
                        put("customAdRules", JSONArray(cfg.customAdRules))
                        put("bundleVersion", runCatching { CoreBridge.getAdblockBundleVersion() }.getOrDefault(1L))
                    }
                    return GeckoResult.fromValue(payload.toString())
                }
                "getAdBlockBundle" -> {
                    val res = GeckoResult<Any>()
                    ioExecutor.submit {
                        res.complete(runCatching { CoreBridge.exportAdblockBundleJson() }.getOrDefault("{}"))
                    }
                    return res
                }
                "getCosmeticSelectors" -> {
                    val host = obj.optJSONObject("data")?.optString("host").orEmpty()
                    val res = GeckoResult<Any>()
                    ioExecutor.submit {
                        val selectors = runCatching { CoreBridge.getCosmeticSelectorsForHost(host) }.getOrDefault(emptyList())
                        res.complete(JSONArray(selectors).toString())
                    }
                    return res
                }
                "getPrivacyConfig" -> {
                    val cfg = privacyConfig
                    val payload = JSONObject().apply {
                        put("canvasProtection", cfg.canvasProtection)
                        put("webglProtection", cfg.webglProtection)
                        put("audioProtection", cfg.audioProtection)
                        put("fontHardwareProtection", cfg.fontHardwareProtection)
                        put("webrtcGuard", cfg.webrtcGuard)
                        put("exemptHosts", JSONArray(cfg.exemptHosts))
                    }
                    return GeckoResult.fromValue(payload.toString())
                }
            }
            return null
        }
    }

    private fun handleSniffedMedia(d: JSONObject) {
        val rawUrl = d.optString("url")
        if (rawUrl.isBlank()) return
        val now = System.currentTimeMillis()
        if (seenStreams.putIfAbsent(rawUrl, now) != null) return

        val kindStr = d.optString("kind")
        val kind = when (kindStr.lowercase()) {
            "hls" -> MediaKind.HLS
            "dash" -> MediaKind.DASH
            "mp4" -> MediaKind.MP4
            "webm" -> MediaKind.WEBM
            else -> MediaKind.OTHER
        }
        val pageUrl = d.optString("pageUrl")
        val isTopFrame = d.optBoolean("isTopFrame", false)
        val fallbackTitle = activeTabId?.let { tabs[it]?.currentTitle }?.trim().orEmpty()
        val title = if (!isTopFrame && fallbackTitle.isNotBlank()) {
            fallbackTitle
        } else {
            d.optString("pageTitle").ifBlank { fallbackTitle }.ifBlank { "网页视频" }
        }
        val poster = d.optString("poster")
        val durationSec = d.optDouble("durationSec", 0.0)
        val videoWidth = d.optInt("videoWidth", 0)
        val videoHeight = d.optInt("videoHeight", 0)
        val referer = d.optString("referer", pageUrl)
        val userAgent = d.optString("userAgent")
        val cookie = d.optString("cookie")

        ioExecutor.submit {
            val variants = mutableListOf<QualityOption>()
            val subtitles = mutableListOf<SubtitleOption>()
            var resolvedDuration = durationSec

            if (kind == MediaKind.HLS) {
                runCatching {
                    val body = fetchTextWithRedirects(rawUrl, referer, userAgent, cookie)
                    val parsed = CoreBridge.parsePlaylist(rawUrl, body)
                    if (parsed.totalDurationSecs > 0.0) resolvedDuration = parsed.totalDurationSecs
                    if (parsed.isMaster) {
                        parsed.variants.sortedByDescending { it.height }.forEachIndexed { idx, v ->
                            val est = if (resolvedDuration > 0 && v.bandwidthBps > 0) {
                                ((v.bandwidthBps * resolvedDuration) / 8.0).toLong()
                            } else 0L
                            variants.add(
                                QualityOption(
                                    id = "v_$idx",
                                    label = if (v.height > 0) "${v.height}p" else "清晰度 ${idx + 1}",
                                    url = v.url,
                                    width = v.width,
                                    height = v.height,
                                    bandwidthBps = v.bandwidthBps,
                                    codecs = v.codecs,
                                    estimatedBytes = est,
                                )
                            )
                        }
                    }
                    parsed.subtitles.forEach { s ->
                        subtitles.add(SubtitleOption(s.url, s.name, s.language, s.isDefault))
                    }
                }.onFailure { err ->
                    Log.w(TAG, "HLS probe failed for $rawUrl: ${err.message}")
                }
            } else if (kind == MediaKind.DASH) {
                runCatching {
                    val body = fetchTextWithRedirects(rawUrl, referer, userAgent, cookie)
                    val dash = CoreBridge.parseDash(rawUrl, body)
                    if (dash.durationSecs > 0.0) resolvedDuration = dash.durationSecs
                    val bestAudio = dash.audioTracks.firstOrNull()?.url
                    dash.videoTracks.forEachIndexed { idx, v ->
                        val est = if (resolvedDuration > 0 && v.bandwidthBps > 0) {
                            ((v.bandwidthBps * resolvedDuration) / 8.0).toLong()
                        } else 0L
                        variants.add(
                            QualityOption(
                                id = "dash_$idx",
                                label = if (v.height > 0) "${v.height}p DASH" else "DASH ${idx + 1}",
                                url = v.url,
                                audioUrl = bestAudio,
                                width = v.width,
                                height = v.height,
                                bandwidthBps = v.bandwidthBps,
                                codecs = v.codecs,
                                estimatedBytes = est,
                            )
                        )
                    }
                }.onFailure { err ->
                    Log.w(TAG, "DASH probe failed for $rawUrl: ${err.message}")
                }
            }

            if (variants.isEmpty()) {
                variants.add(
                    QualityOption(
                        id = "default",
                        label = formatResolutionLabel(videoWidth, videoHeight),
                        url = rawUrl,
                        width = videoWidth,
                        height = videoHeight,
                    )
                )
            }

            Log.i(TAG, "Media detected kind=$kind variants=${variants.size} url=$rawUrl")
            callbacks.onMediaDetected(
                DetectedMedia(
                    id = UUID.randomUUID().toString(),
                    url = rawUrl,
                    kind = kind,
                    pageUrl = pageUrl,
                    title = title,
                    posterUrl = poster,
                    durationSec = resolvedDuration,
                    referer = referer,
                    userAgent = userAgent,
                    cookie = cookie,
                    variants = variants,
                    subtitles = subtitles,
                )
            )
        }
    }

    private fun fetchTextWithRedirects(
        startUrl: String,
        referer: String,
        userAgent: String,
        cookie: String,
    ): String {
        var currentUrl = startUrl
        repeat(5) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
                instanceFollowRedirects = false
                if (referer.isNotBlank()) setRequestProperty("Referer", referer)
                if (userAgent.isNotBlank()) setRequestProperty("User-Agent", userAgent)
                if (cookie.isNotBlank()) setRequestProperty("Cookie", cookie)
            }
            try {
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location") ?: error("Redirect missing Location")
                    currentUrl = URL(URL(currentUrl), loc).toString()
                } else if (code in 200..299) {
                    return conn.inputStream.bufferedReader().use { it.readText() }
                } else {
                    error("HTTP $code")
                }
            } finally {
                conn.disconnect()
            }
        }
        error("Too many redirects for $startUrl")
    }

    private fun handleSubtitles(arr: JSONArray) {
        val list = buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val url = obj.optString("url")
                if (url.isNotBlank()) {
                    add(
                        SubtitleOption(
                            url = url,
                            label = obj.optString("label", "Subtitles"),
                            lang = obj.optString("lang"),
                            isDefault = obj.optBoolean("isDefault", false),
                        )
                    )
                }
            }
        }
        if (list.isNotEmpty()) callbacks.onSubtitlesDetected(list)
    }

    private fun handleVideoRect(obj: JSONObject) {
        val top = obj.optInt("rectTop", 0)
        val bottom = obj.optInt("rectBottom", 0)
        val left = obj.optInt("rectLeft", 0)
        val right = obj.optInt("rectRight", 0)
        if (bottom == 0) return
        lastTopRect = intArrayOf(top, bottom, left, right)
        val updated = lastVideoState.copy(
            hasVideo = if (bottom > 0) true else lastVideoState.hasVideo,
            rectTop = top,
            rectBottom = bottom,
            rectLeft = left,
            rectRight = right,
        )
        lastVideoState = updated
        callbacks.onActiveVideoStateChanged(updated)
    }

    private fun handleVideoState(obj: JSONObject) {
        val hasVideo = obj.optBoolean("hasVideo", false)
        val isTopFrame = obj.optBoolean("isTopFrame", false)
        val now = System.currentTimeMillis()
        if (hasVideo) {
            lastPositiveVideoAtMs = now
        } else if ((now - lastPositiveVideoAtMs) < 5000L) {
            return
        }
        val rawTop = obj.optInt("rectTop", 0)
        val rawBottom = obj.optInt("rectBottom", 0)
        val rawLeft = obj.optInt("rectLeft", 0)
        val rawRight = obj.optInt("rectRight", 0)
        val useTopRect = isTopFrame && rawBottom > 0
        if (useTopRect) {
            lastTopRect = intArrayOf(rawTop, rawBottom, rawLeft, rawRight)
        }
        val next = ActivePageVideoState(
            hasVideo = hasVideo,
            playing = obj.optBoolean("playing", false),
            currentSrc = obj.optString("currentSrc"),
            poster = obj.optString("poster"),
            title = obj.optString("title"),
            durationSec = obj.optDouble("durationSec", 0.0),
            currentTimeSec = obj.optDouble("currentTimeSec", 0.0),
            bufferedSec = obj.optDouble("bufferedSec", 0.0),
            playbackRate = obj.optDouble("playbackRate", 1.0).toFloat(),
            isBuffering = obj.optBoolean("isBuffering", false),
            videoWidth = obj.optInt("videoWidth", 0),
            videoHeight = obj.optInt("videoHeight", 0),
            rectTop = if (useTopRect) rawTop else lastTopRect[0],
            rectBottom = if (useTopRect) rawBottom else lastTopRect[1],
            rectLeft = if (useTopRect) rawLeft else lastTopRect[2],
            rectRight = if (useTopRect) rawRight else lastTopRect[3],
        )
        lastVideoState = next
        callbacks.onActiveVideoStateChanged(next)
    }

    private fun formatResolutionLabel(width: Int, height: Int): String = when {
        height >= 2160 || width >= 3840 -> "4K"
        height >= 1440 || width >= 2560 -> "2K"
        height >= 1080 || width >= 1920 -> "1080p"
        height >= 720 || width >= 1280 -> "720p"
        height >= 480 -> "480p"
        height > 0 -> "${height}p"
        else -> "高清"
    }

    companion object {
        private const val TAG = "ZBrowserGecko"
        private const val SNIFFER_EXT_URI = "resource://android/assets/zbrowser-sniffer-ext/"
        private const val SNIFFER_EXT_ID = "sniffer@zbrowser.internal"
        private const val SNIFFER_NATIVE_APP = "zbrowserSniffer"
    }
}
