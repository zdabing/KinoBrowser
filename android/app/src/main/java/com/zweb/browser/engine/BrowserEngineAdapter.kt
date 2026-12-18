package com.zweb.browser.engine

import android.content.Context
import android.net.Uri
import android.view.View
import com.zweb.browser.browser.SnifferCallbacks
import com.zweb.browser.model.PageTranslateMode
import com.zweb.browser.model.PrivacyShieldConfig
import com.zweb.browser.model.TranslateTargetLang

interface BrowserEngineAdapter {
    val engineName: String

    fun createBrowserSurfaceView(
        context: Context,
        tabId: String,
        isIncognito: Boolean,
        onScrollDelta: (Int) -> Unit,
        onPullProgress: (Float, Boolean) -> Unit = { _, _ -> },
        onPullRefreshTriggered: () -> Unit = {},
    ): View

    fun loadUrl(tabId: String, url: String)
    fun stopAndBlank(tabId: String)
    fun stopLoading(tabId: String)
    fun reload(tabId: String)
    fun goBack(tabId: String): Boolean
    fun goForward(tabId: String): Boolean
    fun findInPage(tabId: String, query: String)
    fun findNext(tabId: String, forward: Boolean) {}
    fun clearFindInPage(tabId: String)
    fun clearBrowsingData(clearCookies: Boolean, clearCache: Boolean, onDone: () -> Unit)
    fun applyPrivacyConfig(config: PrivacyShieldConfig)
    fun setWebDarkMode(enabled: Boolean) {}
    fun setWebTextZoom(percent: Int) {}
    fun setDesktopModeHosts(hosts: Set<String>) {}
    fun setDesktopMode(tabId: String, enabled: Boolean)
    fun respondJsDialog(confirm: Boolean, promptValue: String?, suppressFuture: Boolean) {}
    fun setAdBlockEnabled(enabled: Boolean)
    fun setActiveTab(tabId: String)
    fun destroyTab(tabId: String)
    fun pauseActiveVideo(tabId: String)
    fun setFullscreenSurface(tabId: String, active: Boolean)
    fun controlActiveVideo(
        tabId: String,
        action: String,
        value: Double = 0.0,
        text: String = "",
        onDone: (() -> Unit)? = null,
    )
    fun exitWebFullScreen(tabId: String)
    fun allowOneShotRedirect(tabId: String, url: String)
    fun triggerTokenRefresh(tabId: String) {}
    fun deliverFileChooserResult(uris: Array<Uri>?) {}
    fun respondHttpAuth(proceed: Boolean, user: String, pass: String) {}
    fun respondWebPermission(grant: Boolean) {}
    fun clearSiteData(host: String, origin: String, onDone: () -> Unit) { onDone() }
    fun captureTabThumbnail(tabId: String) {}
    fun preloadAssets() {}
    fun hasLiveWebView(tabId: String): Boolean = false
    fun controlPageTranslate(
        tabId: String,
        action: String,
        mode: PageTranslateMode,
        targetLang: TranslateTargetLang,
    ) {}
    fun releaseAll()
}

interface EngineCreateBridge {
    fun create(
        context: Context,
        callbacks: SnifferCallbacks,
    ): BrowserEngineAdapter
}
