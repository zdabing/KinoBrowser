package com.zweb.browser.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.placeCursorAtEnd
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.FindInPage
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.NorthWest
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.zweb.browser.browser.AdBlockFilter
import com.zweb.browser.model.AppRoute
import com.zweb.browser.model.BookmarkItem
import com.zweb.browser.model.BrowserTab
import com.zweb.browser.model.MediaPanelPosition
import com.zweb.browser.model.OmniboxSuggestion
import com.zweb.browser.model.PendingRedirectPrompt
import com.zweb.browser.model.PrivacyShieldConfig
import com.zweb.browser.ui.theme.miuixSuccessColor
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.ProgressIndicatorDefaults
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.extra.SuperArrow
import top.yukonga.miuix.kmp.extra.SuperBottomSheet
import top.yukonga.miuix.kmp.extra.SuperDialog
import top.yukonga.miuix.kmp.extra.SuperSwitch
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.icons.basic.Search
import top.yukonga.miuix.kmp.icon.icons.useful.Cancel
import top.yukonga.miuix.kmp.icon.icons.useful.Copy
import top.yukonga.miuix.kmp.icon.icons.useful.Edit
import top.yukonga.miuix.kmp.icon.icons.useful.Paste
import top.yukonga.miuix.kmp.icon.icons.useful.Refresh
import top.yukonga.miuix.kmp.icon.icons.useful.Settings
import top.yukonga.miuix.kmp.icon.icons.useful.Share
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType

