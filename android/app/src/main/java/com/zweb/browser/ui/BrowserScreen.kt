package com.zweb.browser.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.TrafficStats
import android.net.Uri
import android.os.Process
import android.os.SystemClock
import android.provider.OpenableColumns
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.placeCursorAtEnd
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.NorthWest
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.zweb.browser.browser.AdBlockFilter
import com.zweb.browser.browser.BookshelfHelper
import com.zweb.browser.data.BrowserRepository
import com.zweb.browser.model.AddressBarPosition
import com.zweb.browser.model.AppRoute
import com.zweb.browser.model.AppUpdateUiState
import com.zweb.browser.model.AspectRatioMode
import com.zweb.browser.model.BookmarkItem
import com.zweb.browser.model.BookshelfItem
import com.zweb.browser.model.BookSourceType
import com.zweb.browser.model.BrowserTab
import com.zweb.browser.model.ElementPickerState
import com.zweb.browser.model.HistoryEntry
import com.zweb.browser.model.MediaKind
import com.zweb.browser.model.MediaPanelPosition
import com.zweb.browser.model.OmniboxSuggestion
import com.zweb.browser.model.PageTranslateMode
import com.zweb.browser.model.PageTranslateState
import com.zweb.browser.model.PendingRedirectPrompt
import com.zweb.browser.model.QualityOption
import com.zweb.browser.model.ReaderOfferBanner
import com.zweb.browser.model.TranslateTargetLang
import com.zweb.browser.player.CinemaPlayerController
import com.zweb.browser.service.MediaDownloadService
import com.zweb.browser.ui.components.KinoBrandIcon
import com.zweb.browser.ui.components.KinoCard
import com.zweb.browser.ui.components.KinoDivider
import com.zweb.browser.ui.components.KinoIconButton
import com.zweb.browser.ui.components.KinoIcons
import com.zweb.browser.ui.components.KinoLinearProgressBar
import com.zweb.browser.ui.components.KinoModalBottomSheet
import com.zweb.browser.ui.components.KinoPrimaryPillButton
import com.zweb.browser.ui.components.KinoSettingRow
import com.zweb.browser.ui.components.KinoSiteFavicon
import com.zweb.browser.ui.components.KinoSwitch
import com.zweb.browser.ui.components.KinoTabCountIcon
import com.zweb.browser.ui.components.KinoTextField
import com.zweb.browser.ui.theme.KinoMotion
import com.zweb.browser.ui.theme.KinoTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import uniffi.zbrowser_core.DownloadTaskState

private fun Modifier.collapseWithoutDisposal(collapsed: Boolean): Modifier =
    this.layout { measurable, constraints ->
        if (collapsed) {
            layout(0, 0) {}
        } else {
            val placeable = measurable.measure(constraints)
            layout(placeable.width, placeable.height) {
                placeable.placeRelative(0, 0)
            }
        }
    }

