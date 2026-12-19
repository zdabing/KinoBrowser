package com.zweb.browser.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.print.PrintAttributes
import android.print.PrintManager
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
import com.zweb.browser.model.ReaderModeState
import com.zweb.browser.model.TranslateTargetLang
import com.zweb.browser.model.UserScriptItem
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
        private val onOverScrollUpdate: (Int, Boolean) -> Unit,
    ) : WebView(context) {
        fun verticalScrollRangePx(): Int = computeVerticalScrollRange()

        override fun onOverScrolled(scrollX: Int, scrollY: Int, clampedX: Boolean, clampedY: Boolean) {
            super.onOverScrolled(scrollX, scrollY, clampedX, clampedY)
            onOverScrollUpdate(scrollY, clampedY)
        }
    }

    private val controller = ZWebViewController(appContext, callbacks)
    private val webViews = ConcurrentHashMap<String, WebView>()
    private val tabCallbacks = ConcurrentHashMap<String, TabCallbacks>()
    private val pendingUrls = ConcurrentHashMap<String, String>()
    private val fullscreenTabs = ConcurrentHashMap.newKeySet<String>()
    private val activeScreenshotTabs = ConcurrentHashMap.newKeySet<String>()
    private val pullCancelHooks = ConcurrentHashMap<String, () -> Unit>()
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile
    private var currentActiveTabId: String? = null
    @Volatile
    private var pullToRefreshEnabled: Boolean = true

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
            val pullTracker = PullRefreshGestureTracker(
                density = context.resources.displayMetrics.density,
                scaledTouchSlopPx = ViewConfiguration.get(context).scaledTouchSlop.toFloat(),
            )
            pullCancelHooks[tabId] = {
                if (pullTracker.cancel()) {
                    cbHolder.onPullProgress(0f, false)
                }
            }

            PullAwareWebView(context) { scrollY, clampedY ->
                if (pullTracker.onOverScrolled(scrollY, clampedY)) {
                    cbHolder.onPullProgress(0f, false)
                }
            }.apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                controller.configureWebView(tabId, this, isIncognito)
                setOnScrollChangeListener { _, _, scrollY, _, oldScrollY ->
                    if (pullTracker.onScrollChanged(scrollY, SystemClock.uptimeMillis())) {
                        cbHolder.onPullProgress(0f, false)
                    }
                    cbHolder.onScrollDelta(scrollY - oldScrollY)
                }

                setOnTouchListener { view, ev ->
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            pullTracker.onTouchDown(
                                x = ev.x,
                                y = ev.y,
                                viewWidth = view.width,
                                viewHeight = view.height,
                                scrollY = view.scrollY,
                                canScrollUp = view.canScrollVertically(-1),
                                pointerCount = ev.pointerCount,
                                uptimeMs = SystemClock.uptimeMillis(),
                                enabled = pullToRefreshEnabled,
                                blockedContext = url.isNullOrBlank() ||
                                    url == "about:blank" ||
                                    fullscreenTabs.contains(tabId),
                            )
                        }
                        MotionEvent.ACTION_POINTER_DOWN -> {
                            if (pullTracker.onPointerDown()) {
                                cbHolder.onPullProgress(0f, false)
                            }
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val res = pullTracker.onTouchMove(
                                x = ev.x,
                                y = ev.y,
                                scrollY = view.scrollY,
                                canScrollUp = view.canScrollVertically(-1),
                                pointerCount = ev.pointerCount,
                                uptimeMs = SystemClock.uptimeMillis(),
                            )
                            if (res.emitUpdate) {
                                cbHolder.onPullProgress(res.progress, res.active)
                            }
                            if (res.triggerReadyHaptic) {
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            }
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            val up = pullTracker.onTouchUp(
                                isCancel = ev.actionMasked == MotionEvent.ACTION_CANCEL,
                                scrollY = view.scrollY,
                            )
                            if (up.resetUi) {
                                cbHolder.onPullProgress(0f, false)
                            }
                            if (up.shouldRefresh) {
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

    override fun setPullToRefreshEnabled(enabled: Boolean) {
        pullToRefreshEnabled = enabled
        if (!enabled) {
            mainHandler.post {
                pullCancelHooks.values.forEach { it() }
            }
        }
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
        pullCancelHooks.remove(tabId)
        fullscreenTabs.remove(tabId)
        activeScreenshotTabs.remove(tabId)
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
        if (active) {
            fullscreenTabs.add(tabId)
        } else {
            fullscreenTabs.remove(tabId)
        }
        val bgColor = if (active) Color.BLACK else Color.WHITE
        mainHandler.post {
            if (active) {
                pullCancelHooks[tabId]?.invoke()
            }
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

    override fun setUserScripts(scripts: List<UserScriptItem>) {
        controller.setUserScripts(scripts)
    }

    override fun setUserScriptRequires(requires: Map<String, String>) {
        controller.setUserScriptRequires(requires)
    }

    override fun setUserScriptStorage(
        getter: (String, String) -> String?,
        setter: (String, String, String) -> Unit,
        deleter: (String, String) -> Unit,
        lister: (String) -> List<String>,
    ) {
        controller.setUserScriptStorage(getter, setter, deleter, lister)
    }

    override fun invokeUserScriptMenuCommand(tabId: String, scriptId: String, commandId: String) {
        controller.invokeUserScriptMenuCommand(tabId, scriptId, commandId)
    }

    override fun extractReaderMode(
        tabId: String,
        siteRuleJson: String,
        onResult: (ReaderModeState) -> Unit,
    ) {
        controller.extractReaderMode(tabId, siteRuleJson, onResult)
    }

    override fun parseReaderHtml(
        tabId: String,
        html: String,
        pageUrl: String,
        siteRuleJson: String,
        onResult: (ReaderModeState) -> Unit,
    ) {
        controller.parseReaderHtml(tabId, html, pageUrl, siteRuleJson, onResult)
    }

    override fun getReaderFetchContext(tabId: String, targetUrl: String): Pair<String, String> =
        controller.getReaderFetchContext(tabId, targetUrl)

    override fun probeReadablePage(tabId: String) {
        controller.probeReadablePage(tabId)
    }

    override fun setElementPickerActive(tabId: String, active: Boolean) {
        controller.setElementPickerActive(tabId, active)
    }

    override fun expandElementPickerParent(tabId: String) {
        controller.expandElementPickerParent(tabId)
    }

    override fun printCurrentPage(context: Context, tabId: String, jobName: String): Boolean {
        val wv = webViews[tabId] ?: return false
        val pm = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager ?: return false
        val safeName = jobName.ifBlank { "KinoBrowser" }.take(80)
        return runCatching {
            val adapter = wv.createPrintDocumentAdapter(safeName)
            pm.print(safeName, adapter, PrintAttributes.Builder().build())
            true
        }.getOrDefault(false)
    }

    override fun saveWebArchive(tabId: String, targetPath: String, onDone: (String?) -> Unit) {
        val wv = webViews[tabId]
        if (wv == null) {
            mainHandler.post { onDone(null) }
            return
        }
        mainHandler.post {
            runCatching {
                wv.saveWebArchive(targetPath, false) { saved ->
                    onDone(saved)
                }
            }.onFailure {
                onDone(null)
            }
        }
    }

    override fun captureWebScreenshot(tabId: String, fullPage: Boolean, onDone: (Bitmap?) -> Unit) {
        if (!activeScreenshotTabs.add(tabId)) {
            mainHandler.post { onDone(null) }
            return
        }
        var finished = false
        var restoreStylesOnFinish: (() -> Unit)? = null
        fun finish(bmp: Bitmap?) {
            if (finished) return
            finished = true
            runCatching { restoreStylesOnFinish?.invoke() }
            activeScreenshotTabs.remove(tabId)
            onDone(bmp)
        }
        val wv = webViews[tabId]
        if (wv == null) {
            mainHandler.post { finish(null) }
            return
        }
        mainHandler.post {
            val w = wv.width
            val h = wv.height
            if (w <= 0 || h <= 0 || webViews[tabId] !== wv) {
                finish(null)
                return@post
            }
            if (!fullPage) {
                val bmp = runCatching {
                    Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { canvasBmp ->
                        val c = Canvas(canvasBmp)
                        c.translate(-wv.scrollX.toFloat(), -wv.scrollY.toFloat())
                        wv.draw(c)
                    }
                }.getOrNull()
                finish(bmp)
                return@post
            }

            val scrollRange = (wv as? PullAwareWebView)?.verticalScrollRangePx() ?: 0
            @Suppress("DEPRECATION")
            val legacyPx = (wv.contentHeight * wv.scale).toInt()
            val contentPx = (if (scrollRange > 0) scrollRange else legacyPx).coerceAtLeast(h)
            val totalHeight = minOf(contentPx, 16_000)
            val stitched = runCatching { Bitmap.createBitmap(w, totalHeight, Bitmap.Config.ARGB_8888) }.getOrNull()
            if (stitched == null) {
                finish(null)
                return@post
            }
            val origX = wv.scrollX
            val origY = wv.scrollY
            val canvas = Canvas(stitched)
            restoreStylesOnFinish = {
                if (webViews[tabId] === wv) {
                    runCatching { wv.scrollTo(origX, origY) }
                    runCatching { wv.evaluateJavascript(RESTORE_SHOT_STYLES_JS, null) }
                }
            }

            var topFixedHidden = false
            fun captureSlice(offsetY: Int) {
                if (webViews[tabId] !== wv) {
                    runCatching { stitched.recycle() }
                    finish(null)
                    return
                }
                if (offsetY >= totalHeight) {
                    finish(stitched)
                    return
                }
                if (offsetY > 0 && !topFixedHidden) {
                    topFixedHidden = true
                    runCatching { wv.evaluateJavascript(HIDE_TOP_FIXED_JS, null) }
                }
                val maxScrollY = (contentPx - h).coerceAtLeast(0)
                val scrollTarget = minOf(offsetY, maxScrollY)
                wv.scrollTo(origX, scrollTarget)
                mainHandler.postDelayed({
                    if (webViews[tabId] !== wv) {
                        runCatching { stitched.recycle() }
                        finish(null)
                        return@postDelayed
                    }
                    runCatching {
                        val sliceTopInDoc = scrollTarget
                        val offsetInsideViewport = (offsetY - sliceTopInDoc).coerceAtLeast(0)
                        val remaining = (totalHeight - offsetY).coerceAtLeast(0)
                        val drawHeight = minOf(h - offsetInsideViewport, remaining)
                        if (drawHeight > 0) {
                            canvas.save()
                            canvas.clipRect(
                                0f,
                                offsetY.toFloat(),
                                w.toFloat(),
                                (offsetY + drawHeight).toFloat(),
                            )
                            // WebView.draw(canvas) draws at document coordinates [scrollTarget .. scrollTarget + h],
                            // so no Y translation is needed even when the final slice clamps at maxScrollY.
                            canvas.translate(-origX.toFloat(), 0f)
                            wv.draw(canvas)
                            canvas.restore()
                        }
                    }
                    val nextY = offsetY + h
                    if (nextY >= totalHeight || (scrollTarget >= maxScrollY && offsetY + h >= totalHeight)) {
                        finish(stitched)
                    } else {
                        captureSlice(nextY)
                    }
                }, 120L)
            }

            runCatching { wv.evaluateJavascript(PREPARE_SHOT_STICKY_JS, null) }
            mainHandler.postDelayed({
                if (webViews[tabId] !== wv) {
                    runCatching { stitched.recycle() }
                    finish(null)
                } else {
                    captureSlice(0)
                }
            }, 110L)
        }
    }

    override fun releaseAll() {
        webViews.clear()
        tabCallbacks.clear()
        pendingUrls.clear()
        pullCancelHooks.clear()
        fullscreenTabs.clear()
        activeScreenshotTabs.clear()
        controller.destroyAll()
    }

    companion object {
        private val PREPARE_SHOT_STICKY_JS = """
            (function(){
              try{
                window.__zbShotSticky=[];
                window.__zbShotFixed=[];
                var vh=window.innerHeight||800;
                var all=document.querySelectorAll('*');
                for(var i=0;i<all.length;i++){
                  var el=all[i];
                  var cs=window.getComputedStyle(el);
                  if(!cs)continue;
                  if(cs.position==='sticky'){
                    window.__zbShotSticky.push([el,el.style.getPropertyValue('position'),el.style.getPropertyPriority('position')]);
                    el.style.setProperty('position','static','important');
                  }else if(cs.position==='fixed'){
                    var r=el.getBoundingClientRect();
                    if(r.top>vh*0.55){
                      window.__zbShotFixed.push([el,el.style.getPropertyValue('visibility'),el.style.getPropertyPriority('visibility')]);
                      el.style.setProperty('visibility','hidden','important');
                    }
                  }
                }
              }catch(_){}
            })();
        """.trimIndent()

        private val HIDE_TOP_FIXED_JS = """
            (function(){
              try{
                window.__zbShotFixed=window.__zbShotFixed||[];
                var all=document.querySelectorAll('*');
                for(var i=0;i<all.length;i++){
                  var el=all[i];
                  var cs=window.getComputedStyle(el);
                  if(cs&&cs.position==='fixed'&&cs.visibility!=='hidden'){
                    window.__zbShotFixed.push([el,el.style.getPropertyValue('visibility'),el.style.getPropertyPriority('visibility')]);
                    el.style.setProperty('visibility','hidden','important');
                  }
                }
              }catch(_){}
            })();
        """.trimIndent()

        private val RESTORE_SHOT_STYLES_JS = """
            (function(){
              try{
                var st=window.__zbShotSticky||[];
                for(var i=0;i<st.length;i++){
                  var rec=st[i],el=rec[0];
                  if(rec[1])el.style.setProperty('position',rec[1],rec[2]||'');
                  else el.style.removeProperty('position');
                }
                var fx=window.__zbShotFixed||[];
                for(var j=0;j<fx.length;j++){
                  var rec2=fx[j],el2=rec2[0];
                  if(rec2[1])el2.style.setProperty('visibility',rec2[1],rec2[2]||'');
                  else el2.style.removeProperty('visibility');
                }
                delete window.__zbShotSticky;
                delete window.__zbShotFixed;
              }catch(_){}
            })();
        """.trimIndent()
    }
}
