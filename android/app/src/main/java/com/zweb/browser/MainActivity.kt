package com.zweb.browser

import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Rational
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.zweb.browser.model.AppRoute
import com.zweb.browser.model.DetectedMedia
import com.zweb.browser.ui.BookmarksScreen
import com.zweb.browser.ui.BrowserScreen
import com.zweb.browser.ui.BrowserViewModel
import com.zweb.browser.ui.CinemaPlayerScreen
import com.zweb.browser.ui.DownloaderBottomSheet
import com.zweb.browser.ui.DownloadsScreen
import com.zweb.browser.ui.ExtensionsScreen
import com.zweb.browser.ui.HistoryScreen
import com.zweb.browser.ui.PrivacyCenterScreen
import com.zweb.browser.ui.SettingsScreen
import com.zweb.browser.ui.TabsSheet
import com.zweb.browser.ui.theme.ZBrowserMiuixTheme
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.extra.SuperDialog

class MainActivity : ComponentActivity() {
    private val viewModel: BrowserViewModel by viewModels()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var unlockOrientationRunnable: Runnable? = null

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
        if (intent?.action == Intent.ACTION_VIEW) {
            viewModel.handleExternalIntentUrl(intent.dataString)
        }

        setContent {
            val appearance by viewModel.appearance.collectAsState()
            val route by viewModel.route.collectAsState()
            val tabs by viewModel.tabs.collectAsState()
            val activeIndex by viewModel.activeTabIndex.collectAsState()
            val downloaderMedia by viewModel.downloaderMedia.collectAsState()
            val playlistGroups by viewModel.playlistGroups.collectAsState()
            val popupVisible by viewModel.extensionPopupVisible.collectAsState()
            val popupTitle by viewModel.extensionPopupTitle.collectAsState()
            val isWebFullscreen by viewModel.isWebFullscreen.collectAsState()
            val isSeamlessFullscreen by viewModel.isSeamlessFullscreen.collectAsState()
            val isImmersiveFullscreen = isWebFullscreen || isSeamlessFullscreen || route == AppRoute.PLAYER
            val activeTab = tabs.getOrElse(activeIndex) { tabs.first() }

            val showTabsSheet = remember { mutableStateOf(false) }
            val showDownloaderSheet = remember { mutableStateOf(false) }
            var latestDownloaderMedia by remember { mutableStateOf<DetectedMedia?>(null) }
            val showExtensionPopup = remember { mutableStateOf(false) }

            LaunchedEffect(downloaderMedia) {
                if (downloaderMedia != null) {
                    latestDownloaderMedia = downloaderMedia
                    showDownloaderSheet.value = true
                } else {
                    showDownloaderSheet.value = false
                }
            }

            LaunchedEffect(popupVisible) {
                showExtensionPopup.value = popupVisible
            }

            LaunchedEffect(isImmersiveFullscreen) {
                applyImmersiveFullscreen(isImmersiveFullscreen)
            }

            ZBrowserMiuixTheme(appearance = appearance) {
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    contentWindowInsets = WindowInsets(0),
                ) { _ ->
                    val canHandleBack = route != AppRoute.BROWSER ||
                        isSeamlessFullscreen ||
                        isWebFullscreen ||
                        activeTab.canGoBack ||
                        activeTab.url != "about:blank"

                    BackHandler(
                        enabled = canHandleBack &&
                            !showTabsSheet.value &&
                            !showDownloaderSheet.value &&
                            !showExtensionPopup.value,
                    ) {
                        when {
                            route == AppRoute.PLAYER -> viewModel.exitCinemaPlayer(keepBackgroundAudio = false)
                            route != AppRoute.BROWSER -> viewModel.navigateRoute(AppRoute.BROWSER)
                            isSeamlessFullscreen -> viewModel.exitSeamlessFullscreen()
                            isWebFullscreen -> viewModel.exitWebFullScreen()
                            activeTab.canGoBack -> viewModel.goBack()
                            activeTab.url != "about:blank" -> viewModel.goHome()
                        }
                    }

                    Box(modifier = Modifier.fillMaxSize()) {
                        when (route) {
                            AppRoute.BROWSER -> BrowserScreen(
                                viewModel = viewModel,
                                onRequestPip = { enterPipIfSupported() },
                                onOpenTabsSheet = { showTabsSheet.value = true },
                            )

                            AppRoute.PLAYER -> CinemaPlayerScreen(
                                controller = viewModel.playerController,
                                onBack = { viewModel.exitCinemaPlayer(keepBackgroundAudio = false) },
                                onBackgroundAudio = { viewModel.exitCinemaPlayer(keepBackgroundAudio = true) },
                                onRequestPip = { enterPipIfSupported() },
                            )

                            AppRoute.DOWNLOADS -> DownloadsScreen(
                                playlistGroups = playlistGroups,
                                onBack = { viewModel.navigateRoute(AppRoute.BROWSER) },
                                onPlayLocal = { path, title -> viewModel.playLocalFile(path, title) },
                                onAddManualDownloads = { rawUrls, ref, grp ->
                                    viewModel.enqueueManualDownloads(rawUrls, ref, grp)
                                },
                            )

                            AppRoute.BOOKMARKS -> BookmarksScreen(
                                viewModel = viewModel,
                                onBack = { viewModel.navigateRoute(AppRoute.BROWSER) },
                            )

                            AppRoute.HISTORY -> HistoryScreen(
                                viewModel = viewModel,
                                onBack = { viewModel.navigateRoute(AppRoute.BROWSER) },
                            )

                            AppRoute.PRIVACY -> PrivacyCenterScreen(
                                viewModel = viewModel,
                                onBack = { viewModel.navigateRoute(AppRoute.BROWSER) },
                            )

                            AppRoute.EXTENSIONS -> ExtensionsScreen(
                                viewModel = viewModel,
                                onBack = { viewModel.navigateRoute(AppRoute.BROWSER) },
                            )

                            AppRoute.SETTINGS -> SettingsScreen(
                                viewModel = viewModel,
                                onBack = { viewModel.navigateRoute(AppRoute.BROWSER) },
                            )
                        }

                        latestDownloaderMedia?.let { media ->
                            DownloaderBottomSheet(
                                show = showDownloaderSheet,
                                media = media,
                                playlistGroups = playlistGroups,
                                onDismiss = {
                                    showDownloaderSheet.value = false
                                    viewModel.closeDownloaderSheet()
                                },
                                onStartDownload = { quality, editedTitle, group, keepRawTs ->
                                    showDownloaderSheet.value = false
                                    viewModel.startDownload(media, quality, editedTitle, group, keepRawTs)
                                },
                            )
                        }

                        TabsSheet(
                            show = showTabsSheet,
                            tabs = tabs,
                            activeIndex = activeIndex,
                            onDismiss = { showTabsSheet.value = false },
                            onSelectTab = { viewModel.switchTab(it) },
                            onCloseTab = { viewModel.closeTab(it) },
                            onNewTab = { incognito -> viewModel.addTab(incognito) },
                        )

                        SuperDialog(
                            show = showExtensionPopup,
                            title = popupTitle.ifBlank { "扩展弹窗" },
                            onDismissRequest = {
                                showExtensionPopup.value = false
                                viewModel.dismissExtensionPopup()
                            },
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                if (popupVisible) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(380.dp),
                                    ) {
                                        AndroidView(
                                            modifier = Modifier.fillMaxSize(),
                                            factory = { ctx ->
                                                viewModel.createExtensionPopupView(ctx)
                                                    ?: android.view.View(ctx)
                                            },
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(12.dp))
                                }
                                TextButton(
                                    text = "关闭",
                                    onClick = {
                                        showExtensionPopup.value = false
                                        viewModel.dismissExtensionPopup()
                                    },
                                    colors = ButtonDefaults.textButtonColorsPrimary(),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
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

    private fun applyImmersiveFullscreen(fullscreen: Boolean) {
        immersiveFullscreenActive = fullscreen
        unlockOrientationRunnable?.let { mainHandler.removeCallbacks(it) }
        unlockOrientationRunnable = null

        if (fullscreen) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            val autoRotateOn = runCatching {
                Settings.System.getInt(contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
            }.getOrDefault(false)
            if (autoRotateOn) {
                val runnable = Runnable {
                    if (!immersiveFullscreenActive) {
                        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    }
                }
                unlockOrientationRunnable = runnable
                mainHandler.postDelayed(runnable, 450L)
            }
        }
        applySystemBarsVisibility(hidden = fullscreen)
    }

    private fun applySystemBarsVisibility(hidden: Boolean) {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (hidden) {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
            controller.hide(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Intent.ACTION_VIEW) {
            viewModel.handleExternalIntentUrl(intent.dataString)
        }
    }

    private fun enterPipIfSupported() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(Rational(16, 9))
                .build()
            enterPictureInPictureMode(params)
        }
    }
}
