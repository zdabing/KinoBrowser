package com.zweb.browser.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import android.util.Log
import android.view.View
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MimeTypes
import com.zweb.browser.bridge.CoreBridge
import com.zweb.browser.browser.AdBlockFilter
import com.zweb.browser.browser.SnifferCallbacks
import com.zweb.browser.data.BrowserRepository
import com.zweb.browser.engine.BrowserEngineAdapter
import com.zweb.browser.engine.BrowserEngineFactory
import com.zweb.browser.engine.InstalledExtensionItem
import com.zweb.browser.model.ActivePageVideoState
import com.zweb.browser.model.AppRoute
import com.zweb.browser.model.AspectRatioMode
import com.zweb.browser.model.BookmarkItem
import com.zweb.browser.model.BrowserTab
import com.zweb.browser.model.DetectedMedia
import com.zweb.browser.model.HistoryEntry
import com.zweb.browser.model.MediaKind
import com.zweb.browser.model.MediaPanelPosition
import com.zweb.browser.model.OmniboxSuggestion
import com.zweb.browser.model.PendingRedirectPrompt
import com.zweb.browser.model.PrivacyShieldConfig
import com.zweb.browser.model.QualityOption
import com.zweb.browser.model.SubtitleOption
import com.zweb.browser.player.CinemaPlayerController
import com.zweb.browser.proxy.LocalMediaProxy
import com.zweb.browser.service.MediaDownloadService
import com.zweb.browser.ui.theme.AppAppearanceConfig
import com.zweb.browser.ui.theme.AppColorPalette
import com.zweb.browser.ui.theme.AppThemeMode
import uniffi.zbrowser_core.FilterListSubscription
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private val Context.settingsDataStore by preferencesDataStore(name = "zbrowser_settings")

class BrowserViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext = application.applicationContext
    private val repository = BrowserRepository(appContext)

    private val _appearance = MutableStateFlow(AppAppearanceConfig())
    val appearance: StateFlow<AppAppearanceConfig> = _appearance.asStateFlow()

    private val _route = MutableStateFlow(AppRoute.BROWSER)
    val route: StateFlow<AppRoute> = _route.asStateFlow()

    private val _tabs = MutableStateFlow(listOf(BrowserTab(id = UUID.randomUUID().toString())))
    val tabs: StateFlow<List<BrowserTab>> = _tabs.asStateFlow()

    private val _activeTabIndex = MutableStateFlow(0)
    val activeTabIndex: StateFlow<Int> = _activeTabIndex.asStateFlow()

    private val _adBlockEnabled = MutableStateFlow(true)
    val adBlockEnabled: StateFlow<Boolean> = _adBlockEnabled.asStateFlow()

    private val _desktopMode = MutableStateFlow(false)
    val desktopMode: StateFlow<Boolean> = _desktopMode.asStateFlow()

    private val _downloadConcurrency = MutableStateFlow(8)
    val downloadConcurrency: StateFlow<Int> = _downloadConcurrency.asStateFlow()

    private val _swipeGesturesEnabled = MutableStateFlow(true)
    val swipeGesturesEnabled: StateFlow<Boolean> = _swipeGesturesEnabled.asStateFlow()

    private val _longPressSpeed = MutableStateFlow(2.0f)
    val longPressSpeed: StateFlow<Float> = _longPressSpeed.asStateFlow()

    private val _downloaderMedia = MutableStateFlow<DetectedMedia?>(null)
    val downloaderMedia: StateFlow<DetectedMedia?> = _downloaderMedia.asStateFlow()

    private val _playlistGroups = MutableStateFlow(listOf("稍后观看", "默认下载", "收藏影片"))
    val playlistGroups: StateFlow<List<String>> = _playlistGroups.asStateFlow()

    private val _searchEngine = MutableStateFlow("https://www.google.com/search?q=%s")
    val searchEngine: StateFlow<String> = _searchEngine.asStateFlow()

    private val _customSearchEngines = MutableStateFlow<List<Pair<String, String>>>(emptyList())
    val customSearchEngines: StateFlow<List<Pair<String, String>>> = _customSearchEngines.asStateFlow()

    private val _extensions = MutableStateFlow<List<InstalledExtensionItem>>(emptyList())
    val extensions: StateFlow<List<InstalledExtensionItem>> = _extensions.asStateFlow()

    private val _extensionStatusMessage = MutableStateFlow<String?>(null)
    val extensionStatusMessage: StateFlow<String?> = _extensionStatusMessage.asStateFlow()

    private val _extensionPopupVisible = MutableStateFlow(false)
    val extensionPopupVisible: StateFlow<Boolean> = _extensionPopupVisible.asStateFlow()

    private val _extensionPopupTitle = MutableStateFlow("")
    val extensionPopupTitle: StateFlow<String> = _extensionPopupTitle.asStateFlow()

    private val _uiToast = MutableStateFlow<String?>(null)
    val uiToast: StateFlow<String?> = _uiToast.asStateFlow()

    private val _isWebFullscreen = MutableStateFlow(false)
    val isWebFullscreen: StateFlow<Boolean> = _isWebFullscreen.asStateFlow()

    private val _isSeamlessFullscreen = MutableStateFlow(false)
    val isSeamlessFullscreen: StateFlow<Boolean> = _isSeamlessFullscreen.asStateFlow()

    private val _liveVideoState = MutableStateFlow(ActivePageVideoState())
    val liveVideoState: StateFlow<ActivePageVideoState> = _liveVideoState.asStateFlow()

    private val _enableMediaPanel = MutableStateFlow(true)
    val enableMediaPanel: StateFlow<Boolean> = _enableMediaPanel.asStateFlow()

    private val _mediaPanelPosition = MutableStateFlow(MediaPanelPosition.VIDEO_BOTTOM_RIGHT)
    val mediaPanelPosition: StateFlow<MediaPanelPosition> = _mediaPanelPosition.asStateFlow()

    private val _backgroundPlaybackEnabled = MutableStateFlow(true)
    val backgroundPlaybackEnabled: StateFlow<Boolean> = _backgroundPlaybackEnabled.asStateFlow()

    private val _lastBlockedPopupUrl = MutableStateFlow<String?>(null)
    val lastBlockedPopupUrl: StateFlow<String?> = _lastBlockedPopupUrl.asStateFlow()
    private var popupBannerJob: Job? = null

    private val _pendingRedirect = MutableStateFlow<PendingRedirectPrompt?>(null)
    val pendingRedirect: StateFlow<PendingRedirectPrompt?> = _pendingRedirect.asStateFlow()

    private val _adblockSubscriptions = MutableStateFlow<List<FilterListSubscription>>(emptyList())
    val adblockSubscriptions: StateFlow<List<FilterListSubscription>> = _adblockSubscriptions.asStateFlow()

    private val _adblockUpdating = MutableStateFlow(false)
    val adblockUpdating: StateFlow<Boolean> = _adblockUpdating.asStateFlow()

    val bookmarks: StateFlow<List<BookmarkItem>> = repository.bookmarks
    val history: StateFlow<List<HistoryEntry>> = repository.history
    val privacyConfig: StateFlow<PrivacyShieldConfig> = repository.privacyConfig

    val playerController = CinemaPlayerController(appContext, viewModelScope)

    private var currentProxySessionId: String? = null
    private var currentRawMediaUrl: String? = null
    private val lastPlaybackPosByUrl = ConcurrentHashMap<String, Long>()

    val snifferCallbacks = object : SnifferCallbacks {
        override fun onPageStateChanged(
            url: String,
            title: String,
            progress: Int,
            isLoading: Boolean,
            canBack: Boolean,
            canForward: Boolean,
        ) {
            val active = currentTab()
            val resolvedUrl = url.ifBlank { active.url }
            val resolvedTitle = title.ifBlank { active.title }
            val hostChanged = AdBlockFilter.extractHost(resolvedUrl) != AdBlockFilter.extractHost(active.url)
            if (resolvedUrl == "about:blank") {
                _liveVideoState.value = ActivePageVideoState()
            }
            updateCurrentTab { tab ->
                tab.copy(
                    url = resolvedUrl,
                    title = resolvedTitle,
                    progress = progress,
                    isLoading = isLoading,
                    canGoBack = canBack,
                    canGoForward = canForward,
                    pageBlockedAdsCount = if (hostChanged) 0 else tab.pageBlockedAdsCount,
                )
            }
            if (!isLoading && resolvedUrl != "about:blank") {
                repository.recordHistory(resolvedTitle, resolvedUrl, active.isIncognito)
            }
        }

        override fun onMediaDetected(media: DetectedMedia) {
            updateCurrentTab { tab ->
                val deduped = (tab.detectedMedia.filterNot { it.url == media.url } + media).takeLast(12)
                tab.copy(detectedMedia = deduped)
            }
        }

        override fun onSubtitlesDetected(subtitles: List<SubtitleOption>) {
            updateCurrentTab { tab ->
                val latest = tab.detectedMedia.lastOrNull() ?: return@updateCurrentTab tab
                val updated = latest.copy(
                    subtitles = (latest.subtitles + subtitles).distinctBy { it.url }
                )
                tab.copy(detectedMedia = tab.detectedMedia.dropLast(1) + updated)
            }
        }

        override fun onActiveVideoStateChanged(state: ActivePageVideoState) {
            _liveVideoState.value = state
            val cur = currentTab().activeVideoState
            val geometryChanged = state.hasVideo != cur.hasVideo ||
                kotlin.math.abs(state.rectBottom - cur.rectBottom) > 8 ||
                kotlin.math.abs(state.rectRight - cur.rectRight) > 8 ||
                state.videoWidth != cur.videoWidth ||
                state.videoHeight != cur.videoHeight ||
                (state.currentSrc != cur.currentSrc && state.currentSrc.isNotBlank())
            if (geometryChanged) {
                updateCurrentTab { it.copy(activeVideoState = state) }
            }
        }

        override fun onTokenUpdated(pageUrl: String, freshStreamUrl: String, expiresAtMs: Long) {
            currentProxySessionId?.let { sid ->
                LocalMediaProxy.updateSessionToken(sid, freshStreamUrl)
            }
            viewModelScope.launch(Dispatchers.IO) {
                MediaDownloadService.tasks.value
                    .filter { it.pageUrl == pageUrl }
                    .forEach { task ->
                        runCatching {
                            CoreBridge.engine.updateTaskToken(task.taskId, freshStreamUrl, expiresAtMs)
                        }
                    }
            }
        }

        override fun onWebFullScreenChanged(isFullscreen: Boolean) {
            _isWebFullscreen.value = isFullscreen
        }

        override fun onAdBlocked(url: String) {
            repository.incrementBlockedAd()
            updateCurrentTab { it.copy(pageBlockedAdsCount = it.pageBlockedAdsCount + 1) }
        }

        override fun onPopupBlocked(blockedUrl: String) {
            repository.incrementBlockedPopup()
            updateCurrentTab { it.copy(pageBlockedAdsCount = it.pageBlockedAdsCount + 1) }
            _lastBlockedPopupUrl.value = blockedUrl
            popupBannerJob?.cancel()
            popupBannerJob = viewModelScope.launch {
                delay(3500L)
                _lastBlockedPopupUrl.value = null
            }
        }

        override fun onPageNavigationStarted(url: String) {
            _liveVideoState.value = ActivePageVideoState()
            updateCurrentTab { tab ->
                tab.copy(
                    detectedMedia = emptyList(),
                    activeVideoState = ActivePageVideoState(),
                    pageBlockedAdsCount = 0,
                )
            }
        }

        override fun onExternalRedirectRequested(sourceHost: String, targetUrl: String, isKnownAd: Boolean) {
            repository.incrementBlockedPopup()
            updateCurrentTab { it.copy(pageBlockedAdsCount = it.pageBlockedAdsCount + 1) }
            _pendingRedirect.value = PendingRedirectPrompt(
                sourceHost = sourceHost,
                targetUrl = targetUrl,
                targetHost = AdBlockFilter.extractHost(targetUrl).ifBlank { targetUrl },
                isKnownAd = isKnownAd,
            )
        }
    }

    private val engineAdapter: BrowserEngineAdapter = BrowserEngineFactory.create(
        context = appContext,
        callbacks = snifferCallbacks,
        onPopupStateChanged = { visible, title ->
            _extensionPopupVisible.value = visible
            _extensionPopupTitle.value = title
        },
    )

    val engineName: String get() = engineAdapter.engineName
    val supportsNativeExtensions: Boolean get() = engineAdapter.supportsNativeExtensions

    init {
        loadPreferences()
        engineAdapter.applyPrivacyConfig(repository.privacyConfig.value)
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val dbDir = File(appContext.filesDir, "downloads_db").apply { mkdirs() }
                CoreBridge.initStorage(dbDir.absolutePath)
                MediaDownloadService.refreshNow()
            }
            runCatching {
                val adDir = File(appContext.filesDir, "adblock_lists").apply { mkdirs() }
                _adblockSubscriptions.value = CoreBridge.initAdblockStorage(adDir.absolutePath)
                val updated = CoreBridge.refreshAdblockSubscriptions(force = false)
                _adblockSubscriptions.value = updated
                engineAdapter.applyPrivacyConfig(repository.privacyConfig.value)
            }
        }
    }

    private fun loadPreferences() {
        viewModelScope.launch {
            val prefs = appContext.settingsDataStore.data.first()
            val mode = prefs[KEY_THEME]?.let { runCatching { AppThemeMode.valueOf(it) }.getOrNull() } ?: AppThemeMode.SYSTEM
            val palette = prefs[KEY_ACCENT]?.let { runCatching { AppColorPalette.valueOf(it) }.getOrNull() } ?: AppColorPalette.MIUIX_DEFAULT
            val adBlock = prefs[KEY_ADBLOCK] ?: true
            val search = prefs[KEY_SEARCH] ?: "https://www.google.com/search?q=%s"
            val concurrency = prefs[KEY_CONCURRENCY] ?: 8
            val swipe = prefs[KEY_SWIPE_GESTURES] ?: true
            val longSpeed = prefs[KEY_LONG_PRESS_SPEED] ?: 2.0f
            val mediaPanel = prefs[KEY_ENABLE_MEDIA_PANEL] ?: true
            val mediaPos = prefs[KEY_MEDIA_PANEL_POS]?.let { runCatching { MediaPanelPosition.valueOf(it) }.getOrNull() }
                ?: MediaPanelPosition.VIDEO_BOTTOM_RIGHT
            val bgPlay = prefs[KEY_BG_PLAYBACK] ?: true

            _appearance.value = AppAppearanceConfig(mode, palette)
            _adBlockEnabled.value = adBlock
            _searchEngine.value = search
            _downloadConcurrency.value = concurrency
            _swipeGesturesEnabled.value = swipe
            _longPressSpeed.value = longSpeed
            _enableMediaPanel.value = mediaPanel
            _mediaPanelPosition.value = mediaPos
            _backgroundPlaybackEnabled.value = bgPlay

            val cfg = repository.privacyConfig.value.copy(adBlockEnabled = adBlock)
            if (cfg.customAdRules.isNotEmpty()) {
                CoreBridge.installAdRules(cfg.customAdRules)
            }
            engineAdapter.applyPrivacyConfig(cfg)
            engineAdapter.setAdBlockEnabled(adBlock)
            playerController.applyGesturePreferences(swipe, longSpeed)
        }
    }

    fun updateAppearance(transform: (AppAppearanceConfig) -> AppAppearanceConfig) {
        val next = transform(_appearance.value)
        _appearance.value = next
        viewModelScope.launch {
            appContext.settingsDataStore.edit {
                it[KEY_THEME] = next.themeMode.name
                it[KEY_ACCENT] = next.palette.name
            }
        }
    }

    fun setAdBlockEnabled(enabled: Boolean) {
        _adBlockEnabled.value = enabled
        updatePrivacyConfig { it.copy(adBlockEnabled = enabled) }
        engineAdapter.setAdBlockEnabled(enabled)
        viewModelScope.launch {
            appContext.settingsDataStore.edit { it[KEY_ADBLOCK] = enabled }
        }
    }

    fun setPopupBlockerEnabled(enabled: Boolean) {
        updatePrivacyConfig { it.copy(popupBlockerEnabled = enabled) }
    }

    fun setEnableMediaPanel(enabled: Boolean) {
        _enableMediaPanel.value = enabled
        viewModelScope.launch {
            appContext.settingsDataStore.edit { it[KEY_ENABLE_MEDIA_PANEL] = enabled }
        }
    }

    fun setMediaPanelPosition(position: MediaPanelPosition) {
        _mediaPanelPosition.value = position
        viewModelScope.launch {
            appContext.settingsDataStore.edit { it[KEY_MEDIA_PANEL_POS] = position.name }
        }
    }

    fun setBackgroundPlaybackEnabled(enabled: Boolean) {
        _backgroundPlaybackEnabled.value = enabled
        viewModelScope.launch {
            appContext.settingsDataStore.edit { it[KEY_BG_PLAYBACK] = enabled }
        }
    }

    fun toggleAdExemptHost(host: String) {
        val norm = host.trim().lowercase()
        if (norm.isEmpty()) return
        updatePrivacyConfig { cfg ->
            val next = if (norm in cfg.adExemptHosts) cfg.adExemptHosts - norm else cfg.adExemptHosts + norm
            cfg.copy(adExemptHosts = next)
        }
    }

    fun togglePopupExemptHost(host: String) {
        val norm = host.trim().lowercase()
        if (norm.isEmpty()) return
        updatePrivacyConfig { cfg ->
            val next = if (norm in cfg.popupExemptHosts) cfg.popupExemptHosts - norm else cfg.popupExemptHosts + norm
            cfg.copy(popupExemptHosts = next)
        }
    }

    fun allowBlockedPopup() {
        val url = _lastBlockedPopupUrl.value ?: return
        _lastBlockedPopupUrl.value = null
        engineAdapter.allowOneShotRedirect(currentTab().id, url)
    }

    fun dismissBlockedPopup() {
        _lastBlockedPopupUrl.value = null
    }

    fun dismissPendingRedirect() {
        _pendingRedirect.value = null
    }

    fun allowPendingRedirectOnce() {
        val prompt = _pendingRedirect.value ?: return
        _pendingRedirect.value = null
        engineAdapter.allowOneShotRedirect(currentTab().id, prompt.targetUrl)
    }

    fun alwaysAllowSiteRedirects() {
        val prompt = _pendingRedirect.value ?: return
        _pendingRedirect.value = null
        if (prompt.sourceHost.isNotBlank()) {
            togglePopupExemptHost(prompt.sourceHost)
        }
        engineAdapter.allowOneShotRedirect(currentTab().id, prompt.targetUrl)
    }

    fun addCustomShortcut(title: String, url: String) {
        repository.addCustomShortcut(title, url)
    }

    fun setSearchEngine(template: String) {
        _searchEngine.value = template
        viewModelScope.launch {
            appContext.settingsDataStore.edit { it[KEY_SEARCH] = template }
        }
    }

    fun addCustomSearchEngine(name: String, template: String) {
        val n = name.trim()
        val t = template.trim()
        if (n.isNotEmpty() && (t.startsWith("http://") || t.startsWith("https://"))) {
            val normalized = if (t.contains("%s")) t else "$t%s"
            _customSearchEngines.value = (_customSearchEngines.value + (n to normalized)).distinctBy { it.second }
            setSearchEngine(normalized)
        }
    }

    fun setDownloadConcurrency(threads: Int) {
        val clamped = threads.coerceIn(2, 24)
        _downloadConcurrency.value = clamped
        viewModelScope.launch {
            appContext.settingsDataStore.edit { it[KEY_CONCURRENCY] = clamped }
        }
    }

    fun setSwipeGesturesEnabled(enabled: Boolean) {
        _swipeGesturesEnabled.value = enabled
        playerController.applyGesturePreferences(enabled, _longPressSpeed.value)
        viewModelScope.launch {
            appContext.settingsDataStore.edit { it[KEY_SWIPE_GESTURES] = enabled }
        }
    }

    fun setLongPressSpeed(speed: Float) {
        _longPressSpeed.value = speed
        playerController.applyGesturePreferences(_swipeGesturesEnabled.value, speed)
        viewModelScope.launch {
            appContext.settingsDataStore.edit { it[KEY_LONG_PRESS_SPEED] = speed }
        }
    }

    fun addCustomAdRule(rule: String) {
        val trimmed = rule.trim().lowercase()
        if (trimmed.isNotEmpty()) {
            CoreBridge.installAdRules(listOf(trimmed))
            updatePrivacyConfig { cfg ->
                if (trimmed in cfg.customAdRules) cfg else cfg.copy(customAdRules = cfg.customAdRules + trimmed)
            }
        }
    }

    fun removeCustomAdRule(rule: String) {
        updatePrivacyConfig { cfg ->
            cfg.copy(customAdRules = cfg.customAdRules - rule)
        }
    }

    fun refreshAdblockSubscriptionsNow() {
        if (_adblockUpdating.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _adblockUpdating.value = true
            try {
                val updated = CoreBridge.refreshAdblockSubscriptions(force = true)
                _adblockSubscriptions.value = updated
                engineAdapter.applyPrivacyConfig(repository.privacyConfig.value)
                _uiToast.value = "广告规则已更新（已加载 ${updated.filter { it.enabled }.sumOf { it.ruleCount }} 条规则）"
            } catch (err: Throwable) {
                _uiToast.value = "规则更新失败：${err.message ?: "网络异常"}"
            } finally {
                _adblockUpdating.value = false
            }
        }
    }

    fun toggleAdblockSubscription(id: String, enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            val next = CoreBridge.setAdblockSubscriptionEnabled(id, enabled)
            _adblockSubscriptions.value = next
            if (enabled) {
                val refreshed = CoreBridge.refreshAdblockSubscriptions(force = false)
                _adblockSubscriptions.value = refreshed
            }
            engineAdapter.applyPrivacyConfig(repository.privacyConfig.value)
        }
    }

    fun addAdblockSubscription(name: String, url: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                _adblockSubscriptions.value = CoreBridge.addAdblockSubscription(name, url)
                _adblockUpdating.value = true
                try {
                    val refreshed = CoreBridge.refreshAdblockSubscriptions(force = true)
                    _adblockSubscriptions.value = refreshed
                    engineAdapter.applyPrivacyConfig(repository.privacyConfig.value)
                    _uiToast.value = "已订阅并同步规则"
                } finally {
                    _adblockUpdating.value = false
                }
            }.onFailure { err ->
                _uiToast.value = err.message ?: "订阅添加失败"
            }
        }
    }

    fun removeAdblockSubscription(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            _adblockSubscriptions.value = CoreBridge.removeAdblockSubscription(id)
            engineAdapter.applyPrivacyConfig(repository.privacyConfig.value)
        }
    }

    // Bookmarks, History, Omnibox, Privacy & Encrypted Backup
    fun isCurrentUrlBookmarked(): Boolean = repository.isBookmarked(currentTab().url)

    fun toggleCurrentBookmark(): Boolean {
        val tab = currentTab()
        return repository.toggleBookmark(tab.title, tab.url)
    }

    fun togglePinBookmark(id: String) = repository.togglePinBookmark(id)

    fun deleteBookmark(id: String) = repository.deleteBookmark(id)

    fun importBookmarksHtml(html: String): Int = repository.importNetscapeHtml(html)

    fun exportBookmarksHtml(): String = repository.exportNetscapeHtml()

    fun deleteHistoryEntry(id: String) = repository.deleteHistoryEntry(id)

    fun clearBrowsingData(clearHistory: Boolean, clearCookies: Boolean, clearCache: Boolean) {
        if (clearHistory) repository.clearHistory()
        engineAdapter.clearBrowsingData(clearCookies, clearCache) {}
    }

    fun suggestOmnibox(query: String): List<OmniboxSuggestion> = repository.suggestOmnibox(query)

    fun updatePrivacyConfig(transform: (PrivacyShieldConfig) -> PrivacyShieldConfig) {
        val next = repository.updatePrivacy(transform)
        engineAdapter.applyPrivacyConfig(next)
    }

    fun toggleExemptHost(host: String) {
        val normalized = host.trim().lowercase()
        if (normalized.isEmpty()) return
        updatePrivacyConfig { cfg ->
            val next = if (normalized in cfg.exemptHosts) {
                cfg.exemptHosts - normalized
            } else {
                cfg.exemptHosts + normalized
            }
            cfg.copy(exemptHosts = next)
        }
    }

    fun exportEncryptedBackup(passphrase: String): ByteArray =
        repository.exportEncryptedBackup(passphrase)

    fun restoreEncryptedBackup(bytes: ByteArray, passphrase: String): Int {
        val count = repository.restoreEncryptedBackup(bytes, passphrase)
        engineAdapter.applyPrivacyConfig(repository.privacyConfig.value)
        return count
    }

    fun currentTab(): BrowserTab =
        _tabs.value.getOrElse(_activeTabIndex.value) { _tabs.value.first() }

    fun createBrowserSurfaceView(
        context: Context,
        tab: BrowserTab,
        onScrollDelta: (Int) -> Unit,
        onPullProgress: (Float, Boolean) -> Unit = { _, _ -> },
        onPullRefreshTriggered: () -> Unit = {},
    ): View = engineAdapter.createBrowserSurfaceView(
        context = context,
        tabId = tab.id,
        isIncognito = tab.isIncognito,
        onScrollDelta = onScrollDelta,
        onPullProgress = onPullProgress,
        onPullRefreshTriggered = onPullRefreshTriggered,
    )

    fun navigateTo(input: String) {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return
        val target = when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            trimmed.contains(".") && !trimmed.contains(" ") -> "https://$trimmed"
            else -> {
                val encoded = java.net.URLEncoder.encode(trimmed, "UTF-8")
                if (_searchEngine.value.contains("%s")) {
                    _searchEngine.value.replace("%s", encoded)
                } else {
                    _searchEngine.value + encoded
                }
            }
        }
        val tab = currentTab()
        updateCurrentTab { it.copy(url = target, detectedMedia = emptyList(), activeVideoState = ActivePageVideoState()) }
        engineAdapter.loadUrl(tab.id, target)
    }

    fun handleExternalIntentUrl(url: String?) {
        if (url.isNullOrBlank()) return
        if (url.startsWith("http://") || url.startsWith("https://")) {
            _route.value = AppRoute.BROWSER
            navigateTo(url)
        }
    }

    fun goHome() {
        val tab = currentTab()
        _liveVideoState.value = ActivePageVideoState()
        _pendingRedirect.value = null
        engineAdapter.stopAndBlank(tab.id)
        updateCurrentTab {
            it.copy(
                url = "about:blank",
                title = "新标签页",
                progress = 0,
                isLoading = false,
                pageBlockedAdsCount = 0,
                detectedMedia = emptyList(),
                activeVideoState = ActivePageVideoState(),
            )
        }
    }

    fun goBack(): Boolean {
        val moved = engineAdapter.goBack(currentTab().id)
        if (moved) {
            _liveVideoState.value = ActivePageVideoState()
            updateCurrentTab { it.copy(detectedMedia = emptyList(), activeVideoState = ActivePageVideoState()) }
        }
        return moved
    }

    fun goForward(): Boolean {
        val moved = engineAdapter.goForward(currentTab().id)
        if (moved) {
            _liveVideoState.value = ActivePageVideoState()
            updateCurrentTab { it.copy(detectedMedia = emptyList(), activeVideoState = ActivePageVideoState()) }
        }
        return moved
    }

    fun findInPage(query: String) = engineAdapter.findInPage(currentTab().id, query)

    fun clearFindInPage() = engineAdapter.clearFindInPage(currentTab().id)

    fun reloadCurrentTab() {
        engineAdapter.reload(currentTab().id)
    }

    fun toggleDesktopMode() {
        val next = !_desktopMode.value
        _desktopMode.value = next
        engineAdapter.setDesktopMode(currentTab().id, next)
    }

    fun addTab(isIncognito: Boolean = false) {
        val newTab = BrowserTab(
            id = UUID.randomUUID().toString(),
            title = if (isIncognito) "无痕标签" else "新标签页",
            isIncognito = isIncognito,
        )
        _tabs.value = _tabs.value + newTab
        _activeTabIndex.value = _tabs.value.lastIndex
        engineAdapter.setActiveTab(newTab.id)
        _route.value = AppRoute.BROWSER
    }

    fun switchTab(index: Int) {
        if (index in _tabs.value.indices) {
            _activeTabIndex.value = index
            engineAdapter.setActiveTab(_tabs.value[index].id)
            _route.value = AppRoute.BROWSER
        }
    }

    fun closeTab(index: Int) {
        val list = _tabs.value
        if (list.size <= 1) {
            goHome()
            return
        }
        val removed = list[index]
        engineAdapter.destroyTab(removed.id)
        val nextList = list.filterIndexed { i, _ -> i != index }
        _tabs.value = nextList
        val nextIdx = _activeTabIndex.value.coerceAtMost(nextList.lastIndex)
        _activeTabIndex.value = nextIdx
        engineAdapter.setActiveTab(nextList[nextIdx].id)
    }

    fun refreshExtensions() {
        engineAdapter.listExtensions { _extensions.value = it }
    }

    fun installExtensionUrl(urlOrId: String) {
        _extensionStatusMessage.value = "正在下载并转换扩展…"
        engineAdapter.installFromUrlOrCrx(urlOrId) { _, msg ->
            _extensionStatusMessage.value = msg
            refreshExtensions()
        }
    }

    fun installExtensionBytes(bytes: ByteArray, fileName: String) {
        _extensionStatusMessage.value = "正在解析 $fileName…"
        engineAdapter.installFromLocalBytes(bytes, fileName) { _, msg ->
            _extensionStatusMessage.value = msg
            refreshExtensions()
        }
    }

    fun toggleExtension(extensionId: String, enabled: Boolean) {
        engineAdapter.setExtensionEnabled(extensionId, enabled) { refreshExtensions() }
    }

    fun uninstallExtension(extensionId: String) {
        engineAdapter.uninstallExtension(extensionId) { refreshExtensions() }
    }

    fun openExtensionPopup(extensionId: String) {
        engineAdapter.triggerExtensionPopup(extensionId)
    }

    fun createExtensionPopupView(context: Context): View? = engineAdapter.createPopupView(context)

    fun dismissExtensionPopup() {
        engineAdapter.dismissPopup()
    }

    fun clearUiToast() {
        _uiToast.value = null
    }

    fun openDownloaderSheet(): Boolean {
        val media = pickBestDetectedMedia()
        if (media == null) {
            _uiToast.value = "暂未嗅探到可下载的视频流，请先点击播放网页视频"
            return false
        }
        _downloaderMedia.value = media
        return true
    }

    fun closeDownloaderSheet() {
        _downloaderMedia.value = null
    }

    fun addPlaylistGroup(name: String) {
        val trimmed = name.trim()
        if (trimmed.isNotEmpty() && trimmed !in _playlistGroups.value) {
            _playlistGroups.value = _playlistGroups.value + trimmed
        }
    }

    fun startDownload(
        media: DetectedMedia,
        quality: QualityOption,
        editedTitle: String,
        playlistGroup: String,
        keepRawTs: Boolean = false,
    ) {
        _downloaderMedia.value = null
        val safeTitle = editedTitle.ifBlank { media.title }
            .replace(Regex("[\\\\/:*?\"<>|\\r\\n\\t]"), "_")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trimEnd('.', ' ')
            .take(80)
            .trimEnd('.', ' ')
            .ifBlank { "video_${System.currentTimeMillis() % 100000}" }
        val taskId = UUID.randomUUID().toString()
        val cacheDir = File(appContext.filesDir, "dl_cache/$taskId").absolutePath
        val outDir = File(appContext.getExternalFilesDir(null) ?: appContext.filesDir, "downloads/$playlistGroup")
        outDir.mkdirs()
        val ext = if (keepRawTs && quality.url.contains(".m3u8", ignoreCase = true)) "ts" else "mp4"
        val outPath = File(outDir, "$safeTitle.$ext").absolutePath
        val preferredSubUrl = media.subtitles.firstOrNull { it.isDefault }?.url
            ?: media.subtitles.firstOrNull()?.url

        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                CoreBridge.enqueueMediaDownload(
                    taskId = taskId,
                    title = safeTitle,
                    pageUrl = media.pageUrl,
                    streamUrl = quality.url,
                    audioUrl = quality.audioUrl,
                    subtitleUrl = preferredSubUrl,
                    playlistGroup = playlistGroup,
                    cacheDir = cacheDir,
                    outputPath = outPath,
                    referer = media.referer.ifBlank { media.pageUrl },
                    userAgent = media.userAgent,
                    cookie = media.cookie,
                    concurrency = _downloadConcurrency.value,
                    totalBytesEstimate = quality.estimatedBytes,
                )
                MediaDownloadService.refreshNow()
                MediaDownloadService.startTask(appContext, taskId)
                _uiToast.value = "已加入下载：$safeTitle（菜单→下载与媒体库查看）"
            }.onFailure { err ->
                Log.e("ZBrowserDownload", "Failed to enqueue/start download", err)
                _uiToast.value = "下载启动失败：${err.message ?: "未知错误"}"
            }
        }
    }

    fun enqueueManualDownloads(
        rawUrls: String,
        referer: String,
        playlistGroup: String,
    ) {
        val normalizedInput = rawUrls.replace(Regex("\\\\([_,])"), "$1")
        val urls = Regex("https?://[^\\s<>\"'，。！？、）]+", RegexOption.IGNORE_CASE)
            .findAll(normalizedInput)
            .map { it.value.trimEnd(')', ']', '，', '。', '；', ';') }
            .filter { it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true) }
            .distinct()
            .toList()
        if (urls.isEmpty()) {
            _uiToast.value = "请输入至少一条以 http:// 或 https:// 开头的媒体链接"
            return
        }
        val group = playlistGroup.ifBlank { "默认" }
        val refClean = referer.trim()
        viewModelScope.launch(Dispatchers.IO) {
            val outDir = File(appContext.getExternalFilesDir(null) ?: appContext.filesDir, "downloads/$group")
            outDir.mkdirs()
            urls.forEachIndexed { idx, streamUrl ->
                runCatching {
                    val parsedName = runCatching {
                        Uri.parse(streamUrl).lastPathSegment?.substringBeforeLast('.')
                    }.getOrNull().orEmpty().replace(Regex("[\\\\/:*?\"<>|]"), "_").take(48)
                    val title = if (parsedName.isNotBlank() && parsedName != "index" && parsedName != "master") {
                        parsedName
                    } else {
                        "新建下载_${System.currentTimeMillis() % 100000}_${idx + 1}"
                    }
                    val taskId = UUID.randomUUID().toString()
                    val cacheDir = File(appContext.filesDir, "dl_cache/$taskId").absolutePath
                    val outPath = File(outDir, "$title.mp4").absolutePath
                    CoreBridge.enqueueMediaDownload(
                        taskId = taskId,
                        title = title,
                        pageUrl = refClean.ifBlank { streamUrl },
                        streamUrl = streamUrl,
                        audioUrl = null,
                        subtitleUrl = null,
                        playlistGroup = group,
                        cacheDir = cacheDir,
                        outputPath = outPath,
                        referer = refClean,
                        userAgent = "",
                        cookie = "",
                        concurrency = _downloadConcurrency.value,
                        totalBytesEstimate = 0L,
                    )
                    MediaDownloadService.startTask(appContext, taskId)
                }
            }
            MediaDownloadService.refreshNow()
            _uiToast.value = "已添加 ${urls.size} 个下载任务"
        }
    }

    fun openCinemaPlayer(backgroundAudioOnly: Boolean = false): Boolean {
        val media = pickBestDetectedMedia()
        if (media == null) {
            _uiToast.value = "暂未捕获到可接管的视频流，请先点击播放视频后再试"
            return false
        }
        val tab = currentTab()
        val liveSec = maxOf(_liveVideoState.value.currentTimeSec, tab.activeVideoState.currentTimeSec)
        val webTimeMs = (liveSec * 1000.0).toLong().coerceAtLeast(0L)
        val resumePosMs = if (webTimeMs > 1000L) webTimeMs else (lastPlaybackPosByUrl[media.url] ?: 0L)
        currentRawMediaUrl = media.url
        engineAdapter.pauseActiveVideo(tab.id)
        val sessionId = UUID.randomUUID().toString()
        currentProxySessionId = sessionId

        val referer = media.referer.ifBlank { media.pageUrl }
        LocalMediaProxy.registerSessionConfig(
            sessionId = sessionId,
            sourceUrl = media.url,
            referer = referer,
            userAgent = media.userAgent,
            cookie = media.cookie,
        )

        val proxiedQualities = media.variants.map { variant ->
            variant.copy(
                url = LocalMediaProxy.buildProxiedUrl(sessionId, variant.url, media.kind),
                audioUrl = variant.audioUrl?.let { audio ->
                    LocalMediaProxy.buildProxiedUrl(sessionId, audio, MediaKind.MP4)
                },
            )
        }
        val firstRaw = media.variants.firstOrNull()
        val first = proxiedQualities.firstOrNull() ?: QualityOption(
            id = "default",
            label = "高清",
            url = LocalMediaProxy.buildProxiedUrl(sessionId, media.url, media.kind),
        )
        val mimeType = when (media.kind) {
            MediaKind.HLS -> MimeTypes.APPLICATION_M3U8
            MediaKind.DASH -> MimeTypes.APPLICATION_MPD
            MediaKind.MP4 -> MimeTypes.VIDEO_MP4
            MediaKind.WEBM -> MimeTypes.VIDEO_WEBM
            MediaKind.OTHER -> null
        }

        playerController.playMedia(
            streamUrl = first.url,
            title = media.title,
            posterUrl = media.posterUrl,
            qualities = proxiedQualities,
            selectedQualityId = first.id,
            subtitles = media.subtitles,
            sessionId = sessionId,
            startPositionMs = resumePosMs,
            mimeType = mimeType,
            audioUrl = first.audioUrl,
            directFallbackUrl = firstRaw?.url ?: media.url,
            referer = referer,
            userAgent = media.userAgent,
            cookie = media.cookie,
        )
        if (!backgroundAudioOnly) {
            _route.value = AppRoute.PLAYER
        } else {
            playerController.showToast("已切入后台音频播放")
        }
        return true
    }

    fun enterSeamlessFullscreen(): Boolean {
        val tab = currentTab()
        if (tab.activeVideoState.hasVideo) {
            engineAdapter.controlActiveVideo(tab.id, "enterFullscreen")
            _isSeamlessFullscreen.value = true
            return true
        }
        return openCinemaPlayer()
    }

    fun exitSeamlessFullscreen() {
        engineAdapter.controlActiveVideo(currentTab().id, "exitFullscreen")
        _isSeamlessFullscreen.value = false
    }

    fun seamlessTogglePlay() {
        engineAdapter.controlActiveVideo(currentTab().id, "togglePlay")
    }

    fun seamlessSeekTo(posMs: Long) {
        engineAdapter.controlActiveVideo(currentTab().id, "seekTo", value = posMs / 1000.0)
    }

    fun seamlessSeekBy(deltaMs: Long) {
        engineAdapter.controlActiveVideo(currentTab().id, "seekBy", value = deltaMs / 1000.0)
    }

    fun seamlessSetSpeed(rate: Float) {
        engineAdapter.controlActiveVideo(currentTab().id, "setSpeed", value = rate.toDouble())
    }

    fun seamlessSetAspect(mode: AspectRatioMode) {
        val cssFit = when (mode) {
            AspectRatioMode.FILL -> "cover"
            AspectRatioMode.STRETCH -> "fill"
            else -> "contain"
        }
        engineAdapter.controlActiveVideo(currentTab().id, "setAspect", text = cssFit)
    }

    fun seamlessSetLoop(loop: Boolean) {
        engineAdapter.controlActiveVideo(currentTab().id, "setLoop", value = if (loop) 1.0 else 0.0)
    }

    fun switchSeamlessToExoPlayer() {
        exitSeamlessFullscreen()
        openCinemaPlayer()
    }

    fun exitWebFullScreen() {
        engineAdapter.exitWebFullScreen(currentTab().id)
        _isWebFullscreen.value = false
    }

    fun exitCinemaPlayer(keepBackgroundAudio: Boolean) {
        val curPos = playerController.exoPlayer.currentPosition
        if (curPos > 1000L) {
            currentRawMediaUrl?.let { lastPlaybackPosByUrl[it] = curPos }
        }
        if (!keepBackgroundAudio) {
            playerController.pause()
        }
        _route.value = AppRoute.BROWSER
    }

    fun playLocalFile(path: String, title: String) {
        val file = File(path)
        val uri = Uri.fromFile(file).toString()
        val basePath = path.substringBeforeLast('.')
        val sidecarSubs = listOf("vtt", "srt").mapNotNull { ext ->
            val subFile = File("$basePath.$ext")
            if (subFile.exists() && subFile.length() > 0L) {
                SubtitleOption(
                    url = Uri.fromFile(subFile).toString(),
                    label = "本地字幕 ($ext)",
                    lang = "und",
                    isDefault = true,
                )
            } else null
        }

        playerController.playMedia(
            streamUrl = uri,
            title = title,
            posterUrl = "",
            qualities = listOf(QualityOption("local", "本地文件", uri)),
            selectedQualityId = "local",
            subtitles = sidecarSubs,
            sessionId = null,
        )
        _route.value = AppRoute.PLAYER
    }

    fun navigateRoute(route: AppRoute) {
        _route.value = route
    }

    private fun pickBestDetectedMedia(): DetectedMedia? {
        val tab = currentTab()
        val detected = tab.detectedMedia
            .mapIndexed { index, item ->
                val tier = when (item.kind) {
                    MediaKind.HLS, MediaKind.DASH -> 3
                    MediaKind.MP4, MediaKind.WEBM -> 2
                    MediaKind.OTHER -> 1
                }
                Triple(tier, index, item)
            }
            .maxWithOrNull(compareBy<Triple<Int, Int, DetectedMedia>> { it.first }.thenBy { it.second })
            ?.third
        if (detected != null) return detected

        val activeSrc = tab.activeVideoState.currentSrc
        if (activeSrc.startsWith("http://") || activeSrc.startsWith("https://")) {
            val kind = when {
                activeSrc.contains(".m3u8", ignoreCase = true) -> MediaKind.HLS
                activeSrc.contains(".mpd", ignoreCase = true) -> MediaKind.DASH
                activeSrc.contains(".webm", ignoreCase = true) -> MediaKind.WEBM
                else -> MediaKind.MP4
            }
            return DetectedMedia(
                id = UUID.randomUUID().toString(),
                url = activeSrc,
                kind = kind,
                pageUrl = tab.url,
                title = tab.activeVideoState.title.ifBlank { tab.title },
                posterUrl = tab.activeVideoState.poster,
                durationSec = tab.activeVideoState.durationSec,
                referer = tab.url,
                variants = listOf(
                    QualityOption(
                        id = "default",
                        label = "${tab.activeVideoState.videoHeight.takeIf { it > 0 } ?: 720}p",
                        url = activeSrc,
                        width = tab.activeVideoState.videoWidth,
                        height = tab.activeVideoState.videoHeight,
                    )
                ),
            )
        }
        return null
    }

    private fun updateCurrentTab(transform: (BrowserTab) -> BrowserTab) {
        val idx = _activeTabIndex.value
        _tabs.update { current ->
            if (idx !in current.indices) current
            else current.mapIndexed { i, tab -> if (i == idx) transform(tab) else tab }
        }
    }

    override fun onCleared() {
        playerController.release()
        engineAdapter.releaseAll()
        super.onCleared()
    }

    companion object {
        private val KEY_THEME = stringPreferencesKey("theme_mode")
        private val KEY_ACCENT = stringPreferencesKey("accent_palette")
        private val KEY_ADBLOCK = booleanPreferencesKey("adblock")
        private val KEY_SEARCH = stringPreferencesKey("search_engine")
        private val KEY_CONCURRENCY = intPreferencesKey("download_concurrency")
        private val KEY_SWIPE_GESTURES = booleanPreferencesKey("swipe_gestures")
        private val KEY_LONG_PRESS_SPEED = floatPreferencesKey("long_press_speed")
        private val KEY_ENABLE_MEDIA_PANEL = booleanPreferencesKey("enable_media_panel")
        private val KEY_MEDIA_PANEL_POS = stringPreferencesKey("media_panel_pos")
        private val KEY_BG_PLAYBACK = booleanPreferencesKey("background_playback")
    }
}
