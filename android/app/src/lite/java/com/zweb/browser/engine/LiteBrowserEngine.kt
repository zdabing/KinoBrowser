package com.zweb.browser.engine

import android.content.Context
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebView
import com.zweb.browser.browser.SnifferCallbacks
import com.zweb.browser.browser.ZWebViewController
import com.zweb.browser.model.PrivacyShieldConfig
import java.util.concurrent.ConcurrentHashMap

object BrowserEngineFactory : EngineCreateBridge {
    override fun create(
        context: Context,
        callbacks: SnifferCallbacks,
        onPopupStateChanged: (Boolean, String) -> Unit,
    ): BrowserEngineAdapter = LiteBrowserEngine(context.applicationContext, callbacks)
}

class LiteBrowserEngine(
    private val appContext: Context,
    callbacks: SnifferCallbacks,
) : BrowserEngineAdapter {

    override val engineName: String = "System WebView (Lite)"
    override val supportsNativeExtensions: Boolean = false

    private data class LiteTabCallbacks(
        var onScrollDelta: (Int) -> Unit,
        var onPullProgress: (Float, Boolean) -> Unit,
        var onPullRefreshTriggered: () -> Unit,
    )

    private val controller = ZWebViewController(appContext, callbacks)
    private val webViews = ConcurrentHashMap<String, WebView>()
    private val tabCallbacks = ConcurrentHashMap<String, LiteTabCallbacks>()
    private val pendingUrls = ConcurrentHashMap<String, String>()

    override fun createBrowserSurfaceView(
        context: Context,
        tabId: String,
        isIncognito: Boolean,
        onScrollDelta: (Int) -> Unit,
        onPullProgress: (Float, Boolean) -> Unit,
        onPullRefreshTriggered: () -> Unit,
    ): View {
        val cbHolder = tabCallbacks.getOrPut(tabId) {
            LiteTabCallbacks(onScrollDelta, onPullProgress, onPullRefreshTriggered)
        }.also {
            it.onScrollDelta = onScrollDelta
            it.onPullProgress = onPullProgress
            it.onPullRefreshTriggered = onPullRefreshTriggered
        }

        val wv = webViews.getOrPut(tabId) {
            WebView(context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                controller.configureWebView(this, isIncognito)
                setOnScrollChangeListener { _, _, scrollY, _, oldScrollY ->
                    cbHolder.onScrollDelta(scrollY - oldScrollY)
                }
                val density = context.resources.displayMetrics.density
                val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat().coerceAtLeast(16f * density)
                val triggerPx = 110f * density
                var downX = 0f
                var downY = 0f
                var pullEligible = false
                var pullActive = false
                var lastPullProgress = 0f

                setOnTouchListener { view, ev ->
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            downX = ev.x
                            downY = ev.y
                            pullEligible = view.scrollY <= 2 && url != "about:blank" && ev.pointerCount == 1
                            pullActive = false
                            lastPullProgress = 0f
                        }
                        MotionEvent.ACTION_POINTER_DOWN -> {
                            if (pullActive) cbHolder.onPullProgress(0f, false)
                            pullEligible = false
                            pullActive = false
                            lastPullProgress = 0f
                        }
                        MotionEvent.ACTION_MOVE -> {
                            if (ev.pointerCount > 1 || view.scrollY > 4) {
                                if (pullActive) cbHolder.onPullProgress(0f, false)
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
                                    cbHolder.onPullProgress(damped, true)
                                    if (rawPull <= 0f) {
                                        pullActive = false
                                        lastPullProgress = 0f
                                        cbHolder.onPullProgress(0f, false)
                                    }
                                }
                            }
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            val shouldRefresh = pullActive &&
                                ev.actionMasked == MotionEvent.ACTION_UP &&
                                lastPullProgress >= 1.0f
                            if (pullActive) cbHolder.onPullProgress(0f, false)
                            pullActive = false
                            pullEligible = false
                            lastPullProgress = 0f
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
        pendingUrls.remove(tabId)?.let { wv.loadUrl(it) }
        return wv
    }

    override fun loadUrl(tabId: String, url: String) {
        val wv = webViews[tabId]
        if (wv != null) {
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

    override fun clearFindInPage(tabId: String) {
        webViews[tabId]?.clearMatches()
    }

    override fun clearBrowsingData(clearCookies: Boolean, clearCache: Boolean, onDone: () -> Unit) {
        if (clearCookies) {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
        }
        if (clearCache) {
            webViews.values.forEach { it.clearCache(true) }
        }
        onDone()
    }

    override fun applyPrivacyConfig(config: PrivacyShieldConfig) {
        controller.applyPrivacyConfig(config)
    }

    override fun setDesktopMode(tabId: String, enabled: Boolean) {
        webViews[tabId]?.let { controller.setDesktopMode(it, enabled) }
    }

    override fun setAdBlockEnabled(enabled: Boolean) {
        controller.setAdBlockEnabled(enabled)
    }

    override fun setActiveTab(tabId: String) = Unit

    override fun destroyTab(tabId: String) {
        webViews.remove(tabId)?.destroy()
    }

    override fun pauseActiveVideo(tabId: String) {
        controlActiveVideo(tabId, "pause")
    }

    override fun controlActiveVideo(
        tabId: String,
        action: String,
        value: Double,
        text: String,
    ) {
        val escapedText = org.json.JSONObject.quote(text)
        val escapedAction = org.json.JSONObject.quote(action)
        val js = """
            (function() {
              var action = $escapedAction, val = $value, txt = $escapedText;
              function pickV() {
                var vs = Array.from(document.querySelectorAll('video'));
                vs.sort(function(a, b) {
                  var pa = (!a.paused && !a.ended) ? 1 : 0;
                  var pb = (!b.paused && !b.ended) ? 1 : 0;
                  return pb - pa;
                });
                return vs[0] || null;
              }
              if (action === 'exitFullscreen') {
                document.querySelectorAll('video.__zb_fs_active').forEach(function(v) {
                  v.classList.remove('__zb_fs_active');
                  if (typeof v.__zbOrigControls === 'boolean') { v.controls = v.__zbOrigControls; delete v.__zbOrigControls; }
                });
                document.querySelectorAll('.__zb_fs_ancestor').forEach(function(e){ e.classList.remove('__zb_fs_ancestor'); });
                if (document.documentElement) document.documentElement.classList.remove('__zb_fs_lock');
                if (document.body) document.body.classList.remove('__zb_fs_lock');
                return;
              }
              var v = pickV();
              if (!v) return;
              if (action === 'enterFullscreen') {
                if (!document.getElementById('__zb_fs_style')) {
                  var st = document.createElement('style');
                  st.id = '__zb_fs_style';
                  st.textContent = 'video.__zb_fs_active{position:fixed!important;inset:0!important;width:100vw!important;height:100vh!important;max-width:none!important;max-height:none!important;transform:none!important;z-index:2147483647!important;background:#000!important;object-fit:var(--zb-fit,contain)!important;}video.__zb_fs_active::-webkit-media-controls{display:none!important;}.__zb_fs_ancestor{transform:none!important;filter:none!important;overflow:visible!important;z-index:2147483647!important;}html.__zb_fs_lock,body.__zb_fs_lock{overflow:hidden!important;background:#000!important;}';
                  (document.head || document.documentElement).appendChild(st);
                }
                if (typeof v.__zbOrigControls !== 'boolean') v.__zbOrigControls = Boolean(v.controls);
                v.controls = false;
                v.classList.add('__zb_fs_active');
                var p = v.parentElement;
                while (p && p !== document.documentElement) { p.classList.add('__zb_fs_ancestor'); p = p.parentElement; }
                if (document.documentElement) document.documentElement.classList.add('__zb_fs_lock');
                if (document.body) document.body.classList.add('__zb_fs_lock');
                if (v.paused && !v.ended) { try { v.play(); } catch (_) {} }
              } else if (action === 'togglePlay') {
                if (v.paused || v.ended) { try { v.play(); } catch (_) {} } else { try { v.pause(); } catch (_) {} }
              } else if (action === 'play') {
                try { v.play(); } catch (_) {}
              } else if (action === 'pause') {
                try { v.pause(); } catch (_) {}
              } else if (action === 'seekTo') {
                try { v.currentTime = Math.max(0, val); } catch (_) {}
              } else if (action === 'seekBy') {
                try { v.currentTime = Math.max(0, (v.currentTime || 0) + val); } catch (_) {}
              } else if (action === 'setSpeed') {
                try { v.playbackRate = Math.max(0.25, Math.min(4.0, val || 1.0)); } catch (_) {}
              } else if (action === 'setAspect') {
                try { v.style.setProperty('--zb-fit', txt || 'contain'); } catch (_) {}
              } else if (action === 'setLoop') {
                try { v.loop = Boolean(val); } catch (_) {}
              }
            })();
        """.trimIndent()
        webViews[tabId]?.evaluateJavascript(js, null)
    }

    override fun exitWebFullScreen(tabId: String) = Unit

    override fun allowOneShotRedirect(tabId: String, url: String) {
        controller.allowOneShotUrl(url)
        webViews[tabId]?.loadUrl(url)
    }

    override fun releaseAll() {
        webViews.values.forEach { it.destroy() }
        webViews.clear()
    }

    override fun listExtensions(onResult: (List<InstalledExtensionItem>) -> Unit) = onResult(emptyList())

    override fun installFromUrlOrCrx(urlOrStoreLink: String, onResult: (Boolean, String) -> Unit) =
        onResult(false, "Lite 版不支持原生扩展，请安装 Gecko 版 APK")

    override fun installFromLocalBytes(bytes: ByteArray, fileName: String, onResult: (Boolean, String) -> Unit) =
        onResult(false, "Lite 版不支持原生扩展，请安装 Gecko 版 APK")

    override fun setExtensionEnabled(extensionId: String, enabled: Boolean, onDone: () -> Unit) = onDone()

    override fun uninstallExtension(extensionId: String, onDone: () -> Unit) = onDone()

    override fun triggerExtensionPopup(extensionId: String) = Unit

    override fun createPopupView(context: Context): View? = null

    override fun dismissPopup() = Unit
}
