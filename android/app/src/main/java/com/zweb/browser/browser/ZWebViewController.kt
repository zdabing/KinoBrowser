package com.zweb.browser.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.zweb.browser.bridge.CoreBridge
import com.zweb.browser.model.ActivePageVideoState
import com.zweb.browser.model.DetectedMedia
import com.zweb.browser.model.MediaKind
import com.zweb.browser.model.PrivacyShieldConfig
import com.zweb.browser.model.QualityOption
import com.zweb.browser.model.SubtitleOption
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.Executors
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

interface SnifferCallbacks {
    fun onPageStateChanged(url: String, title: String, progress: Int, isLoading: Boolean, canBack: Boolean, canForward: Boolean)
    fun onMediaDetected(media: DetectedMedia)
    fun onSubtitlesDetected(subtitles: List<SubtitleOption>)
    fun onActiveVideoStateChanged(state: ActivePageVideoState)
    fun onTokenUpdated(pageUrl: String, freshStreamUrl: String, expiresAtMs: Long)
    fun onWebFullScreenChanged(isFullscreen: Boolean) {}
    fun onAdBlocked(url: String) {}
    fun onPopupBlocked(blockedUrl: String) {}
    fun onPageNavigationStarted(url: String) {}
    fun onExternalRedirectRequested(sourceHost: String, targetUrl: String, isKnownAd: Boolean) {}
}