@Stable
private class PullRefreshState {
    var progress by mutableFloatStateOf(0f)
    var active by mutableStateOf(false)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BrowserScreen(
    viewModel: BrowserViewModel,
    onRequestPip: () -> Unit,
    onOpenTabsSheet: () -> Unit,
) {
    val context = LocalContext.current
    val colors = KinoTheme.colors

    val tabs by viewModel.tabs.collectAsState()
    val activeIdx by viewModel.activeTabIndex.collectAsState()
    val activeTab = tabs.getOrElse(activeIdx) { tabs.first() }
    val desktopMode by viewModel.desktopMode.collectAsState()
    val searchEngine by viewModel.searchEngine.collectAsState()
    val customSearchEngines by viewModel.customSearchEngines.collectAsState()
    val uiToast by viewModel.uiToast.collectAsState()
    val isWebFullscreen by viewModel.isWebFullscreen.collectAsState()
    val isSeamlessFullscreen by viewModel.isSeamlessFullscreen.collectAsState()
    val isInPipMode by viewModel.isInPipMode.collectAsState()
    val enableMediaPanel by viewModel.enableMediaPanel.collectAsState()
    val mediaPanelPosition by viewModel.mediaPanelPosition.collectAsState()
    val addressBarPosition by viewModel.addressBarPosition.collectAsState()
    val swipeGestures by viewModel.swipeGesturesEnabled.collectAsState()
    val longPressSpeed by viewModel.longPressSpeed.collectAsState()
    val lastBlockedPopupUrl by viewModel.lastBlockedPopupUrl.collectAsState()
    val pendingRedirect by viewModel.pendingRedirect.collectAsState()
    val hasActiveDownloads by MediaDownloadService.hasActiveDownloads.collectAsState()
    val findState by viewModel.findInPageState.collectAsState()
    val translateState by viewModel.pageTranslateState.collectAsState()
    val webTextZoom by viewModel.webTextZoom.collectAsState()
    val committedTabIds by viewModel.committedTabIds.collectAsState()
    val autoHideToolbar by viewModel.autoHideToolbar.collectAsState()
    val readerState by viewModel.readerModeState.collectAsState()
    val readerConfig by viewModel.readerConfig.collectAsState()
    val readerSiteRules by viewModel.readerSiteRules.collectAsState()
    val readerReplaceRules by viewModel.readerReplaceRules.collectAsState()
    val bookshelf by viewModel.bookshelf.collectAsState()
    val readerOffer by viewModel.readerOffer.collectAsState()
    val elementPickerState by viewModel.elementPickerState.collectAsState()

    var omniboxOpen by remember { mutableStateOf(false) }
    var quickMenuOpen by remember { mutableStateOf(false) }
    var addShortcutOpen by remember { mutableStateOf(false) }
    var findInPageOpen by remember { mutableStateOf(false) }
    var qrScannerOpen by remember { mutableStateOf(false) }
    var screenshotChoiceOpen by remember { mutableStateOf(false) }
    var toolbarCollapsed by remember { mutableStateOf(false) }
    var lastToolbarToggleMs by remember { mutableLongStateOf(0L) }
    var scrollDownAccum by remember { mutableIntStateOf(0) }
    var scrollUpAccum by remember { mutableIntStateOf(0) }
    val findFieldState = rememberTextFieldState(initialText = "")
    val findScrollState = rememberScrollState()

    LaunchedEffect(findFieldState, findInPageOpen) {
        if (!findInPageOpen) return@LaunchedEffect
        snapshotFlow { findFieldState.text.toString() }.collect { q ->
            if (q.isBlank()) viewModel.clearFindInPage() else viewModel.findInPage(q)
        }
    }

    val isHomePage = activeTab.url == "about:blank" || activeTab.url.isBlank()
    val hasDetectedMedia = activeTab.detectedMedia.isNotEmpty() || activeTab.activeVideoState.hasVideo
    val immersive = isWebFullscreen || isSeamlessFullscreen
    val hideBrowserChrome = isSeamlessFullscreen
    val isTopAddressBar = addressBarPosition == AddressBarPosition.TOP

    LaunchedEffect(activeTab.id, isHomePage, autoHideToolbar, findInPageOpen, elementPickerState.active, readerState.visible) {
        if (!autoHideToolbar || isHomePage || findInPageOpen || elementPickerState.active || readerState.visible) {
            toolbarCollapsed = false
            lastToolbarToggleMs = 0L
            scrollDownAccum = 0
            scrollUpAccum = 0
        }
    }

    LaunchedEffect(uiToast) {
        uiToast?.let { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            viewModel.clearUiToast()
        }
    }

    LaunchedEffect(translateState.errorMessage) {
        translateState.errorMessage?.let { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    BackHandler(enabled = omniboxOpen || findInPageOpen || quickMenuOpen || elementPickerState.active) {
        when {
            quickMenuOpen -> quickMenuOpen = false
            omniboxOpen -> omniboxOpen = false
            elementPickerState.active -> viewModel.cancelElementPicker()
            findInPageOpen -> {
                findInPageOpen = false
                findFieldState.clearText()
                viewModel.clearFindInPage()
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(if (immersive) Color.Black else colors.background),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Find-in-page compact top bar
            AnimatedVisibility(visible = findInPageOpen && !isHomePage && !hideBrowserChrome) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.surfaceCard)
                        .statusBarsPadding()
                        .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(KinoIcons.FindInPage, contentDescription = null, tint = colors.primary, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    BasicTextField(
                        state = findFieldState,
                        lineLimits = TextFieldLineLimits.SingleLine,
                        scrollState = findScrollState,
                        textStyle = TextStyle(color = colors.textPrimary, fontSize = 14.sp),
                        cursorBrush = SolidColor(colors.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        onKeyboardAction = { viewModel.findNextInPage(true) },
                        modifier = Modifier.weight(1f),
                        decorator = { inner ->
                            Box(contentAlignment = Alignment.CenterStart) {
                                if (findFieldState.text.isEmpty()) Text("在当前网页中查找…", color = colors.textMuted, fontSize = 14.sp)
                                inner()
                            }
                        },
                    )
                    if (findFieldState.text.isNotBlank()) {
                        val matchText = if (findState.numberOfMatches > 0) {
                            "${findState.activeMatchOrdinal + 1}/${findState.numberOfMatches}"
                        } else if (findState.isDoneCounting) {
                            "0/0"
                        } else {
                            "…"
                        }
                        Text(
                            text = matchText,
                            color = if (findState.isDoneCounting && findState.numberOfMatches == 0) colors.error else colors.textMuted,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                    KinoIconButton(
                        icon = Icons.Rounded.KeyboardArrowUp,
                        contentDescription = "上一个",
                        enabled = findState.numberOfMatches > 0,
                        tint = colors.textPrimary,
                        visualSize = 32.dp,
                        iconSize = 20.dp,
                        onClick = { viewModel.findNextInPage(false) },
                    )
                    KinoIconButton(
                        icon = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "下一个",
                        enabled = findState.numberOfMatches > 0,
                        tint = colors.textPrimary,
                        visualSize = 32.dp,
                        iconSize = 20.dp,
                        onClick = { viewModel.findNextInPage(true) },
                    )
                    KinoIconButton(
                        icon = KinoIcons.Close,
                        contentDescription = "关闭查找",
                        tint = colors.textSecondary,
                        visualSize = 32.dp,
                        iconSize = 18.dp,
                        onClick = {
                            findInPageOpen = false
                            findFieldState.clearText()
                            viewModel.clearFindInPage()
                        },
                    )
                }
            }

            // Top Address Bar (when user chooses TOP address bar position)
            if (isTopAddressBar) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .collapseWithoutDisposal(hideBrowserChrome || findInPageOpen || (toolbarCollapsed && autoHideToolbar && !isHomePage)),
                ) {
                    TopAddressBar(
                        activeTab = activeTab,
                        isHomePage = isHomePage,
                        searchEngine = searchEngine,
                        tabCount = tabs.size,
                        onOpenOmnibox = { omniboxOpen = true },
                        onOpenSiteInfo = { viewModel.openSiteInfo() },
                        onReloadOrStop = { viewModel.reloadOrStopCurrentTab() },
                        onSwitchAdjacentTab = { delta -> viewModel.switchAdjacentTab(delta) },
                    )
                }
            }

            // Compact Page Translate Bar
            AnimatedVisibility(visible = translateState.barVisible && !isHomePage && !hideBrowserChrome && !findInPageOpen) {
                PageTranslateBar(
                    state = translateState,
                    applyStatusBarPadding = !isTopAddressBar,
                    onSelectLang = { viewModel.setPageTranslateTargetLang(it) },
                    onSelectMode = { viewModel.setPageTranslateMode(it) },
                    onRetry = { viewModel.retryPageTranslate() },
                    onClose = { viewModel.closePageTranslate() },
                )
            }

            // Persistent status-bar spacer (keeps WebView layout and chrome tree alive without disposal)
            val topBarHiddenByScroll = isTopAddressBar && toolbarCollapsed && autoHideToolbar && !isHomePage
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .collapseWithoutDisposal(
                        hideBrowserChrome || findInPageOpen || (isTopAddressBar && !topBarHiddenByScroll) ||
                            (translateState.barVisible && !isHomePage),
                    )
                    .windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility),
            )

            // Main Stage: Stable Box (zero BoxWithConstraints subcomposition jank on rotation)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                if (isHomePage) {
                    StartPageHost(
                        viewModel = viewModel,
                        isTabLoading = activeTab.isLoading,
                        onAddShortcut = { addShortcutOpen = true },
                    )
                } else {
                    val pullState = remember(activeTab.id) { PullRefreshState() }
                    val densityPx = LocalDensity.current.density
                    var webViewMountReady by remember(activeTab.id, activeTab.surfaceGeneration) {
                        mutableStateOf(viewModel.hasLiveWebView(activeTab.id))
                    }
                    LaunchedEffect(activeTab.id, activeTab.surfaceGeneration) {
                        if (!webViewMountReady) {
                            withFrameNanos { }
                            webViewMountReady = true
                        }
                    }
                    LaunchedEffect(activeTab.id, webViewMountReady) {
                        if (webViewMountReady && activeTab.id !in committedTabIds) {
                            delay(4_500L)
                            viewModel.markTabVisualCommitted(activeTab.id)
                        }
                    }

                    // Live Browser Engine View + Seamless Fullscreen Overlay
                    Box(modifier = Modifier.fillMaxSize()) {
                        if (webViewMountReady) {
                            key(activeTab.id, activeTab.surfaceGeneration) {
                                AndroidView(
                                    modifier = Modifier.fillMaxSize(),
                                    factory = { ctx ->
                                        viewModel.createBrowserSurfaceView(
                                            context = ctx,
                                            tab = activeTab,
                                            onScrollDelta = { dy ->
                                                if (autoHideToolbar && !isHomePage && !findInPageOpen && !elementPickerState.active && !readerState.visible) {
                                                    val hideThreshPx = (48f * densityPx).toInt()
                                                    val showThreshPx = (24f * densityPx).toInt()
                                                    val now = SystemClock.uptimeMillis()
                                                    if (dy > 0) {
                                                        scrollUpAccum = 0
                                                        scrollDownAccum = (scrollDownAccum + dy).coerceAtMost(hideThreshPx * 2)
                                                        if (!toolbarCollapsed && scrollDownAccum >= hideThreshPx && (now - lastToolbarToggleMs) >= 250L) {
                                                            toolbarCollapsed = true
                                                            lastToolbarToggleMs = now
                                                            scrollDownAccum = 0
                                                        }
                                                    } else if (dy < 0) {
                                                        scrollDownAccum = 0
                                                        scrollUpAccum = (scrollUpAccum - dy).coerceAtMost(showThreshPx * 2)
                                                        if (toolbarCollapsed && scrollUpAccum >= showThreshPx && (now - lastToolbarToggleMs) >= 250L) {
                                                            toolbarCollapsed = false
                                                            lastToolbarToggleMs = now
                                                            scrollUpAccum = 0
                                                        }
                                                    }
                                                }
                                            },
                                            onPullProgress = { progress, active ->
                                                if (active && toolbarCollapsed) {
                                                    toolbarCollapsed = false
                                                    scrollDownAccum = 0
                                                }
                                                pullState.progress = progress
                                                pullState.active = active
                                            },
                                            onPullRefreshTriggered = {
                                                viewModel.reloadCurrentTab()
                                            },
                                        ).apply {
                                            layoutParams = ViewGroup.LayoutParams(
                                                ViewGroup.LayoutParams.MATCH_PARENT,
                                                ViewGroup.LayoutParams.MATCH_PARENT,
                                            )
                                        }
                                    },
                                )
                            }
                        }

                        val showFirstPaintCover = (!webViewMountReady || activeTab.id !in committedTabIds) &&
                            activeTab.pageError == null &&
                            activeTab.url.startsWith("http", ignoreCase = true)
                        androidx.compose.animation.AnimatedVisibility(
                            visible = showFirstPaintCover,
                            enter = fadeIn(tween(80)),
                            exit = fadeOut(tween(180)),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            val hostLabel = remember(activeTab.url) {
                                AdBlockFilter.extractHost(activeTab.url).ifBlank { activeTab.title.ifBlank { "正在加载" } }
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(colors.background),
                                contentAlignment = Alignment.Center,
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.padding(horizontal = 32.dp),
                                ) {
                                    KinoBrandIcon(size = 48.dp, cornerRadius = 14.dp)
                                    Text(
                                        text = hostLabel,
                                        color = colors.textSecondary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    KinoLinearProgressBar(
                                        progress = null,
                                        color = colors.primary,
                                        trackColor = colors.primary.copy(alpha = 0.22f),
                                        modifier = Modifier
                                            .width(168.dp)
                                            .height(5.dp),
                                    )
                                }
                            }
                        }

                        activeTab.pageError?.let { pageErr ->
                            BrowserPageErrorOverlay(
                                error = pageErr,
                                onRetry = { viewModel.reloadCurrentTab() },
                                onGoHome = { viewModel.goHome() },
                            )
                        }

                        if (isSeamlessFullscreen) {
                            val preferredVideoTitle = remember(activeTab.title, activeTab.detectedMedia) {
                                activeTab.detectedMedia
                                    .lastOrNull { it.title.isNotBlank() && it.title != "网页视频" && it.title != "新标签页" }
                                    ?.title
                                    ?: activeTab.title
                            }
                            SeamlessFullscreenHost(
                                viewModel = viewModel,
                                fallbackTitle = preferredVideoTitle,
                                swipeGestureEnabled = swipeGestures,
                                longPressSpeed = longPressSpeed,
                                overrideCutoutStart = null,
                                onRequestPip = onRequestPip,
                            )
                        }
                    }

                    // Pull-to-Refresh Top Indicator Capsule (isolated leaf recomposition scope)
                    PullRefreshIndicatorOverlay(
                        state = pullState,
                        hidden = immersive,
                        modifier = Modifier.align(Alignment.TopCenter),
                    )

                    // Isolated recomposition scope for live video sniffer floating bar (kept alive across fullscreen)
                    if (enableMediaPanel) {
                        FloatingVideoSnifferOverlay(
                            viewModel = viewModel,
                            activeTab = activeTab,
                            mediaPanelPosition = mediaPanelPosition,
                            hidden = immersive,
                            onDownload = { viewModel.openDownloaderSheet() },
                            onPip = {
                                if (viewModel.enterSeamlessFullscreen(immediate = true)) {
                                    onRequestPip()
                                }
                            },
                            onCinemaFullscreen = { viewModel.enterSeamlessFullscreen() },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    // MSE Live Caching / Recording Status Pill (isolated scope)
                    if (!immersive) {
                        MseRecordingBannerOverlay(
                            viewModel = viewModel,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }

                    // Blocked Popup Toast Pill
                    lastBlockedPopupUrl?.let { blocked ->
                        Surface(
                            shape = CircleShape,
                            color = colors.surfaceCard,
                            shadowElevation = 6.dp,
                            border = BorderStroke(1.dp, colors.borderHairline),
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(KinoIcons.Shield, contentDescription = null, tint = colors.shield, modifier = Modifier.size(16.dp))
                                val blockedLabel = if (
                                    blocked.startsWith("http://", ignoreCase = true) ||
                                    blocked.startsWith("https://", ignoreCase = true)
                                ) {
                                    "已拦截弹窗：${AdBlockFilter.extractHost(blocked).ifBlank { blocked }}"
                                } else {
                                    val scheme = blocked.substringBefore(':').lowercase().ifBlank { "app" }
                                    "已拦截拉起外部应用：$scheme://"
                                }
                                Text(
                                    text = blockedLabel,
                                    color = colors.textPrimary,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                Text(
                                    text = "放行",
                                    color = colors.primaryDeep,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.clickable { viewModel.allowBlockedPopup() },
                                )
                                Icon(
                                    imageVector = KinoIcons.Close,
                                    contentDescription = "关闭",
                                    tint = colors.textMuted,
                                    modifier = Modifier
                                        .size(15.dp)
                                        .clickable { viewModel.dismissBlockedPopup() },
                                )
                            }
                        }
                    }

                    // External Redirect Confirmation Card
                    pendingRedirect?.let { prompt ->
                        RedirectPromptBanner(
                            prompt = prompt,
                            onDismiss = { viewModel.dismissPendingRedirect() },
                            onAllowOnce = { viewModel.allowPendingRedirectOnce() },
                            onAlwaysAllow = { viewModel.alwaysAllowSiteRedirects() },
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(12.dp),
                        )
                    }
                }
            }

            // Bottom Bar: Kept mounted across fullscreen to eliminate 30ms exit relayout spikes
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .collapseWithoutDisposal(hideBrowserChrome || (toolbarCollapsed && autoHideToolbar && !isHomePage)),
            ) {
                if (isTopAddressBar) {
                    TopModeBottomNavBar(
                        activeTab = activeTab,
                        tabCount = tabs.size,
                        isHomePage = isHomePage,
                        hasActiveDownloads = hasActiveDownloads,
                        hasDetectedMedia = hasDetectedMedia,
                        onBack = {
                            if (!viewModel.goBack() && !isHomePage) {
                                viewModel.goHome()
                            }
                        },
                        onForward = { viewModel.goForward() },
                        onGoHome = { viewModel.goHome() },
                        onOpenTabs = {
                            viewModel.captureActiveTabThumbnail()
                            onOpenTabsSheet()
                        },
                        onOpenMenu = { quickMenuOpen = true },
                        onSwitchAdjacentTab = { delta -> viewModel.switchAdjacentTab(delta) },
                    )
                } else {
                    OneHandedBottomDock(
                        activeTab = activeTab,
                        tabCount = tabs.size,
                        isHomePage = isHomePage,
                        hasActiveDownloads = hasActiveDownloads,
                        hasDetectedMedia = hasDetectedMedia,
                        onOpenOmnibox = { omniboxOpen = true },
                        onReloadOrStop = { viewModel.reloadOrStopCurrentTab() },
                        onBack = {
                            if (!viewModel.goBack() && !isHomePage) {
                                viewModel.goHome()
                            }
                        },
                        onGoHome = { viewModel.goHome() },
                        onOpenTabs = {
                            viewModel.captureActiveTabThumbnail()
                            onOpenTabsSheet()
                        },
                        onOpenMenu = { quickMenuOpen = true },
                        onSwitchAdjacentTab = { delta -> viewModel.switchAdjacentTab(delta) },
                    )
                }
            }
        }

        if (elementPickerState.active && !isHomePage) {
            ElementPickerBar(
                state = elementPickerState,
                onExpandParent = { viewModel.expandElementPickerParent() },
                onConfirmBlock = { viewModel.confirmBlockPickedElement() },
                onCancel = { viewModel.cancelElementPicker() },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 14.dp),
            )
        } else if (!isHomePage &&
            !readerState.visible &&
            !omniboxOpen &&
            !findInPageOpen &&
            !hideBrowserChrome
        ) {
            val activeReaderOffer = readerOffer
            if (activeReaderOffer != null) {
                ReaderOfferBar(
                    offer = activeReaderOffer,
                    onEnterReader = { viewModel.openReaderMode() },
                    onMuteHost = { viewModel.dismissReaderOffer(muteHost = true) },
                    onDismiss = { viewModel.dismissReaderOffer(muteHost = false) },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(
                            start = 14.dp,
                            end = 14.dp,
                            bottom = if (toolbarCollapsed && autoHideToolbar) 16.dp else 72.dp,
                        ),
                )
            }
        }

        // Full-Screen Focused Omnibox Overlay (mirrored for TOP / BOTTOM address bar)
        AnimatedVisibility(
            visible = omniboxOpen,
            enter = fadeIn(tween(KinoMotion.Standard, easing = KinoMotion.Easing)),
            exit = fadeOut(tween(KinoMotion.Fast, easing = KinoMotion.Easing)),
        ) {
            FocusedOmniboxHost(
                viewModel = viewModel,
                activeTab = activeTab,
                addressBarPosition = addressBarPosition,
                searchEngine = searchEngine,
                customSearchEngines = customSearchEngines,
                onOpenQrScanner = {
                    omniboxOpen = false
                    qrScannerOpen = true
                },
                onDismiss = { omniboxOpen = false },
                onSubmit = { query ->
                    omniboxOpen = false
                    viewModel.navigateTo(query)
                },
            )
        }

        val currentReaderOnBookshelf = remember(readerState.sourceUrl, readerState.tocUrl, readerState.isLocalTxt, bookshelf) {
            if (readerState.isLocalTxt || !readerState.visible) false
            else BookshelfHelper.findMatchingWebBook(bookshelf, readerState.tocUrl, readerState.sourceUrl) != null
        }
        ReaderModeOverlay(
            state = readerState,
            config = readerConfig,
            siteRules = readerSiteRules,
            replaceRules = readerReplaceRules,
            isOnBookshelf = currentReaderOnBookshelf,
            onToggleBookshelf = { viewModel.toggleCurrentWebReaderBookshelf() },
            onUpdateConfig = { viewModel.updateReaderConfig(it) },
            pageTurnEvents = viewModel.readerPageTurnEvents,
            onSelectChapter = { chIdx, blockIdx -> viewModel.selectReaderChapter(chIdx, blockIdx) },
            onOpenWebChapter = { url -> viewModel.navigateReaderWebUrl(url) },
            onRequestWebToc = { viewModel.loadWebReaderToc() },
            onOpenTocInBrowser = { viewModel.openWebTocInPage() },
            onSaveProgress = { firstIdx -> viewModel.saveCurrentTxtProgress(firstIdx) },
            onSearch = { q -> viewModel.searchInReader(q) },
            onUpsertSiteRule = { rule -> viewModel.upsertReaderSiteRule(rule) },
            onToggleSiteRule = { id, enabled -> viewModel.toggleReaderSiteRule(id, enabled) },
            onDeleteSiteRule = { id -> viewModel.deleteReaderSiteRule(id) },
            onUpsertReplaceRule = { rule -> viewModel.upsertReaderReplaceRule(rule) },
            onToggleReplaceRule = { id, enabled -> viewModel.toggleReaderReplaceRule(id, enabled) },
            onDeleteReplaceRule = { id -> viewModel.deleteReaderReplaceRule(id) },
            onResetBuiltInReplaceRules = { viewModel.resetBuiltInReplaceRules() },
            onDismiss = { viewModel.closeReaderMode() },
        )

        if (qrScannerOpen) {
            QrScannerOverlay(
                onResult = { scanned ->
                    qrScannerOpen = false
                    viewModel.handleScannedQrResult(scanned)
                },
                onDismiss = { qrScannerOpen = false },
            )
        }

        UndoClosedTabBanner(
            viewModel = viewModel,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 72.dp),
        )

