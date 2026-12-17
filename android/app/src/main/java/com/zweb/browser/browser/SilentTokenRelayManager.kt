package com.zweb.browser.browser

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.zweb.browser.network.CronetHttpClient
import java.net.URI
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.json.JSONObject

/**
 * Multi-tier background token relay coordinator used when a download hits HTTP 401/403:
 * - L2: lightweight Cronet master manifest/redirect re-fetch (zero WebView overhead).
 * - L3: offscreen WebView fallback (reuses default session cookies/storage for normal tabs,
 *       isolated profile only for incognito tabs).
 */
object SilentTokenRelayManager {
    private val relayMutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * L2: Re-fetches the stream/master URL via Cronet to pick up HTTP redirect tokens
     * or refreshed variant URLs inside a master `#EXTM3U` without spawning a WebView.
     */
    fun tryRefreshViaManifestFetch(
        streamUrl: String,
        referer: String = "",
        userAgent: String = "",
        cookie: String = "",
    ): String? {
        if (!streamUrl.startsWith("http://", ignoreCase = true) &&
            !streamUrl.startsWith("https://", ignoreCase = true)
        ) {
            return null
        }
        return runCatching {
            val fetched = CronetHttpClient.fetchBytesWithFinalUrl(
                startUrl = streamUrl,
                referer = referer,
                userAgent = userAgent,
                cookie = cookie,
                timeoutMs = 8_000,
                maxBytes = 1024 * 1024,
            )
            val finalUrl = fetched.finalUrl.trim()
            if (finalUrl.isNotEmpty() && finalUrl != streamUrl) {
                return@runCatching finalUrl
            }
            val body = String(fetched.bytes, StandardCharsets.UTF_8)
            if (body.trimStart().startsWith("#EXTM3U") && body.contains("#EXT-X-STREAM-INF")) {
                val baseUri = URI(finalUrl.ifBlank { streamUrl })
                val candidate = body.lineSequence()
                    .map { it.trim() }
                    .firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
                    ?.let { raw -> runCatching { baseUri.resolve(raw).toString() }.getOrNull() }
                if (!candidate.isNullOrBlank() && candidate != streamUrl) {
                    return@runCatching candidate
                }
            }
            null
        }.getOrNull()
    }

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun fetchFreshStreamUrl(
        context: Context,
        pageUrl: String,
        preferHls: Boolean = true,
        userAgent: String = "",
        cookie: String = "",
        isIncognito: Boolean = false,
    ): String? = relayMutex.withLock {
        if (pageUrl.isBlank() || pageUrl == "about:blank") return@withLock null
        val appContext = context.applicationContext
        val cacheBustedUrl = appendCacheBuster(pageUrl)
        val pageHost = Uri.parse(cacheBustedUrl).host.orEmpty()

        val scripts = listOf(
            "scripts/page_sniffer_core.js",
            "scripts/token_session_sniffer.js",
            "scripts/media_sniffer.js",
            "scripts/token_lease_adapter.js",
            "scripts/site_token_adapters.js",
        ).mapNotNull { path ->
            runCatching { appContext.assets.open(path).bufferedReader().use { it.readText() } }.getOrNull()
        }
        val combinedScript = scripts.joinToString(";\n")

        val resultDeferred = CompletableDeferred<String?>()
        var fallbackMp4Url: String? = null
        var relayWebView: WebView? = null
        var relayProfileName: String? = null

        try {
            withContext(Dispatchers.Main) {
                val wv = WebView(appContext)
                relayWebView = wv
                if (isIncognito && WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                    val tempProfile = "kino_relay_${System.nanoTime()}"
                    runCatching {
                        WebViewCompat.setProfile(wv, tempProfile)
                        relayProfileName = tempProfile
                    }
                }
                wv.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    mediaPlaybackRequiresUserGesture = false
                    allowFileAccess = false
                    allowContentAccess = false
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    if (userAgent.isNotBlank()) {
                        userAgentString = userAgent
                    }
                }
                val cm: CookieManager = relayProfileName?.let { profileName ->
                    runCatching { ProfileStore.getInstance().getOrCreateProfile(profileName).cookieManager }.getOrNull()
                } ?: CookieManager.getInstance()
                cm.setAcceptCookie(true)
                cm.setAcceptThirdPartyCookies(wv, true)
                if (cookie.isNotBlank() && (isIncognito || cm.getCookie(pageUrl).isNullOrBlank())) {
                    cookie.split(';').forEach { part ->
                        val item = part.trim()
                        if (item.isNotEmpty()) {
                            runCatching { cm.setCookie(pageUrl, item) }
                        }
                    }
                }

                fun isAllowedRelayHttpUrl(candidate: String): Boolean {
                    val trimmed = candidate.trim()
                    if (trimmed.isEmpty() || trimmed.length > 4096) return false
                    val lower = trimmed.lowercase()
                    return lower.startsWith("http://") || lower.startsWith("https://")
                }

                fun completeIfMatched(candidateUrl: String) {
                    if (resultDeferred.isCompleted || !isAllowedRelayHttpUrl(candidateUrl)) return
                    val lower = candidateUrl.lowercase()
                    val isMedia = lower.contains(".m3u8") || lower.contains(".mpd") || lower.contains(".mp4")
                    if (!isMedia) return
                    if (preferHls && lower.contains(".mp4") && !lower.contains(".m3u8")) {
                        if (fallbackMp4Url == null) fallbackMp4Url = candidateUrl
                        return
                    }
                    resultDeferred.complete(candidateUrl)
                }

                if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                    WebViewCompat.addWebMessageListener(
                        wv,
                        "__zbHostBridge",
                        setOf("*"),
                    ) { _, message, sourceOrigin, isMainFrame, _ ->
                        val raw = message.data ?: return@addWebMessageListener
                        runCatching {
                            val root = JSONObject(raw)
                            when (root.optString("type")) {
                                "media" -> completeIfMatched(root.optJSONObject("data")?.optString("url").orEmpty())
                                "tokenUpdated" -> {
                                    val originOk = MediaSniffRules.isSameOrigin(sourceOrigin.toString(), cacheBustedUrl)
                                    val url = root.optJSONObject("data")?.optString("streamUrl").orEmpty().trim()
                                    if (isMainFrame && originOk && isAllowedRelayHttpUrl(url) && !resultDeferred.isCompleted) {
                                        resultDeferred.complete(url)
                                    }
                                }
                            }
                        }
                    }
                } else {
                    wv.addJavascriptInterface(
                        object {
                            @JavascriptInterface
                            fun onMediaDetected(payloadJson: String) {
                                runCatching {
                                    val obj = json.parseToJsonElement(payloadJson).jsonObject
                                    val url = obj["url"]?.jsonPrimitive?.content.orEmpty()
                                    completeIfMatched(url)
                                }
                            }

                            @JavascriptInterface
                            fun onSubtitlesDetected(payloadJson: String) = Unit

                            @JavascriptInterface
                            fun onActiveVideoState(payloadJson: String) = Unit
                        },
                        "ZBrowserBridge",
                    )

                    wv.addJavascriptInterface(
                        object {
                            @JavascriptInterface
                            fun onTokenUpdated(payloadJson: String) {
                                runCatching {
                                    val obj = json.parseToJsonElement(payloadJson).jsonObject
                                    val url = obj["streamUrl"]?.jsonPrimitive?.content.orEmpty().trim()
                                    if (isAllowedRelayHttpUrl(url) && !resultDeferred.isCompleted) {
                                        resultDeferred.complete(url)
                                    }
                                }
                            }

                            @JavascriptInterface
                            fun onTokenError(payloadJson: String) = Unit
                        },
                        "ZBrowserAuth",
                    )
                }

                if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) && combinedScript.isNotBlank()) {
                    WebViewCompat.addDocumentStartJavaScript(wv, combinedScript, setOf("*"))
                }

                wv.webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest?,
                    ): WebResourceResponse? {
                        val reqUrl = request?.url?.toString().orEmpty()
                        if (request?.isForMainFrame != true &&
                            AdBlockFilter.matchesAdRule(
                                reqUrl,
                                pageHost,
                                emptyList(),
                                pageUrl,
                                AdBlockFilter.inferRequestType(reqUrl, request?.requestHeaders),
                            )
                        ) {
                            return WebResourceResponse("text/plain", "utf-8", "".byteInputStream())
                        }
                        completeIfMatched(reqUrl)
                        return super.shouldInterceptRequest(view, request)
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        if (view != null && !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) && combinedScript.isNotBlank()) {
                            view.evaluateJavascript(combinedScript, null)
                        }
                    }
                }

                wv.loadUrl(cacheBustedUrl)
            }

            withTimeoutOrNull(18_000L) {
                resultDeferred.await()
            } ?: fallbackMp4Url
        } finally {
            withContext(Dispatchers.Main) {
                relayWebView?.apply {
                    stopLoading()
                    loadUrl("about:blank")
                    destroy()
                }
                relayProfileName?.let { profileName ->
                    runCatching {
                        val store = ProfileStore.getInstance()
                        if (!store.deleteProfile(profileName)) {
                            store.getProfile(profileName)?.let { p ->
                                p.cookieManager.removeAllCookies(null)
                                p.cookieManager.flush()
                                p.webStorage.deleteAllData()
                            }
                        }
                    }
                }
            }
        }
    }

    private fun appendCacheBuster(rawUrl: String): String {
        val ts = System.currentTimeMillis()
        val hashIdx = rawUrl.indexOf('#')
        val base = if (hashIdx >= 0) rawUrl.substring(0, hashIdx) else rawUrl
        val fragment = if (hashIdx >= 0) rawUrl.substring(hashIdx) else ""
        val sep = if (base.contains("?")) "&" else "?"
        return "$base${sep}_t=$ts$fragment"
    }
}