@Composable
fun BrowserScreen(
    viewModel: BrowserViewModel,
    onRequestPip: () -> Unit,
    onOpenTabsSheet: () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = MiuixTheme.colorScheme
    val successColor = miuixSuccessColor()
    val tabs by viewModel.tabs.collectAsState()
    val activeIdx by viewModel.activeTabIndex.collectAsState()
    val desktopMode by viewModel.desktopMode.collectAsState()
    val bookmarks by viewModel.bookmarks.collectAsState()
    val history by viewModel.history.collectAsState()
    val privacy by viewModel.privacyConfig.collectAsState()
    val uiToast by viewModel.uiToast.collectAsState()
    val isWebFullscreen by viewModel.isWebFullscreen.collectAsState()
    val isSeamlessFullscreen by viewModel.isSeamlessFullscreen.collectAsState()
    val liveVideoState by viewModel.liveVideoState.collectAsState()
    val enableMediaPanel by viewModel.enableMediaPanel.collectAsState()
    val mediaPanelPosition by viewModel.mediaPanelPosition.collectAsState()
    val blockedPopupUrl by viewModel.lastBlockedPopupUrl.collectAsState()
    val pendingRedirect by viewModel.pendingRedirect.collectAsState()
    val anyFullscreen = isWebFullscreen || isSeamlessFullscreen

    LaunchedEffect(uiToast) {
        uiToast?.let { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            viewModel.clearUiToast()
        }
    }

    var scrollTick by remember { mutableIntStateOf(0) }
    var isPageScrolling by remember { mutableStateOf(false) }
    LaunchedEffect(scrollTick) {
        if (scrollTick > 0) {
            isPageScrolling = true
            kotlinx.coroutines.delay(220L)
            isPageScrolling = false
        }
    }

    val tab = tabs.getOrElse(activeIdx) { tabs.first() }
    val currentHost = remember(tab.url) { AdBlockFilter.extractHost(tab.url) }

    var pullProgress by remember { mutableFloatStateOf(0f) }
    var isPullDragging by remember { mutableStateOf(false) }
    var isPullRefreshing by remember { mutableStateOf(false) }
    LaunchedEffect(tab.id, anyFullscreen) {
        pullProgress = 0f
        isPullDragging = false
        if (anyFullscreen) isPullRefreshing = false
    }
    LaunchedEffect(isPullRefreshing, tab.isLoading) {
        if (isPullRefreshing) {
            kotlinx.coroutines.delay(450L)
            if (!tab.isLoading) {
                isPullRefreshing = false
            } else {
                kotlinx.coroutines.delay(2050L)
                isPullRefreshing = false
            }
        }
    }

    val hasSniffedVideo = tab.detectedMedia.isNotEmpty() || liveVideoState.hasVideo || tab.activeVideoState.hasVideo
    val pinnedBookmarks = remember(bookmarks) {
        bookmarks.filter { it.pinnedToHome }.ifEmpty { bookmarks.take(7) }
    }

    var omniboxOpen by remember { mutableStateOf(false) }
    val showMenuSheet = remember { mutableStateOf(false) }
    val showShieldSheet = remember { mutableStateOf(false) }
    val showAddShortcutDialog = remember { mutableStateOf(false) }
    val showRedirectDialog = remember { mutableStateOf(false) }
    var latestRedirectPrompt by remember { mutableStateOf<PendingRedirectPrompt?>(null) }

    LaunchedEffect(pendingRedirect) {
        if (pendingRedirect != null) {
            latestRedirectPrompt = pendingRedirect
            showRedirectDialog.value = true
        } else {
            showRedirectDialog.value = false
        }
    }

    var findBarOpen by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }

    BackHandler(
        enabled = (omniboxOpen || findBarOpen) &&
            !showMenuSheet.value &&
            !showShieldSheet.value &&
            !showAddShortcutDialog.value &&
            !showRedirectDialog.value,
    ) {
        when {
            omniboxOpen -> omniboxOpen = false
            findBarOpen -> {
                findBarOpen = false
                findQuery = ""
                viewModel.clearFindInPage()
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(colorScheme.surface)) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 1. Top Address Bar on web pages
            if (!anyFullscreen && tab.url != "about:blank") {
                val isSiteShieldActive = privacy.adBlockEnabled && !AdBlockFilter.isHostInExemptList(currentHost, privacy.adExemptHosts)
                CocCocTopAddressBar(
                    url = tab.url,
                    isLoading = tab.isLoading,
                    blockedCount = tab.pageBlockedAdsCount,
                    shieldActive = isSiteShieldActive,
                    onOpenShield = { showShieldSheet.value = true },
                    onOpenOmnibox = { omniboxOpen = true },
                    onReload = { viewModel.reloadCurrentTab() },
                )
            }

            // 2. Main Web Content or Start Home Page
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                val contentHeightDp = maxHeight

                if (tab.url == "about:blank") {
                    StartHomePage(
                        pinnedBookmarks = pinnedBookmarks,
                        privacy = privacy,
                        onSearchClick = { omniboxOpen = true },
                        onOpenUrl = { viewModel.navigateTo(it) },
                        onOpenPrivacy = { viewModel.navigateRoute(AppRoute.PRIVACY) },
                        onOpenSettings = { viewModel.navigateRoute(AppRoute.SETTINGS) },
                        onAddShortcut = { showAddShortcutDialog.value = true },
                    )
                } else {
                    Box(modifier = Modifier.fillMaxSize()) {
                        key(tab.id) {
                            AndroidView(
                                modifier = Modifier.fillMaxSize(),
                                factory = { ctx ->
                                    viewModel.createBrowserSurfaceView(
                                        context = ctx,
                                        tab = tab,
                                        onScrollDelta = { scrollTick++ },
                                        onPullProgress = { prog, dragging ->
                                            if (!anyFullscreen && !isPullRefreshing && tab.url != "about:blank") {
                                                pullProgress = prog
                                                isPullDragging = dragging
                                            }
                                        },
                                        onPullRefreshTriggered = {
                                            if (!anyFullscreen && !isPullRefreshing && tab.url != "about:blank") {
                                                pullProgress = 0f
                                                isPullDragging = false
                                                isPullRefreshing = true
                                                viewModel.reloadCurrentTab()
                                            }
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

                        // Pull-to-refresh circular indicator
                        val showPullIndicator = !anyFullscreen && (pullProgress > 0.04f || isPullRefreshing)
                        val pullIndicatorY by animateDpAsState(
                            targetValue = when {
                                isPullRefreshing -> 20.dp
                                isPullDragging -> (-36f + pullProgress.coerceIn(0f, 1.32f) * 76f).dp
                                else -> (-48).dp
                            },
                            label = "pull_refresh_y",
                        )
                        if (showPullIndicator) {
                            val readyToRelease = pullProgress >= 1.0f
                            Surface(
                                shape = CircleShape,
                                color = colorScheme.surfaceContainer,
                                shadowElevation = 6.dp,
                                border = BorderStroke(
                                    1.dp,
                                    if (!isPullRefreshing && readyToRelease) colorScheme.primary else colorScheme.dividerLine,
                                ),
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .offset(y = pullIndicatorY)
                                    .size(42.dp)
                                    .scale(if (!isPullRefreshing && readyToRelease) 1.1f else 1f)
                                    .alpha(if (isPullRefreshing) 1f else (pullProgress * 1.4f).coerceIn(0f, 1f)),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    if (isPullRefreshing) {
                                        CircularProgressIndicator(
                                            size = 20.dp,
                                            strokeWidth = 2.4.dp,
                                            colors = ProgressIndicatorDefaults.progressIndicatorColors(
                                                foregroundColor = colorScheme.primary,
                                            ),
                                        )
                                    } else {
                                        Icon(
                                            imageVector = MiuixIcons.Useful.Refresh,
                                            contentDescription = "下拉刷新",
                                            tint = if (readyToRelease) colorScheme.primary else colorScheme.onSurfaceVariantActions,
                                            modifier = Modifier
                                                .size(20.dp)
                                                .rotate(pullProgress * 270f),
                                        )
                                    }
                                }
                            }
                        }

                        if (tab.isLoading && tab.progress in 1..99) {
                            LinearProgressIndicator(
                                progress = tab.progress / 100f,
                                height = 2.5.dp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .align(Alignment.TopCenter),
                            )
                        }

                        // Find-in-page bar
                        androidx.compose.animation.AnimatedVisibility(
                            visible = findBarOpen,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(10.dp),
                            enter = fadeIn(),
                            exit = fadeOut(),
                        ) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = colorScheme.surfaceContainer,
                                shadowElevation = 6.dp,
                                border = BorderStroke(0.6.dp, colorScheme.dividerLine),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    TextField(
                                        value = findQuery,
                                        onValueChange = {
                                            findQuery = it
                                            viewModel.findInPage(it)
                                        },
                                        label = "页内查找关键词",
                                        useLabelAsPlaceholder = true,
                                        singleLine = true,
                                        modifier = Modifier.weight(1f),
                                    )
                                    IconButton(onClick = {
                                        findBarOpen = false
                                        findQuery = ""
                                        viewModel.clearFindInPage()
                                    }) {
                                        Icon(
                                            imageVector = MiuixIcons.Useful.Cancel,
                                            contentDescription = "关闭查找",
                                            tint = colorScheme.onSurface,
                                        )
                                    }
                                }
                            }
                        }

                        // Compact Video Floating Capsule
                        val videoBottomDp = if (liveVideoState.rectBottom != 0) liveVideoState.rectBottom else tab.activeVideoState.rectBottom
                        val canAnchorBelowVideo = mediaPanelPosition == MediaPanelPosition.VIDEO_BOTTOM_RIGHT &&
                            videoBottomDp > 40 &&
                            (videoBottomDp + 52) < contentHeightDp.value
                        val pillMod = if (canAnchorBelowVideo) {
                            val targetY = (videoBottomDp.dp + 6.dp)
                                .coerceIn(8.dp, (contentHeightDp - 48.dp).coerceAtLeast(8.dp))
                            Modifier
                                .align(Alignment.TopEnd)
                                .offset(y = targetY)
                                .padding(end = 10.dp)
                        } else {
                            Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 12.dp, bottom = 12.dp)
                        }
                        androidx.compose.animation.AnimatedVisibility(
                            visible = !anyFullscreen && enableMediaPanel && hasSniffedVideo && (!isPageScrolling || !canAnchorBelowVideo),
                            modifier = pillMod,
                            enter = fadeIn(tween(140)),
                            exit = fadeOut(tween(80)),
                        ) {
                            CompactVideoFloatingPill(
                                onDownload = { viewModel.openDownloaderSheet() },
                                onPip = {
                                    if (viewModel.openCinemaPlayer()) {
                                        onRequestPip()
                                    }
                                },
                                onFullscreenTakeover = { viewModel.enterSeamlessFullscreen() },
                            )
                        }

                        // Blocked popup/redirect notice banner
                        androidx.compose.animation.AnimatedVisibility(
                            visible = !anyFullscreen && blockedPopupUrl != null,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            enter = fadeIn(),
                            exit = fadeOut(),
                        ) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = colorScheme.surfaceContainer,
                                shadowElevation = 6.dp,
                                border = BorderStroke(0.6.dp, colorScheme.dividerLine),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(Icons.Rounded.Shield, contentDescription = null, tint = successColor, modifier = Modifier.size(16.dp))
                                    val blockedHost = AdBlockFilter.extractHost(blockedPopupUrl).ifBlank { "外部页面" }
                                    Text(
                                        text = "已拦截跳转 · $blockedHost",
                                        color = colorScheme.onSurface,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    Text(
                                        text = "仍要访问",
                                        color = colorScheme.primary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.clickable { viewModel.allowBlockedPopup() },
                                    )
                                    Icon(
                                        imageVector = MiuixIcons.Useful.Cancel,
                                        contentDescription = "关闭提示",
                                        tint = colorScheme.onSurfaceVariantActions,
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clickable { viewModel.dismissBlockedPopup() },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 3. Bottom Navigation Bar
            if (!anyFullscreen) {
                CocCocBottomNavBar(
                    tab = tab,
                    tabCount = tabs.size,
                    onBack = {
                        if (tab.canGoBack) viewModel.goBack() else if (tab.url != "about:blank") viewModel.goHome()
                    },
                    onForward = { viewModel.goForward() },
                    onCenterClick = {
                        if (tab.url == "about:blank") omniboxOpen = true else viewModel.goHome()
                    },
                    onOpenTabs = onOpenTabsSheet,
                    onOpenMenu = { showMenuSheet.value = true },
                )
            }
        }

        // Seamless Cinema HUD Overlay
        if (isSeamlessFullscreen) {
            SeamlessFullscreenHost(
                viewModel = viewModel,
                fallbackTitle = tab.title,
                onRequestPip = onRequestPip,
            )
        }

        // Full-screen Omnibox (Cốc Cốc layout + Miuix tokens)
        if (omniboxOpen) {
            val clipboardText = remember(omniboxOpen) {
                runCatching {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
                }.getOrDefault("")
            }
            FullScreenOmnibox(
                initialUrl = if (tab.url == "about:blank") "" else tab.url,
                initialTitle = if (tab.url == "about:blank") "" else tab.title,
                pinnedBookmarks = pinnedBookmarks,
                clipboardText = clipboardText,
                recentHistory = history.take(6),
                suggestProvider = { q -> viewModel.suggestOmnibox(q) },
                onCopyCurrent = {
                    if (tab.url.isNotBlank() && tab.url != "about:blank") {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("url", tab.url))
                        Toast.makeText(context, "已复制链接", Toast.LENGTH_SHORT).show()
                    }
                    omniboxOpen = false
                },
                onShareCurrent = {
                    if (tab.url.isNotBlank() && tab.url != "about:blank") {
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, tab.title)
                            putExtra(Intent.EXTRA_TEXT, tab.url)
                        }
                        context.startActivity(Intent.createChooser(shareIntent, "分享网页"))
                    }
                    omniboxOpen = false
                },
                onDismiss = { omniboxOpen = false },
                onNavigate = { target ->
                    omniboxOpen = false
                    viewModel.navigateTo(target)
                },
            )
        }
    }

    // Miuix Bottom Sheets & Dialogs (always composed so MiuixPopupHost animates smoothly)
    SiteShieldSheet(
        show = showShieldSheet,
        host = currentHost.ifBlank { tab.url },
        pageBlockedCount = tab.pageBlockedAdsCount,
        totalBlockedAds = privacy.blockedAdsCount,
        totalBlockedPopups = privacy.blockedPopupsCount,
        adEnabledForSite = privacy.adBlockEnabled && !AdBlockFilter.isHostInExemptList(currentHost, privacy.adExemptHosts),
        popupEnabledForSite = privacy.popupBlockerEnabled && !AdBlockFilter.isHostInExemptList(currentHost, privacy.popupExemptHosts),
        onDismiss = { showShieldSheet.value = false },
        onToggleSiteAdBlock = {
            if (currentHost.isNotBlank()) viewModel.toggleAdExemptHost(currentHost)
        },
        onToggleSitePopupBlock = {
            if (currentHost.isNotBlank()) viewModel.togglePopupExemptHost(currentHost)
        },
        onOpenAdblockSettings = {
            showShieldSheet.value = false
            viewModel.navigateRoute(AppRoute.SETTINGS)
        },
    )

    CocCocMenuSheet(
        show = showMenuSheet,
        tab = tab,
        desktopMode = desktopMode,
        isBookmarked = viewModel.isCurrentUrlBookmarked(),
        onDismiss = { showMenuSheet.value = false },
        onOpenHistory = {
            showMenuSheet.value = false
            viewModel.navigateRoute(AppRoute.HISTORY)
        },
        onOpenDownloads = {
            showMenuSheet.value = false
            viewModel.navigateRoute(AppRoute.DOWNLOADS)
        },
        onOpenBookmarks = {
            showMenuSheet.value = false
            viewModel.navigateRoute(AppRoute.BOOKMARKS)
        },
        onClearHistory = {
            showMenuSheet.value = false
            viewModel.clearBrowsingData(clearHistory = true, clearCookies = false, clearCache = false)
            Toast.makeText(context, "已清除浏览历史", Toast.LENGTH_SHORT).show()
        },
        onOpenPrivacy = {
            showMenuSheet.value = false
            viewModel.navigateRoute(AppRoute.PRIVACY)
        },
        onNewTab = {
            showMenuSheet.value = false
            viewModel.addTab(isIncognito = false)
        },
        onNewIncognitoTab = {
            showMenuSheet.value = false
            viewModel.addTab(isIncognito = true)
        },
        onToggleBookmark = {
            showMenuSheet.value = false
            val added = viewModel.toggleCurrentBookmark()
            Toast.makeText(context, if (added) "已加入书签" else "已移出书签", Toast.LENGTH_SHORT).show()
        },
        onOpenExtensions = {
            showMenuSheet.value = false
            viewModel.navigateRoute(AppRoute.EXTENSIONS)
        },
        onToggleDesktop = {
            showMenuSheet.value = false
            viewModel.toggleDesktopMode()
        },
        onFindInPage = {
            showMenuSheet.value = false
            findBarOpen = true
        },
        onCopyUrl = {
            showMenuSheet.value = false
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("url", tab.url))
            Toast.makeText(context, "已复制链接", Toast.LENGTH_SHORT).show()
        },
        onShareUrl = {
            showMenuSheet.value = false
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, tab.title)
                putExtra(Intent.EXTRA_TEXT, tab.url)
            }
            context.startActivity(Intent.createChooser(shareIntent, "分享网页"))
        },
        onOpenSettings = {
            showMenuSheet.value = false
            viewModel.navigateRoute(AppRoute.SETTINGS)
        },
    )

    AddShortcutDialog(
        show = showAddShortcutDialog,
        onDismiss = { showAddShortcutDialog.value = false },
        onAdd = { title, url ->
            showAddShortcutDialog.value = false
            viewModel.addCustomShortcut(title, url)
        },
    )

    latestRedirectPrompt?.let { prompt ->
        ExternalRedirectConfirmDialog(
            show = showRedirectDialog,
            prompt = prompt,
            onStay = {
                showRedirectDialog.value = false
                viewModel.dismissPendingRedirect()
            },
            onAllowOnce = {
                showRedirectDialog.value = false
                viewModel.allowPendingRedirectOnce()
            },
            onAlwaysAllowSite = {
                showRedirectDialog.value = false
                viewModel.alwaysAllowSiteRedirects()
            },
        )
    }
}

