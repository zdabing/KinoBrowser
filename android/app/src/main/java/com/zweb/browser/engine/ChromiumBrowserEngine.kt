package com.zweb.browser.engine

import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import com.zweb.browser.browser.SnifferCallbacks
import com.zweb.browser.browser.ZWebViewController
import com.zweb.browser.model.PageTranslateMode
import com.zweb.browser.model.PrivacyShieldConfig
import com.zweb.browser.model.TranslateTargetLang
import com.zweb.browser.network.CronetHttpClient
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

object BrowserEngineFactory : EngineCreateBridge {
    override fun create(
        context: Context,
        callbacks: SnifferCallbacks,
    ): BrowserEngineAdapter = ChromiumBrowserEngine(context.applicationContext, callbacks)
}

class ChromiumBrowserEngine(
    private val appContext: Context,
    callbacks: SnifferCallbacks,
) : BrowserEngineAdapter {

    override val engineName: String
        get() {
            val webViewVer = runCatching {
                WebViewCompat.getCurrentWebViewPackage(appContext)?.versionName?.substringBefore('.')
            }.getOrNull()
            val chromiumLabel = if (!webViewVer.isNullOrBlank()) "Chromium $webViewVer" else "Chromium WebKit"
            return "$chromiumLabel · ${CronetHttpClient.versionLabel}"
        }

    private data class TabCallbacks(
        var onScrollDelta: (Int) -> Unit,
        var onPullProgress: (Float, Boolean) -> Unit,
        var onPullRefreshTriggered: () -> Unit,
    )

    private class PullAwareWebView(
        context: Context,
        private val onScrolledOutOfTopPull: () -> Unit,
    ) : WebView(context) {
        override fun onOverScrolled(scrollX: Int, scrollY: Int, clampedX: Boolean, clampedY: Boolean) {
            super.onOverScrolled(scrollX, scrollY, clampedX, clampedY)
            if (scrollY > 0 || !clampedY) {
                onScrolledOutOfTopPull()
            }
        }
    }

    private val controller = ZWebViewController(appContext, callbacks)
    private val webViews = ConcurrentHashMap<String, WebView>()
    private val tabCallbacks = ConcurrentHashMap<String, TabCallbacks>()
    private val pendingUrls = ConcurrentHashMap<String, String>()
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile
    private var currentActiveTabId: String? = null

    override fun createBrowserSurfaceView(
        context: Context,
        tabId: String,
        isIncognito: Boolean,
        onScrollDelta: (Int) -> Unit,
        onPullProgress: (Float, Boolean) -> Unit,
        onPullRefreshTriggered: () -> Unit,
    ): View {
        val cbHolder = tabCallbacks.getOrPut(tabId) {
            TabCallbacks(onScrollDelta, onPullProgress, onPullRefreshTriggered)
        }.also {
            it.onScrollDelta = onScrollDelta
            it.onPullProgress = onPullProgress
            it.onPullRefreshTriggered = onPullRefreshTriggered
        }

        val wv = webViews.getOrPut(tabId) {
            val density = context.resources.displayMetrics.density
            val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat().coerceAtLeast(16f * density)
            val triggerPx = 110f * density
            val topEdgeExclusionPx = 28f * density
            var downX = 0f
            var downY = 0f
            var pullEligible = false
            var pullActive = false
            var lastPullProgress = 0f
            var lastEmittedProgress = 0f

            fun cancelActivePull() {
                if (pullActive) {
                    cbHolder.onPullProgress(0f, false)
                }
                pullEligible = false
                pullActive = false
                lastPullProgress = 0f
                lastEmittedProgress = 0f
            }

            PullAwareWebView(context) { cancelActivePull() }.apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                controller.configureWebView(tabId, this, isIncognito)
                setOnScrollChangeListener { _, _, scrollY, _, oldScrollY ->
                    if (scrollY > 4) cancelActivePull()
                    cbHolder.onScrollDelta(scrollY - oldScrollY)
                }

                setOnTouchListener { view, ev ->
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            downX = ev.x
                            downY = ev.y
                            pullEligible = view.scrollY <= 2 &&
                                url != "about:blank" &&
                                ev.pointerCount == 1 &&
                                downY > topEdgeExclusionPx
                            pullActive = false
                            lastPullProgress = 0f
                            lastEmittedProgress = 0f
                        }
                        MotionEvent.ACTION_POINTER_DOWN -> {
                            cancelActivePull()
                        }
                        MotionEvent.ACTION_MOVE -> {
                            if (ev.pointerCount > 1 || view.scrollY > 4) {
                                cancelActivePull()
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
                                    if (rawPull <= 0f) {
                                        cancelActivePull()
                                    } else {
                                        val crossedReady = (damped >= 1.0f) != (lastEmittedProgress >= 1.0f)
                                        if (crossedReady || kotlin.math.abs(damped - lastEmittedProgress) >= 0.045f || lastEmittedProgress == 0f) {
                                            lastEmittedProgress = damped
                                            cbHolder.onPullProgress(damped, true)
                                        }
                                    }
                                }
                            }
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            val shouldRefresh = pullActive &&
                                ev.actionMasked == MotionEvent.ACTION_UP &&
                                lastPullProgress >= 1.0f
                            cancelActivePull()
                            if (shouldRefresh) {
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                cbHolder.onPullRefreshTriggered()
                            }
                        }
                    }
                    false
                }
            }
        }
        (wv.parent as? ViewGroup)?.removeView(wv)
        pendingUrls.remove(tabId)?.let {
            controller.notifyUrlLoading(tabId, it)
            wv.loadUrl(it)
        }
        return wv
    }

    override fun loadUrl(tabId: String, url: String) {
        val wv = webViews[tabId]
        if (wv != null) {
            controller.notifyUrlLoading(tabId, url)
            wv.loadUrl(url)
        } else {
            pendingUrls[tabId] = url
        }
    }

    override fun stopAndBlank(tabId: String) {
        webViews[tabId]?.apply {
            stopLoading()
            loadUrl("about:blank")
        }
    }

    override fun stopLoading(tabId: String) {
        webViews[tabId]?.stopLoading()
    }

    override fun reload(tabId: String) {
        webViews[tabId]?.reload()
    }

    override fun goBack(tabId: String): Boolean {
        val wv = webViews[tabId] ?: return false
        return if (wv.canGoBack()) {
            wv.goBack()
            true
        } else {
            false
        }
    }

    override fun goForward(tabId: String): Boolean {
        val wv = webViews[tabId] ?: return false
        return if (wv.canGoForward()) {
            wv.goForward()
            true
        } else {
            false
        }
    }

    override fun findInPage(tabId: String, query: String) {
        if (query.isBlank()) {
            webViews[tabId]?.clearMatches()
        } else {
            webViews[tabId]?.findAllAsync(query)
        }
    }

    override fun findNext(tabId: String, forward: Boolean) {
        webViews[tabId]?.findNext(forward)
    }

    override fun clearFindInPage(tabId: String) {
        webViews[tabId]?.clearMatches()
    }

    override fun clearBrowsingData(clearCookies: Boolean, clearCache: Boolean, onDone: () -> Unit) {
        controller.clearBrowsingData(clearCookies, clearCache, onDone)
    }

    override fun applyPrivacyConfig(config: PrivacyShieldConfig) {
        controller.applyPrivacyConfig(config)
    }

    override fun setWebDarkMode(enabled: Boolean) {
        controller.setWebDarkMode(enabled)
    }

    override fun setWebTextZoom(percent: Int) {
        controller.setWebTextZoom(percent)
    }

    override fun setDesktopModeHosts(hosts: Set<String>) {
        controller.setDesktopModeHosts(hosts)
    }

    override fun setDesktopMode(tabId: String, enabled: Boolean) {
        webViews[tabId]?.let { wv ->
            controller.setDesktopMode(wv, enabled, reloadNow = true)
        }
    }

    override fun respondJsDialog(confirm: Boolean, promptValue: String?, suppressFuture: Boolean) {
        controller.respondJsDialog(confirm, promptValue, suppressFuture)
    }

    override fun setAdBlockEnabled(enabled: Boolean) {
        controller.setAdBlockEnabled(enabled)
    }

    override fun setActiveTab(tabId: String) {
        val prevId = currentActiveTabId
        currentActiveTabId = tabId
        controller.setActiveTab(tabId)
        if (prevId != null && prevId != tabId) {
            mainHandler.post {
                webViews[prevId]?.let { prevView ->
                    com.zweb.browser.ui.TabThumbnailStore.capture(prevId, prevView)
                    prevView.onPause()
                }
                pauseActiveVideo(prevId)
                webViews[tabId]?.onResume()
            }
        } else {
            mainHandler.post {
                webViews[tabId]?.onResume()
            }
        }
    }

    override fun captureTabThumbnail(tabId: String) {
        val wv = webViews[tabId] ?: return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            com.zweb.browser.ui.TabThumbnailStore.capture(tabId, wv)
        } else {
            mainHandler.post {
                webViews[tabId]?.let { com.zweb.browser.ui.TabThumbnailStore.capture(tabId, it) }
            }
        }
    }

    override fun deliverFileChooserResult(uris: Array<Uri>?) {
        controller.deliverFileChooserResult(uris)
    }

    override fun respondHttpAuth(proceed: Boolean, user: String, pass: String) {
        controller.respondHttpAuth(proceed, user, pass)
    }

    override fun respondWebPermission(grant: Boolean) {
        controller.respondWebPermission(grant)
    }

    override fun clearSiteData(host: String, origin: String, onDone: () -> Unit) {
        controller.clearSiteData(host, origin, onDone)
    }

    override fun destroyTab(tabId: String) {
        val removed = webViews.remove(tabId)
        tabCallbacks.remove(tabId)
        pendingUrls.remove(tabId)
        if (removed != null) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                (removed.parent as? ViewGroup)?.removeView(removed)
                controller.destroyTab(tabId)
            } else {
                mainHandler.post {
                    (removed.parent as? ViewGroup)?.removeView(removed)
                    controller.destroyTab(tabId)
                }
            }
        } else {
            controller.destroyTab(tabId)
        }
    }

    override fun pauseActiveVideo(tabId: String) {
        controlActiveVideo(tabId, "pause")
    }

    override fun setFullscreenSurface(tabId: String, active: Boolean) {
        val bgColor = if (active) Color.BLACK else Color.WHITE
        mainHandler.post {
            webViews[tabId]?.setBackgroundColor(bgColor)
        }
    }

    override fun controlActiveVideo(
        tabId: String,
        action: String,
        value: Double,
        text: String,
        onDone: (() -> Unit)?,
    ) {
        val escapedText = JSONObject.quote(text)
        val escapedAction = JSONObject.quote(action)
        val escapedToken = JSONObject.quote(controller.getTabBridgeNonce(tabId))
        val js = """
            (function() {
              var cmd = { action: $escapedAction, val: $value, txt: $escapedText, __tok: $escapedToken };
              if (typeof window.__zbHandleVideoCmd === 'function') {
                window.__zbHandleVideoCmd(cmd);
              } else {
                window.postMessage({ __zbVideoCmd: cmd }, '*');
              }
            })();
        """.trimIndent()
        val wv = webViews[tabId]
        if (onDone == null) {
            wv?.evaluateJavascript(js, null)
            return
        }
        if (wv == null) {
            mainHandler.post(onDone)
            return
        }
        val fired = AtomicBoolean(false)
        val finish = Runnable {
            if (fired.compareAndSet(false, true)) {
                onDone()
            }
        }
        mainHandler.postDelayed(finish, 90L)
        wv.evaluateJavascript(js) {
            mainHandler.removeCallbacks(finish)
            finish.run()
        }
    }

    override fun exitWebFullScreen(tabId: String) {
        controller.exitWebFullScreen(tabId)
    }

    override fun allowOneShotRedirect(tabId: String, url: String) {
        controller.allowOneShotUrl(url)
        controller.notifyUrlLoading(tabId, url)
        webViews[tabId]?.loadUrl(url)
    }

    override fun triggerTokenRefresh(tabId: String) {
        val script = "if (typeof window.__zbrowserTriggerTokenRefresh === 'function') { window.__zbrowserTriggerTokenRefresh(); }"
        val invoke = Runnable {
            webViews[tabId]?.evaluateJavascript(script, null)
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            invoke.run()
        } else {
            mainHandler.post(invoke)
        }
    }

    override fun preloadAssets() {
        controller.preloadScriptAssets()
    }

    override fun hasLiveWebView(tabId: String): Boolean = webViews.containsKey(tabId)

    override fun controlPageTranslate(
        tabId: String,
        action: String,
        mode: PageTranslateMode,
        targetLang: TranslateTargetLang,
    ) {
        controller.controlPageTranslate(tabId, action, mode, targetLang)
    }

    override fun releaseAll() {
        webViews.clear()
        tabCallbacks.clear()
        pendingUrls.clear()
        controller.destroyAll()
    }
}
