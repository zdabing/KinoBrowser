package com.zweb.browser.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.util.Base64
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
import com.zweb.browser.model.ReaderBlock
import com.zweb.browser.model.ReaderChapterItem
import com.zweb.browser.model.ReaderModeState
import com.zweb.browser.model.SubtitleOption
import com.zweb.browser.model.TranslateTargetLang
import com.zweb.browser.model.UserScriptItem
import com.zweb.browser.model.UserScriptMenuCommand
import com.zweb.browser.model.WebContextMenuTarget
import com.zweb.browser.model.WebPageError
import com.zweb.browser.model.WebPermissionPrompt
import com.zweb.browser.network.CronetHttpClient
import java.net.InetAddress
import java.nio.charset.Charset
import com.zweb.browser.proxy.MseStreamRecorder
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
    fun onUserScriptUrlIntercepted(tabId: String, url: String) {}
    fun onExternalAppSchemeRequested(tabId: String, prompt: ExternalSchemePrompt) {}
    fun onHttpAuthRequested(tabId: String, prompt: HttpAuthPrompt) {}
    fun onWebPermissionRequested(tabId: String, prompt: WebPermissionPrompt) {}
    fun onJsDialogRequested(tabId: String, prompt: JsDialogPrompt) {}
    fun onFindInPageUpdated(tabId: String, activeMatchOrdinal: Int, numberOfMatches: Int, isDoneCounting: Boolean) {}
    fun onPageError(tabId: String, error: WebPageError?) {}
    fun onPageCommitted(tabId: String, url: String) {}
    fun onPageFinishedForReader(tabId: String, url: String) {}
    fun onReadablePageDetected(
        tabId: String,
        url: String,
        title: String,
        isNovel: Boolean,
        hasNextChapter: Boolean,
    ) {}
    fun onPageTranslateStatusChanged(tabId: String, state: PageTranslateState) {}
    fun onElementPicked(
        tabId: String,
        host: String,
        selector: String,
        tagName: String,
        matchCount: Int,
        canExpandParent: Boolean,
    ) {}
    fun onUserScriptLog(
        scriptId: String,
        scriptName: String,
        level: String,
        message: String,
        pageUrl: String,
    ) {}
    fun onUserScriptNotification(
        scriptName: String,
        title: String,
        text: String,
    ) {}
    fun onUserScriptMenuCommandsChanged(
        tabId: String,
        commands: List<UserScriptMenuCommand>,
    ) {}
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
        val menuCommands = LinkedHashMap<String, UserScriptMenuCommand>()
    }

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
    private val userScriptXhrExecutor = ThreadPoolExecutor(
        2,
        4,
        30L,
        TimeUnit.SECONDS,
        ArrayBlockingQueue(32),
        ThreadPoolExecutor.DiscardOldestPolicy(),
    )
    private val inFlightGmXhrAborts = ConcurrentHashMap<String, AtomicBoolean>()
    private val gmNotifyLastMs = ConcurrentHashMap<String, Long>()

    private fun submitUserScriptXhr(block: () -> Unit) {
        if (!userScriptXhrExecutor.isShutdown) {
            runCatching { userScriptXhrExecutor.execute(block) }
        }
    }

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
    @Volatile
    private var userScripts: List<UserScriptItem> = emptyList()
    @Volatile
    private var userScriptRequires: Map<String, String> = emptyMap()
    @Volatile
    private var gmGetter: ((String, String) -> String?)? = null
    @Volatile
    private var gmSetter: ((String, String, String) -> Unit)? = null
    @Volatile
    private var gmDeleter: ((String, String) -> Unit)? = null
    @Volatile
    private var gmLister: ((String) -> List<String>)? = null

    fun setUserScripts(scripts: List<UserScriptItem>) {
        userScripts = scripts
    }

    fun setUserScriptRequires(requires: Map<String, String>) {
        userScriptRequires = requires
    }

    fun setUserScriptStorage(
        getter: (String, String) -> String?,
        setter: (String, String, String) -> Unit,
        deleter: (String, String) -> Unit,
        lister: (String) -> List<String> = { emptyList() },
    ) {
        gmGetter = getter
        gmSetter = setter
        gmDeleter = deleter
        gmLister = lister
    }

    fun invokeUserScriptMenuCommand(tabId: String, scriptId: String, commandId: String) {
        val tab = tabContexts[tabId] ?: return
        val qScript = JSONObject.quote(scriptId)
        val qCmd = JSONObject.quote(commandId)
        val qNonce = JSONObject.quote(tab.bridgeNonce)
        val js = "(function(){try{if(typeof window.__zbUsMenuInvoke==='function'){window.__zbUsMenuInvoke($qScript,$qCmd,$qNonce);}}catch(_){}})();"
        mainHandler.post {
            if (tabContexts.containsKey(tabId)) {
                runCatching { tab.webView.evaluateJavascript(js, null) }
            }
        }
    }

    private val readerExtractorScript: String by lazy {
        runCatching {
            context.assets.open("scripts/reader_extractor.js").bufferedReader().use { it.readText() }
        }.getOrDefault("")
    }

    private val elementPickerScript: String by lazy {
        runCatching {
            context.assets.open("scripts/element_picker.js").bufferedReader().use { it.readText() }
        }.getOrDefault("")
    }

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

    private fun resolveScriptletForUrl(url: String): String {
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
            return ""
        }
        val origin = extractDocumentStartOrigin(url)
        val host = AdBlockFilter.extractHost(url)
        if (origin.isEmpty() || host.isBlank()) return ""

        val shieldActive = adBlockEnabled && !AdBlockFilter.isHostInExemptList(host, privacyConfig.adExemptHosts)
        if (!shieldActive) return ""

        val bundleVer = runCatching { CoreBridge.getAdblockBundleVersion() }.getOrDefault(0L)
        val cacheKey = "$origin|$bundleVer"
        return scriptletCache.get(cacheKey) ?: run {
            val raw = runCatching { CoreBridge.getInjectedScriptForUrl(url) }.getOrDefault("").trim()
            val wrapped = if (raw.isEmpty()) {
                ""
            } else {
                "(function(){if(window.__zbSpRan)return;window.__zbSpRan=1;try{\n$raw\n}catch(_){}})();"
            }
            scriptletCache.put(cacheKey, wrapped)
            wrapped
        }
    }

    private fun resolveUserScriptsForStage(url: String, stage: String, bridgeNonce: String): String {
        val current = userScripts
        if (current.isEmpty()) return ""
        return UserScriptEngine.buildStagePayload(
            scripts = current,
            url = url,
            stage = stage,
            bridgeName = HOST_BRIDGE_NAME,
            token = bridgeNonce,
            requireSources = userScriptRequires,
        )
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

    private fun buildPrivacyBootstrapJs(initialConfigJson: String, bridgeNonce: String): String {
        val qNonce = JSONObject.quote(bridgeNonce)
        return """
            (function(){
              var __zbToken = $qNonce;
              var __zbBridge = window.$HOST_BRIDGE_NAME;
              function readLivePrivacyConfig() {
                try {
                  if (__zbBridge && typeof __zbBridge.getPrivacyConfig === 'function') {
                    var live = __zbBridge.getPrivacyConfig(__zbToken);
                    if (live) return JSON.parse(live);
                  }
                } catch (_) {}
                return $initialConfigJson;
              }
              window.__zbrowserPrivacyConfig = readLivePrivacyConfig();
              window.__zbrowserPrivacyToken = __zbToken;
              window.__zbrowserAdShieldToken = __zbToken;
              window.__zbrowserDefuserToken = __zbToken;
              window.__zbrowserTranslateToken = __zbToken;
              window.__zbVideoCmdToken = __zbToken;
              window.__zbMseToken = __zbToken;
              try {
                if (window === window.top && !window.__zbSpRan && __zbBridge && typeof __zbBridge.getInitScriptlet === 'function') {
                  var __zbHref = String((window.location && window.location.href) || '');
                  if (/^https?:\/\//i.test(__zbHref)) {
                    var __zbSp = __zbBridge.getInitScriptlet(__zbHref, __zbToken);
                    if (__zbSp) {
                      try {
                        (0, eval)(__zbSp);
                      } catch (_) {
                        if (typeof __zbBridge.requestScriptletFallback === 'function') {
                          __zbBridge.requestScriptletFallback(__zbHref, __zbToken);
                        }
                      }
                    }
                  }
                }
              } catch (_) {}
              if (!window.__zbBfcacheHooked) {
                window.__zbBfcacheHooked = true;
                window.addEventListener('pageshow', function(ev) {
                  if (!ev || !ev.persisted) return;
                  try {
                    var cfg = readLivePrivacyConfig();
                    window.__zbrowserPrivacyConfig = cfg;
                    if (typeof window.__zbrowserUpdatePrivacyConfig === 'function') {
                      window.__zbrowserUpdatePrivacyConfig(cfg, __zbToken);
                    }
                    if (typeof window.__zbrowserUpdateAdShieldConfig === 'function') {
                      window.__zbrowserUpdateAdShieldConfig(cfg, __zbToken);
                    }
                    if (typeof window.__zbrowserUpdateAntiAdblockConfig === 'function') {
                      window.__zbrowserUpdateAntiAdblockConfig(cfg, __zbToken);
                    }
                    if (window === window.top && __zbBridge && typeof __zbBridge.postMessage === 'function') {
                      __zbBridge.postMessage(JSON.stringify({
                        type: 'bfcacheRestored',
                        token: __zbToken,
                        data: {
                          url: String((window.location && window.location.href) || ''),
                          title: String(document.title || '')
                        }
                      }));
                    }
                  } catch (_) {}
                });
              }
            })();
        """.trimIndent()
    }

    private fun buildUserScriptBootstrapJs(bridgeNonce: String): String {
        val qNonce = JSONObject.quote(bridgeNonce)
        return """
            (function(){
              if (window !== window.top || window.__zbUsBootstrapped) return;
              window.__zbUsBootstrapped = true;
              var __zbToken = $qNonce;
              var __zbBridge = window.$HOST_BRIDGE_NAME;
              try { delete window.__zbrowserPrivacyToken; } catch (_) {}
              try { delete window.__zbrowserAdShieldToken; } catch (_) {}
              try { delete window.__zbrowserDefuserToken; } catch (_) {}
              try { delete window.__zbrowserTranslateToken; } catch (_) {}
              try { delete window.__zbVideoCmdToken; } catch (_) {}
              try { delete window.__zbMseToken; } catch (_) {}
              function runUserScripts(stage) {
                try {
                  if (window !== window.top || !__zbBridge || typeof __zbBridge.getUserScripts !== 'function') return;
                  var href = String((window.location && window.location.href) || '');
                  if (!/^https?:\/\//i.test(href)) return;
                  var code = __zbBridge.getUserScripts(href, stage, __zbToken);
                  if (!code) return;
                  try {
                    (0, eval)(code);
                  } catch (_) {
                    if (typeof __zbBridge.requestUserScriptFallback === 'function') {
                      __zbBridge.requestUserScriptFallback(href, stage, __zbToken);
                    }
                  }
                } catch (_) {}
              }
              runUserScripts('document-start');
              if (document.readyState === 'loading') {
                document.addEventListener('DOMContentLoaded', function() { runUserScripts('document-end'); }, { once: true });
              } else {
                runUserScripts('document-end');
              }
              if (document.readyState === 'complete') {
                runUserScripts('document-idle');
              } else {
                window.addEventListener('load', function() { runUserScripts('document-idle'); }, { once: true });
              }
            })();
        """.trimIndent()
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
        if (webDarkModeEnabled == enabled) return
        webDarkModeEnabled = enabled
        mainHandler.post {
            tabContexts.values.forEach { tab ->
                applyWebDarkSettings(tab.webView, enabled)
            }
        }
    }

    fun setWebTextZoom(percent: Int) {
        val clamped = percent.coerceIn(85, 150)
        if (webTextZoomPercent == clamped) return
        webTextZoomPercent = clamped
        mainHandler.post {
            tabContexts.values.forEach { tab ->
                runCatching {
                    if (tab.webView.settings.textZoom != clamped) {
                        tab.webView.settings.textZoom = clamped
                    }
                }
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
        runCatching { userScriptXhrExecutor.shutdownNow() }
        inFlightGmXhrAborts.values.forEach { it.set(true) }
        inFlightGmXhrAborts.clear()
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
        val changed = privacyConfig != config
        val thirdPartyChanged = privacyConfig.blockThirdPartyCookies != config.blockThirdPartyCookies
        privacyConfig = config
        adBlockEnabled = config.adBlockEnabled
        val nextJson = buildPrivacyConfigJson(config)
        privacyConfigJson = nextJson
        if (!changed) return

        mainHandler.post {
            tabContexts.values.forEach { tab ->
                tab.lastCosmeticSyncKey = ""
                if (thirdPartyChanged) {
                    val allowStorage = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) || !tab.isIncognito
                    runCatching {
                        cookieManagerFor(tab.webView, tab.isIncognito)
                            .setAcceptThirdPartyCookies(tab.webView, allowStorage && !config.blockThirdPartyCookies)
                    }
                }
                val qNonce = JSONObject.quote(tab.bridgeNonce)
                tab.webView.evaluateJavascript(
                    "if (typeof window.__zbrowserUpdatePrivacyConfig === 'function') window.__zbrowserUpdatePrivacyConfig($nextJson, $qNonce);" +
                        "if (typeof window.__zbrowserUpdateAdShieldConfig === 'function') window.__zbrowserUpdateAdShieldConfig($nextJson, $qNonce);" +
                        "if (typeof window.__zbrowserUpdateAntiAdblockConfig === 'function') window.__zbrowserUpdateAntiAdblockConfig($nextJson, $qNonce);",
                    null,
                )
                syncCosmeticAdHideCss(tab, tab.currentPageHost)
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
            if (UserScriptEngine.isUserScriptUrl(cleanUrl) || guessed.lowercase().endsWith(".user.js")) {
                mainHandler.post { callbacks.onUserScriptUrlIntercepted(tab.tabId, cleanUrl) }
                return@setDownloadListener
            }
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

        // Register once before loading URLs so Chromium's Back-Forward Cache (BFCache) stays enabled.
        webView.addJavascriptInterface(HostJsBridge(tab), HOST_BRIDGE_NAME)

        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            tab.privacyScriptHandler = runCatching {
                WebViewCompat.addDocumentStartJavaScript(
                    webView,
                    buildPrivacyBootstrapJs(privacyConfigJson, tab.bridgeNonce),
                    setOf("*"),
                )
            }.getOrNull()
            val fullCombined = buildString {
                if (combinedDocumentStartScript.isNotBlank()) {
                    append(combinedDocumentStartScript).append("\n;")
                }
                append(buildUserScriptBootstrapJs(tab.bridgeNonce))
            }
            tab.combinedScriptHandler = runCatching {
                WebViewCompat.addDocumentStartJavaScript(webView, fullCombined, setOf("*"))
            }.getOrNull()
        }

        var lastReportedProgress = -1

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (newProgress in 5..99 && lastReportedProgress in 1..99 && kotlin.math.abs(newProgress - lastReportedProgress) < 4) {
                    return
                }
                lastReportedProgress = newProgress
                val url = view?.url ?: tab.currentPageUrl
                val title = sanitizeWebViewTitle(view?.title, url)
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

            override fun onReceivedTitle(view: WebView?, title: String?) {
                val url = view?.url?.takeIf { it.isNotBlank() } ?: tab.currentPageUrl
                val clean = sanitizeWebViewTitle(title, url)
                if (clean.isNotBlank() && url.isNotBlank() && url != "about:blank" && clean != tab.currentPageTitle) {
                    tab.currentPageTitle = clean
                    if (tabContexts.containsKey(tab.tabId)) {
                        val prog = (view?.progress ?: 100).coerceIn(0, 100)
                        callbacks.onPageStateChanged(
                            tabId = tab.tabId,
                            url = url,
                            title = clean,
                            progress = prog,
                            isLoading = prog < 100,
                            canBack = view?.canGoBack() == true,
                            canForward = view?.canGoForward() == true,
                        )
                    }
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
                if (isMainFrame && isUserGesture && UserScriptEngine.isUserScriptUrl(effectiveTargetUrl)) {
                    mainHandler.post { callbacks.onUserScriptUrlIntercepted(tab.tabId, effectiveTargetUrl) }
                    return true
                }
                if (cleanedApplied) {
                    allowOneShotUrl(effectiveTargetUrl)
                    view?.loadUrl(effectiveTargetUrl)
                    return true
                }
                return false
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                val safeUrl = url?.trim().orEmpty()
                if (safeUrl.isEmpty() || safeUrl == "about:blank") return
                tab.currentPageUrl = safeUrl
                tab.currentPageHost = AdBlockFilter.extractHost(safeUrl)
                val title = view?.title.orEmpty()
                if (title.isNotBlank()) tab.currentPageTitle = title
                if (tabContexts.containsKey(tab.tabId)) {
                    val prog = view?.progress ?: 100
                    callbacks.onPageStateChanged(
                        tabId = tab.tabId,
                        url = safeUrl,
                        title = tab.currentPageTitle,
                        progress = prog,
                        isLoading = prog < 100,
                        canBack = view?.canGoBack() == true,
                        canForward = view?.canGoForward() == true,
                    )
                }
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
                val prevUrl = tab.currentPageUrl
                tab.currentNavFailed = false
                tab.translateNavGeneration++
                tab.translateActive = false
                tab.currentPageUrl = safeUrl
                tab.currentPageHost = AdBlockFilter.extractHost(safeUrl)
                tab.currentPageTitle = if (safeUrl == prevUrl) {
                    sanitizeWebViewTitle(view?.title, safeUrl)
                } else {
                    ""
                }
                tab.lastCosmeticSyncKey = ""
                tab.seenStreams.clear()
                tab.videoStateMerger.reset()
                tab.jsDialogsSuppressed = false
                tab.jsDialogCount.set(0)
                val hadMenuCommands = synchronized(tab.menuCommands) {
                    val nonEmpty = tab.menuCommands.isNotEmpty()
                    tab.menuCommands.clear()
                    nonEmpty
                }
                if (hadMenuCommands && tabContexts.containsKey(tab.tabId)) {
                    callbacks.onUserScriptMenuCommandsChanged(tab.tabId, emptyList())
                }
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
                    view.evaluateJavascript(buildUserScriptBootstrapJs(tab.bridgeNonce), null)
                }
            }

            override fun onPageCommitVisible(view: WebView?, url: String?) {
                val safeUrl = url.orEmpty()
                if (safeUrl.isNotBlank() && safeUrl != "about:blank") {
                    tab.currentPageUrl = safeUrl
                    tab.currentPageHost = AdBlockFilter.extractHost(safeUrl)
                }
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
                val cleanTitle = sanitizeWebViewTitle(view?.title, safeUrl)
                if (cleanTitle.isNotBlank()) {
                    tab.currentPageTitle = cleanTitle
                } else if (safeUrl == "about:blank") {
                    tab.currentPageTitle = ""
                }
                if (view != null) {
                    if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                        view.evaluateJavascript(buildPrivacyBootstrapJs(privacyConfigJson, tab.bridgeNonce), null)
                        if (combinedDocumentStartScript.isNotBlank()) {
                            view.evaluateJavascript(combinedDocumentStartScript, null)
                        }
                        view.evaluateJavascript(buildUserScriptBootstrapJs(tab.bridgeNonce), null)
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
                    if (safeUrl.startsWith("http://", ignoreCase = true) || safeUrl.startsWith("https://", ignoreCase = true)) {
                        callbacks.onPageFinishedForReader(tab.tabId, safeUrl)
                    }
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

    private fun customSelectorsForHost(pageHost: String): List<String> {
        if (pageHost.isBlank()) return emptyList()
        val domain = AdBlockFilter.extractRegistrableDomain(pageHost)
        return buildList {
            privacyConfig.customElementRules[pageHost]?.let(::addAll)
            if (domain.isNotBlank() && domain != pageHost) {
                privacyConfig.customElementRules[domain]?.let(::addAll)
            }
        }
            .map { it.trim() }
            .filter { it.length in 2..260 && !it.contains('{') && !it.contains('}') && !it.contains('\r') && !it.contains('\n') }
            .distinct()
            .take(120)
    }

    private fun syncCosmeticAdHideCss(tab: TabContext, pageHost: String) {
        val shieldActive = adBlockEnabled &&
            pageHost.isNotBlank() &&
            !AdBlockFilter.isHostInExemptList(pageHost, privacyConfig.adExemptHosts)
        val customUserSelectors = customSelectorsForHost(pageHost)
        val customHash = customUserSelectors.hashCode()
        val bundleVer = runCatching { CoreBridge.getAdblockBundleVersion() }.getOrDefault(0L)
        val syncKey = "$pageHost|$shieldActive|$bundleVer|$customHash"
        if (tab.lastCosmeticSyncKey == syncKey) return
        tab.lastCosmeticSyncKey = syncKey

        if (!shieldActive && customUserSelectors.isEmpty()) {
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

        val cacheKey = "$pageHost|$shieldActive|$bundleVer|$customHash"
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
            val res = if (shieldActive) {
                runCatching { CoreBridge.getCosmeticResourcesForUrl(effectivePageUrl) }.getOrNull()
            } else null
            val baseSelectors = res?.hideSelectors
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
            val selectors = (customUserSelectors + baseSelectors).distinct()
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

                "bfcacheRestored" -> {
                    if (!isMainFrame || root.optString("token") != tab.bridgeNonce || !tabContexts.containsKey(tab.tabId)) {
                        return
                    }
                    val obj = root.optJSONObject("data")
                    val restoredUrl = obj?.optString("url")?.trim().orEmpty()
                    val restoredTitle = obj?.optString("title")?.trim().orEmpty()
                    tab.currentNavFailed = false
                    tab.translateNavGeneration++
                    tab.translateActive = false
                    tab.lastCosmeticSyncKey = ""
                    if (restoredUrl.startsWith("http://", ignoreCase = true) ||
                        restoredUrl.startsWith("https://", ignoreCase = true)
                    ) {
                        tab.currentPageUrl = restoredUrl
                        tab.currentPageHost = AdBlockFilter.extractHost(restoredUrl)
                    }
                    if (restoredTitle.isNotEmpty()) {
                        tab.currentPageTitle = restoredTitle
                    }
                    mainHandler.post {
                        if (!tabContexts.containsKey(tab.tabId)) return@post
                        callbacks.onPageError(tab.tabId, null)
                        callbacks.onPageStateChanged(
                            tabId = tab.tabId,
                            url = tab.currentPageUrl,
                            title = tab.currentPageTitle,
                            progress = 100,
                            isLoading = false,
                            canBack = tab.webView.canGoBack(),
                            canForward = tab.webView.canGoForward(),
                        )
                        syncCosmeticAdHideCss(tab, tab.currentPageHost)
                    }
                }

                "elementPicked" -> {
                    if (!isMainFrame || root.optString("token") != tab.bridgeNonce || !tabContexts.containsKey(tab.tabId)) {
                        return
                    }
                    val obj = root.optJSONObject("data") ?: return
                    val selector = obj.optString("selector").trim().take(260)
                    val tagName = obj.optString("tagName").trim().take(24)
                    val matchCount = obj.optInt("matchCount", 0).coerceAtLeast(0)
                    val canExpand = obj.optBoolean("canExpandParent", false)
                    val host = tab.currentPageHost.ifBlank { AdBlockFilter.extractHost(tab.currentPageUrl) }
                    if (selector.isNotEmpty() && host.isNotBlank()) {
                        mainHandler.post {
                            callbacks.onElementPicked(
                                tabId = tab.tabId,
                                host = host,
                                selector = selector,
                                tagName = tagName,
                                matchCount = matchCount,
                                canExpandParent = canExpand,
                            )
                        }
                    }
                }
            }
        }
    }

    fun extractReaderMode(
        tabId: String,
        siteRuleJson: String = "null",
        onResult: (ReaderModeState) -> Unit,
    ) {
        val tab = tabContexts[tabId]
        val script = readerExtractorScript
        if (tab == null || script.isBlank()) {
            mainHandler.post {
                onResult(ReaderModeState(visible = false, errorMessage = "当前页面暂不支持阅读模式"))
            }
            return
        }
        val safeRuleJson = siteRuleJson.trim().ifBlank { "null" }
        val evalJs = "(function(){try{return ($script)(document,window.location.href,$safeRuleJson,false);}catch(e){return JSON.stringify({ok:false,reason:'正文解析失败'});}})()"
        val runJs = Runnable {
            if (!tabContexts.containsKey(tabId)) {
                onResult(ReaderModeState(visible = false, errorMessage = "标签页已关闭"))
                return@Runnable
            }
            runCatching {
                tab.webView.evaluateJavascript(evalJs) { evalResult ->
                    val parsed = parseReaderModeResult(evalResult, tab.currentPageUrl)
                    onResult(parsed)
                }
            }.onFailure {
                onResult(ReaderModeState(visible = false, errorMessage = "正文提取失败"))
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runJs.run()
        } else {
            mainHandler.post(runJs)
        }
    }

    fun parseReaderHtml(
        tabId: String,
        html: String,
        pageUrl: String,
        siteRuleJson: String = "null",
        onResult: (ReaderModeState) -> Unit,
    ) {
        val tab = tabContexts[tabId]
        val script = readerExtractorScript
        if (tab == null || script.isBlank() || html.isBlank()) {
            mainHandler.post {
                onResult(ReaderModeState(visible = false, errorMessage = "预加载解析不可用"))
            }
            return
        }
        val cleanedHtml = ReaderRuleEngine.stripHtmlNoiseForDomParser(html)
        val qHtml = JSONObject.quote(cleanedHtml)
        val qUrl = JSONObject.quote(pageUrl)
        val safeRuleJson = siteRuleJson.trim().ifBlank { "null" }
        val evalJs = "(function(){try{var fn=($script);var doc=new DOMParser().parseFromString($qHtml,'text/html');return fn(doc,$qUrl,$safeRuleJson,true);}catch(e){return JSON.stringify({ok:false,reason:'预加载解析失败'});}})()"
        val runJs = Runnable {
            if (!tabContexts.containsKey(tabId)) {
                onResult(ReaderModeState(visible = false, errorMessage = "标签页已关闭"))
                return@Runnable
            }
            runCatching {
                tab.webView.evaluateJavascript(evalJs) { evalResult ->
                    val parsed = parseReaderModeResult(evalResult, pageUrl)
                    onResult(parsed)
                }
            }.onFailure {
                onResult(ReaderModeState(visible = false, errorMessage = "预加载解析失败"))
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runJs.run()
        } else {
            mainHandler.post(runJs)
        }
    }

    fun getReaderFetchContext(tabId: String, targetUrl: String): Pair<String, String> {
        val ua = activeUserAgent.ifBlank { defaultUserAgent }
        val tab = tabContexts[tabId] ?: return "" to ua
        val cookie = if (targetUrl.startsWith("http://", ignoreCase = true) ||
            targetUrl.startsWith("https://", ignoreCase = true)
        ) {
            runCatching { cookieManagerFor(tab.webView, tab.isIncognito).getCookie(targetUrl).orEmpty().trim() }
                .getOrDefault("")
        } else {
            ""
        }
        return cookie to ua
    }

    private fun parseReaderModeResult(evalResult: String?, sourceUrl: String): ReaderModeState {
        if (evalResult.isNullOrBlank() || evalResult == "null") {
            return ReaderModeState(visible = false, errorMessage = "当前页面无可提取的正文")
        }
        val innerJson = runCatching {
            org.json.JSONTokener(evalResult).nextValue() as? String
        }.getOrNull() ?: return ReaderModeState(visible = false, errorMessage = "正文解析失败")
        val root = runCatching { JSONObject(innerJson) }.getOrNull()
            ?: return ReaderModeState(visible = false, errorMessage = "正文解析失败")
        if (!root.optBoolean("ok", false)) {
            return ReaderModeState(
                visible = false,
                errorMessage = root.optString("reason", "当前页面暂不适合阅读模式"),
            )
        }
        val blocksArr = root.optJSONArray("blocks")
        val blocks = buildList {
            if (blocksArr != null) {
                for (i in 0 until blocksArr.length()) {
                    val obj = blocksArr.optJSONObject(i) ?: continue
                    val type = obj.optString("type").trim()
                    val text = obj.optString("text")
                    val src = obj.optString("src").trim()
                    if (type.isNotEmpty() && (text.isNotEmpty() || src.isNotEmpty())) {
                        add(ReaderBlock(type = type, text = text, src = src))
                    }
                }
            }
        }
        if (blocks.isEmpty()) {
            return ReaderModeState(visible = false, errorMessage = "当前页面正文内容较少")
        }
        val prevUrl = root.optString("prevUrl").trim()
        val prevLabel = root.optString("prevLabel").trim()
        val nextUrl = root.optString("nextUrl").trim()
        val nextLabel = root.optString("nextLabel").trim()
        val tocUrl = root.optString("tocUrl").trim()
        val headingChapters = if (tocUrl.isBlank()) {
            val h2List = blocks.mapIndexedNotNull { idx, block ->
                if (block.type == "h2" && block.text.isNotBlank()) idx to block.text else null
            }
            if (h2List.size >= 2) {
                h2List.mapIndexed { chapterIdx, (blockIdx, title) ->
                    ReaderChapterItem(
                        index = chapterIdx,
                        title = title,
                        anchorBlockIndex = blockIdx,
                    )
                }
            } else {
                emptyList()
            }
        } else {
            emptyList()
        }
        return ReaderModeState(
            visible = true,
            loading = false,
            title = root.optString("title").trim().ifBlank { sourceUrl },
            byline = root.optString("byline").trim(),
            siteName = root.optString("siteName").trim(),
            sourceUrl = sourceUrl,
            blocks = blocks,
            chapters = headingChapters,
            prevUrl = prevUrl,
            prevLabel = prevLabel,
            nextUrl = nextUrl,
            nextLabel = nextLabel,
            tocUrl = tocUrl,
            matchedRuleName = root.optString("matchedRuleName").trim(),
            errorMessage = null,
        )
    }

    fun probeReadablePage(tabId: String) {
        val tab = tabContexts[tabId] ?: return
        val probeUrl = tab.currentPageUrl
        if (!probeUrl.startsWith("http://", ignoreCase = true) && !probeUrl.startsWith("https://", ignoreCase = true)) {
            return
        }
        val runJs = Runnable {
            if (!tabContexts.containsKey(tabId)) return@Runnable
            val curUrl = tab.currentPageUrl
            if (!curUrl.startsWith("http://", ignoreCase = true) && !curUrl.startsWith("https://", ignoreCase = true)) {
                return@Runnable
            }
            runCatching {
                tab.webView.evaluateJavascript(READABLE_PAGE_PROBE_JS) { evalResult ->
                    if (!tabContexts.containsKey(tabId) || tab.currentPageUrl != curUrl) return@evaluateJavascript
                    val innerJson = runCatching {
                        org.json.JSONTokener(evalResult).nextValue() as? String
                    }.getOrNull() ?: return@evaluateJavascript
                    val obj = runCatching { JSONObject(innerJson) }.getOrNull() ?: return@evaluateJavascript
                    if (!obj.optBoolean("readable", false)) return@evaluateJavascript
                    val title = obj.optString("title").trim().ifBlank { tab.currentPageTitle }.ifBlank { curUrl }
                    val isNovel = obj.optBoolean("isNovel", false)
                    val hasNext = obj.optBoolean("hasNext", false)
                    callbacks.onReadablePageDetected(
                        tabId = tabId,
                        url = curUrl,
                        title = title,
                        isNovel = isNovel,
                        hasNextChapter = hasNext,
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

    fun setElementPickerActive(tabId: String, active: Boolean) {
        val tab = tabContexts[tabId] ?: return
        val qNonce = JSONObject.quote(tab.bridgeNonce)
        val pickerSource = elementPickerScript
        val js = if (active) {
            if (pickerSource.isBlank()) return
            "$pickerSource\n;(function(){if(typeof window.__zbStartElementPicker==='function')window.__zbStartElementPicker($qNonce);})();"
        } else {
            "(function(){if(typeof window.__zbPickerExit==='function')window.__zbPickerExit($qNonce);})();"
        }
        mainHandler.post {
            if (tabContexts.containsKey(tabId)) {
                runCatching { tab.webView.evaluateJavascript(js, null) }
            }
        }
    }

    fun expandElementPickerParent(tabId: String) {
        val tab = tabContexts[tabId] ?: return
        val qNonce = JSONObject.quote(tab.bridgeNonce)
        val js = "(function(){if(typeof window.__zbPickerExpandParent==='function')window.__zbPickerExpandParent($qNonce);})();"
        mainHandler.post {
            if (tabContexts.containsKey(tabId)) {
                runCatching { tab.webView.evaluateJavascript(js, null) }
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

    private inner class HostJsBridge(private val tab: TabContext) {
        @JavascriptInterface
        fun postMessage(rawJson: String) {
            if (rawJson.isBlank() || rawJson.length > 768 * 1024 || !tabContexts.containsKey(tab.tabId)) return
            runCatching {
                val root = JSONObject(rawJson)
                val dataObj = root.optJSONObject("data")
                val isMainFrame = if (root.has("isTopFrame")) {
                    root.optBoolean("isTopFrame", true)
                } else {
                    dataObj?.optBoolean("isTopFrame", true) ?: true
                }
                val candidateUrl = dataObj?.let { d ->
                    d.optString("origin").trim()
                        .ifEmpty { d.optString("playerUrl").trim() }
                        .ifEmpty { d.optString("pageUrl").trim() }
                }.orEmpty()
                val candidateOrigin = MediaSniffRules.extractOriginOrEmpty(candidateUrl)
                val sourceOrigin = if (candidateOrigin.isNotEmpty() && isAllowedBridgeOrigin(candidateOrigin, tab.currentPageUrl)) {
                    candidateOrigin
                } else {
                    MediaSniffRules.extractOriginOrEmpty(tab.currentPageUrl)
                }
                handleHostMessage(tab, rawJson, isMainFrame, sourceOrigin)
            }
        }

        @JavascriptInterface
        fun getPrivacyConfig(token: String): String {
            return if (token == tab.bridgeNonce && tabContexts.containsKey(tab.tabId)) privacyConfigJson else ""
        }

        @JavascriptInterface
        fun getInitScriptlet(url: String, token: String): String {
            return if (token == tab.bridgeNonce && tabContexts.containsKey(tab.tabId)) resolveScriptletForUrl(url) else ""
        }

        @JavascriptInterface
        fun requestScriptletFallback(url: String, token: String) {
            if (token != tab.bridgeNonce || !tabContexts.containsKey(tab.tabId)) return
            val expectedHost = AdBlockFilter.extractHost(url)
            if (expectedHost.isBlank()) return
            val script = resolveScriptletForUrl(url)
            if (script.isEmpty()) return
            mainHandler.post {
                if (tabContexts.containsKey(tab.tabId) &&
                    tab.currentPageHost.equals(expectedHost, ignoreCase = true)
                ) {
                    runCatching { tab.webView.evaluateJavascript(script, null) }
                }
            }
        }

        @JavascriptInterface
        fun getUserScripts(url: String, stage: String, token: String): String {
            if (token != tab.bridgeNonce || !tabContexts.containsKey(tab.tabId)) return ""
            return resolveUserScriptsForStage(url, stage, tab.bridgeNonce)
        }

        @JavascriptInterface
        fun requestUserScriptFallback(url: String, stage: String, token: String) {
            if (token != tab.bridgeNonce || !tabContexts.containsKey(tab.tabId)) return
            val expectedHost = AdBlockFilter.extractHost(url)
            if (expectedHost.isBlank()) return
            val payload = resolveUserScriptsForStage(url, stage, tab.bridgeNonce)
            if (payload.isEmpty()) return
            mainHandler.post {
                if (tabContexts.containsKey(tab.tabId) &&
                    tab.currentPageHost.equals(expectedHost, ignoreCase = true)
                ) {
                    runCatching { tab.webView.evaluateJavascript(payload, null) }
                }
            }
        }

        @JavascriptInterface
        fun gmGetValue(scriptId: String, key: String, token: String): String {
            if (token != tab.bridgeNonce || !tabContexts.containsKey(tab.tabId)) return ""
            return gmGetter?.invoke(scriptId, key).orEmpty()
        }

        @JavascriptInterface
        fun gmSetValue(scriptId: String, key: String, valueJson: String, token: String) {
            if (token != tab.bridgeNonce || !tabContexts.containsKey(tab.tabId)) return
            gmSetter?.invoke(scriptId, key, valueJson)
        }

        @JavascriptInterface
        fun gmDeleteValue(scriptId: String, key: String, token: String) {
            if (token != tab.bridgeNonce || !tabContexts.containsKey(tab.tabId)) return
            gmDeleter?.invoke(scriptId, key)
        }

        @JavascriptInterface
        fun gmListValues(scriptId: String, token: String): String {
            if (token != tab.bridgeNonce || !tabContexts.containsKey(tab.tabId)) return "[]"
            return JSONArray(gmLister?.invoke(scriptId).orEmpty()).toString()
        }

        @JavascriptInterface
        fun gmXhrAbort(reqId: String, token: String) {
            if (token != tab.bridgeNonce || !tabContexts.containsKey(tab.tabId)) return
            inFlightGmXhrAborts["${tab.tabId}:$reqId"]?.set(true)
        }

        @JavascriptInterface
        fun gmXhrRequest(scriptId: String, reqId: String, detailsJson: String, token: String) {
            if (token != tab.bridgeNonce || !tabContexts.containsKey(tab.tabId)) return
            val script = userScripts.firstOrNull { it.id == scriptId && it.enabled } ?: return
            val pageUrl = tab.currentPageUrl
            if (!UserScriptEngine.matchesUrl(script, pageUrl)) return
            val abortFlag = AtomicBoolean(false)
            val abortKey = "${tab.tabId}:$reqId"
            inFlightGmXhrAborts[abortKey] = abortFlag

            submitUserScriptXhr {
                try {
                    val details = runCatching { JSONObject(detailsJson) }.getOrNull()
                    if (details == null) {
                        deliverGmXhr(tab, reqId, JSONObject().put("event", "error").put("status", 0).put("error", "请求参数无效"))
                        return@submitUserScriptXhr
                    }
                    val method = details.optString("method", "GET")
                    val targetUrl = details.optString("url").trim()
                    val anonymous = details.optBoolean("anonymous", false)
                    val responseType = details.optString("responseType").trim().lowercase()
                    val timeoutMs = details.optInt("timeout", 15_000)
                    val rawHeaders = LinkedHashMap<String, String>()
                    val headersObj = details.optJSONObject("headers")
                    if (headersObj != null) {
                        val keys = headersObj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            rawHeaders[k] = headersObj.optString(k)
                        }
                    }
                    val safeHeaders = UserScriptEngine.sanitizeXhrHeaders(rawHeaders)
                    val bodyStr = details.optString("data")
                    val bodyBytes = if (bodyStr.isNotEmpty()) bodyStr.toByteArray(Charsets.UTF_8) else null

                    CronetHttpClient.init(context)
                    val response = CronetHttpClient.executeUserScriptRequest(
                        startUrl = targetUrl,
                        method = method,
                        headers = safeHeaders,
                        bodyBytes = bodyBytes,
                        timeoutMs = timeoutMs,
                        maxBytes = 4 * 1024 * 1024,
                        shouldAbort = { abortFlag.get() || !tabContexts.containsKey(tab.tabId) },
                        validateHopUrl = { hopUrl ->
                            val (allowed, reason) = UserScriptEngine.isConnectAllowed(script, pageUrl, hopUrl)
                            if (!allowed) {
                                return@executeUserScriptRequest reason
                            }
                            val hopHost = UserScriptEngine.extractHost(hopUrl)
                            val dnsBlock = runCatching {
                                val addrs = InetAddress.getAllByName(hopHost)
                                if (addrs.any {
                                        it.isLoopbackAddress ||
                                            it.isSiteLocalAddress ||
                                            it.isLinkLocalAddress ||
                                            it.isAnyLocalAddress ||
                                            it.isMulticastAddress ||
                                            UserScriptEngine.isPrivateOrLoopbackHost(it.hostAddress.orEmpty())
                                    }
                                ) {
                                    "出于安全考虑，域名 $hopHost 解析到内网地址，已拦截"
                                } else null
                            }.getOrNull()
                            dnsBlock
                        },
                        cookieForUrl = { hopUrl ->
                            if (anonymous) {
                                ""
                            } else {
                                runCatching { cookieManagerFor(tab.webView, tab.isIncognito).getCookie(hopUrl).orEmpty() }
                                    .getOrDefault("")
                            }
                        },
                    )

                    val payload = JSONObject().apply {
                        put("status", response.statusCode)
                        put("statusText", response.statusText)
                        put("finalUrl", response.finalUrl)
                        put("responseHeaders", response.responseHeadersRaw)
                        put("contentType", response.contentType)
                        when {
                            response.aborted -> {
                                put("event", "abort")
                                put("error", response.errorMessage.orEmpty())
                            }
                            response.timedOut -> {
                                put("event", "timeout")
                                put("error", response.errorMessage ?: "请求超时")
                            }
                            response.errorMessage != null -> {
                                put("event", "error")
                                put("error", response.errorMessage)
                            }
                            else -> {
                                put("event", "load")
                                if (responseType == "arraybuffer" || responseType == "blob") {
                                    put("bodyBase64", Base64.encodeToString(response.bodyBytes, Base64.NO_WRAP))
                                    put("responseText", "")
                                } else {
                                    val charset = extractCharset(response.contentType) ?: Charsets.UTF_8
                                    put("responseText", String(response.bodyBytes, charset))
                                }
                            }
                        }
                    }
                    if (response.errorMessage != null && !response.aborted) {
                        callbacks.onUserScriptLog(
                            scriptId = script.id,
                            scriptName = script.name,
                            level = "ERROR",
                            message = "GM_xmlhttpRequest 失败 ($targetUrl): ${response.errorMessage}",
                            pageUrl = pageUrl,
                        )
                    }
                    deliverGmXhr(tab, reqId, payload)
                } catch (e: Exception) {
                    val errMsg = e.message ?: "未知网络错误"
                    callbacks.onUserScriptLog(
                        scriptId = script.id,
                        scriptName = script.name,
                        level = "ERROR",
                        message = "GM_xmlhttpRequest 异常: $errMsg",
                        pageUrl = pageUrl,
                    )
                    deliverGmXhr(tab, reqId, JSONObject().put("event", "error").put("status", 0).put("error", errMsg))
                } finally {
                    inFlightGmXhrAborts.remove(abortKey)
                }
            }
        }

        @JavascriptInterface
        fun gmSetClipboard(scriptId: String, text: String, token: String) {
            if (token != tab.bridgeNonce || !tabContexts.containsKey(tab.tabId)) return
            if (userScripts.none { it.id == scriptId && it.enabled }) return
            val clipped = text.take(262_144)
            mainHandler.post {
                runCatching {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("userscript", clipped))
                }
            }
        }

        @JavascriptInterface
        fun gmOpenInTab(scriptId: String, url: String, active: Boolean, token: String) {
            if (token != tab.bridgeNonce || !tabContexts.containsKey(tab.tabId)) return
            if (userScripts.none { it.id == scriptId && it.enabled }) return
            val clean = url.trim()
            if (!clean.startsWith("http://", ignoreCase = true) && !clean.startsWith("https://", ignoreCase = true)) return
            mainHandler.post {
                if (tabContexts.containsKey(tab.tabId)) {
                    callbacks.onOpenNewTabRequested(clean, tab.isIncognito)
                }
            }
        }

        @JavascriptInterface
        fun gmNotify(scriptId: String, title: String, text: String, token: String) {
            if (token != tab.bridgeNonce || !tabContexts.containsKey(tab.tabId)) return
            val script = userScripts.firstOrNull { it.id == scriptId && it.enabled } ?: return
            val now = System.currentTimeMillis()
            val prev = gmNotifyLastMs[scriptId] ?: 0L
            if (now - prev < 1_500L) return
            gmNotifyLastMs[scriptId] = now
            val safeTitle = title.trim().ifBlank { script.name }.take(80)
            val safeText = text.trim().take(240)
            if (safeText.isEmpty()) return
            mainHandler.post {
                callbacks.onUserScriptNotification(script.name, safeTitle, safeText)
            }
        }

        @JavascriptInterface
        fun gmRegisterMenuCommand(scriptId: String, cmdId: String, caption: String, token: String) {
            if (token != tab.bridgeNonce || !tabContexts.containsKey(tab.tabId)) return
            val script = userScripts.firstOrNull { it.id == scriptId && it.enabled } ?: return
            val safeCaption = caption.trim().take(80)
            if (safeCaption.isEmpty()) return
            val snapshot = synchronized(tab.menuCommands) {
                if (tab.menuCommands.size >= 40 && !tab.menuCommands.containsKey("$scriptId:$cmdId")) {
                    return@synchronized tab.menuCommands.values.toList()
                }
                tab.menuCommands["$scriptId:$cmdId"] = UserScriptMenuCommand(
                    tabId = tab.tabId,
                    scriptId = script.id,
                    scriptName = script.name,
                    commandId = cmdId,
                    caption = safeCaption,
                )
                tab.menuCommands.values.toList()
            }
            mainHandler.post {
                if (tabContexts.containsKey(tab.tabId)) {
                    callbacks.onUserScriptMenuCommandsChanged(tab.tabId, snapshot)
                }
            }
        }

        @JavascriptInterface
        fun gmUnregisterMenuCommand(scriptId: String, cmdId: String, token: String) {
            if (token != tab.bridgeNonce || !tabContexts.containsKey(tab.tabId)) return
            val snapshot = synchronized(tab.menuCommands) {
                tab.menuCommands.remove("$scriptId:$cmdId") ?: return@synchronized null
                tab.menuCommands.values.toList()
            } ?: return
            mainHandler.post {
                if (tabContexts.containsKey(tab.tabId)) {
                    callbacks.onUserScriptMenuCommandsChanged(tab.tabId, snapshot)
                }
            }
        }

        @JavascriptInterface
        fun gmReportLog(scriptId: String, level: String, message: String, pageUrl: String, token: String) {
            if (token != tab.bridgeNonce || !tabContexts.containsKey(tab.tabId)) return
            val script = userScripts.firstOrNull { it.id == scriptId } ?: return
            val safeLevel = when (level.trim().uppercase()) {
                "ERROR" -> "ERROR"
                "WARN", "WARNING" -> "WARN"
                else -> "INFO"
            }
            val safeMsg = message.trim().take(600)
            if (safeMsg.isEmpty()) return
            mainHandler.post {
                callbacks.onUserScriptLog(script.id, script.name, safeLevel, safeMsg, pageUrl.take(300))
            }
        }
    }

    private fun deliverGmXhr(tab: TabContext, reqId: String, payload: JSONObject) {
        val qReqId = JSONObject.quote(reqId)
        val qNonce = JSONObject.quote(tab.bridgeNonce)
        val js = "(function(){try{if(typeof window.__zbUsXhrDeliver==='function'){window.__zbUsXhrDeliver($qReqId,${payload},$qNonce);}}catch(_){}})();"
        mainHandler.post {
            if (tabContexts.containsKey(tab.tabId)) {
                runCatching { tab.webView.evaluateJavascript(js, null) }
            }
        }
    }

    private fun extractCharset(contentType: String): Charset? {
        val match = Regex("""charset\s*=\s*["']?([A-Za-z0-9._-]+)""", RegexOption.IGNORE_CASE).find(contentType)
            ?: return null
        return runCatching { Charset.forName(match.groupValues[1].trim()) }.getOrNull()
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

        internal fun sanitizeWebViewTitle(rawTitle: String?, pageUrl: String): String {
            val clean = rawTitle?.trim().orEmpty()
            if (clean.isEmpty()) return ""
            if (!pageUrl.equals("about:blank", ignoreCase = true) && (
                    clean.equals("about:blank", ignoreCase = true) ||
                        clean.startsWith("about:", ignoreCase = true) ||
                        clean.startsWith("chrome-error://", ignoreCase = true)
                    )
            ) {
                return ""
            }
            return clean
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
        private val READABLE_PAGE_PROBE_JS = """
            (function(){
              try{
                var href=String((window.location&&window.location.href)||'');
                var host=String((window.location&&window.location.hostname)||'').toLowerCase();
                var path=String((window.location&&window.location.pathname)||'/');
                if(!/^https?:\/\//i.test(href))return JSON.stringify({readable:false});
                if(/^(?:www\.)?(?:google|bing|baidu|duckduckgo|sogou|so|youtube|m\.youtube|bilibili|douyin|tiktok|v\.qq|iqiyi|youku|github)\./i.test(host))return JSON.stringify({readable:false});
                if(document.querySelector('video')&&!/\b(?:content|chapter|read)\b/i.test(path))return JSON.stringify({readable:false});
                var hasNext=false,isNovel=false;
                var links=document.querySelectorAll('a[href]');
                for(var i=0;i<links.length&&i<300;i++){
                  var t=String(links[i].innerText||links[i].textContent||'').replace(/\s+/g,' ').trim();
                  if(/^(?:下一章|下一节|下一回|后一章|下一篇|next\s*chapter)$/i.test(t)){hasNext=true;isNovel=true;break;}
                  if(/^(?:上一章|上一节|上一回|章节目录|目录|返回目录)$/i.test(t)){isNovel=true;}
                }
                var root=document.querySelector('#content,#chaptercontent,#BookText,#nr,#nr1,.read-content,.content_read,.txtnav,.showtxt,article,main [role="main"],.article-content,.post-content,.entry-content,#js_content,#article_content');
                var textLen=0;
                if(root){
                  textLen=String(root.innerText||root.textContent||'').replace(/\s+/g,' ').trim().length;
                }else if(isNovel){
                  textLen=String((document.body&&document.body.innerText)||'').replace(/\s+/g,' ').trim().length;
                }
                if(!isNovel&&(!path||path==='/'))return JSON.stringify({readable:false});
                var ok=(isNovel&&textLen>=220)||(!isNovel&&textLen>=520);
                if(!ok)return JSON.stringify({readable:false});
                var h1=document.querySelector('h1');
                var title=(h1&&h1.innerText?h1.innerText.trim():'')||String(document.title||'').trim();
                return JSON.stringify({readable:true,isNovel:isNovel,hasNext:hasNext,title:title});
              }catch(_){return JSON.stringify({readable:false});}
            })();
        """.trimIndent()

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