@Composable
private fun SeamlessFullscreenHost(
    viewModel: BrowserViewModel,
    fallbackTitle: String,
    onRequestPip: () -> Unit,
) {
    val liveVideo by viewModel.liveVideoState.collectAsState()
    val swipeEnabled by viewModel.swipeGesturesEnabled.collectAsState()
    val longPressSpd by viewModel.longPressSpeed.collectAsState()
    SeamlessVideoOverlay(
        videoState = liveVideo,
        fallbackTitle = fallbackTitle,
        swipeGestureEnabled = swipeEnabled,
        longPressSpeed = longPressSpd,
        onExit = { viewModel.exitSeamlessFullscreen() },
        onTogglePlay = { viewModel.seamlessTogglePlay() },
        onSeekTo = { viewModel.seamlessSeekTo(it) },
        onSeekBy = { viewModel.seamlessSeekBy(it) },
        onSetSpeed = { viewModel.seamlessSetSpeed(it) },
        onSetAspect = { viewModel.seamlessSetAspect(it) },
        onSetLoop = { viewModel.seamlessSetLoop(it) },
        onDownload = { viewModel.openDownloaderSheet() },
        onBackgroundAudio = {
            viewModel.exitSeamlessFullscreen()
            viewModel.openCinemaPlayer(backgroundAudioOnly = true)
        },
        onPip = {
            viewModel.exitSeamlessFullscreen()
            if (viewModel.openCinemaPlayer()) {
                onRequestPip()
            }
        },
        onSwitchToExoPlayer = { viewModel.switchSeamlessToExoPlayer() },
    )
}

