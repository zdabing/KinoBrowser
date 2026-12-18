package com.zweb.browser.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.util.LruCache
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.HttpAuthHandler
import android.webkit.JavascriptInterface
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.webkit.Profile
import androidx.webkit.ProfileStore
import androidx.webkit.ScriptHandler
import androidx.webkit.ServiceWorkerClientCompat
import androidx.webkit.ServiceWorkerControllerCompat
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.zweb.browser.bridge.CoreBridge
import com.zweb.browser.model.ActivePageVideoState
import com.zweb.browser.model.DetectedMedia
import com.zweb.browser.model.ExternalSchemePrompt
import com.zweb.browser.model.FileChooserPrompt
import com.zweb.browser.model.GenericDownloadPrompt
import com.zweb.browser.model.HttpAuthPrompt
import com.zweb.browser.model.JsDialogKind
import com.zweb.browser.model.JsDialogPrompt
import com.zweb.browser.model.PageTranslateMode
import com.zweb.browser.model.PageTranslateState
import com.zweb.browser.model.PrivacyShieldConfig
import com.zweb.browser.model.SubtitleOption
import com.zweb.browser.model.TranslateTargetLang
import com.zweb.browser.model.WebContextMenuTarget
import com.zweb.browser.model.WebPageError
import com.zweb.browser.model.WebPermissionPrompt
import com.zweb.browser.proxy.MseStreamRecorder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.net.URI
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

interface SnifferCallbacks {
    fun onPageStateChanged(tabId: String, url: String, title: String, progress: Int, isLoading: Boolean, canBack: Boolean, canForward: Boolean)
    fun onMediaDetected(tabId: String, media: DetectedMedia)
    fun onSubtitlesDetected(tabId: String, subtitles: List<SubtitleOption>)
    fun onActiveVideoStateChanged(tabId: String, state: ActivePageVideoState)
    fun onTokenUpdated(tabId: String, pageUrl: String, freshStreamUrl: String, expiresAtMs: Long)
    fun onWebFullScreenChanged(tabId: String, isFullscreen: Boolean) {}
    fun onRendererCrashed(tabId: String) {}
    fun onAdBlocked(tabId: String, url: String) {}
    fun onPopupBlocked(tabId: String, blockedUrl: String) {}
    fun onPageNavigationStarted(tabId: String, url: String) {}
    fun onExternalRedirectRequested(tabId: String, sourceHost: String, targetUrl: String, isKnownAd: Boolean) {}
    fun onTrackerCleaned(tabId: String, originalUrl: String) {}
    fun onTokenSessionCaptured(tabId: String, sessionJson: String) {}
    fun onSignedTokenRefreshed(tabId: String, token: String, expires: String, tokenPath: String, vid: String) {}
    fun onOpenNewTabRequested(url: String, isIncognito: Boolean) {}
    fun onContextMenuRequested(tabId: String, target: WebContextMenuTarget) {}
    fun onFileChooserRequested(tabId: String, prompt: FileChooserPrompt) {}
    fun onGenericDownloadRequested(tabId: String, prompt: GenericDownloadPrompt) {}
    fun onExternalAppSchemeRequested(tabId: String, prompt: ExternalSchemePrompt) {}
    fun onHttpAuthRequested(tabId: String, prompt: HttpAuthPrompt) {}
    fun onWebPermissionRequested(tabId: String, prompt: WebPermissionPrompt) {}
    fun onJsDialogRequested(tabId: String, prompt: JsDialogPrompt) {}
    fun onFindInPageUpdated(tabId: String, activeMatchOrdinal: Int, numberOfMatches: Int, isDoneCounting: Boolean) {}
    fun onPageError(tabId: String, error: WebPageError?) {}
    fun onPageCommitted(tabId: String, url: String) {}
    fun onPageTranslateStatusChanged(tabId: String, state: PageTranslateState) {}
}

