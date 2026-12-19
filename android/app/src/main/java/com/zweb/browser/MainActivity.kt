package com.zweb.browser

import android.Manifest
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Rational
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.zweb.browser.model.AppRoute
import com.zweb.browser.model.DetectedMedia
import com.zweb.browser.ui.AppUpdateBottomSheet
import com.zweb.browser.ui.BookmarksHistoryScreen
import com.zweb.browser.ui.BookshelfScreen
import com.zweb.browser.ui.BrowserScreen
import com.zweb.browser.ui.BrowserViewModel
import com.zweb.browser.ui.CinemaPlayerScreen
import com.zweb.browser.ui.DownloaderBottomSheet
import com.zweb.browser.ui.DownloadsScreen
import com.zweb.browser.ui.OnboardingScreen
import com.zweb.browser.ui.PrivacyShieldScreen
import com.zweb.browser.ui.SettingsScreen
import com.zweb.browser.ui.TabsOverlayScreen
import com.zweb.browser.ui.UserScriptsScreen
import com.zweb.browser.ui.theme.AppAppearanceConfig
import com.zweb.browser.ui.theme.AppThemeMode
import com.zweb.browser.ui.theme.KinoAppTheme
import com.zweb.browser.ui.theme.KinoMotion
import com.zweb.browser.ui.theme.KinoTheme
import com.zweb.browser.update.AppUpdateManager
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val viewModel: BrowserViewModel by viewModels()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var unlockOrientationRunnable: Runnable? = null
    private var restoreWindowBgRunnable: Runnable? = null
    private var systemBarsRunnable: Runnable? = null
    private var hasForcedOrientation: Boolean = false
    private var everEnteredImmersive: Boolean = false

    private data class WindowFullscreenSpec(
        val immersiveBars: Boolean,
        val systemLandscape: Boolean,
        val systemPortrait: Boolean,
        val normalBgColor: Int,
    )

    @Volatile
    private var immersiveFullscreenActive: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        handleIncomingIntent(intent)

        lifecycleScope.launch(Dispatchers.Main.immediate) {
            combine(
                listOf(
                    viewModel.isInPipMode,
                    viewModel.isWebFullscreen,
                    viewModel.isSeamlessFullscreen,
                    viewModel.route,
                    viewModel.playerLandscape,
                    viewModel.playerController.isPortraitVideo,
                    viewModel.webVideoPortrait,
                    viewModel.appearance,
                ),
            ) { values ->
                val inPip = values[0] as Boolean
                val webFs = values[1] as Boolean
                val seamlessFs = values[2] as Boolean
                val curRoute = values[3] as AppRoute
                val playerLand = values[4] as Boolean
                val playerPort = values[5] as Boolean
                val webPort = values[6] as Boolean
                val appCfg = values[7] as AppAppearanceConfig
                val immersiveBars = !inPip && (webFs || seamlessFs || (curRoute == AppRoute.PLAYER && playerLand))
                val systemLandscape = !inPip && (
                    ((webFs || seamlessFs) && !webPort) ||
                        (curRoute == AppRoute.PLAYER && playerLand && !playerPort)
                    )
                val systemPortrait = !inPip && (
                    ((webFs || seamlessFs) && webPort) ||
                        (curRoute == AppRoute.PLAYER && playerLand && playerPort)
                    )
                val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
                val isDark = when (appCfg.themeMode) {
                    AppThemeMode.SYSTEM -> systemDark
                    AppThemeMode.LIGHT -> false
                    AppThemeMode.DARK -> true
                }
                val normalBgColor = if (isDark) 0xFF0E1116.toInt() else 0xFFF8F9FB.toInt()
                WindowFullscreenSpec(
                    immersiveBars = immersiveBars,
                    systemLandscape = systemLandscape,
                    systemPortrait = systemPortrait,
                    normalBgColor = normalBgColor,
                )
            }.distinctUntilChanged().collect { spec ->
                applyImmersiveFullscreen(spec)
            }
        }

        setContent {
            val prefsLoaded by viewModel.prefsLoaded.collectAsState()
            val appearance by viewModel.appearance.collectAsState()
            val onboardingCompleted by viewModel.onboardingCompleted.collectAsState()
            val route by viewModel.route.collectAsState()
            val tabs by viewModel.tabs.collectAsState()
            val activeIndex by viewModel.activeTabIndex.collectAsState()
            val downloaderMedia by viewModel.downloaderMedia.collectAsState()
            val playlistGroups by viewModel.playlistGroups.collectAsState()
            val fileChooserPrompt by viewModel.fileChooserPrompt.collectAsState()
            val closedTabUndo by viewModel.closedTabUndo.collectAsState()
            val isWebFullscreen by viewModel.isWebFullscreen.collectAsState()
            val isSeamlessFullscreen by viewModel.isSeamlessFullscreen.collectAsState()
            val playerLandscape by viewModel.playerLandscape.collectAsState()
            val isInPipMode by viewModel.isInPipMode.collectAsState()
            val playerVideoPortrait by viewModel.playerController.isPortraitVideo.collectAsState()
            val webVideoPortrait by viewModel.webVideoPortrait.collectAsState()
            val currentSourceUrl by viewModel.currentSourceUrl.collectAsState()
            val updateState by viewModel.updateState.collectAsState()

            // Dual-orientation cinema player: only force sensor-landscape when in landscape fullscreen & not in PiP
            val isImmersiveLandscape = !isInPipMode && (isWebFullscreen || isSeamlessFullscreen || (route == AppRoute.PLAYER && playerLandscape))
            // Portrait videos (short-video sites etc.) stay portrait when going fullscreen.
            val fullscreenPortrait = when {
                !isImmersiveLandscape -> false
                route == AppRoute.PLAYER && playerLandscape -> playerVideoPortrait
                else -> webVideoPortrait
            }
            val activeTab = tabs.getOrElse(activeIndex) { tabs.first() }

            var showTabsOverlay by remember { mutableStateOf(false) }
            var latestDownloaderMedia by remember { mutableStateOf<DetectedMedia?>(null) }
            var showDownloaderSheet by remember { mutableStateOf(false) }
            var askedNotificationPerm by remember { mutableStateOf(false) }
            var pendingInstallApk by remember { mutableStateOf<File?>(null) }
            val unknownSourcesLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.StartActivityForResult(),
            ) {
                val apk = pendingInstallApk
                pendingInstallApk = null
                if (apk != null && apk.exists()) {
                    if (AppUpdateManager.canRequestPackageInstalls(this@MainActivity)) {
                        runCatching {
                            AppUpdateManager.launchApkInstall(this@MainActivity, apk)
                        }.onFailure { err ->
                            Toast.makeText(
                                this@MainActivity,
                                "无法启动安装器：${err.message ?: "未知错误"}",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    } else {
                        Toast.makeText(
                            this@MainActivity,
                            "未获得安装未知应用权限，请在授权后重试",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
            }
            val triggerApkInstall: (File) -> Unit = { apkFile ->
                if (!AppUpdateManager.canRequestPackageInstalls(this@MainActivity)) {
                    pendingInstallApk = apkFile
                    Toast.makeText(
                        this@MainActivity,
                        "请开启“允许来自此来源的应用”权限以安装更新",
                        Toast.LENGTH_LONG,
                    ).show()
                    runCatching {
                        unknownSourcesLauncher.launch(AppUpdateManager.buildUnknownSourcesSettingsIntent(this@MainActivity))
                    }.onFailure {
                        pendingInstallApk = null
                        Toast.makeText(this@MainActivity, "无法打开安装权限设置页", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    runCatching {
                        AppUpdateManager.launchApkInstall(this@MainActivity, apkFile)
                    }.onFailure { err ->
                        Toast.makeText(
                            this@MainActivity,
                            "无法启动安装器：${err.message ?: "未知错误"}",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
            }
            val notifPermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission(),
            ) { /* User choice honored; downloads proceed either way */ }

            val singleFileChooserLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenDocument(),
            ) { uri ->
                viewModel.deliverFileChooserResult(uri?.let { arrayOf(it) })
            }
            val multiFileChooserLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenMultipleDocuments(),
            ) { uris ->
                viewModel.deliverFileChooserResult(if (uris.isEmpty()) null else uris.toTypedArray())
            }
            LaunchedEffect(fileChooserPrompt) {
                val prompt = fileChooserPrompt ?: return@LaunchedEffect
                val mimes = prompt.acceptTypes
                    .map { t ->
                        when {
                            t.contains('/') -> t
                            t.equals(".jpg", true) || t.equals(".jpeg", true) -> "image/jpeg"
                            t.equals(".png", true) -> "image/png"
                            t.equals(".webp", true) -> "image/webp"
                            t.equals(".pdf", true) -> "application/pdf"
                            t.equals(".mp4", true) -> "video/mp4"
                            else -> "*/*"
                        }
                    }
                    .distinct()
                    .ifEmpty { listOf("*/*") }
                    .toTypedArray()
                runCatching {
                    if (prompt.allowMultiple) {
                        multiFileChooserLauncher.launch(mimes)
                    } else {
                        singleFileChooserLauncher.launch(mimes)
                    }
                }.onFailure {
                    viewModel.deliverFileChooserResult(null)
                }
            }

            LaunchedEffect(downloaderMedia) {
                if (downloaderMedia != null) {
                    latestDownloaderMedia = downloaderMedia
                    showDownloaderSheet = true
                    if (!askedNotificationPerm && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        askedNotificationPerm = true
                        val granted = ContextCompat.checkSelfPermission(
                            this@MainActivity,
                            Manifest.permission.POST_NOTIFICATIONS,
                        ) == PackageManager.PERMISSION_GRANTED
                        if (!granted) {
                            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }
                } else {
                    showDownloaderSheet = false
                }
            }

            KinoAppTheme(
                appearance = appearance,
                forceDarkSystemBars = route == AppRoute.PLAYER || isImmersiveLandscape,
            ) {
                val webDarkMode by viewModel.webDarkMode.collectAsState()
                val isDarkTheme = KinoTheme.colors.isDark
                LaunchedEffect(isDarkTheme, webDarkMode) {
                    viewModel.syncResolvedDarkTheme(isDarkTheme)
                }
                if (!prefsLoaded) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(KinoTheme.colors.background),
                    )
                } else if (!onboardingCompleted) {
                    OnboardingScreen(
                        onComplete = { enableShield -> viewModel.completeOnboarding(enableShield) },
                        onImportBookmarksHtml = { html -> viewModel.importBookmarksHtml(html) },
                    )
                } else {
                    val canHandleBack = showTabsOverlay ||
                        route != AppRoute.BROWSER ||
                        isSeamlessFullscreen ||
                        isWebFullscreen ||
                        activeTab.canGoBack ||
                        activeTab.url != "about:blank"

                    BackHandler(
                        enabled = canHandleBack && !showDownloaderSheet && !updateState.showSheet,
                    ) {
                        when {
                            showTabsOverlay -> showTabsOverlay = false
                            route == AppRoute.PLAYER -> viewModel.handlePlayerBack()
                            route == AppRoute.PRIVACY -> viewModel.navigateBackFromPrivacy()
                            route != AppRoute.BROWSER -> viewModel.navigateRoute(AppRoute.BROWSER)
                            isSeamlessFullscreen -> viewModel.exitSeamlessFullscreen()
                            isWebFullscreen -> viewModel.exitWebFullScreen()
                            activeTab.canGoBack -> viewModel.goBack()
                            activeTab.url != "about:blank" -> viewModel.goHome()
                        }
                    }

                    Box(modifier = Modifier.fillMaxSize()) {
                        if (route == AppRoute.PLAYER) {
                            CinemaPlayerScreen(
                                controller = viewModel.playerController,
                                isLandscape = playerLandscape,
                                isInPipMode = isInPipMode,
                                detectedSources = activeTab.detectedMedia,
                                onToggleLandscape = { viewModel.togglePlayerLandscapeFromUi() },
                                onPlayDetectedSource = { media -> viewModel.playDetectedMedia(media) },
                                onOpenDownloader = { viewModel.openDownloaderSheet() },
                                onPlayLocal = { path, title -> viewModel.playLocalFile(path, title) },
                                onBack = { viewModel.handlePlayerBack() },
                                onBackgroundAudio = { viewModel.exitCinemaPlayer(keepBackgroundAudio = true) },
                                onRequestPip = { enterPipIfSupported() },
                                currentSourceUrl = currentSourceUrl,
                                isAdSource = { viewModel.isLikelyAdSource(it) },
                                onNextSource = if (activeTab.detectedMedia.size > 1) {
                                    { viewModel.playNextDetectedSource() }
                                } else null,
                                onAttachLocalSubtitle = { uri, label ->
                                    viewModel.attachLocalSubtitleToPlayer(uri, label)
                                },
                            )
                        } else {
                            Crossfade(
                                targetState = route,
                                animationSpec = tween(KinoMotion.Standard, easing = KinoMotion.Easing),
                                label = "routeCrossfade",
                            ) { currentRoute ->
                                when (currentRoute) {
                                    AppRoute.BROWSER -> BrowserScreen(
                                        viewModel = viewModel,
                                        onRequestPip = { enterPipIfSupported() },
                                        onOpenTabsSheet = { showTabsOverlay = true },
                                    )

                                    AppRoute.DOWNLOADS -> DownloadsScreen(
                                        tabCount = tabs.size,
                                        playlistGroups = playlistGroups,
                                        onPlayLocal = { path, title -> viewModel.playLocalFile(path, title) },
                                        onPlayActiveDownload = { task -> viewModel.playActiveDownloadTask(task) },
                                        onPlayLocalUri = { videoUri, title, subPair ->
                                            viewModel.playLocalOrExternalVideoUri(
                                                uri = videoUri,
                                                title = title,
                                                subtitleUris = listOfNotNull(subPair),
                                            )
                                        },
                                        onAddManualDownloads = { rawUrls, ref, grp ->
                                            viewModel.enqueueManualDownloads(rawUrls, ref, grp)
                                        },
                                        onInstallApk = triggerApkInstall,
                                        onOpenLocalTxt = { file -> viewModel.openLocalTxtFile(file) },
                                        onNavigateRoute = { viewModel.navigateRoute(it) },
                                        onOpenTabs = {
                                            viewModel.captureActiveTabThumbnail()
                                            showTabsOverlay = true
                                        },
                                    )

                                    AppRoute.BOOKMARKS, AppRoute.HISTORY -> BookmarksHistoryScreen(
                                        viewModel = viewModel,
                                        initialTab = if (currentRoute == AppRoute.HISTORY) 1 else 0,
                                        onBack = { viewModel.navigateRoute(AppRoute.BROWSER) },
                                    )

                                    AppRoute.PRIVACY -> PrivacyShieldScreen(
                                        viewModel = viewModel,
                                        onBack = { viewModel.navigateBackFromPrivacy() },
                                    )

                                    AppRoute.SETTINGS -> SettingsScreen(
                                        viewModel = viewModel,
                                        tabCount = tabs.size,
                                        onNavigateRoute = { viewModel.navigateRoute(it) },
                                        onOpenTabs = {
                                            viewModel.captureActiveTabThumbnail()
                                            showTabsOverlay = true
                                        },
                                    )

                                    AppRoute.USERSCRIPTS -> UserScriptsScreen(
                                        viewModel = viewModel,
                                        onBack = { viewModel.navigateRoute(AppRoute.BROWSER) },
                                    )

                                    AppRoute.BOOKSHELF -> BookshelfScreen(
                                        viewModel = viewModel,
                                        onBack = { viewModel.navigateRoute(AppRoute.BROWSER) },
                                    )

                                    AppRoute.PLAYER -> Unit
                                }
                            }
                        }

                        AnimatedVisibility(
                            visible = showTabsOverlay,
                            enter = fadeIn(tween(KinoMotion.Standard, easing = KinoMotion.Easing)) +
                                scaleIn(initialScale = 0.96f, animationSpec = tween(KinoMotion.Standard, easing = KinoMotion.Easing)),
                            exit = fadeOut(tween(KinoMotion.Fast, easing = KinoMotion.Easing)),
                        ) {
                            val bookmarks by viewModel.bookmarks.collectAsState()
                            val recentlyClosed by viewModel.recentlyClosedTabs.collectAsState()
                            TabsOverlayScreen(
                                tabs = tabs,
                                activeIndex = activeIndex,
                                bookmarks = bookmarks,
                                closedTabUndo = closedTabUndo,
                                recentlyClosedTabs = recentlyClosed,
                                onUndoCloseTab = { viewModel.undoCloseTab() },
                                onRestoreRecentlyClosed = { viewModel.restoreRecentlyClosedTab(it) },
                                onClearRecentlyClosed = { viewModel.clearRecentlyClosedTabs() },
                                onDismiss = { showTabsOverlay = false },
                                onSelectTab = { viewModel.switchTab(it) },
                                onCloseTab = { viewModel.closeTab(it) },
                                onCloseAll = { incognito -> viewModel.closeAllTabs(incognito) },
                                onNewTab = { incognito -> viewModel.addTab(incognito) },
                                onNavigateQuery = { q ->
                                    viewModel.navigateRoute(AppRoute.BROWSER)
                                    viewModel.navigateTo(q)
                                },
                            )
                        }

                        if (showDownloaderSheet) {
                            val remoteConfig by viewModel.remoteDownloaderConfig.collectAsState()
                            val remotePushBusy by viewModel.remotePushBusy.collectAsState()
                            val probingResources by viewModel.probingResources.collectAsState()
                            latestDownloaderMedia?.let { media ->
                                val useImmersiveDownloader = !isInPipMode &&
                                    !isWebFullscreen &&
                                    (isSeamlessFullscreen || (route == AppRoute.PLAYER && playerLandscape))
                                DownloaderBottomSheet(
                                    primaryMedia = media,
                                    allSources = activeTab.detectedMedia,
                                    allSubtitles = activeTab.detectedSubtitles,
                                    playlistGroups = playlistGroups,
                                    remoteConfig = remoteConfig,
                                    remotePushBusy = remotePushBusy,
                                    probingResources = probingResources,
                                    immersiveFullscreen = useImmersiveDownloader,
                                    onDismiss = {
                                        showDownloaderSheet = false
                                        viewModel.closeDownloaderSheet()
                                    },
                                    onRefreshProbe = { viewModel.refreshDetectedResources(userTriggered = true) },
                                    onAddPlaylistGroup = { viewModel.addPlaylistGroup(it) },
                                    onPreviewVideo = { previewMedia ->
                                        showDownloaderSheet = false
                                        viewModel.closeDownloaderSheet()
                                        viewModel.playDetectedMedia(previewMedia, startLandscape = true)
                                    },
                                    onStartBatchDownload = { videos, subtitles, editedTitle, group, keepRawTs ->
                                        showDownloaderSheet = false
                                        viewModel.startBatchDownload(videos, subtitles, editedTitle, group, keepRawTs)
                                    },
                                    onStartMseRecord = { editedTitle, group, fastMode ->
                                        showDownloaderSheet = false
                                        viewModel.startMseRecording(editedTitle, group, fastMode)
                                    },
                                    onSendBatchToRemote = { videos, subtitles, editedTitle, overrideCfg ->
                                        viewModel.pushBatchToRemote(
                                            videos = videos,
                                            subtitles = subtitles,
                                            editedTitle = editedTitle,
                                            overrideConfig = overrideCfg,
                                        ) { res ->
                                            if (res.ok) showDownloaderSheet = false
                                        }
                                    },
                                )
                            }
                        }

                        if (updateState.showSheet) {
                            AppUpdateBottomSheet(
                                state = updateState,
                                onDismiss = { viewModel.dismissUpdateSheet() },
                                onStartDownload = { viewModel.startUpdateDownload() },
                                onCancelDownload = { viewModel.cancelUpdateDownload() },
                                onInstallApk = triggerApkInstall,
                                onSkipVersion = { viewModel.skipUpdateVersion(it) },
                                onRetryCheck = { viewModel.checkForAppUpdate(manual = true) },
                                onOpenReleasePage = { viewModel.openReleasePageInBrowser(it) },
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && immersiveFullscreenActive) {
            applySystemBarsVisibility(hidden = true)
        }
    }

    private fun applyImmersiveFullscreen(spec: WindowFullscreenSpec) {
        immersiveFullscreenActive = spec.immersiveBars
        unlockOrientationRunnable?.let { mainHandler.removeCallbacks(it) }
        unlockOrientationRunnable = null
        restoreWindowBgRunnable?.let { mainHandler.removeCallbacks(it) }
        restoreWindowBgRunnable = null
        systemBarsRunnable?.let { mainHandler.removeCallbacks(it) }
        systemBarsRunnable = null

        if (spec.immersiveBars) {
            everEnteredImmersive = true
            window.setBackgroundDrawable(ColorDrawable(android.graphics.Color.BLACK))
            window.decorView.setBackgroundColor(android.graphics.Color.BLACK)
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            when {
                spec.systemLandscape -> {
                    hasForcedOrientation = true
                    requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    val hideBars = Runnable {
                        if (immersiveFullscreenActive) {
                            applySystemBarsVisibility(hidden = true)
                        }
                    }
                    systemBarsRunnable = hideBars
                    mainHandler.postDelayed(hideBars, 160L)
                }
                spec.systemPortrait -> {
                    hasForcedOrientation = true
                    requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                    applySystemBarsVisibility(hidden = true)
                }
                else -> {
                    // Seamless web GPU fullscreen: keep Activity in portrait (zero rotation freeze).
                    applySystemBarsVisibility(hidden = true)
                }
            }
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (!everEnteredImmersive) {
                window.setBackgroundDrawable(ColorDrawable(spec.normalBgColor))
                window.decorView.setBackgroundColor(spec.normalBgColor)
                applySystemBarsVisibility(hidden = false)
                return
            }
            if (hasForcedOrientation) {
                hasForcedOrientation = false
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                val runnable = Runnable {
                    if (!immersiveFullscreenActive) {
                        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    }
                }
                unlockOrientationRunnable = runnable
                mainHandler.postDelayed(runnable, 450L)
                val showBars = Runnable {
                    if (!immersiveFullscreenActive) {
                        applySystemBarsVisibility(hidden = false)
                    }
                }
                systemBarsRunnable = showBars
                mainHandler.postDelayed(showBars, 180L)
                val bgRunnable = Runnable {
                    if (!immersiveFullscreenActive) {
                        window.setBackgroundDrawable(ColorDrawable(spec.normalBgColor))
                        window.decorView.setBackgroundColor(spec.normalBgColor)
                    }
                }
                restoreWindowBgRunnable = bgRunnable
                mainHandler.postDelayed(bgRunnable, 220L)
            } else {
                applySystemBarsVisibility(hidden = false)
                val bgRunnable = Runnable {
                    if (!immersiveFullscreenActive) {
                        window.setBackgroundDrawable(ColorDrawable(spec.normalBgColor))
                        window.decorView.setBackgroundColor(spec.normalBgColor)
                    }
                }
                restoreWindowBgRunnable = bgRunnable
                mainHandler.postDelayed(bgRunnable, 260L)
            }
        }
    }

    private fun applySystemBarsVisibility(hidden: Boolean) {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (hidden) {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(incoming: Intent?) {
        if (incoming == null) return
        when (incoming.action) {
            Intent.ACTION_SEND -> {
                val sharedText = incoming.getStringExtra(Intent.EXTRA_TEXT)
                viewModel.extractFirstHttpUrl(sharedText)?.let { url ->
                    viewModel.handleExternalIntentUrl(url)
                }
            }
            Intent.ACTION_VIEW -> {
                val uri = incoming.data ?: return
                val mime = incoming.type.orEmpty().trim().lowercase()
                val scheme = uri.scheme.orEmpty().lowercase()
                val lowerPath = uri.path.orEmpty().substringBefore('?').lowercase()
                val isTextFileIntent = (scheme == "content" || scheme == "file") && (
                    mime == "text/plain" ||
                        mime == "text/markdown" ||
                        lowerPath.endsWith(".txt") ||
                        lowerPath.endsWith(".md")
                    )
                val hasVideoExt = listOf(
                    ".mp4", ".mkv", ".webm", ".mov", ".m4v",
                    ".ts", ".avi", ".flv", ".m3u8", ".mpd",
                ).any { lowerPath.endsWith(it) }
                val isVideoIntent = !isTextFileIntent && (
                    mime.startsWith("video/") ||
                        mime == "application/vnd.apple.mpegurl" ||
                        mime == "application/x-mpegurl" ||
                        mime == "application/dash+xml" ||
                        scheme == "content" ||
                        scheme == "file" ||
                        hasVideoExt
                    )
                if (isTextFileIntent) {
                    if (scheme == "content") {
                        runCatching {
                            contentResolver.takePersistableUriPermission(
                                uri,
                                Intent.FLAG_GRANT_READ_URI_PERMISSION,
                            )
                        }
                    }
                    viewModel.openLocalTxtUri(uri)
                } else if (isVideoIntent) {
                    if (scheme == "content") {
                        runCatching {
                            contentResolver.takePersistableUriPermission(
                                uri,
                                Intent.FLAG_GRANT_READ_URI_PERMISSION,
                            )
                        }
                    }
                    viewModel.playLocalOrExternalVideoUri(
                        uri = uri,
                        mimeType = mime.ifBlank { null },
                    )
                } else {
                    viewModel.handleExternalIntentUrl(uri.toString())
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        viewModel.checkForAppUpdateIfDue()
    }

    override fun onStop() {
        super.onStop()
        val inPip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode
        if (!isChangingConfigurations && !inPip) {
            viewModel.flushRepositoryNow()
            viewModel.onAppBackgrounded()
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (viewModel.readerModeState.value.visible && viewModel.readerConfig.value.volumeKeyPaging) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_VOLUME_DOWN -> {
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        viewModel.emitReaderPageTurn(+1)
                    }
                    return true
                }
                KeyEvent.KEYCODE_VOLUME_UP -> {
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        viewModel.emitReaderPageTurn(-1)
                    }
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) {
            viewModel.setPipMode(true)
        } else if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            viewModel.onPipDismissed()
        } else {
            viewModel.setPipMode(false)
        }
    }

    private fun enterPipIfSupported() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(Rational(16, 9))
                .build()
            val entered = runCatching { enterPictureInPictureMode(params) }.getOrDefault(false)
            if (entered) {
                viewModel.setPipMode(true)
            } else {
                viewModel.setPipMode(false)
                viewModel.showUiToast("无法开启画中画，请检查系统画中画权限")
            }
        } else {
            viewModel.showUiToast("当前系统版本不支持画中画")
        }
    }
}