@Composable
private fun CocCocTopAddressBar(
    url: String,
    isLoading: Boolean,
    blockedCount: Int,
    shieldActive: Boolean,
    onOpenShield: () -> Unit,
    onOpenOmnibox: () -> Unit,
    onReload: () -> Unit,
) {
    val colorScheme = MiuixTheme.colorScheme
    val successColor = miuixSuccessColor()
    val hostText = remember(url) { Uri.parse(url).host?.removePrefix("www.") ?: url }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colorScheme.surface)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // Left Adblock Shield badge
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(onClick = onOpenShield)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Shield,
                    contentDescription = "广告拦截状态",
                    tint = if (shieldActive) successColor else colorScheme.onSurfaceVariantActions,
                    modifier = Modifier.size(20.dp),
                )
                if (blockedCount > 0) {
                    Spacer(modifier = Modifier.width(3.dp))
                    Text(
                        text = blockedCount.toString(),
                        color = successColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            // Address capsule
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(38.dp)
                    .clip(RoundedCornerShape(19.dp))
                    .background(colorScheme.surfaceContainer)
                    .border(0.6.dp, colorScheme.dividerLine, RoundedCornerShape(19.dp))
                    .clickable(onClick = onOpenOmnibox)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = null,
                    tint = if (url.startsWith("https://")) successColor else colorScheme.onSurfaceVariantActions,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = hostText,
                    color = colorScheme.onSurface,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            IconButton(
                onClick = onReload,
                minWidth = 38.dp,
                minHeight = 38.dp,
            ) {
                Icon(
                    imageVector = if (isLoading) MiuixIcons.Useful.Cancel else MiuixIcons.Useful.Refresh,
                    contentDescription = "刷新",
                    tint = colorScheme.onSurface,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = colorScheme.dividerLine)
    }
}

@Composable
private fun CocCocBottomNavBar(
    tab: BrowserTab,
    tabCount: Int,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onCenterClick: () -> Unit,
    onOpenTabs: () -> Unit,
    onOpenMenu: () -> Unit,
) {
    val colorScheme = MiuixTheme.colorScheme
    val canBack = tab.canGoBack || tab.url != "about:blank"

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colorScheme.surface)
            .navigationBarsPadding(),
    ) {
        HorizontalDivider(thickness = 0.5.dp, color = colorScheme.dividerLine)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceAround,
        ) {
            IconButton(onClick = onBack, enabled = canBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "后退",
                    tint = if (canBack) colorScheme.onSurface else colorScheme.onSurfaceVariantActions.copy(alpha = 0.35f),
                )
            }

            IconButton(onClick = onForward, enabled = tab.canGoForward) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                    contentDescription = "前进",
                    tint = if (tab.canGoForward) colorScheme.onSurface else colorScheme.onSurfaceVariantActions.copy(alpha = 0.35f),
                )
            }

            Box(
                modifier = Modifier
                    .width(58.dp)
                    .height(36.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(colorScheme.secondaryContainer)
                    .clickable(onClick = onCenterClick),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (tab.url == "about:blank") MiuixIcons.Basic.Search else Icons.Rounded.Home,
                    contentDescription = if (tab.url == "about:blank") "搜索" else "主页",
                    tint = colorScheme.onSurface,
                    modifier = Modifier.size(20.dp),
                )
            }

            IconButton(onClick = onOpenTabs) {
                Box(
                    modifier = Modifier
                        .size(23.dp)
                        .border(1.8.dp, colorScheme.onSurface, RoundedCornerShape(6.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = tabCount.toString(),
                        color = colorScheme.onSurface,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            IconButton(onClick = onOpenMenu) {
                Icon(Icons.Rounded.Menu, contentDescription = "菜单", tint = colorScheme.onSurface)
            }
        }
    }
}

@Composable
private fun StartHomePage(
    pinnedBookmarks: List<BookmarkItem>,
    privacy: PrivacyShieldConfig,
    onSearchClick: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenPrivacy: () -> Unit,
    onOpenSettings: () -> Unit,
    onAddShortcut: () -> Unit,
) {
    val colorScheme = MiuixTheme.colorScheme
    val successColor = miuixSuccessColor()
    val totalBlocked = privacy.blockedAdsCount + privacy.blockedPopupsCount

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colorScheme.surface)
            .statusBarsPadding()
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = colorScheme.surfaceContainer,
                border = BorderStroke(0.6.dp, colorScheme.dividerLine),
                onClick = onOpenPrivacy,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Rounded.Shield, contentDescription = null, tint = successColor, modifier = Modifier.size(16.dp))
                    Text("已拦截 $totalBlocked", color = colorScheme.onSurface, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            IconButton(onClick = onOpenSettings) {
                Icon(MiuixIcons.Useful.Settings, contentDescription = "设置", tint = colorScheme.onSurfaceVariantActions)
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = "KinoBrowser",
            color = colorScheme.onSurface,
            style = MiuixTheme.textStyles.title1,
            fontSize = 32.sp,
            fontWeight = FontWeight.Bold,
        )

        // Prominent HyperOS search pill
        Card(
            modifier = Modifier.fillMaxWidth(),
            cornerRadius = 26.dp,
            insideMargin = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
            pressFeedbackType = PressFeedbackType.Sink,
            onClick = onSearchClick,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(MiuixIcons.Basic.Search, contentDescription = null, tint = colorScheme.primary, modifier = Modifier.size(20.dp))
                Text(
                    text = "搜索或输入网址",
                    color = colorScheme.onSurfaceVariantSummary,
                    fontSize = 15.sp,
                )
            }
        }

        // 4-Column Speed Dial Grid
        LazyVerticalGrid(
            columns = GridCells.Fixed(4),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = PaddingValues(top = 6.dp),
        ) {
            items(pinnedBookmarks, key = { it.id }) { site ->
                Column(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onOpenUrl(site.url) }
                        .padding(vertical = 6.dp, horizontal = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Card(
                        cornerRadius = 16.dp,
                        insideMargin = PaddingValues(0.dp),
                        modifier = Modifier.size(54.dp),
                    ) {
                        SiteFavicon(
                            url = site.url,
                            title = site.title,
                            size = 54.dp,
                            cornerRadius = 16.dp,
                            iconPadding = 10.dp,
                            showContainer = false,
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = site.title,
                        color = colorScheme.onSurface,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            item {
                Column(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(onClick = onAddShortcut)
                        .padding(vertical = 6.dp, horizontal = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Card(
                        cornerRadius = 16.dp,
                        insideMargin = PaddingValues(0.dp),
                        modifier = Modifier.size(54.dp),
                    ) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.Add, contentDescription = "添加捷径", tint = colorScheme.onSurfaceVariantActions)
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text("添加", color = colorScheme.onSurfaceVariantSummary, fontSize = 12.sp, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun CompactVideoFloatingPill(
    modifier: Modifier = Modifier,
    onDownload: () -> Unit,
    onPip: () -> Unit,
    onFullscreenTakeover: () -> Unit,
) {
    val colorScheme = MiuixTheme.colorScheme
    Surface(
        modifier = modifier.height(38.dp),
        shape = RoundedCornerShape(19.dp),
        color = colorScheme.primary,
        shadowElevation = 6.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            IconButton(onClick = onDownload, minWidth = 34.dp, minHeight = 34.dp) {
                Icon(Icons.Rounded.Download, contentDescription = "下载视频", tint = colorScheme.onPrimary, modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = onPip, minWidth = 34.dp, minHeight = 34.dp) {
                Icon(Icons.Rounded.PictureInPictureAlt, contentDescription = "画中画", tint = colorScheme.onPrimary, modifier = Modifier.size(17.dp))
            }
            IconButton(onClick = onFullscreenTakeover, minWidth = 34.dp, minHeight = 34.dp) {
                Icon(Icons.Rounded.Fullscreen, contentDescription = "影院全屏", tint = colorScheme.onPrimary, modifier = Modifier.size(19.dp))
            }
        }
    }
}

@Composable
private fun SiteShieldSheet(
    show: MutableState<Boolean>,
    host: String,
    pageBlockedCount: Int,
    totalBlockedAds: Long,
    totalBlockedPopups: Long,
    adEnabledForSite: Boolean,
    popupEnabledForSite: Boolean,
    onDismiss: () -> Unit,
    onToggleSiteAdBlock: () -> Unit,
    onToggleSitePopupBlock: () -> Unit,
    onOpenAdblockSettings: () -> Unit,
) {
    val colorScheme = MiuixTheme.colorScheme
    val successColor = miuixSuccessColor()

    SuperBottomSheet(
        show = show,
        title = "站点防护盾",
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                insideMargin = PaddingValues(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Shield,
                        contentDescription = null,
                        tint = if (adEnabledForSite) successColor else colorScheme.onSurfaceVariantActions,
                        modifier = Modifier.size(28.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = host.ifBlank { "当前网页" },
                            color = colorScheme.onSurface,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "本页已拦截 $pageBlockedCount 项 · 累计拦截广告 $totalBlockedAds / 弹窗 $totalBlockedPopups",
                            color = colorScheme.onSurfaceVariantSummary,
                            fontSize = 12.sp,
                        )
                    }
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                SuperSwitch(
                    checked = adEnabledForSite,
                    onCheckedChange = { onToggleSiteAdBlock() },
                    title = "本站点广告拦截",
                    summary = if (adEnabledForSite) "已开启（隐藏横幅与跟踪器，保护视频流）" else "已为该网站加入白名单",
                )
                HorizontalDivider(color = colorScheme.dividerLine, modifier = Modifier.padding(horizontal = 16.dp))
                SuperSwitch(
                    checked = popupEnabledForSite,
                    onCheckedChange = { onToggleSitePopupBlock() },
                    title = "本站点弹窗与恶意跳转拦截",
                    summary = "阻止非预期跳转、下载引导及新窗口广告",
                )
                HorizontalDivider(color = colorScheme.dividerLine, modifier = Modifier.padding(horizontal = 16.dp))
                SuperArrow(
                    title = "全局广告过滤与订阅规则设置",
                    onClick = onOpenAdblockSettings,
                )
            }
        }
    }
}

@Composable
private fun CocCocMenuSheet(
    show: MutableState<Boolean>,
    tab: BrowserTab,
    desktopMode: Boolean,
    isBookmarked: Boolean,
    onDismiss: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenBookmarks: () -> Unit,
    onClearHistory: () -> Unit,
    onOpenPrivacy: () -> Unit,
    onNewTab: () -> Unit,
    onNewIncognitoTab: () -> Unit,
    onToggleBookmark: () -> Unit,
    onOpenExtensions: () -> Unit,
    onToggleDesktop: () -> Unit,
    onFindInPage: () -> Unit,
    onCopyUrl: () -> Unit,
    onShareUrl: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val colorScheme = MiuixTheme.colorScheme
    val successColor = miuixSuccessColor()

    SuperBottomSheet(
        show = show,
        title = "浏览器菜单",
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Quick utility icon strip
            Card(
                modifier = Modifier.fillMaxWidth(),
                insideMargin = PaddingValues(vertical = 8.dp, horizontal = 6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    MenuQuickTile(Icons.Rounded.History, "历史", colorScheme.onSurface, onOpenHistory, Modifier.weight(1f))
                    MenuQuickTile(Icons.Rounded.Download, "下载", colorScheme.primary, onOpenDownloads, Modifier.weight(1f))
                    MenuQuickTile(Icons.Rounded.Bookmarks, "书签", colorScheme.primary, onOpenBookmarks, Modifier.weight(1f))
                    MenuQuickTile(Icons.Rounded.DeleteSweep, "清记录", colorScheme.onSurface, onClearHistory, Modifier.weight(1f))
                    MenuQuickTile(Icons.Rounded.Shield, "隐私盾", successColor, onOpenPrivacy, Modifier.weight(1f))
                }
            }

            // 2x2 quick action cards
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Card(
                    modifier = Modifier.weight(1f),
                    insideMargin = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    pressFeedbackType = PressFeedbackType.Sink,
                    onClick = onNewTab,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.Add, null, tint = colorScheme.onSurface, modifier = Modifier.size(18.dp))
                        Text("新标签页", color = colorScheme.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                }
                Card(
                    modifier = Modifier.weight(1f),
                    insideMargin = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    pressFeedbackType = PressFeedbackType.Sink,
                    onClick = onNewIncognitoTab,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.VisibilityOff, null, tint = colorScheme.onSurface, modifier = Modifier.size(18.dp))
                        Text("无痕标签", color = colorScheme.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Card(
                    modifier = Modifier.weight(1f),
                    insideMargin = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    pressFeedbackType = PressFeedbackType.Sink,
                    onClick = onToggleBookmark,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(
                            imageVector = if (isBookmarked) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                            contentDescription = null,
                            tint = colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(if (isBookmarked) "已收藏" else "收藏本页", color = colorScheme.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                }
                Card(
                    modifier = Modifier.weight(1f),
                    insideMargin = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    pressFeedbackType = PressFeedbackType.Sink,
                    onClick = onOpenExtensions,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.Extension, null, tint = colorScheme.primary, modifier = Modifier.size(18.dp))
                        Text("扩展插件", color = colorScheme.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }

            // Grouped page tools + settings
            Card(modifier = Modifier.fillMaxWidth()) {
                if (tab.url != "about:blank") {
                    SuperSwitch(
                        checked = desktopMode,
                        onCheckedChange = { onToggleDesktop() },
                        title = "电脑版网页",
                        leftAction = {
                            Icon(
                                imageVector = Icons.Rounded.DesktopWindows,
                                contentDescription = null,
                                tint = colorScheme.onSurface,
                                modifier = Modifier.padding(end = 12.dp).size(20.dp),
                            )
                        },
                    )
                    HorizontalDivider(color = colorScheme.dividerLine, modifier = Modifier.padding(horizontal = 16.dp))
                    SuperArrow(
                        title = "页内查找",
                        leftAction = {
                            Icon(
                                imageVector = Icons.Rounded.FindInPage,
                                contentDescription = null,
                                tint = colorScheme.onSurface,
                                modifier = Modifier.padding(end = 12.dp).size(20.dp),
                            )
                        },
                        onClick = onFindInPage,
                    )
                    HorizontalDivider(color = colorScheme.dividerLine, modifier = Modifier.padding(horizontal = 16.dp))
                    SuperArrow(
                        title = "复制链接",
                        leftAction = {
                            Icon(
                                imageVector = MiuixIcons.Useful.Copy,
                                contentDescription = null,
                                tint = colorScheme.onSurface,
                                modifier = Modifier.padding(end = 12.dp).size(20.dp),
                            )
                        },
                        onClick = onCopyUrl,
                    )
                    HorizontalDivider(color = colorScheme.dividerLine, modifier = Modifier.padding(horizontal = 16.dp))
                    SuperArrow(
                        title = "分享网页",
                        leftAction = {
                            Icon(
                                imageVector = MiuixIcons.Useful.Share,
                                contentDescription = null,
                                tint = colorScheme.onSurface,
                                modifier = Modifier.padding(end = 12.dp).size(20.dp),
                            )
                        },
                        onClick = onShareUrl,
                    )
                    HorizontalDivider(color = colorScheme.dividerLine, modifier = Modifier.padding(horizontal = 16.dp))
                }
                SuperArrow(
                    title = "设置",
                    leftAction = {
                        Icon(
                            imageVector = MiuixIcons.Useful.Settings,
                            contentDescription = null,
                            tint = colorScheme.onSurface,
                            modifier = Modifier.padding(end = 12.dp).size(20.dp),
                        )
                    },
                    onClick = onOpenSettings,
                )
            }
        }
    }
}

@Composable
private fun MenuQuickTile(
    icon: ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MiuixTheme.colorScheme
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(22.dp))
        Spacer(modifier = Modifier.height(4.dp))
        Text(label, color = colorScheme.onSurface, fontSize = 11.sp, maxLines = 1)
    }
}

@Composable
internal fun SiteFavicon(
    url: String,
    title: String,
    size: Dp,
    cornerRadius: Dp,
    iconPadding: Dp = 8.dp,
    showContainer: Boolean = true,
) {
    val colorScheme = MiuixTheme.colorScheme
    val context = LocalContext.current
    val uri = remember(url) { runCatching { Uri.parse(url) }.getOrNull() }
    val host = uri?.host.orEmpty()
    val scheme = uri?.scheme?.takeIf { it == "http" || it == "https" } ?: "https"
    val faviconUrl = remember(host, scheme) {
        if (host.isNotBlank()) "$scheme://$host/favicon.ico" else null
    }
    val initial = remember(title, host) {
        title.trim().firstOrNull()?.uppercaseChar()?.toString()
            ?: host.removePrefix("www.").firstOrNull()?.uppercaseChar()?.toString()
            ?: "W"
    }
    var loaded by remember(faviconUrl) { mutableStateOf(false) }
    var loadFailed by remember(faviconUrl) { mutableStateOf(false) }

    val shape = RoundedCornerShape(cornerRadius)
    val baseModifier = Modifier
        .size(size)
        .clip(shape)
        .then(
            if (showContainer) {
                Modifier
                    .background(colorScheme.surfaceContainer)
                    .border(0.6.dp, colorScheme.dividerLine, shape)
            } else {
                Modifier
            }
        )

    Box(
        modifier = baseModifier,
        contentAlignment = Alignment.Center,
    ) {
        if (!loaded || loadFailed || faviconUrl == null) {
            Text(
                text = initial,
                color = colorScheme.primary,
                fontSize = (size.value * 0.4f).sp,
                fontWeight = FontWeight.Bold,
            )
        }
        if (faviconUrl != null && !loadFailed) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(faviconUrl)
                    .crossfade(true)
                    .build(),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                onSuccess = { loaded = true },
                onError = { loadFailed = true },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(iconPadding),
            )
        }
    }
}

@Composable
private fun FullScreenOmnibox(
    initialUrl: String,
    initialTitle: String,
    pinnedBookmarks: List<BookmarkItem>,
    clipboardText: String,
    recentHistory: List<com.zweb.browser.model.HistoryEntry>,
    suggestProvider: (String) -> List<OmniboxSuggestion>,
    onCopyCurrent: () -> Unit,
    onShareCurrent: () -> Unit,
    onDismiss: () -> Unit,
    onNavigate: (String) -> Unit,
) {
    val colorScheme = MiuixTheme.colorScheme
    val successColor = miuixSuccessColor()
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val textFieldState = rememberTextFieldState(initialText = "")
    val urlScrollState = rememberScrollState()
    var editScrollNonce by remember { mutableIntStateOf(0) }
    val query = textFieldState.text.toString()
    val suggestions = remember(query) { if (query.isBlank()) emptyList() else suggestProvider(query) }
    val currentHost = remember(initialUrl) {
        runCatching { Uri.parse(initialUrl).host?.removePrefix("www.") }.getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: initialUrl
    }

    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(60L)
        focusRequester.requestFocus()
        keyboardController?.show()
    }

    LaunchedEffect(editScrollNonce) {
        if (editScrollNonce > 0) {
            kotlinx.coroutines.delay(40L)
            textFieldState.edit { placeCursorAtEnd() }
            urlScrollState.scrollTo(urlScrollState.maxValue)
            focusRequester.requestFocus()
            keyboardController?.show()
        }
    }

    val fillUrlForEdit: (String) -> Unit = { targetUrl ->
        textFieldState.edit {
            replace(0, length, targetUrl)
            placeCursorAtEnd()
        }
        editScrollNonce++
        focusRequester.requestFocus()
        keyboardController?.show()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colorScheme.surface)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Section 1: Top Pill Search Bar (Miuix Card + single-line BasicTextField)
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .border(0.6.dp, colorScheme.dividerLine, RoundedCornerShape(26.dp)),
            cornerRadius = 26.dp,
            insideMargin = PaddingValues(0.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .padding(start = 16.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = MiuixIcons.Basic.Search,
                    contentDescription = null,
                    tint = colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.width(12.dp))
                BasicTextField(
                    state = textFieldState,
                    lineLimits = TextFieldLineLimits.SingleLine,
                    scrollState = urlScrollState,
                    textStyle = TextStyle(
                        color = colorScheme.onSurface,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Normal,
                    ),
                    cursorBrush = SolidColor(colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    onKeyboardAction = {
                        val trimmed = textFieldState.text.toString().trim()
                        if (trimmed.isNotEmpty()) {
                            keyboardController?.hide()
                            onNavigate(trimmed)
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(focusRequester),
                    decorator = { innerTextField ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (query.isEmpty()) {
                                Text(
                                    text = "在 KinoBrowser 中搜索或输入网址",
                                    color = colorScheme.onSurfaceVariantSummary,
                                    fontSize = 15.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            innerTextField()
                        }
                    },
                )
                if (query.isNotEmpty()) {
                    IconButton(
                        onClick = {
                            textFieldState.clearText()
                            focusRequester.requestFocus()
                            keyboardController?.show()
                        },
                        minWidth = 36.dp,
                        minHeight = 36.dp,
                    ) {
                        Icon(
                            imageVector = MiuixIcons.Useful.Cancel,
                            contentDescription = "清空",
                            tint = colorScheme.onSurfaceVariantActions,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.width(8.dp))
                }
            }
        }

        // Section 2: Current Page Action Card (favicon + title + domain + Share/Copy/Edit)
        if (initialUrl.isNotBlank() && query.isEmpty()) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(0.6.dp, colorScheme.dividerLine, RoundedCornerShape(22.dp)),
                cornerRadius = 22.dp,
                insideMargin = PaddingValues(start = 14.dp, end = 6.dp, top = 11.dp, bottom = 11.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                keyboardController?.hide()
                                onDismiss()
                            }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SiteFavicon(
                            url = initialUrl,
                            title = initialTitle,
                            size = 38.dp,
                            cornerRadius = 10.dp,
                            iconPadding = 5.dp,
                            showContainer = false,
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = initialTitle.ifBlank { currentHost },
                                color = colorScheme.onSurface,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = currentHost,
                                color = successColor,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    IconButton(
                        onClick = {
                            keyboardController?.hide()
                            onShareCurrent()
                        },
                        minWidth = 38.dp,
                        minHeight = 38.dp,
                    ) {
                        Icon(
                            imageVector = MiuixIcons.Useful.Share,
                            contentDescription = "分享链接",
                            tint = colorScheme.onSurface,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    IconButton(
                        onClick = {
                            keyboardController?.hide()
                            onCopyCurrent()
                        },
                        minWidth = 38.dp,
                        minHeight = 38.dp,
                    ) {
                        Icon(
                            imageVector = MiuixIcons.Useful.Copy,
                            contentDescription = "复制链接",
                            tint = colorScheme.onSurface,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    IconButton(
                        onClick = { fillUrlForEdit(initialUrl) },
                        minWidth = 38.dp,
                        minHeight = 38.dp,
                    ) {
                        Icon(
                            imageVector = MiuixIcons.Useful.Edit,
                            contentDescription = "编辑网址",
                            tint = colorScheme.onSurface,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }
            }
        }

        // Section 3: Clipboard Quick-Visit Card
        if (query.isEmpty() && clipboardText.isNotBlank() && clipboardText != initialUrl) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(0.6.dp, colorScheme.dividerLine, RoundedCornerShape(18.dp)),
                cornerRadius = 18.dp,
                insideMargin = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                pressFeedbackType = PressFeedbackType.Sink,
                onClick = {
                    keyboardController?.hide()
                    onNavigate(clipboardText)
                },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = MiuixIcons.Useful.Paste,
                        contentDescription = null,
                        tint = colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text("访问剪贴板内容", color = colorScheme.onSurfaceVariantSummary, fontSize = 11.sp)
                        Text(
                            text = clipboardText,
                            color = colorScheme.onSurface,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        // Section 4A / 4B: Quick Shortcuts Grid or Live Suggestions
        if (query.isEmpty()) {
            if (pinnedBookmarks.isNotEmpty()) {
                val shortcutRows = remember(pinnedBookmarks) { pinnedBookmarks.take(12).chunked(4) }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clickable(
                            indication = null,
                            interactionSource = remember { MutableInteractionSource() },
                        ) {
                            keyboardController?.hide()
                            onDismiss()
                        },
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(top = 6.dp, bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        shortcutRows.forEach { rowItems ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                rowItems.forEach { site ->
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(14.dp))
                                            .clickable {
                                                keyboardController?.hide()
                                                onNavigate(site.url)
                                            }
                                            .padding(vertical = 4.dp, horizontal = 2.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        Card(
                                            cornerRadius = 16.dp,
                                            insideMargin = PaddingValues(0.dp),
                                            modifier = Modifier
                                                .size(54.dp)
                                                .border(0.5.dp, colorScheme.dividerLine, RoundedCornerShape(16.dp)),
                                        ) {
                                            SiteFavicon(
                                                url = site.url,
                                                title = site.title,
                                                size = 54.dp,
                                                cornerRadius = 16.dp,
                                                iconPadding = 10.dp,
                                                showContainer = false,
                                            )
                                        }
                                        Spacer(modifier = Modifier.height(7.dp))
                                        Text(
                                            text = site.title,
                                            color = colorScheme.onSurfaceSecondary,
                                            fontSize = 12.sp,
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
            } else {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(recentHistory) { item ->
                        OmniboxRow(
                            icon = Icons.Rounded.History,
                            iconTint = colorScheme.onSurfaceVariantActions,
                            title = item.title,
                            subtitle = item.url,
                            onOpen = {
                                keyboardController?.hide()
                                onNavigate(item.url)
                            },
                            onFill = { fillUrlForEdit(item.url) },
                        )
                    }
                }
            }
        } else {
            val trimmed = query.trim()
            val isLikelyUrl = trimmed.startsWith("http://") ||
                trimmed.startsWith("https://") ||
                (trimmed.contains(".") && !trimmed.contains(" "))

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .border(0.6.dp, colorScheme.dividerLine, RoundedCornerShape(20.dp)),
                    cornerRadius = 20.dp,
                    insideMargin = PaddingValues(vertical = 6.dp),
                ) {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        item {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable {
                                        keyboardController?.hide()
                                        onNavigate(trimmed)
                                    }
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(
                                    imageVector = if (isLikelyUrl) Icons.Rounded.Public else MiuixIcons.Basic.Search,
                                    contentDescription = null,
                                    tint = colorScheme.primary,
                                    modifier = Modifier.size(19.dp),
                                )
                                Text(
                                    text = if (isLikelyUrl) "前往 $trimmed" else "搜索「$trimmed」",
                                    color = colorScheme.onSurface,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        items(suggestions) { s ->
                            OmniboxRow(
                                icon = if (s.isBookmark) Icons.Rounded.Bookmark else Icons.Rounded.History,
                                iconTint = if (s.isBookmark) colorScheme.primary else colorScheme.onSurfaceVariantActions,
                                title = s.title,
                                subtitle = s.url,
                                onOpen = {
                                    keyboardController?.hide()
                                    onNavigate(s.url)
                                },
                                onFill = { fillUrlForEdit(s.url) },
                            )
                        }
                    }
                }
                Spacer(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clickable(
                            indication = null,
                            interactionSource = remember { MutableInteractionSource() },
                        ) {
                            keyboardController?.hide()
                            onDismiss()
                        },
                )
            }
        }
    }
}

@Composable
private fun ExternalRedirectConfirmDialog(
    show: MutableState<Boolean>,
    prompt: PendingRedirectPrompt,
    onStay: () -> Unit,
    onAllowOnce: () -> Unit,
    onAlwaysAllowSite: () -> Unit,
) {
    val colorScheme = MiuixTheme.colorScheme
    SuperDialog(
        show = show,
        title = if (prompt.isKnownAd) "已拦截广告页跳转" else "是否允许页面跳转？",
        summary = "当前网页 (${prompt.sourceHost}) 试图跳转到第三方网站：",
        onDismissRequest = onStay,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.defaultColors(color = colorScheme.secondaryContainer),
                insideMargin = PaddingValues(12.dp),
            ) {
                Text(prompt.targetHost, color = colorScheme.onSurface, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Spacer(modifier = Modifier.height(2.dp))
                Text(prompt.targetUrl, color = colorScheme.onSurfaceVariantSummary, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TextButton(
                    text = "允许本次",
                    onClick = onAllowOnce,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = "留在当前页",
                    onClick = onStay,
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    modifier = Modifier.weight(1f),
                )
            }

            TextButton(
                text = "始终允许 ${prompt.sourceHost} 跳转",
                onClick = onAlwaysAllowSite,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun OmniboxRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    onOpen: () -> Unit,
    onFill: () -> Unit,
) {
    val colorScheme = MiuixTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onOpen)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = colorScheme.onSurface, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = colorScheme.onSurfaceVariantSummary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onFill, minWidth = 32.dp, minHeight = 32.dp) {
            Icon(Icons.Rounded.NorthWest, contentDescription = "填入", tint = colorScheme.onSurfaceVariantActions, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun AddShortcutDialog(
    show: MutableState<Boolean>,
    onDismiss: () -> Unit,
    onAdd: (String, String) -> Unit,
) {
    var title by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }

    SuperDialog(
        show = show,
        title = "添加到主页捷径",
        onDismissRequest = onDismiss,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            TextField(
                value = title,
                onValueChange = { title = it },
                label = "名称（可选）",
                useLabelAsPlaceholder = true,
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            TextField(
                value = url,
                onValueChange = { url = it },
                label = "网址（如 https://...）",
                useLabelAsPlaceholder = true,
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TextButton(
                    text = "取消",
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = "添加",
                    onClick = {
                        onAdd(title, url)
                        title = ""
                        url = ""
                    },
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