class ZWebViewController(
    private val context: Context,
    private val callbacks: SnifferCallbacks,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val probeExecutor = Executors.newFixedThreadPool(3)
    private val seenStreams = mutableSetOf<String>()
    private var desktopMode = false
    private var adBlockEnabled = true
    private val scriptAssets: List<String> by lazy {
        listOf(
            "scripts/privacy_shield.js",
            "scripts/media_sniffer.js",
            "scripts/token_lease_adapter.js",
            "scripts/site_token_adapters.js",
            "scripts/video_overlay_bridge.js",
        ).mapNotNull { path ->
            runCatching { context.assets.open(path).bufferedReader().use { it.readText() } }.getOrNull()
        }
    }

    @Volatile
    private var defaultUserAgent: String = ""

    @Volatile
    private var privacyConfig: PrivacyShieldConfig = PrivacyShieldConfig()

    private val oneShotAllowedUrls = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    fun allowOneShotUrl(url: String) {
        oneShotAllowedUrls.add(url)
    }

    @Volatile
    private var privacyConfigJson: String = "{}"

    @Volatile
    var currentPageHost: String = ""
        private set

    @Volatile
    var currentPageUrl: String = ""
        private set

    @SuppressLint("SetJavaScriptEnabled")
    fun configureWebView(webView: WebView, isIncognito: Boolean) {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = !isIncognito
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            defaultUserAgent = userAgentString.orEmpty()
        }

        CookieManager.getInstance().setAcceptCookie(!isIncognito)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, !isIncognito)

        webView.addJavascriptInterface(JsBridge(), "ZBrowserBridge")
        webView.addJavascriptInterface(AuthBridge(), "ZBrowserAuth")

        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            scriptAssets.forEach { script ->
                WebViewCompat.addDocumentStartJavaScript(webView, script, setOf("*"))
            }
        }

        var customFullscreenView: View? = null
        var customViewCallback: WebChromeClient.CustomViewCallback? = null

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                val url = view?.url ?: currentPageUrl
                val title = view?.title ?: ""
                callbacks.onPageStateChanged(
                    url = url,
                    title = title,
                    progress = newProgress,
                    isLoading = newProgress < 100,
                    canBack = view?.canGoBack() == true,
                    canForward = view?.canGoForward() == true,
                )
            }

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (view == null) return
                customViewCallback?.onCustomViewHidden()
                customViewCallback = callback
                val root = (webView.context as? Activity)?.window?.decorView as? ViewGroup
                customFullscreenView?.let { prev -> root?.removeView(prev) }
                customFullscreenView = view
                root?.addView(
                    view,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    ),
                )
                callbacks.onWebFullScreenChanged(true)
            }

            override fun onHideCustomView() {
                val root = (webView.context as? Activity)?.window?.decorView as? ViewGroup
                customFullscreenView?.let { prev -> root?.removeView(prev) }
                customFullscreenView = null
                customViewCallback?.onCustomViewHidden()
                customViewCallback = null
                callbacks.onWebFullScreenChanged(false)
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val targetUrl = request?.url?.toString() ?: return false
                if (oneShotAllowedUrls.remove(targetUrl)) {
                    return false
                }
                if (AdBlockFilter.isBlockedAppScheme(targetUrl)) {
                    callbacks.onPopupBlocked(targetUrl)
                    return true
                }
                if (AdBlockFilter.shouldPromptExternalRedirect(targetUrl, currentPageUrl, privacyConfig)) {
                    val sourceHost = AdBlockFilter.extractHost(currentPageUrl)
                    if (AdBlockFilter.isLikelyPopunderOrAd(targetUrl, sourceHost, privacyConfig.customAdRules)) {
                        callbacks.onAdBlocked(targetUrl)
                    } else {
                        callbacks.onPopupBlocked(targetUrl)
                    }
                    return true
                }
                return false
            }

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?,
            ): WebResourceResponse? {
                val reqUrl = request?.url?.toString() ?: return null
                if (adBlockEnabled && AdBlockFilter.shouldBlockAd(reqUrl, currentPageHost, privacyConfig)) {
                    callbacks.onAdBlocked(reqUrl)
                    return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                }
                if (isMediaManifestOrVideoUrl(reqUrl)) {
                    val ua = request.requestHeaders["User-Agent"] ?: view?.settings?.userAgentString.orEmpty()
                    val ref = request.requestHeaders["Referer"] ?: currentPageUrl
                    handleRawMediaUrl(
                        rawUrl = reqUrl,
                        pageUrl = currentPageUrl,
                        pageTitle = "",
                        poster = "",
                        durationSec = 0.0,
                        referer = ref,
                        userAgent = ua,
                    )
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                val safeUrl = url.orEmpty()
                currentPageUrl = safeUrl
                currentPageHost = Uri.parse(safeUrl).host.orEmpty()
                seenStreams.clear()
                callbacks.onPageNavigationStarted(safeUrl)
                callbacks.onPageStateChanged(
                    url = safeUrl,
                    title = view?.title.orEmpty(),
                    progress = 10,
                    isLoading = true,
                    canBack = view?.canGoBack() == true,
                    canForward = view?.canGoForward() == true,
                )
                if (view != null && !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                    view.evaluateJavascript("window.__zbrowserPrivacyConfig = $privacyConfigJson;", null)
                    scriptAssets.forEach { view.evaluateJavascript(it, null) }
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                val safeUrl = url ?: currentPageUrl
                currentPageUrl = safeUrl
                currentPageHost = Uri.parse(safeUrl).host.orEmpty()
                if (view != null) {
                    view.evaluateJavascript("window.__zbrowserPrivacyConfig = $privacyConfigJson;", null)
                    scriptAssets.forEach { view.evaluateJavascript(it, null) }
                }
                callbacks.onPageStateChanged(
                    url = safeUrl,
                    title = view?.title.orEmpty(),
                    progress = 100,
                    isLoading = false,
                    canBack = view?.canGoBack() == true,
                    canForward = view?.canGoForward() == true,
                )
            }
        }
    }

    fun setDesktopMode(webView: WebView, enabled: Boolean) {
        desktopMode = enabled
        webView.settings.userAgentString = if (enabled) {
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        } else {
            null
        }
        webView.reload()
    }

    fun setAdBlockEnabled(enabled: Boolean) {
        adBlockEnabled = enabled
    }

    fun applyPrivacyConfig(config: PrivacyShieldConfig) {
        privacyConfig = config
        adBlockEnabled = config.adBlockEnabled
        val hostsJson = config.exemptHosts.joinToString(",") { "\"${it.replace("\"", "")}\"" }
        privacyConfigJson =
            """{"canvasProtection":${config.canvasProtection},"webglProtection":${config.webglProtection},"audioProtection":${config.audioProtection},"fontHardwareProtection":${config.fontHardwareProtection},"webrtcGuard":${config.webrtcGuard},"exemptHosts":[$hostsJson]}"""
    }

    private fun isMediaManifestOrVideoUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains(".m3u8") ||
            lower.contains(".mpd") ||
            lower.contains(".mp4") ||
            lower.contains(".webm") ||
            lower.contains(".mov") ||
            lower.contains(".m4v") ||
            lower.contains(".flv") ||
            (lower.contains("googlevideo.com/videoplayback") && lower.contains("mime=video"))
    }

    private fun handleRawMediaUrl(
        rawUrl: String,
        pageUrl: String,
        pageTitle: String,
        poster: String,
        durationSec: Double,
        referer: String,
        userAgent: String,
    ) {
        synchronized(seenStreams) {
            if (!seenStreams.add(rawUrl)) return
        }
        val kind = when {
            rawUrl.contains(".m3u8", ignoreCase = true) -> MediaKind.HLS
            rawUrl.contains(".mpd", ignoreCase = true) -> MediaKind.DASH
            rawUrl.contains(".mp4", ignoreCase = true) -> MediaKind.MP4
            rawUrl.contains(".webm", ignoreCase = true) -> MediaKind.WEBM
            else -> MediaKind.OTHER
        }
        val cookie = runCatching { CookieManager.getInstance().getCookie(rawUrl) }.getOrNull().orEmpty()

        probeExecutor.submit {
            val variants = mutableListOf<QualityOption>()
            val subtitles = mutableListOf<SubtitleOption>()
            var resolvedDuration = durationSec

            if (kind == MediaKind.HLS) {
                runCatching {
                    val conn = (URL(rawUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 8000
                        readTimeout = 8000
                        if (referer.isNotBlank()) setRequestProperty("Referer", referer)
                        if (userAgent.isNotBlank()) setRequestProperty("User-Agent", userAgent)
                        if (cookie.isNotBlank()) setRequestProperty("Cookie", cookie)
                    }
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    conn.disconnect()
                    val parsed = CoreBridge.parsePlaylist(rawUrl, body)
                    if (parsed.totalDurationSecs > 0.0) {
                        resolvedDuration = parsed.totalDurationSecs
                    }
                    if (parsed.isMaster) {
                        parsed.variants.sortedByDescending { it.height }.forEachIndexed { idx, v ->
                            val label = if (v.height > 0) "${v.height}p" else "清晰度 ${idx + 1}"
                            val est = if (resolvedDuration > 0 && v.bandwidthBps > 0) {
                                ((v.bandwidthBps * resolvedDuration) / 8.0).toLong()
                            } else {
                                v.estimatedBytes
                            }
                            variants.add(
                                QualityOption(
                                    id = "v_$idx",
                                    label = label,
                                    url = v.url,
                                    width = v.width,
                                    height = v.height,
                                    bandwidthBps = v.bandwidthBps,
                                    codecs = v.codecs,
                                    estimatedBytes = est,
                                )
                            )
                        }
                    } else {
                        variants.add(
                            QualityOption(
                                id = "default",
                                label = "高清",
                                url = rawUrl,
                            )
                        )
                    }
                    parsed.subtitles.forEach { s ->
                        subtitles.add(
                            SubtitleOption(
                                url = s.url,
                                label = s.name,
                                lang = s.language,
                                isDefault = s.isDefault,
                            )
                        )
                    }
                }
            } else if (kind == MediaKind.DASH) {
                runCatching {
                    val conn = (URL(rawUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 8000
                        readTimeout = 8000
                        if (referer.isNotBlank()) setRequestProperty("Referer", referer)
                        if (userAgent.isNotBlank()) setRequestProperty("User-Agent", userAgent)
                        if (cookie.isNotBlank()) setRequestProperty("Cookie", cookie)
                    }
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    conn.disconnect()
                    val dash = CoreBridge.parseDash(rawUrl, body)
                    if (dash.durationSecs > 0.0) {
                        resolvedDuration = dash.durationSecs
                    }
                    val bestAudioUrl = dash.audioTracks.firstOrNull()?.url
                    dash.videoTracks.forEachIndexed { idx, v ->
                        val label = if (v.height > 0) "${v.height}p DASH" else "DASH ${idx + 1}"
                        val est = if (resolvedDuration > 0 && v.bandwidthBps > 0) {
                            ((v.bandwidthBps * resolvedDuration) / 8.0).toLong()
                        } else 0L
                        variants.add(
                            QualityOption(
                                id = "dash_$idx",
                                label = label,
                                url = v.url,
                                audioUrl = bestAudioUrl,
                                width = v.width,
                                height = v.height,
                                bandwidthBps = v.bandwidthBps,
                                codecs = v.codecs,
                                estimatedBytes = est,
                            )
                        )
                    }
                }
            }

            if (variants.isEmpty()) {
                variants.add(
                    QualityOption(
                        id = "default",
                        label = "高清",
                        url = rawUrl,
                    )
                )
            }

            callbacks.onMediaDetected(
                DetectedMedia(
                    id = UUID.randomUUID().toString(),
                    url = rawUrl,
                    kind = kind,
                    pageUrl = pageUrl.ifBlank { currentPageUrl },
                    title = pageTitle.ifBlank { "网页视频" },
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

    private inner class JsBridge {
        @JavascriptInterface
        fun onMediaDetected(payloadJson: String) {
            runCatching {
                val obj = json.parseToJsonElement(payloadJson).jsonObject
                val url = obj["url"]?.jsonPrimitive?.content.orEmpty()
                if (url.isBlank()) return
                handleRawMediaUrl(
                    rawUrl = url,
                    pageUrl = obj["pageUrl"]?.jsonPrimitive?.content.orEmpty(),
                    pageTitle = obj["pageTitle"]?.jsonPrimitive?.content.orEmpty(),
                    poster = obj["poster"]?.jsonPrimitive?.content.orEmpty(),
                    durationSec = obj["durationSec"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                    referer = obj["pageUrl"]?.jsonPrimitive?.content ?: currentPageUrl,
                    userAgent = defaultUserAgent,
                )
            }
        }

        @JavascriptInterface
        fun onSubtitlesDetected(payloadJson: String) {
            runCatching {
                val arr = json.parseToJsonElement(payloadJson).jsonArray
                val list = arr.mapNotNull { elem ->
                    val obj = elem.jsonObject
                    val url = obj["url"]?.jsonPrimitive?.content.orEmpty()
                    if (url.isBlank()) null else SubtitleOption(
                        url = url,
                        label = obj["label"]?.jsonPrimitive?.content ?: "Subtitles",
                        lang = obj["lang"]?.jsonPrimitive?.content.orEmpty(),
                        isDefault = obj["isDefault"]?.jsonPrimitive?.booleanOrNull ?: false,
                    )
                }
                if (list.isNotEmpty()) callbacks.onSubtitlesDetected(list)
            }
        }

        @JavascriptInterface
        fun onActiveVideoState(payloadJson: String) {
            runCatching {
                val obj = json.parseToJsonElement(payloadJson).jsonObject
                callbacks.onActiveVideoStateChanged(
                    ActivePageVideoState(
                        hasVideo = obj["hasVideo"]?.jsonPrimitive?.booleanOrNull ?: false,
                        playing = obj["playing"]?.jsonPrimitive?.booleanOrNull ?: false,
                        currentSrc = obj["currentSrc"]?.jsonPrimitive?.content.orEmpty(),
                        poster = obj["poster"]?.jsonPrimitive?.content.orEmpty(),
                        title = obj["title"]?.jsonPrimitive?.content.orEmpty(),
                        durationSec = obj["durationSec"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                        currentTimeSec = obj["currentTimeSec"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                        videoWidth = obj["videoWidth"]?.jsonPrimitive?.intOrNull ?: 0,
                        videoHeight = obj["videoHeight"]?.jsonPrimitive?.intOrNull ?: 0,
                        rectTop = obj["rectTop"]?.jsonPrimitive?.intOrNull ?: 0,
                        rectBottom = obj["rectBottom"]?.jsonPrimitive?.intOrNull ?: 0,
                        rectLeft = obj["rectLeft"]?.jsonPrimitive?.intOrNull ?: 0,
                        rectRight = obj["rectRight"]?.jsonPrimitive?.intOrNull ?: 0,
                    )
                )
            }
        }
    }

    private inner class AuthBridge {
        @JavascriptInterface
        fun onTokenUpdated(payloadJson: String) {
            runCatching {
                val obj = json.parseToJsonElement(payloadJson).jsonObject
                val streamUrl = obj["streamUrl"]?.jsonPrimitive?.content.orEmpty()
                val pageUrl = obj["pageUrl"]?.jsonPrimitive?.content.orEmpty()
                val expires = obj["expiresAtMs"]?.jsonPrimitive?.longOrNull ?: 0L
                if (streamUrl.isNotBlank()) {
                    callbacks.onTokenUpdated(pageUrl, streamUrl, expires)
                }
            }
        }

        @JavascriptInterface
        fun onTokenError(payloadJson: String) {
            // Logged internally for relay fallback coordination
        }
    }
}
