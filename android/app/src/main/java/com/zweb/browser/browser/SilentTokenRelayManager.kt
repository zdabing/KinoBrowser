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
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.zweb.browser.bridge.CoreBridge
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Headless offscreen WebView coordinator used when a background download hits HTTP 401/403
 * (short-lived token expired). Reloads the page silently, captures a fresh signed media URL,
 * and hands it back to Rust DownloadEngine::apply_relay_url.
 */
object SilentTokenRelayManager {
    private val relayMutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun fetchFreshStreamUrl(
        context: Context,
        pageUrl: String,
        preferHls: Boolean = true,
    ): String? = relayMutex.withLock {
        if (pageUrl.isBlank() || pageUrl == "about:blank") return@withLock null
        val appContext = context.applicationContext
        val cacheBustedUrl = appendCacheBuster(pageUrl)
        val pageHost = Uri.parse(cacheBustedUrl).host.orEmpty()

        val scripts = listOf(
            "scripts/media_sniffer.js",
            "scripts/token_lease_adapter.js",
            "scripts/site_token_adapters.js",
        ).mapNotNull { path ->
            runCatching { appContext.assets.open(path).bufferedReader().use { it.readText() } }.getOrNull()
        }

        val resultDeferred = CompletableDeferred<String?>()
        var relayWebView: WebView? = null

        try {
            withContext(Dispatchers.Main) {
                val wv = WebView(appContext)
                relayWebView = wv
                wv.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    mediaPlaybackRequiresUserGesture = false
                    mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                }
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)

                fun completeIfMatched(candidateUrl: String) {
                    if (resultDeferred.isCompleted || candidateUrl.isBlank()) return
                    val lower = candidateUrl.lowercase()
                    val isMedia = lower.contains(".m3u8") || lower.contains(".mpd") || lower.contains(".mp4")
                    if (!isMedia) return
                    if (preferHls && lower.contains(".mp4") && !lower.contains(".m3u8")) {
                        // Prefer .m3u8 if available, otherwise accept .mp4
                        return
                    }
                    resultDeferred.complete(candidateUrl)
                }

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
                                val url = obj["streamUrl"]?.jsonPrimitive?.content.orEmpty()
                                if (url.isNotBlank() && !resultDeferred.isCompleted) {
                                    resultDeferred.complete(url)
                                }
                            }
                        }

                        @JavascriptInterface
                        fun onTokenError(payloadJson: String) = Unit
                    },
                    "ZBrowserAuth",
                )

                if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                    scripts.forEach { WebViewCompat.addDocumentStartJavaScript(wv, it, setOf("*")) }
                }

                wv.webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest?,
                    ): WebResourceResponse? {
                        val reqUrl = request?.url?.toString().orEmpty()
                        if (CoreBridge.isAdBlocked(reqUrl, pageHost)) {
                            return WebResourceResponse("text/plain", "utf-8", "".byteInputStream())
                        }
                        completeIfMatched(reqUrl)
                        return super.shouldInterceptRequest(view, request)
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        if (view != null && !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                            scripts.forEach { view.evaluateJavascript(it, null) }
                        }
                    }
                }

                wv.loadUrl(cacheBustedUrl)
            }

            withTimeoutOrNull(25_000L) {
                resultDeferred.await()
            }
        } finally {
            withContext(Dispatchers.Main) {
                relayWebView?.apply {
                    stopLoading()
                    loadUrl("about:blank")
                    destroy()
                }
            }
        }
    }

    private fun appendCacheBuster(rawUrl: String): String {
        val ts = System.currentTimeMillis()
        val sep = if (rawUrl.contains("?")) "&" else "?"
        return "$rawUrl${sep}_t=$ts"
    }
}
