package com.zweb.browser.engine

import android.content.Context
import android.view.View
import com.zweb.browser.browser.SnifferCallbacks
import com.zweb.browser.model.PrivacyShieldConfig

data class InstalledExtensionItem(
    val id: String,
    val name: String,
    val version: String,
    val description: String,
    val enabled: Boolean,
    val hasPopup: Boolean,
    val optionsPageUrl: String?,
)

interface BrowserEngineAdapter {
    val engineName: String
    val supportsNativeExtensions: Boolean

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
    fun reload(tabId: String)
    fun goBack(tabId: String): Boolean
    fun goForward(tabId: String): Boolean
    fun findInPage(tabId: String, query: String)
    fun clearFindInPage(tabId: String)
    fun clearBrowsingData(clearCookies: Boolean, clearCache: Boolean, onDone: () -> Unit)
    fun applyPrivacyConfig(config: PrivacyShieldConfig)
    fun setDesktopMode(tabId: String, enabled: Boolean)
    fun setAdBlockEnabled(enabled: Boolean)
    fun setActiveTab(tabId: String)
    fun destroyTab(tabId: String)
    fun pauseActiveVideo(tabId: String)
    fun controlActiveVideo(
        tabId: String,
        action: String,
        value: Double = 0.0,
        text: String = "",
    )
    fun exitWebFullScreen(tabId: String)
    fun allowOneShotRedirect(tabId: String, url: String)
    fun releaseAll()

    // Extensions management (fully supported on Gecko flavor)
    fun listExtensions(onResult: (List<InstalledExtensionItem>) -> Unit)
    fun installFromUrlOrCrx(urlOrStoreLink: String, onResult: (Boolean, String) -> Unit)
    fun installFromLocalBytes(bytes: ByteArray, fileName: String, onResult: (Boolean, String) -> Unit)
    fun setExtensionEnabled(extensionId: String, enabled: Boolean, onDone: () -> Unit)
    fun uninstallExtension(extensionId: String, onDone: () -> Unit)
    fun triggerExtensionPopup(extensionId: String)
    fun createPopupView(context: Context): View?
    fun dismissPopup()
}

interface EngineCreateBridge {
    fun create(
        context: Context,
        callbacks: SnifferCallbacks,
        onPopupStateChanged: (Boolean, String) -> Unit,
    ): BrowserEngineAdapter
}
