package com.zweb.browser.ui

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.util.Log
import android.view.View
import android.webkit.CookieManager
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MimeTypes
import com.zweb.browser.BuildConfig
import com.zweb.browser.R
import com.zweb.browser.bridge.CoreBridge
import com.zweb.browser.browser.AdBlockFilter
import com.zweb.browser.browser.BookshelfHelper
import com.zweb.browser.browser.LocalTxtReaderEngine
import com.zweb.browser.browser.MediaProbePipeline
import com.zweb.browser.browser.MediaSniffRules
import com.zweb.browser.browser.ReaderRuleEngine
import com.zweb.browser.browser.SearchSuggestionClient
import com.zweb.browser.browser.SnifferCallbacks
import com.zweb.browser.browser.UserScriptEngine
import com.zweb.browser.browser.WebTocParser
import com.zweb.browser.data.BrowserRepository
import com.zweb.browser.engine.BrowserEngineAdapter
import com.zweb.browser.engine.BrowserEngineFactory
import com.zweb.browser.model.ActivePageVideoState
import com.zweb.browser.model.AddressBarPosition
import com.zweb.browser.model.AppRoute
import com.zweb.browser.model.AppUpdateInfo
import com.zweb.browser.model.AppUpdateUiState
import com.zweb.browser.model.AspectRatioMode
import com.zweb.browser.model.BookSourceType
import com.zweb.browser.model.BookshelfItem
import com.zweb.browser.model.BookmarkItem
import com.zweb.browser.model.BrowserTab
import com.zweb.browser.model.ClosedTabUndo
import com.zweb.browser.model.DetectedMedia
import com.zweb.browser.model.ElementPickerState
import com.zweb.browser.model.ExternalSchemePrompt
import com.zweb.browser.model.FileChooserPrompt
import com.zweb.browser.model.FindInPageState
import com.zweb.browser.model.GenericDownloadPrompt
import com.zweb.browser.model.HistoryEntry
import com.zweb.browser.model.HttpAuthPrompt
import com.zweb.browser.model.JsDialogPrompt
import com.zweb.browser.model.MediaKind
import com.zweb.browser.model.MediaPanelPosition
import com.zweb.browser.model.OmniboxSuggestion
import com.zweb.browser.model.PageTranslateMode
import com.zweb.browser.model.PageTranslateState
import com.zweb.browser.model.PendingRedirectPrompt
import com.zweb.browser.model.PendingUserScriptInstall
import com.zweb.browser.model.PrivacyShieldConfig
import com.zweb.browser.model.QualityOption
import com.zweb.browser.model.ReaderChapterItem
import com.zweb.browser.model.ReaderConfig
import com.zweb.browser.model.ReaderFontStyle
import com.zweb.browser.model.ReaderModeState
import com.zweb.browser.model.ReaderOfferBanner
import com.zweb.browser.model.ReaderPageMode
import com.zweb.browser.model.ReaderReplaceRule
import com.zweb.browser.model.ReaderSiteRule
import com.zweb.browser.model.ReaderTheme
import com.zweb.browser.model.RecentlyClosedTab
import com.zweb.browser.model.RemoteDownloaderConfig
import com.zweb.browser.model.RemoteDownloaderType
import com.zweb.browser.model.SubtitleOption
import com.zweb.browser.model.SubtitleStyleConfig
import com.zweb.browser.model.TranslateTargetLang
import com.zweb.browser.model.UserScriptItem
import com.zweb.browser.model.UserScriptLogEntry
import com.zweb.browser.model.UserScriptMenuCommand
import com.zweb.browser.model.WebContextMenuTarget
import java.net.InetAddress
import com.zweb.browser.model.WebPageError
import com.zweb.browser.model.WebPermissionPrompt
import com.zweb.browser.network.CronetHttpClient
import com.zweb.browser.player.CinemaPlayerController
import com.zweb.browser.player.DlnaDevice
import com.zweb.browser.proxy.LocalMediaProxy
import com.zweb.browser.proxy.MseRecordingState
import com.zweb.browser.proxy.MseStreamRecorder
import com.zweb.browser.service.GenericFileDownloadManager
import com.zweb.browser.service.MediaDownloadService
import com.zweb.browser.service.MediaExportHelper
import com.zweb.browser.service.MediaPlaybackService
import com.zweb.browser.service.RemoteDownloaderClient
import com.zweb.browser.service.RemotePushResult
import com.zweb.browser.service.SelectedVideoDownload
import com.zweb.browser.ui.theme.AppAppearanceConfig
import com.zweb.browser.ui.theme.AppColorPalette
import com.zweb.browser.ui.theme.AppThemeMode
import com.zweb.browser.update.AppUpdateManager
import uniffi.zbrowser_core.DownloadTaskSnapshot
import uniffi.zbrowser_core.DownloadTaskState
import uniffi.zbrowser_core.FilterListSubscription
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import kotlin.coroutines.resume

private val Context.settingsDataStore by preferencesDataStore(name = "zbrowser_settings")

class BrowserViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext = application.applicationContext
    private val repository = BrowserRepository(appContext)

    private val _appearance = MutableStateFlow(AppAppearanceConfig())
    val appearance: StateFlow<AppAppearanceConfig> = _appearance.asStateFlow()

    private val _prefsLoaded = MutableStateFlow(false)
    val prefsLoaded: StateFlow<Boolean> = _prefsLoaded.asStateFlow()

    private val _onboardingCompleted = MutableStateFlow(true)
    val onboardingCompleted: StateFlow<Boolean> = _onboardingCompleted.asStateFlow()

    private val pendingTabBlockedCounts = ConcurrentHashMap<String, AtomicInteger>()
    @Volatile
    private var tabBlockedFlushJob: Job? = null

    private val _playerLandscape = MutableStateFlow(false)
    val playerLandscape: StateFlow<Boolean> = _playerLandscape.asStateFlow()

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

    private val _desktopModeHosts = MutableStateFlow<Set<String>>(emptySet())
    val desktopModeHosts: StateFlow<Set<String>> = _desktopModeHosts.asStateFlow()

    private val _webDarkMode = MutableStateFlow(true)
    val webDarkMode: StateFlow<Boolean> = _webDarkMode.asStateFlow()

    @Volatile
    private var resolvedAppDarkTheme: Boolean =
        (appContext.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private val _committedTabIds = MutableStateFlow<Set<String>>(emptySet())
    val committedTabIds: StateFlow<Set<String>> = _committedTabIds.asStateFlow()

    fun hasLiveWebView(tabId: String): Boolean = engineAdapter.hasLiveWebView(tabId)

    fun markTabVisualCommitted(tabId: String) {
        if (tabId.isNotBlank()) {
            _committedTabIds.update { it + tabId }
        }
    }

    private val _webTextZoom = MutableStateFlow(100)
    val webTextZoom: StateFlow<Int> = _webTextZoom.asStateFlow()

    private val _findInPageState = MutableStateFlow(FindInPageState())
    val findInPageState: StateFlow<FindInPageState> = _findInPageState.asStateFlow()

    private val _pageTranslateState = MutableStateFlow(PageTranslateState())
    val pageTranslateState: StateFlow<PageTranslateState> = _pageTranslateState.asStateFlow()

    @Volatile
    private var preferredTranslateLang: TranslateTargetLang = TranslateTargetLang.ZH_CN
    @Volatile
    private var preferredTranslateMode: PageTranslateMode = PageTranslateMode.BILINGUAL

    private fun resetPageTranslateUiState() {
        _pageTranslateState.value = PageTranslateState(targetLang = preferredTranslateLang)
    }

    private val _downloadConcurrency = MutableStateFlow(8)
    val downloadConcurrency: StateFlow<Int> = _downloadConcurrency.asStateFlow()

    private val _remoteDownloaderConfig = MutableStateFlow(RemoteDownloaderConfig())
    val remoteDownloaderConfig: StateFlow<RemoteDownloaderConfig> = _remoteDownloaderConfig.asStateFlow()

    private val _remotePushBusy = MutableStateFlow(false)
    val remotePushBusy: StateFlow<Boolean> = _remotePushBusy.asStateFlow()

    private val _probingResources = MutableStateFlow(false)
    val probingResources: StateFlow<Boolean> = _probingResources.asStateFlow()

    private val _swipeGesturesEnabled = MutableStateFlow(true)
    val swipeGesturesEnabled: StateFlow<Boolean> = _swipeGesturesEnabled.asStateFlow()

    private val _pullToRefreshEnabled = MutableStateFlow(true)
    val pullToRefreshEnabled: StateFlow<Boolean> = _pullToRefreshEnabled.asStateFlow()

    private val _autoHideToolbar = MutableStateFlow(true)
    val autoHideToolbar: StateFlow<Boolean> = _autoHideToolbar.asStateFlow()

    private val _searchSuggestionsEnabled = MutableStateFlow(true)
    val searchSuggestionsEnabled: StateFlow<Boolean> = _searchSuggestionsEnabled.asStateFlow()

    private val _readerFontSizeSp = MutableStateFlow(18f)
    val readerFontSizeSp: StateFlow<Float> = _readerFontSizeSp.asStateFlow()

    private val _readerLineHeight = MutableStateFlow(1.75f)
    val readerLineHeight: StateFlow<Float> = _readerLineHeight.asStateFlow()

    private val _readerTheme = MutableStateFlow(ReaderTheme.PAPER)
    val readerTheme: StateFlow<ReaderTheme> = _readerTheme.asStateFlow()

    private val _readerConfig = MutableStateFlow(ReaderConfig())
    val readerConfig: StateFlow<ReaderConfig> = _readerConfig.asStateFlow()

    private val _readerPageTurnEvents = MutableSharedFlow<Int>(extraBufferCapacity = 4)
    val readerPageTurnEvents: SharedFlow<Int> = _readerPageTurnEvents.asSharedFlow()

    private val _readerModeState = MutableStateFlow(ReaderModeState())
    val readerModeState: StateFlow<ReaderModeState> = _readerModeState.asStateFlow()

    val readerSiteRules: StateFlow<List<ReaderSiteRule>> = repository.readerSiteRules
    val readerReplaceRules: StateFlow<List<ReaderReplaceRule>> = repository.readerReplaceRules
    val bookshelf: StateFlow<List<BookshelfItem>> = repository.bookshelf

    private data class PreloadedChapterEntry(
        val finalUrl: String,
        val rawHtml: String,
        val rawState: ReaderModeState,
        val siteRuleSig: String,
        val cachedAtMs: Long,
    )

    private val preloadLock = Any()
    private val preloadCache = object : LinkedHashMap<String, PreloadedChapterEntry>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PreloadedChapterEntry>?): Boolean =
            size > PRELOAD_CACHE_MAX_ENTRIES
    }
    private var preloadNextJob: Job? = null
    @Volatile
    private var rawReaderState: ReaderModeState? = null
    @Volatile
    private var currentPreloadedHtml: Pair<String, String>? = null

    private val _readerOffer = MutableStateFlow<ReaderOfferBanner?>(null)
    val readerOffer: StateFlow<ReaderOfferBanner?> = _readerOffer.asStateFlow()

    private val dismissedOfferUrls = HashSet<String>()
    private val mutedOfferHosts = HashSet<String>()

    @Volatile
    private var pendingReaderTabId: String? = null
    private var pendingReaderJob: Job? = null
    private var pendingProbeJob: Job? = null

    @Volatile
    private var cachedWebTocUrl: String = ""
    @Volatile
    private var cachedWebTocChapters: List<ReaderChapterItem> = emptyList()

    @Volatile
    private var activeTxtBook: LocalTxtReaderEngine.TxtBook? = null
    private val readerChapterSeq = AtomicInteger(0)

    private val _elementPickerState = MutableStateFlow(ElementPickerState())
    val elementPickerState: StateFlow<ElementPickerState> = _elementPickerState.asStateFlow()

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

    private val _uiToast = MutableStateFlow<String?>(null)
    val uiToast: StateFlow<String?> = _uiToast.asStateFlow()

    private val _isWebFullscreen = MutableStateFlow(false)
    val isWebFullscreen: StateFlow<Boolean> = _isWebFullscreen.asStateFlow()

    private val _isSeamlessFullscreen = MutableStateFlow(false)
    val isSeamlessFullscreen: StateFlow<Boolean> = _isSeamlessFullscreen.asStateFlow()

    private val _isInPipMode = MutableStateFlow(false)
    val isInPipMode: StateFlow<Boolean> = _isInPipMode.asStateFlow()

    private var playerReturnRoute: AppRoute = AppRoute.BROWSER
    private var privacyReturnRoute: AppRoute = AppRoute.BROWSER
    private val _enteredPlayerInLandscape = MutableStateFlow(false)

    private val _webSleepTimerMinutes = MutableStateFlow(0)
    val webSleepTimerMinutes: StateFlow<Int> = _webSleepTimerMinutes.asStateFlow()
    private var webSleepJob: Job? = null

    private val _liveVideoState = MutableStateFlow(ActivePageVideoState())
    val liveVideoState: StateFlow<ActivePageVideoState> = _liveVideoState.asStateFlow()

    // Sticky orientation of the active web video (ignores transient 0x0 resets during fullscreen).
    private val _webVideoPortrait = MutableStateFlow(false)
    val webVideoPortrait: StateFlow<Boolean> = _webVideoPortrait.asStateFlow()

    private val _enableMediaPanel = MutableStateFlow(true)
    val enableMediaPanel: StateFlow<Boolean> = _enableMediaPanel.asStateFlow()

    private val _mediaPanelPosition = MutableStateFlow(MediaPanelPosition.VIDEO_BOTTOM_RIGHT)
    val mediaPanelPosition: StateFlow<MediaPanelPosition> = _mediaPanelPosition.asStateFlow()

    private val _addressBarPosition = MutableStateFlow(AddressBarPosition.TOP)
    val addressBarPosition: StateFlow<AddressBarPosition> = _addressBarPosition.asStateFlow()

    private val _backgroundPlaybackEnabled = MutableStateFlow(true)
    val backgroundPlaybackEnabled: StateFlow<Boolean> = _backgroundPlaybackEnabled.asStateFlow()

    private val _lastBlockedPopupUrl = MutableStateFlow<String?>(null)
    val lastBlockedPopupUrl: StateFlow<String?> = _lastBlockedPopupUrl.asStateFlow()
    private var popupBannerJob: Job? = null

    private val _pendingRedirect = MutableStateFlow<PendingRedirectPrompt?>(null)
    val pendingRedirect: StateFlow<PendingRedirectPrompt?> = _pendingRedirect.asStateFlow()

    private val _contextMenuTarget = MutableStateFlow<WebContextMenuTarget?>(null)
    val contextMenuTarget: StateFlow<WebContextMenuTarget?> = _contextMenuTarget.asStateFlow()

    private val _genericDownloadPrompt = MutableStateFlow<GenericDownloadPrompt?>(null)
    val genericDownloadPrompt: StateFlow<GenericDownloadPrompt?> = _genericDownloadPrompt.asStateFlow()

    private val _pendingUserScriptInstall = MutableStateFlow<PendingUserScriptInstall?>(null)
    val pendingUserScriptInstall: StateFlow<PendingUserScriptInstall?> = _pendingUserScriptInstall.asStateFlow()

    private val _userScriptLogs = MutableStateFlow<List<UserScriptLogEntry>>(emptyList())
    val userScriptLogs: StateFlow<List<UserScriptLogEntry>> = _userScriptLogs.asStateFlow()

    private val tabMenuCommands = ConcurrentHashMap<String, List<UserScriptMenuCommand>>()
    private val _activeUserScriptMenuCommands = MutableStateFlow<List<UserScriptMenuCommand>>(emptyList())
    val activeUserScriptMenuCommands: StateFlow<List<UserScriptMenuCommand>> = _activeUserScriptMenuCommands.asStateFlow()

    private val _cachedRequireUrls = MutableStateFlow<Set<String>>(emptySet())
    val cachedRequireUrls: StateFlow<Set<String>> = _cachedRequireUrls.asStateFlow()

    private var requireSyncJob: Job? = null

    private val _externalSchemePrompt = MutableStateFlow<ExternalSchemePrompt?>(null)
    val externalSchemePrompt: StateFlow<ExternalSchemePrompt?> = _externalSchemePrompt.asStateFlow()

    private val _httpAuthPrompt = MutableStateFlow<HttpAuthPrompt?>(null)
    val httpAuthPrompt: StateFlow<HttpAuthPrompt?> = _httpAuthPrompt.asStateFlow()

    private val _webPermissionPrompt = MutableStateFlow<WebPermissionPrompt?>(null)
    val webPermissionPrompt: StateFlow<WebPermissionPrompt?> = _webPermissionPrompt.asStateFlow()

    private val _jsDialogPrompt = MutableStateFlow<JsDialogPrompt?>(null)
    val jsDialogPrompt: StateFlow<JsDialogPrompt?> = _jsDialogPrompt.asStateFlow()

    private val _fileChooserPrompt = MutableStateFlow<FileChooserPrompt?>(null)
    val fileChooserPrompt: StateFlow<FileChooserPrompt?> = _fileChooserPrompt.asStateFlow()

    private val _siteInfoOpen = MutableStateFlow(false)
    val siteInfoOpen: StateFlow<Boolean> = _siteInfoOpen.asStateFlow()

    private val _closedTabUndo = MutableStateFlow<ClosedTabUndo?>(null)
    val closedTabUndo: StateFlow<ClosedTabUndo?> = _closedTabUndo.asStateFlow()
    private var undoCloseJob: Job? = null

    @Volatile
    private var externalIntentReceived: Boolean = false

    private val _adblockSubscriptions = MutableStateFlow<List<FilterListSubscription>>(emptyList())
    val adblockSubscriptions: StateFlow<List<FilterListSubscription>> = _adblockSubscriptions.asStateFlow()

    private val _adblockUpdating = MutableStateFlow(false)
    val adblockUpdating: StateFlow<Boolean> = _adblockUpdating.asStateFlow()

    private val _autoCheckUpdates = MutableStateFlow(true)
    val autoCheckUpdates: StateFlow<Boolean> = _autoCheckUpdates.asStateFlow()

    private val _updateState = MutableStateFlow<AppUpdateUiState>(AppUpdateUiState.Idle)
    val updateState: StateFlow<AppUpdateUiState> = _updateState.asStateFlow()

    @Volatile
    private var skippedUpdateVersion: String = ""
    @Volatile
    private var lastUpdateCheckAtMs: Long = 0L
    private var updateCheckJob: Job? = null
    private var updateDownloadJob: Job? = null
    private val updateDownloadCancelFlag = AtomicBoolean(false)

    private val pendingTabTokenRelays = ConcurrentHashMap<String, Pair<String, CompletableDeferred<String?>>>()

    val bookmarks: StateFlow<List<BookmarkItem>> = repository.bookmarks
    val history: StateFlow<List<HistoryEntry>> = repository.history
    val privacyConfig: StateFlow<PrivacyShieldConfig> = repository.privacyConfig
    val recentlyClosedTabs: StateFlow<List<RecentlyClosedTab>> = repository.recentlyClosedTabs
    val userScripts: StateFlow<List<UserScriptItem>> = repository.userScripts
    val mseRecording: StateFlow<MseRecordingState> = MseStreamRecorder.state

    val playerController = CinemaPlayerController(appContext, viewModelScope)

    private var currentProxySessionId: String? = null
    private var activeDownloadPlaybackTaskId: String? = null
    private var activeDownloadProxySessionId: String? = null
    private var currentProxySessionTabId: String? = null
    private val _currentSourceUrl = MutableStateFlow<String?>(null)
    /** Raw (un-proxied) URL of the source currently loaded in the native player. */
    val currentSourceUrl: StateFlow<String?> = _currentSourceUrl.asStateFlow()
    private var currentRawMediaUrl: String?
        get() = _currentSourceUrl.value
        set(value) { _currentSourceUrl.value = value }
    private val lastPlaybackPosByUrl = ConcurrentHashMap<String, Long>()

    val snifferCallbacks = object : SnifferCallbacks {
        override fun onPageStateChanged(
            tabId: String,
            url: String,
            title: String,
            progress: Int,
            isLoading: Boolean,
            canBack: Boolean,
            canForward: Boolean,
        ) {
            val targetTab = getTabById(tabId) ?: return
            val resolvedUrl = url.ifBlank { targetTab.url }
            val hostChanged = AdBlockFilter.extractHost(resolvedUrl) != AdBlockFilter.extractHost(targetTab.url)
            val cleanIncomingTitle = title.trim().takeUnless { BrowserRepository.isPlaceholderTitle(it) }.orEmpty()
            val resolvedTitle = when {
                resolvedUrl == "about:blank" -> if (targetTab.isIncognito) "无痕标签页" else "新标签页"
                cleanIncomingTitle.isNotBlank() -> cleanIncomingTitle
                !hostChanged && !BrowserRepository.isPlaceholderTitle(targetTab.title) -> targetTab.title
                else -> BrowserRepository.fallbackTitleForUrl(resolvedUrl)
            }
            if (currentTab().id == tabId && (resolvedUrl == "about:blank" || hostChanged)) {
                _liveVideoState.value = ActivePageVideoState()
                if (!_isWebFullscreen.value && !_isSeamlessFullscreen.value) _webVideoPortrait.value = false
                _downloaderMedia.value = null
                if (resolvedUrl == "about:blank") resetPageTranslateUiState()
                playerController.clearWebSubtitle()
            }
            updateTabById(tabId) { tab ->
                tab.copy(
                    url = resolvedUrl,
                    title = resolvedTitle,
                    progress = progress,
                    isLoading = isLoading,
                    canGoBack = canBack,
                    canGoForward = canForward,
                    pageBlockedAdsCount = if (hostChanged) 0 else tab.pageBlockedAdsCount,
                    detectedMedia = if (hostChanged || resolvedUrl == "about:blank") emptyList() else tab.detectedMedia,
                    detectedSubtitles = if (hostChanged || resolvedUrl == "about:blank") emptyList() else tab.detectedSubtitles,
                    activeVideoState = if (hostChanged || resolvedUrl == "about:blank") ActivePageVideoState() else tab.activeVideoState,
                )
            }
            if (currentTab().id == tabId) {
                refreshActiveTabDesktopMode()
            }
            if (!isLoading) {
                repository.saveTabSession(_tabs.value, _activeTabIndex.value)
            }
            if (progress >= 70 && resolvedUrl != "about:blank" && resolvedUrl.isNotBlank()) {
                _committedTabIds.update { it + tabId }
            }
            if (!isLoading &&
                resolvedUrl != "about:blank" &&
                !resolvedUrl.startsWith("chrome-error://") &&
                !resolvedUrl.startsWith("data:") &&
                !resolvedTitle.contains("网页无法打开") &&
                !resolvedTitle.contains("Webpage not available", ignoreCase = true)
            ) {
                repository.recordHistory(resolvedTitle, resolvedUrl, targetTab.isIncognito)
            }
        }

        override fun onMediaDetected(tabId: String, media: DetectedMedia) {
            val targetTab = getTabById(tabId) ?: return
            if (targetTab.url == "about:blank") return
            completePendingTabRelay(targetTab.url, media.url)
            val isActive = currentTab().id == tabId
            val live = if (isActive && _liveVideoState.value.hasVideo) _liveVideoState.value else targetTab.activeVideoState
            updateTabById(tabId) { tab ->
                val isLocalLoopback = MediaSniffRules.isLoopbackOrLocalProxyUrl(media.url)
                val hasRealRemoteStream = tab.detectedMedia.any {
                    MediaSniffRules.isRemotePushableHttpUrl(it.url) && !isLikelyAdVideoSource(it)
                }
                if (isLocalLoopback && hasRealRemoteStream) {
                    return@updateTabById tab
                }
                val mergedSubs = (media.subtitles + tab.detectedSubtitles).distinctBy { it.url }
                val activeW = if (live.videoWidth > 0) live.videoWidth else tab.activeVideoState.videoWidth
                val activeH = if (live.videoHeight > 0) live.videoHeight else tab.activeVideoState.videoHeight
                val activeDur = maxOf(live.durationSec, tab.activeVideoState.durationSec)
                val shouldBackfillActive = !isLikelyAdVideoSource(media) &&
                    (media.url == live.currentSrc || tab.detectedMedia.isEmpty())
                val enrichedW = if (media.videoWidth > 0) media.videoWidth else if (shouldBackfillActive) activeW else 0
                val enrichedH = if (media.videoHeight > 0) media.videoHeight else if (shouldBackfillActive) activeH else 0
                val enrichedDur = if (media.durationSec > 1.0) media.durationSec else if (shouldBackfillActive) activeDur else 0.0
                val enriched = media.copy(
                    subtitles = mergedSubs,
                    videoWidth = enrichedW,
                    videoHeight = enrichedH,
                    durationSec = enrichedDur,
                )
                val dropObsoleteLoopback = MediaSniffRules.isRemotePushableHttpUrl(enriched.url) &&
                    !isLikelyAdVideoSource(enriched)
                val cleanedExisting = tab.detectedMedia.filterNot { existing ->
                    existing.url == enriched.url ||
                        (dropObsoleteLoopback && MediaSniffRules.isLoopbackOrLocalProxyUrl(existing.url))
                }
                val deduped = (cleanedExisting + enriched).takeLast(12)
                tab.copy(detectedMedia = deduped, detectedSubtitles = mergedSubs)
            }
        }

        override fun onSubtitlesDetected(tabId: String, subtitles: List<SubtitleOption>) {
            val targetTab = getTabById(tabId) ?: return
            if (targetTab.url == "about:blank" || subtitles.isEmpty()) return
            updateTabById(tabId) { tab ->
                val mergedTabSubs = (tab.detectedSubtitles + subtitles).distinctBy { it.url }
                val updatedMedia = tab.detectedMedia.map { item ->
                    item.copy(subtitles = (item.subtitles + subtitles).distinctBy { it.url })
                }
                tab.copy(detectedMedia = updatedMedia, detectedSubtitles = mergedTabSubs)
            }
            // Lightly probe subtitle byte sizes in background so the sheet immediately shows KB sizes
            val tabUrl = targetTab.url
            viewModelScope.launch(Dispatchers.IO) {
                val sized = subtitles.map { sub ->
                    MediaProbePipeline.probeSubtitleSize(sub, referer = tabUrl)
                }
                if (sized.any { it.sizeBytes > 0L }) {
                    val sizeMap = sized.associateBy { it.url }
                    updateTabById(tabId) { tab ->
                        val nextSubs = tab.detectedSubtitles.map { s ->
                            val found = sizeMap[s.url]
                            if (found != null && found.sizeBytes > 0L) s.copy(sizeBytes = found.sizeBytes) else s
                        }
                        val nextMedia = tab.detectedMedia.map { m ->
                            m.copy(
                                subtitles = m.subtitles.map { s ->
                                    val found = sizeMap[s.url]
                                    if (found != null && found.sizeBytes > 0L) s.copy(sizeBytes = found.sizeBytes) else s
                                }
                            )
                        }
                        tab.copy(detectedMedia = nextMedia, detectedSubtitles = nextSubs)
                    }
                }
            }
        }

        override fun onActiveVideoStateChanged(tabId: String, state: ActivePageVideoState) {
            val targetTab = getTabById(tabId) ?: return
            if (targetTab.url == "about:blank") return
            if (currentTab().id == tabId) {
                _liveVideoState.value = state
                if (state.videoWidth > 0 && state.videoHeight > 0) {
                    _webVideoPortrait.value = state.videoHeight > state.videoWidth
                }
                MseStreamRecorder.updatePlaybackProgress(state.bufferedSec, state.durationSec)
            }
            val cur = targetTab.activeVideoState
            val metadataChanged = state.hasVideo != cur.hasVideo ||
                state.videoWidth != cur.videoWidth ||
                state.videoHeight != cur.videoHeight ||
                kotlin.math.abs(state.durationSec - cur.durationSec) > 2.0 ||
                (state.currentSrc != cur.currentSrc && state.currentSrc.isNotBlank()) ||
                (state.poster != cur.poster && state.poster.isNotBlank()) ||
                (state.title != cur.title && state.title.isNotBlank())
            if (metadataChanged) {
                updateTabById(tabId) { tab ->
                    val nonAdCount = tab.detectedMedia.count { !isLikelyAdVideoSource(it) }
                    val backfilledMedia = if (state.videoHeight > 0 || state.durationSec > 1.0) {
                        tab.detectedMedia.map { item ->
                            val matches = (state.currentSrc.isNotBlank() && item.url == state.currentSrc) ||
                                (nonAdCount == 1 && !isLikelyAdVideoSource(item))
                            if (!matches) item
                            else {
                                val nextW = if (item.videoWidth > 0) item.videoWidth else state.videoWidth
                                val nextH = if (item.videoHeight > 0) item.videoHeight else state.videoHeight
                                val nextDur = if (item.durationSec > 1.0) item.durationSec else state.durationSec
                                val nextVariants = if (item.variants.size == 1 && item.variants[0].height <= 0 && nextH > 0) {
                                    listOf(
                                        item.variants[0].copy(
                                            width = nextW,
                                            height = nextH,
                                            label = MediaProbePipeline.formatResolutionLabel(nextW, nextH),
                                        )
                                    )
                                } else item.variants
                                item.copy(
                                    videoWidth = nextW,
                                    videoHeight = nextH,
                                    durationSec = nextDur,
                                    variants = nextVariants,
                                )
                            }
                        }
                    } else tab.detectedMedia
                    tab.copy(activeVideoState = state, detectedMedia = backfilledMedia)
                }
            }
        }

        override fun onTokenUpdated(tabId: String, pageUrl: String, freshStreamUrl: String, expiresAtMs: Long) {
            if (tabId == currentProxySessionTabId) {
                currentProxySessionId?.let { sid ->
                    val curHost = AdBlockFilter.extractHost(currentRawMediaUrl ?: "")
                    val nextHost = AdBlockFilter.extractHost(freshStreamUrl)
                    if (curHost.isBlank() || AdBlockFilter.isSameRegistrableSite(curHost, nextHost)) {
                        LocalMediaProxy.updateSessionToken(sid, freshStreamUrl)
                    }
                }
            }
            if (pageUrl.isBlank()) return
            completePendingTabRelay(pageUrl, freshStreamUrl)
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

        override fun onRendererCrashed(tabId: String) {
            val crashedTab = getTabById(tabId) ?: return
            _committedTabIds.update { it - tabId }
            engineAdapter.destroyTab(tabId)
            if (crashedTab.url.startsWith("http", ignoreCase = true)) {
                engineAdapter.loadUrl(tabId, crashedTab.url)
            }
            updateTabById(tabId) {
                it.copy(
                    isLoading = false,
                    progress = 0,
                    surfaceGeneration = it.surfaceGeneration + 1,
                )
            }
            if (currentTab().id == tabId) {
                _uiToast.value = "网页进程异常已自动恢复"
            }
        }

        override fun onWebFullScreenChanged(tabId: String, isFullscreen: Boolean) {
            if (currentTab().id == tabId || !isFullscreen) {
                _isWebFullscreen.value = isFullscreen
            }
        }

        override fun onAdBlocked(tabId: String, url: String) {
            repository.incrementBlockedAd()
            pendingTabBlockedCounts.getOrPut(tabId) { AtomicInteger(0) }.incrementAndGet()
            scheduleTabBlockedFlush()
        }

        override fun onTrackerCleaned(tabId: String, originalUrl: String) {
            repository.incrementBlockedTracker()
        }

        override fun onPopupBlocked(tabId: String, blockedUrl: String) {
            repository.incrementBlockedPopup()
            pendingTabBlockedCounts.getOrPut(tabId) { AtomicInteger(0) }.incrementAndGet()
            scheduleTabBlockedFlush()
            if (currentTab().id == tabId) {
                _lastBlockedPopupUrl.value = blockedUrl
                popupBannerJob?.cancel()
                popupBannerJob = viewModelScope.launch {
                    delay(3500L)
                    _lastBlockedPopupUrl.value = null
                }
            }
        }

        override fun onPageNavigationStarted(tabId: String, url: String) {
            if (currentTab().id == tabId) {
                _liveVideoState.value = ActivePageVideoState()
                if (!_isWebFullscreen.value && !_isSeamlessFullscreen.value) _webVideoPortrait.value = false
                _downloaderMedia.value = null
                _findInPageState.value = FindInPageState()
                resetPageTranslateUiState()
                playerController.clearWebSubtitle()
            }
            if (_jsDialogPrompt.value?.tabId == tabId) {
                _jsDialogPrompt.value = null
            }
            updateTabById(tabId) { tab ->
                tab.copy(
                    detectedMedia = emptyList(),
                    detectedSubtitles = emptyList(),
                    activeVideoState = ActivePageVideoState(),
                    pageBlockedAdsCount = 0,
                    tokenSessionJson = "",
                )
            }
            if (currentTab().id == tabId) {
                refreshActiveTabDesktopMode()
            }
        }

        override fun onTokenSessionCaptured(tabId: String, sessionJson: String) {
            val targetTab = getTabById(tabId) ?: return
            if (targetTab.url == "about:blank") return
            updateTabById(tabId) { it.copy(tokenSessionJson = sessionJson) }
        }

        override fun onSignedTokenRefreshed(
            tabId: String,
            token: String,
            expires: String,
            tokenPath: String,
            vid: String,
        ) {
            val targetTab = getTabById(tabId) ?: return
            if (targetTab.url == "about:blank") return
            var latestRefreshedUrl = ""
            val expNum = expires.toLongOrNull() ?: 0L
            val expiresAtMs = if (expNum in 1..999_999_999_999L) expNum * 1000L else expNum

            fun patchMediaItem(item: DetectedMedia): DetectedMedia {
                if (item.kind != MediaKind.HLS && !item.url.contains(".m3u8", ignoreCase = true)) {
                    return item
                }
                val nextUrl = MediaSniffRules.applyFreshTokenToUrl(item.url, token, expires, tokenPath, vid)
                val nextVariants = item.variants.map { v ->
                    val patchedVarUrl = MediaSniffRules.applyFreshTokenToUrl(v.url, token, expires, tokenPath, vid)
                    if (patchedVarUrl != v.url) v.copy(url = patchedVarUrl) else v
                }
                if (nextUrl != item.url && latestRefreshedUrl.isEmpty()) {
                    latestRefreshedUrl = nextUrl
                }
                return if (nextUrl != item.url || nextVariants != item.variants) {
                    item.copy(
                        url = nextUrl,
                        variants = nextVariants,
                        tokenExpiresAtMs = if (expiresAtMs > 0L) expiresAtMs else item.tokenExpiresAtMs,
                    )
                } else item
            }

            updateTabById(tabId) { tab ->
                val patchedList = tab.detectedMedia.map(::patchMediaItem)
                if (patchedList == tab.detectedMedia) tab else tab.copy(detectedMedia = patchedList)
            }
            if (currentTab().id == tabId) {
                _downloaderMedia.update { cur -> cur?.let(::patchMediaItem) }
            }

            val pageUrl = targetTab.url
            val streamForLease = latestRefreshedUrl
            if (streamForLease.isNotEmpty()) {
                completePendingTabRelay(pageUrl, streamForLease)
                if (currentProxySessionTabId == tabId) {
                    currentProxySessionId?.let { sid ->
                        LocalMediaProxy.updateSessionToken(sid, streamForLease)
                    }
                }
                viewModelScope.launch(Dispatchers.IO) {
                    MediaDownloadService.tasks.value
                        .filter { it.pageUrl == pageUrl }
                        .forEach { task ->
                            runCatching {
                                CoreBridge.engine.updateTaskToken(task.taskId, streamForLease, expiresAtMs)
                            }
                        }
                }
            }
        }

        override fun onExternalRedirectRequested(tabId: String, sourceHost: String, targetUrl: String, isKnownAd: Boolean) {
            repository.incrementBlockedPopup()
            updateTabById(tabId) { it.copy(pageBlockedAdsCount = it.pageBlockedAdsCount + 1) }
            if (currentTab().id == tabId) {
                _pendingRedirect.value = PendingRedirectPrompt(
                    sourceHost = sourceHost,
                    targetUrl = targetUrl,
                    targetHost = AdBlockFilter.extractHost(targetUrl).ifBlank { targetUrl },
                    isKnownAd = isKnownAd,
                )
            }
        }

        override fun onOpenNewTabRequested(url: String, isIncognito: Boolean) {
            openUrlInNewTab(url, isIncognito)
        }

        override fun onContextMenuRequested(tabId: String, target: WebContextMenuTarget) {
            if (currentTab().id == tabId) {
                _contextMenuTarget.value = target
            }
        }

        override fun onFileChooserRequested(tabId: String, prompt: FileChooserPrompt) {
            _fileChooserPrompt.value = prompt
        }

        override fun onGenericDownloadRequested(tabId: String, prompt: GenericDownloadPrompt) {
            if (currentTab().id == tabId) {
                _genericDownloadPrompt.value = prompt
            }
        }

        override fun onUserScriptUrlIntercepted(tabId: String, url: String) {
            if (currentTab().id == tabId) {
                previewUserScriptFromUrl(url)
            }
        }

        override fun onExternalAppSchemeRequested(tabId: String, prompt: ExternalSchemePrompt) {
            if (currentTab().id == tabId) {
                _externalSchemePrompt.value = prompt
            }
        }

        override fun onHttpAuthRequested(tabId: String, prompt: HttpAuthPrompt) {
            _httpAuthPrompt.value = prompt
        }

        override fun onWebPermissionRequested(tabId: String, prompt: WebPermissionPrompt) {
            _webPermissionPrompt.value = prompt
        }

        override fun onJsDialogRequested(tabId: String, prompt: JsDialogPrompt) {
            _jsDialogPrompt.value = prompt
        }

        override fun onFindInPageUpdated(
            tabId: String,
            activeMatchOrdinal: Int,
            numberOfMatches: Int,
            isDoneCounting: Boolean,
        ) {
            if (currentTab().id == tabId) {
                _findInPageState.value = FindInPageState(
                    activeMatchOrdinal = activeMatchOrdinal,
                    numberOfMatches = numberOfMatches,
                    isDoneCounting = isDoneCounting,
                )
            }
        }

        override fun onPageError(tabId: String, error: WebPageError?) {
            updateTabById(tabId) { it.copy(pageError = error) }
        }

        override fun onPageCommitted(tabId: String, url: String) {
            if (url.isNotBlank() && url != "about:blank") {
                _committedTabIds.update { it + tabId }
            }
            if (currentTab().id == tabId && pendingReaderTabId != tabId) {
                val curOffer = _readerOffer.value
                if (curOffer != null && curOffer.url != url) {
                    _readerOffer.value = null
                }
            }
        }

        override fun onPageFinishedForReader(tabId: String, url: String) {
            val curReader = _readerModeState.value
            if (pendingReaderTabId == tabId && curReader.visible && !curReader.isLocalTxt) {
                pendingReaderJob?.cancel()
                pendingReaderJob = viewModelScope.launch {
                    delay(260L)
                    if (pendingReaderTabId != tabId || currentTab().id != tabId) return@launch
                    val siteRule = ReaderRuleEngine.findMatchingSiteRule(repository.readerSiteRules.value, url)
                    val siteRuleJson = ReaderRuleEngine.toExtractorRuleJson(siteRule)
                    engineAdapter.extractReaderMode(tabId, siteRuleJson) { extracted ->
                        pendingReaderTabId = null
                        if (extracted.errorMessage != null || !extracted.visible) {
                            _readerModeState.update { it.copy(loading = false) }
                            _uiToast.value = extracted.errorMessage ?: "章节正文提取失败"
                        } else {
                            currentPreloadedHtml = null
                            applyExtractedWebReaderState(extracted)
                        }
                    }
                }
                return
            }
            if (tabId == currentTab().id && !_readerModeState.value.visible) {
                pendingProbeJob?.cancel()
                pendingProbeJob = viewModelScope.launch {
                    delay(480L)
                    if (tabId == currentTab().id && !_readerModeState.value.visible) {
                        engineAdapter.probeReadablePage(tabId)
                    }
                }
            }
        }

        override fun onReadablePageDetected(
            tabId: String,
            url: String,
            title: String,
            isNovel: Boolean,
            hasNextChapter: Boolean,
        ) {
            if (tabId != currentTab().id || _readerModeState.value.visible) return
            val host = AdBlockFilter.extractHost(url)
            if (url in dismissedOfferUrls || (host.isNotBlank() && host in mutedOfferHosts)) return
            _readerOffer.value = ReaderOfferBanner(
                tabId = tabId,
                url = url,
                host = host,
                title = title,
                isNovel = isNovel,
                hasNextChapter = hasNextChapter,
            )
        }

        override fun onPageTranslateStatusChanged(tabId: String, state: PageTranslateState) {
            if (currentTab().id != tabId) return
            val cur = _pageTranslateState.value
            if (!cur.barVisible) return
            _pageTranslateState.value = state.copy(barVisible = true)
        }

        override fun onElementPicked(
            tabId: String,
            host: String,
            selector: String,
            tagName: String,
            matchCount: Int,
            canExpandParent: Boolean,
        ) {
            if (currentTab().id != tabId || !_elementPickerState.value.active) return
            _elementPickerState.value = ElementPickerState(
                active = true,
                host = host,
                selectedSelector = selector,
                tagName = tagName,
                matchCount = matchCount,
                canExpandParent = canExpandParent,
            )
        }

        override fun onUserScriptLog(
            scriptId: String,
            scriptName: String,
            level: String,
            message: String,
            pageUrl: String,
        ) {
            appendUserScriptLog(scriptId, scriptName, level, message, pageUrl)
        }

        override fun onUserScriptNotification(
            scriptName: String,
            title: String,
            text: String,
        ) {
            _uiToast.value = "$title: $text".take(120)
        }

        override fun onUserScriptMenuCommandsChanged(
            tabId: String,
            commands: List<UserScriptMenuCommand>,
        ) {
            if (commands.isEmpty()) {
                tabMenuCommands.remove(tabId)
            } else {
                tabMenuCommands[tabId] = commands
            }
            if (currentTab().id == tabId) {
                _activeUserScriptMenuCommands.value = commands
            }
        }
    }

    private val engineAdapter: BrowserEngineAdapter = BrowserEngineFactory.create(
        context = appContext,
        callbacks = snifferCallbacks,
    )

    val engineName: String get() = engineAdapter.engineName

    init {
        MediaDownloadService.activeTabRelayProvider = { pageUrl, currentStreamUrl, _ ->
            val key = normalizeRelayPageUrl(pageUrl)
            val openTab = _tabs.value.firstOrNull {
                it.url == pageUrl || normalizeRelayPageUrl(it.url) == key
            }
            if (openTab == null || openTab.url == "about:blank") {
                null
            } else {
                val deferred = CompletableDeferred<String?>()
                pendingTabTokenRelays[key] = currentStreamUrl to deferred
                try {
                    engineAdapter.triggerTokenRefresh(openTab.id)
                    withTimeoutOrNull(5_000L) { deferred.await() }
                } finally {
                    pendingTabTokenRelays.remove(key)
                }
            }
        }
        playerController.onSubtitleStyleChanged = { style ->
            viewModelScope.launch {
                appContext.settingsDataStore.edit {
                    it[KEY_SUB_FONT_SIZE] = style.fontSizeSp
                    it[KEY_SUB_BG_ALPHA] = style.bgAlpha
                    it[KEY_SUB_BOTTOM_FRACTION] = style.bottomPaddingFraction
                }
            }
        }
        loadPreferences()
        engineAdapter.setUserScriptStorage(
            getter = { sid, key -> repository.getUserScriptValue(sid, key) },
            setter = { sid, key, valueJson -> repository.setUserScriptValue(sid, key, valueJson) },
            deleter = { sid, key -> repository.deleteUserScriptValue(sid, key) },
            lister = { sid -> repository.listUserScriptKeys(sid) },
        )
        viewModelScope.launch {
            repository.userScripts.collect { scripts ->
                engineAdapter.setUserScripts(scripts)
                syncUserScriptRequires(scripts, forceRefresh = false)
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { engineAdapter.preloadAssets() }
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                repository.awaitCriticalLoad()
                val adDir = File(appContext.filesDir, "adblock_lists").apply { mkdirs() }
                _adblockSubscriptions.value = CoreBridge.initAdblockStorage(adDir.absolutePath)
                val customRules = repository.privacyConfig.value.customAdRules
                if (customRules.isNotEmpty()) {
                    CoreBridge.installAdRules(customRules)
                }
                AdBlockFilter.clearDecisionCache()
                engineAdapter.applyPrivacyConfig(repository.privacyConfig.value)
                delay(1_500L)
                val updated = CoreBridge.refreshAdblockSubscriptions(force = false)
                _adblockSubscriptions.value = updated
                AdBlockFilter.clearDecisionCache()
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            delay(350L)
            CronetHttpClient.init(appContext)
            runCatching {
                val dbDir = File(appContext.filesDir, "downloads_db").apply { mkdirs() }
                CoreBridge.initStorage(dbDir.absolutePath)
                GenericFileDownloadManager.init(appContext)
                MediaDownloadService.refreshNow(appContext)
                MediaDownloadService.resumePendingMuxesIfNeeded(appContext)
                MseStreamRecorder.cleanupStaleRecordings(appContext)
            }
        }
    }

    private fun scheduleTabBlockedFlush() {
        if (tabBlockedFlushJob?.isActive == true) return
        tabBlockedFlushJob = viewModelScope.launch {
            delay(350L)
            if (pendingTabBlockedCounts.isEmpty()) return@launch
            val snapshot = mutableMapOf<String, Int>()
            pendingTabBlockedCounts.forEach { (id, counter) ->
                val delta = counter.getAndSet(0)
                if (delta > 0) snapshot[id] = delta
            }
            if (snapshot.isNotEmpty()) {
                _tabs.update { current ->
                    current.map { tab ->
                        val delta = snapshot[tab.id] ?: 0
                        if (delta > 0) tab.copy(pageBlockedAdsCount = tab.pageBlockedAdsCount + delta) else tab
                    }
                }
            }
        }
    }

    fun flushRepositoryNow() {
        repository.flushNow()
    }

    private fun loadPreferences() {
        viewModelScope.launch {
            try {
                val prefs = coroutineScope {
                    val criticalJob = async(Dispatchers.IO) { repository.awaitCriticalLoad() }
                    val prefsJob = async(Dispatchers.IO) { appContext.settingsDataStore.data.first() }
                    criticalJob.await()
                    prefsJob.await()
                }
                val mode = prefs[KEY_THEME]?.let { runCatching { AppThemeMode.valueOf(it) }.getOrNull() } ?: AppThemeMode.SYSTEM
                val systemDark = (appContext.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
                resolvedAppDarkTheme = when (mode) {
                    AppThemeMode.SYSTEM -> systemDark
                    AppThemeMode.LIGHT -> false
                    AppThemeMode.DARK -> true
                }
                val palette = AppColorPalette.fromStored(prefs[KEY_ACCENT])
                val onboardingDone = prefs[KEY_ONBOARDING_DONE] ?: false
                val adBlock = prefs[KEY_ADBLOCK] ?: true
                val search = prefs[KEY_SEARCH] ?: "https://www.google.com/search?q=%s"
                val concurrency = prefs[KEY_CONCURRENCY] ?: 8
                val swipe = prefs[KEY_SWIPE_GESTURES] ?: true
                val pullToRefresh = prefs[KEY_PULL_TO_REFRESH] ?: true
                val autoHide = prefs[KEY_AUTO_HIDE_TOOLBAR] ?: true
                val searchSuggest = prefs[KEY_SEARCH_SUGGESTIONS] ?: true
                val readerSize = (prefs[KEY_READER_FONT_SIZE] ?: 18f).coerceIn(14f, 28f)
                val readerLH = (prefs[KEY_READER_LINE_HEIGHT] ?: 1.75f).coerceIn(1.35f, 2.2f)
                val readerThemeVal = prefs[KEY_READER_THEME]?.let {
                    runCatching { ReaderTheme.valueOf(it) }.getOrNull()
                } ?: ReaderTheme.PAPER
                val readerParaSpacing = (prefs[KEY_READER_PARA_SPACING] ?: 14f).coerceIn(6f, 28f)
                val readerHPadding = (prefs[KEY_READER_H_PADDING] ?: 20f).coerceIn(12f, 36f)
                val readerIndent = prefs[KEY_READER_INDENT] ?: true
                val readerBold = prefs[KEY_READER_BOLD] ?: false
                val readerFontStyle = prefs[KEY_READER_FONT_STYLE]?.let {
                    runCatching { ReaderFontStyle.valueOf(it) }.getOrNull()
                } ?: ReaderFontStyle.SYSTEM
                val readerPageMode = prefs[KEY_READER_PAGE_MODE]?.let {
                    runCatching { ReaderPageMode.valueOf(it) }.getOrNull()
                } ?: ReaderPageMode.SCROLL
                val readerVolPaging = prefs[KEY_READER_VOL_PAGING] ?: true
                val readerKeepScreenOn = prefs[KEY_READER_KEEP_SCREEN_ON] ?: true
                val readerFollowSysBright = prefs[KEY_READER_FOLLOW_SYS_BRIGHTNESS] ?: true
                val readerCustomBright = (prefs[KEY_READER_CUSTOM_BRIGHTNESS] ?: 0.5f).coerceIn(0.05f, 1.0f)
                val readerAutoScrollSpeed = (prefs[KEY_READER_AUTO_SCROLL_SPEED] ?: 65f).coerceIn(25f, 180f)
                val readerAutoNextChapter = prefs[KEY_READER_AUTO_NEXT_CHAPTER] ?: true
                val readerPreloadNext = prefs[KEY_READER_PRELOAD_NEXT] ?: true
                val longSpeed = prefs[KEY_LONG_PRESS_SPEED] ?: 2.0f
                val mediaPanel = prefs[KEY_ENABLE_MEDIA_PANEL] ?: true
                val mediaPos = prefs[KEY_MEDIA_PANEL_POS]?.let { runCatching { MediaPanelPosition.valueOf(it) }.getOrNull() }
                    ?: MediaPanelPosition.VIDEO_BOTTOM_RIGHT
                val addrBarPos = prefs[KEY_ADDRESS_BAR_POSITION]?.let {
                    runCatching { AddressBarPosition.valueOf(it) }.getOrNull()
                } ?: AddressBarPosition.TOP
                val bgPlay = prefs[KEY_BG_PLAYBACK] ?: true
                val remoteType = prefs[KEY_REMOTE_DL_TYPE]?.let {
                    runCatching { RemoteDownloaderType.valueOf(it) }.getOrNull()
                } ?: RemoteDownloaderType.STREAMDOCK
                val remoteUrl = prefs[KEY_REMOTE_DL_URL].orEmpty()
                val remoteSecret = prefs[KEY_REMOTE_DL_SECRET].orEmpty()
                val subFontSize = (prefs[KEY_SUB_FONT_SIZE] ?: 18f).coerceIn(12f, 32f)
                val subBgAlpha = (prefs[KEY_SUB_BG_ALPHA] ?: 0f).coerceIn(0f, 1f)
                val subBottomFrac = (prefs[KEY_SUB_BOTTOM_FRACTION] ?: 0.06f).coerceIn(0.05f, 0.35f)
                val webDark = prefs[KEY_WEB_DARK_MODE] ?: true
                val webZoom = (prefs[KEY_WEB_TEXT_ZOOM] ?: 100).coerceIn(85, 150)
                val desktopHosts = prefs[KEY_DESKTOP_HOSTS]
                    ?.mapNotNull { desktopSiteKey(it).takeIf(String::isNotEmpty) }
                    ?.toSet()
                    ?: emptySet()
                val autoUpdates = prefs[KEY_AUTO_CHECK_UPDATES] ?: true
                val lastUpdateCheckMs = prefs[KEY_LAST_UPDATE_CHECK_MS] ?: 0L
                val skippedVer = prefs[KEY_SKIPPED_UPDATE_VERSION].orEmpty()

                _appearance.value = AppAppearanceConfig(mode, palette)
                _onboardingCompleted.value = onboardingDone
                _adBlockEnabled.value = adBlock
                _searchEngine.value = search
                _downloadConcurrency.value = concurrency
                _swipeGesturesEnabled.value = swipe
                _pullToRefreshEnabled.value = pullToRefresh
                _autoHideToolbar.value = autoHide
                _searchSuggestionsEnabled.value = searchSuggest
                _readerFontSizeSp.value = readerSize
                _readerLineHeight.value = readerLH
                _readerTheme.value = readerThemeVal
                _readerConfig.value = ReaderConfig(
                    fontSizeSp = readerSize,
                    lineHeightRatio = readerLH,
                    paragraphSpacingDp = readerParaSpacing,
                    horizontalPaddingDp = readerHPadding,
                    firstLineIndent = readerIndent,
                    boldText = readerBold,
                    fontStyle = readerFontStyle,
                    theme = readerThemeVal,
                    pageMode = readerPageMode,
                    volumeKeyPaging = readerVolPaging,
                    keepScreenOn = readerKeepScreenOn,
                    followSystemBrightness = readerFollowSysBright,
                    customBrightness = readerCustomBright,
                    autoScrollSpeedPxPerSec = readerAutoScrollSpeed,
                    autoNextChapter = readerAutoNextChapter,
                    preloadNextChapter = readerPreloadNext,
                )
                _longPressSpeed.value = longSpeed
                _enableMediaPanel.value = mediaPanel
                _mediaPanelPosition.value = mediaPos
                _addressBarPosition.value = addrBarPos
                _backgroundPlaybackEnabled.value = bgPlay
                _webDarkMode.value = webDark
                _webTextZoom.value = webZoom
                _desktopModeHosts.value = desktopHosts
                _autoCheckUpdates.value = autoUpdates
                lastUpdateCheckAtMs = lastUpdateCheckMs
                skippedUpdateVersion = skippedVer
                _remoteDownloaderConfig.value = RemoteDownloaderConfig(
                    type = remoteType,
                    serverUrl = remoteUrl,
                    secret = remoteSecret,
                )

                val cfg = repository.privacyConfig.value.copy(adBlockEnabled = adBlock)
                engineAdapter.applyPrivacyConfig(cfg)
                engineAdapter.setAdBlockEnabled(adBlock)
                engineAdapter.setWebTextZoom(webZoom)
                engineAdapter.setDesktopModeHosts(desktopHosts)
                engineAdapter.setWebDarkMode(resolvedAppDarkTheme && webDark)
                engineAdapter.setPullToRefreshEnabled(pullToRefresh)
                refreshActiveTabDesktopMode()
                playerController.applyGesturePreferences(swipe, longSpeed)
                playerController.applySubtitleStyle(
                    SubtitleStyleConfig(
                        fontSizeSp = subFontSize,
                        bgAlpha = subBgAlpha,
                        bottomPaddingFraction = subBottomFrac,
                    )
                )

                val savedSession = repository.restoredTabSession
                val currentInitial = _tabs.value
                val untouchedInitial = currentInitial.size == 1 &&
                    currentInitial.first().url == "about:blank" &&
                    !externalIntentReceived
                if (untouchedInitial && savedSession != null && savedSession.tabs.isNotEmpty()) {
                    val restoredIdx = savedSession.activeIndex.coerceIn(0, savedSession.tabs.lastIndex)
                    val restoredList = savedSession.tabs.mapIndexed { idx, pt ->
                        val url = pt.url.ifBlank { "about:blank" }
                        val isActiveHttp = idx == restoredIdx && url.startsWith("http", ignoreCase = true)
                        BrowserTab(
                            id = pt.id.ifBlank { UUID.randomUUID().toString() },
                            url = url,
                            title = pt.title.ifBlank { "新标签页" },
                            isLoading = isActiveHttp,
                            progress = if (isActiveHttp) 12 else 0,
                        )
                    }
                    _tabs.value = restoredList
                    _activeTabIndex.value = restoredIdx
                    val activeRestored = restoredList[restoredIdx]
                    engineAdapter.setActiveTab(activeRestored.id)
                    if (activeRestored.url.startsWith("http", ignoreCase = true)) {
                        engineAdapter.loadUrl(activeRestored.id, activeRestored.url)
                    }
                }

                viewModelScope.launch(Dispatchers.IO) {
                    runCatching { AppUpdateManager.cleanupOldUpdateApks(appContext, BuildConfig.VERSION_NAME) }
                }
                if (onboardingDone && autoUpdates) {
                    viewModelScope.launch {
                        delay(1_500L)
                        checkForAppUpdate(manual = false)
                    }
                }
            } finally {
                _prefsLoaded.value = true
            }
        }
    }

    fun completeOnboarding(enablePrivacyShield: Boolean) {
        _onboardingCompleted.value = true
        setAdBlockEnabled(enablePrivacyShield)
        setPopupBlockerEnabled(enablePrivacyShield)
        viewModelScope.launch {
            appContext.settingsDataStore.edit { it[KEY_ONBOARDING_DONE] = true }
        }
    }

    fun setAddressBarPosition(position: AddressBarPosition) {
        _addressBarPosition.value = position
        viewModelScope.launch {
            appContext.settingsDataStore.edit { it[KEY_ADDRESS_BAR_POSITION] = position.name }
        }
    }

    fun setWebDarkMode(enabled: Boolean) {
        _webDarkMode.value = enabled
        engineAdapter.setWebDarkMode(resolvedAppDarkTheme && enabled)
        viewModelScope.launch {
            appContext.settingsDataStore.edit { it[KEY_WEB_DARK_MODE] = enabled }
        }
    }

    fun syncResolvedDarkTheme(isDarkTheme: Boolean) {
        if (resolvedAppDarkTheme == isDarkTheme) return
        resolvedAppDarkTheme = isDarkTheme
        engineAdapter.setWebDarkMode(isDarkTheme && _webDarkMode.value)
    }

    fun setWebTextZoom(percent: Int) {
        val clamped = percent.coerceIn(85, 150)
        _webTextZoom.value = clamped
        engineAdapter.setWebTextZoom(clamped)
        viewModelScope.launch {
            appContext.settingsDataStore.edit { it[KEY_WEB_TEXT_ZOOM] = clamped }
        }
    }

    fun setAutoCheckUpdates(enabled: Boolean) {
        _autoCheckUpdates.value = enabled
        viewModelScope.launch {
            appContext.settingsDataStore.edit { it[KEY_AUTO_CHECK_UPDATES] = enabled }
        }
    }

    fun checkForAppUpdateIfDue() {
        if (!_prefsLoaded.value || !_onboardingCompleted.value || !_autoCheckUpdates.value) return
        val now = System.currentTimeMillis()
        if (now - lastUpdateCheckAtMs >= AppUpdateManager.AUTO_CHECK_INTERVAL_MS) {
            checkForAppUpdate(manual = false)
        }
    }

    fun checkForAppUpdate(manual: Boolean) {
        val cur = _updateState.value
        if (cur is AppUpdateUiState.Checking ||
            cur is AppUpdateUiState.Downloading ||
            cur is AppUpdateUiState.Verifying
        ) {
            if (manual && (cur is AppUpdateUiState.Downloading || cur is AppUpdateUiState.Verifying)) {
                openUpdateSheet()
            }
            return
        }
        if (!manual && (cur is AppUpdateUiState.Available || cur is AppUpdateUiState.ReadyToInstall)) {
            return
        }
        _updateState.value = AppUpdateUiState.Checking
        updateCheckJob?.cancel()
        updateCheckJob = viewModelScope.launch(Dispatchers.IO) {
            CronetHttpClient.init(appContext)
            val result = runCatching {
                AppUpdateManager.fetchLatestUpdate(
                    currentVersionName = BuildConfig.VERSION_NAME,
                    preferredAbis = Build.SUPPORTED_ABIS.toList(),
                )
            }
            result.onSuccess { checkResult ->
                val now = System.currentTimeMillis()
                lastUpdateCheckAtMs = now
                runCatching {
                    appContext.settingsDataStore.edit { it[KEY_LAST_UPDATE_CHECK_MS] = now }
                }
                when (checkResult) {
                    is AppUpdateManager.CheckResult.UpdateAvailable -> {
                        val info = checkResult.info
                        val shouldShow = manual || !info.versionName.equals(skippedUpdateVersion, ignoreCase = true)
                        _updateState.value = AppUpdateUiState.Available(info = info, showSheet = shouldShow)
                    }
                    AppUpdateManager.CheckResult.UpToDate -> {
                        _updateState.value = if (manual) {
                            AppUpdateUiState.UpToDate(currentVersion = BuildConfig.VERSION_NAME, checkedAtMs = now)
                        } else {
                            AppUpdateUiState.Idle
                        }
                    }
                }
            }.onFailure { err ->
                _updateState.value = if (manual) {
                    AppUpdateUiState.Error(
                        message = err.message ?: "检查更新失败，请检查网络后重试",
                        info = null,
                        showSheet = true,
                    )
                } else {
                    AppUpdateUiState.Idle
                }
            }
        }
    }

    fun startUpdateDownload() {
        val info: AppUpdateInfo = when (val cur = _updateState.value) {
            is AppUpdateUiState.Available -> cur.info
            is AppUpdateUiState.Error -> cur.info ?: return
            else -> return
        }
        if (updateDownloadJob?.isActive == true) return
        updateDownloadCancelFlag.set(false)
        _updateState.value = AppUpdateUiState.Downloading(
            info = info,
            downloadedBytes = 0L,
            totalBytes = info.sizeBytes,
            showSheet = true,
        )
        updateDownloadJob = viewModelScope.launch(Dispatchers.IO) {
            var lastEmitMs = 0L
            try {
                val (apkFile, inspection) = AppUpdateManager.downloadAndVerifyApk(
                    context = appContext,
                    info = info,
                    shouldCancel = { updateDownloadCancelFlag.get() },
                    onProgress = { downloaded, total ->
                        val now = System.currentTimeMillis()
                        if (now - lastEmitMs >= 120L || (total > 0L && downloaded >= total)) {
                            lastEmitMs = now
                            val currentShow = _updateState.value.showSheet
                            val resolvedTotal = if (total > 0L) total else info.sizeBytes
                            _updateState.value = AppUpdateUiState.Downloading(
                                info = info,
                                downloadedBytes = downloaded,
                                totalBytes = resolvedTotal,
                                showSheet = currentShow,
                            )
                        }
                    },
                    onVerifying = {
                        val currentShow = _updateState.value.showSheet
                        _updateState.value = AppUpdateUiState.Verifying(
                            info = info,
                            showSheet = currentShow,
                        )
                    },
                )
                _updateState.value = AppUpdateUiState.ReadyToInstall(
                    info = info,
                    apkFile = apkFile,
                    signatureWarning = inspection.signatureWarning,
                    showSheet = true,
                )
            } catch (_: CancellationException) {
                _updateState.value = AppUpdateUiState.Available(info = info, showSheet = true)
            } catch (t: Throwable) {
                _updateState.value = AppUpdateUiState.Error(
                    message = t.message ?: "更新包下载失败",
                    info = info,
                    showSheet = true,
                )
            }
        }
    }

    fun cancelUpdateDownload() {
        updateDownloadCancelFlag.set(true)
        updateDownloadJob?.cancel()
        val cur = _updateState.value
        if (cur is AppUpdateUiState.Downloading) {
            _updateState.value = AppUpdateUiState.Available(info = cur.info, showSheet = true)
        }
    }

    fun openUpdateSheet() {
        _updateState.update { cur ->
            when (cur) {
                is AppUpdateUiState.Available -> cur.copy(showSheet = true)
                is AppUpdateUiState.Downloading -> cur.copy(showSheet = true)
                is AppUpdateUiState.Verifying -> cur.copy(showSheet = true)
                is AppUpdateUiState.ReadyToInstall -> cur.copy(showSheet = true)
                is AppUpdateUiState.Error -> cur.copy(showSheet = true)
                else -> cur
            }
        }
    }

    fun dismissUpdateSheet() {
        _updateState.update { cur ->
            when (cur) {
                is AppUpdateUiState.Available -> cur.copy(showSheet = false)
                is AppUpdateUiState.Downloading -> cur.copy(showSheet = false)
                is AppUpdateUiState.Verifying -> cur.copy(showSheet = false)
                is AppUpdateUiState.ReadyToInstall -> cur.copy(showSheet = false)
                is AppUpdateUiState.Error -> if (cur.info != null) {
                    AppUpdateUiState.Available(info = cur.info, showSheet = false)
                } else {
                    AppUpdateUiState.Idle
                }
                else -> cur
            }
        }
    }

    fun skipUpdateVersion(versionName: String) {
        val cleaned = versionName.trim()
        skippedUpdateVersion = cleaned
        viewModelScope.launch {
            appContext.settingsDataStore.edit { it[KEY_SKIPPED_UPDATE_VERSION] = cleaned }
        }
        dismissUpdateSheet()
    }

    fun openReleasePageInBrowser(url: String) {
        dismissUpdateSheet()
        if (currentTab().url != "about:blank") {
            addTab(isIncognito = false)
        }
        navigateRoute(AppRoute.BROWSER)
        navigateTo(url)
    }

    fun closeAllTabs(incognitoFilter: Boolean? = null) {
        val current = _tabs.value
        val toRemove = if (incognitoFilter == null) current else current.filter { it.isIncognito == incognitoFilter }
        val removedIds = toRemove.map { it.id }.toSet()
        _committedTabIds.update { it - removedIds }
        toRemove.forEach {
            if (!it.isIncognito && it.url != "about:blank") {
                repository.recordRecentlyClosed(it.title, it.url)
            }
            TabThumbnailStore.remove(it.id)
            engineAdapter.destroyTab(it.id)
        }
        val remaining = if (incognitoFilter == null) emptyList() else current.filterNot { it.isIncognito == incognitoFilter }
        val nextList = remaining.ifEmpty { listOf(BrowserTab(id = UUID.randomUUID().toString())) }
        _tabs.value = nextList
        _activeTabIndex.value = 0
        engineAdapter.setActiveTab(nextList.first().id)
        repository.saveTabSession(_tabs.value, _activeTabIndex.value)
    }

    fun prepareForExit() {
        runCatching { playerController.pause() }
        runCatching { engineAdapter.pauseActiveVideo(currentTab().id) }
        val incognitoTabs = _tabs.value.filter { it.isIncognito }
        if (incognitoTabs.isNotEmpty()) {
            closeAllTabs(incognitoFilter = true)
        }
        repository.flushNow()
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

    fun setClearUrlsEnabled(enabled: Boolean) {
        updatePrivacyConfig { it.copy(clearUrlsEnabled = enabled) }
    }

    fun setEnableMediaPanel(enabled: Boolean) {
        _enableMediaPanel.value = enabled
        viewModelScope.launch {
            appContext.settingsDataStore.edit { it[KEY_ENABLE_MEDIA_PANEL] = enabled }
        }
    }

    fun updateRemoteDownloaderConfig(config: RemoteDownloaderConfig) {
        val cleaned = config.copy(
            serverUrl = config.serverUrl.trim(),
            secret = config.secret.trim(),
        )
        _remoteDownloaderConfig.value = cleaned
        viewModelScope.launch {
            appContext.settingsDataStore.edit {
                it[KEY_REMOTE_DL_TYPE] = cleaned.type.name
                it[KEY_REMOTE_DL_URL] = cleaned.serverUrl
                it[KEY_REMOTE_DL_SECRET] = cleaned.secret
            }
        }
    }

    fun pushBatchToRemote(
        videos: List<SelectedVideoDownload>,
        subtitles: List<SubtitleOption>,
        editedTitle: String,
        overrideConfig: RemoteDownloaderConfig? = null,
        onResult: (RemotePushResult) -> Unit = {},
    ) {
        val cfg = overrideConfig ?: _remoteDownloaderConfig.value
        if (overrideConfig != null) {
            updateRemoteDownloaderConfig(overrideConfig)
        }
        val tab = currentTab()
        val firstMedia = videos.firstOrNull()?.media ?: tab.detectedMedia.lastOrNull()
        val tokenSessionJson = tab.tokenSessionJson
        viewModelScope.launch {
            _remotePushBusy.value = true
            val res = try {
                RemoteDownloaderClient.pushBatch(
                    config = cfg,
                    videos = videos,
                    subtitles = subtitles,
                    editedTitle = editedTitle,
                    pageUrl = tab.url,
                    defaultReferer = firstMedia?.referer?.ifBlank { tab.url } ?: tab.url,
                    defaultOrigin = firstMedia?.origin.orEmpty(),
                    defaultUserAgent = firstMedia?.userAgent.orEmpty(),
                    defaultCookie = firstMedia?.cookie.orEmpty(),
                    defaultCookieSourceUrl = firstMedia?.url.orEmpty(),
                    tokenSessionJson = tokenSessionJson,
                )
            } finally {
                _remotePushBusy.value = false
            }
            _uiToast.value = res.message
            if (res.ok) {
                _downloaderMedia.value = null
            }
            onResult(res)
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
        if (!enabled) {
            MediaPlaybackService.stop(appContext)
        }
        viewModelScope.launch {
            appContext.settingsDataStore.edit { it[KEY_BG_PLAYBACK] = enabled }
        }
    }

    fun onAppBackgrounded() {
        if (!_backgroundPlaybackEnabled.value) {
            runCatching { playerController.pause() }
            _tabs.value.forEach { runCatching { engineAdapter.pauseActiveVideo(it.id) } }
            MediaPlaybackService.stop(appContext)
        } else if (playerController.isPlayingOrReady()) {
            MediaPlaybackService.ensureRunning(appContext)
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

    fun setSiteShieldEnabled(host: String, enabled: Boolean) {
        val norm = host.trim().lowercase()
        if (norm.isEmpty()) return
        updatePrivacyConfig { cfg ->
            if (enabled) {
                cfg.copy(
                    adExemptHosts = cfg.adExemptHosts - norm,
                    exemptHosts = cfg.exemptHosts - norm,
                )
            } else {
                cfg.copy(
                    adExemptHosts = (cfg.adExemptHosts + norm).distinct(),
                    exemptHosts = (cfg.exemptHosts + norm).distinct(),
                )
            }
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
        if (url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)) {
            engineAdapter.allowOneShotRedirect(currentTab().id, url)
        } else {
            runCatching {
                val intent = if (url.startsWith("intent:", ignoreCase = true)) {
                    android.content.Intent.parseUri(url, android.content.Intent.URI_INTENT_SCHEME).apply {
                        addCategory(android.content.Intent.CATEGORY_BROWSABLE)
                        component = null
                        selector = null
                    }
                } else {
                    android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(url))
                }
                intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                appContext.startActivity(intent)
            }.onFailure {
                _uiToast.value = "未安装可打开该链接的外部应用"
            }
        }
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

    fun setPullToRefreshEnabled(enabled: Boolean) {
        _pullToRefreshEnabled.value = enabled
        engineAdapter.setPullToRefreshEnabled(enabled)
        viewModelScope.launch {
            appContext.settingsDataStore.edit { it[KEY_PULL_TO_REFRESH] = enabled }
        }
    }

    fun setAutoHideToolbar(enabled: Boolean) {
        _autoHideToolbar.value = enabled
        viewModelScope.launch {
            appContext.settingsDataStore.edit { it[KEY_AUTO_HIDE_TOOLBAR] = enabled }
        }
    }

    fun setSearchSuggestionsEnabled(enabled: Boolean) {
        _searchSuggestionsEnabled.value = enabled
        viewModelScope.launch {
            appContext.settingsDataStore.edit { it[KEY_SEARCH_SUGGESTIONS] = enabled }
        }
    }

    fun updateReaderConfig(transform: (ReaderConfig) -> ReaderConfig) {
        val raw = transform(_readerConfig.value)
        val next = raw.copy(
            fontSizeSp = raw.fontSizeSp.coerceIn(14f, 28f),
            lineHeightRatio = raw.lineHeightRatio.coerceIn(1.35f, 2.2f),
            paragraphSpacingDp = raw.paragraphSpacingDp.coerceIn(6f, 28f),
            horizontalPaddingDp = raw.horizontalPaddingDp.coerceIn(12f, 36f),
            customBrightness = raw.customBrightness.coerceIn(0.05f, 1.0f),
            autoScrollSpeedPxPerSec = raw.autoScrollSpeedPxPerSec.coerceIn(25f, 180f),
        )
        _readerConfig.value = next
        _readerFontSizeSp.value = next.fontSizeSp
        _readerLineHeight.value = next.lineHeightRatio
        _readerTheme.value = next.theme
        viewModelScope.launch {
            appContext.settingsDataStore.edit {
                it[KEY_READER_FONT_SIZE] = next.fontSizeSp
                it[KEY_READER_LINE_HEIGHT] = next.lineHeightRatio
                it[KEY_READER_THEME] = next.theme.name
                it[KEY_READER_PARA_SPACING] = next.paragraphSpacingDp
                it[KEY_READER_H_PADDING] = next.horizontalPaddingDp
                it[KEY_READER_INDENT] = next.firstLineIndent
                it[KEY_READER_BOLD] = next.boldText
                it[KEY_READER_FONT_STYLE] = next.fontStyle.name
                it[KEY_READER_PAGE_MODE] = next.pageMode.name
                it[KEY_READER_VOL_PAGING] = next.volumeKeyPaging
                it[KEY_READER_KEEP_SCREEN_ON] = next.keepScreenOn
                it[KEY_READER_FOLLOW_SYS_BRIGHTNESS] = next.followSystemBrightness
                it[KEY_READER_CUSTOM_BRIGHTNESS] = next.customBrightness
                it[KEY_READER_AUTO_SCROLL_SPEED] = next.autoScrollSpeedPxPerSec
                it[KEY_READER_AUTO_NEXT_CHAPTER] = next.autoNextChapter
                it[KEY_READER_PRELOAD_NEXT] = next.preloadNextChapter
            }
        }
        if (next.preloadNextChapter) {
            rawReaderState?.let { if (it.visible && !it.isLocalTxt) schedulePreloadNextChapter(it) }
        } else {
            preloadNextJob?.cancel()
            _readerModeState.update { it.copy(isPreloadingNext = false) }
        }
    }

    fun emitReaderPageTurn(delta: Int) {
        _readerPageTurnEvents.tryEmit(delta)
    }

    fun setReaderFontSize(sizeSp: Float) {
        updateReaderConfig { it.copy(fontSizeSp = sizeSp) }
    }

    fun setReaderLineHeight(ratio: Float) {
        updateReaderConfig { it.copy(lineHeightRatio = ratio) }
    }

    fun setReaderTheme(theme: ReaderTheme) {
        updateReaderConfig { it.copy(theme = theme) }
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
            val next = repository.updatePrivacy { cfg ->
                if (trimmed in cfg.customAdRules) cfg else cfg.copy(customAdRules = cfg.customAdRules + trimmed)
            }
            CoreBridge.installAdRules(next.customAdRules)
            AdBlockFilter.clearDecisionCache()
            engineAdapter.applyPrivacyConfig(next)
        }
    }

    fun removeCustomAdRule(rule: String) {
        val next = repository.updatePrivacy { cfg ->
            cfg.copy(customAdRules = cfg.customAdRules - rule)
        }
        CoreBridge.installAdRules(next.customAdRules)
        AdBlockFilter.clearDecisionCache()
        engineAdapter.applyPrivacyConfig(next)
    }

    fun refreshAdblockSubscriptionsNow() {
        if (_adblockUpdating.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _adblockUpdating.value = true
            try {
                val updated = CoreBridge.refreshAdblockSubscriptions(force = true)
                _adblockSubscriptions.value = updated
                AdBlockFilter.clearDecisionCache()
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
            AdBlockFilter.clearDecisionCache()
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
                    AdBlockFilter.clearDecisionCache()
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
            AdBlockFilter.clearDecisionCache()
            engineAdapter.applyPrivacyConfig(repository.privacyConfig.value)
        }
    }

    // Bookmarks, History, Omnibox & Privacy
    fun isCurrentUrlBookmarked(): Boolean = repository.isBookmarked(currentTab().url)

    fun toggleCurrentBookmark(): Boolean {
        val tab = currentTab()
        return repository.toggleBookmark(tab.title, tab.url)
    }

    fun togglePinBookmark(id: String) = repository.togglePinBookmark(id)

    fun updateBookmarkFolder(id: String, folder: String) = repository.updateBookmarkFolder(id, folder)

    fun deleteBookmark(id: String) = repository.deleteBookmark(id)

    fun importBookmarksHtml(html: String): Int = repository.importNetscapeHtml(html)

    fun exportBookmarksHtml(): String = repository.exportNetscapeHtml()

    fun deleteHistoryEntry(id: String) = repository.deleteHistoryEntry(id)

    fun deleteHistoryEntries(ids: Set<String>) = repository.deleteHistoryEntries(ids)

    fun clearBrowsingData(clearHistory: Boolean, clearCookies: Boolean, clearCache: Boolean) {
        if (clearHistory) repository.clearHistory()
        engineAdapter.clearBrowsingData(clearCookies, clearCache) {}
    }

    fun suggestOmnibox(query: String): List<OmniboxSuggestion> = repository.suggestOmnibox(query)

    suspend fun fetchSearchSuggestions(query: String, isIncognito: Boolean): List<OmniboxSuggestion> {
        if (isIncognito || !_searchSuggestionsEnabled.value) return emptyList()
        val remote = SearchSuggestionClient.fetchSuggestions(
            query = query,
            searchEngineTemplate = _searchEngine.value,
            limit = 5,
        )
        return remote.map { text ->
            OmniboxSuggestion(
                title = text,
                url = text,
                isBookmark = false,
                isSearchSuggestion = true,
            )
        }
    }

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
        val raw = input.trim()
        val noNewlines = raw.replace("\r", "").replace("\n", "")
        val trimmed = if (noNewlines.trimStart().startsWith("http://", ignoreCase = true) ||
            noNewlines.trimStart().startsWith("https://", ignoreCase = true)
        ) {
            noNewlines.trim()
        } else {
            raw.replace(Regex("[\\r\\n]+"), " ").trim()
        }
        if (trimmed.isEmpty()) return
        val rawTarget = com.zweb.browser.browser.MediaSniffRules.resolveOmniboxUrlOrNull(trimmed) ?: run {
            val encoded = java.net.URLEncoder.encode(trimmed, "UTF-8")
            if (_searchEngine.value.contains("%s")) {
                _searchEngine.value.replace("%s", encoded)
            } else {
                _searchEngine.value + encoded
            }
        }
        val target = if (repository.privacyConfig.value.clearUrlsEnabled &&
            rawTarget.startsWith("http", ignoreCase = true)
        ) {
            val cleaned = runCatching { CoreBridge.cleanTrackingUrl(rawTarget) }.getOrDefault(rawTarget)
            if (cleaned != rawTarget && cleaned.startsWith("http", ignoreCase = true)) {
                repository.incrementBlockedTracker()
                cleaned
            } else {
                rawTarget
            }
        } else {
            rawTarget
        }
        val tab = currentTab()
        _liveVideoState.value = ActivePageVideoState()
        _downloaderMedia.value = null
        activeTxtBook = null
        pendingReaderTabId = null
        pendingReaderJob?.cancel()
        preloadNextJob?.cancel()
        rawReaderState = null
        currentPreloadedHtml = null
        _readerOffer.value = null
        _readerModeState.value = ReaderModeState()
        if (_elementPickerState.value.active) {
            _elementPickerState.value = ElementPickerState()
            engineAdapter.setElementPickerActive(tab.id, false)
        }
        updateCurrentTab {
            it.copy(
                url = target,
                detectedMedia = emptyList(),
                activeVideoState = ActivePageVideoState(),
                pageError = null,
            )
        }
        engineAdapter.loadUrl(tab.id, target)
        repository.saveTabSession(_tabs.value, _activeTabIndex.value)
    }

    fun handleExternalIntentUrl(url: String?) {
        val clean = url?.trim().orEmpty()
        if (clean.isBlank()) return
        if (clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true)) {
            externalIntentReceived = true
            _route.value = AppRoute.BROWSER
            navigateTo(clean)
        }
    }

    fun extractFirstHttpUrl(rawText: String?): String? {
        if (rawText.isNullOrBlank()) return null
        val match = Regex("""https?://\S+""", RegexOption.IGNORE_CASE).find(rawText) ?: return null
        return match.value.trimEnd(')', ']', '>', ',', '.', '，', '。', '；', '！', '？', '"', '\'')
    }

    fun resolveUriDisplayName(uri: Uri, fallback: String = "本地视频"): String {
        val fromResolver = runCatching {
            appContext.contentResolver.query(
                uri,
                arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            }
        }.getOrNull()?.trim()
        if (!fromResolver.isNullOrBlank()) return fromResolver
        val segment = uri.lastPathSegment?.substringAfterLast('/')?.trim()
        return segment?.takeIf { it.isNotBlank() } ?: fallback
    }

    fun goHome() {
        val tab = currentTab()
        _liveVideoState.value = ActivePageVideoState()
        _downloaderMedia.value = null
        activeTxtBook = null
        pendingReaderTabId = null
        pendingReaderJob?.cancel()
        preloadNextJob?.cancel()
        rawReaderState = null
        currentPreloadedHtml = null
        _readerOffer.value = null
        _readerModeState.value = ReaderModeState()
        if (_elementPickerState.value.active) {
            _elementPickerState.value = ElementPickerState()
            engineAdapter.setElementPickerActive(tab.id, false)
        }
        _pendingRedirect.value = null
        playerController.clearWebSubtitle()
        engineAdapter.stopAndBlank(tab.id)
        updateCurrentTab {
            it.copy(
                url = "about:blank",
                title = "新标签页",
                canGoBack = false,
                canGoForward = false,
                progress = 0,
                isLoading = false,
                pageBlockedAdsCount = 0,
                detectedMedia = emptyList(),
                detectedSubtitles = emptyList(),
                activeVideoState = ActivePageVideoState(),
                tokenSessionJson = "",
                pageError = null,
            )
        }
        TabThumbnailStore.remove(tab.id)
        _findInPageState.value = FindInPageState()
        activeTxtBook = null
        pendingReaderTabId = null
        pendingReaderJob?.cancel()
        preloadNextJob?.cancel()
        rawReaderState = null
        currentPreloadedHtml = null
        _readerModeState.value = ReaderModeState()
        if (_elementPickerState.value.active) {
            _elementPickerState.value = ElementPickerState()
        }
        resetPageTranslateUiState()
        refreshActiveTabDesktopMode()
        repository.saveTabSession(_tabs.value, _activeTabIndex.value)
    }

    fun goBack(): Boolean {
        val moved = engineAdapter.goBack(currentTab().id)
        if (moved) {
            pendingReaderTabId = null
            pendingReaderJob?.cancel()
            _readerOffer.value = null
            _liveVideoState.value = ActivePageVideoState()
            _downloaderMedia.value = null
            updateCurrentTab {
                it.copy(
                    detectedMedia = emptyList(),
                    activeVideoState = ActivePageVideoState(),
                    pageError = null,
                )
            }
        }
        return moved
    }

    fun goForward(): Boolean {
        val moved = engineAdapter.goForward(currentTab().id)
        if (moved) {
            pendingReaderTabId = null
            pendingReaderJob?.cancel()
            _readerOffer.value = null
            _liveVideoState.value = ActivePageVideoState()
            _downloaderMedia.value = null
            updateCurrentTab {
                it.copy(
                    detectedMedia = emptyList(),
                    activeVideoState = ActivePageVideoState(),
                    pageError = null,
                )
            }
        }
        return moved
    }

    fun findInPage(query: String) = engineAdapter.findInPage(currentTab().id, query)

    fun findNextInPage(forward: Boolean) = engineAdapter.findNext(currentTab().id, forward)

    fun clearFindInPage() {
        _findInPageState.value = FindInPageState()
        engineAdapter.clearFindInPage(currentTab().id)
    }

    fun openPageTranslate() {
        val tab = currentTab()
        if (tab.url == "about:blank" || tab.url.isBlank()) return
        val lang = preferredTranslateLang
        val mode = preferredTranslateMode
        _pageTranslateState.value = PageTranslateState(
            barVisible = true,
            mode = mode,
            targetLang = lang,
            isTranslating = true,
            errorMessage = null,
        )
        engineAdapter.controlPageTranslate(tab.id, "start", mode, lang)
    }

    fun setPageTranslateMode(mode: PageTranslateMode) {
        val tab = currentTab()
        if (tab.url == "about:blank" || tab.url.isBlank()) return
        if (mode != PageTranslateMode.OFF) {
            preferredTranslateMode = mode
        }
        val cur = _pageTranslateState.value
        _pageTranslateState.value = cur.copy(
            barVisible = true,
            mode = mode,
            errorMessage = null,
        )
        engineAdapter.controlPageTranslate(tab.id, "mode", mode, cur.targetLang)
    }

    fun setPageTranslateTargetLang(lang: TranslateTargetLang) {
        val tab = currentTab()
        if (tab.url == "about:blank" || tab.url.isBlank()) return
        preferredTranslateLang = lang
        val cur = _pageTranslateState.value
        val activeMode = if (cur.mode == PageTranslateMode.OFF) preferredTranslateMode else cur.mode
        _pageTranslateState.value = cur.copy(
            barVisible = true,
            mode = activeMode,
            targetLang = lang,
            isTranslating = true,
            translatedBlocks = 0,
            errorMessage = null,
        )
        engineAdapter.controlPageTranslate(tab.id, "start", activeMode, lang)
    }

    fun retryPageTranslate() {
        val tab = currentTab()
        if (tab.url == "about:blank" || tab.url.isBlank()) return
        val cur = _pageTranslateState.value
        val activeMode = if (cur.mode == PageTranslateMode.OFF) preferredTranslateMode else cur.mode
        _pageTranslateState.value = cur.copy(
            barVisible = true,
            mode = activeMode,
            isTranslating = true,
            errorMessage = null,
        )
        engineAdapter.controlPageTranslate(tab.id, "start", activeMode, cur.targetLang)
    }

    fun closePageTranslate() {
        val tab = currentTab()
        val lang = _pageTranslateState.value.targetLang
        engineAdapter.controlPageTranslate(tab.id, "stop", PageTranslateMode.OFF, lang)
        resetPageTranslateUiState()
    }

    fun respondJsDialog(confirm: Boolean, promptValue: String? = null, suppressFuture: Boolean = false) {
        _jsDialogPrompt.value = null
        engineAdapter.respondJsDialog(confirm, promptValue, suppressFuture)
    }

    fun reloadCurrentTab() {
        val tab = currentTab()
        val retryUrl = tab.pageError?.url?.takeIf {
            it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
        } ?: tab.url
        val needsFreshLoad = tab.pageError != null || (tab.progress == 0 && retryUrl.startsWith("http", ignoreCase = true))
        updateCurrentTab { it.copy(pageError = null) }
        if (needsFreshLoad && retryUrl.startsWith("http", ignoreCase = true)) {
            engineAdapter.loadUrl(tab.id, retryUrl)
        } else {
            engineAdapter.reload(tab.id)
        }
    }

    fun reloadOrStopCurrentTab() {
        val tab = currentTab()
        if (tab.isLoading) {
            engineAdapter.stopLoading(tab.id)
            updateTabById(tab.id) { it.copy(isLoading = false, progress = 0) }
        } else {
            reloadCurrentTab()
        }
    }

    private fun desktopSiteKey(url: String): String {
        val host = AdBlockFilter.extractHost(url)
        if (host.isBlank()) return ""
        return AdBlockFilter.extractRegistrableDomain(host).ifBlank { host }
    }

    private fun refreshActiveTabDesktopMode() {
        val url = _tabs.value.getOrNull(_activeTabIndex.value)?.url.orEmpty()
        val key = desktopSiteKey(url)
        _desktopMode.value = key.isNotEmpty() && key in _desktopModeHosts.value
    }

    fun toggleDesktopMode() {
        val tab = currentTab()
        if (tab.url.isBlank() || tab.url == "about:blank") {
            _uiToast.value = "请先打开网页再切换桌面版"
            return
        }
        val siteKey = desktopSiteKey(tab.url)
        if (siteKey.isEmpty()) return
        val currentHosts = _desktopModeHosts.value
        val next = siteKey !in currentHosts
        val updatedHosts = if (next) currentHosts + siteKey else currentHosts - siteKey
        _desktopModeHosts.value = updatedHosts
        engineAdapter.setDesktopModeHosts(updatedHosts)
        engineAdapter.setDesktopMode(tab.id, next)
        refreshActiveTabDesktopMode()
        viewModelScope.launch {
            appContext.settingsDataStore.edit { it[KEY_DESKTOP_HOSTS] = updatedHosts }
        }
        _uiToast.value = if (next) "已为 $siteKey 开启桌面版网页" else "已为 $siteKey 恢复移动版网页"
    }

    fun openUrlInNewTab(url: String, isIncognito: Boolean = currentTab().isIncognito) {
        val clean = url.trim()
        if (!clean.startsWith("http://", ignoreCase = true) && !clean.startsWith("https://", ignoreCase = true)) {
            return
        }
        val newTab = BrowserTab(
            id = UUID.randomUUID().toString(),
            url = clean,
            title = AdBlockFilter.extractHost(clean).ifBlank { if (isIncognito) "无痕标签" else "新标签页" },
            isIncognito = isIncognito,
        )
        _tabs.value = _tabs.value + newTab
        _activeTabIndex.value = _tabs.value.lastIndex
        _liveVideoState.value = ActivePageVideoState()
        _downloaderMedia.value = null
        _pendingRedirect.value = null
        _lastBlockedPopupUrl.value = null
        _siteInfoOpen.value = false
        _findInPageState.value = FindInPageState()
        resetPageTranslateUiState()
        playerController.clearWebSubtitle()
        engineAdapter.setActiveTab(newTab.id)
        engineAdapter.loadUrl(newTab.id, clean)
        refreshActiveTabDesktopMode()
        _route.value = AppRoute.BROWSER
        repository.saveTabSession(_tabs.value, _activeTabIndex.value)
    }

    fun addTab(isIncognito: Boolean = false) {
        val newTab = BrowserTab(
            id = UUID.randomUUID().toString(),
            title = if (isIncognito) "无痕标签" else "新标签页",
            isIncognito = isIncognito,
        )
        _tabs.value = _tabs.value + newTab
        _activeTabIndex.value = _tabs.value.lastIndex
        _liveVideoState.value = ActivePageVideoState()
        _downloaderMedia.value = null
        _pendingRedirect.value = null
        _lastBlockedPopupUrl.value = null
        _findInPageState.value = FindInPageState()
        resetPageTranslateUiState()
        engineAdapter.setActiveTab(newTab.id)
        refreshActiveTabDesktopMode()
        _route.value = AppRoute.BROWSER
        repository.saveTabSession(_tabs.value, _activeTabIndex.value)
    }

    fun switchTab(index: Int) {
        if (index in _tabs.value.indices) {
            if (_elementPickerState.value.active) {
                engineAdapter.setElementPickerActive(currentTab().id, false)
                _elementPickerState.value = ElementPickerState()
            }
            _readerModeState.value = ReaderModeState()
            _readerOffer.value = null
            pendingReaderTabId = null
            pendingReaderJob?.cancel()
            preloadNextJob?.cancel()
            rawReaderState = null
            currentPreloadedHtml = null
            activeTxtBook = null
            _activeTabIndex.value = index
            val nextTab = _tabs.value[index]
            _liveVideoState.value = nextTab.activeVideoState
            _downloaderMedia.value = null
            _pendingRedirect.value = null
            _lastBlockedPopupUrl.value = null
            _findInPageState.value = FindInPageState()
            resetPageTranslateUiState()
            playerController.clearWebSubtitle()
            engineAdapter.setActiveTab(nextTab.id)
            if (nextTab.url.startsWith("http", ignoreCase = true) && !nextTab.isLoading && nextTab.progress == 0) {
                engineAdapter.loadUrl(nextTab.id, nextTab.url)
            }
            refreshActiveTabDesktopMode()
            _activeUserScriptMenuCommands.value = tabMenuCommands[nextTab.id].orEmpty()
            _route.value = AppRoute.BROWSER
            repository.saveTabSession(_tabs.value, _activeTabIndex.value)
        }
    }

    fun closeTab(index: Int) {
        val list = _tabs.value
        if (index !in list.indices) return
        if (list.size <= 1) {
            goHome()
            return
        }
        val curActive = _activeTabIndex.value
        val removed = list[index]
        val nextList = list.filterIndexed { i, _ -> i != index }
        val nextIdx = when {
            index < curActive -> (curActive - 1).coerceIn(0, nextList.lastIndex)
            else -> curActive.coerceIn(0, nextList.lastIndex)
        }
        _tabs.value = nextList
        _activeTabIndex.value = nextIdx
        val nextTab = nextList[nextIdx]
        _liveVideoState.value = nextTab.activeVideoState
        _downloaderMedia.value = null
        _pendingRedirect.value = null
        _lastBlockedPopupUrl.value = null
        _findInPageState.value = FindInPageState()
        resetPageTranslateUiState()
        playerController.clearWebSubtitle()
        engineAdapter.setActiveTab(nextTab.id)
        if (nextTab.url.startsWith("http", ignoreCase = true) && !nextTab.isLoading && nextTab.progress == 0) {
            engineAdapter.loadUrl(nextTab.id, nextTab.url)
        }
        refreshActiveTabDesktopMode()
        TabThumbnailStore.remove(removed.id)
        tabMenuCommands.remove(removed.id)
        _activeUserScriptMenuCommands.value = tabMenuCommands[nextTab.id].orEmpty()
        _committedTabIds.update { it - removed.id }
        if (!removed.isIncognito && removed.url != "about:blank") {
            repository.recordRecentlyClosed(removed.title, removed.url)
            _closedTabUndo.value = ClosedTabUndo(index = index, tab = removed)
            undoCloseJob?.cancel()
            undoCloseJob = viewModelScope.launch {
                delay(4_500L)
                if (_closedTabUndo.value?.tab?.id == removed.id) {
                    _closedTabUndo.value = null
                }
            }
        }
        repository.saveTabSession(_tabs.value, _activeTabIndex.value)
        viewModelScope.launch {
            yield()
            engineAdapter.destroyTab(removed.id)
        }
    }

    fun undoCloseTab() {
        val undo = _closedTabUndo.value ?: return
        _closedTabUndo.value = null
        undoCloseJob?.cancel()
        val current = _tabs.value
        if (current.any { it.id == undo.tab.id }) return
        val insertAt = undo.index.coerceIn(0, current.size)
        val restoredTab = undo.tab.copy(
            progress = 0,
            isLoading = false,
            surfaceGeneration = undo.tab.surfaceGeneration + 1,
        )
        val updated = current.toMutableList().apply { add(insertAt, restoredTab) }
        _tabs.value = updated
        _activeTabIndex.value = insertAt
        _liveVideoState.value = restoredTab.activeVideoState
        _findInPageState.value = FindInPageState()
        resetPageTranslateUiState()
        playerController.clearWebSubtitle()
        engineAdapter.setActiveTab(restoredTab.id)
        if (restoredTab.url.startsWith("http", ignoreCase = true)) {
            engineAdapter.loadUrl(restoredTab.id, restoredTab.url)
        }
        refreshActiveTabDesktopMode()
        repository.saveTabSession(_tabs.value, _activeTabIndex.value)
    }

    fun dismissUndoCloseTab() {
        _closedTabUndo.value = null
        undoCloseJob?.cancel()
    }

    fun switchAdjacentTab(delta: Int): Boolean {
        val list = _tabs.value
        if (list.size <= 1) return false
        val target = _activeTabIndex.value + delta
        if (target !in list.indices) return false
        switchTab(target)
        return true
    }

    fun restoreRecentlyClosedTab(id: String) {
        val entry = repository.recentlyClosedTabs.value.firstOrNull { it.id == id } ?: return
        repository.removeRecentlyClosed(id)
        openUrlInNewTab(entry.url, isIncognito = false)
    }

    fun clearRecentlyClosedTabs() {
        repository.clearRecentlyClosed()
    }

    fun dismissReaderOffer(muteHost: Boolean = false) {
        val offer = _readerOffer.value ?: return
        _readerOffer.value = null
        if (muteHost && offer.host.isNotBlank()) {
            mutedOfferHosts.add(offer.host)
        } else if (offer.url.isNotBlank()) {
            dismissedOfferUrls.add(offer.url)
        }
    }

    private fun resolvePreloadEntry(url: String): PreloadedChapterEntry? {
        val key = WebTocParser.normalizeChapterUrl(url)
        if (key.isEmpty()) return null
        val expectedSig = ReaderRuleEngine.ruleSignature(
            ReaderRuleEngine.findMatchingSiteRule(repository.readerSiteRules.value, url),
        )
        val now = System.currentTimeMillis()
        return synchronized(preloadLock) {
            val entry = preloadCache[key] ?: return@synchronized null
            if (now - entry.cachedAtMs > PRELOAD_CACHE_TTL_MS || entry.siteRuleSig != expectedSig) {
                preloadCache.remove(key)
                null
            } else {
                entry
            }
        }
    }

    private fun resolveNextChapterUrl(state: ReaderModeState): String =
        state.nextUrl.ifBlank {
            state.chapters.getOrNull(state.currentChapterIndex + 1)?.url.orEmpty()
        }.trim()

    private fun applyPurificationAndPublish(
        raw: ReaderModeState,
        preserveScroll: Boolean = false,
    ) {
        rawReaderState = raw
        val purified = ReaderRuleEngine.purifyArticle(
            title = raw.title,
            blocks = raw.blocks,
            sourceUrl = raw.sourceUrl,
            rules = repository.readerReplaceRules.value,
        )
        if (purified.fellBackToRaw && !preserveScroll) {
            _uiToast.value = "净化规则移除了全部正文，已自动恢复原文"
        }
        val nextUrl = if (!raw.isLocalTxt) resolveNextChapterUrl(raw) else ""
        val preloadedHit = nextUrl.isNotBlank() && resolvePreloadEntry(nextUrl) != null
        val prevScrollNonce = _readerModeState.value.scrollNonce
        val published = raw.copy(
            title = purified.title,
            blocks = purified.blocks,
            purifiedHitCount = purified.hitCount,
            nextPreloaded = preloadedHit,
            isPreloadingNext = if (preloadedHit) false else raw.isPreloadingNext,
            scrollNonce = if (preserveScroll) prevScrollNonce else prevScrollNonce + 1,
        )
        _readerModeState.value = published
        if (!raw.isLocalTxt && raw.visible && _readerConfig.value.preloadNextChapter) {
            schedulePreloadNextChapter(raw)
        }
    }

    private fun schedulePreloadNextChapter(current: ReaderModeState) {
        if (current.isLocalTxt || !current.visible) return
        val tab = currentTab()
        val nextUrl = resolveNextChapterUrl(current)
        if (!ReaderRuleEngine.shouldPreloadNextChapter(current.sourceUrl, nextUrl, tab.isIncognito)) {
            return
        }
        val cacheKey = WebTocParser.normalizeChapterUrl(nextUrl)
        if (resolvePreloadEntry(nextUrl) != null) {
            _readerModeState.update { st ->
                if (!st.isLocalTxt && st.sourceUrl == current.sourceUrl) {
                    st.copy(nextPreloaded = true, isPreloadingNext = false)
                } else st
            }
            return
        }
        preloadNextJob?.cancel()
        val expectedSourceUrl = current.sourceUrl
        val tabId = tab.id
        preloadNextJob = viewModelScope.launch(Dispatchers.IO) {
            delay(350L)
            if (!_readerConfig.value.preloadNextChapter) return@launch
            val live = rawReaderState ?: return@launch
            if (!live.visible || live.isLocalTxt || live.sourceUrl != expectedSourceUrl) return@launch
            withContext(Dispatchers.Main) {
                _readerModeState.update { st ->
                    if (!st.isLocalTxt && st.sourceUrl == expectedSourceUrl) st.copy(isPreloadingNext = true) else st
                }
            }
            val parsedEntry = runCatching {
                CronetHttpClient.init(appContext)
                val (cookie, ua) = engineAdapter.getReaderFetchContext(tabId, nextUrl)
                val fetched = CronetHttpClient.fetchBytesWithFinalUrl(
                    startUrl = nextUrl,
                    referer = expectedSourceUrl,
                    userAgent = ua.ifBlank {
                        "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/138.0.0.0 Mobile Safari/537.36"
                    },
                    cookie = cookie,
                    timeoutMs = 8_000,
                    maxBytes = 1_500_000,
                )
                if (fetched.bytes.isEmpty()) return@runCatching null
                val finalUrl = fetched.finalUrl.ifBlank { nextUrl }
                if (WebTocParser.normalizeChapterUrl(finalUrl) == WebTocParser.normalizeChapterUrl(expectedSourceUrl)) {
                    return@runCatching null
                }
                val (html, _) = LocalTxtReaderEngine.decodeText(fetched.bytes)
                if (html.isBlank()) return@runCatching null
                val matchedRule = ReaderRuleEngine.findMatchingSiteRule(repository.readerSiteRules.value, finalUrl)
                val ruleJson = ReaderRuleEngine.toExtractorRuleJson(matchedRule)
                val ruleSig = ReaderRuleEngine.ruleSignature(matchedRule)
                val extracted = suspendCancellableCoroutine { cont ->
                    engineAdapter.parseReaderHtml(tabId, html, finalUrl, ruleJson) { res ->
                        if (cont.isActive) cont.resume(res)
                    }
                }
                if (!extracted.visible || extracted.errorMessage != null || extracted.blocks.isEmpty()) {
                    return@runCatching null
                }
                PreloadedChapterEntry(
                    finalUrl = finalUrl,
                    rawHtml = html,
                    rawState = extracted,
                    siteRuleSig = ruleSig,
                    cachedAtMs = System.currentTimeMillis(),
                )
            }.getOrNull()

            if (parsedEntry != null) {
                synchronized(preloadLock) {
                    preloadCache[cacheKey] = parsedEntry
                    val finalKey = WebTocParser.normalizeChapterUrl(parsedEntry.finalUrl)
                    if (finalKey.isNotEmpty() && finalKey != cacheKey) {
                        preloadCache[finalKey] = parsedEntry
                    }
                }
            }
            withContext(Dispatchers.Main) {
                _readerModeState.update { st ->
                    if (!st.isLocalTxt && st.sourceUrl == expectedSourceUrl) {
                        st.copy(
                            nextPreloaded = parsedEntry != null,
                            isPreloadingNext = false,
                        )
                    } else st
                }
            }
        }
    }

    private fun applyExtractedWebReaderState(extracted: ReaderModeState) {
        val cachedMatches = cachedWebTocChapters.isNotEmpty() && (
            (extracted.tocUrl.isNotBlank() && extracted.tocUrl == cachedWebTocUrl) ||
                cachedWebTocChapters.any {
                    WebTocParser.normalizeChapterUrl(it.url) == WebTocParser.normalizeChapterUrl(extracted.sourceUrl)
                }
            )
        val finalChapters = if (cachedMatches) cachedWebTocChapters else extracted.chapters
        val finalChapterIndex = if (cachedMatches) {
            finalChapters.indexOfFirst {
                WebTocParser.normalizeChapterUrl(it.url) == WebTocParser.normalizeChapterUrl(extracted.sourceUrl)
            }.coerceAtLeast(0)
        } else {
            0
        }
        val finalTocUrl = extracted.tocUrl.ifBlank { if (cachedMatches) cachedWebTocUrl else "" }
        val matchedBook = BookshelfHelper.findMatchingWebBook(
            shelf = repository.bookshelf.value,
            tocUrl = finalTocUrl,
            chapterUrl = extracted.sourceUrl,
        )
        if (matchedBook != null) {
            repository.updateBookshelfProgress(
                bookKey = matchedBook.bookKey,
                chapterIndex = finalChapterIndex,
                chapterTitle = extracted.title,
                blockIndex = 0,
                totalChapters = finalChapters.size,
                webChapterUrl = extracted.sourceUrl,
                webTocUrl = finalTocUrl,
            )
        }
        applyPurificationAndPublish(
            raw = extracted.copy(
                chapters = finalChapters,
                currentChapterIndex = finalChapterIndex,
                tocUrl = finalTocUrl,
                initialScrollBlockIndex = 0,
                loading = false,
            ),
            preserveScroll = false,
        )
    }

    private fun reextractCurrentReaderChapter() {
        val cur = rawReaderState ?: return
        if (!cur.visible || cur.isLocalTxt) return
        val tab = currentTab()
        val matchedRule = ReaderRuleEngine.findMatchingSiteRule(repository.readerSiteRules.value, cur.sourceUrl)
        val ruleJson = ReaderRuleEngine.toExtractorRuleJson(matchedRule)
        val preloaded = currentPreloadedHtml
        _readerModeState.update { it.copy(loading = true) }
        if (preloaded != null &&
            WebTocParser.normalizeChapterUrl(preloaded.first) == WebTocParser.normalizeChapterUrl(cur.sourceUrl)
        ) {
            engineAdapter.parseReaderHtml(tab.id, preloaded.second, preloaded.first, ruleJson) { extracted ->
                if (extracted.errorMessage != null || !extracted.visible) {
                    _readerModeState.update { it.copy(loading = false) }
                    _uiToast.value = extracted.errorMessage ?: "规则重新提取失败，请检查选择器"
                } else {
                    applyExtractedWebReaderState(extracted)
                }
            }
        } else {
            engineAdapter.extractReaderMode(tab.id, ruleJson) { extracted ->
                if (extracted.errorMessage != null || !extracted.visible) {
                    _readerModeState.update { it.copy(loading = false) }
                    _uiToast.value = extracted.errorMessage ?: "规则重新提取失败，请检查选择器"
                } else {
                    applyExtractedWebReaderState(extracted)
                }
            }
        }
    }

    fun openReaderMode() {
        val tab = currentTab()
        if (tab.url.isBlank() || tab.url == "about:blank") {
            _uiToast.value = "请先打开网页或选择本地 TXT"
            return
        }
        activeTxtBook = null
        currentPreloadedHtml = null
        pendingReaderTabId = null
        pendingReaderJob?.cancel()
        preloadNextJob?.cancel()
        _readerOffer.value = null
        _readerModeState.value = ReaderModeState(visible = false, loading = true)
        val siteRule = ReaderRuleEngine.findMatchingSiteRule(repository.readerSiteRules.value, tab.url)
        val siteRuleJson = ReaderRuleEngine.toExtractorRuleJson(siteRule)
        engineAdapter.extractReaderMode(tab.id, siteRuleJson) { state ->
            if (state.errorMessage != null) {
                _readerModeState.value = ReaderModeState()
                _uiToast.value = state.errorMessage
            } else {
                applyExtractedWebReaderState(state)
            }
        }
    }

    fun closeReaderMode() {
        val cur = _readerModeState.value
        val tab = currentTab()
        readerChapterSeq.incrementAndGet()
        activeTxtBook = null
        pendingReaderTabId = null
        pendingReaderJob?.cancel()
        preloadNextJob?.cancel()
        rawReaderState = null
        currentPreloadedHtml = null
        _readerModeState.value = ReaderModeState()
        if (cur.visible && !cur.isLocalTxt &&
            cur.sourceUrl.startsWith("http", ignoreCase = true) &&
            WebTocParser.normalizeChapterUrl(cur.sourceUrl) != WebTocParser.normalizeChapterUrl(tab.url)
        ) {
            engineAdapter.loadUrl(tab.id, cur.sourceUrl)
        }
    }

    fun navigateReaderWebUrl(targetUrl: String) {
        val clean = targetUrl.trim()
        if (!clean.startsWith("http://", ignoreCase = true) && !clean.startsWith("https://", ignoreCase = true)) {
            return
        }
        val tab = currentTab()
        val cached = resolvePreloadEntry(clean)
        if (cached != null) {
            pendingReaderTabId = null
            pendingReaderJob?.cancel()
            preloadNextJob?.cancel()
            currentPreloadedHtml = cached.finalUrl to cached.rawHtml
            if (!tab.isIncognito) {
                repository.recordHistory(cached.rawState.title, cached.finalUrl, false)
            }
            applyExtractedWebReaderState(cached.rawState)
            return
        }
        currentPreloadedHtml = null
        pendingReaderTabId = tab.id
        pendingReaderJob?.cancel()
        preloadNextJob?.cancel()
        _readerModeState.update { it.copy(loading = true, nextPreloaded = false, isPreloadingNext = false) }
        engineAdapter.loadUrl(tab.id, clean)
        pendingReaderJob = viewModelScope.launch {
            delay(10_000L)
            if (pendingReaderTabId == tab.id) {
                pendingReaderTabId = null
                _readerModeState.update { it.copy(loading = false) }
                _uiToast.value = "章节加载超时，请重试"
            }
        }
    }

    fun upsertReaderReplaceRule(rule: ReaderReplaceRule) {
        repository.upsertReaderReplaceRule(rule)
        rawReaderState?.let { if (it.visible) applyPurificationAndPublish(it, preserveScroll = true) }
    }

    fun toggleReaderReplaceRule(id: String, enabled: Boolean) {
        repository.toggleReaderReplaceRule(id, enabled)
        rawReaderState?.let { if (it.visible) applyPurificationAndPublish(it, preserveScroll = true) }
    }

    fun deleteReaderReplaceRule(id: String) {
        repository.deleteReaderReplaceRule(id)
        rawReaderState?.let { if (it.visible) applyPurificationAndPublish(it, preserveScroll = true) }
    }

    fun resetBuiltInReplaceRules() {
        repository.resetBuiltInReplaceRules()
        rawReaderState?.let { if (it.visible) applyPurificationAndPublish(it, preserveScroll = true) }
    }

    fun upsertReaderSiteRule(rule: ReaderSiteRule) {
        repository.upsertReaderSiteRule(rule)
        synchronized(preloadLock) { preloadCache.clear() }
        reextractCurrentReaderChapter()
    }

    fun toggleReaderSiteRule(id: String, enabled: Boolean) {
        repository.toggleReaderSiteRule(id, enabled)
        synchronized(preloadLock) { preloadCache.clear() }
        reextractCurrentReaderChapter()
    }

    fun deleteReaderSiteRule(id: String) {
        repository.deleteReaderSiteRule(id)
        synchronized(preloadLock) { preloadCache.clear() }
        reextractCurrentReaderChapter()
    }

    fun loadWebReaderToc() {
        val cur = _readerModeState.value
        if (cur.isLocalTxt || cur.tocUrl.isBlank() || cur.tocLoading) return
        if (cachedWebTocUrl == cur.tocUrl && cachedWebTocChapters.isNotEmpty()) {
            val idx = cachedWebTocChapters.indexOfFirst {
                WebTocParser.normalizeChapterUrl(it.url) == WebTocParser.normalizeChapterUrl(cur.sourceUrl)
            }.coerceAtLeast(0)
            _readerModeState.update {
                it.copy(
                    chapters = cachedWebTocChapters,
                    currentChapterIndex = idx,
                )
            }
            return
        }
        val tocUrl = cur.tocUrl
        val curChapterUrl = cur.sourceUrl
        _readerModeState.update { it.copy(tocLoading = true) }
        viewModelScope.launch(Dispatchers.IO) {
            val parsedResult = runCatching {
                CronetHttpClient.init(appContext)
                val cookie = runCatching { CookieManager.getInstance().getCookie(tocUrl).orEmpty() }.getOrDefault("")
                val fetched = CronetHttpClient.fetchBytesWithFinalUrl(
                    startUrl = tocUrl,
                    referer = curChapterUrl,
                    userAgent = "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/138.0.0.0 Mobile Safari/537.36",
                    cookie = cookie,
                    timeoutMs = 10_000,
                    maxBytes = 4 * 1024 * 1024,
                )
                val (html, _) = LocalTxtReaderEngine.decodeText(fetched.bytes)
                WebTocParser.parseChapterLinks(
                    html = html,
                    tocBaseUrl = fetched.finalUrl,
                    currentChapterUrl = curChapterUrl,
                )
            }
            parsedResult.onSuccess { (items, curIdx) ->
                if (items.isNotEmpty()) {
                    cachedWebTocUrl = tocUrl
                    cachedWebTocChapters = items
                    _readerModeState.update { st ->
                        if (st.isLocalTxt || st.tocUrl != tocUrl) st
                        else st.copy(chapters = items, currentChapterIndex = curIdx, tocLoading = false)
                    }
                } else {
                    _readerModeState.update { it.copy(tocLoading = false) }
                }
            }.onFailure {
                _readerModeState.update { it.copy(tocLoading = false) }
            }
        }
    }

    fun openWebTocInPage() {
        val tocUrl = _readerModeState.value.tocUrl.trim()
        if (tocUrl.isBlank()) return
        closeReaderMode()
        navigateTo(tocUrl)
    }

    fun openLocalTxtUri(uri: Uri, displayNameOverride: String? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            val rawName = displayNameOverride?.takeIf { it.isNotBlank() }
                ?: resolveUriDisplayName(uri, "本地文档.txt")
            val bytesResult = runCatching {
                appContext.contentResolver.openInputStream(uri)?.use { stream ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    var total = 0
                    while (true) {
                        val n = stream.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > LocalTxtReaderEngine.MAX_TXT_BYTES) {
                            error("文档超过 ${LocalTxtReaderEngine.MAX_TXT_BYTES / (1024 * 1024)} MB 上限")
                        }
                        out.write(buf, 0, n)
                    }
                    out.toByteArray()
                } ?: error("无法读取该文件")
            }
            bytesResult.onSuccess { bytes ->
                openParsedTxtBytes(
                    bookKey = "${rawName}|${bytes.size}",
                    rawName = rawName,
                    bytes = bytes,
                )
            }.onFailure { err ->
                _uiToast.value = "TXT 打开失败：${err.message ?: "无法读取文件"}"
            }
        }
    }

    fun openLocalTxtFile(file: File) {
        viewModelScope.launch(Dispatchers.IO) {
            if (!file.isFile) {
                _uiToast.value = "文件不存在或已被移除"
                return@launch
            }
            if (file.length() > LocalTxtReaderEngine.MAX_TXT_BYTES) {
                _uiToast.value = "文档超过 ${LocalTxtReaderEngine.MAX_TXT_BYTES / (1024 * 1024)} MB 上限"
                return@launch
            }
            val bytes = runCatching { file.readBytes() }.getOrElse { err ->
                _uiToast.value = "TXT 读取失败：${err.message ?: "未知错误"}"
                return@launch
            }
            openParsedTxtBytes(
                bookKey = "${file.name}|${bytes.size}",
                rawName = file.name,
                bytes = bytes,
            )
        }
    }

    private suspend fun openParsedTxtBytes(
        bookKey: String,
        rawName: String,
        bytes: ByteArray,
    ) {
        if (bytes.isEmpty()) {
            _uiToast.value = "该文本文件为空"
            return
        }
        val book = kotlinx.coroutines.withContext(Dispatchers.Default) {
            LocalTxtReaderEngine.parseBook(
                bookKey = bookKey,
                rawTitle = rawName,
                bytes = bytes,
            )
        }
        val saved = repository.getTxtProgress(book.bookKey)
        val chapterIdx = (saved?.chapterIndex ?: 0).coerceIn(0, book.chapters.lastIndex)
        val savedBlockIdx = if (saved != null && saved.chapterIndex == chapterIdx) {
            saved.firstVisibleItemIndex.coerceAtLeast(0)
        } else 0
        val blocks = LocalTxtReaderEngine.buildBlocksForChapter(book, chapterIdx)
        val chapterItems = book.chapters.map { ReaderChapterItem(index = it.index, title = it.title) }
        val activeChapterTitle = chapterItems.getOrNull(chapterIdx)?.title ?: book.title
        val existingShelf = repository.bookshelf.value.firstOrNull { it.bookKey == book.bookKey }
        val shelfId = existingShelf?.id ?: UUID.randomUUID().toString()
        val persistedPath = existingShelf?.localFilePath
            ?.takeIf { it.isNotBlank() && File(it).isFile }
            ?: runCatching { repository.writeBookshelfTxtFile(shelfId, bytes) }.getOrDefault("")
        repository.upsertBookshelfItem(
            BookshelfItem(
                id = shelfId,
                bookKey = book.bookKey,
                title = existingShelf?.title?.ifBlank { book.title } ?: book.title,
                sourceType = BookSourceType.LOCAL_TXT,
                localFilePath = persistedPath,
                charsetName = book.charsetName,
                fileSizeBytes = bytes.size.toLong(),
                totalChapters = book.chapters.size,
                currentChapterIndex = chapterIdx,
                currentChapterTitle = activeChapterTitle,
                currentBlockIndex = savedBlockIdx,
                pinned = existingShelf?.pinned ?: false,
                addedAtMs = existingShelf?.addedAtMs ?: System.currentTimeMillis(),
                lastReadAtMs = System.currentTimeMillis(),
            ),
        )
        readerChapterSeq.incrementAndGet()
        preloadNextJob?.cancel()
        currentPreloadedHtml = null
        activeTxtBook = book
        _route.value = AppRoute.BROWSER
        applyPurificationAndPublish(
            raw = ReaderModeState(
                visible = true,
                loading = false,
                title = book.title,
                byline = activeChapterTitle,
                siteName = "本地 TXT · ${book.charsetName}",
                sourceUrl = book.bookKey,
                blocks = blocks,
                errorMessage = null,
                isLocalTxt = true,
                bookKey = book.bookKey,
                charsetName = book.charsetName,
                chapters = chapterItems,
                currentChapterIndex = chapterIdx,
                initialScrollBlockIndex = savedBlockIdx,
            ),
            preserveScroll = false,
        )
    }

    fun selectReaderChapter(chapterIndex: Int, targetBlockIndex: Int = 0) {
        val book = activeTxtBook ?: return
        val clamped = chapterIndex.coerceIn(0, book.chapters.lastIndex)
        val safeTarget = targetBlockIndex.coerceAtLeast(0)
        val seq = readerChapterSeq.incrementAndGet()
        viewModelScope.launch {
            val blocks = kotlinx.coroutines.withContext(Dispatchers.Default) {
                LocalTxtReaderEngine.buildBlocksForChapter(book, clamped)
            }
            if (readerChapterSeq.get() != seq || activeTxtBook !== book) return@launch
            val cur = rawReaderState ?: _readerModeState.value
            val chapterTitle = book.chapters.getOrNull(clamped)?.title ?: book.title
            applyPurificationAndPublish(
                raw = cur.copy(
                    byline = chapterTitle,
                    blocks = blocks,
                    currentChapterIndex = clamped,
                    initialScrollBlockIndex = safeTarget,
                ),
                preserveScroll = false,
            )
            repository.saveTxtProgress(book.bookKey, clamped, safeTarget)
            repository.updateBookshelfProgress(
                bookKey = book.bookKey,
                chapterIndex = clamped,
                chapterTitle = chapterTitle,
                blockIndex = safeTarget,
                totalChapters = book.chapters.size,
            )
        }
    }

    fun saveCurrentTxtProgress(firstVisibleItemIndex: Int) {
        val cur = _readerModeState.value
        if (!cur.isLocalTxt || cur.bookKey.isBlank()) return
        repository.saveTxtProgress(cur.bookKey, cur.currentChapterIndex, firstVisibleItemIndex)
        repository.updateBookshelfProgress(
            bookKey = cur.bookKey,
            chapterIndex = cur.currentChapterIndex,
            chapterTitle = cur.byline,
            blockIndex = firstVisibleItemIndex,
            totalChapters = cur.chapters.size,
        )
    }

    fun toggleCurrentWebReaderBookshelf(): Boolean {
        val cur = _readerModeState.value
        if (!cur.visible || cur.isLocalTxt || !cur.sourceUrl.startsWith("http", ignoreCase = true)) {
            return false
        }
        val existing = BookshelfHelper.findMatchingWebBook(
            shelf = repository.bookshelf.value,
            tocUrl = cur.tocUrl,
            chapterUrl = cur.sourceUrl,
        )
        return if (existing != null) {
            repository.deleteBookshelfItem(existing.id)
            _uiToast.value = "已从书架移除"
            false
        } else {
            val bookKey = BookshelfHelper.computeWebBookKey(cur.tocUrl, cur.sourceUrl)
            val fallbackTitle = cur.siteName.takeIf { it.isNotBlank() }?.let { "${cur.title.take(20)} ($it)" }
                ?: cur.title
            repository.upsertBookshelfItem(
                BookshelfItem(
                    id = UUID.randomUUID().toString(),
                    bookKey = bookKey,
                    title = cur.title.ifBlank { fallbackTitle },
                    sourceType = BookSourceType.WEB_NOVEL,
                    totalChapters = cur.chapters.size,
                    currentChapterIndex = cur.currentChapterIndex,
                    currentChapterTitle = cur.title,
                    webChapterUrl = cur.sourceUrl,
                    webTocUrl = cur.tocUrl,
                    siteName = cur.siteName,
                    lastReadAtMs = System.currentTimeMillis(),
                ),
            )
            _uiToast.value = "已加入书架"
            true
        }
    }

    fun openBookshelfItem(item: BookshelfItem) {
        if (item.sourceType == BookSourceType.LOCAL_TXT) {
            val file = File(item.localFilePath)
            if (item.localFilePath.isBlank() || !file.isFile) {
                _uiToast.value = "本地书籍文件已丢失，请重新导入"
                return
            }
            viewModelScope.launch(Dispatchers.IO) {
                val bytes = runCatching { file.readBytes() }.getOrElse {
                    _uiToast.value = "书籍读取失败：${it.message ?: "未知错误"}"
                    return@launch
                }
                openParsedTxtBytes(
                    bookKey = item.bookKey,
                    rawName = item.title,
                    bytes = bytes,
                )
            }
        } else {
            val targetUrl = item.webChapterUrl.ifBlank { item.webTocUrl }.trim()
            if (!targetUrl.startsWith("http", ignoreCase = true)) {
                _uiToast.value = "网页地址无效"
                return
            }
            val tab = currentTab()
            _route.value = AppRoute.BROWSER
            activeTxtBook = null
            currentPreloadedHtml = null
            pendingReaderJob?.cancel()
            preloadNextJob?.cancel()
            pendingReaderTabId = tab.id
            _readerModeState.value = ReaderModeState(
                visible = true,
                loading = true,
                title = item.title,
                siteName = item.siteName,
                sourceUrl = targetUrl,
                tocUrl = item.webTocUrl,
            )
            engineAdapter.loadUrl(tab.id, targetUrl)
            pendingReaderJob = viewModelScope.launch {
                delay(10_000L)
                if (pendingReaderTabId == tab.id) {
                    pendingReaderTabId = null
                    _readerModeState.update { it.copy(loading = false) }
                    _uiToast.value = "章节加载超时，请重试"
                }
            }
        }
    }

    fun toggleBookshelfPin(id: String) {
        repository.toggleBookshelfPin(id)
    }

    fun renameBookshelfItem(id: String, newTitle: String) {
        repository.renameBookshelfItem(id, newTitle)
    }

    fun deleteBookshelfItem(id: String) {
        repository.deleteBookshelfItem(id)
    }

    suspend fun searchInReader(query: String): List<LocalTxtReaderEngine.ReaderSearchMatch> {
        val clean = query.trim()
        if (clean.isEmpty()) return emptyList()
        val cur = _readerModeState.value
        val book = activeTxtBook
        return kotlinx.coroutines.withContext(Dispatchers.Default) {
            if (cur.isLocalTxt && book != null) {
                LocalTxtReaderEngine.searchTxtBook(book, clean)
            } else {
                LocalTxtReaderEngine.searchBlocks(
                    blocks = cur.blocks,
                    query = clean,
                    chapterIndex = 0,
                    chapterTitle = cur.title,
                )
            }
        }
    }

    fun startElementPicker() {
        val tab = currentTab()
        val host = AdBlockFilter.extractHost(tab.url)
        if (host.isBlank() || tab.url == "about:blank") {
            _uiToast.value = "请先打开网页再标记拦截元素"
            return
        }
        _elementPickerState.value = ElementPickerState(active = true, host = host)
        engineAdapter.setElementPickerActive(tab.id, true)
    }

    fun expandElementPickerParent() {
        if (!_elementPickerState.value.active) return
        engineAdapter.expandElementPickerParent(currentTab().id)
    }

    fun cancelElementPicker() {
        if (_elementPickerState.value.active) {
            engineAdapter.setElementPickerActive(currentTab().id, false)
        }
        _elementPickerState.value = ElementPickerState()
    }

    fun confirmBlockPickedElement() {
        val st = _elementPickerState.value
        val host = st.host.trim()
        val sel = st.selectedSelector.trim()
        if (host.isBlank() || sel.isBlank()) {
            _uiToast.value = "请先在网页上点击要屏蔽的元素"
            return
        }
        val next = repository.updatePrivacy { cfg ->
            val curForHost = cfg.customElementRules[host].orEmpty()
            val updatedForHost = (listOf(sel) + curForHost).distinct().take(60)
            cfg.copy(customElementRules = cfg.customElementRules + (host to updatedForHost))
        }
        cancelElementPicker()
        engineAdapter.applyPrivacyConfig(next)
        _uiToast.value = "已添加 $host 元素屏蔽规则"
    }

    fun removeCustomElementRule(host: String, selector: String) {
        val next = repository.updatePrivacy { cfg ->
            val curForHost = cfg.customElementRules[host].orEmpty().filterNot { it == selector }
            val nextMap = if (curForHost.isEmpty()) {
                cfg.customElementRules - host
            } else {
                cfg.customElementRules + (host to curForHost)
            }
            cfg.copy(customElementRules = nextMap)
        }
        engineAdapter.applyPrivacyConfig(next)
    }

    fun saveUserScript(
        code: String,
        existingId: String? = null,
        sourceUrlOverride: String? = null,
    ): Result<UserScriptItem> = runCatching {
        val trimmed = code.trim()
        if (trimmed.isEmpty()) error("脚本内容不能为空")
        val meta = UserScriptEngine.parseMetadata(trimmed)
        val existing = existingId?.let { id -> repository.userScripts.value.firstOrNull { it.id == id } }
        val overrideUrl = sourceUrlOverride?.trim()?.takeIf {
            (it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)) &&
                !UserScriptEngine.isMetaOnlyUrl(it)
        }
        val effectiveSourceUrl = overrideUrl
            ?: UserScriptEngine.resolveDownloadSourceUrl(
                sourceUrl = "",
                meta = meta,
            ).ifBlank {
                existing?.sourceUrl?.trim()?.takeIf { !UserScriptEngine.isMetaOnlyUrl(it) }.orEmpty()
            }
        val item = UserScriptItem(
            id = existing?.id ?: UUID.randomUUID().toString(),
            name = meta.name,
            version = meta.version,
            description = meta.description,
            matches = meta.matches,
            excludes = meta.excludes,
            runAt = meta.runAt,
            enabled = existing?.enabled ?: true,
            code = trimmed,
            sourceUrl = effectiveSourceUrl,
            updatedAtMs = System.currentTimeMillis(),
            grants = meta.grants,
            connects = meta.connects,
            requires = meta.requires,
        )
        repository.saveUserScript(item)
        item
    }

    private suspend fun fetchUserScriptText(rawUrl: String): Pair<String, String> = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val cleanUrl = rawUrl.trim()
        if (!cleanUrl.startsWith("http://", ignoreCase = true) &&
            !cleanUrl.startsWith("https://", ignoreCase = true)
        ) {
            error("请输入 http:// 或 https:// 开头的脚本链接")
        }
        CronetHttpClient.init(appContext)
        val cookie = runCatching { CookieManager.getInstance().getCookie(cleanUrl).orEmpty() }.getOrDefault("")
        val (body, finalUrl) = CronetHttpClient.fetchTextWithRedirects(
            startUrl = cleanUrl,
            referer = "",
            userAgent = "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/138.0.0.0 Mobile Safari/537.36",
            cookie = cookie,
            timeoutMs = 12_000,
            maxBytes = 1024 * 1024,
        )
        val trimmed = body.trim()
        if (trimmed.isEmpty()) error("脚本内容为空")
        if (trimmed.startsWith("<!DOCTYPE html", ignoreCase = true) ||
            trimmed.startsWith("<html", ignoreCase = true)
        ) {
            error("目标链接返回的是网页而非 .user.js 脚本文件")
        }
        if (!UserScriptEngine.hasExecutableBody(trimmed)) {
            error("目标文件仅包含脚本头（如 .meta.js），缺少可执行代码")
        }
        trimmed to finalUrl.ifBlank { cleanUrl }
    }

    private fun normalizeScriptUrl(raw: String): String =
        raw.trim().substringBefore('#').trimEnd('/')

    private fun findExistingUserScript(sourceUrl: String, parsedName: String): UserScriptItem? {
        val normSource = normalizeScriptUrl(sourceUrl)
        val list = repository.userScripts.value
        if (normSource.isNotEmpty()) {
            list.firstOrNull { normalizeScriptUrl(it.sourceUrl) == normSource }?.let { return it }
        }
        val cleanName = parsedName.trim()
        if (cleanName.isNotEmpty() && cleanName != "未命名脚本") {
            return list.firstOrNull { it.name.trim() == cleanName && it.sourceUrl.isNotBlank() }
        }
        return null
    }

    suspend fun installUserScriptFromUrl(rawUrl: String): Result<UserScriptItem> = runCatching {
        val (code, finalUrl) = fetchUserScriptText(rawUrl)
        val meta = UserScriptEngine.parseMetadata(code)
        val preferredSource = UserScriptEngine.resolveDownloadSourceUrl("", meta).ifBlank { finalUrl }
        val existing = findExistingUserScript(preferredSource, meta.name)
            ?: findExistingUserScript(finalUrl, meta.name)
        saveUserScript(
            code = code,
            existingId = existing?.id,
            sourceUrlOverride = preferredSource,
        ).getOrThrow()
    }

    suspend fun updateUserScriptFromUrl(scriptId: String): Result<Pair<UserScriptItem, Boolean>> = runCatching {
        val existing = repository.userScripts.value.firstOrNull { it.id == scriptId }
            ?: error("脚本不存在")
        val parsedExisting = UserScriptEngine.parseMetadata(existing.code)
        val fetchUrl = UserScriptEngine.resolveDownloadSourceUrl(existing.sourceUrl, parsedExisting)
        if (fetchUrl.isBlank()) error("该脚本未记录可用的完整更新地址")
        val (remoteCode, finalUrl) = fetchUserScriptText(fetchUrl)
        if (remoteCode.trim() == existing.code.trim()) {
            return@runCatching existing to false
        }
        val meta = UserScriptEngine.parseMetadata(remoteCode)
        val nextSource = UserScriptEngine.resolveDownloadSourceUrl("", meta)
            .ifBlank { existing.sourceUrl.trim().takeIf { !UserScriptEngine.isMetaOnlyUrl(it) }.orEmpty() }
            .ifBlank { finalUrl }
        val updated = saveUserScript(
            code = remoteCode,
            existingId = existing.id,
            sourceUrlOverride = nextSource,
        ).getOrThrow()
        updated to true
    }

    suspend fun updateAllUserScripts(): Triple<Int, Int, Int> {
        val snapshot = repository.userScripts.value.toList()
        var updatedCount = 0
        var upToDateCount = 0
        var failedCount = 0
        for (item in snapshot) {
            val meta = UserScriptEngine.parseMetadata(item.code)
            val hasRemote = UserScriptEngine.resolveDownloadSourceUrl(item.sourceUrl, meta).isNotBlank()
            if (!hasRemote) continue
            updateUserScriptFromUrl(item.id)
                .onSuccess { (_, changed) ->
                    if (changed) updatedCount++ else upToDateCount++
                }
                .onFailure {
                    failedCount++
                }
        }
        return Triple(updatedCount, upToDateCount, failedCount)
    }

    fun previewUserScriptFromUrl(url: String) {
        val clean = url.trim()
        if (!clean.startsWith("http://", ignoreCase = true) && !clean.startsWith("https://", ignoreCase = true)) {
            return
        }
        _uiToast.value = "正在读取用户脚本…"
        viewModelScope.launch {
            runCatching {
                val (code, finalUrl) = fetchUserScriptText(clean)
                val meta = UserScriptEngine.parseMetadata(code)
                val sourceUrl = UserScriptEngine.resolveDownloadSourceUrl("", meta).ifBlank { finalUrl }
                val existing = findExistingUserScript(sourceUrl, meta.name)
                    ?: findExistingUserScript(finalUrl, meta.name)
                PendingUserScriptInstall(
                    sourceUrl = sourceUrl,
                    name = meta.name,
                    version = meta.version,
                    description = meta.description,
                    matches = meta.matches,
                    runAt = meta.runAt,
                    code = code,
                    existingScriptId = existing?.id,
                    existingVersion = existing?.version.orEmpty(),
                )
            }.onSuccess { pending ->
                _pendingUserScriptInstall.value = pending
            }.onFailure { err ->
                _uiToast.value = "脚本读取失败：${err.message ?: "请检查链接"}"
            }
        }
    }

    fun confirmPendingUserScriptInstall() {
        val pending = _pendingUserScriptInstall.value ?: return
        _pendingUserScriptInstall.value = null
        saveUserScript(
            code = pending.code,
            existingId = pending.existingScriptId,
            sourceUrlOverride = pending.sourceUrl,
        ).onSuccess { saved ->
            val verb = if (pending.existingScriptId != null) "已更新" else "已安装"
            _uiToast.value = "${verb}脚本：${saved.name} v${saved.version}"
        }.onFailure { err ->
            _uiToast.value = "脚本安装失败：${err.message ?: "格式异常"}"
        }
    }

    fun dismissPendingUserScriptInstall() {
        _pendingUserScriptInstall.value = null
    }

    fun toggleUserScript(id: String, enabled: Boolean) {
        repository.toggleUserScript(id, enabled)
    }

    fun deleteUserScript(id: String) {
        repository.deleteUserScript(id)
    }

    private fun appendUserScriptLog(
        scriptId: String,
        scriptName: String,
        level: String,
        message: String,
        pageUrl: String,
    ) {
        val entry = UserScriptLogEntry(
            id = UUID.randomUUID().toString(),
            scriptId = scriptId,
            scriptName = scriptName,
            level = level,
            message = message,
            pageUrl = pageUrl,
        )
        _userScriptLogs.update { cur -> (listOf(entry) + cur).take(100) }
    }

    fun clearUserScriptLogs() {
        _userScriptLogs.value = emptyList()
    }

    fun invokeUserScriptMenuCommand(scriptId: String, commandId: String) {
        val tabId = currentTab().id
        engineAdapter.invokeUserScriptMenuCommand(tabId, scriptId, commandId)
        _route.value = AppRoute.BROWSER
    }

    fun refreshUserScriptRequires() {
        syncUserScriptRequires(repository.userScripts.value, forceRefresh = true)
    }

    private fun syncUserScriptRequires(scripts: List<UserScriptItem>, forceRefresh: Boolean) {
        requireSyncJob?.cancel()
        requireSyncJob = viewModelScope.launch(Dispatchers.IO) {
            val urlOwners = LinkedHashMap<String, UserScriptItem>()
            for (item in scripts) {
                val effRequires = item.requires.ifEmpty { UserScriptEngine.parseMetadata(item.code, item.name).requires }
                for (raw in effRequires) {
                    val clean = raw.trim()
                    if (clean.isNotEmpty() && !urlOwners.containsKey(clean)) {
                        urlOwners[clean] = item
                    }
                }
            }
            if (urlOwners.isEmpty()) {
                _cachedRequireUrls.value = emptySet()
                engineAdapter.setUserScriptRequires(emptyMap())
                return@launch
            }
            val map = LinkedHashMap<String, String>(repository.getRequireCodeSnapshot(urlOwners.keys))
            _cachedRequireUrls.value = map.keys.toSet()
            engineAdapter.setUserScriptRequires(map.toMap())

            val missingOrRefresh = urlOwners.entries.filter { (url, _) ->
                forceRefresh || !map.containsKey(url)
            }
            if (missingOrRefresh.isEmpty()) return@launch

            CronetHttpClient.init(appContext)
            for ((reqUrl, owner) in missingOrRefresh) {
                if (!UserScriptEngine.isPublicHttpUrl(reqUrl)) {
                    appendUserScriptLog(
                        scriptId = owner.id,
                        scriptName = owner.name,
                        level = "WARN",
                        message = "@require 依赖地址不安全或无效，已跳过：$reqUrl",
                        pageUrl = "",
                    )
                    continue
                }
                val dnsUnsafe = runCatching {
                    val host = UserScriptEngine.extractHost(reqUrl)
                    InetAddress.getAllByName(host).any {
                        it.isLoopbackAddress ||
                            it.isSiteLocalAddress ||
                            it.isLinkLocalAddress ||
                            it.isAnyLocalAddress ||
                            it.isMulticastAddress ||
                            UserScriptEngine.isPrivateOrLoopbackHost(it.hostAddress.orEmpty())
                    }
                }.getOrDefault(false)
                if (dnsUnsafe) {
                    appendUserScriptLog(
                        scriptId = owner.id,
                        scriptName = owner.name,
                        level = "WARN",
                        message = "@require 依赖域名解析到内网地址，已拦截：$reqUrl",
                        pageUrl = "",
                    )
                    continue
                }
                runCatching {
                    val (body, _) = CronetHttpClient.fetchTextWithRedirects(
                        startUrl = reqUrl,
                        referer = "",
                        userAgent = "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/138.0.0.0 Mobile Safari/537.36",
                        cookie = "",
                        timeoutMs = 10_000,
                        maxBytes = UserScriptEngine.MAX_REQUIRE_BYTES,
                    )
                    if (body.isBlank()) error("依赖内容为空")
                    if (body.trimStart().startsWith("<!DOCTYPE html", ignoreCase = true) ||
                        body.trimStart().startsWith("<html", ignoreCase = true)
                    ) {
                        error("目标链接返回了 HTML 页面而非 JS 依赖")
                    }
                    repository.putCachedRequireCode(reqUrl, body)
                    map[reqUrl] = body
                }.onFailure { err ->
                    appendUserScriptLog(
                        scriptId = owner.id,
                        scriptName = owner.name,
                        level = "ERROR",
                        message = "@require 加载失败 ($reqUrl): ${err.message ?: "网络异常"}",
                        pageUrl = "",
                    )
                }
            }
            _cachedRequireUrls.value = map.keys.toSet()
            engineAdapter.setUserScriptRequires(map.toMap())
        }
    }

    fun printCurrentPage(context: Context) {
        val tab = currentTab()
        if (tab.url.isBlank() || tab.url == "about:blank") {
            _uiToast.value = "请先打开网页再打印或导出 PDF"
            return
        }
        val ok = engineAdapter.printCurrentPage(
            context = context,
            tabId = tab.id,
            jobName = tab.title.ifBlank { AdBlockFilter.extractHost(tab.url) }.ifBlank { "KinoBrowser" },
        )
        if (!ok) {
            _uiToast.value = "当前页面暂不支持打印"
        }
    }

    fun pinCurrentPageToHomeScreen(context: Context) {
        val tab = currentTab()
        val url = tab.url.trim()
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
            _uiToast.value = "仅支持将网页添加到桌面"
            return
        }
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) {
            _uiToast.value = "当前桌面启动器不支持固定快捷方式"
            return
        }
        val label = tab.title.ifBlank { AdBlockFilter.extractHost(url) }.ifBlank { "网页快捷方式" }.take(32)
        val launchIntent = android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(url)).apply {
            setClass(context, com.zweb.browser.MainActivity::class.java)
            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val shortcut = ShortcutInfoCompat.Builder(context, "pin_${url.hashCode()}")
            .setShortLabel(label)
            .setLongLabel(label)
            .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
            .setIntent(launchIntent)
            .build()
        val requested = ShortcutManagerCompat.requestPinShortcut(context, shortcut, null)
        _uiToast.value = if (requested) "已请求添加「$label」到桌面" else "添加桌面快捷方式失败"
    }

    fun saveCurrentPageOffline() {
        val tab = currentTab()
        val url = tab.url.trim()
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
            _uiToast.value = "请先打开网页再保存离线页"
            return
        }
        val dir = GenericFileDownloadManager.filesDownloadDir(appContext)
        val rawTitle = tab.title.ifBlank { AdBlockFilter.extractHost(url) }.ifBlank { "webpage" }
        val base = GenericFileDownloadManager.sanitizeFileName(rawTitle).removeSuffix(".mht").removeSuffix(".mhtml")
        val unique = GenericFileDownloadManager.resolveUniqueFileName(dir.list()?.toSet().orEmpty(), "$base.mht")
        val targetFile = File(dir, unique)
        engineAdapter.saveWebArchive(tab.id, targetFile.absolutePath) { savedPath ->
            if (savedPath.isNullOrBlank() || !File(savedPath).isFile || File(savedPath).length() == 0L) {
                _uiToast.value = "离线网页保存失败"
                return@saveWebArchive
            }
            viewModelScope.launch(Dispatchers.IO) {
                val savedFile = File(savedPath)
                val exported = MediaExportHelper.exportFileToPublicDownloads(
                    context = appContext,
                    sourceFile = savedFile,
                    displayName = savedFile.name,
                    mimeType = "multipart/related",
                ).getOrDefault("")
                GenericFileDownloadManager.registerLocalCompletedFile(
                    context = appContext,
                    file = savedFile,
                    sourceUrl = url,
                    mimeType = "multipart/related",
                    exportedPath = exported,
                )
                _uiToast.value = if (exported.isNotBlank()) {
                    "已保存离线网页：$exported"
                } else {
                    "已保存到下载列表：${savedFile.name}"
                }
            }
        }
    }

    fun captureCurrentPageScreenshot(fullPage: Boolean) {
        val tab = currentTab()
        if (tab.url.isBlank() || tab.url == "about:blank") {
            _uiToast.value = "请先打开网页再截图"
            return
        }
        _uiToast.value = if (fullPage) "正在拼接整页长截图…" else "正在截取当前页面…"
        engineAdapter.captureWebScreenshot(tab.id, fullPage) { bmp ->
            if (bmp == null) {
                _uiToast.value = "网页截图失败"
                return@captureWebScreenshot
            }
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    val host = AdBlockFilter.extractHost(tab.url).ifBlank { "page" }
                    val fileName = "kino_${host}_${System.currentTimeMillis()}.png"
                    val res = MediaExportHelper.saveBitmapToGallery(appContext, bmp, fileName)
                    res.onSuccess { path ->
                        _uiToast.value = "已保存截图到相册：$path"
                    }.onFailure { err ->
                        _uiToast.value = "截图保存失败：${err.message ?: "未知错误"}"
                    }
                } finally {
                    runCatching { bmp.recycle() }
                }
            }
        }
    }

    fun handleScannedQrResult(rawText: String) {
        val clean = rawText.trim()
        if (clean.isEmpty()) return
        val extractedUrl = extractFirstHttpUrl(clean)
        if (extractedUrl != null) {
            navigateRoute(AppRoute.BROWSER)
            navigateTo(extractedUrl)
        } else {
            navigateRoute(AppRoute.BROWSER)
            navigateTo(clean)
        }
    }

    fun captureActiveTabThumbnail() {
        val tab = currentTab()
        if (tab.url != "about:blank") {
            engineAdapter.captureTabThumbnail(tab.id)
        }
    }

    fun dismissContextMenu() {
        _contextMenuTarget.value = null
    }

    fun saveImageFromContextMenu(imageUrl: String) {
        val tab = currentTab()
        val pageUrl = tab.url
        val ua = ""
        val cookie = runCatching {
            if (imageUrl.startsWith("http", ignoreCase = true) &&
                AdBlockFilter.isSameRegistrableSite(AdBlockFilter.extractHost(imageUrl), AdBlockFilter.extractHost(pageUrl))
            ) {
                android.webkit.CookieManager.getInstance().getCookie(imageUrl).orEmpty()
            } else ""
        }.getOrDefault("")
        _uiToast.value = "正在保存图片到相册…"
        viewModelScope.launch(Dispatchers.IO) {
            val res = MediaExportHelper.saveImageToGallery(
                context = appContext,
                imageUrl = imageUrl,
                referer = pageUrl,
                userAgent = ua,
                cookie = cookie,
            )
            res.onSuccess {
                _uiToast.value = "已保存图片到相册"
            }.onFailure { err ->
                _uiToast.value = "图片保存失败：${err.message ?: "未知错误"}"
            }
        }
    }

    fun confirmGenericDownload() {
        val prompt = _genericDownloadPrompt.value ?: return
        _genericDownloadPrompt.value = null
        GenericFileDownloadManager.enqueue(appContext, prompt)
            .onSuccess { task -> _uiToast.value = "已开始下载：${task.fileName}" }
            .onFailure { err -> _uiToast.value = "下载启动失败：${err.message ?: "未知错误"}" }
    }

    fun dismissGenericDownload() {
        _genericDownloadPrompt.value = null
    }

    fun dismissExternalSchemePrompt() {
        _externalSchemePrompt.value = null
    }

    fun respondHttpAuth(proceed: Boolean, user: String, pass: String) {
        _httpAuthPrompt.value = null
        engineAdapter.respondHttpAuth(proceed, user, pass)
    }

    fun respondWebPermission(grant: Boolean) {
        _webPermissionPrompt.value = null
        engineAdapter.respondWebPermission(grant)
    }

    fun deliverFileChooserResult(uris: Array<Uri>?) {
        _fileChooserPrompt.value = null
        engineAdapter.deliverFileChooserResult(uris)
    }

    fun openSiteInfo() {
        _siteInfoOpen.value = true
    }

    fun closeSiteInfo() {
        _siteInfoOpen.value = false
    }

    fun clearCurrentSiteData() {
        val tab = currentTab()
        val origin = MediaSniffRules.extractOriginOrEmpty(tab.url)
        val host = AdBlockFilter.extractHost(tab.url)
        if (origin.isBlank() && host.isBlank()) {
            _uiToast.value = "当前页面无站点存储数据"
            return
        }
        engineAdapter.clearSiteData(host, origin) {
            _uiToast.value = "已清除 ${host.ifBlank { "当前站点" }} 的 Cookie 与缓存"
            _siteInfoOpen.value = false
            reloadCurrentTab()
        }
    }

    fun setBlockThirdPartyCookies(enabled: Boolean) {
        val next = repository.updatePrivacy { it.copy(blockThirdPartyCookies = enabled) }
        engineAdapter.applyPrivacyConfig(next)
    }

    fun clearUiToast() {
        _uiToast.value = null
    }

    fun showUiToast(message: String) {
        _uiToast.value = message
    }

    fun openDownloaderSheet(): Boolean {
        val tab = currentTab()
        val live = _liveVideoState.value
        val tabVideo = tab.activeVideoState
        val rawMedia = pickBestDetectedMedia() ?: if (live.hasVideo || tabVideo.hasVideo) {
            DetectedMedia(
                id = UUID.randomUUID().toString(),
                url = "mse-record://live",
                kind = MediaKind.OTHER,
                pageUrl = tab.url,
                title = tab.title.ifBlank { live.title }.ifBlank { "网页视频" },
                posterUrl = live.poster.ifBlank { tabVideo.poster },
                durationSec = maxOf(live.durationSec, tabVideo.durationSec),
                videoWidth = maxOf(live.videoWidth, tabVideo.videoWidth),
                videoHeight = maxOf(live.videoHeight, tabVideo.videoHeight),
                referer = tab.url,
                subtitles = tab.detectedSubtitles,
            )
        } else if (tab.detectedSubtitles.isNotEmpty()) {
            DetectedMedia(
                id = UUID.randomUUID().toString(),
                url = "",
                kind = MediaKind.OTHER,
                pageUrl = tab.url,
                title = tab.title.ifBlank { "网页字幕" },
                referer = tab.url,
                subtitles = tab.detectedSubtitles,
            )
        } else null
        if (rawMedia == null) {
            _uiToast.value = "暂未嗅探到可下载的视频流或字幕，请先点击播放网页视频"
            return false
        }
        val bestPoster = rawMedia.posterUrl
            .ifBlank { live.poster }
            .ifBlank { tabVideo.poster }
        val bestDuration = if (rawMedia.durationSec > 1.0) {
            rawMedia.durationSec
        } else {
            maxOf(live.durationSec, tabVideo.durationSec)
        }
        val bestTitle = MediaSniffRules.cleanMediaTitle(rawMedia.title, tab.url)
            .ifBlank { MediaSniffRules.cleanMediaTitle(tab.title, tab.url) }
            .ifBlank {
                rawMedia.title.takeIf { it.isNotBlank() && it != "网页视频" && it != "新标签页" }
                    ?: tab.title.ifBlank { "网页视频" }
            }
        _downloaderMedia.value = rawMedia.copy(
            title = bestTitle,
            posterUrl = bestPoster,
            durationSec = bestDuration,
            videoWidth = if (rawMedia.videoWidth > 0) rawMedia.videoWidth else maxOf(live.videoWidth, tabVideo.videoWidth),
            videoHeight = if (rawMedia.videoHeight > 0) rawMedia.videoHeight else maxOf(live.videoHeight, tabVideo.videoHeight),
            subtitles = (rawMedia.subtitles + tab.detectedSubtitles).distinctBy { it.url },
        )
        refreshDetectedResources(userTriggered = false)
        return true
    }

    fun refreshDetectedResources(userTriggered: Boolean = true) {
        val tab = currentTab()
        val tabId = tab.id
        if (_probingResources.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _probingResources.value = true
            try {
                val live = _liveVideoState.value
                val refFallback = tab.detectedMedia.lastOrNull()?.referer?.ifBlank { tab.url } ?: tab.url
                val uaFallback = tab.detectedMedia.lastOrNull()?.userAgent.orEmpty()
                val cookieFallback = tab.detectedMedia.lastOrNull()?.cookie.orEmpty()

                val nonAdCount = tab.detectedMedia.count { !isLikelyAdVideoSource(it) }
                val refreshedMedia = tab.detectedMedia.map { item ->
                    val probed = MediaProbePipeline.refreshMediaMetadata(item)
                    val matchesLive = (live.currentSrc.isNotBlank() && probed.url == live.currentSrc) ||
                        (nonAdCount == 1 && !isLikelyAdVideoSource(probed))
                    val nextW = if (probed.videoWidth > 0) probed.videoWidth else if (matchesLive) live.videoWidth else 0
                    val nextH = if (probed.videoHeight > 0) probed.videoHeight else if (matchesLive) live.videoHeight else 0
                    val nextDur = if (probed.durationSec > 1.0) probed.durationSec else if (matchesLive) live.durationSec else 0.0
                    val nextVariants = if (probed.variants.size == 1 && probed.variants[0].height <= 0 && nextH > 0) {
                        listOf(
                            probed.variants[0].copy(
                                width = nextW,
                                height = nextH,
                                label = MediaProbePipeline.formatResolutionLabel(nextW, nextH),
                            )
                        )
                    } else probed.variants
                    probed.copy(
                        videoWidth = nextW,
                        videoHeight = nextH,
                        durationSec = nextDur,
                        variants = nextVariants,
                    )
                }

                val allSubsRaw = (tab.detectedSubtitles + refreshedMedia.flatMap { it.subtitles }).distinctBy { it.url }
                val refreshedSubs = allSubsRaw.map { sub ->
                    MediaProbePipeline.probeSubtitleSize(
                        sub = sub,
                        referer = refFallback,
                        userAgent = uaFallback,
                        cookie = cookieFallback,
                    )
                }
                val subMap = refreshedSubs.associateBy { it.url }
                val finalMedia = refreshedMedia.map { m ->
                    m.copy(subtitles = (m.subtitles + refreshedSubs).distinctBy { it.url }.map { subMap[it.url] ?: it })
                }

                _tabs.update { list ->
                    list.map { t ->
                        if (t.id != tabId) t
                        else t.copy(detectedMedia = finalMedia, detectedSubtitles = refreshedSubs)
                    }
                }
                _downloaderMedia.update { cur ->
                    if (cur == null) null
                    else {
                        val updated = finalMedia.firstOrNull { it.url == cur.url }
                        updated?.copy(
                            title = cur.title,
                            posterUrl = updated.posterUrl.ifBlank { cur.posterUrl },
                            subtitles = refreshedSubs,
                        ) ?: cur.copy(subtitles = refreshedSubs)
                    }
                }
                if (userTriggered) {
                    _uiToast.value = "已刷新 ${finalMedia.size} 个视频与 ${refreshedSubs.size} 个字幕信息"
                }
            } catch (err: Exception) {
                if (userTriggered) {
                    _uiToast.value = "探测失败：${err.message ?: "网络异常"}"
                }
            } finally {
                _probingResources.value = false
            }
        }
    }

    fun startMseRecording(editedTitle: String, playlistGroup: String, fastMode: Boolean) {
        _downloaderMedia.value = null
        val tab = currentTab()
        val live = _liveVideoState.value
        val dur = maxOf(live.durationSec, tab.activeVideoState.durationSec)
        val sid = MseStreamRecorder.startSession(
            context = appContext,
            title = editedTitle.ifBlank { tab.title },
            playlistGroup = playlistGroup,
            fastMode = fastMode,
            durationSec = dur,
        )
        MseStreamRecorder.onAutoFinishRequested = { stopAndExportMseRecording() }
        val endpoint = LocalMediaProxy.mseChunkEndpoint(sid)
        engineAdapter.controlActiveVideo(
            tabId = tab.id,
            action = "startMseRecord",
            value = if (fastMode) 1.0 else 0.0,
            text = endpoint,
        )
        _uiToast.value = if (fastMode) {
            "已开启静音极速缓存，播完将自动保存为 MP4"
        } else {
            "已开启边播边存，随时可点击顶部保存 MP4"
        }
    }

    fun stopAndExportMseRecording() {
        engineAdapter.controlActiveVideo(currentTab().id, "stopMseRecord")
        viewModelScope.launch(Dispatchers.IO) {
            val result = MseStreamRecorder.stopAndExport(appContext)
            result.onSuccess { outFile ->
                MediaDownloadService.refreshNow(appContext)
                MediaDownloadService.resumePendingMuxesIfNeeded(appContext)
                MseStreamRecorder.cleanupStaleRecordings(appContext)
                _uiToast.value = "已保存至媒体库：${outFile.name}"
            }.onFailure { err ->
                _uiToast.value = err.message ?: "缓存保存失败"
            }
        }
    }

    fun cancelMseRecording() {
        engineAdapter.controlActiveVideo(currentTab().id, "stopMseRecord")
        MseStreamRecorder.cancelSession()
        _uiToast.value = "已取消视频缓存录制"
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

    fun startBatchDownload(
        videos: List<SelectedVideoDownload>,
        subtitles: List<SubtitleOption>,
        editedTitle: String,
        playlistGroup: String,
        keepRawTs: Boolean = false,
    ) {
        _downloaderMedia.value = null
        val tab = currentTab()
        val mseOnly = videos.filter { it.media.url.startsWith("mse-record://") }
        val httpVideos = videos.filter { sel ->
            val u = sel.quality.url.ifBlank { sel.media.url }
            u.startsWith("http://", ignoreCase = true) || u.startsWith("https://", ignoreCase = true)
        }
        val httpSubtitles = subtitles.filter { sub ->
            sub.url.startsWith("http://", ignoreCase = true) || sub.url.startsWith("https://", ignoreCase = true)
        }

        if (httpVideos.isEmpty() && httpSubtitles.isEmpty()) {
            if (mseOnly.isNotEmpty()) {
                startMseRecording(editedTitle, playlistGroup, fastMode = true)
            } else {
                _uiToast.value = "请至少勾选 1 个视频或字幕资源"
            }
            return
        }

        val baseRaw = editedTitle.ifBlank {
            httpVideos.firstOrNull()?.media?.title ?: tab.title
        }
        val safeBaseTitle = sanitizeDownloadName(baseRaw)
        val group = sanitizePlaylistGroup(playlistGroup, defaultName = "默认下载")
        val firstMedia = httpVideos.firstOrNull()?.media ?: tab.detectedMedia.lastOrNull()
        val subReferer = firstMedia?.referer?.ifBlank { tab.url } ?: tab.url
        val subUa = firstMedia?.userAgent.orEmpty()
        val subCookie = firstMedia?.cookie.orEmpty()

        viewModelScope.launch(Dispatchers.IO) {
            val downloadsRoot = File(appContext.getExternalFilesDir(null) ?: appContext.filesDir, "downloads")
            val outDir = resolveSafeGroupDir(downloadsRoot, group)
            outDir.mkdirs()

            var enqueuedVideos = 0
            httpVideos.forEachIndexed { idx, sel ->
                runCatching {
                    val media = sel.media
                    val quality = sel.quality
                    val itemTitle = if (httpVideos.size <= 1) safeBaseTitle else "${safeBaseTitle}_${idx + 1}"
                    val taskId = UUID.randomUUID().toString()
                    val cacheDir = File(appContext.filesDir, "dl_cache/$taskId").absolutePath
                    val ext = if (keepRawTs && quality.url.contains(".m3u8", ignoreCase = true)) "ts" else "mp4"
                    val outPath = File(outDir, "$itemTitle.$ext").absolutePath
                    CoreBridge.enqueueMediaDownload(
                        taskId = taskId,
                        title = itemTitle,
                        pageUrl = media.pageUrl,
                        streamUrl = quality.url.ifBlank { media.url },
                        audioUrl = quality.audioUrl,
                        subtitleUrl = null,
                        playlistGroup = group,
                        cacheDir = cacheDir,
                        outputPath = outPath,
                        referer = media.referer,
                        userAgent = media.userAgent,
                        cookie = media.cookie,
                        concurrency = _downloadConcurrency.value,
                        totalBytesEstimate = quality.estimatedBytes.takeIf { it > 0L } ?: media.sizeBytes,
                    )
                    MediaDownloadService.registerRelayContext(
                        taskId = taskId,
                        referer = media.referer,
                        userAgent = media.userAgent,
                        cookie = media.cookie,
                        isIncognito = tab.isIncognito,
                    )
                    MediaDownloadService.startTask(appContext, taskId)
                    enqueuedVideos++
                }.onFailure { err ->
                    Log.e("ZBrowserDownload", "Failed to enqueue video ${sel.media.url}", err)
                }
            }

            if (enqueuedVideos > 0) {
                MediaDownloadService.refreshNow(appContext)
                MediaDownloadService.resumePendingMuxesIfNeeded(appContext)
                MseStreamRecorder.cleanupStaleRecordings(appContext)
            }

            var savedSubtitles = 0
            httpSubtitles.forEachIndexed { idx, sub ->
                val subExt = when {
                    sub.url.contains(".srt", ignoreCase = true) -> "srt"
                    sub.url.contains(".ass", ignoreCase = true) -> "ass"
                    sub.url.contains(".ssa", ignoreCase = true) -> "ssa"
                    else -> "vtt"
                }
                val fileName = if (idx == 0 && httpSubtitles.size == 1) {
                    "$safeBaseTitle.$subExt"
                } else {
                    val langTag = sub.lang.trim()
                        .ifBlank { sub.label.trim() }
                        .replace(Regex("[^A-Za-z0-9\\u4e00-\\u9fa5_-]"), "_")
                        .take(16)
                        .ifBlank { "sub${idx + 1}" }
                    if (idx == 0) "$safeBaseTitle.$subExt" else "$safeBaseTitle.$langTag.$subExt"
                }
                val outFile = File(outDir, fileName)
                val ok = runCatching {
                    val (content, _) = MediaProbePipeline.fetchTextWithRedirects(
                        startUrl = sub.url,
                        referer = subReferer,
                        userAgent = subUa,
                        cookie = subCookie,
                    )
                    if (content.isNotBlank()) {
                        outFile.writeText(content, Charsets.UTF_8)
                        true
                    } else false
                }.getOrDefault(false)
                if (ok) savedSubtitles++
            }

            _uiToast.value = when {
                enqueuedVideos > 0 && savedSubtitles > 0 ->
                    "已开始下载 $enqueuedVideos 个视频，并保存 $savedSubtitles 个字幕（$group）"
                enqueuedVideos > 0 ->
                    "已加入下载：$enqueuedVideos 个视频（目录：$group）"
                savedSubtitles > 0 ->
                    "已保存 $savedSubtitles 个字幕文件至「$group」"
                else ->
                    "下载启动失败，请检查网络连接"
            }
        }
    }

    private fun sanitizePlaylistGroup(raw: String, defaultName: String = "默认"): String {
        val cleaned = raw
            .replace("..", "_")
            .replace(Regex("[\\\\/:*?\"<>|\\x00-\\x1f]"), "_")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim('.')
            .take(48)
        return cleaned.ifBlank { defaultName }
    }

    private fun resolveSafeGroupDir(downloadsRoot: File, sanitizedGroup: String): File {
        downloadsRoot.mkdirs()
        val rootCanonical = downloadsRoot.canonicalPath
        val candidate = File(downloadsRoot, sanitizedGroup)
        return if (candidate.canonicalPath.startsWith(rootCanonical + File.separator) || candidate.canonicalPath == rootCanonical) {
            candidate
        } else {
            File(downloadsRoot, "默认下载")
        }
    }

    private fun sanitizeDownloadName(raw: String): String = raw
        .replace(Regex("[\\\\/:*?\"<>|\\r\\n\\t]"), "_")
        .replace(Regex("\\s+"), " ")
        .trim()
        .trimEnd('.', ' ')
        .take(80)
        .trimEnd('.', ' ')
        .ifBlank { "video_${System.currentTimeMillis() % 100000}" }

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
        val group = sanitizePlaylistGroup(playlistGroup, defaultName = "默认")
        val refClean = referer.trim()
        viewModelScope.launch(Dispatchers.IO) {
            val downloadsRoot = File(appContext.getExternalFilesDir(null) ?: appContext.filesDir, "downloads")
            val outDir = resolveSafeGroupDir(downloadsRoot, group)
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
                    MediaDownloadService.registerRelayContext(
                        taskId = taskId,
                        referer = refClean,
                        userAgent = "",
                        cookie = "",
                        isIncognito = false,
                    )
                    MediaDownloadService.startTask(appContext, taskId)
                }
            }
            MediaDownloadService.refreshNow()
        MediaDownloadService.resumePendingMuxesIfNeeded(appContext)
            _uiToast.value = "已添加 ${urls.size} 个下载任务"
        }
    }

    fun setPipMode(inPip: Boolean) {
        _isInPipMode.value = inPip
    }

    fun onPipDismissed() {
        _isInPipMode.value = false
        if (_isSeamlessFullscreen.value) {
            runCatching { engineAdapter.pauseActiveVideo(currentTab().id) }
            exitSeamlessFullscreen(immediate = true)
        }
        if (_route.value == AppRoute.PLAYER) {
            playerController.pause()
        }
    }

    fun setWebSleepTimer(minutes: Int) {
        webSleepJob?.cancel()
        _webSleepTimerMinutes.value = minutes
        if (minutes > 0) {
            webSleepJob = viewModelScope.launch {
                delay(minutes * 60_000L)
                runCatching { engineAdapter.pauseActiveVideo(currentTab().id) }
                _webSleepTimerMinutes.value = 0
                _uiToast.value = "睡眠定时已到，已暂停播放"
            }
        }
    }

    fun openCinemaPlayer(
        backgroundAudioOnly: Boolean = false,
        startLandscape: Boolean = false,
    ): Boolean {
        val media = pickBestDetectedMedia()
        if (media == null) {
            _uiToast.value = "暂未捕获到可接管的视频流，请先点击播放视频后再试"
            return false
        }
        return playDetectedMedia(
            media = media,
            backgroundAudioOnly = backgroundAudioOnly,
            startLandscape = startLandscape,
        )
    }

    fun playDetectedMedia(
        media: DetectedMedia,
        backgroundAudioOnly: Boolean = false,
        startLandscape: Boolean = false,
        preferredQualityId: String? = null,
        preferredSubtitleUrl: String? = null,
    ): Boolean {
        if (_isSeamlessFullscreen.value) {
            exitSeamlessFullscreen(immediate = true)
        }
        releaseActiveDownloadPlayback()
        val tab = currentTab()
        val liveSec = maxOf(_liveVideoState.value.currentTimeSec, tab.activeVideoState.currentTimeSec)
        val webTimeMs = (liveSec * 1000.0).toLong().coerceAtLeast(0L)
        val resumePosMs = if (webTimeMs > 1000L) webTimeMs else (lastPlaybackPosByUrl[media.url] ?: 0L)
        currentRawMediaUrl = media.url
        engineAdapter.pauseActiveVideo(tab.id)
        val sessionId = UUID.randomUUID().toString()
        currentProxySessionId = sessionId
        currentProxySessionTabId = tab.id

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
        val firstRaw = media.variants.firstOrNull { preferredQualityId != null && it.id == preferredQualityId }
            ?: media.variants.firstOrNull()
        val first = proxiedQualities.firstOrNull { preferredQualityId != null && it.id == preferredQualityId }
            ?: proxiedQualities.firstOrNull()
            ?: QualityOption(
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
        if (preferredSubtitleUrl != null) {
            playerController.selectSubtitle(preferredSubtitleUrl)
        }
        val hintW = media.videoWidth.takeIf { it > 0 } ?: tab.activeVideoState.videoWidth
        val hintH = media.videoHeight.takeIf { it > 0 } ?: tab.activeVideoState.videoHeight
        playerController.hintVideoSize(hintW, hintH)
        if (_backgroundPlaybackEnabled.value || backgroundAudioOnly) {
            MediaPlaybackService.ensureRunning(appContext)
        }
        if (!backgroundAudioOnly) {
            if (_route.value != AppRoute.PLAYER) {
                playerReturnRoute = _route.value
            }
            _enteredPlayerInLandscape.value = startLandscape
            _playerLandscape.value = startLandscape
            _route.value = AppRoute.PLAYER
        } else {
            playerController.showToast("已切入后台音频播放")
        }
        return true
    }

    private var seamlessExitJob: Job? = null

    fun enterSeamlessFullscreen(immediate: Boolean = false): Boolean {
        if (_isSeamlessFullscreen.value) return true
        val tab = currentTab()
        if (tab.activeVideoState.hasVideo || _liveVideoState.value.hasVideo) {
            seamlessExitJob?.cancel()
            seamlessExitJob = null
            engineAdapter.setFullscreenSurface(tab.id, true)
            engineAdapter.controlActiveVideo(tab.id, "enterFullscreen")
            _isSeamlessFullscreen.value = true
            return true
        }
        return openCinemaPlayer(startLandscape = true)
    }

    fun exitSeamlessFullscreen(immediate: Boolean = false) {
        seamlessExitJob?.cancel()
        seamlessExitJob = null
        webSleepJob?.cancel()
        _webSleepTimerMinutes.value = 0
        val tabId = currentTab().id
        _isSeamlessFullscreen.value = false
        engineAdapter.controlActiveVideo(tabId, "exitFullscreen") {
            engineAdapter.setFullscreenSurface(tabId, false)
        }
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

    fun selectWebSubtitle(
        subUrl: String?,
        label: String = "",
        referer: String = "",
        userAgent: String = "",
        cookie: String = "",
        announce: Boolean = true,
    ) {
        playerController.selectWebSubtitle(
            url = subUrl,
            label = label,
            referer = referer,
            userAgent = userAgent,
            cookie = cookie,
            announce = announce,
        ) { msg ->
            _uiToast.value = msg
        }
    }

    fun switchSeamlessToExoPlayer(
        backgroundAudioOnly: Boolean = false,
        preferredQualityId: String? = null,
        preferredSubtitleUrl: String? = null,
    ) {
        val media = pickBestDetectedMedia()
        if (media == null) {
            _uiToast.value = "当前为网页加密 MSE 流，保持网页零缓冲直通播放"
            return
        }
        val effectiveSubUrl = preferredSubtitleUrl ?: playerController.webSelectedSubtitleUrl.value
        exitSeamlessFullscreen(immediate = true)
        playDetectedMedia(
            media = media,
            backgroundAudioOnly = backgroundAudioOnly,
            startLandscape = !backgroundAudioOnly,
            preferredQualityId = preferredQualityId,
            preferredSubtitleUrl = effectiveSubUrl,
        )
    }

    fun castActiveWebVideoToDlna(device: DlnaDevice, fallbackTitle: String) {
        val media = pickBestDetectedMedia()
        val rawUrl = media?.url?.takeIf { MediaSniffRules.isRemotePushableHttpUrl(it) }
            ?: _liveVideoState.value.currentSrc.takeIf { MediaSniffRules.isRemotePushableHttpUrl(it) }
        if (rawUrl.isNullOrBlank()) {
            _uiToast.value = "当前视频为网页加密流，暂不支持直投电视"
            return
        }
        val title = media?.title?.ifBlank { fallbackTitle } ?: fallbackTitle
        val referer = media?.referer?.ifBlank { currentTab().url } ?: currentTab().url
        playerController.castExternalMediaToDlna(
            device = device,
            rawStreamUrl = rawUrl,
            title = title,
            referer = referer,
            userAgent = media?.userAgent.orEmpty(),
            cookie = media?.cookie.orEmpty(),
        ) {
            engineAdapter.pauseActiveVideo(currentTab().id)
        }
    }

    fun exitWebFullScreen() {
        engineAdapter.exitWebFullScreen(currentTab().id)
        _isWebFullscreen.value = false
    }

    fun togglePlayerLandscapeFromUi() {
        _enteredPlayerInLandscape.value = false
        _playerLandscape.value = !_playerLandscape.value
    }

    fun handlePlayerBack() {
        if (_playerLandscape.value && !_enteredPlayerInLandscape.value) {
            _playerLandscape.value = false
        } else {
            exitCinemaPlayer(keepBackgroundAudio = false)
        }
    }

    fun exitCinemaPlayer(keepBackgroundAudio: Boolean) {
        val curPos = playerController.currentPositionMs()
        if (curPos > 1000L) {
            currentRawMediaUrl?.let { lastPlaybackPosByUrl[it] = curPos }
        }
        if (keepBackgroundAudio) {
            MediaPlaybackService.ensureRunning(appContext)
        } else {
            playerController.pause()
            MediaPlaybackService.stop(appContext)
            releaseActiveDownloadPlayback()
        }
        _playerLandscape.value = false
        _enteredPlayerInLandscape.value = false
        _route.value = playerReturnRoute.takeIf { it != AppRoute.PLAYER } ?: AppRoute.BROWSER
    }

    private fun releaseActiveDownloadPlayback() {
        activeDownloadProxySessionId?.let { sid ->
            LocalMediaProxy.unregisterDownloadSession(sid)
        }
        activeDownloadProxySessionId = null
        activeDownloadPlaybackTaskId?.let { tid ->
            MediaDownloadService.releasePlaybackCachePin(appContext, tid)
        }
        activeDownloadPlaybackTaskId = null
    }

    fun playActiveDownloadTask(task: DownloadTaskSnapshot) {
        if (task.state == DownloadTaskState.COMPLETED) {
            val outFile = File(task.outputPath)
            if (outFile.isFile && outFile.length() > 1024L) {
                playLocalFile(task.outputPath, task.title)
                return
            }
        }
        viewModelScope.launch {
            val resolved = withContext(Dispatchers.IO) {
                val ctx = MediaDownloadService.resolveDownloadContext(appContext, task)
                val cacheDir = ctx.cacheDir
                val cleanUrlPath = task.streamUrl.substringBefore('?').substringBefore('#').lowercase()
                val hasPlaybackJson = File(cacheDir, "playback.json").isFile
                val isHls = hasPlaybackJson ||
                    task.containerType.equals("ts", ignoreCase = true) ||
                    (task.audioUrl.isNullOrBlank() && (
                        cleanUrlPath.endsWith(".m3u8") ||
                            cleanUrlPath.endsWith(".m3u") ||
                            File(cacheDir, "seg_000000.ts").isFile ||
                            File(cacheDir, "seg_000000.m4s").isFile
                        ))
                val hasLocalPart = File(cacheDir, "download.part").let { it.isFile && it.length() > 0L } ||
                    File(cacheDir, "video.part").let { it.isFile && it.length() > 0L } ||
                    File(cacheDir, "video.mp4").let { it.isFile && it.length() > 0L } ||
                    File(task.outputPath).let { it.isFile && it.length() > 0L }
                val playable = hasPlaybackJson || hasLocalPart || task.streamUrl.isNotBlank()
                val sidecarSub = task.subtitlePath?.takeIf { it.isNotBlank() }?.let { File(it) }
                    ?.takeIf { it.isFile && it.length() > 0L }
                Triple(ctx, isHls to playable, sidecarSub)
            }
            val (ctx, flags, sidecarSub) = resolved
            val (isHls, playable) = flags
            if (!playable) {
                _uiToast.value = "该下载任务暂无可播放源"
                return@launch
            }
            if (_isSeamlessFullscreen.value) {
                exitSeamlessFullscreen(immediate = true)
            }
            releaseActiveDownloadPlayback()
            currentProxySessionId = null
            currentProxySessionTabId = null

            val sessionId = UUID.randomUUID().toString()
            activeDownloadPlaybackTaskId = task.taskId
            activeDownloadProxySessionId = sessionId
            MediaDownloadService.acquirePlaybackCachePin(task.taskId)

            val taskId = task.taskId
            LocalMediaProxy.registerDownloadSession(
                sessionId = sessionId,
                taskId = taskId,
                cacheDir = ctx.cacheDir,
                outputPath = task.outputPath,
                sourceUrl = task.streamUrl,
                audioUrl = task.audioUrl,
                containerType = task.containerType,
                referer = ctx.referer,
                userAgent = ctx.userAgent,
                cookie = ctx.cookie,
                latestStreamUrlProvider = {
                    MediaDownloadService.tasks.value
                        .firstOrNull { it.taskId == taskId }
                        ?.streamUrl
                        ?.takeIf { it.isNotBlank() }
                },
                isTaskActiveProvider = {
                    val st = MediaDownloadService.tasks.value
                        .firstOrNull { it.taskId == taskId }
                        ?.state
                    st == DownloadTaskState.DOWNLOADING ||
                        st == DownloadTaskState.QUEUED ||
                        st == DownloadTaskState.RELAYING ||
                        st == DownloadTaskState.REFRESHING_TOKEN ||
                        st == DownloadTaskState.MUXING
                },
            )

            val directExt = task.containerType.lowercase().takeIf {
                it == "mp4" || it == "webm" || it == "mkv" || it == "mov"
            } ?: "mp4"
            val streamUrl = if (isHls) {
                LocalMediaProxy.buildDownloadHlsPlaylistUrl(sessionId)
            } else {
                LocalMediaProxy.buildDownloadDirectMediaUrl(sessionId, isAudio = false, ext = directExt)
            }
            val audioUrl = if (!isHls && !task.audioUrl.isNullOrBlank()) {
                LocalMediaProxy.buildDownloadDirectMediaUrl(sessionId, isAudio = true, ext = "m4a")
            } else {
                null
            }
            val subtitleOptions = sidecarSub?.let { file ->
                val subUri = Uri.fromFile(file).toString()
                playerController.registerLocalSubtitleUris(listOf(subUri))
                listOf(
                    SubtitleOption(
                        url = subUri,
                        label = "本地字幕 (${file.extension})",
                        lang = "und",
                        isDefault = true,
                    ),
                )
            }.orEmpty()

            val posKey = task.streamUrl.ifBlank { task.taskId }
            currentRawMediaUrl = posKey
            val resumePosMs = lastPlaybackPosByUrl[posKey] ?: 0L

            playerController.playMedia(
                streamUrl = streamUrl,
                title = task.title,
                posterUrl = "",
                qualities = listOf(QualityOption("downloading", "边下边播", streamUrl)),
                selectedQualityId = "downloading",
                subtitles = subtitleOptions,
                sessionId = sessionId,
                startPositionMs = resumePosMs,
                mimeType = if (isHls) MimeTypes.APPLICATION_M3U8 else null,
                audioUrl = audioUrl,
                directFallbackUrl = null,
            )
            playerController.showToast("边下边播 · 优先读取本地缓存")
            if (_backgroundPlaybackEnabled.value) {
                MediaPlaybackService.ensureRunning(appContext)
            }
            if (_route.value != AppRoute.PLAYER) {
                playerReturnRoute = _route.value
            }
            _enteredPlayerInLandscape.value = false
            _playerLandscape.value = false
            _route.value = AppRoute.PLAYER
        }
    }

    fun playLocalFile(path: String, title: String) {
        val file = File(path)
        playLocalOrExternalVideoUri(
            uri = Uri.fromFile(file),
            title = title,
        )
    }

    fun playLocalOrExternalVideoUri(
        uri: Uri,
        title: String? = null,
        subtitleUris: List<Pair<Uri, String>> = emptyList(),
        mimeType: String? = null,
    ) {
        if (_isSeamlessFullscreen.value) {
            exitSeamlessFullscreen(immediate = true)
        }
        releaseActiveDownloadPlayback()
        val uriString = uri.toString()
        val resolvedTitle = title?.trim()?.takeIf { it.isNotBlank() }
            ?: resolveUriDisplayName(uri, "本地视频").substringBeforeLast('.').ifBlank { "本地视频" }

        val pickedSubs = subtitleUris.mapIndexed { idx, (subUri, rawLabel) ->
            val subStr = subUri.toString()
            val cleanLabel = rawLabel.trim().ifBlank { resolveUriDisplayName(subUri, "本地字幕") }
            SubtitleOption(
                url = subStr,
                label = cleanLabel,
                lang = "und",
                isDefault = idx == 0,
            )
        }
        if (pickedSubs.isNotEmpty()) {
            playerController.registerLocalSubtitleUris(pickedSubs.map { it.url })
        }

        val sidecarSubs = if (pickedSubs.isEmpty() && uri.scheme.equals("file", ignoreCase = true)) {
            val filePath = uri.path.orEmpty()
            val basePath = filePath.substringBeforeLast('.')
            if (basePath.isNotBlank()) {
                listOf("vtt", "srt", "ass", "ssa").mapNotNull { ext ->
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
            } else emptyList()
        } else {
            emptyList()
        }

        val normalizedMime = when (mimeType?.trim()?.lowercase()) {
            "application/vnd.apple.mpegurl", "application/x-mpegurl" -> androidx.media3.common.MimeTypes.APPLICATION_M3U8
            "application/dash+xml" -> androidx.media3.common.MimeTypes.APPLICATION_MPD
            else -> null
        }
        val qualityLabel = when {
            uri.scheme.equals("http", ignoreCase = true) || uri.scheme.equals("https", ignoreCase = true) -> "外部链接"
            else -> "本地文件"
        }

        playerController.playMedia(
            streamUrl = uriString,
            title = resolvedTitle,
            posterUrl = "",
            qualities = listOf(QualityOption("local", qualityLabel, uriString)),
            selectedQualityId = "local",
            subtitles = pickedSubs.ifEmpty { sidecarSubs },
            sessionId = null,
            mimeType = normalizedMime,
        )
        if (_backgroundPlaybackEnabled.value) {
            MediaPlaybackService.ensureRunning(appContext)
        }
        if (_route.value != AppRoute.PLAYER) {
            playerReturnRoute = _route.value
        }
        _enteredPlayerInLandscape.value = false
        _playerLandscape.value = false
        _route.value = AppRoute.PLAYER
    }

    fun attachLocalSubtitleToPlayer(uri: Uri, displayName: String? = null) {
        val label = displayName?.trim()?.takeIf { it.isNotBlank() }
            ?: resolveUriDisplayName(uri, "本地字幕")
        playerController.attachLocalSubtitle(uri.toString(), label)
    }

    fun attachLocalWebSubtitle(uri: Uri, displayName: String? = null) {
        val label = displayName?.trim()?.takeIf { it.isNotBlank() }
            ?: resolveUriDisplayName(uri, "本地字幕")
        playerController.attachLocalWebSubtitle(uri.toString(), label) { msg ->
            _uiToast.value = msg
        }
    }

    fun navigateRoute(route: AppRoute) {
        if (route == AppRoute.PRIVACY && _route.value != AppRoute.PRIVACY) {
            privacyReturnRoute = if (_route.value == AppRoute.SETTINGS) AppRoute.SETTINGS else AppRoute.BROWSER
        }
        _route.value = route
    }

    fun navigateBackFromPrivacy() {
        _route.value = privacyReturnRoute
    }

    fun isLikelyAdSource(item: DetectedMedia): Boolean = isLikelyAdVideoSource(item)

    /** Cycles the native player through the other videos sniffed on the current page. */
    fun playNextDetectedSource() {
        val sources = currentTab().detectedMedia
            .filter { it.url.isNotBlank() }
            .sortedBy { if (isLikelyAdVideoSource(it)) 1 else 0 }
        if (sources.size <= 1) {
            playerController.showToast("页面中没有其他视频源")
            return
        }
        val curIdx = sources.indexOfFirst { it.url == currentRawMediaUrl }
        val next = sources[(curIdx + 1).mod(sources.size)]
        playDetectedMedia(
            media = next,
            startLandscape = _playerLandscape.value,
        )
        playerController.showToast("切换视频源 ${(curIdx + 1).mod(sources.size) + 1}/${sources.size}")
    }

    private fun isLikelyAdVideoSource(item: DetectedMedia): Boolean {
        val lower = item.url.lowercase()
        if (lower.contains("apd-vlive") ||
            lower.contains("v.gdt.qq.com") ||
            lower.contains("advideo") ||
            lower.contains("preroll") ||
            lower.contains("/advert") ||
            lower.contains("/ads/") ||
            lower.contains("adsmedia") ||
            lower.contains("commercial")
        ) {
            return true
        }
        // Short clips are almost always pre-roll / mid-roll ads (HLS ads included).
        return item.durationSec in 1.0..75.0
    }

    private fun pickBestDetectedMedia(): DetectedMedia? {
        val tab = currentTab()
        val live = if (_liveVideoState.value.hasVideo) _liveVideoState.value else tab.activeVideoState
        val liveSrc = live.currentSrc
        val nonAd = tab.detectedMedia.filterNot { isLikelyAdVideoSource(it) }
        // 1) The stream the page's main <video> is actually playing (unless it's an ad clip).
        nonAd.firstOrNull { liveSrc.isNotBlank() && it.url == liveSrc }?.let { return it }
        // 2) A stream whose duration matches the page video (main feature, not the pre-roll).
        if (live.durationSec > 90.0) {
            nonAd.filter { it.durationSec > 0.0 }
                .minByOrNull { kotlin.math.abs(it.durationSec - live.durationSec) }
                ?.takeIf { kotlin.math.abs(it.durationSec - live.durationSec) < maxOf(15.0, live.durationSec * 0.05) }
                ?.let { return it }
        }
        val detected = tab.detectedMedia
            .mapIndexed { index, item ->
                val remoteBonus = if (MediaSniffRules.isRemotePushableHttpUrl(item.url)) 20 else 0
                val adPenalty = if (isLikelyAdVideoSource(item)) 0 else 10
                val tier = remoteBonus + adPenalty + when (item.kind) {
                    MediaKind.HLS, MediaKind.DASH -> 3
                    MediaKind.MP4, MediaKind.WEBM -> 2
                    MediaKind.OTHER -> 1
                }
                val durBucket = if (item.durationSec > 90.0) item.durationSec.toInt() else 0
                Triple(tier, durBucket * 1000 + index, item)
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

    private fun getTabById(tabId: String): BrowserTab? =
        _tabs.value.firstOrNull { it.id == tabId }

    private fun updateTabById(tabId: String, transform: (BrowserTab) -> BrowserTab) {
        _tabs.update { current ->
            if (current.none { it.id == tabId }) current
            else current.map { tab -> if (tab.id == tabId) transform(tab) else tab }
        }
    }

    private fun updateCurrentTab(transform: (BrowserTab) -> BrowserTab) {
        val targetId = currentTab().id
        updateTabById(targetId, transform)
    }

    private fun normalizeRelayPageUrl(url: String): String =
        url.trim().substringBefore('#')

    private fun completePendingTabRelay(pageUrl: String, candidateUrl: String) {
        if (pageUrl.isBlank() || candidateUrl.isBlank()) return
        val key = normalizeRelayPageUrl(pageUrl)
        val waiting = pendingTabTokenRelays[key] ?: return
        val (expiredUrl, deferred) = waiting
        if (candidateUrl != expiredUrl && !deferred.isCompleted) {
            deferred.complete(candidateUrl)
        }
    }

    override fun onCleared() {
        updateCheckJob?.cancel()
        updateDownloadJob?.cancel()
        MediaDownloadService.activeTabRelayProvider = null
        releaseActiveDownloadPlayback()
        playerController.release()
        engineAdapter.releaseAll()
        super.onCleared()
    }

    companion object {
        private val KEY_THEME = stringPreferencesKey("theme_mode")
        private val KEY_ACCENT = stringPreferencesKey("accent_palette")
        private val KEY_ONBOARDING_DONE = booleanPreferencesKey("onboarding_done")
        private val KEY_ADBLOCK = booleanPreferencesKey("adblock")
        private val KEY_SEARCH = stringPreferencesKey("search_engine")
        private val KEY_CONCURRENCY = intPreferencesKey("download_concurrency")
        private val KEY_SWIPE_GESTURES = booleanPreferencesKey("swipe_gestures")
        private val KEY_PULL_TO_REFRESH = booleanPreferencesKey("pull_to_refresh")
        private val KEY_AUTO_HIDE_TOOLBAR = booleanPreferencesKey("auto_hide_toolbar")
        private val KEY_SEARCH_SUGGESTIONS = booleanPreferencesKey("search_suggestions")
        private val KEY_READER_FONT_SIZE = floatPreferencesKey("reader_font_size")
        private val KEY_READER_LINE_HEIGHT = floatPreferencesKey("reader_line_height")
        private val KEY_READER_THEME = stringPreferencesKey("reader_theme")
        private val KEY_READER_PARA_SPACING = floatPreferencesKey("reader_para_spacing")
        private val KEY_READER_H_PADDING = floatPreferencesKey("reader_h_padding")
        private val KEY_READER_INDENT = booleanPreferencesKey("reader_first_line_indent")
        private val KEY_READER_BOLD = booleanPreferencesKey("reader_bold_text")
        private val KEY_READER_FONT_STYLE = stringPreferencesKey("reader_font_style")
        private val KEY_READER_PAGE_MODE = stringPreferencesKey("reader_page_mode")
        private val KEY_READER_VOL_PAGING = booleanPreferencesKey("reader_volume_key_paging")
        private val KEY_READER_KEEP_SCREEN_ON = booleanPreferencesKey("reader_keep_screen_on")
        private val KEY_READER_FOLLOW_SYS_BRIGHTNESS = booleanPreferencesKey("reader_follow_sys_brightness")
        private val KEY_READER_CUSTOM_BRIGHTNESS = floatPreferencesKey("reader_custom_brightness")
        private val KEY_READER_AUTO_SCROLL_SPEED = floatPreferencesKey("reader_auto_scroll_speed")
        private val KEY_READER_AUTO_NEXT_CHAPTER = booleanPreferencesKey("reader_auto_next_chapter")
        private val KEY_READER_PRELOAD_NEXT = booleanPreferencesKey("reader_preload_next")
        private const val PRELOAD_CACHE_MAX_ENTRIES = 4
        private const val PRELOAD_CACHE_TTL_MS = 15L * 60L * 1000L
        private val KEY_LONG_PRESS_SPEED = floatPreferencesKey("long_press_speed")
        private val KEY_ENABLE_MEDIA_PANEL = booleanPreferencesKey("enable_media_panel")
        private val KEY_MEDIA_PANEL_POS = stringPreferencesKey("media_panel_pos")
        private val KEY_ADDRESS_BAR_POSITION = stringPreferencesKey("address_bar_position")
        private val KEY_BG_PLAYBACK = booleanPreferencesKey("background_playback")
        private val KEY_REMOTE_DL_TYPE = stringPreferencesKey("remote_dl_type")
        private val KEY_REMOTE_DL_URL = stringPreferencesKey("remote_dl_url")
        private val KEY_REMOTE_DL_SECRET = stringPreferencesKey("remote_dl_secret")
        private val KEY_SUB_FONT_SIZE = floatPreferencesKey("subtitle_font_size_sp")
        private val KEY_SUB_BG_ALPHA = floatPreferencesKey("subtitle_bg_alpha")
        private val KEY_SUB_BOTTOM_FRACTION = floatPreferencesKey("subtitle_bottom_fraction")
        private val KEY_WEB_DARK_MODE = booleanPreferencesKey("web_dark_mode")
        private val KEY_WEB_TEXT_ZOOM = intPreferencesKey("web_text_zoom")
        private val KEY_DESKTOP_HOSTS = stringSetPreferencesKey("desktop_mode_hosts")
        private val KEY_AUTO_CHECK_UPDATES = booleanPreferencesKey("auto_check_updates")
        private val KEY_LAST_UPDATE_CHECK_MS = longPreferencesKey("last_update_check_ms")
        private val KEY_SKIPPED_UPDATE_VERSION = stringPreferencesKey("skipped_update_version")
    }
}