class ZWebViewController(
    private val context: Context,
    private val callbacks: SnifferCallbacks,
) {
    private class TabContext(
        val tabId: String,
        val webView: WebView,
        val isIncognito: Boolean,
        val bridgeNonce: String = UUID.randomUUID().toString().replace("-", ""),
    ) {
        val seenStreams: MutableSet<String> = ConcurrentHashMap.newKeySet()
        val videoStateMerger = VideoStateMerger()
        @Volatile var currentPageHost: String = ""
        @Volatile var currentPageUrl: String = ""
        @Volatile var currentPageTitle: String = ""
        @Volatile var lastCosmeticSyncKey: String = ""
        @Volatile var currentNavFailed: Boolean = false
        @Volatile var privacyScriptHandler: ScriptHandler? = null
        @Volatile var combinedScriptHandler: ScriptHandler? = null
        @Volatile var activeCustomView: View? = null
        @Volatile var activeCustomViewCallback: WebChromeClient.CustomViewCallback? = null
        @Volatile var isDesktopMode: Boolean = false
        @Volatile var jsDialogsSuppressed: Boolean = false
        val jsDialogCount = AtomicInteger(0)
        /** Blocked subresource URLs waiting to be collapsed in the page (see ad_cosmetic_collapse.js). */
        val pendingBlockedCollapse: MutableSet<String> = ConcurrentHashMap.newKeySet()
        val blockedCollapseScheduled = AtomicBoolean(false)
        @Volatile var translateNavGeneration: Int = 0
        @Volatile var translateActive: Boolean = false
        val originScriptletHandlers: LinkedHashMap<String, ScriptHandler> = LinkedHashMap(8, 0.75f, true)
        @Volatile var scriptletBundleVersion: Long = -1L
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val probeExecutor = ThreadPoolExecutor(
        3,
        3,
        0L,
        TimeUnit.MILLISECONDS,
        ArrayBlockingQueue(64),
        ThreadPoolExecutor.DiscardOldestPolicy(),
    )
    private val translateExecutor = ThreadPoolExecutor(
        1,
        2,
        30L,
        TimeUnit.SECONDS,
        ArrayBlockingQueue(32),
        ThreadPoolExecutor.DiscardOldestPolicy(),
    )

    private fun submitProbe(block: () -> Unit) {
        if (!probeExecutor.isShutdown) {
            runCatching { probeExecutor.execute(block) }
        }
    }

    private fun submitTranslate(block: () -> Unit) {
        if (!translateExecutor.isShutdown) {
            runCatching { translateExecutor.execute(block) }
        }
    }
    private val tabContexts = ConcurrentHashMap<String, TabContext>()
    private val oneShotAllowedUrls = ConcurrentHashMap.newKeySet<String>()
    private val swInstalled = AtomicBoolean(false)
    private val activeTempWindows = AtomicInteger(0)

    @Volatile private var pendingFileChooserCallback: ValueCallback<Array<Uri>>? = null
    @Volatile private var pendingHttpAuthHandler: HttpAuthHandler? = null
    @Volatile private var pendingWebPermissionRequest: PermissionRequest? = null
    @Volatile private var pendingGeoOrigin: String? = null
    @Volatile private var pendingGeoCallback: GeolocationPermissions.Callback? = null
    @Volatile private var pendingJsResult: JsResult? = null
    @Volatile private var pendingJsPromptResult: JsPromptResult? = null
    @Volatile private var pendingJsDialogTabId: String? = null

    private fun cancelPendingJsDialog(tabIdFilter: String? = null) {
        if (tabIdFilter != null && pendingJsDialogTabId != tabIdFilter) return
        val r = pendingJsResult
        val pr = pendingJsPromptResult
        pendingJsResult = null
        pendingJsPromptResult = null
        pendingJsDialogTabId = null
        runCatching { r?.cancel() }
        runCatching { pr?.cancel() }
    }

    fun cancelPendingUiCallbacks() {
        runCatching { pendingFileChooserCallback?.onReceiveValue(null) }
        pendingFileChooserCallback = null
        runCatching { pendingHttpAuthHandler?.cancel() }
        pendingHttpAuthHandler = null
        runCatching { pendingWebPermissionRequest?.deny() }
        pendingWebPermissionRequest = null
        runCatching { pendingGeoOrigin?.let { o -> pendingGeoCallback?.invoke(o, false, false) } }
        pendingGeoOrigin = null
        pendingGeoCallback = null
        cancelPendingJsDialog()
    }

    fun respondJsDialog(confirm: Boolean, promptValue: String?, suppressFuture: Boolean) {
        val targetTabId = pendingJsDialogTabId
        val pr = pendingJsPromptResult
        val r = pendingJsResult
        pendingJsPromptResult = null
        pendingJsResult = null
        pendingJsDialogTabId = null
        if (suppressFuture && targetTabId != null) {
            tabContexts[targetTabId]?.jsDialogsSuppressed = true
        }
        if (pr != null) {
            runCatching { if (confirm) pr.confirm(promptValue.orEmpty()) else pr.cancel() }
            return
        }
        if (r != null) {
            runCatching { if (confirm) r.confirm() else r.cancel() }
        }
    }

    fun deliverFileChooserResult(uris: Array<Uri>?) {
        val cb = pendingFileChooserCallback ?: return
        pendingFileChooserCallback = null
        runCatching { cb.onReceiveValue(uris) }
    }

    fun respondHttpAuth(proceed: Boolean, user: String, pass: String) {
        val h = pendingHttpAuthHandler ?: return
        pendingHttpAuthHandler = null
        if (proceed) h.proceed(user, pass) else h.cancel()
    }

    fun respondWebPermission(grant: Boolean) {
        pendingWebPermissionRequest?.let { req ->
            pendingWebPermissionRequest = null
            runCatching {
                if (grant) req.grant(req.resources) else req.deny()
            }
            return
        }
        val origin = pendingGeoOrigin
        val geoCb = pendingGeoCallback
        pendingGeoOrigin = null
        pendingGeoCallback = null
        if (origin != null && geoCb != null) {
            runCatching { geoCb.invoke(origin, grant, false) }
        }
    }

    fun clearSiteData(host: String, origin: String, onDone: () -> Unit) {
        val cleanHost = host.trim().lowercase()
        mainHandler.post {
            if (origin.isNotBlank()) {
                runCatching { WebStorage.getInstance().deleteOrigin(origin) }
                runCatching {
                    val cm = CookieManager.getInstance()
                    val cookieStr = cm.getCookie(origin).orEmpty()
                    val domains = buildList {
                        if (cleanHost.isNotBlank()) {
                            add(cleanHost)
                            add(".$cleanHost")
                        }
                    }
                    cookieStr.split(';').forEach { part ->
                        val name = part.substringBefore('=').trim()
                        if (name.isNotEmpty()) {
                            cm.setCookie(origin, "$name=; Max-Age=0; Path=/")
                            domains.forEach { d ->
                                cm.setCookie(origin, "$name=; Max-Age=0; Path=/; Domain=$d")
                            }
                        }
                    }
                    cm.flush()
                }
            }
            onDone()
        }
    }

    @Volatile
    private var activeTabId: String? = null

    @Volatile
    private var desktopModeHosts: Set<String> = emptySet()
    @Volatile
    private var webDarkModeEnabled: Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    @Volatile
    private var webTextZoomPercent: Int = 100
    @Volatile
    private var adBlockEnabled = true
    @Volatile
    private var privacyConfig: PrivacyShieldConfig = PrivacyShieldConfig()
    @Volatile
    private var privacyConfigJson: String = buildPrivacyConfigJson(privacyConfig)
    @Volatile
    private var defaultUserAgent: String = ""
    @Volatile
    private var activeUserAgent: String = ""

    private val scriptAssets: List<String> by lazy {
        listOf(
            "scripts/privacy_shield.js",
            "scripts/ad_cosmetic_collapse.js",
            "scripts/anti_adblock_defuser.js",
            "scripts/page_sniffer_core.js",
            "scripts/token_session_sniffer.js",
            "scripts/media_sniffer.js",
            "scripts/token_lease_adapter.js",
            "scripts/site_token_adapters.js",
            "scripts/video_overlay_bridge.js",
            "scripts/page_translator.js",
        ).mapNotNull { path ->
            runCatching { context.assets.open(path).bufferedReader().use { it.readText() } }.getOrNull()
        }
    }

    private val combinedDocumentStartScript: String by lazy {
        scriptAssets.joinToString(";\n")
    }

    fun preloadScriptAssets() {
        combinedDocumentStartScript
    }

    private val cosmeticJsCache = LruCache<String, String>(64)
    private val scriptletCache = LruCache<String, String>(96)

    private fun clearTabScriptletHandlers(tab: TabContext) {
        tab.originScriptletHandlers.values.forEach { handler ->
            runCatching { handler.remove() }
        }
        tab.originScriptletHandlers.clear()
    }

    private fun ensureOriginScriptletInstalled(tab: TabContext, url: String) {
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post {
                if (tabContexts.containsKey(tab.tabId)) {
                    ensureOriginScriptletInstalled(tab, url)
                }
            }
            return
        }
        if (!tabContexts.containsKey(tab.tabId)) return
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        val origin = extractDocumentStartOrigin(url)
        val host = AdBlockFilter.extractHost(url)
        if (origin.isEmpty() || host.isBlank()) return

        val shieldActive = adBlockEnabled && !AdBlockFilter.isHostInExemptList(host, privacyConfig.adExemptHosts)
        if (!shieldActive) {
            tab.originScriptletHandlers.remove(origin)?.let { h ->
                runCatching { h.remove() }
            }
            return
        }

        val bundleVer = runCatching { CoreBridge.getAdblockBundleVersion() }.getOrDefault(0L)
        if (tab.scriptletBundleVersion != bundleVer) {
            clearTabScriptletHandlers(tab)
            tab.scriptletBundleVersion = bundleVer
        }
        if (tab.originScriptletHandlers.containsKey(origin)) {
            // Touch access-ordered LRU entry.
            tab.originScriptletHandlers[origin]
            return
        }

        val cacheKey = "$origin|$bundleVer"
        val wrappedScript = scriptletCache.get(cacheKey) ?: run {
            val raw = runCatching { CoreBridge.getInjectedScriptForUrl(url) }.getOrDefault("").trim()
            val wrapped = if (raw.isEmpty()) {
                ""
            } else {
                "(function(){if(window.__zbSpRan)return;window.__zbSpRan=1;try{\n$raw\n}catch(_){}})();"
            }
            scriptletCache.put(cacheKey, wrapped)
            wrapped
        }
        if (wrappedScript.isEmpty()) return

        while (tab.originScriptletHandlers.size >= MAX_ORIGIN_SCRIPTLET_HANDLERS) {
            val eldest = tab.originScriptletHandlers.entries.iterator().next()
            runCatching { eldest.value.remove() }
            tab.originScriptletHandlers.remove(eldest.key)
        }
        val handler = runCatching {
            WebViewCompat.addDocumentStartJavaScript(
                tab.webView,
                wrappedScript,
                setOf(origin),
            )
        }.getOrNull()
        if (handler != null) {
            tab.originScriptletHandlers[origin] = handler
        }
    }

    private fun buildPrivacyConfigJson(config: PrivacyShieldConfig): String = JSONObject().apply {
        put("canvasProtection", config.canvasProtection)
        put("webglProtection", config.webglProtection)
        put("audioProtection", config.audioProtection)
        put("fontHardwareProtection", config.fontHardwareProtection)
        put("webrtcGuard", config.webrtcGuard)
        put("adBlockEnabled", config.adBlockEnabled)
        put("popupBlockerEnabled", config.popupBlockerEnabled)
        put("exemptHosts", JSONArray(config.exemptHosts))
        put("adExemptHosts", JSONArray(config.adExemptHosts))
        put("popupExemptHosts", JSONArray(config.popupExemptHosts))
    }.toString()

    private fun buildPrivacyBootstrapJs(configJson: String, bridgeNonce: String): String {
        val qNonce = JSONObject.quote(bridgeNonce)
        return "window.__zbrowserPrivacyConfig = $configJson;" +
            "window.__zbrowserPrivacyToken = $qNonce;" +
            "window.__zbrowserAdShieldToken = $qNonce;" +
            "window.__zbrowserDefuserToken = $qNonce;" +
            "window.__zbrowserTranslateToken = $qNonce;" +
            "window.__zbVideoCmdToken = $qNonce;" +
            "window.__zbMseToken = $qNonce;"
    }

    fun getTabBridgeNonce(tabId: String): String = tabContexts[tabId]?.bridgeNonce.orEmpty()

    fun setActiveTab(tabId: String) {
        activeTabId = tabId
    }

    fun notifyUrlLoading(tabId: String, url: String) {
        if (!url.startsWith("http", ignoreCase = true)) return
        val tab = tabContexts[tabId] ?: return
        tab.currentNavFailed = false
        tab.translateNavGeneration++
        tab.translateActive = false
        tab.currentPageUrl = url
        tab.currentPageHost = AdBlockFilter.extractHost(url)
        ensureOriginScriptletInstalled(tab, url)
        syncTabDesktopMode(tab, url)
    }

    fun desktopSiteKey(urlOrHost: String): String {
        val host = AdBlockFilter.extractHost(urlOrHost).ifBlank { urlOrHost.trim().lowercase() }
        if (host.isBlank()) return ""
        return AdBlockFilter.extractRegistrableDomain(host).ifBlank { host }
    }

    fun isDesktopHost(urlOrHost: String): Boolean {
        val key = desktopSiteKey(urlOrHost)
        return key.isNotEmpty() && key in desktopModeHosts
    }

    fun setDesktopModeHosts(hosts: Set<String>) {
        desktopModeHosts = hosts.mapNotNull { desktopSiteKey(it).takeIf(String::isNotEmpty) }.toSet()
        mainHandler.post {
            tabContexts.values.forEach { tab ->
                val wantDesktop = isDesktopHost(tab.currentPageUrl)
                if (tab.isDesktopMode != wantDesktop) {
                    tab.isDesktopMode = wantDesktop
                    applyDesktopSettings(tab.webView, wantDesktop)
                }
            }
        }
    }

    private fun syncTabDesktopMode(tab: TabContext, url: String) {
        val wantDesktop = isDesktopHost(url)
        if (tab.isDesktopMode == wantDesktop) return
        tab.isDesktopMode = wantDesktop
        val apply = Runnable {
            if (tabContexts.containsKey(tab.tabId)) {
                applyDesktopSettings(tab.webView, wantDesktop)
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            apply.run()
        } else {
            mainHandler.post(apply)
        }
    }

    fun setWebDarkMode(enabled: Boolean) {
        webDarkModeEnabled = enabled
        mainHandler.post {
            tabContexts.values.forEach { tab ->
                applyWebDarkSettings(tab.webView, enabled)
            }
        }
    }

    fun setWebTextZoom(percent: Int) {
        val clamped = percent.coerceIn(85, 150)
        webTextZoomPercent = clamped
        mainHandler.post {
            tabContexts.values.forEach { tab ->
                runCatching { tab.webView.settings.textZoom = clamped }
            }
        }
    }

    private fun defaultWebViewBackgroundColor(): Int =
        if (webDarkModeEnabled) 0xFF0E1116.toInt() else 0xFFF8F9FB.toInt()

    private fun applyWebDarkSettings(webView: WebView, enabled: Boolean) {
        if (tabContexts.values.none { it.webView === webView && it.activeCustomView != null }) {
            webView.setBackgroundColor(if (enabled) 0xFF0E1116.toInt() else 0xFFF8F9FB.toInt())
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            runCatching {
                WebSettingsCompat.setAlgorithmicDarkeningAllowed(webView.settings, enabled)
            }
        } else if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)) {
            runCatching {
                @Suppress("DEPRECATION")
                WebSettingsCompat.setForceDark(
                    webView.settings,
                    if (enabled) WebSettingsCompat.FORCE_DARK_ON else WebSettingsCompat.FORCE_DARK_OFF,
                )
            }
        }
    }

    private fun cleanupTabCustomView(tab: TabContext, notifyHost: Boolean = true) {
        val viewToRemove = tab.activeCustomView
        val callback = tab.activeCustomViewCallback
        tab.activeCustomView = null
        tab.activeCustomViewCallback = null
        if (viewToRemove != null) {
            mainHandler.post {
                val root = (tab.webView.context as? Activity)?.window?.decorView as? ViewGroup
                runCatching { root?.removeView(viewToRemove) }
                tab.webView.setBackgroundColor(defaultWebViewBackgroundColor())
            }
        }
        runCatching { callback?.onCustomViewHidden() }
        if (notifyHost && viewToRemove != null) {
            mainHandler.post { callbacks.onWebFullScreenChanged(tab.tabId, false) }
        }
    }

    fun destroyTab(tabId: String) {
        cancelPendingJsDialog(tabId)
        val removed = tabContexts.remove(tabId)
        if (removed != null) {
            cleanupTabCustomView(removed, notifyHost = (tabId == activeTabId))
            runCatching { removed.privacyScriptHandler?.remove() }
            runCatching { removed.combinedScriptHandler?.remove() }
            clearTabScriptletHandlers(removed)
            removed.privacyScriptHandler = null
            removed.combinedScriptHandler = null
            removed.webView.destroy()
            if (removed.isIncognito && tabContexts.values.none { it.isIncognito }) {
                cleanupIncognitoProfile()
            }
        }
    }

    fun destroyAll() {
        cancelPendingUiCallbacks()
        val hadIncognito = tabContexts.values.any { it.isIncognito }
        tabContexts.values.forEach { ctx ->
            cleanupTabCustomView(ctx, notifyHost = false)
            runCatching { ctx.privacyScriptHandler?.remove() }
            runCatching { ctx.combinedScriptHandler?.remove() }
            clearTabScriptletHandlers(ctx)
            ctx.privacyScriptHandler = null
            ctx.combinedScriptHandler = null
            ctx.webView.destroy()
        }
        tabContexts.clear()
        if (hadIncognito) {
            cleanupIncognitoProfile()
        }
        runCatching { probeExecutor.shutdownNow() }
        runCatching { translateExecutor.shutdownNow() }
    }

    fun exitWebFullScreen(tabId: String? = null) {
        val target = tabId?.let { tabContexts[it] } ?: activeTabId?.let { tabContexts[it] } ?: return
        cleanupTabCustomView(target, notifyHost = true)
    }

    fun allowOneShotUrl(url: String) {
        oneShotAllowedUrls.add(url)
    }

    fun setAdBlockEnabled(enabled: Boolean) {
        if (adBlockEnabled != enabled || privacyConfig.adBlockEnabled != enabled) {
            applyPrivacyConfig(privacyConfig.copy(adBlockEnabled = enabled))
        }
    }

    fun applyPrivacyConfig(config: PrivacyShieldConfig) {
        privacyConfig = config
        adBlockEnabled = config.adBlockEnabled
        val nextJson = buildPrivacyConfigJson(config)
        privacyConfigJson = nextJson

        mainHandler.post {
            val docStartSupported = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
            tabContexts.values.forEach { tab ->
                tab.lastCosmeticSyncKey = ""
                if (docStartSupported) {
                    runCatching { tab.privacyScriptHandler?.remove() }
                    runCatching { tab.combinedScriptHandler?.remove() }
                    tab.privacyScriptHandler = runCatching {
                        WebViewCompat.addDocumentStartJavaScript(
                            tab.webView,
                            buildPrivacyBootstrapJs(nextJson, tab.bridgeNonce),
                            setOf("*"),
                        )
                    }.getOrNull()
                    if (combinedDocumentStartScript.isNotBlank()) {
                        tab.combinedScriptHandler = runCatching {
                            WebViewCompat.addDocumentStartJavaScript(
                                tab.webView,
                                combinedDocumentStartScript,
                                setOf("*"),
                            )
                        }.getOrNull()
                    }
                }
                val allowStorage = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) || !tab.isIncognito
                runCatching {
                    cookieManagerFor(tab.webView, tab.isIncognito)
                        .setAcceptThirdPartyCookies(tab.webView, allowStorage && !config.blockThirdPartyCookies)
                }
                val qNonce = JSONObject.quote(tab.bridgeNonce)
                tab.webView.evaluateJavascript(
                    "if (typeof window.__zbrowserUpdatePrivacyConfig === 'function') window.__zbrowserUpdatePrivacyConfig($nextJson, $qNonce);" +
                        "if (typeof window.__zbrowserUpdateAdShieldConfig === 'function') window.__zbrowserUpdateAdShieldConfig($nextJson, $qNonce);" +
                        "if (typeof window.__zbrowserUpdateAntiAdblockConfig === 'function') window.__zbrowserUpdateAntiAdblockConfig($nextJson, $qNonce);",
                    null,
                )
                syncCosmeticAdHideCss(tab, tab.currentPageHost)
                clearTabScriptletHandlers(tab)
                if (tab.currentPageUrl.startsWith("http", ignoreCase = true)) {
                    ensureOriginScriptletInstalled(tab, tab.currentPageUrl)
                }
            }
        }
    }

    fun clearBrowsingData(clearCookies: Boolean, clearCache: Boolean, onDone: () -> Unit) {
        if (clearCookies) {
            runCatching {
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
            }
            if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                runCatching {
                    val store = ProfileStore.getInstance()
                    store.getProfile(Profile.DEFAULT_PROFILE_NAME)?.cookieManager?.apply {
                        removeAllCookies(null)
                        flush()
                    }
                    store.getProfile(INCOGNITO_PROFILE_NAME)?.let { incog ->
                        incog.cookieManager.removeAllCookies(null)
                        incog.cookieManager.flush()
                        incog.webStorage.deleteAllData()
                    }
                }
            }
        }
        if (clearCache) {
            tabContexts.values.forEach { it.webView.clearCache(true) }
        }
        onDone()
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun configureWebView(tabId: String, webView: WebView, isIncognito: Boolean) {
        if (activeTabId == null) {
            activeTabId = tabId
        }
        val multiProfileSupported = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
        if (multiProfileSupported) {
            // Must bind Profile before accessing settings, CookieManager, or loading URLs.
            runCatching {
                WebViewCompat.setProfile(
                    webView,
                    if (isIncognito) INCOGNITO_PROFILE_NAME else Profile.DEFAULT_PROFILE_NAME,
                )
            }
        }

        val tab = TabContext(tabId = tabId, webView = webView, isIncognito = isIncognito)
        tabContexts[tabId] = tab

        val allowStorage = multiProfileSupported || !isIncognito
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = allowStorage
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            textZoom = webTextZoomPercent
            defaultUserAgent = userAgentString.orEmpty()
        }
        applyWebDarkSettings(webView, webDarkModeEnabled)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.COOKIE_INTERCEPT)) {
            runCatching {
                WebSettingsCompat.setCookiesIncludedInShouldInterceptRequest(webView.settings, true)
            }
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.BACK_FORWARD_CACHE)) {
            runCatching {
                WebSettingsCompat.setBackForwardCacheEnabled(webView.settings, true)
            }
        }
        val initialDesktop = isDesktopHost(tab.currentPageUrl)
        tab.isDesktopMode = initialDesktop
        applyDesktopSettings(webView, initialDesktop)
        webView.setFindListener { activeMatchOrdinal, numberOfMatches, isDoneCounting ->
            if (tabContexts.containsKey(tab.tabId)) {
                callbacks.onFindInPageUpdated(tab.tabId, activeMatchOrdinal, numberOfMatches, isDoneCounting)
            }
        }

        val cm = cookieManagerFor(webView, isIncognito)
        runCatching {
            cm.setAcceptCookie(allowStorage)
            cm.setAcceptThirdPartyCookies(webView, allowStorage && !privacyConfig.blockThirdPartyCookies)
        }

        webView.setDownloadListener { url, userAgent, contentDisposition, mimetype, contentLength ->
            if (!tabContexts.containsKey(tab.tabId)) return@setDownloadListener
            val cleanUrl = url.orEmpty().trim()
            if (!cleanUrl.startsWith("http://", ignoreCase = true) &&
                !cleanUrl.startsWith("https://", ignoreCase = true)
            ) {
                return@setDownloadListener
            }
            val guessed = runCatching {
                URLUtil.guessFileName(cleanUrl, contentDisposition, mimetype)
            }.getOrDefault("download")
            val lowerMime = mimetype.orEmpty().trim().lowercase()
            val isApk = lowerMime == "application/vnd.android.package-archive" ||
                guessed.lowercase().endsWith(".apk") ||
                cleanUrl.substringBefore('?').lowercase().endsWith(".apk")
            val sameSiteCookie = if (AdBlockFilter.isSameRegistrableSite(
                    AdBlockFilter.extractHost(cleanUrl),
                    tab.currentPageHost,
                )
            ) {
                runCatching { cm.getCookie(cleanUrl) }.getOrNull().orEmpty()
            } else {
                ""
            }
            callbacks.onGenericDownloadRequested(
                tab.tabId,
                GenericDownloadPrompt(
                    tabId = tab.tabId,
                    url = cleanUrl,
                    userAgent = userAgent.orEmpty(),
                    contentDisposition = contentDisposition.orEmpty(),
                    mimeType = mimetype.orEmpty(),
                    contentLength = contentLength,
                    pageUrl = tab.currentPageUrl,
                    cookie = sameSiteCookie,
                    suggestedFileName = guessed,
                    isApk = isApk,
                ),
            )
        }

        webView.setOnLongClickListener {
            val hit = webView.hitTestResult
            when (hit.type) {
                WebView.HitTestResult.SRC_ANCHOR_TYPE -> {
                    val link = hit.extra?.trim().orEmpty()
                    if (link.startsWith("http", ignoreCase = true)) {
                        callbacks.onContextMenuRequested(
                            tab.tabId,
                            WebContextMenuTarget(tabId = tab.tabId, linkUrl = link),
                        )
                        true
                    } else false
                }
                WebView.HitTestResult.IMAGE_TYPE -> {
                    val img = hit.extra?.trim().orEmpty()
                    if (img.startsWith("http", ignoreCase = true) || img.startsWith("data:image/", ignoreCase = true)) {
                        callbacks.onContextMenuRequested(
                            tab.tabId,
                            WebContextMenuTarget(tabId = tab.tabId, imageUrl = img),
                        )
                        true
                    } else false
                }
                WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                    val img = hit.extra?.trim()?.takeIf {
                        it.startsWith("http", ignoreCase = true) || it.startsWith("data:image/", ignoreCase = true)
                    }
                    val hrefHandler = Handler(Looper.getMainLooper()) { m ->
                        val href = m.data.getString("url")?.trim()?.takeIf {
                            it.startsWith("http", ignoreCase = true)
                        }
                        if (href != null || img != null) {
                            callbacks.onContextMenuRequested(
                                tab.tabId,
                                WebContextMenuTarget(tabId = tab.tabId, linkUrl = href, imageUrl = img),
                            )
                        }
                        true
                    }
                    webView.requestFocusNodeHref(hrefHandler.obtainMessage())
                    true
                }
                else -> false
            }
        }

        mainHandler.post { ensureServiceWorkerFilterInstalled() }

        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(
                webView,
                HOST_BRIDGE_NAME,
                setOf("*"),
            ) { _, message, sourceOrigin, isMainFrame, _ ->
                val raw = message.data ?: return@addWebMessageListener
                handleHostMessage(tab, raw, isMainFrame, sourceOrigin.toString())
            }
        } else {
            webView.addJavascriptInterface(LegacyJsBridge(tab), "ZBrowserBridge")
            webView.addJavascriptInterface(LegacyAuthBridge(tab), "ZBrowserAuth")
        }

        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            tab.privacyScriptHandler = runCatching {
                WebViewCompat.addDocumentStartJavaScript(
                    webView,
                    buildPrivacyBootstrapJs(privacyConfigJson, tab.bridgeNonce),
                    setOf("*"),
                )
            }.getOrNull()
            if (combinedDocumentStartScript.isNotBlank()) {
                tab.combinedScriptHandler = runCatching {
                    WebViewCompat.addDocumentStartJavaScript(webView, combinedDocumentStartScript, setOf("*"))
                }.getOrNull()
            }
        }

        var lastReportedProgress = -1

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (newProgress in 5..99 && lastReportedProgress in 1..99 && kotlin.math.abs(newProgress - lastReportedProgress) < 4) {
                    return
                }
                lastReportedProgress = newProgress
                val url = view?.url ?: tab.currentPageUrl
                val title = view?.title ?: ""
                if (title.isNotBlank()) tab.currentPageTitle = title
                if (tabContexts.containsKey(tab.tabId)) {
                    callbacks.onPageStateChanged(
                        tabId = tab.tabId,
                        url = url,
                        title = title,
                        progress = newProgress,
                        isLoading = newProgress < 100,
                        canBack = view?.canGoBack() == true,
                        canForward = view?.canGoForward() == true,
                    )
                }
            }

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (view == null) return
                val root = (webView.context as? Activity)?.window?.decorView as? ViewGroup
                tab.activeCustomView?.let { prev -> runCatching { root?.removeView(prev) } }
                tab.activeCustomViewCallback?.let { prevCb -> runCatching { prevCb.onCustomViewHidden() } }
                tab.activeCustomView = view
                tab.activeCustomViewCallback = callback
                if (view.background == null) {
                    view.setBackgroundColor(android.graphics.Color.BLACK)
                }
                webView.setBackgroundColor(android.graphics.Color.BLACK)
                callbacks.onWebFullScreenChanged(tab.tabId, true)
                root?.addView(
                    view,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    ),
                )
            }

            override fun onHideCustomView() {
                val root = (webView.context as? Activity)?.window?.decorView as? ViewGroup
                tab.activeCustomView?.let { prev -> runCatching { root?.removeView(prev) } }
                tab.activeCustomView = null
                tab.activeCustomViewCallback = null
                webView.setBackgroundColor(defaultWebViewBackgroundColor())
                callbacks.onWebFullScreenChanged(tab.tabId, false)
            }

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?,
            ): Boolean {
                if (!isUserGesture && activeTempWindows.get() >= 2) {
                    return false
                }
                val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                activeTempWindows.incrementAndGet()
                val tempWebView = WebView(context.applicationContext).apply {
                    settings.javaScriptEnabled = false
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                }
                val cleanedUp = AtomicBoolean(false)
                val dispatched = AtomicBoolean(false)
                fun releaseTemp() {
                    if (cleanedUp.compareAndSet(false, true)) {
                        activeTempWindows.updateAndGet { cur -> (cur - 1).coerceAtLeast(0) }
                        mainHandler.post { runCatching { tempWebView.destroy() } }
                    }
                }
                fun handleCapturedUrl(rawUrl: String?) {
                    val cleanUrl = rawUrl?.trim().orEmpty()
                    if (cleanUrl.isBlank() || cleanUrl.equals("about:blank", ignoreCase = true)) return
                    if (!cleanUrl.startsWith("http://", ignoreCase = true) &&
                        !cleanUrl.startsWith("https://", ignoreCase = true)
                    ) {
                        return
                    }
                    if (!dispatched.compareAndSet(false, true)) return
                    mainHandler.post {
                        runCatching { tempWebView.stopLoading() }
                        releaseTemp()
                        val srcHost = tab.currentPageHost
                        val targetHost = AdBlockFilter.extractHost(cleanUrl)
                        val sameSite = srcHost.isNotBlank() && AdBlockFilter.isSameRegistrableSite(targetHost, srcHost)
                        val isAdPopup = !sameSite &&
                            privacyConfig.popupBlockerEnabled &&
                            (AdBlockFilter.isLikelyPopunderOrAd(cleanUrl, srcHost, privacyConfig.customAdRules) || !isUserGesture)
                        if (isAdPopup) {
                            callbacks.onPopupBlocked(tab.tabId, cleanUrl)
                        } else {
                            callbacks.onOpenNewTabRequested(cleanUrl, tab.isIncognito)
                        }
                    }
                }
                mainHandler.postDelayed({ releaseTemp() }, 5_000L)
                tempWebView.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(v: WebView?, req: WebResourceRequest?): Boolean {
                        handleCapturedUrl(req?.url?.toString())
                        return true
                    }

                    override fun shouldInterceptRequest(v: WebView?, req: WebResourceRequest?): WebResourceResponse? {
                        if (req?.isForMainFrame == true) {
                            val u = req.url?.toString().orEmpty()
                            if (u.startsWith("http://", ignoreCase = true) || u.startsWith("https://", ignoreCase = true)) {
                                handleCapturedUrl(u)
                                return WebResourceResponse("text/html", "utf-8", ByteArrayInputStream(ByteArray(0)))
                            }
                        }
                        return null
                    }

                    override fun onPageStarted(v: WebView?, url: String?, favicon: Bitmap?) {
                        handleCapturedUrl(url)
                    }
                }
                transport.webView = tempWebView
                resultMsg.sendToTarget()
                return true
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?,
            ): Boolean {
                if (filePathCallback == null) return false
                runCatching { pendingFileChooserCallback?.onReceiveValue(null) }
                pendingFileChooserCallback = filePathCallback
                val acceptList = fileChooserParams?.acceptTypes
                    ?.map { it.trim() }
                    ?.filter { it.isNotEmpty() }
                    .orEmpty()
                val allowMultiple = fileChooserParams?.mode == FileChooserParams.MODE_OPEN_MULTIPLE
                callbacks.onFileChooserRequested(
                    tab.tabId,
                    FileChooserPrompt(
                        tabId = tab.tabId,
                        acceptTypes = acceptList,
                        allowMultiple = allowMultiple,
                    ),
                )
                return true
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
                if (request == null) return
                val valid = request.resources.filter {
                    it == PermissionRequest.RESOURCE_VIDEO_CAPTURE ||
                        it == PermissionRequest.RESOURCE_AUDIO_CAPTURE
                }
                if (valid.isEmpty()) {
                    request.deny()
                    return
                }
                runCatching { pendingWebPermissionRequest?.deny() }
                pendingWebPermissionRequest = request
                val origin = request.origin?.toString().orEmpty().ifBlank { tab.currentPageHost }
                callbacks.onWebPermissionRequested(
                    tab.tabId,
                    WebPermissionPrompt(
                        tabId = tab.tabId,
                        origin = origin,
                        resources = valid,
                        isGeolocation = false,
                    ),
                )
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String?,
                callback: GeolocationPermissions.Callback?,
            ) {
                if (origin.isNullOrBlank() || callback == null) {
                    if (origin != null) callback?.invoke(origin, false, false)
                    return
                }
                pendingGeoOrigin?.let { o -> runCatching { pendingGeoCallback?.invoke(o, false, false) } }
                pendingGeoOrigin = origin
                pendingGeoCallback = callback
                callbacks.onWebPermissionRequested(
                    tab.tabId,
                    WebPermissionPrompt(
                        tabId = tab.tabId,
                        origin = origin,
                        resources = listOf("LOCATION"),
                        isGeolocation = true,
                    ),
                )
            }

            override fun onJsAlert(
                view: WebView?,
                url: String?,
                message: String?,
                result: JsResult?,
            ): Boolean = handleJsDialog(
                tab = tab,
                kind = JsDialogKind.ALERT,
                url = url,
                message = message,
                defaultValue = "",
                result = result,
                promptResult = null,
            )

            override fun onJsConfirm(
                view: WebView?,
                url: String?,
                message: String?,
                result: JsResult?,
            ): Boolean = handleJsDialog(
                tab = tab,
                kind = JsDialogKind.CONFIRM,
                url = url,
                message = message,
                defaultValue = "",
                result = result,
                promptResult = null,
            )

            override fun onJsPrompt(
                view: WebView?,
                url: String?,
                message: String?,
                defaultValue: String?,
                result: JsPromptResult?,
            ): Boolean = handleJsDialog(
                tab = tab,
                kind = JsDialogKind.PROMPT,
                url = url,
                message = message,
                defaultValue = defaultValue.orEmpty(),
                result = null,
                promptResult = result,
            )
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val targetUrl = request?.url?.toString() ?: return false
                if (oneShotAllowedUrls.remove(targetUrl)) {
                    if (request.isForMainFrame) {
                        ensureOriginScriptletInstalled(tab, targetUrl)
                    }
                    return false
                }
                val colonIdx = targetUrl.indexOf(':')
                val firstDelim = targetUrl.indexOfAny(charArrayOf('/', '?', '#'))
                val rawScheme = if (colonIdx > 0 && (firstDelim == -1 || colonIdx < firstDelim)) {
                    targetUrl.substring(0, colonIdx).lowercase()
                } else ""
                if (rawScheme in EXTERNAL_APP_SCHEMES) {
                    if (request.hasGesture()) {
                        callbacks.onExternalAppSchemeRequested(
                            tab.tabId,
                            ExternalSchemePrompt(tab.tabId, targetUrl, rawScheme),
                        )
                    }
                    return true
                }
                if (rawScheme.isNotEmpty() && rawScheme !in WEB_SCHEMES) {
                    if (privacyConfig.popupBlockerEnabled || AdBlockFilter.isBlockedAppScheme(targetUrl)) {
                        if (request.hasGesture()) {
                            callbacks.onPopupBlocked(tab.tabId, targetUrl)
                        }
                    } else if (request.hasGesture()) {
                        callbacks.onExternalAppSchemeRequested(
                            tab.tabId,
                            ExternalSchemePrompt(tab.tabId, targetUrl, rawScheme),
                        )
                    }
                    return true
                }
                var effectiveTargetUrl = targetUrl
                var cleanedApplied = false
                if (privacyConfig.clearUrlsEnabled &&
                    request.isForMainFrame &&
                    request.method.equals("GET", ignoreCase = true) &&
                    targetUrl.startsWith("http", ignoreCase = true)
                ) {
                    val cleaned = runCatching { CoreBridge.cleanTrackingUrl(targetUrl) }.getOrDefault(targetUrl)
                    if (cleaned != targetUrl && cleaned.startsWith("http", ignoreCase = true)) {
                        effectiveTargetUrl = cleaned
                        cleanedApplied = true
                        callbacks.onTrackerCleaned(tab.tabId, targetUrl)
                    }
                }
                val isUserGesture = request.hasGesture()
                val isMainFrame = request.isForMainFrame
                val isServerRedirect = request.isRedirect
                val sourceHost = AdBlockFilter.extractHost(tab.currentPageUrl)
                val isKnownAd = AdBlockFilter.isLikelyPopunderOrAd(effectiveTargetUrl, sourceHost, privacyConfig.customAdRules)
                if ((isKnownAd || (isMainFrame && !isUserGesture && !isServerRedirect)) &&
                    AdBlockFilter.shouldPromptExternalRedirect(effectiveTargetUrl, tab.currentPageUrl, privacyConfig)
                ) {
                    callbacks.onExternalRedirectRequested(tab.tabId, sourceHost, effectiveTargetUrl, isKnownAd)
                    return true
                }
                if (cleanedApplied) {
                    allowOneShotUrl(effectiveTargetUrl)
                    if (isMainFrame) {
                        ensureOriginScriptletInstalled(tab, effectiveTargetUrl)
                    }
                    view?.loadUrl(effectiveTargetUrl)
                    return true
                }
                if (isMainFrame) {
                    ensureOriginScriptletInstalled(tab, effectiveTargetUrl)
                }
                return false
            }

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?,
            ): WebResourceResponse? {
                val reqUrl = request?.url?.toString() ?: return null
                if (request.isForMainFrame) {
                    if (reqUrl.startsWith("http", ignoreCase = true)) {
                        tab.currentPageUrl = reqUrl
                        tab.currentPageHost = AdBlockFilter.extractHost(reqUrl)
                        ensureOriginScriptletInstalled(tab, reqUrl)
                    }
                    return super.shouldInterceptRequest(view, request)
                }
                val effectivePageHost = tab.currentPageHost.ifBlank { extractHostFromRequestHeaders(request) }
                val effectivePageUrl = tab.currentPageUrl.ifBlank {
                    if (effectivePageHost.isNotBlank()) "https://$effectivePageHost/" else ""
                }
                val requestType = AdBlockFilter.inferRequestType(reqUrl, request.requestHeaders)
                if (adBlockEnabled && AdBlockFilter.shouldBlockAd(reqUrl, effectivePageHost, privacyConfig, effectivePageUrl, requestType)) {
                    callbacks.onAdBlocked(tab.tabId, reqUrl)
                    queueBlockedElementCollapse(tab, request, reqUrl)
                    return createBlockedWebResponse(request)
                }
                if (MediaSniffRules.isMediaManifestOrVideoUrl(reqUrl)) {
                    val ua = request.requestHeaders["User-Agent"] ?: activeUserAgent.ifBlank { defaultUserAgent }
                    val ref = request.requestHeaders["Referer"] ?: request.requestHeaders["referer"] ?: ""
                    val orig = request.requestHeaders["Origin"] ?: request.requestHeaders["origin"] ?: ""
                    val reqCookie = request.requestHeaders["Cookie"] ?: request.requestHeaders["cookie"] ?: ""
                    handleRawMediaUrl(
                        tab = tab,
                        rawUrl = reqUrl,
                        pageUrl = tab.currentPageUrl,
                        pageTitle = "",
                        poster = "",
                        durationSec = 0.0,
                        referer = ref,
                        origin = orig,
                        userAgent = ua,
                        explicitCookie = reqCookie,
                    )
                } else if (MediaSniffRules.isSubtitleUrl(reqUrl) && tab.seenStreams.add(reqUrl)) {
                    callbacks.onSubtitlesDetected(
                        tab.tabId,
                        listOf(
                            SubtitleOption(
                                url = reqUrl,
                                label = MediaSniffRules.extractSubtitleLabel(reqUrl),
                                lang = "",
                                isDefault = true,
                            )
                        ),
                    )
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                val safeUrl = url.orEmpty()
                tab.currentNavFailed = false
                tab.translateNavGeneration++
                tab.translateActive = false
                tab.currentPageUrl = safeUrl
                tab.currentPageHost = AdBlockFilter.extractHost(safeUrl)
                tab.currentPageTitle = view?.title.orEmpty()
                tab.lastCosmeticSyncKey = ""
                tab.seenStreams.clear()
                tab.videoStateMerger.reset()
                tab.jsDialogsSuppressed = false
                tab.jsDialogCount.set(0)
                cancelPendingJsDialog(tab.tabId)
                syncTabDesktopMode(tab, safeUrl)
                if (tabContexts.containsKey(tab.tabId)) {
                    callbacks.onPageError(tab.tabId, null)
                    callbacks.onPageNavigationStarted(tab.tabId, safeUrl)
                    callbacks.onPageStateChanged(
                        tabId = tab.tabId,
                        url = safeUrl,
                        title = tab.currentPageTitle,
                        progress = 10,
                        isLoading = true,
                        canBack = view?.canGoBack() == true,
                        canForward = view?.canGoForward() == true,
                    )
                }
                if (view != null && !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                    view.evaluateJavascript(buildPrivacyBootstrapJs(privacyConfigJson, tab.bridgeNonce), null)
                    if (combinedDocumentStartScript.isNotBlank()) {
                        view.evaluateJavascript(combinedDocumentStartScript, null)
                    }
                }
            }

            override fun onPageCommitVisible(view: WebView?, url: String?) {
                val safeUrl = url.orEmpty()
                if (tabContexts.containsKey(tab.tabId)) {
                    if (safeUrl.isNotBlank() && safeUrl != "about:blank") {
                        callbacks.onPageCommitted(tab.tabId, safeUrl)
                    }
                    if (!tab.currentNavFailed &&
                        (safeUrl.startsWith("http://", ignoreCase = true) || safeUrl.startsWith("https://", ignoreCase = true))
                    ) {
                        callbacks.onPageError(tab.tabId, null)
                    }
                }
                if (view != null) {
                    val host = AdBlockFilter.extractHost(url ?: tab.currentPageUrl)
                    syncCosmeticAdHideCss(tab, host)
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                val safeUrl = url ?: tab.currentPageUrl
                tab.currentPageUrl = safeUrl
                tab.currentPageHost = AdBlockFilter.extractHost(safeUrl)
                tab.currentPageTitle = view?.title.orEmpty()
                if (view != null) {
                    if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                        view.evaluateJavascript(buildPrivacyBootstrapJs(privacyConfigJson, tab.bridgeNonce), null)
                        if (combinedDocumentStartScript.isNotBlank()) {
                            view.evaluateJavascript(combinedDocumentStartScript, null)
                        }
                    }
                    syncCosmeticAdHideCss(tab, tab.currentPageHost)
                }
                if (tabContexts.containsKey(tab.tabId)) {
                    if (safeUrl.isNotBlank() && safeUrl != "about:blank") {
                        callbacks.onPageCommitted(tab.tabId, safeUrl)
                    }
                    callbacks.onPageStateChanged(
                        tabId = tab.tabId,
                        url = safeUrl,
                        title = tab.currentPageTitle,
                        progress = 100,
                        isLoading = false,
                        canBack = view?.canGoBack() == true,
                        canForward = view?.canGoForward() == true,
                    )
                }
            }

            override fun onReceivedHttpAuthRequest(
                view: WebView?,
                handler: HttpAuthHandler?,
                host: String?,
                realm: String?,
            ) {
                if (handler == null) return
                runCatching { pendingHttpAuthHandler?.cancel() }
                pendingHttpAuthHandler = handler
                callbacks.onHttpAuthRequested(
                    tab.tabId,
                    HttpAuthPrompt(
                        tabId = tab.tabId,
                        host = host.orEmpty().ifBlank { tab.currentPageHost },
                        realm = realm.orEmpty(),
                    ),
                )
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?,
            ) {
                if (request?.isForMainFrame != true || error == null) return
                val errUrl = request.url?.toString().orEmpty().trim()
                val descStr = error.description?.toString().orEmpty()
                if (shouldIgnoreMainFrameError(errUrl, descStr, tab.currentPageUrl)) {
                    return
                }
                tab.currentNavFailed = true
                callbacks.onPageError(
                    tab.tabId,
                    WebPageError(
                        url = errUrl,
                        errorCode = error.errorCode,
                        description = humanizeWebError(error.errorCode, descStr),
                        isSslError = false,
                    ),
                )
            }

            override fun onReceivedSslError(
                view: WebView?,
                handler: SslErrorHandler?,
                error: SslError?,
            ) {
                handler?.cancel()
                val errUrl = error?.url?.trim().orEmpty()
                val mainUrl = (view?.url?.takeIf { it.startsWith("http", ignoreCase = true) } ?: tab.currentPageUrl).trim()
                if (!isMainFrameSslError(errUrl, mainUrl)) return
                tab.currentNavFailed = true
                callbacks.onPageError(
                    tab.tabId,
                    WebPageError(
                        url = errUrl,
                        errorCode = error?.primaryError ?: -1,
                        description = humanizeSslError(error?.primaryError ?: -1),
                        isSslError = true,
                    ),
                )
            }

            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                tabContexts.remove(tab.tabId)
                cleanupTabCustomView(tab, notifyHost = (tab.tabId == activeTabId))
                runCatching { (view?.parent as? ViewGroup)?.removeView(view) }
                runCatching { view?.destroy() }
                mainHandler.post { callbacks.onRendererCrashed(tab.tabId) }
                return true
            }
        }
    }

    private fun ensureServiceWorkerFilterInstalled() {
        if (!swInstalled.compareAndSet(false, true)) return
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_BASIC_USAGE)) return
        runCatching {
            ServiceWorkerControllerCompat.getInstance().setServiceWorkerClient(
                object : ServiceWorkerClientCompat() {
                    override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? {
                        val reqUrl = request.url?.toString() ?: return null
                        val pageHost = extractHostFromRequestHeaders(request)
                            .ifBlank { activeTabId?.let { tabContexts[it]?.currentPageHost }.orEmpty() }
                        val pageUrl = activeTabId?.let { tabContexts[it]?.currentPageUrl }.orEmpty()
                            .ifBlank { if (pageHost.isNotBlank()) "https://$pageHost/" else "" }
                        val requestType = AdBlockFilter.inferRequestType(reqUrl, request.requestHeaders)
                        if (adBlockEnabled && AdBlockFilter.shouldBlockAd(reqUrl, pageHost, privacyConfig, pageUrl, requestType)) {
                            return createBlockedWebResponse(request)
                        }
                        return null
                    }
                }
            )
        }
    }

    private fun extractHostFromRequestHeaders(request: WebResourceRequest): String {
        val headers = request.requestHeaders ?: return ""
        val originHeader = headers["Origin"] ?: headers["origin"] ?: ""
        if (originHeader.isNotBlank()) {
            val h = AdBlockFilter.extractHost(originHeader)
            if (h.isNotBlank()) return h
        }
        val refererHeader = headers["Referer"] ?: headers["referer"] ?: ""
        if (refererHeader.isNotBlank()) {
            return AdBlockFilter.extractHost(refererHeader)
        }
        return ""
    }

    /**
     * Chrome/WebView keeps the layout box of an iframe/img whose request we blocked, which shows up as
     * an empty gap in the middle of some pages. Tell the page script which URLs were blocked so it can
     * collapse the requesting element (and its now-empty ad wrapper), like uBlock Origin does.
     */
    private fun queueBlockedElementCollapse(tab: TabContext, request: WebResourceRequest, url: String) {
        val dest = request.requestHeaders?.entries
            ?.firstOrNull { it.key.equals("Sec-Fetch-Dest", ignoreCase = true) }
            ?.value
            ?.lowercase()
            .orEmpty()
        if (dest.isNotEmpty() && dest !in COLLAPSIBLE_FETCH_DESTS) return
        if (tab.pendingBlockedCollapse.size < 200) tab.pendingBlockedCollapse.add(url)
        if (!tab.blockedCollapseScheduled.compareAndSet(false, true)) return
        mainHandler.postDelayed({
            tab.blockedCollapseScheduled.set(false)
            val batch = tab.pendingBlockedCollapse.toList()
            tab.pendingBlockedCollapse.removeAll(batch.toSet())
            if (batch.isEmpty() || !tabContexts.containsKey(tab.tabId)) return@postDelayed
            val arr = JSONArray(batch).toString()
            val js = "(function(){try{if(typeof window.__zbrowserCollapseBlockedResources==='function'){window.__zbrowserCollapseBlockedResources($arr);}}catch(e){}})();"
            runCatching { tab.webView.evaluateJavascript(js, null) }
        }, 150L)
    }

    private fun createBlockedWebResponse(request: WebResourceRequest): WebResourceResponse {
        val reqUrl = request.url?.toString().orEmpty()
        val headers = request.requestHeaders
        val dest = headers?.entries
            ?.firstOrNull { it.key.equals("Sec-Fetch-Dest", ignoreCase = true) }
            ?.value
            .orEmpty()
        val accept = headers?.entries
            ?.firstOrNull { it.key.equals("Accept", ignoreCase = true) }
            ?.value
            .orEmpty()
        val surrogate = AdBlockSurrogates.selectSurrogate(reqUrl, dest, accept)
        return WebResourceResponse(
            surrogate.mimeType,
            surrogate.encoding.ifEmpty { null },
            200,
            "OK",
            BLOCKED_RESPONSE_HEADERS,
            ByteArrayInputStream(surrogate.bytes),
        )
    }

    private fun syncCosmeticAdHideCss(tab: TabContext, pageHost: String) {
        val shieldActive = adBlockEnabled &&
            pageHost.isNotBlank() &&
            !AdBlockFilter.isHostInExemptList(pageHost, privacyConfig.adExemptHosts)
        val bundleVer = runCatching { CoreBridge.getAdblockBundleVersion() }.getOrDefault(0L)
        val syncKey = "$pageHost|$shieldActive|$bundleVer"
        if (tab.lastCosmeticSyncKey == syncKey) return
        tab.lastCosmeticSyncKey = syncKey

        if (!shieldActive) {
            val qNonce = JSONObject.quote(tab.bridgeNonce)
            val clearJs = """
                (function() {
                  try {
                    var el = document.getElementById('__zb_cosmetic_adblock');
                    if (el) el.remove();
                    window.__zbSiteCosmeticSelectors = [];
                    if (typeof window.__zbrowserUpdateAdShieldConfig === 'function') {
                      window.__zbrowserUpdateAdShieldConfig($privacyConfigJson, $qNonce);
                    }
                    if (typeof window.__zbrowserUpdateAntiAdblockConfig === 'function') {
                      window.__zbrowserUpdateAntiAdblockConfig($privacyConfigJson, $qNonce);
                    }
                  } catch (_) {}
                })();
            """.trimIndent()
            mainHandler.post { runCatching { tab.webView.evaluateJavascript(clearJs, null) } }
            return
        }

        val cacheKey = "$pageHost|$bundleVer"
        cosmeticJsCache.get(cacheKey)?.let { cachedJs ->
            if (cachedJs.isNotEmpty()) {
                mainHandler.post { runCatching { tab.webView.evaluateJavascript(cachedJs, null) } }
            }
            return
        }

        submitProbe {
            val effectivePageUrl = tab.currentPageUrl.takeIf {
                it.startsWith("http", ignoreCase = true) && AdBlockFilter.extractHost(it) == pageHost
            } ?: "https://$pageHost/"
            val res = runCatching { CoreBridge.getCosmeticResourcesForUrl(effectivePageUrl) }.getOrNull()
            val selectors = res?.hideSelectors
                .orEmpty()
                .asSequence()
                .map { it.trim() }
                .filter {
                    it.length in 2..260 &&
                        !it.contains('{') &&
                        !it.contains('}') &&
                        !it.contains('\r') &&
                        !it.contains('\n') &&
                        !BAIT_COSMETIC_SELECTOR_RE.matches(it)
                }
                .distinct()
                .take(2500)
                .toList()
            val styleRules = res?.styleRules
                .orEmpty()
                .asSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && it.length <= 400 && !it.contains('\r') && !it.contains('\n') }
                .distinct()
                .take(200)
                .toList()
            val genericHide = res?.generichide == true

            // Emit one rule per selector so a single unsupported selector cannot invalidate the whole sheet.
            val cssParts = buildList {
                selectors.forEach { sel -> add("$sel{$COSMETIC_COLLAPSE_BODY}") }
                addAll(styleRules)
            }
            val cssBody = cssParts.joinToString("\n")
            val quotedCss = JSONObject.quote(cssBody)
            val compactSelectors = selectors.take(250)
            val selectorsJson = JSONArray(compactSelectors).toString()
            val js = """
                (function() {
                  try {
                    window.__zbGenericHide = $genericHide;
                    window.__zbSiteCosmeticSelectors = $selectorsJson;
                    var el = document.getElementById('__zb_cosmetic_adblock');
                    if (${cssParts.isNotEmpty()}) {
                      if (!el) {
                        el = document.createElement('style');
                        el.id = '__zb_cosmetic_adblock';
                        (document.head || document.documentElement).appendChild(el);
                      }
                      el.textContent = $quotedCss;
                    } else if (el) {
                      el.remove();
                    }
                    if (typeof window.__zbrowserApplyCosmeticSelectors === 'function' && $selectorsJson.length) {
                      window.__zbrowserApplyCosmeticSelectors($selectorsJson);
                    } else if (typeof window.__zbrowserCollapseEmptyAdSlots === 'function') {
                      window.__zbrowserCollapseEmptyAdSlots();
                    }
                  } catch (_) {}
                })();
            """.trimIndent()
            cosmeticJsCache.put(cacheKey, js)
            mainHandler.post {
                if (tabContexts.containsKey(tab.tabId)) {
                    runCatching { tab.webView.evaluateJavascript(js, null) }
                }
            }
        }
    }

    private fun cookieManagerFor(webView: WebView, isIncognito: Boolean): CookieManager {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            runCatching {
                return WebViewCompat.getProfile(webView).cookieManager
            }
        }
        return CookieManager.getInstance()
    }

    private fun cleanupIncognitoProfile() {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) return
        mainHandler.post {
            if (tabContexts.values.any { it.isIncognito }) return@post
            runCatching {
                val store = ProfileStore.getInstance()
                if (!store.deleteProfile(INCOGNITO_PROFILE_NAME)) {
                    store.getProfile(INCOGNITO_PROFILE_NAME)?.let { incog ->
                        incog.cookieManager.removeAllCookies(null)
                        incog.cookieManager.flush()
                        incog.webStorage.deleteAllData()
                    }
                }
            }.onFailure {
                runCatching {
                    ProfileStore.getInstance().getProfile(INCOGNITO_PROFILE_NAME)?.let { incog ->
                        incog.cookieManager.removeAllCookies(null)
                        incog.cookieManager.flush()
                        incog.webStorage.deleteAllData()
                    }
                }
            }
        }
    }

    fun applyDesktopSettings(webView: WebView, enabled: Boolean) {
        val ua = if (enabled) {
            DESKTOP_USER_AGENT
        } else {
            defaultUserAgent.ifBlank { null }
        }
        webView.settings.userAgentString = ua
        activeUserAgent = ua ?: webView.settings.userAgentString.orEmpty()
        if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
            runCatching {
                val meta = if (enabled) {
                    UserAgentMetadata.Builder()
                        .setMobile(false)
                        .setPlatform("Windows")
                        .setPlatformVersion("15.0.0")
                        .setArchitecture("x86")
                        .setBitness(64)
                        .setModel("")
                        .build()
                } else {
                    UserAgentMetadata.Builder().setMobile(true).setPlatform("Android").build()
                }
                WebSettingsCompat.setUserAgentMetadata(webView.settings, meta)
            }
        }
        webView.settings.useWideViewPort = true
        webView.settings.loadWithOverviewMode = true
    }

    private fun handleJsDialog(
        tab: TabContext,
        kind: JsDialogKind,
        url: String?,
        message: String?,
        defaultValue: String,
        result: JsResult?,
        promptResult: JsPromptResult?,
    ): Boolean {
        if (result == null && promptResult == null) return false
        if (!tabContexts.containsKey(tab.tabId) || tab.jsDialogsSuppressed) {
            runCatching { result?.cancel() }
            runCatching { promptResult?.cancel() }
            return true
        }
        cancelPendingJsDialog()
        pendingJsResult = result
        pendingJsPromptResult = promptResult
        pendingJsDialogTabId = tab.tabId
        val count = tab.jsDialogCount.getAndIncrement()
        val host = AdBlockFilter.extractHost(url ?: tab.currentPageUrl).ifBlank { tab.currentPageHost }
        callbacks.onJsDialogRequested(
            tab.tabId,
            JsDialogPrompt(
                tabId = tab.tabId,
                kind = kind,
                host = host,
                message = message.orEmpty().take(1500),
                defaultValue = defaultValue.take(500),
                showSuppressOption = count >= 1,
            ),
        )
        return true
    }

    fun setDesktopMode(webView: WebView, enabled: Boolean, reloadNow: Boolean = true) {
        tabContexts.values.firstOrNull { it.webView === webView }?.isDesktopMode = enabled
        applyDesktopSettings(webView, enabled)
        if (!reloadNow) return
        val cur = webView.url.orEmpty()
        if (cur.isBlank() || cur == "about:blank") return
        val rewritten = if (enabled) MediaSniffRules.rewriteMobileHostToDesktop(cur) else null
        webView.clearCache(false)
        if (!rewritten.isNullOrBlank() && rewritten != cur) {
            allowOneShotUrl(rewritten)
            webView.loadUrl(rewritten)
        } else {
            webView.reload()
        }
    }

    private fun handleRawMediaUrl(
        tab: TabContext,
        rawUrl: String,
        pageUrl: String,
        pageTitle: String,
        poster: String,
        durationSec: Double,
        referer: String,
        origin: String = "",
        userAgent: String,
        explicitKind: String = "",
        videoWidth: Int = 0,
        videoHeight: Int = 0,
        explicitCookie: String = "",
    ) {
        if (tab.seenStreams.size >= 512) return
        if (!tab.seenStreams.add(rawUrl)) return
        val cm = cookieManagerFor(tab.webView, tab.isIncognito)
        val cookie = explicitCookie.ifBlank {
            runCatching { cm.getCookie(rawUrl) }.getOrNull().orEmpty()
        }
        val effectivePageUrl = pageUrl.ifBlank { tab.currentPageUrl }
        val resolvedTitle = MediaSniffRules.cleanMediaTitle(pageTitle, effectivePageUrl)
            .ifBlank { MediaSniffRules.cleanMediaTitle(tab.currentPageTitle, effectivePageUrl) }
            .ifBlank { pageTitle.ifBlank { tab.currentPageTitle } }
            .ifBlank { "网页视频" }
        val request = MediaProbePipeline.ProbeRequest(
            rawUrl = rawUrl,
            explicitKind = explicitKind,
            pageUrl = effectivePageUrl,
            pageTitle = resolvedTitle,
            poster = poster,
            durationSec = durationSec,
            videoWidth = videoWidth,
            videoHeight = videoHeight,
            referer = referer,
            origin = origin,
            userAgent = userAgent,
            cookie = cookie,
        )

        submitProbe {
            val detected = MediaProbePipeline.probeAndBuildDetectedMedia(request)
            if (detected == null) {
                tab.seenStreams.remove(rawUrl)
                return@submitProbe
            }
            if (tabContexts.containsKey(tab.tabId)) {
                callbacks.onMediaDetected(tab.tabId, detected)
            }
        }
    }

    private fun isLoopbackOrPrivateLiteralHost(host: String): Boolean {
        val h = host.trim().lowercase().removePrefix("[").removeSuffix("]")
        if (h.isEmpty()) return false
        if (h == "localhost" || h == "::1" || h.endsWith(".local") || h.endsWith(".lan")) return true
        if (h.startsWith("fe80:") || h.startsWith("fc") || h.startsWith("fd") ||
            h.startsWith("::ffff:127.") || h.startsWith("::ffff:10.") || h.startsWith("::ffff:192.168.")
        ) {
            return true
        }
        val parts = h.split('.')
        if (parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 }) {
            val a = parts[0].toInt()
            val b = parts[1].toInt()
            return a == 0 || a == 10 || a == 127 ||
                (a == 169 && b == 254) ||
                (a == 192 && b == 168) ||
                (a == 172 && b in 16..31) ||
                (a == 100 && b in 64..127)
        }
        return false
    }

    private fun isAllowedHttpUrl(url: String, pageUrl: String = ""): Boolean {
        val u = url.trim()
        if (u.length > 4096 || (!u.startsWith("http://", ignoreCase = true) && !u.startsWith("https://", ignoreCase = true))) {
            return false
        }
        val authority = u.substringAfter("://").substringBefore('/')
        if (authority.contains('@')) return false
        val targetHost = AdBlockFilter.extractHost(u)
        if (targetHost.isBlank()) return false
        val pageHost = AdBlockFilter.extractHost(pageUrl)
        if (isLoopbackOrPrivateLiteralHost(targetHost) && !isLoopbackOrPrivateLiteralHost(pageHost)) {
            return false
        }
        return true
    }

    private fun isAllowedMediaBridgeUrl(url: String, pageUrl: String = ""): Boolean {
        val u = url.trim()
        return isAllowedHttpUrl(u, pageUrl) || (u.length <= 512 && u.startsWith("mse-record://", ignoreCase = true))
    }

    private fun isAllowedBridgeOrigin(sourceOrigin: String, tabPageUrl: String): Boolean {
        val src = sourceOrigin.trim()
        if (src.isEmpty() || src == "null") return false
        return isAllowedHttpUrl("$src/", tabPageUrl)
    }

    private fun handleHostMessage(tab: TabContext, rawJson: String, isMainFrame: Boolean, sourceOrigin: String) {
        runCatching {
            val root = JSONObject(rawJson)
            when (root.optString("type")) {
                "media" -> root.optJSONObject("data")?.let { d ->
                    val url = d.optString("url").trim()
                    if (!isAllowedMediaBridgeUrl(url, tab.currentPageUrl)) return@let
                    val isTop = isMainFrame && d.optBoolean("isTopFrame", isMainFrame)
                    handleRawMediaUrl(
                        tab = tab,
                        rawUrl = url,
                        pageUrl = tab.currentPageUrl,
                        pageTitle = if (isTop) d.optString("pageTitle") else "",
                        poster = d.optString("poster"),
                        durationSec = d.optDouble("durationSec", 0.0),
                        referer = d.optString("referer"),
                        origin = d.optString("origin"),
                        userAgent = activeUserAgent.ifBlank { defaultUserAgent },
                        explicitKind = d.optString("kind"),
                        videoWidth = d.optInt("width", 0),
                        videoHeight = d.optInt("height", 0),
                    )
                }

                "subtitles" -> root.optJSONArray("data")?.let { arr ->
                    if (!tabContexts.containsKey(tab.tabId)) return@let
                    val cap = minOf(arr.length(), 32)
                    val list = buildList {
                        for (i in 0 until cap) {
                            val obj = arr.optJSONObject(i) ?: continue
                            val url = obj.optString("url").trim()
                            if (isAllowedHttpUrl(url, tab.currentPageUrl)) {
                                add(
                                    SubtitleOption(
                                        url = url,
                                        label = obj.optString("label", "Subtitles").take(80),
                                        lang = obj.optString("lang").take(24),
                                        isDefault = obj.optBoolean("isDefault", false),
                                    )
                                )
                            }
                        }
                    }
                    if (list.isNotEmpty()) callbacks.onSubtitlesDetected(tab.tabId, list)
                }

                "inlineM3u8" -> root.optJSONObject("data")?.let { d ->
                    if (!isAllowedBridgeOrigin(sourceOrigin, tab.currentPageUrl)) return@let
                    val content = d.optString("content")
                    if (content.length > 512 * 1024) return@let
                    handleInlineM3u8(
                        tab = tab,
                        content = content,
                        pageTitle = d.optString("pageTitle"),
                    )
                }

                "videoState" -> root.optJSONObject("data")?.let { obj ->
                    if (!tabContexts.containsKey(tab.tabId)) return@let
                    val merged = tab.videoStateMerger.mergeState(
                        hasVideo = obj.optBoolean("hasVideo", false),
                        isTopFrame = isMainFrame && obj.optBoolean("isTopFrame", isMainFrame),
                        playing = obj.optBoolean("playing", false),
                        currentSrc = obj.optString("currentSrc"),
                        poster = obj.optString("poster"),
                        rawTitle = obj.optString("title"),
                        topPageTitle = tab.currentPageTitle,
                        durationSec = obj.optDouble("durationSec", 0.0),
                        currentTimeSec = obj.optDouble("currentTimeSec", 0.0),
                        bufferedSec = obj.optDouble("bufferedSec", 0.0),
                        playbackRate = obj.optDouble("playbackRate", 1.0).toFloat(),
                        isBuffering = obj.optBoolean("isBuffering", false),
                        videoWidth = obj.optInt("videoWidth", 0),
                        videoHeight = obj.optInt("videoHeight", 0),
                        rawTop = obj.optInt("rectTop", 0),
                        rawBottom = obj.optInt("rectBottom", 0),
                        rawLeft = obj.optInt("rectLeft", 0),
                        rawRight = obj.optInt("rectRight", 0),
                        viewportHeight = obj.optInt("viewportHeight", 0),
                        viewportWidth = obj.optInt("viewportWidth", 0),
                    ) ?: return@let
                    callbacks.onActiveVideoStateChanged(tab.tabId, merged)
                }

                "tokenSession" -> root.optJSONObject("data")?.let { parsed ->
                    if (!tabContexts.containsKey(tab.tabId)) return@let
                    if (!isAllowedBridgeOrigin(sourceOrigin, tab.currentPageUrl)) return@let
                    if (!isAllowedTokenSessionForOrigin(
                            sourceOrigin = sourceOrigin,
                            playerUrl = parsed.optString("playerUrl"),
                            claimedOrigin = parsed.optString("origin"),
                        )
                    ) {
                        return@let
                    }
                    val enriched = enrichTokenSessionCookie(tab, parsed, sourceOrigin)
                    callbacks.onTokenSessionCaptured(tab.tabId, enriched)
                }

                "tokenRefresh" -> root.optJSONObject("data")?.let { tr ->
                    if (!tabContexts.containsKey(tab.tabId)) return@let
                    if (!isAllowedBridgeOrigin(sourceOrigin, tab.currentPageUrl)) return@let
                    val token = tr.optString("token").trim()
                    val expires = tr.optString("expires").trim()
                    val tokenPath = tr.optString("tokenPath").ifBlank { tr.optString("token_path") }.trim()
                    val vid = tr.optString("vid").trim()
                    if (token.isNotEmpty() && expires.isNotEmpty()) {
                        callbacks.onSignedTokenRefreshed(tab.tabId, token, expires, tokenPath, vid)
                    }
                }

                "mseRecordEnded" -> {
                    if (isMainFrame) {
                        MseStreamRecorder.notifyPlaybackEnded()
                    }
                }

                "tokenUpdated" -> root.optJSONObject("data")?.let { obj ->
                    if (!isAllowedBridgeOrigin(sourceOrigin, tab.currentPageUrl)) return@let
                    val streamUrl = obj.optString("streamUrl").trim()
                    val expires = obj.optLong("expiresAtMs", 0L)
                    if (isAllowedHttpUrl(streamUrl, tab.currentPageUrl)) {
                        callbacks.onTokenUpdated(tab.tabId, tab.currentPageUrl, streamUrl, expires)
                    }
                }

                "popupBlocked" -> root.optJSONObject("data")?.let { obj ->
                    val url = obj.optString("url").trim()
                    if (url.isNotEmpty() && url.length <= 2048 && tabContexts.containsKey(tab.tabId)) {
                        mainHandler.post { callbacks.onPopupBlocked(tab.tabId, url) }
                    }
                }

                "adBlocked" -> root.optJSONObject("data")?.let { obj ->
                    val url = obj.optString("url").trim()
                    if (url.isNotEmpty() && url.length <= 2048 && tabContexts.containsKey(tab.tabId)) {
                        mainHandler.post { callbacks.onAdBlocked(tab.tabId, url) }
                    }
                }

                "cosmeticQuery" -> root.optJSONObject("data")?.let { obj ->
                    handleCosmeticQuery(tab, obj)
                }

                "translateBatch" -> root.optJSONObject("data")?.let { obj ->
                    if (isMainFrame) handleTranslateBatch(tab, obj)
                }

                "translateStatus" -> root.optJSONObject("data")?.let { obj ->
                    if (isMainFrame) handleTranslateStatus(tab, obj)
                }
            }
        }
    }

    fun controlPageTranslate(
        tabId: String,
        action: String,
        mode: PageTranslateMode,
        targetLang: TranslateTargetLang,
    ) {
        val tab = tabContexts[tabId] ?: return
        val wantsActive = action != "stop" && mode != PageTranslateMode.OFF
        tab.translateActive = wantsActive
        val cmdJson = JSONObject().apply {
            put("action", action)
            put("mode", mode.name)
            put("targetLang", targetLang.code)
        }.toString()
        val qNonce = JSONObject.quote(tab.bridgeNonce)
        val js = "(function(){if(typeof window.__zbrowserTranslateCommand==='function'){window.__zbrowserTranslateCommand($cmdJson,$qNonce);return 'ok';}return 'missing';})();"
        val runJs = Runnable {
            if (!tabContexts.containsKey(tabId)) return@Runnable
            runCatching {
                tab.webView.evaluateJavascript(js) { evalResult ->
                    if (wantsActive && evalResult != "\"ok\"") {
                        tab.translateActive = false
                        callbacks.onPageTranslateStatusChanged(
                            tabId,
                            PageTranslateState(
                                barVisible = true,
                                mode = mode,
                                targetLang = targetLang,
                                isTranslating = false,
                                errorMessage = "当前页面暂不支持翻译",
                            ),
                        )
                    }
                }
            }.onFailure {
                if (wantsActive) {
                    tab.translateActive = false
                    callbacks.onPageTranslateStatusChanged(
                        tabId,
                        PageTranslateState(
                            barVisible = true,
                            mode = mode,
                            targetLang = targetLang,
                            isTranslating = false,
                            errorMessage = "当前页面暂不支持翻译",
                        ),
                    )
                }
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runJs.run()
        } else {
            mainHandler.post(runJs)
        }
    }

    private fun handleTranslateBatch(tab: TabContext, obj: JSONObject) {
        if (!tab.translateActive || !tabContexts.containsKey(tab.tabId)) return
        val reqId = obj.optInt("reqId", -1)
        if (reqId <= 0) return
        val targetLang = TranslateTargetLang.fromCode(obj.optString("targetLang"))
        val textsArr = obj.optJSONArray("texts") ?: return
        val cap = minOf(textsArr.length(), 20)
        val texts = buildList(cap) {
            for (i in 0 until cap) {
                add(textsArr.optString(i).take(2000))
            }
        }
        val expectedNavGen = tab.translateNavGeneration
        submitTranslate {
            val result = WebPageTranslator.translateBatch(texts, targetLang)
            val translationsJson = result.getOrNull()?.let { JSONArray(it).toString() } ?: "null"
            val errorJson = JSONObject.quote(result.exceptionOrNull()?.message.orEmpty())
            val qNonce = JSONObject.quote(tab.bridgeNonce)
            val js = "if (typeof window.__zbrowserTranslateResponse === 'function') " +
                "window.__zbrowserTranslateResponse($reqId, $translationsJson, $errorJson, $qNonce);"
            mainHandler.post {
                if (tab.translateActive && tabContexts.containsKey(tab.tabId) && tab.translateNavGeneration == expectedNavGen) {
                    runCatching { tab.webView.evaluateJavascript(js, null) }
                }
            }
        }
    }

    private fun handleTranslateStatus(tab: TabContext, obj: JSONObject) {
        if (!tabContexts.containsKey(tab.tabId)) return
        val mode = when (obj.optString("mode").uppercase()) {
            "BILINGUAL" -> PageTranslateMode.BILINGUAL
            "REPLACE" -> PageTranslateMode.REPLACE
            else -> PageTranslateMode.OFF
        }
        if (!tab.translateActive && mode != PageTranslateMode.OFF) return
        val targetLang = TranslateTargetLang.fromCode(obj.optString("targetLang"))
        val isTranslating = obj.optBoolean("isTranslating", false)
        val translatedBlocks = obj.optInt("translatedBlocks", 0).coerceAtLeast(0)
        val totalBlocks = obj.optInt("totalBlocks", 0).coerceAtLeast(0)
        val err = obj.optString("error").trim().takeIf { it.isNotEmpty() }
        val status = PageTranslateState(
            barVisible = true,
            mode = mode,
            targetLang = targetLang,
            isTranslating = isTranslating,
            translatedBlocks = translatedBlocks,
            totalBlocks = totalBlocks,
            errorMessage = err,
        )
        mainHandler.post {
            if (tabContexts.containsKey(tab.tabId)) {
                callbacks.onPageTranslateStatusChanged(tab.tabId, status)
            }
        }
    }

    private fun handleCosmeticQuery(tab: TabContext, obj: JSONObject) {
        if (!adBlockEnabled || !tabContexts.containsKey(tab.tabId)) return
        val queryUrl = tab.currentPageUrl.ifBlank { obj.optString("url").trim() }
        if (!queryUrl.startsWith("http", ignoreCase = true)) return
        val host = AdBlockFilter.extractHost(queryUrl).ifBlank { tab.currentPageHost }
        if (host.isNotBlank() && AdBlockFilter.isHostInExemptList(host, privacyConfig.adExemptHosts)) return

        val classesArr = obj.optJSONArray("classes")
        val idsArr = obj.optJSONArray("ids")
        val classes = buildList {
            if (classesArr != null) {
                val cap = minOf(classesArr.length(), 400)
                for (i in 0 until cap) {
                    val v = classesArr.optString(i).trim()
                    if (v.length in 1..128) add(v)
                }
            }
        }
        val ids = buildList {
            if (idsArr != null) {
                val cap = minOf(idsArr.length(), 400)
                for (i in 0 until cap) {
                    val v = idsArr.optString(i).trim()
                    if (v.length in 1..128) add(v)
                }
            }
        }
        if (classes.isEmpty() && ids.isEmpty()) return

        submitProbe {
            val selectors = runCatching {
                CoreBridge.getHiddenClassIdSelectors(queryUrl, classes, ids)
            }.getOrDefault(emptyList())
                .asSequence()
                .map { it.trim() }
                .filter { it.length in 2..260 && !it.contains('{') && !it.contains('}') && !it.contains('\r') && !it.contains('\n') }
                .distinct()
                .take(400)
                .toList()
            if (selectors.isEmpty()) return@submitProbe
            val arrJson = JSONArray(selectors).toString()
            val js = "(function(){try{if(typeof window.__zbrowserApplyGenericCosmeticSelectors==='function'){window.__zbrowserApplyGenericCosmeticSelectors($arrJson);}}catch(e){}})();"
            mainHandler.post {
                if (tabContexts.containsKey(tab.tabId)) {
                    runCatching { tab.webView.evaluateJavascript(js, null) }
                }
            }
        }
    }

    private fun enrichTokenSessionCookie(
        tab: TabContext,
        parsed: JSONObject,
        verifiedOrigin: String = tab.currentPageUrl,
    ): String {
        val rawPlayerUrl = parsed.optString("playerUrl").ifBlank { parsed.optString("origin") }.trim()
        val effectiveBase = MediaSniffRules.extractOriginOrEmpty(verifiedOrigin)
            .ifBlank { tab.currentPageUrl }
        val targetUrl = if (rawPlayerUrl.startsWith("http", ignoreCase = true) &&
            MediaSniffRules.isSameOrigin(rawPlayerUrl, effectiveBase)
        ) {
            rawPlayerUrl
        } else {
            effectiveBase
        }
        val targetOrigin = MediaSniffRules.extractOriginOrEmpty(targetUrl)
        if (parsed.optString("origin").isBlank() && targetOrigin.isNotEmpty()) {
            parsed.put("origin", targetOrigin)
        }
        val cm = cookieManagerFor(tab.webView, tab.isIncognito)
        val cookie = if (targetUrl.startsWith("http", ignoreCase = true)) {
            runCatching { cm.getCookie(targetUrl).orEmpty().trim() }.getOrDefault("")
        } else ""
        if (cookie.isNotEmpty() && !cookie.contains('\r') && !cookie.contains('\n')) {
            parsed.put("cookie", cookie)
        }
        return parsed.toString()
    }

    private fun handleInlineM3u8(tab: TabContext, content: String, pageTitle: String) {
        if (content.length > 512 * 1024) return
        val resolved = MediaProbePipeline.resolveInlineM3u8(content) ?: return
        val ua = activeUserAgent.ifBlank { defaultUserAgent }
        if (resolved.isProprietaryEncrypted) {
            if (tabContexts.containsKey(tab.tabId)) {
                callbacks.onMediaDetected(
                    tab.tabId,
                    DetectedMedia(
                        id = UUID.randomUUID().toString(),
                        url = resolved.url,
                        kind = resolved.kind,
                        pageUrl = tab.currentPageUrl,
                        title = pageTitle.ifBlank { tab.currentPageTitle }.ifBlank { "网页加密视频" },
                        referer = tab.currentPageUrl,
                        userAgent = ua,
                    ),
                )
            }
        } else {
            handleRawMediaUrl(
                tab = tab,
                rawUrl = resolved.url,
                pageUrl = tab.currentPageUrl,
                pageTitle = pageTitle,
                poster = "",
                durationSec = 0.0,
                referer = tab.currentPageUrl,
                userAgent = ua,
                explicitKind = "hls",
            )
        }
    }

    private inner class LegacyJsBridge(private val tab: TabContext) {
        @JavascriptInterface
        fun onMediaDetected(payloadJson: String) {
            runCatching {
                val obj = json.parseToJsonElement(payloadJson).jsonObject
                val url = obj["url"]?.jsonPrimitive?.content?.trim().orEmpty()
                if (!isAllowedMediaBridgeUrl(url, tab.currentPageUrl)) return
                val isTop = obj["isTopFrame"]?.jsonPrimitive?.booleanOrNull ?: true
                handleRawMediaUrl(
                    tab = tab,
                    rawUrl = url,
                    pageUrl = tab.currentPageUrl,
                    pageTitle = if (isTop) obj["pageTitle"]?.jsonPrimitive?.content.orEmpty() else "",
                    poster = obj["poster"]?.jsonPrimitive?.content.orEmpty(),
                    durationSec = obj["durationSec"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                    referer = obj["referer"]?.jsonPrimitive?.content ?: "",
                    origin = obj["origin"]?.jsonPrimitive?.content.orEmpty(),
                    userAgent = activeUserAgent.ifBlank { defaultUserAgent },
                    explicitKind = obj["kind"]?.jsonPrimitive?.content.orEmpty(),
                    videoWidth = obj["width"]?.jsonPrimitive?.intOrNull ?: 0,
                    videoHeight = obj["height"]?.jsonPrimitive?.intOrNull ?: 0,
                )
            }
        }

        @JavascriptInterface
        fun onSubtitlesDetected(payloadJson: String) {
            if (!tabContexts.containsKey(tab.tabId)) return
            runCatching {
                val arr = json.parseToJsonElement(payloadJson).jsonArray
                val list = arr.take(32).mapNotNull { elem ->
                    val obj = elem.jsonObject
                    val url = obj["url"]?.jsonPrimitive?.content?.trim().orEmpty()
                    if (!isAllowedHttpUrl(url, tab.currentPageUrl)) null else SubtitleOption(
                        url = url,
                        label = (obj["label"]?.jsonPrimitive?.content ?: "Subtitles").take(80),
                        lang = obj["lang"]?.jsonPrimitive?.content.orEmpty().take(24),
                        isDefault = obj["isDefault"]?.jsonPrimitive?.booleanOrNull ?: false,
                    )
                }
                if (list.isNotEmpty()) callbacks.onSubtitlesDetected(tab.tabId, list)
            }
        }

        @JavascriptInterface
        fun onActiveVideoState(payloadJson: String) {
            if (!tabContexts.containsKey(tab.tabId)) return
            runCatching {
                val obj = json.parseToJsonElement(payloadJson).jsonObject
                val merged = tab.videoStateMerger.mergeState(
                    hasVideo = obj["hasVideo"]?.jsonPrimitive?.booleanOrNull ?: false,
                    isTopFrame = obj["isTopFrame"]?.jsonPrimitive?.booleanOrNull ?: true,
                    playing = obj["playing"]?.jsonPrimitive?.booleanOrNull ?: false,
                    currentSrc = obj["currentSrc"]?.jsonPrimitive?.content.orEmpty(),
                    poster = obj["poster"]?.jsonPrimitive?.content.orEmpty(),
                    rawTitle = obj["title"]?.jsonPrimitive?.content.orEmpty(),
                    topPageTitle = tab.currentPageTitle,
                    durationSec = obj["durationSec"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                    currentTimeSec = obj["currentTimeSec"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                    bufferedSec = obj["bufferedSec"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                    playbackRate = obj["playbackRate"]?.jsonPrimitive?.doubleOrNull?.toFloat() ?: 1.0f,
                    isBuffering = obj["isBuffering"]?.jsonPrimitive?.booleanOrNull ?: false,
                    videoWidth = obj["videoWidth"]?.jsonPrimitive?.intOrNull ?: 0,
                    videoHeight = obj["videoHeight"]?.jsonPrimitive?.intOrNull ?: 0,
                    rawTop = obj["rectTop"]?.jsonPrimitive?.intOrNull ?: 0,
                    rawBottom = obj["rectBottom"]?.jsonPrimitive?.intOrNull ?: 0,
                    rawLeft = obj["rectLeft"]?.jsonPrimitive?.intOrNull ?: 0,
                    rawRight = obj["rectRight"]?.jsonPrimitive?.intOrNull ?: 0,
                    viewportHeight = obj["viewportHeight"]?.jsonPrimitive?.intOrNull ?: 0,
                viewportWidth = obj["viewportWidth"]?.jsonPrimitive?.intOrNull ?: 0,
                ) ?: return
                callbacks.onActiveVideoStateChanged(tab.tabId, merged)
            }
        }

        @JavascriptInterface
        fun onTokenSessionCaptured(sessionJson: String) {
            if (sessionJson.isBlank() || sessionJson.length > 65_536 || !tabContexts.containsKey(tab.tabId)) return
            val tabPageUrl = tab.currentPageUrl
            if (!tabPageUrl.startsWith("http", ignoreCase = true)) return
            val parsed = runCatching { JSONObject(sessionJson) }.getOrNull() ?: return
            val reportedPageUrl = parsed.optString("pageUrl").trim()
            if (reportedPageUrl.isNotEmpty() && !isAllowedHttpUrl(reportedPageUrl, tabPageUrl)) return
            val reportedPlayerUrl = parsed.optString("playerUrl").trim()
            if (reportedPlayerUrl.isNotEmpty() && !isAllowedHttpUrl(reportedPlayerUrl, tabPageUrl)) return
            val verifiedOrigin = MediaSniffRules.extractOriginOrEmpty(
                reportedPlayerUrl.ifEmpty { reportedPageUrl }.ifEmpty { tabPageUrl }
            )
            if (!isAllowedTokenSessionForOrigin(verifiedOrigin, reportedPlayerUrl, parsed.optString("origin"))) {
                return
            }
            val enriched = runCatching {
                enrichTokenSessionCookie(tab, parsed, verifiedOrigin)
            }.getOrDefault(sessionJson)
            callbacks.onTokenSessionCaptured(tab.tabId, enriched)
        }

        @JavascriptInterface
        fun onSignedTokenRefreshed(payloadJson: String) {
            if (!tabContexts.containsKey(tab.tabId)) return
            if (!tab.currentPageUrl.startsWith("http", ignoreCase = true)) return
            runCatching {
                val obj = json.parseToJsonElement(payloadJson).jsonObject
                val token = obj["token"]?.jsonPrimitive?.content.orEmpty().trim()
                val expires = obj["expires"]?.jsonPrimitive?.content.orEmpty().trim()
                val tokenPath = obj["tokenPath"]?.jsonPrimitive?.content
                    ?: obj["token_path"]?.jsonPrimitive?.content.orEmpty()
                val vid = obj["vid"]?.jsonPrimitive?.content.orEmpty().trim()
                if (token.isNotEmpty() && expires.isNotEmpty()) {
                    callbacks.onSignedTokenRefreshed(tab.tabId, token, expires, tokenPath, vid)
                }
            }
        }

        @JavascriptInterface
        fun onMseRecordEnded() {
            if (tabContexts.containsKey(tab.tabId) && tab.tabId == activeTabId) {
                MseStreamRecorder.notifyPlaybackEnded()
            }
        }

        @JavascriptInterface
        fun onInlineM3u8Detected(content: String, pageTitle: String) {
            if (!tab.currentPageUrl.startsWith("http", ignoreCase = true) || content.length > 512 * 1024) return
            handleInlineM3u8(tab, content, pageTitle)
        }

        @JavascriptInterface
        fun onPopupBlocked(url: String) {
            val clean = url.trim()
            if (clean.isNotEmpty() && tabContexts.containsKey(tab.tabId)) {
                mainHandler.post { callbacks.onPopupBlocked(tab.tabId, clean) }
            }
        }

        @JavascriptInterface
        fun onAdBlocked(url: String) {
            val clean = url.trim()
            if (clean.isNotEmpty() && tabContexts.containsKey(tab.tabId)) {
                mainHandler.post { callbacks.onAdBlocked(tab.tabId, clean) }
            }
        }

        @JavascriptInterface
        fun onCosmeticQuery(payloadJson: String) {
            runCatching {
                handleCosmeticQuery(tab, JSONObject(payloadJson))
            }
        }

        @JavascriptInterface
        fun onTranslateBatch(payloadJson: String) {
            runCatching {
                handleTranslateBatch(tab, JSONObject(payloadJson))
            }
        }

        @JavascriptInterface
        fun onTranslateStatus(payloadJson: String) {
            runCatching {
                handleTranslateStatus(tab, JSONObject(payloadJson))
            }
        }
    }

    private inner class LegacyAuthBridge(private val tab: TabContext) {
        @JavascriptInterface
        fun onTokenUpdated(payloadJson: String) {
            runCatching {
                val tabPageUrl = tab.currentPageUrl
                if (!tabPageUrl.startsWith("http", ignoreCase = true) || !tabContexts.containsKey(tab.tabId)) return
                val obj = json.parseToJsonElement(payloadJson).jsonObject
                val streamUrl = obj["streamUrl"]?.jsonPrimitive?.content?.trim().orEmpty()
                val expires = obj["expiresAtMs"]?.jsonPrimitive?.longOrNull ?: 0L
                if (isAllowedHttpUrl(streamUrl, tabPageUrl)) {
                    callbacks.onTokenUpdated(tab.tabId, tabPageUrl, streamUrl, expires)
                }
            }
        }

        @JavascriptInterface
        fun onTokenError(payloadJson: String) = Unit
    }

    companion object {
        private const val HOST_BRIDGE_NAME = "__zbHostBridge"
        private const val INCOGNITO_PROFILE_NAME = "kino_incognito"
        private val WEB_SCHEMES = setOf("http", "https", "about", "blob", "data", "javascript")
        private val EXTERNAL_APP_SCHEMES = setOf("tel", "mailto", "sms", "smsto", "geo")
        private const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/138.0.0.0 Safari/537.36"
        private val COLLAPSIBLE_FETCH_DESTS = setOf("iframe", "frame", "image", "embed", "object", "script")
        private const val COSMETIC_COLLAPSE_BODY =
            "display:none!important;visibility:hidden!important;height:0!important;min-height:0!important;max-height:0!important;margin:0!important;padding:0!important;border:0!important;overflow:hidden!important;pointer-events:none!important;"
        private fun humanizeWebError(errorCode: Int, desc: String?): String = when (errorCode) {
            WebViewClient.ERROR_HOST_LOOKUP -> "找不到服务器域名，请检查网络或 DNS"
            WebViewClient.ERROR_CONNECT -> "无法连接到服务器"
            WebViewClient.ERROR_TIMEOUT -> "网络连接超时"
            WebViewClient.ERROR_IO -> "网络读取异常"
            WebViewClient.ERROR_UNSAFE_RESOURCE -> "目标资源被安全策略拦截"
            else -> desc?.takeIf { it.isNotBlank() } ?: "网页加载失败 ($errorCode)"
        }

        private fun humanizeSslError(primaryError: Int): String = when (primaryError) {
            SslError.SSL_EXPIRED -> "安全警告：站点 SSL 证书已过期，连接已中止"
            SslError.SSL_IDMISMATCH -> "安全警告：证书域名与当前网址不匹配，连接已中止"
            SslError.SSL_UNTRUSTED -> "安全警告：站点证书不受系统信任，连接已中止"
            SslError.SSL_NOTYETVALID -> "安全警告：站点证书尚未生效，连接已中止"
            else -> "安全警告：HTTPS 证书校验未通过，为保护隐私已阻止访问"
        }

        internal fun isMainFrameSslError(errUrl: String?, mainUrl: String?): Boolean {
            val cleanErr = errUrl?.trim().orEmpty()
            val cleanMain = mainUrl?.trim().orEmpty()
            if (cleanErr.isBlank() || cleanMain.isBlank()) return false
            val errBase = cleanErr.substringBefore('#').substringBefore('?').trimEnd('/')
            val mainBase = cleanMain.substringBefore('#').substringBefore('?').trimEnd('/')
            return errBase.equals(mainBase, ignoreCase = true)
        }

        internal fun shouldIgnoreMainFrameError(
            errUrl: String?,
            description: String?,
            currentPageUrl: String?,
        ): Boolean {
            val cleanErr = errUrl?.trim().orEmpty()
            val desc = description?.trim().orEmpty()
            if (cleanErr.isBlank() ||
                cleanErr.equals("about:blank", ignoreCase = true) ||
                cleanErr.startsWith("chrome-error://", ignoreCase = true) ||
                (!cleanErr.startsWith("http://", ignoreCase = true) && !cleanErr.startsWith("https://", ignoreCase = true)) ||
                desc.contains("ERR_UNKNOWN_URL_SCHEME", ignoreCase = true) ||
                desc.contains("ERR_ABORTED", ignoreCase = true) ||
                desc.contains("ERR_CACHE_MISS", ignoreCase = true)
            ) {
                return true
            }
            val current = currentPageUrl?.trim().orEmpty()
            if (current.startsWith("http", ignoreCase = true) &&
                cleanErr.startsWith("http", ignoreCase = true) &&
                AdBlockFilter.extractHost(cleanErr) != AdBlockFilter.extractHost(current)
            ) {
                return true
            }
            return false
        }

        internal fun isAllowedTokenSessionForOrigin(
            sourceOrigin: String,
            playerUrl: String,
            claimedOrigin: String,
        ): Boolean {
            val baseOrigin = MediaSniffRules.extractOriginOrEmpty(sourceOrigin)
            if (baseOrigin.isEmpty()) return false
            val cleanPlayer = playerUrl.trim()
            if (cleanPlayer.isNotEmpty() && !MediaSniffRules.isSameOrigin(cleanPlayer, baseOrigin)) {
                return false
            }
            val cleanClaimed = claimedOrigin.trim()
            if (cleanClaimed.isNotEmpty() && !MediaSniffRules.isSameOrigin(cleanClaimed, baseOrigin)) {
                return false
            }
            return true
        }

        private val BLOCKED_RESPONSE_HEADERS = mapOf(
            "Access-Control-Allow-Origin" to "*",
            "Cache-Control" to "no-store",
        )
        private val BAIT_COSMETIC_SELECTOR_RE = Regex(
            """^[.#](?:adsbox|pub_300x250|pub_300x250m|pub_728x90|text-ad|textAd|text_ad|text_ads|text-ads|afs_ads|ad-bait|ad_bait)$""",
            RegexOption.IGNORE_CASE,
        )
        private const val MAX_ORIGIN_SCRIPTLET_HANDLERS = 8

        internal fun extractDocumentStartOrigin(rawUrl: String): String {
            val clean = rawUrl.trim()
            if (clean.isEmpty()) return ""
            return runCatching {
                val uri = URI(clean)
                val scheme = uri.scheme?.lowercase().orEmpty()
                if (scheme != "http" && scheme != "https") return@runCatching ""
                val host = uri.host?.lowercase().orEmpty()
                if (host.isEmpty()) return@runCatching ""
                val port = uri.port
                val showPort = port > 0 && !((scheme == "http" && port == 80) || (scheme == "https" && port == 443))
                if (showPort) "$scheme://$host:$port" else "$scheme://$host"
            }.getOrDefault("")
        }
    }
}