        WebPageDialogsCoordinator(viewModel = viewModel)
    }

        // Quick Menu Modal Bottom Sheet
        if (quickMenuOpen) {
            QuickMenuSheetHost(
                viewModel = viewModel,
                activeTab = activeTab,
                isHomePage = isHomePage,
                desktopMode = desktopMode,
                webTextZoom = webTextZoom,
                hasActiveDownloads = hasActiveDownloads,
                onOpenFindInPage = { findInPageOpen = true },
                onOpenQrScanner = { qrScannerOpen = true },
                onOpenScreenshotSheet = { screenshotChoiceOpen = true },
                onDismiss = { quickMenuOpen = false },
            )
        }

        if (screenshotChoiceOpen) {
            KinoModalBottomSheet(
                onDismiss = { screenshotChoiceOpen = false },
                title = "网页截图",
            ) { hide ->
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    KinoCard(modifier = Modifier.fillMaxWidth()) {
                        KinoSettingRow(
                            title = "截取当前屏幕",
                            subtitle = "保存当前可见区域为高清 PNG",
                            icon = KinoIcons.Screenshot,
                            iconTint = colors.primary,
                            iconBg = colors.primarySoft,
                            showChevron = true,
                            onClick = {
                                hide()
                                viewModel.captureCurrentPageScreenshot(fullPage = false)
                            },
                        )
                        KinoDivider()
                        KinoSettingRow(
                            title = "整页长截图",
                            subtitle = "自动滚动拼接完整网页图片",
                            icon = KinoIcons.Gallery,
                            iconTint = colors.mediaAccent,
                            iconBg = colors.mediaAccentSoft,
                            showChevron = true,
                            onClick = {
                                hide()
                                viewModel.captureCurrentPageScreenshot(fullPage = true)
                            },
                        )
                    }
                }
            }
        }

    // Add Custom Speed-Dial Shortcut Sheet
    if (addShortcutOpen) {
        var titleInput by remember { mutableStateOf("") }
        var urlInput by remember { mutableStateOf("") }
        KinoModalBottomSheet(
            onDismiss = { addShortcutOpen = false },
            title = "添加快捷方式",
        ) { hide ->
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                KinoTextField(
                    value = titleInput,
                    onValueChange = { titleInput = it },
                    placeholder = "网站名称（可选，如 Bilibili）",
                )
                KinoTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    placeholder = "网址（如 https://m.bilibili.com）",
                )
                KinoPrimaryPillButton(
                    text = "添加到主页",
                    enabled = urlInput.isNotBlank(),
                    onClick = {
                        viewModel.addCustomShortcut(titleInput, urlInput)
                        hide()
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun StartPageHost(
    viewModel: BrowserViewModel,
    isTabLoading: Boolean,
    onAddShortcut: () -> Unit,
) {
    val bookmarks by viewModel.bookmarks.collectAsState()
    val history by viewModel.history.collectAsState()
    val bookshelf by viewModel.bookshelf.collectAsState()
    val updateState by viewModel.updateState.collectAsState()
    val updateBadgeText = when (val st = updateState) {
        is AppUpdateUiState.Available,
        is AppUpdateUiState.ReadyToInstall,
        -> "New"
        is AppUpdateUiState.Downloading -> {
            if (st.totalBytes > 0L) {
                val pct = ((st.downloadedBytes * 100L) / st.totalBytes).coerceIn(0L, 100L)
                "$pct%"
            } else {
                "下载中"
            }
        }
        is AppUpdateUiState.Verifying -> "校验中"
        else -> null
    }
    val resumeHistory = remember(history) {
        history.firstOrNull { entry ->
            val t = entry.title.trim()
            entry.url.startsWith("http") &&
                !t.contains("网页无法打开") &&
                !t.contains("Webpage not available", ignoreCase = true) &&
                !entry.url.startsWith("chrome-error://")
        }
    }
    KinoStartPage(
        bookmarks = bookmarks,
        latestHistory = resumeHistory,
        latestBook = bookshelf.firstOrNull(),
        bookshelfCount = bookshelf.size,
        isTabLoading = isTabLoading,
        updateBadgeText = updateBadgeText,
        onOpenUpdate = { viewModel.openUpdateSheet() },
        onOpenUrl = { viewModel.navigateTo(it) },
        onResumeBook = { viewModel.openBookshelfItem(it) },
        onOpenBookshelf = { viewModel.navigateRoute(AppRoute.BOOKSHELF) },
        onAddShortcut = onAddShortcut,
    )
}

@Composable
private fun FocusedOmniboxHost(
    viewModel: BrowserViewModel,
    activeTab: BrowserTab,
    addressBarPosition: AddressBarPosition,
    searchEngine: String,
    customSearchEngines: List<Pair<String, String>>,
    onOpenQrScanner: () -> Unit,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit,
) {
    val bookmarks by viewModel.bookmarks.collectAsState()
    val searchSuggestionsEnabled by viewModel.searchSuggestionsEnabled.collectAsState()
    FocusedOmniboxOverlay(
        activeTab = activeTab,
        addressBarPosition = addressBarPosition,
        bookmarks = bookmarks,
        searchEngine = searchEngine,
        customSearchEngines = customSearchEngines,
        searchSuggestionsEnabled = searchSuggestionsEnabled,
        onSelectSearchEngine = { viewModel.setSearchEngine(it) },
        suggest = { viewModel.suggestOmnibox(it) },
        fetchRemoteSuggest = { q -> viewModel.fetchSearchSuggestions(q, activeTab.isIncognito) },
        onOpenQrScanner = onOpenQrScanner,
        onDismiss = onDismiss,
        onSubmit = onSubmit,
    )
}

@Composable
private fun QuickMenuSheetHost(
    viewModel: BrowserViewModel,
    activeTab: BrowserTab,
    isHomePage: Boolean,
    desktopMode: Boolean,
    webTextZoom: Int,
    hasActiveDownloads: Boolean,
    onOpenFindInPage: () -> Unit,
    onOpenQrScanner: () -> Unit,
    onOpenScreenshotSheet: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val colors = KinoTheme.colors
    val privacy by viewModel.privacyConfig.collectAsState()
    val bookmarks by viewModel.bookmarks.collectAsState()
    val translateState by viewModel.pageTranslateState.collectAsState()
    val currentHost = remember(activeTab.url, isHomePage) {
        if (isHomePage) "" else AdBlockFilter.extractHost(activeTab.url)
    }
    val siteShieldActive = currentHost.isNotBlank() &&
        currentHost !in privacy.adExemptHosts &&
        currentHost !in privacy.exemptHosts
    val isBookmarked = remember(activeTab.url, bookmarks) {
        BrowserRepository.isUrlBookmarked(activeTab.url, bookmarks)
    }
    var pendingTxtLaunch by remember { mutableStateOf(false) }
    var toolboxOpen by remember { mutableStateOf(false) }
    val localTxtLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        pendingTxtLaunch = false
        if (uri != null) {
            onDismiss()
            viewModel.openLocalTxtUri(uri)
        }
    }
    fun launchLocalTxt() {
        if (!pendingTxtLaunch) {
            pendingTxtLaunch = true
            runCatching {
                localTxtLauncher.launch(arrayOf("text/plain", "text/*"))
            }.onFailure {
                pendingTxtLaunch = false
                Toast.makeText(context, "未找到可用的文件选择器", Toast.LENGTH_SHORT).show()
            }
        }
    }

    KinoModalBottomSheet(
        onDismiss = onDismiss,
    ) { hide ->
        Spacer(modifier = Modifier.height(4.dp))
        if (!toolboxOpen) {
            if (currentHost.isNotBlank()) {
                val isHttps = activeTab.url.startsWith("https://", ignoreCase = true)
                KinoCard(
                    modifier = Modifier.fillMaxWidth(),
                    containerColor = colors.surfaceSubtle,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    hide()
                                    viewModel.openSiteInfo()
                                }
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = if (isHttps) KinoIcons.Lock else KinoIcons.LockOpen,
                                contentDescription = if (isHttps) "HTTPS 安全连接" else "非加密连接",
                                tint = if (isHttps) colors.shield else colors.warning,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = currentHost,
                                color = colors.textPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (siteShieldActive && activeTab.pageBlockedAdsCount > 0) {
                                Surface(
                                    shape = CircleShape,
                                    color = colors.shieldSoft,
                                ) {
                                    Text(
                                        text = "已拦 ${activeTab.pageBlockedAdsCount}",
                                        color = colors.shield,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                    )
                                }
                            }
                        }
                        KinoSwitch(
                            checked = siteShieldActive,
                            onCheckedChange = { enabled -> viewModel.setSiteShieldEnabled(currentHost, enabled) },
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            val primaryActions = listOf(
                QuickMenuItem(
                    label = if (isBookmarked) "已收藏" else "收藏本页",
                    icon = if (isBookmarked) KinoIcons.StarFilled else KinoIcons.Star,
                    iconTint = colors.warning,
                    iconBg = colors.warningSoft,
                    active = isBookmarked,
                    enabled = !isHomePage,
                ) {
                    if (isHomePage) {
                        Toast.makeText(context, "当前为空白起始页，无法收藏", Toast.LENGTH_SHORT).show()
                    } else {
                        val added = viewModel.toggleCurrentBookmark()
                        Toast.makeText(context, if (added) "已加入书签" else "已取消收藏", Toast.LENGTH_SHORT).show()
                    }
                    hide()
                },
                QuickMenuItem(
                    label = "书签与历史",
                    icon = KinoIcons.Bookmarks,
                    iconTint = colors.primary,
                    iconBg = colors.primarySoft,
                ) {
                    hide()
                    viewModel.navigateRoute(AppRoute.BOOKMARKS)
                },
                QuickMenuItem(
                    label = "媒体与下载",
                    icon = KinoIcons.Download,
                    iconTint = colors.mediaAccent,
                    iconBg = colors.mediaAccentSoft,
                    active = hasActiveDownloads,
                    showBadgeDot = hasActiveDownloads,
                ) {
                    hide()
                    viewModel.navigateRoute(AppRoute.DOWNLOADS)
                },
                QuickMenuItem(
                    label = "翻译本页",
                    icon = KinoIcons.Translate,
                    iconTint = colors.primary,
                    iconBg = colors.primarySoft,
                    active = translateState.barVisible && translateState.mode != PageTranslateMode.OFF,
                    enabled = !isHomePage,
                ) {
                    hide()
                    viewModel.openPageTranslate()
                },
                if (isHomePage) {
                    QuickMenuItem(
                        label = "我的书架",
                        icon = KinoIcons.ReaderMode,
                        iconTint = colors.primary,
                        iconBg = colors.primarySoft,
                    ) {
                        hide()
                        viewModel.navigateRoute(AppRoute.BOOKSHELF)
                    }
                } else {
                    QuickMenuItem(
                        label = "阅读模式",
                        icon = KinoIcons.ReaderMode,
                        iconTint = colors.primary,
                        iconBg = colors.primarySoft,
                    ) {
                        hide()
                        viewModel.openReaderMode()
                    }
                },
                QuickMenuItem(
                    label = "页内查找",
                    icon = KinoIcons.FindInPage,
                    iconTint = colors.primary,
                    iconBg = colors.primarySoft,
                    enabled = !isHomePage,
                ) {
                    hide()
                    if (!isHomePage) onOpenFindInPage()
                },
                QuickMenuItem(
                    label = "桌面版",
                    icon = KinoIcons.Desktop,
                    iconTint = colors.shield,
                    iconBg = colors.shieldSoft,
                    active = desktopMode,
                    enabled = !isHomePage,
                ) {
                    viewModel.toggleDesktopMode()
                    hide()
                },
                QuickMenuItem(
                    label = "无痕标签",
                    icon = KinoIcons.Incognito,
                    iconTint = colors.mediaAccent,
                    iconBg = colors.mediaAccentSoft,
                ) {
                    hide()
                    viewModel.addTab(isIncognito = true)
                },
            )
            QuickMenuGridCard(items = primaryActions)

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (activeTab.canGoForward) {
                    Surface(
                        onClick = {
                            hide()
                            viewModel.goForward()
                        },
                        shape = CircleShape,
                        color = colors.surfaceSubtle,
                        border = BorderStroke(0.7.dp, colors.borderHairline),
                        modifier = Modifier.size(44.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = KinoIcons.ArrowForward,
                                contentDescription = "前进",
                                tint = colors.textPrimary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
                if (!isHomePage) {
                    Surface(
                        onClick = {
                            hide()
                            viewModel.goHome()
                        },
                        shape = CircleShape,
                        color = colors.surfaceSubtle,
                        border = BorderStroke(0.7.dp, colors.borderHairline),
                        modifier = Modifier.size(44.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = KinoIcons.Home,
                                contentDescription = "返回主页",
                                tint = colors.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
                Surface(
                    onClick = { toolboxOpen = true },
                    shape = CircleShape,
                    color = colors.surfaceSubtle,
                    border = BorderStroke(0.7.dp, colors.borderHairline),
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = KinoIcons.Sliders,
                            contentDescription = null,
                            tint = colors.primary,
                            modifier = Modifier.size(17.dp),
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = "工具箱",
                            color = colors.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                        )
                        Spacer(modifier = Modifier.width(2.dp))
                        Icon(
                            imageVector = KinoIcons.ChevronRight,
                            contentDescription = null,
                            tint = colors.textMuted,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
                Surface(
                    onClick = {
                        hide()
                        viewModel.navigateRoute(AppRoute.SETTINGS)
                    },
                    shape = CircleShape,
                    color = colors.surfaceSubtle,
                    border = BorderStroke(0.7.dp, colors.borderHairline),
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = KinoIcons.Settings,
                            contentDescription = null,
                            tint = colors.textSecondary,
                            modifier = Modifier.size(17.dp),
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = "设置",
                            color = colors.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                Surface(
                    onClick = {
                        hide()
                        viewModel.prepareForExit()
                        (context as? Activity)?.finishAndRemoveTask()
                    },
                    shape = CircleShape,
                    color = colors.errorSoft,
                    modifier = Modifier.size(44.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = KinoIcons.Power,
                            contentDescription = "退出浏览器",
                            tint = colors.error,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Surface(
                    onClick = { toolboxOpen = false },
                    shape = CircleShape,
                    color = colors.surfaceSubtle,
                    border = BorderStroke(0.7.dp, colors.borderHairline),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = KinoIcons.ArrowBack,
                            contentDescription = "返回",
                            tint = colors.textPrimary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "返回",
                            color = colors.textPrimary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
                Text(
                    text = "工具箱",
                    color = colors.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(modifier = Modifier.height(10.dp))

            val toolActions = listOf(
                QuickMenuItem(
                    label = "手选屏蔽",
                    icon = KinoIcons.ElementPicker,
                    iconTint = colors.error,
                    iconBg = colors.errorSoft,
                    enabled = !isHomePage,
                ) {
                    hide()
                    viewModel.startElementPicker()
                },
                QuickMenuItem(
                    label = "网页截图",
                    icon = KinoIcons.Screenshot,
                    iconTint = colors.mediaAccent,
                    iconBg = colors.mediaAccentSoft,
                    enabled = !isHomePage,
                ) {
                    hide()
                    onOpenScreenshotSheet()
                },
                QuickMenuItem(
                    label = "我的书架",
                    icon = KinoIcons.ReaderMode,
                    iconTint = colors.primary,
                    iconBg = colors.primarySoft,
                ) {
                    hide()
                    viewModel.navigateRoute(AppRoute.BOOKSHELF)
                },
                QuickMenuItem(
                    label = "扫一扫",
                    icon = KinoIcons.QrCodeScanner,
                    iconTint = colors.shield,
                    iconBg = colors.shieldSoft,
                ) {
                    hide()
                    onOpenQrScanner()
                },
                QuickMenuItem(
                    label = "保存离线页",
                    icon = KinoIcons.SaveOffline,
                    iconTint = colors.primary,
                    iconBg = colors.primarySoft,
                    enabled = !isHomePage,
                ) {
                    hide()
                    viewModel.saveCurrentPageOffline()
                },
                QuickMenuItem(
                    label = "打印 / PDF",
                    icon = KinoIcons.Print,
                    iconTint = colors.warning,
                    iconBg = colors.warningSoft,
                    enabled = !isHomePage,
                ) {
                    hide()
                    viewModel.printCurrentPage(context)
                },
                QuickMenuItem(
                    label = "添至桌面",
                    icon = KinoIcons.AddToHomeScreen,
                    iconTint = colors.shield,
                    iconBg = colors.shieldSoft,
                    enabled = !isHomePage,
                ) {
                    hide()
                    viewModel.pinCurrentPageToHomeScreen(context)
                },
                QuickMenuItem(
                    label = "用户脚本",
                    icon = KinoIcons.Code,
                    iconTint = colors.mediaAccent,
                    iconBg = colors.mediaAccentSoft,
                ) {
                    hide()
                    viewModel.navigateRoute(AppRoute.USERSCRIPTS)
                },
            )
            QuickMenuGridCard(items = toolActions)

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    onClick = {
                        hide()
                        viewModel.navigateRoute(AppRoute.PRIVACY)
                    },
                    shape = CircleShape,
                    color = colors.surfaceSubtle,
                    border = BorderStroke(0.7.dp, colors.borderHairline),
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = if (privacy.adBlockEnabled) KinoIcons.ShieldCheck else KinoIcons.Shield,
                            contentDescription = null,
                            tint = if (privacy.adBlockEnabled) colors.shield else colors.textMuted,
                            modifier = Modifier.size(17.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "隐私护盾",
                            color = colors.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                if (currentHost.isNotBlank()) {
                    Surface(
                        shape = CircleShape,
                        color = colors.surfaceSubtle,
                        border = BorderStroke(0.7.dp, colors.borderHairline),
                        modifier = Modifier.height(42.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Surface(
                                onClick = { viewModel.setWebTextZoom((webTextZoom - 10).coerceAtLeast(85)) },
                                enabled = webTextZoom > 85,
                                shape = CircleShape,
                                color = colors.surfaceTrack,
                            ) {
                                Text(
                                    text = "A-",
                                    color = if (webTextZoom > 85) colors.textPrimary else colors.textMuted,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                            Text(
                                text = "$webTextZoom%",
                                color = if (webTextZoom == 100) colors.textSecondary else colors.primaryDeep,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable { viewModel.setWebTextZoom(100) }
                                    .padding(horizontal = 6.dp, vertical = 5.dp),
                            )
                            Surface(
                                onClick = { viewModel.setWebTextZoom((webTextZoom + 10).coerceAtMost(150)) },
                                enabled = webTextZoom < 150,
                                shape = CircleShape,
                                color = colors.surfaceTrack,
                            ) {
                                Text(
                                    text = "A+",
                                    color = if (webTextZoom < 150) colors.textPrimary else colors.textMuted,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickMenuGridCard(items: List<QuickMenuItem>) {
    val colors = KinoTheme.colors
    KinoCard(
        modifier = Modifier.fillMaxWidth(),
        containerColor = colors.surfaceSubtle,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items.chunked(4).forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    rowItems.forEach { item ->
                        val badgeShape = RoundedCornerShape(13.dp)
                        val resolvedBg = if (item.enabled) item.iconBg else colors.surfaceTrack
                        val resolvedTint = if (item.enabled) item.iconTint else colors.textMuted.copy(alpha = 0.6f)
                        val resolvedLabelColor = when {
                            !item.enabled -> colors.textMuted.copy(alpha = 0.7f)
                            item.active -> item.iconTint
                            else -> colors.textPrimary
                        }
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(enabled = item.enabled, onClick = item.onClick)
                                .padding(vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .clip(badgeShape)
                                    .background(resolvedBg)
                                    .then(
                                        if (item.enabled) {
                                            Modifier.border(
                                                width = if (item.active) 1.2.dp else 0.7.dp,
                                                color = item.iconTint.copy(alpha = if (item.active) 0.45f else 0.14f),
                                                shape = badgeShape,
                                            )
                                        } else {
                                            Modifier
                                        },
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = item.icon,
                                    contentDescription = item.label,
                                    tint = resolvedTint,
                                    modifier = Modifier.size(21.dp),
                                )
                                if (item.showBadgeDot && item.enabled) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(6.dp)
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(item.iconTint),
                                    )
                                }
                            }
                            Text(
                                text = item.label,
                                color = resolvedLabelColor,
                                fontSize = 11.5.sp,
                                fontWeight = if (item.active) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReaderOfferBar(
    offer: ReaderOfferBanner,
    onEnterReader: () -> Unit,
    onMuteHost: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = KinoTheme.colors
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = colors.surfaceCard,
        shadowElevation = 8.dp,
        border = BorderStroke(0.8.dp, colors.primary.copy(alpha = 0.28f)),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(colors.primarySoft),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = KinoIcons.ReaderMode,
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(19.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    text = if (offer.isNovel) "发现小说章节" else "可切换阅读模式",
                    color = colors.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = offer.title.ifBlank { offer.host },
                    color = colors.textMuted,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = "不再提示",
                color = colors.textMuted,
                fontSize = 11.5.sp,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(onClick = onMuteHost)
                    .padding(horizontal = 6.dp, vertical = 5.dp),
            )
            Surface(
                onClick = onEnterReader,
                shape = CircleShape,
                color = colors.primary,
            ) {
                Text(
                    text = "进入阅读",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
            KinoIconButton(
                icon = KinoIcons.Close,
                contentDescription = "关闭",
                tint = colors.textMuted,
                visualSize = 26.dp,
                iconSize = 15.dp,
                onClick = onDismiss,
            )
        }
    }
}

@Composable
private fun ElementPickerBar(
    state: ElementPickerState,
    onExpandParent: () -> Unit,
    onConfirmBlock: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = KinoTheme.colors
    val hasSelection = state.selectedSelector.isNotBlank()
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = colors.surfaceCard,
        shadowElevation = 8.dp,
        border = BorderStroke(0.8.dp, colors.borderHairline),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = KinoIcons.ElementPicker,
                        contentDescription = null,
                        tint = colors.error,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = if (hasSelection) {
                            "已选中 ${state.tagName.ifBlank { "元素" }}（匹配 ${state.matchCount} 处）"
                        } else {
                            "请点击网页上要屏蔽的广告或浮窗"
                        },
                        color = colors.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                KinoIconButton(
                    icon = KinoIcons.Close,
                    contentDescription = "退出",
                    tint = colors.textSecondary,
                    visualSize = 28.dp,
                    iconSize = 16.dp,
                    onClick = onCancel,
                )
            }
            if (hasSelection) {
                Text(
                    text = state.selectedSelector,
                    color = colors.textMuted,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Surface(
                        onClick = onExpandParent,
                        enabled = state.canExpandParent,
                        shape = CircleShape,
                        color = colors.surfaceSubtle,
                        border = BorderStroke(0.6.dp, colors.borderHairline),
                        modifier = Modifier.weight(1f),
                    ) {
                        Box(
                            modifier = Modifier.padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "扩大一层",
                                color = if (state.canExpandParent) colors.textPrimary else colors.textMuted,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                    Surface(
                        onClick = onConfirmBlock,
                        shape = CircleShape,
                        color = colors.error,
                        modifier = Modifier.weight(1f),
                    ) {
                        Box(
                            modifier = Modifier.padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "屏蔽该元素",
                                color = Color.White,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PullRefreshIndicatorOverlay(
    state: PullRefreshState,
    hidden: Boolean,
    modifier: Modifier = Modifier,
) {
    val pullActive = state.active
    val pullProgress = state.progress
    if (!pullActive || pullProgress <= 0.14f || hidden) return
    val colors = KinoTheme.colors
    val ready = pullProgress >= 1.0f
    val enterAlpha = ((pullProgress - 0.14f) / 0.22f).coerceIn(0f, 1f)
    val enterScale = 0.92f + 0.08f * enterAlpha
    Surface(
        shape = CircleShape,
        color = if (ready) colors.primary else colors.surfaceCard,
        shadowElevation = 4.dp,
        border = BorderStroke(
            width = 1.dp,
            color = if (ready) colors.primary else colors.borderHairline,
        ),
        modifier = modifier
            .padding(top = (10f + pullProgress.coerceIn(0f, 1.3f) * 38f).dp)
            .graphicsLayer {
                alpha = enterAlpha
                scaleX = enterScale
                scaleY = enterScale
            },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = KinoIcons.Refresh,
                contentDescription = null,
                tint = if (ready) Color.White else colors.primary,
                modifier = Modifier
                    .size(16.dp)
                    .graphicsLayer { rotationZ = pullProgress * 220f },
            )
            Text(
                text = if (ready) "松开立即刷新" else "继续下拉刷新",
                color = if (ready) Color.White else colors.textPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

private data class QuickMenuItem(
    val label: String,
    val icon: ImageVector,
    val iconTint: Color,
    val iconBg: Color,
    val active: Boolean = false,
    val showBadgeDot: Boolean = false,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

@Composable
private fun KinoStartPage(
    bookmarks: List<BookmarkItem>,
    latestHistory: HistoryEntry?,
    latestBook: BookshelfItem? = null,
    bookshelfCount: Int = 0,
    isTabLoading: Boolean,
    updateBadgeText: String? = null,
    onOpenUpdate: () -> Unit = {},
    onOpenUrl: (String) -> Unit,
    onResumeBook: (BookshelfItem) -> Unit = {},
    onOpenBookshelf: () -> Unit = {},
    onAddShortcut: () -> Unit,
) {
    val colors = KinoTheme.colors
    val speedDials = remember(bookmarks) {
        val pinned = bookmarks.filter { it.pinnedToHome }
        (if (pinned.isNotEmpty()) pinned else bookmarks).take(7)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        colors.primary.copy(alpha = if (colors.isDark) 0.08f else 0.05f),
                        Color.Transparent,
                        Color.Transparent,
                    ),
                ),
            ),
    ) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        // Minimal Brand Wordmark
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(top = 24.dp, bottom = 4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                KinoBrandIcon(size = 36.dp, cornerRadius = 11.dp)
                Text(
                    text = "Kino",
                    color = colors.textPrimary,
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.8).sp,
                )
                if (updateBadgeText != null) {
                    Surface(
                        onClick = onOpenUpdate,
                        shape = CircleShape,
                        color = colors.primarySoft,
                        border = BorderStroke(0.9.dp, colors.primary.copy(alpha = 0.35f)),
                        modifier = Modifier.padding(bottom = 10.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(5.dp)
                                    .clip(CircleShape)
                                    .background(colors.error),
                            )
                            Text(
                                text = updateBadgeText,
                                color = colors.primaryDeep,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .padding(top = 12.dp)
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(colors.primary),
                    )
                }
            }
        }

        // 2.5 Continue Reading / Bookshelf Card
        if (latestBook != null) {
            val isLocalBook = latestBook.sourceType == BookSourceType.LOCAL_TXT
            KinoCard(
                modifier = Modifier.fillMaxWidth(),
                onClick = { onResumeBook(latestBook) },
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(KinoIcons.ReaderMode, contentDescription = null, tint = colors.primary, modifier = Modifier.size(14.dp))
                            Text("继续阅读", color = colors.textMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }
                        Text(
                            text = "书架 ($bookshelfCount) ›",
                            color = colors.primaryDeep,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(onClick = onOpenBookshelf)
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 36.dp, height = 46.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (isLocalBook) Brush.verticalGradient(listOf(colors.primary, colors.primaryDeep))
                                    else Brush.verticalGradient(listOf(colors.shield, colors.primaryDeep)),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = latestBook.title.trim().firstOrNull()?.toString() ?: "书",
                                color = Color.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = latestBook.title,
                                color = colors.textPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = latestBook.currentChapterTitle.ifBlank {
                                    if (isLocalBook) "本地 TXT" else latestBook.siteName
                                },
                                color = colors.textMuted,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Surface(
                            onClick = { onResumeBook(latestBook) },
                            shape = CircleShape,
                            color = colors.primarySoft,
                        ) {
                            Text(
                                text = "续读",
                                color = colors.primaryDeep,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            )
                        }
                    }
                }
            }
        }

        // 3. Resume Last Browsing Card (with subtle bottom progress bar)
        if (latestHistory != null) {
            val host = remember(latestHistory.url) {
                runCatching { Uri.parse(latestHistory.url).host.orEmpty().removePrefix("www.") }
                    .getOrDefault(latestHistory.url)
            }
            KinoCard(
                modifier = Modifier.fillMaxWidth(),
                onClick = { onOpenUrl(latestHistory.url) },
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(KinoIcons.History, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(14.dp))
                            Text("继续上次浏览", color = colors.textMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }
                        Text("最近访问", color = colors.textMuted, fontSize = 11.sp)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        KinoSiteFavicon(
                            url = latestHistory.url,
                            title = latestHistory.title,
                            containerSize = 40.dp,
                            iconSize = 24.dp,
                            cornerRadius = 12.dp,
                        )
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = latestHistory.title,
                                color = colors.textPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = host,
                                color = colors.textMuted,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Surface(
                            onClick = { onOpenUrl(latestHistory.url) },
                            shape = CircleShape,
                            color = colors.primary,
                        ) {
                            Text(
                                text = "恢复",
                                color = colors.onPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            )
                        }
                    }
                }
            }
        }

        // 4. 4-Column Frameless Speed-Dial Grid
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.Start,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("常用站点", color = colors.textSecondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }

            if (speedDials.isEmpty()) {
                KinoCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = 20.dp,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
                    onClick = onAddShortcut,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(colors.primarySoft),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = KinoIcons.Plus,
                                contentDescription = "添加站点",
                                tint = colors.primary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = "添加常用站点",
                                color = colors.textPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "把常逛的网站固定到起始页，一键直达",
                                color = colors.textMuted,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Icon(
                            imageVector = KinoIcons.ChevronRight,
                            contentDescription = null,
                            tint = colors.textMuted,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            } else {
                val rows = (speedDials + listOf(null)).chunked(4)
                KinoCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = 20.dp,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 12.dp),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        rows.forEach { rowItems ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                rowItems.forEach { item ->
                                    if (item != null) {
                                        SpeedDialTile(
                                            bookmark = item,
                                            onClick = { onOpenUrl(item.url) },
                                            modifier = Modifier.weight(1f),
                                        )
                                    } else {
                                        Column(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(14.dp))
                                                .clickable(onClick = onAddShortcut)
                                                .padding(vertical = 4.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(52.dp)
                                                    .clip(RoundedCornerShape(16.dp))
                                                    .background(colors.surfaceSubtle)
                                                    .border(0.6.dp, colors.borderHairline, RoundedCornerShape(16.dp)),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Icon(
                                                    imageVector = KinoIcons.Plus,
                                                    contentDescription = "添加站点",
                                                    tint = colors.textMuted,
                                                    modifier = Modifier.size(22.dp),
                                                )
                                            }
                                            Text(
                                                text = "添加",
                                                color = colors.textMuted,
                                                fontSize = 11.sp,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }
                                repeat(4 - rowItems.size) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
    }
    }
}

@Composable
private fun SpeedDialTile(
    bookmark: BookmarkItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = KinoTheme.colors
    val host = remember(bookmark.url) {
        runCatching { Uri.parse(bookmark.url).host.orEmpty() }.getOrDefault("")
    }
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        KinoSiteFavicon(
            url = bookmark.url,
            title = bookmark.title,
            containerSize = 52.dp,
            iconSize = 28.dp,
            cornerRadius = 16.dp,
        )
        Text(
            text = bookmark.title,
            color = colors.textPrimary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TopAddressBar(
    activeTab: BrowserTab,
    isHomePage: Boolean,
    searchEngine: String,
    tabCount: Int,
    onOpenOmnibox: () -> Unit,
    onOpenSiteInfo: () -> Unit,
    onReloadOrStop: () -> Unit,
    onSwitchAdjacentTab: (Int) -> Boolean,
) {
    val colors = KinoTheme.colors
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current.density
    var dragOffsetPx by remember { mutableFloatStateOf(0f) }
    val latestTabCount by rememberUpdatedState(tabCount)
    val latestSwitch by rememberUpdatedState(onSwitchAdjacentTab)
    val displayLabel = remember(activeTab.url, isHomePage) {
        if (isHomePage) {
            "搜索或输入网址"
        } else {
            activeTab.url
                .removePrefix("https://")
                .removePrefix("http://")
                .removePrefix("www.")
                .trimEnd('/')
                .ifBlank { activeTab.url }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surfaceCard)
            .windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility)
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onHorizontalDrag = { change, dragAmount ->
                        if (latestTabCount <= 1) return@detectHorizontalDragGestures
                        change.consume()
                        dragOffsetPx = (dragOffsetPx + dragAmount * 0.45f).coerceIn(-96f * density, 96f * density)
                    },
                    onDragEnd = {
                        val threshold = 54f * density
                        when {
                            dragOffsetPx < -threshold -> {
                                if (latestSwitch(1)) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            dragOffsetPx > threshold -> {
                                if (latestSwitch(-1)) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        }
                        dragOffsetPx = 0f
                    },
                    onDragCancel = { dragOffsetPx = 0f },
                )
            }
            .graphicsLayer { translationX = dragOffsetPx },
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .padding(horizontal = if (isHomePage) 12.dp else 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (!isHomePage) {
                    KinoIconButton(
                        icon = if (activeTab.isIncognito) KinoIcons.Incognito else KinoIcons.Shield,
                        contentDescription = "站点安全与护盾",
                        onClick = onOpenSiteInfo,
                        tint = if (activeTab.isIncognito) colors.mediaAccent else colors.shield,
                        visualSize = 36.dp,
                        iconSize = 19.dp,
                    )
                }

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                        .clip(CircleShape)
                        .background(colors.surfaceSubtle)
                        .border(0.6.dp, colors.borderHairline, CircleShape)
                        .clickable(onClick = onOpenOmnibox)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (isHomePage && !activeTab.isIncognito) {
                        SearchEngineBadge(template = searchEngine, size = 18.dp)
                    } else if (isHomePage && activeTab.isIncognito) {
                        Icon(
                            imageVector = KinoIcons.Incognito,
                            contentDescription = "无痕浏览",
                            tint = colors.mediaAccent,
                            modifier = Modifier.size(16.dp),
                        )
                    } else {
                        val isHttps = activeTab.url.startsWith("https://", ignoreCase = true)
                        Icon(
                            imageVector = if (isHttps) KinoIcons.Lock else Icons.Rounded.Warning,
                            contentDescription = if (isHttps) "HTTPS 安全连接" else "非加密连接",
                            tint = if (isHttps) colors.shield else colors.textSecondary,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                    Text(
                        text = displayLabel,
                        color = if (isHomePage) colors.textMuted else colors.textPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = if (isHomePage) FontWeight.Normal else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }

                if (!isHomePage) {
                    KinoIconButton(
                        icon = if (activeTab.isLoading) KinoIcons.Close else KinoIcons.Refresh,
                        contentDescription = if (activeTab.isLoading) "停止加载" else "刷新",
                        onClick = onReloadOrStop,
                        tint = colors.textPrimary,
                        visualSize = 36.dp,
                        iconSize = 20.dp,
                    )
                } else {
                    Spacer(modifier = Modifier.width(8.dp))
                }
            }

            if (!isHomePage && activeTab.isLoading && activeTab.progress < 100) {
                WebPageLoadingProgressBar(
                    progress = activeTab.progress,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth(),
                )
            } else {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(0.6.dp)
                        .background(colors.borderHairline),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TopModeBottomNavBar(
    activeTab: BrowserTab,
    tabCount: Int,
    isHomePage: Boolean,
    hasActiveDownloads: Boolean,
    hasDetectedMedia: Boolean,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onGoHome: () -> Unit,
    onOpenTabs: () -> Unit,
    onOpenMenu: () -> Unit,
    onSwitchAdjacentTab: (Int) -> Boolean,
) {
    val colors = KinoTheme.colors
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current.density
    var dragOffsetPx by remember { mutableFloatStateOf(0f) }
    val latestTabCount by rememberUpdatedState(tabCount)
    val latestSwitch by rememberUpdatedState(onSwitchAdjacentTab)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surfaceCard)
            .windowInsetsPadding(WindowInsets.navigationBarsIgnoringVisibility)
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onHorizontalDrag = { change, dragAmount ->
                        if (latestTabCount <= 1) return@detectHorizontalDragGestures
                        change.consume()
                        dragOffsetPx = (dragOffsetPx + dragAmount * 0.45f).coerceIn(-96f * density, 96f * density)
                    },
                    onDragEnd = {
                        val threshold = 54f * density
                        when {
                            dragOffsetPx < -threshold -> {
                                if (latestSwitch(1)) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            dragOffsetPx > threshold -> {
                                if (latestSwitch(-1)) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        }
                        dragOffsetPx = 0f
                    },
                    onDragCancel = { dragOffsetPx = 0f },
                )
            }
            .graphicsLayer { translationX = dragOffsetPx },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.6.dp)
                .background(colors.borderHairline),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            DockIconButton(
                icon = KinoIcons.ArrowBack,
                contentDescription = "后退",
                enabled = activeTab.canGoBack || !isHomePage,
                onClick = onBack,
            )
            DockIconButton(
                icon = KinoIcons.ArrowForward,
                contentDescription = "前进",
                enabled = activeTab.canGoForward,
                onClick = onForward,
            )
            KinoIconButton(
                icon = KinoIcons.Home,
                contentDescription = "主页",
                onClick = onGoHome,
                tint = if (isHomePage) colors.primary else colors.textPrimary,
                containerColor = if (isHomePage) colors.primarySoft else colors.surfaceSubtle,
                visualSize = 40.dp,
                iconSize = 20.dp,
            )
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onOpenTabs),
                contentAlignment = Alignment.Center,
            ) {
                KinoTabCountIcon(
                    count = tabCount,
                    color = colors.textPrimary,
                )
            }
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onOpenMenu),
                contentAlignment = Alignment.Center,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = KinoIcons.MoreVert,
                        contentDescription = "快捷菜单",
                        tint = colors.textPrimary,
                        modifier = Modifier.size(22.dp),
                    )
                    if (hasActiveDownloads || hasDetectedMedia) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = 3.dp, y = (-3).dp)
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(colors.primary),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OneHandedBottomDock(
    activeTab: BrowserTab,
    tabCount: Int,
    isHomePage: Boolean,
    hasActiveDownloads: Boolean,
    hasDetectedMedia: Boolean,
    onOpenOmnibox: () -> Unit,
    onReloadOrStop: () -> Unit,
    onBack: () -> Unit,
    onGoHome: () -> Unit,
    onOpenTabs: () -> Unit,
    onOpenMenu: () -> Unit,
    onSwitchAdjacentTab: (Int) -> Boolean,
) {
    val colors = KinoTheme.colors
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current.density
    var dragOffsetPx by remember { mutableFloatStateOf(0f) }
    val latestTabCount by rememberUpdatedState(tabCount)
    val latestSwitch by rememberUpdatedState(onSwitchAdjacentTab)
    val displayLabel = remember(activeTab.url, isHomePage) {
        if (isHomePage) "搜索或输入网址"
        else runCatching { Uri.parse(activeTab.url).host.orEmpty().removePrefix("www.") }
            .getOrDefault(activeTab.url)
            .ifBlank { activeTab.url }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surfaceCard)
            .windowInsetsPadding(WindowInsets.navigationBarsIgnoringVisibility)
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onHorizontalDrag = { change, dragAmount ->
                        if (latestTabCount <= 1) return@detectHorizontalDragGestures
                        change.consume()
                        dragOffsetPx = (dragOffsetPx + dragAmount * 0.45f).coerceIn(-96f * density, 96f * density)
                    },
                    onDragEnd = {
                        val threshold = 54f * density
                        when {
                            dragOffsetPx < -threshold -> {
                                if (latestSwitch(1)) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            dragOffsetPx > threshold -> {
                                if (latestSwitch(-1)) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        }
                        dragOffsetPx = 0f
                    },
                    onDragCancel = { dragOffsetPx = 0f },
                )
            }
            .graphicsLayer { translationX = dragOffsetPx },
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            // Visible 4dp loading progress overlaid on top edge without shifting bar height
            if (!isHomePage && activeTab.isLoading && activeTab.progress < 100) {
                WebPageLoadingProgressBar(
                    progress = activeTab.progress,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth(),
                )
            } else {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(0.6.dp)
                        .background(colors.borderHairline),
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (!isHomePage) {
                    DockIconButton(
                        icon = KinoIcons.ArrowBack,
                        contentDescription = "后退",
                        enabled = true,
                        onClick = onBack,
                    )
                    DockIconButton(
                        icon = KinoIcons.Home,
                        contentDescription = "回到首页",
                        enabled = true,
                        onClick = onGoHome,
                    )
                }

                // Center Flexible Search / URL Capsule
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 4.dp)
                        .height(40.dp)
                        .clip(CircleShape)
                        .background(colors.surfaceSubtle)
                        .clickable(onClick = onOpenOmnibox)
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (isHomePage) {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(if (activeTab.isIncognito) colors.mediaAccentSoft else colors.primarySoft),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (activeTab.isIncognito) KinoIcons.Incognito else KinoIcons.Search,
                                contentDescription = if (activeTab.isIncognito) "无痕浏览" else "搜索",
                                tint = if (activeTab.isIncognito) colors.mediaAccent else colors.primary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    } else if (activeTab.isIncognito) {
                        // Keep the incognito cue compact so the Home button and the domain both fit.
                        Icon(
                            imageVector = KinoIcons.Incognito,
                            contentDescription = "无痕浏览",
                            tint = colors.mediaAccent,
                            modifier = Modifier.size(16.dp),
                        )
                    }

                    Text(
                        text = displayLabel,
                        color = if (isHomePage) colors.textMuted else colors.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = if (isHomePage) FontWeight.Normal else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 4.dp),
                    )

                    if (!isHomePage) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .clickable(onClick = onReloadOrStop),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (activeTab.isLoading) KinoIcons.Close else KinoIcons.Refresh,
                                contentDescription = if (activeTab.isLoading) "停止加载" else "刷新",
                                tint = colors.textSecondary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }

                // Outlined Rounded-Square Tab Counter (48x48 hit target)
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onOpenTabs),
                    contentAlignment = Alignment.Center,
                ) {
                    KinoTabCountIcon(
                        count = tabCount,
                        color = colors.textPrimary,
                    )
                }

                // Vertical Three-Dots Menu (48x48 hit target)
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onOpenMenu),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = KinoIcons.MoreVert,
                            contentDescription = "快捷菜单",
                            tint = colors.textPrimary,
                            modifier = Modifier.size(21.dp),
                        )
                        if (hasActiveDownloads || hasDetectedMedia) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .offset(x = 2.dp, y = (-2).dp)
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(colors.primary),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DockIconButton(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = KinoTheme.colors
    Box(
        modifier = modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) colors.textPrimary else colors.textMuted.copy(alpha = 0.34f),
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun FloatingVideoSnifferOverlay(
    viewModel: BrowserViewModel,
    activeTab: BrowserTab,
    mediaPanelPosition: MediaPanelPosition,
    hidden: Boolean = false,
    onDownload: () -> Unit,
    onPip: () -> Unit,
    onCinemaFullscreen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Only the live state of the active tab: the per-tab cached state can be stale after navigation and
    // used to make the bar appear on pages without any video.
    val liveVideoState by viewModel.liveVideoState.collectAsState()
    val v = liveVideoState
    val density = LocalDensity.current
    var containerW by remember { mutableIntStateOf(0) }
    var containerH by remember { mutableIntStateOf(0) }
    var barW by remember { mutableIntStateOf(0) }
    var barH by remember { mutableIntStateOf(0) }

    val marginPx = with(density) { 8.dp.roundToPx() }
    val belowGapPx = with(density) { 6.dp.roundToPx() }
    val estBarW = if (barW > 0) barW else with(density) { 142.dp.roundToPx() }
    val estBarH = if (barH > 0) barH else with(density) { 46.dp.roundToPx() }

    val rectW = v.rectRight - v.rectLeft
    val rectH = v.rectBottom - v.rectTop
    // A real, rendered video (the page script already ignores tiny/hidden/ad placeholders).
    val isRealVideo = activeTab.url != "about:blank" &&
        v.hasVideo && rectW >= 120 && rectH >= 68 &&
        v.viewportHeight > 0 && containerW > 0 && containerH > 0

    // CSS px -> overlay px. The overlay shares the WebView's bounds.
    val scaleY = if (v.viewportHeight > 0) containerH.toFloat() / v.viewportHeight else 1f
    val scaleX = if (v.viewportWidth > 0) containerW.toFloat() / v.viewportWidth else scaleY
    val vpW = if (v.viewportWidth > 0) v.viewportWidth else (containerW / scaleX).toInt()
    // Part of the video that is currently on screen.
    val visTop = (v.rectTop.coerceAtLeast(0) * scaleY).toInt()
    val visBottom = (v.rectBottom.coerceAtMost(v.viewportHeight) * scaleY).toInt()
    val visLeft = (v.rectLeft.coerceAtLeast(0) * scaleX).toInt()
    val visRight = (v.rectRight.coerceAtMost(vpW) * scaleX).toInt()
    val visibleOnScreen = visBottom - visTop > 0 && visRight - visLeft > 0
    val videoBottomPx = (v.rectBottom * scaleY).toInt()

    val anchoredToVideo = mediaPanelPosition == MediaPanelPosition.VIDEO_BOTTOM_RIGHT
    val hasVisibleVideoArea = visBottom - visTop >= with(density) { 48.dp.roundToPx() } &&
        visRight - visLeft >= estBarW
    val showVideoToolbar = !hidden && isRealVideo && visibleOnScreen && (!anchoredToVideo || hasVisibleVideoArea)

    // Anchored below the video's bottom-right edge so it never obscures the video or web controls.
    val maxBarX = (containerW - marginPx - estBarW).coerceAtLeast(marginPx)
    val maxBarY = (containerH - marginPx - estBarH).coerceAtLeast(marginPx)
    val barX = (visRight - marginPx - estBarW).coerceIn(marginPx, maxBarX)
    val barY = (videoBottomPx + belowGapPx).coerceIn(marginPx, maxBarY)

    Box(
        modifier = modifier.onSizeChanged { size ->
            containerW = size.width
            containerH = size.height
        },
    ) {
        AnimatedVisibility(
            visible = showVideoToolbar,
            enter = fadeIn(tween(140)),
            exit = fadeOut(tween(140)),
            modifier = if (anchoredToVideo) {
                Modifier
                    .align(Alignment.TopStart)
                    .offset { IntOffset(barX, barY) }
                    .onSizeChanged { size ->
                        if (size.width > 0) barW = size.width
                        if (size.height > 0) barH = size.height
                    }
            } else {
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 12.dp, bottom = 12.dp)
                    .onSizeChanged { size ->
                        if (size.width > 0) barW = size.width
                        if (size.height > 0) barH = size.height
                    }
            },
        ) {
            FloatingVideoSnifferBar(
                onDownload = onDownload,
                onPip = onPip,
                onCinemaFullscreen = onCinemaFullscreen,
            )
        }
    }
}

@Composable
private fun SeamlessFullscreenHost(
    viewModel: BrowserViewModel,
    fallbackTitle: String,
    swipeGestureEnabled: Boolean,
    longPressSpeed: Float,
    overrideCutoutStart: Dp? = null,
    onRequestPip: () -> Unit,
) {
    val hostContext = LocalContext.current
    val liveVideoState by viewModel.liveVideoState.collectAsState()
    val tabs by viewModel.tabs.collectAsState()
    val activeIdx by viewModel.activeTabIndex.collectAsState()
    val activeTab = tabs.getOrElse(activeIdx) { tabs.first() }
    val playerState by viewModel.playerController.state.collectAsState()
    val webSelectedSub by viewModel.playerController.webSelectedSubtitleUrl.collectAsState()
    val webSubLoading by viewModel.playerController.webSubtitleLoadingUrl.collectAsState()
    val webSubUserDismissed by viewModel.playerController.webSubtitleUserDismissed.collectAsState()
    val webTimedCues by viewModel.playerController.webTimedCues.collectAsState()
    val webLocalSubtitles by viewModel.playerController.webLocalSubtitles.collectAsState()
    val isInPipMode by viewModel.isInPipMode.collectAsState()
    val webSleepMinutes by viewModel.webSleepTimerMinutes.collectAsState()
    val webLocalSubtitleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                hostContext.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val displayName = viewModel.resolveUriDisplayName(uri, "本地字幕")
            viewModel.attachLocalWebSubtitle(uri, displayName)
        }
    }

    var aspectMode by remember { mutableStateOf(AspectRatioMode.FIT) }
    var loopEnabled by remember { mutableStateOf(false) }
    var liveBytesPerSec by remember { mutableLongStateOf(0L) }
    var anchorPosMs by remember { mutableLongStateOf((liveVideoState.currentTimeSec * 1000.0).toLong().coerceAtLeast(0L)) }
    var anchorRealtimeMs by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var activeWebSubtitleLines by remember { mutableStateOf<List<String>>(emptyList()) }
    var lastObservedTimeSec by remember { mutableDoubleStateOf(liveVideoState.currentTimeSec) }
    var lastTimeAdvanceAtMs by remember { mutableLongStateOf(0L) }

    LaunchedEffect(liveVideoState.currentTimeSec, liveVideoState.playing, liveVideoState.isBuffering) {
        anchorPosMs = (liveVideoState.currentTimeSec * 1000.0).toLong().coerceAtLeast(0L)
        anchorRealtimeMs = SystemClock.elapsedRealtime()
        if (liveVideoState.playing && kotlin.math.abs(liveVideoState.currentTimeSec - lastObservedTimeSec) > 0.03) {
            lastObservedTimeSec = liveVideoState.currentTimeSec
            lastTimeAdvanceAtMs = anchorRealtimeMs
        } else if (!liveVideoState.playing) {
            lastObservedTimeSec = liveVideoState.currentTimeSec
        }
    }
    val recentlyAdvanced = liveVideoState.playing &&
        lastTimeAdvanceAtMs > 0L &&
        (SystemClock.elapsedRealtime() - lastTimeAdvanceAtMs) < 1200L &&
        kotlin.math.abs(liveVideoState.currentTimeSec - lastObservedTimeSec) < 1.5

    val latestLiveVideo by rememberUpdatedState(liveVideoState)
    LaunchedEffect(webTimedCues, liveVideoState.playing, liveVideoState.isBuffering, liveVideoState.playbackRate, anchorPosMs) {
        if (webTimedCues.isEmpty()) {
            activeWebSubtitleLines = emptyList()
            return@LaunchedEffect
        }
        fun computeLines(): List<String> {
            val lv = latestLiveVideo
            val rate = lv.playbackRate.takeIf { it > 0f } ?: 1f
            val elapsed = if (lv.playing && !lv.isBuffering) {
                ((SystemClock.elapsedRealtime() - anchorRealtimeMs) * rate).toLong().coerceAtLeast(0L)
            } else {
                0L
            }
            val nowUs = (anchorPosMs + elapsed).coerceAtLeast(0L) * 1000L
            return webTimedCues
                .asSequence()
                .filter { nowUs >= it.startUs && nowUs < it.endUs }
                .flatMap { it.cues.asSequence() }
                .mapNotNull { it.text?.toString()?.trim()?.takeIf(String::isNotEmpty) }
                .distinct()
                .toList()
        }
        activeWebSubtitleLines = computeLines()
        while (latestLiveVideo.playing && !latestLiveVideo.isBuffering) {
            kotlinx.coroutines.delay(100L)
            val next = computeLines()
            if (next != activeWebSubtitleLines) {
                activeWebSubtitleLines = next
            }
        }
    }

    LaunchedEffect(Unit) {
        val uid = Process.myUid()
        kotlinx.coroutines.delay(1000L)
        var lastRx = withContext(Dispatchers.IO) { TrafficStats.getUidRxBytes(uid) }
        var lastTs = System.currentTimeMillis()
        while (true) {
            kotlinx.coroutines.delay(1000L)
            val nowRx = withContext(Dispatchers.IO) { TrafficStats.getUidRxBytes(uid) }
            val nowTs = System.currentTimeMillis()
            val dtMs = (nowTs - lastTs).coerceAtLeast(1L)
            liveBytesPerSec = if (lastRx >= 0L && nowRx >= lastRx) {
                ((nowRx - lastRx) * 1000L) / dtMs
            } else 0L
            lastRx = nowRx
            lastTs = nowTs
        }
    }

    val bestMedia = remember(activeTab.detectedMedia, liveVideoState.currentSrc) {
        val srcUrl = liveVideoState.currentSrc
        activeTab.detectedMedia.firstOrNull { srcUrl.isNotBlank() && it.url == srcUrl }
            ?: activeTab.detectedMedia.lastOrNull { it.variants.isNotEmpty() || it.kind == MediaKind.HLS }
            ?: activeTab.detectedMedia.lastOrNull()
    }
    val allSubtitles = remember(activeTab.detectedSubtitles, bestMedia, webLocalSubtitles) {
        (activeTab.detectedSubtitles + (bestMedia?.subtitles ?: emptyList()) + webLocalSubtitles).distinctBy { it.url }
    }
    LaunchedEffect(allSubtitles, webSelectedSub, webSubLoading, webSubUserDismissed, activeTab.url) {
        if (allSubtitles.isNotEmpty() && webSelectedSub == null && webSubLoading == null && !webSubUserDismissed) {
            val preferred = CinemaPlayerController.pickPreferredSubtitle(allSubtitles) ?: return@LaunchedEffect
            val ref = bestMedia?.referer?.ifBlank { activeTab.url } ?: activeTab.url
            viewModel.selectWebSubtitle(
                subUrl = preferred.url,
                label = preferred.label,
                referer = ref,
                userAgent = bestMedia?.userAgent.orEmpty(),
                cookie = bestMedia?.cookie.orEmpty(),
                announce = false,
            )
        }
    }

    val posMs = (liveVideoState.currentTimeSec * 1000.0).toLong().coerceAtLeast(0L)
    val durMs = (liveVideoState.durationSec * 1000.0).toLong().coerceAtLeast(0L)
    val bufferedMs = (liveVideoState.bufferedSec * 1000.0).toLong().coerceAtLeast(posMs)
    val resText = if (liveVideoState.videoWidth > 0 && liveVideoState.videoHeight > 0) {
        "${liveVideoState.videoWidth} × ${liveVideoState.videoHeight}"
    } else ""
    val qualityOptions: List<QualityOption> = bestMedia?.variants.orEmpty()
    val selectedQualityId = qualityOptions.firstOrNull {
        it.height > 0 && it.height == liveVideoState.videoHeight
    }?.id ?: if (qualityOptions.size == 1) qualityOptions.first().id else ""
    val qualityLabel = resolveDisplayQualityLabel(
        qualityOptions.firstOrNull { it.id == selectedQualityId }?.label.orEmpty(),
        resText,
    )
    val resolvedTitle = fallbackTitle
        .takeIf { it.isNotBlank() && it != "新标签页" && it != "about:blank" }
        ?: liveVideoState.title.ifBlank { "网页视频" }
    val techLines = buildList {
        add("播放内核：网页直通（Chromium WebView）")
        if (resText.isNotBlank()) add("分辨率：$resText")
        if (bestMedia != null) add("流格式：${bestMedia.kind.name}")
        if (allSubtitles.isNotEmpty()) add("字幕：${allSubtitles.size} 轨（外挂直渲染，零缓冲）")
    }
    val webHost = remember(activeTab.url) { hostOf(activeTab.url) }

    UnifiedCinemaFullscreenOverlay(
        title = resolvedTitle,
        modeBadgeText = "网页直通",
        sourceLine = listOf(webHost, "网页直通").filter { it.isNotBlank() }.joinToString(" · "),
        kernelLabel = "网页直通（WebView）",
        switchKernelLabel = "切换为原生硬解",
        onNextSource = if (activeTab.detectedMedia.size > 1) {
            { viewModel.playNextDetectedSource() }
        } else null,
        playing = liveVideoState.playing,
        isBuffering = liveVideoState.isBuffering && !recentlyAdvanced,
        positionMs = posMs,
        bufferedMs = bufferedMs,
        durationMs = durMs,
        liveBytesPerSec = liveBytesPerSec,
        resolutionText = resText,
        qualityLabel = qualityLabel,
        playbackRate = liveVideoState.playbackRate,
        aspectMode = aspectMode,
        supportedAspects = listOf(AspectRatioMode.FIT, AspectRatioMode.FILL, AspectRatioMode.STRETCH),
        loopEnabled = loopEnabled,
        sleepTimerMinutes = webSleepMinutes,
        swipeGestureEnabled = swipeGestureEnabled,
        longPressSpeed = longPressSpeed,
        isInPipMode = isInPipMode,
        qualityOptions = qualityOptions,
        selectedQualityId = selectedQualityId,
        subtitleOptions = allSubtitles,
        selectedSubtitleUrl = webSelectedSub,
        subtitleLoadingUrl = webSubLoading,
        subtitleFontSizeSp = playerState.settings.subtitleStyle.fontSizeSp,
        subtitleBgAlpha = playerState.settings.subtitleStyle.bgAlpha,
        subtitleBottomFraction = playerState.settings.subtitleStyle.bottomPaddingFraction,
        overlaySubtitleLines = activeWebSubtitleLines,
        onPickLocalSubtitle = { webLocalSubtitleLauncher.launch(arrayOf("*/*")) },
        dlnaDevices = playerState.dlnaDevices,
        isScanningDlna = playerState.isScanningDlna,
        techLines = techLines,
        onBack = { viewModel.exitSeamlessFullscreen() },
        onExitFullscreenToQueue = null,
        onTogglePlay = { viewModel.seamlessTogglePlay() },
        onSeekTo = { target ->
            anchorPosMs = target
            anchorRealtimeMs = SystemClock.elapsedRealtime()
            viewModel.seamlessSeekTo(target)
        },
        onSeekBy = { delta ->
            val curEst = anchorPosMs + if (latestLiveVideo.playing && !latestLiveVideo.isBuffering) {
                val r = latestLiveVideo.playbackRate.takeIf { it > 0f } ?: 1f
                ((SystemClock.elapsedRealtime() - anchorRealtimeMs) * r).toLong().coerceAtLeast(0L)
            } else 0L
            anchorPosMs = (curEst + delta).coerceAtLeast(0L)
            anchorRealtimeMs = SystemClock.elapsedRealtime()
            viewModel.seamlessSeekBy(delta)
        },
        onSetSpeed = { viewModel.seamlessSetSpeed(it) },
        onSetAspect = { mode ->
            aspectMode = mode
            viewModel.seamlessSetAspect(mode)
        },
        onSetLoop = { enabled ->
            loopEnabled = enabled
            viewModel.seamlessSetLoop(enabled)
        },
        onSelectQuality = if (qualityOptions.size > 1) {
            { q -> viewModel.switchSeamlessToExoPlayer(preferredQualityId = q.id) }
        } else null,
        onSelectSubtitle = { subUrl ->
            val opt = allSubtitles.firstOrNull { it.url == subUrl }
            val ref = bestMedia?.referer?.ifBlank { activeTab.url } ?: activeTab.url
            viewModel.selectWebSubtitle(
                subUrl = subUrl,
                label = opt?.label.orEmpty(),
                referer = ref,
                userAgent = bestMedia?.userAgent.orEmpty(),
                cookie = bestMedia?.cookie.orEmpty(),
            )
        },
        onChangeSubtitleFontSize = { sz -> viewModel.playerController.updateSubtitleStyle { it.copy(fontSizeSp = sz) } },
        onChangeSubtitleBgAlpha = { a -> viewModel.playerController.updateSubtitleStyle { it.copy(bgAlpha = a) } },
        onChangeSubtitleBottomFraction = { f -> viewModel.playerController.updateSubtitleStyle { it.copy(bottomPaddingFraction = f) } },
        onSetSleepTimer = { mins -> viewModel.setWebSleepTimer(mins) },
        onDownload = { viewModel.openDownloaderSheet() },
        onBackgroundAudio = { viewModel.switchSeamlessToExoPlayer(backgroundAudioOnly = true) },
        onRequestPip = onRequestPip,
        onCaptureScreenshot = null,
        onScanDlna = { viewModel.playerController.scanDlnaDevices() },
        onCastDlna = { device -> viewModel.castActiveWebVideoToDlna(device, resolvedTitle) },
        onSwitchNativeDecoder = if (bestMedia != null && !bestMedia.url.startsWith("mse-record://")) {
            { viewModel.switchSeamlessToExoPlayer() }
        } else null,
        videoBackgroundContent = null,
        initialHudDelayMs = 120L,
        overrideCutoutStart = overrideCutoutStart,
    )
}

@Composable
private fun FloatingVideoSnifferBar(
    onDownload: () -> Unit,
    onPip: () -> Unit,
    onCinemaFullscreen: () -> Unit,
) {
    val colors = KinoTheme.colors
    // Compact icon-only brand capsule anchored cleanly below the video player
    Surface(
        modifier = Modifier
            .wrapContentSize(unbounded = false)
            .requiredHeight(46.dp),
        shape = CircleShape,
        color = Color.Transparent,
        shadowElevation = 6.dp,
    ) {
        Row(
            modifier = Modifier
                .requiredHeight(46.dp)
                .background(
                    Brush.horizontalGradient(
                        listOf(colors.primary, colors.primaryDeep),
                    ),
                    shape = CircleShape,
                )
                .padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onDownload),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = KinoIcons.Download,
                    contentDescription = "下载视频",
                    tint = colors.onPrimary,
                    modifier = Modifier.size(22.dp),
                )
            }
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onPip),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = KinoIcons.Pip,
                    contentDescription = "画中画",
                    tint = colors.onPrimary,
                    modifier = Modifier.size(21.dp),
                )
            }
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onCinemaFullscreen),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = KinoIcons.Fullscreen,
                    contentDescription = "影院全屏",
                    tint = colors.onPrimary,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

@Composable
private fun FocusedOmniboxOverlay(
    activeTab: BrowserTab,
    addressBarPosition: AddressBarPosition,
    bookmarks: List<BookmarkItem>,
    searchEngine: String,
    customSearchEngines: List<Pair<String, String>>,
    searchSuggestionsEnabled: Boolean,
    onSelectSearchEngine: (String) -> Unit,
    suggest: (String) -> List<OmniboxSuggestion>,
    fetchRemoteSuggest: suspend (String) -> List<OmniboxSuggestion>,
    onOpenQrScanner: () -> Unit,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit,
) {
    val context = LocalContext.current
    val colors = KinoTheme.colors
    val isTop = addressBarPosition == AddressBarPosition.TOP
    val focusRequester = remember { FocusRequester() }
    val textFieldState = rememberTextFieldState(initialText = "")
    val urlScrollState = rememberScrollState()
    var editScrollNonce by remember { mutableIntStateOf(0) }
    var engineStripVisible by remember { mutableStateOf(false) }
    var prevQueryText by remember { mutableStateOf("") }
    var suggestions by remember { mutableStateOf<List<OmniboxSuggestion>>(emptyList()) }
    val isQueryEmpty by remember(textFieldState) {
        derivedStateOf { textFieldState.text.isEmpty() }
    }

    LaunchedEffect(textFieldState) {
        snapshotFlow { textFieldState.text.toString() }.collect { raw ->
            if (raw.contains('\n') || raw.contains('\r')) {
                val noNewlines = raw.replace("\r", "").replace("\n", "")
                val isSingleEnter = noNewlines == prevQueryText && (raw.length - prevQueryText.length) in 1..2
                if (isSingleEnter) {
                    textFieldState.edit {
                        replace(0, length, prevQueryText)
                        placeCursorAtEnd()
                    }
                    val trimmed = prevQueryText.trim()
                    if (trimmed.isNotEmpty()) {
                        onSubmit(trimmed)
                    }
                } else {
                    val cleaned = if (noNewlines.trimStart().startsWith("http://", ignoreCase = true) ||
                        noNewlines.trimStart().startsWith("https://", ignoreCase = true)
                    ) {
                        noNewlines.trim()
                    } else {
                        raw.replace(Regex("[\\r\\n]+"), " ").trim()
                    }
                    prevQueryText = cleaned
                    textFieldState.edit {
                        replace(0, length, cleaned)
                        placeCursorAtEnd()
                    }
                }
            } else {
                prevQueryText = raw
            }
        }
    }

    LaunchedEffect(textFieldState, searchSuggestionsEnabled, activeTab.isIncognito) {
        snapshotFlow { textFieldState.text.toString() }.collectLatest { q ->
            val trimmed = q.trim()
            if (trimmed.isEmpty()) {
                suggestions = emptyList()
            } else {
                delay(80L)
                val local = withContext(Dispatchers.Default) { suggest(trimmed) }
                suggestions = local
                if (searchSuggestionsEnabled && !activeTab.isIncognito && trimmed.length >= 2) {
                    delay(120L)
                    val remote = fetchRemoteSuggest(trimmed)
                    if (remote.isNotEmpty()) {
                        val existingTitles = local.map { it.title.lowercase() }.toHashSet()
                        val existingUrls = local.map { it.url.lowercase() }.toHashSet()
                        val extra = remote.filter {
                            it.title.lowercase() !in existingTitles && it.url.lowercase() !in existingUrls
                        }
                        suggestions = local + extra
                    }
                }
            }
        }
    }
    val hasActivePage = activeTab.url.isNotBlank() && activeTab.url != "about:blank"
    val quickShortcuts = remember(bookmarks) {
        val pinned = bookmarks.filter { it.pinnedToHome }
        (if (pinned.isNotEmpty()) pinned else bookmarks).take(8)
    }
    val allEngines = remember(customSearchEngines) {
        listOf(
            "百度" to "https://www.baidu.com/s?wd=%s",
            "Bing" to "https://www.bing.com/search?q=%s",
            "Google" to "https://www.google.com/search?q=%s",
            "DuckDuckGo" to "https://duckduckgo.com/?q=%s",
        ) + customSearchEngines
    }

    val clipboardText = remember {
        runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
        }.getOrDefault("")
    }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }
    LaunchedEffect(editScrollNonce) {
        if (editScrollNonce > 0) {
            kotlinx.coroutines.delay(40L)
            textFieldState.edit { placeCursorAtEnd() }
            urlScrollState.scrollTo(urlScrollState.maxValue)
            focusRequester.requestFocus()
        }
    }

    val fillTextForEdit: (String) -> Unit = { target ->
        textFieldState.edit {
            replace(0, length, target)
            placeCursorAtEnd()
        }
        editScrollNonce++
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .imePadding(),
    ) {
        if (isTop) {
            OmniboxInputBar(
                isTop = true,
                textFieldState = textFieldState,
                scrollState = urlScrollState,
                searchEngine = searchEngine,
                allEngines = allEngines,
                engineStripVisible = engineStripVisible,
                onToggleEngineStrip = { engineStripVisible = !engineStripVisible },
                onSelectSearchEngine = onSelectSearchEngine,
                focusRequester = focusRequester,
                onOpenQrScanner = onOpenQrScanner,
                onDismiss = onDismiss,
                onSubmit = onSubmit,
            )
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (hasActivePage && isQueryEmpty) {
                    item(key = "current_page") {
                        OmniboxCurrentPageCard(
                            activeTab = activeTab,
                            onEditUrl = { fillTextForEdit(activeTab.url) },
                        )
                    }
                }
                if (clipboardText.isNotBlank() && isQueryEmpty) {
                    item(key = "clipboard") {
                        OmniboxClipboardCard(
                            clipboardText = clipboardText,
                            onClick = { onSubmit(clipboardText) },
                        )
                    }
                }
                if (isQueryEmpty && quickShortcuts.isNotEmpty()) {
                    item(key = "shortcuts") {
                        OmniboxShortcutsGrid(
                            shortcuts = quickShortcuts,
                            onOpen = onSubmit,
                        )
                    }
                }
                if (suggestions.isNotEmpty()) {
                    item(key = "suggestions") {
                        OmniboxSuggestionsCard(
                            suggestions = suggestions,
                            onSelect = onSubmit,
                            onFill = { url -> fillTextForEdit(url) },
                        )
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .statusBarsPadding(),
                reverseLayout = true,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (suggestions.isNotEmpty()) {
                    item(key = "suggestions") {
                        OmniboxSuggestionsCard(
                            suggestions = suggestions,
                            onSelect = onSubmit,
                            onFill = { url -> fillTextForEdit(url) },
                        )
                    }
                }
                if (hasActivePage && isQueryEmpty) {
                    item(key = "current_page") {
                        OmniboxCurrentPageCard(
                            activeTab = activeTab,
                            onEditUrl = { fillTextForEdit(activeTab.url) },
                        )
                    }
                }
                if (clipboardText.isNotBlank() && isQueryEmpty) {
                    item(key = "clipboard") {
                        OmniboxClipboardCard(
                            clipboardText = clipboardText,
                            onClick = { onSubmit(clipboardText) },
                        )
                    }
                }
                if (isQueryEmpty && quickShortcuts.isNotEmpty()) {
                    item(key = "shortcuts") {
                        OmniboxShortcutsGrid(
                            shortcuts = quickShortcuts,
                            onOpen = onSubmit,
                        )
                    }
                }
            }
            OmniboxInputBar(
                isTop = false,
                textFieldState = textFieldState,
                scrollState = urlScrollState,
                searchEngine = searchEngine,
                allEngines = allEngines,
                engineStripVisible = engineStripVisible,
                onToggleEngineStrip = { engineStripVisible = !engineStripVisible },
                onSelectSearchEngine = onSelectSearchEngine,
                focusRequester = focusRequester,
                onOpenQrScanner = onOpenQrScanner,
                onDismiss = onDismiss,
                onSubmit = onSubmit,
            )
        }
    }
}

@Composable
private fun OmniboxCurrentPageCard(
    activeTab: BrowserTab,
    onEditUrl: () -> Unit,
) {
    val context = LocalContext.current
    val colors = KinoTheme.colors
    KinoCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(14.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            KinoSiteFavicon(
                url = activeTab.url,
                title = activeTab.title,
                containerSize = 32.dp,
                iconSize = 20.dp,
                cornerRadius = 9.dp,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = activeTab.title,
                    color = colors.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = activeTab.url,
                    color = colors.textMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = Icons.Rounded.Share,
                contentDescription = "分享",
                tint = colors.textSecondary,
                modifier = Modifier
                    .size(22.dp)
                    .clickable {
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, activeTab.title)
                            putExtra(Intent.EXTRA_TEXT, activeTab.url)
                        }
                        context.startActivity(Intent.createChooser(intent, "分享网页"))
                    },
            )
            Icon(
                imageVector = Icons.Rounded.ContentCopy,
                contentDescription = "复制网址",
                tint = colors.textSecondary,
                modifier = Modifier
                    .size(21.dp)
                    .clickable {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("url", activeTab.url))
                        Toast.makeText(context, "网址已复制", Toast.LENGTH_SHORT).show()
                    },
            )
            Icon(
                imageVector = Icons.Rounded.Edit,
                contentDescription = "编辑长链接",
                tint = colors.primary,
                modifier = Modifier
                    .size(21.dp)
                    .clickable(onClick = onEditUrl),
            )
        }
    }
}

@Composable
private fun OmniboxClipboardCard(
    clipboardText: String,
    onClick: () -> Unit,
) {
    val colors = KinoTheme.colors
    KinoCard(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
    ) {
        KinoSettingRow(
            title = "粘贴并访问剪贴板内容",
            subtitle = clipboardText,
            icon = Icons.Rounded.ContentPaste,
            iconTint = colors.primary,
            iconBg = colors.primarySoft,
            showChevron = true,
        )
    }
}

@Composable
private fun OmniboxShortcutsGrid(
    shortcuts: List<BookmarkItem>,
    onOpen: (String) -> Unit,
) {
    val colors = KinoTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        shortcuts.chunked(4).forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                rowItems.forEach { bm ->
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onOpen(bm.url) }
                            .padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        KinoSiteFavicon(
                            url = bm.url,
                            title = bm.title,
                            containerSize = 48.dp,
                            iconSize = 26.dp,
                            cornerRadius = 14.dp,
                        )
                        Text(
                            text = bm.title,
                            color = colors.textPrimary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                repeat(4 - rowItems.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun OmniboxSuggestionsCard(
    suggestions: List<OmniboxSuggestion>,
    onSelect: (String) -> Unit,
    onFill: (String) -> Unit,
) {
    val colors = KinoTheme.colors
    KinoCard(modifier = Modifier.fillMaxWidth()) {
        suggestions.forEachIndexed { idx, sug ->
            if (idx > 0) KinoDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelect(sug.url) }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val leadingIcon = when {
                    sug.isSearchSuggestion -> KinoIcons.Search
                    sug.isBookmark -> Icons.Rounded.Bookmark
                    else -> Icons.Rounded.History
                }
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = if (sug.isBookmark) colors.primary else colors.textMuted,
                    modifier = Modifier.size(18.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = sug.title,
                        color = colors.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!sug.isSearchSuggestion) {
                        Text(
                            text = sug.url,
                            color = colors.textMuted,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                KinoIconButton(
                    icon = Icons.Rounded.NorthWest,
                    contentDescription = "填入",
                    tint = colors.textMuted,
                    iconSize = 18.dp,
                    onClick = { onFill(sug.url) },
                )
            }
        }
    }
}

@Composable
private fun OmniboxInputBar(
    isTop: Boolean,
    textFieldState: TextFieldState,
    scrollState: ScrollState,
    searchEngine: String,
    allEngines: List<Pair<String, String>>,
    engineStripVisible: Boolean,
    onToggleEngineStrip: () -> Unit,
    onSelectSearchEngine: (String) -> Unit,
    focusRequester: FocusRequester,
    onOpenQrScanner: () -> Unit,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit,
) {
    val colors = KinoTheme.colors
    Surface(
        color = colors.surfaceCard,
        shadowElevation = if (colors.isDark) 0.dp else 8.dp,
        border = BorderStroke(0.6.dp, colors.borderHairline),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (isTop) Modifier.statusBarsPadding() else Modifier.navigationBarsPadding()),
        ) {
            if (isTop) {
                OmniboxInputFieldRow(
                    textFieldState = textFieldState,
                    scrollState = scrollState,
                    searchEngine = searchEngine,
                    allEngines = allEngines,
                    onToggleEngineStrip = onToggleEngineStrip,
                    focusRequester = focusRequester,
                    onOpenQrScanner = onOpenQrScanner,
                    onDismiss = onDismiss,
                    onSubmit = onSubmit,
                )
                OmniboxEngineSwitcherRow(
                    visible = engineStripVisible,
                    searchEngine = searchEngine,
                    allEngines = allEngines,
                    onSelectSearchEngine = onSelectSearchEngine,
                    isTop = true,
                )
            } else {
                OmniboxEngineSwitcherRow(
                    visible = engineStripVisible,
                    searchEngine = searchEngine,
                    allEngines = allEngines,
                    onSelectSearchEngine = onSelectSearchEngine,
                    isTop = false,
                )
                OmniboxInputFieldRow(
                    textFieldState = textFieldState,
                    scrollState = scrollState,
                    searchEngine = searchEngine,
                    allEngines = allEngines,
                    onToggleEngineStrip = onToggleEngineStrip,
                    focusRequester = focusRequester,
                    onOpenQrScanner = onOpenQrScanner,
                    onDismiss = onDismiss,
                    onSubmit = onSubmit,
                )
            }
        }
    }
}

@Composable
private fun OmniboxEngineSwitcherRow(
    visible: Boolean,
    searchEngine: String,
    allEngines: List<Pair<String, String>>,
    onSelectSearchEngine: (String) -> Unit,
    isTop: Boolean,
) {
    val colors = KinoTheme.colors
    AnimatedVisibility(visible = visible) {
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = if (isTop) 2.dp else 8.dp, bottom = if (isTop) 8.dp else 2.dp),
            contentPadding = PaddingValues(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(allEngines) { (name, template) ->
                val selected = template == searchEngine
                Surface(
                    onClick = { onSelectSearchEngine(template) },
                    shape = CircleShape,
                    color = if (selected) colors.primarySoft else colors.surfaceSubtle,
                    border = BorderStroke(
                        width = if (selected) 1.2.dp else 0.8.dp,
                        color = if (selected) colors.primary else colors.borderHairline,
                    ),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        SearchEngineBadge(template = template, size = 18.dp)
                        Text(
                            text = name,
                            color = if (selected) colors.primaryDeep else colors.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OmniboxInputFieldRow(
    textFieldState: TextFieldState,
    scrollState: ScrollState,
    searchEngine: String,
    allEngines: List<Pair<String, String>>,
    onToggleEngineStrip: () -> Unit,
    focusRequester: FocusRequester,
    onOpenQrScanner: () -> Unit,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit,
) {
    val colors = KinoTheme.colors
    val inputShape = RoundedCornerShape(24.dp)
    val hasText = textFieldState.text.isNotEmpty()
    val hasSubmittableText = textFieldState.text.toString().isNotBlank()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(minHeight = 46.dp)
                .clip(inputShape)
                .background(colors.surfaceSubtle)
                .border(1.2.dp, colors.primary, inputShape)
                .padding(
                    start = if (hasText) 14.dp else 8.dp,
                    end = if (hasText) 6.dp else 12.dp,
                    top = 3.dp,
                    bottom = 3.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (!hasText) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onToggleEngineStrip),
                    contentAlignment = Alignment.Center,
                ) {
                    SearchEngineBadge(template = searchEngine, size = 22.dp)
                }
            }
            BasicTextField(
                state = textFieldState,
                lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 1, maxHeightInLines = 6),
                scrollState = scrollState,
                textStyle = TextStyle(
                    color = colors.textPrimary,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                ),
                cursorBrush = SolidColor(colors.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                onKeyboardAction = {
                    val trimmed = textFieldState.text.toString().trim()
                    if (trimmed.isNotEmpty()) onSubmit(trimmed)
                },
                decorator = { innerTextField ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp, bottom = 8.dp, end = 2.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (!hasText) {
                            val engineName = allEngines.firstOrNull { it.second == searchEngine }?.first ?: "搜索"
                            Text(
                                text = "用 $engineName 搜索或输入网址",
                                color = colors.textMuted,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        innerTextField()
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focusRequester),
            )
            if (hasText) {
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .clickable { textFieldState.clearText() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "清除",
                        tint = colors.textMuted,
                        modifier = Modifier.size(16.dp),
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onOpenQrScanner),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = KinoIcons.QrCodeScanner,
                        contentDescription = "扫一扫",
                        tint = colors.textSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
        Text(
            text = if (hasSubmittableText) "前往" else "取消",
            color = if (hasSubmittableText) colors.primary else colors.primaryDeep,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .clip(CircleShape)
                .clickable {
                    if (hasSubmittableText) {
                        onSubmit(textFieldState.text.toString().trim())
                    } else {
                        onDismiss()
                    }
                }
                .padding(horizontal = 8.dp, vertical = 10.dp),
        )
    }
}

@Composable
private fun SearchEngineBadge(
    template: String,
    size: androidx.compose.ui.unit.Dp,
) {
    val colors = KinoTheme.colors
    val lower = template.lowercase()
    val (letter, accent) = when {
        lower.contains("baidu.com") -> "百" to if (colors.isDark) Color(0xFF60A5FA) else Color(0xFF1D4ED8)
        lower.contains("bing.com") -> "B" to if (colors.isDark) Color(0xFF38BDF8) else Color(0xFF0284C7)
        lower.contains("google.com") -> "G" to if (colors.isDark) Color(0xFF60A5FA) else Color(0xFF2563EB)
        lower.contains("duckduckgo.com") -> "D" to if (colors.isDark) Color(0xFFFB923C) else Color(0xFFEA580C)
        else -> {
            val host = runCatching { Uri.parse(template).host.orEmpty().removePrefix("www.") }.getOrDefault("")
            (host.firstOrNull()?.uppercase() ?: "S") to colors.primary
        }
    }
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(accent.copy(alpha = if (colors.isDark) 0.22f else 0.13f))
            .border(0.6.dp, accent.copy(alpha = if (colors.isDark) 0.36f else 0.24f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = letter,
            color = accent,
            fontSize = (size.value * 0.54f).sp,
            fontWeight = FontWeight.SemiBold,
            style = TextStyle(
                platformStyle = PlatformTextStyle(includeFontPadding = false),
                lineHeight = (size.value * 0.60f).sp,
            ),
        )
    }
}

@Composable
private fun MseRecordingBannerOverlay(
    viewModel: BrowserViewModel,
    modifier: Modifier = Modifier,
) {
    val rec by viewModel.mseRecording.collectAsState()
    val colors = KinoTheme.colors
    if (!rec.active && !rec.exporting) return

    val mbText = remember(rec.totalBytes) {
        String.format(java.util.Locale.US, "%.1f MB", rec.totalBytes / (1024.0 * 1024.0))
    }
    val pctText = if (rec.durationSec > 1.0) "${(rec.progressFraction * 100f).toInt().coerceIn(0, 100)}%" else ""

    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = colors.surfaceCard.copy(alpha = 0.96f),
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.4f)),
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (rec.exporting) colors.shield else colors.error),
            )
            Text(
                text = if (rec.exporting) {
                    "正在封装 ${rec.containerHint.uppercase()}…"
                } else {
                    val mode = if (rec.fastMode) "极速缓存" else "边播边存"
                    val gapHint = if (rec.hasDiscontinuity) "含跳段" else ""
                    listOf(mode, pctText, mbText, gapHint).filter { it.isNotEmpty() }.joinToString(" · ")
                },
                color = colors.textPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (!rec.exporting) {
                Surface(
                    onClick = { viewModel.stopAndExportMseRecording() },
                    shape = CircleShape,
                    color = colors.primary,
                ) {
                    Text(
                        text = "保存 ${rec.containerHint.uppercase()}",
                        color = colors.onPrimary,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(colors.surfaceSubtle)
                        .clickable { viewModel.cancelMseRecording() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = KinoIcons.Close,
                        contentDescription = "取消录制",
                        tint = colors.textMuted,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun RedirectPromptBanner(
    prompt: PendingRedirectPrompt,
    onDismiss: () -> Unit,
    onAllowOnce: () -> Unit,
    onAlwaysAllow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = KinoTheme.colors
    val badgeTint = if (prompt.isKnownAd) colors.error else colors.shield
    val badgeBg = if (prompt.isKnownAd) colors.error.copy(alpha = 0.12f) else colors.shieldSoft

    LaunchedEffect(prompt.targetUrl, prompt.sourceHost) {
        kotlinx.coroutines.delay(8000L)
        onDismiss()
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        shape = RoundedCornerShape(20.dp),
        color = colors.surfaceCard.copy(alpha = if (colors.isDark) 0.96f else 0.98f),
        shadowElevation = if (colors.isDark) 6.dp else 12.dp,
        border = BorderStroke(
            width = 1.dp,
            color = if (prompt.isKnownAd) colors.error.copy(alpha = 0.28f) else colors.borderHairline,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(badgeBg),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = KinoIcons.Shield,
                        contentDescription = null,
                        tint = badgeTint,
                        modifier = Modifier.size(19.dp),
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    Text(
                        text = if (prompt.isKnownAd) "已拦截疑似广告跳转" else "已拦截外部网页跳转",
                        color = colors.textPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = prompt.targetHost.ifBlank { prompt.targetUrl },
                        color = colors.textMuted,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(colors.surfaceSubtle)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = KinoIcons.Close,
                        contentDescription = "关闭",
                        tint = colors.textMuted,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    onClick = onAlwaysAllow,
                    shape = CircleShape,
                    color = colors.surfaceSubtle,
                    border = BorderStroke(0.8.dp, colors.borderHairline),
                    modifier = Modifier.weight(1f),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "始终信任此站",
                            color = colors.textSecondary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
                Surface(
                    onClick = onAllowOnce,
                    shape = CircleShape,
                    color = if (prompt.isKnownAd) colors.primarySoft else colors.primary,
                    modifier = Modifier.weight(1f),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "放行一次",
                            color = if (prompt.isKnownAd) colors.primaryDeep else colors.onPrimary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PageTranslateBar(
    state: PageTranslateState,
    applyStatusBarPadding: Boolean,
    onSelectLang: (TranslateTargetLang) -> Unit,
    onSelectMode: (PageTranslateMode) -> Unit,
    onRetry: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = KinoTheme.colors
    var langMenuOpen by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surfaceCard)
            .then(if (applyStatusBarPadding) Modifier.statusBarsPadding() else Modifier),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = KinoIcons.Translate,
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(18.dp),
            )

            Box {
                Surface(
                    onClick = { langMenuOpen = true },
                    shape = RoundedCornerShape(10.dp),
                    color = colors.surfaceSubtle,
                    border = BorderStroke(0.6.dp, colors.borderHairline),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = state.targetLang.shortLabel,
                            color = colors.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "选择目标语言",
                            tint = colors.textSecondary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
                DropdownMenu(
                    expanded = langMenuOpen,
                    onDismissRequest = { langMenuOpen = false },
                    modifier = Modifier.background(colors.surfaceCard),
                ) {
                    TranslateTargetLang.entries.forEach { lang ->
                        val selected = lang == state.targetLang
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = lang.label,
                                    color = if (selected) colors.primary else colors.textPrimary,
                                    fontSize = 13.5.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                )
                            },
                            onClick = {
                                langMenuOpen = false
                                onSelectLang(lang)
                            },
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.surfaceSubtle)
                    .padding(2.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val options = listOf(
                    PageTranslateMode.BILINGUAL to "双语",
                    PageTranslateMode.REPLACE to "译文",
                    PageTranslateMode.OFF to "原文",
                )
                options.forEach { (mode, label) ->
                    val selected = state.mode == mode
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (selected) colors.primarySoft else Color.Transparent)
                            .clickable { onSelectMode(mode) }
                            .padding(vertical = 5.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            color = if (selected) colors.primary else colors.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }

            if (state.isTranslating) {
                CircularProgressIndicator(
                    color = colors.primary,
                    strokeWidth = 1.8.dp,
                    modifier = Modifier
                        .padding(horizontal = 4.dp)
                        .size(15.dp),
                )
            } else if (state.errorMessage != null) {
                Surface(
                    onClick = onRetry,
                    shape = RoundedCornerShape(8.dp),
                    color = colors.error.copy(alpha = 0.12f),
                ) {
                    Text(
                        text = "重试",
                        color = colors.error,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                    )
                }
            }

            KinoIconButton(
                icon = KinoIcons.Close,
                contentDescription = "关闭翻译",
                tint = colors.textSecondary,
                visualSize = 30.dp,
                iconSize = 17.dp,
                onClick = onClose,
            )
        }
        KinoDivider()
    }
}

@Composable
private fun WebPageLoadingProgressBar(
    progress: Int,
    modifier: Modifier = Modifier,
) {
    val colors = KinoTheme.colors
    val targetFraction = (progress / 100f).coerceIn(0.08f, 1f)
    val animatedFraction by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing),
        label = "webLoadingProgress",
    )
    Box(
        modifier = modifier
            .height(4.dp)
            .background(colors.primary.copy(alpha = 0.22f)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(animatedFraction)
                .fillMaxHeight()
                .clip(RoundedCornerShape(topEnd = 2.dp, bottomEnd = 2.dp))
                .background(colors.primary),
        )
    }
}
