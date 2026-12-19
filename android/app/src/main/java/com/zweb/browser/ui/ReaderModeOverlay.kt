package com.zweb.browser.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.BookmarkAdded
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.ViewStream
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.zweb.browser.browser.LocalTxtReaderEngine
import com.zweb.browser.browser.ReaderPaginator
import com.zweb.browser.browser.ReaderRuleEngine
import com.zweb.browser.model.ReaderConfig
import com.zweb.browser.model.ReaderFontStyle
import com.zweb.browser.model.ReaderModeState
import com.zweb.browser.model.ReaderPageMode
import com.zweb.browser.model.ReaderReplaceRule
import com.zweb.browser.model.ReaderSiteRule
import com.zweb.browser.model.ReaderTheme
import com.zweb.browser.ui.components.KinoCard
import com.zweb.browser.ui.components.KinoDivider
import com.zweb.browser.ui.components.KinoIconButton
import com.zweb.browser.ui.components.KinoIcons
import com.zweb.browser.ui.components.KinoLinearProgressBar
import com.zweb.browser.ui.components.KinoModalBottomSheet
import com.zweb.browser.ui.components.KinoSwitch
import com.zweb.browser.ui.components.KinoTextField
import com.zweb.browser.ui.theme.KinoTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch

private enum class ReaderBottomPanel {
    NONE,
    BRIGHTNESS,
    TYPOGRAPHY,
}

private data class ReaderPalette(
    val background: Color,
    val surface: Color,
    val title: Color,
    val body: Color,
    val muted: Color,
    val border: Color,
    val codeBg: Color,
)

private fun readerPaletteFor(theme: ReaderTheme): ReaderPalette = when (theme) {
    ReaderTheme.PAPER -> ReaderPalette(
        background = Color(0xFFFAF9F5),
        surface = Color(0xFFF1EFE8),
        title = Color(0xFF1A1B1E),
        body = Color(0xFF2B2D31),
        muted = Color(0xFF6B7280),
        border = Color(0xFFE5E2D9),
        codeBg = Color(0xFFEEECE4),
    )
    ReaderTheme.SEPIA -> ReaderPalette(
        background = Color(0xFFF4ECD8),
        surface = Color(0xFFEBE0C7),
        title = Color(0xFF3E2E1E),
        body = Color(0xFF4A3828),
        muted = Color(0xFF7C6650),
        border = Color(0xFFDCCFB4),
        codeBg = Color(0xFFE6D9BD),
    )
    ReaderTheme.DARK -> ReaderPalette(
        background = Color(0xFF181A1F),
        surface = Color(0xFF23262E),
        title = Color(0xFFF3F4F6),
        body = Color(0xFFD1D5DB),
        muted = Color(0xFF9CA3AF),
        border = Color(0xFF313540),
        codeBg = Color(0xFF20232B),
    )
    ReaderTheme.AMOLED -> ReaderPalette(
        background = Color(0xFF000000),
        surface = Color(0xFF121316),
        title = Color(0xFFF3F4F6),
        body = Color(0xFFD1D5DB),
        muted = Color(0xFF8E94A0),
        border = Color(0xFF22252D),
        codeBg = Color(0xFF14161B),
    )
}

private fun readerFontFamily(style: ReaderFontStyle): FontFamily = when (style) {
    ReaderFontStyle.SYSTEM -> FontFamily.Default
    ReaderFontStyle.SERIF -> FontFamily.Serif
    ReaderFontStyle.SANS -> FontFamily.SansSerif
}

private tailrec fun Context.findHostingActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findHostingActivity()
    else -> null
}

private fun readBatteryPercent(context: Context): Int? = runCatching {
    val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    if (level < 0 || scale <= 0) null else ((level * 100f) / scale).toInt().coerceIn(0, 100)
}.getOrNull()

@Composable
fun ReaderModeOverlay(
    state: ReaderModeState,
    config: ReaderConfig,
    siteRules: List<ReaderSiteRule> = emptyList(),
    replaceRules: List<ReaderReplaceRule> = emptyList(),
    isOnBookshelf: Boolean = false,
    onToggleBookshelf: (() -> Unit)? = null,
    onUpdateConfig: ((ReaderConfig) -> ReaderConfig) -> Unit,
    pageTurnEvents: Flow<Int> = emptyFlow(),
    onSelectChapter: (chapterIndex: Int, targetBlockIndex: Int) -> Unit = { _, _ -> },
    onOpenWebChapter: (String) -> Unit = {},
    onRequestWebToc: () -> Unit = {},
    onOpenTocInBrowser: () -> Unit = {},
    onSaveProgress: (firstVisibleItemIndex: Int) -> Unit = {},
    onSearch: suspend (String) -> List<LocalTxtReaderEngine.ReaderSearchMatch> = { emptyList() },
    onUpsertSiteRule: (ReaderSiteRule) -> Unit = {},
    onToggleSiteRule: (String, Boolean) -> Unit = { _, _ -> },
    onDeleteSiteRule: (String) -> Unit = {},
    onUpsertReplaceRule: (ReaderReplaceRule) -> Unit = {},
    onToggleReplaceRule: (String, Boolean) -> Unit = { _, _ -> },
    onDeleteReplaceRule: (String) -> Unit = {},
    onResetBuiltInReplaceRules: () -> Unit = {},
    onDismiss: () -> Unit,
) {
    if (!state.visible) return
    val context = LocalContext.current
    val activity = remember(context) { context.findHostingActivity() }
    val density = LocalDensity.current
    val colors = KinoTheme.colors
    val palette = readerPaletteFor(config.theme)
    val bodyFontFamily = readerFontFamily(config.fontStyle)
    val bodyFontWeight = if (config.boldText) FontWeight.Medium else FontWeight.Normal
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var chromeVisible by remember { mutableStateOf(false) }
    var activeBottomPanel by remember { mutableStateOf(ReaderBottomPanel.NONE) }
    var autoScrolling by remember { mutableStateOf(false) }
    var searchOpen by remember { mutableStateOf(false) }
    var tocOpen by remember { mutableStateOf(false) }
    var tocReversed by remember { mutableStateOf(false) }
    var purifySheetOpen by remember { mutableStateOf(false) }
    var siteRuleSheetOpen by remember { mutableStateOf(false) }
    val searchFieldState = rememberTextFieldState(initialText = "")
    var searchMatches by remember { mutableStateOf<List<LocalTxtReaderEngine.ReaderSearchMatch>>(emptyList()) }
    var activeMatchIdx by remember { mutableIntStateOf(0) }
    var activeSearchQuery by remember { mutableStateOf("") }
    var searchResultsListOpen by remember { mutableStateOf(false) }
    var isSearching by remember { mutableStateOf(false) }
    var chapterFilter by remember { mutableStateOf("") }
    var pendingPagedJumpBlock by remember { mutableIntStateOf(-1) }
    var viewportHeightPx by remember { mutableIntStateOf(1200) }
    val searchResultsListState = rememberLazyListState()

    // Status bar clock & battery snapshot (polled every 30s)
    var clockText by remember { mutableStateOf("") }
    var batteryPct by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(context) {
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        while (true) {
            clockText = fmt.format(Date())
            batteryPct = readBatteryPercent(context)
            delay(30_000L)
        }
    }

    // Window keep-screen-on & independent reader brightness
    val initialWindowState = remember(activity) {
        val win = activity?.window
        val hadKeepOn = ((win?.attributes?.flags ?: 0) and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0
        val initBrightness = win?.attributes?.screenBrightness ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        hadKeepOn to initBrightness
    }
    DisposableEffect(activity) {
        onDispose {
            activity?.window?.let { win ->
                val (hadKeepOn, initBrightness) = initialWindowState
                if (!hadKeepOn) {
                    win.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                win.attributes = win.attributes.apply {
                    screenBrightness = initBrightness
                }
            }
        }
    }
    LaunchedEffect(activity, config.keepScreenOn, config.followSystemBrightness, config.customBrightness) {
        val win = activity?.window ?: return@LaunchedEffect
        if (config.keepScreenOn) {
            win.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else if (!initialWindowState.first) {
            win.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        win.attributes = win.attributes.apply {
            screenBrightness = if (config.followSystemBrightness) {
                WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            } else {
                config.customBrightness.coerceIn(0.05f, 1.0f)
            }
        }
    }

    val latestSaveProgress by rememberUpdatedState(onSaveProgress)
    val latestOnSearch by rememberUpdatedState(onSearch)
    val latestChapterIndex by rememberUpdatedState(state.currentChapterIndex)
    val latestConfig by rememberUpdatedState(config)
    val latestState by rememberUpdatedState(state)

    val hasPrevChapter = if (state.isLocalTxt) {
        state.currentChapterIndex > 0
    } else {
        !state.loading && (state.prevUrl.isNotBlank() ||
            (state.currentChapterIndex > 0 && state.chapters.getOrNull(state.currentChapterIndex - 1)?.url?.isNotBlank() == true))
    }
    val hasNextChapter = if (state.isLocalTxt) {
        state.currentChapterIndex < state.chapters.lastIndex
    } else {
        !state.loading && (state.nextUrl.isNotBlank() ||
            (state.currentChapterIndex < state.chapters.lastIndex && state.chapters.getOrNull(state.currentChapterIndex + 1)?.url?.isNotBlank() == true))
    }
    val hasTocEntry = state.isLocalTxt || state.tocUrl.isNotBlank() || state.chapters.size > 1

    fun goPrevChapter() {
        val st = latestState
        if (st.isLocalTxt) {
            if (st.currentChapterIndex > 0) {
                onSelectChapter(st.currentChapterIndex - 1, 0)
            }
        } else if (!st.loading) {
            val target = st.prevUrl.ifBlank {
                st.chapters.getOrNull(st.currentChapterIndex - 1)?.url.orEmpty()
            }
            if (target.isNotBlank()) onOpenWebChapter(target)
        }
    }

    fun goNextChapter() {
        val st = latestState
        if (st.isLocalTxt) {
            if (st.currentChapterIndex < st.chapters.lastIndex) {
                onSelectChapter(st.currentChapterIndex + 1, 0)
            }
        } else if (!st.loading) {
            val target = st.nextUrl.ifBlank {
                st.chapters.getOrNull(st.currentChapterIndex + 1)?.url.orEmpty()
            }
            if (target.isNotBlank()) onOpenWebChapter(target)
        }
    }

    val headerTitle = if (state.isLocalTxt && state.byline.isNotBlank()) state.byline else state.title
    val metaLine = if (state.isLocalTxt) {
        listOf(state.title, state.siteName).filter { it.isNotBlank() }.joinToString(" · ")
    } else {
        listOf(state.siteName, state.byline).filter { it.isNotBlank() }.joinToString(" · ")
    }

    // Show chrome automatically while loading, on error, or during search.
    val effectiveChromeVisible = chromeVisible || searchOpen || state.loading || !state.errorMessage.isNullOrBlank()

    LaunchedEffect(state.bookKey, state.currentChapterIndex, state.scrollNonce) {
        val target = state.initialScrollBlockIndex.coerceAtLeast(0)
        listState.scrollToItem(target)
        pendingPagedJumpBlock = (target - 1).coerceAtLeast(0)
    }

    LaunchedEffect(listState, state.isLocalTxt, state.bookKey, state.currentChapterIndex, config.pageMode) {
        if (!state.isLocalTxt || config.pageMode != ReaderPageMode.SCROLL) return@LaunchedEffect
        snapshotFlow { listState.firstVisibleItemIndex }
            .collectLatest { idx ->
                delay(350L)
                latestSaveProgress(idx)
            }
    }

    LaunchedEffect(searchFieldState, searchOpen, state.bookKey, state.sourceUrl) {
        if (!searchOpen) {
            searchMatches = emptyList()
            activeMatchIdx = 0
            activeSearchQuery = ""
            isSearching = false
            searchResultsListOpen = false
            return@LaunchedEffect
        }
        snapshotFlow { searchFieldState.text.toString() }.collectLatest { raw ->
            val q = raw.trim()
            if (q.isEmpty()) {
                searchMatches = emptyList()
                activeMatchIdx = 0
                activeSearchQuery = ""
                isSearching = false
                searchResultsListOpen = false
            } else {
                isSearching = true
                delay(180L)
                activeSearchQuery = q
                val hits = latestOnSearch(q)
                searchMatches = hits
                isSearching = false
                if (hits.isNotEmpty()) {
                    val curCh = latestChapterIndex
                    val curChIdx = hits.indexOfFirst { it.chapterIndex == curCh }
                    activeMatchIdx = if (curChIdx >= 0) curChIdx else 0
                } else {
                    activeMatchIdx = 0
                }
                searchResultsListOpen = true
            }
        }
    }

    fun selectMatch(index: Int, closeList: Boolean = true) {
        val hits = searchMatches
        if (hits.isEmpty()) return
        val safeIdx = index.coerceIn(0, hits.lastIndex)
        activeMatchIdx = safeIdx
        if (closeList) {
            searchResultsListOpen = false
        }
        val hit = hits[safeIdx]
        if (state.isLocalTxt && hit.chapterIndex != state.currentChapterIndex) {
            onSelectChapter(hit.chapterIndex, hit.blockIndex + 1)
        } else if (config.pageMode == ReaderPageMode.PAGED) {
            pendingPagedJumpBlock = hit.blockIndex
        } else {
            scope.launch {
                listState.animateScrollToItem((hit.blockIndex + 1).coerceAtLeast(0))
            }
        }
    }

    fun jumpToMatch(delta: Int) {
        val hits = searchMatches
        if (hits.isEmpty()) return
        val nextIdx = (activeMatchIdx + delta + hits.size) % hits.size
        selectMatch(nextIdx, closeList = true)
    }

    val scrollProgressPct by remember(state.blocks.size, listState) {
        derivedStateOf {
            val total = (state.blocks.size + 1).coerceAtLeast(1)
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: listState.firstVisibleItemIndex
            (((lastVisible + 1).toFloat() / total) * 100f).toInt().coerceIn(0, 100)
        }
    }

    val currentMatch = searchMatches.getOrNull(activeMatchIdx)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            val hPadDp = config.horizontalPaddingDp.dp
            val vPadTopDp = 16.dp
            val vPadBottomDp = 32.dp // space reserved for minimal bottom status bar
            val contentWidthPx = with(density) { (maxWidth - hPadDp * 2).coerceAtLeast(120.dp).toPx() }
            val contentHeightPx = with(density) { (maxHeight - vPadTopDp - vPadBottomDp).coerceAtLeast(180.dp).toPx() }
            val fontSizePx = with(density) { config.fontSizeSp.sp.toPx() }
            val paraGapPx = with(density) { config.paragraphSpacingDp.dp.toPx() }

            LaunchedEffect(contentHeightPx) {
                viewportHeightPx = contentHeightPx.toInt().coerceAtLeast(240)
            }

            val pages = remember(
                config.pageMode,
                headerTitle,
                metaLine,
                state.blocks,
                contentWidthPx,
                contentHeightPx,
                fontSizePx,
                config.lineHeightRatio,
                paraGapPx,
                config.firstLineIndent,
            ) {
                if (config.pageMode == ReaderPageMode.PAGED) {
                    ReaderPaginator.paginate(
                        headerTitle = headerTitle,
                        metaLine = metaLine,
                        blocks = state.blocks,
                        contentWidthPx = contentWidthPx,
                        contentHeightPx = contentHeightPx,
                        fontSizePx = fontSizePx,
                        lineHeightRatio = config.lineHeightRatio,
                        paragraphSpacingPx = paraGapPx,
                        firstLineIndent = config.firstLineIndent,
                    )
                } else {
                    emptyList()
                }
            }

            val pagerState = rememberPagerState(
                initialPage = 0,
                pageCount = { pages.size.coerceAtLeast(1) },
            )

            // Sync pager position when chapter loads or search match jumps in PAGED mode
            LaunchedEffect(config.pageMode, pages, pendingPagedJumpBlock) {
                if (config.pageMode == ReaderPageMode.PAGED && pages.isNotEmpty() && pendingPagedJumpBlock >= 0) {
                    val targetPage = ReaderPaginator.findPageIndexForBlock(pages, pendingPagedJumpBlock)
                        .coerceIn(0, pages.lastIndex)
                    pagerState.scrollToPage(targetPage)
                    pendingPagedJumpBlock = -1
                }
            }
            LaunchedEffect(config.pageMode, pages.size) {
                if (config.pageMode == ReaderPageMode.PAGED && pages.isNotEmpty() && pagerState.currentPage >= pages.size) {
                    pagerState.scrollToPage(pages.lastIndex)
                }
            }

            // Persist local TXT progress in PAGED mode
            LaunchedEffect(pagerState, state.isLocalTxt, state.bookKey, state.currentChapterIndex, config.pageMode, pages) {
                if (!state.isLocalTxt || config.pageMode != ReaderPageMode.PAGED || pages.isEmpty()) return@LaunchedEffect
                snapshotFlow { pagerState.currentPage }.collectLatest { pageIdx ->
                    delay(350L)
                    val firstBlock = pages.getOrNull(pageIdx)?.items
                        ?.firstOrNull { !it.isHeader && it.blockIndex >= 0 }
                        ?.blockIndex
                    val saveIdx = if (firstBlock != null) firstBlock + 1 else 0
                    latestSaveProgress(saveIdx)
                }
            }

            fun saveCurrentProgressNow() {
                if (!state.isLocalTxt) return
                if (config.pageMode == ReaderPageMode.PAGED && pages.isNotEmpty()) {
                    val firstBlock = pages.getOrNull(pagerState.currentPage)?.items
                        ?.firstOrNull { !it.isHeader && it.blockIndex >= 0 }
                        ?.blockIndex
                    onSaveProgress(if (firstBlock != null) firstBlock + 1 else 0)
                } else {
                    onSaveProgress(listState.firstVisibleItemIndex)
                }
            }

            suspend fun turnPage(delta: Int) {
                val cfg = latestConfig
                if (cfg.pageMode == ReaderPageMode.PAGED) {
                    val lastPage = (pages.size - 1).coerceAtLeast(0)
                    val target = pagerState.currentPage + delta
                    when {
                        target in 0..lastPage -> pagerState.animateScrollToPage(target)
                        delta > 0 && hasNextChapter -> goNextChapter()
                        delta < 0 && hasPrevChapter -> goPrevChapter()
                    }
                } else {
                    val stepPx = (viewportHeightPx * 0.86f).coerceAtLeast(180f)
                    if (delta > 0) {
                        if (listState.canScrollForward) {
                            listState.animateScrollBy(stepPx)
                        } else if (hasNextChapter) {
                            goNextChapter()
                        }
                    } else if (delta < 0) {
                        if (listState.canScrollBackward) {
                            listState.animateScrollBy(-stepPx)
                        } else if (hasPrevChapter) {
                            goPrevChapter()
                        }
                    }
                }
            }

            // Collect hardware volume-key paging events from MainActivity
            LaunchedEffect(pageTurnEvents) {
                pageTurnEvents.collect { delta ->
                    if (!searchOpen && !tocOpen) {
                        autoScrolling = false
                        turnPage(delta)
                    }
                }
            }

            // Auto-scroll (SCROLL mode: smooth frame scroll; PAGED mode: timed page flip)
            LaunchedEffect(
                autoScrolling,
                config.pageMode,
                config.autoScrollSpeedPxPerSec,
                config.autoNextChapter,
                effectiveChromeVisible,
                tocOpen,
                searchOpen,
                state.currentChapterIndex,
                state.sourceUrl,
            ) {
                if (!autoScrolling || effectiveChromeVisible || tocOpen || searchOpen || state.loading) {
                    return@LaunchedEffect
                }
                if (config.pageMode == ReaderPageMode.SCROLL) {
                    var lastFrameMs = withFrameMillis { it }
                    while (autoScrolling) {
                        val nowMs = withFrameMillis { it }
                        val dtSec = ((nowMs - lastFrameMs) / 1000f).coerceIn(0f, 0.08f)
                        lastFrameMs = nowMs
                        if (listState.canScrollForward) {
                            listState.scrollBy(config.autoScrollSpeedPxPerSec * dtSec)
                        } else {
                            if (config.autoNextChapter && hasNextChapter) {
                                delay(1_200L)
                                if (autoScrolling) goNextChapter()
                            } else {
                                autoScrolling = false
                            }
                            break
                        }
                    }
                } else {
                    while (autoScrolling) {
                        val intervalMs = (10_000L * (65f / config.autoScrollSpeedPxPerSec.coerceAtLeast(25f)))
                            .toLong()
                            .coerceIn(2_500L, 25_000L)
                        delay(intervalMs)
                        if (!autoScrolling) break
                        val lastPage = (pages.size - 1).coerceAtLeast(0)
                        if (pagerState.currentPage < lastPage) {
                            pagerState.animateScrollToPage(pagerState.currentPage + 1)
                        } else if (config.autoNextChapter && hasNextChapter) {
                            goNextChapter()
                            break
                        } else {
                            autoScrolling = false
                            break
                        }
                    }
                }
            }

            BackHandler {
                when {
                    tocOpen -> tocOpen = false
                    searchResultsListOpen -> searchResultsListOpen = false
                    searchOpen -> {
                        searchOpen = false
                        searchResultsListOpen = false
                        searchFieldState.clearText()
                    }
                    activeBottomPanel != ReaderBottomPanel.NONE -> activeBottomPanel = ReaderBottomPanel.NONE
                    chromeVisible -> chromeVisible = false
                    autoScrolling -> autoScrolling = false
                    else -> {
                        saveCurrentProgressNow()
                        onDismiss()
                    }
                }
            }

            val viewportTapModifier = Modifier.pointerInput(
                chromeVisible,
                activeBottomPanel,
                autoScrolling,
                config.pageMode,
                hasPrevChapter,
                hasNextChapter,
                pages.size,
            ) {
                detectTapGestures { offset ->
                    if (searchOpen) return@detectTapGestures
                    if (activeBottomPanel != ReaderBottomPanel.NONE) {
                        activeBottomPanel = ReaderBottomPanel.NONE
                        chromeVisible = false
                        return@detectTapGestures
                    }
                    if (chromeVisible) {
                        chromeVisible = false
                        return@detectTapGestures
                    }
                    if (autoScrolling) {
                        autoScrolling = false
                        chromeVisible = true
                        return@detectTapGestures
                    }
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    val h = size.height.toFloat().coerceAtLeast(1f)
                    val rx = offset.x / w
                    val ry = offset.y / h
                    when {
                        rx in 0.30f..0.70f && ry in 0.20f..0.80f -> chromeVisible = true
                        rx < 0.30f || (config.pageMode == ReaderPageMode.SCROLL && ry < 0.20f) -> {
                            scope.launch { turnPage(-1) }
                        }
                        else -> {
                            scope.launch { turnPage(+1) }
                        }
                    }
                }
            }

            // Reading Viewport (Scroll or Paged)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = 26.dp)
                    .then(viewportTapModifier),
            ) {
                if (config.pageMode == ReaderPageMode.PAGED) {
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxSize(),
                    ) { pageIdx ->
                        val page = pages.getOrNull(pageIdx)
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = hPadDp, vertical = vPadTopDp),
                            verticalArrangement = Arrangement.spacedBy(config.paragraphSpacingDp.dp),
                        ) {
                            page?.items?.forEach { item ->
                                if (item.isHeader) {
                                    ReaderChapterHeaderBlock(
                                        title = item.text,
                                        metaLine = item.metaLine,
                                        palette = palette,
                                        fontSizeSp = config.fontSizeSp,
                                        fontFamily = bodyFontFamily,
                                    )
                                } else if (item.type == "img") {
                                    ReaderImageBlock(
                                        src = item.src,
                                        caption = item.text,
                                        palette = palette,
                                    )
                                } else {
                                    val isActiveBlock = currentMatch != null &&
                                        currentMatch.chapterIndex == state.currentChapterIndex &&
                                        currentMatch.blockIndex == item.blockIndex
                                    val origBlock = state.blocks.getOrNull(item.blockIndex)
                                    val isBody = item.type != "h2" && item.type != "quote" && item.type != "code"
                                    val indentShift = if (isBody && origBlock != null) {
                                        ReaderPaginator.applyFirstLineIndent(origBlock.text, config.firstLineIndent).length - origBlock.text.length
                                    } else 0
                                    val localStart = if (isActiveBlock) {
                                        currentMatch!!.startInBlock + indentShift - item.startOffsetInBlock
                                    } else -1
                                    val localEnd = if (isActiveBlock) {
                                        currentMatch!!.endInBlock + indentShift - item.startOffsetInBlock
                                    } else -1
                                    val styled = remember(
                                        item.text,
                                        activeSearchQuery,
                                        isActiveBlock,
                                        localStart,
                                        localEnd,
                                        config.theme,
                                    ) {
                                        buildHighlightedReaderText(
                                            text = item.text,
                                            query = activeSearchQuery,
                                            isActiveBlock = isActiveBlock && localStart >= 0 && localEnd <= item.text.length,
                                            activeStart = localStart,
                                            activeEnd = localEnd,
                                            passiveHighlightBg = colors.warning.copy(alpha = 0.28f),
                                            activeHighlightBg = colors.primary,
                                            activeTextColor = Color.White,
                                        )
                                    }
                                    ReaderStyledTextBlock(
                                        type = item.type,
                                        styledText = styled,
                                        palette = palette,
                                        fontSizeSp = config.fontSizeSp,
                                        lineHeightRatio = config.lineHeightRatio,
                                        fontFamily = bodyFontFamily,
                                        bodyWeight = bodyFontWeight,
                                    )
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            horizontal = hPadDp,
                            vertical = vPadTopDp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(config.paragraphSpacingDp.dp),
                    ) {
                        item(key = "reader_header") {
                            ReaderChapterHeaderBlock(
                                title = headerTitle,
                                metaLine = metaLine,
                                palette = palette,
                                fontSizeSp = config.fontSizeSp,
                                fontFamily = bodyFontFamily,
                            )
                        }

                        items(
                            count = state.blocks.size,
                            key = { idx -> "rb_${state.currentChapterIndex}_$idx" },
                        ) { idx ->
                            val block = state.blocks[idx]
                            val isActiveBlock = currentMatch != null &&
                                currentMatch.chapterIndex == state.currentChapterIndex &&
                                currentMatch.blockIndex == idx
                            if (block.type == "img") {
                                ReaderImageBlock(
                                    src = block.src,
                                    caption = block.text,
                                    palette = palette,
                                )
                            } else {
                                val isBody = block.type != "h2" && block.type != "quote" && block.type != "code"
                                val displayText = if (isBody) {
                                    ReaderPaginator.applyFirstLineIndent(block.text, config.firstLineIndent)
                                } else {
                                    block.text
                                }
                                val indentShift = displayText.length - block.text.length
                                val styledText = remember(
                                    displayText,
                                    activeSearchQuery,
                                    isActiveBlock,
                                    currentMatch?.startInBlock,
                                    currentMatch?.endInBlock,
                                    indentShift,
                                    config.theme,
                                ) {
                                    buildHighlightedReaderText(
                                        text = displayText,
                                        query = activeSearchQuery,
                                        isActiveBlock = isActiveBlock,
                                        activeStart = (currentMatch?.startInBlock ?: -1) + indentShift,
                                        activeEnd = (currentMatch?.endInBlock ?: -1) + indentShift,
                                        passiveHighlightBg = colors.warning.copy(alpha = 0.28f),
                                        activeHighlightBg = colors.primary,
                                        activeTextColor = Color.White,
                                    )
                                }
                                ReaderStyledTextBlock(
                                    type = block.type,
                                    styledText = styledText,
                                    palette = palette,
                                    fontSizeSp = config.fontSizeSp,
                                    lineHeightRatio = config.lineHeightRatio,
                                    fontFamily = bodyFontFamily,
                                    bodyWeight = bodyFontWeight,
                                )
                            }
                        }

                        val hasBottomNav = (state.isLocalTxt && state.chapters.size > 1) ||
                            (!state.isLocalTxt && (state.prevUrl.isNotBlank() || state.nextUrl.isNotBlank() || state.tocUrl.isNotBlank() || state.chapters.size > 1))
                        if (hasBottomNav) {
                            item(key = "chapter_nav_${state.currentChapterIndex}_${state.sourceUrl}") {
                                Spacer(modifier = Modifier.height(10.dp))
                                HorizontalDivider(thickness = 0.6.dp, color = palette.border)
                                Spacer(modifier = Modifier.height(14.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Surface(
                                        onClick = { goPrevChapter() },
                                        enabled = hasPrevChapter,
                                        shape = CircleShape,
                                        color = palette.surface,
                                        border = BorderStroke(0.6.dp, palette.border),
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Box(
                                            modifier = Modifier.padding(vertical = 10.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = if (state.isLocalTxt) "上一章" else state.prevLabel.ifBlank { "上一章" },
                                                color = if (hasPrevChapter) palette.title else palette.muted,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    if (hasTocEntry) {
                                        Surface(
                                            onClick = {
                                                chapterFilter = ""
                                                tocOpen = true
                                                onRequestWebToc()
                                            },
                                            shape = CircleShape,
                                            color = palette.surface,
                                            border = BorderStroke(0.6.dp, palette.border),
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            Box(
                                                modifier = Modifier.padding(vertical = 10.dp),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                val tocLabel = if (state.chapters.size > 1) {
                                                    "目录 ${state.currentChapterIndex + 1}/${state.chapters.size}"
                                                } else {
                                                    "目录"
                                                }
                                                Text(
                                                    text = tocLabel,
                                                    color = palette.title,
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.Medium,
                                                )
                                            }
                                        }
                                    }
                                    Surface(
                                        onClick = { goNextChapter() },
                                        enabled = hasNextChapter,
                                        shape = CircleShape,
                                        color = if (hasNextChapter) colors.primary else palette.surface,
                                        border = BorderStroke(0.6.dp, if (hasNextChapter) colors.primary else palette.border),
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Box(
                                            modifier = Modifier.padding(vertical = 10.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = buildString {
                                                    append(if (state.isLocalTxt) "下一章" else state.nextLabel.ifBlank { "下一章" })
                                                    if (!state.isLocalTxt && state.nextPreloaded) append(" · 已预载")
                                                },
                                                color = if (hasNextChapter) Color.White else palette.muted,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.SemiBold,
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
            }

            // Minimal Persistent Bottom Status Bar
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(26.dp)
                    .background(palette.background.copy(alpha = 0.94f))
                    .padding(horizontal = hPadDp.coerceAtLeast(14.dp)),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = headerTitle.ifBlank { state.title },
                    color = palette.muted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp),
                )
                val progressText = if (config.pageMode == ReaderPageMode.PAGED && pages.isNotEmpty()) {
                    "${pagerState.currentPage + 1}/${pages.size}"
                } else {
                    "$scrollProgressPct%"
                }
                val rightTelemetry = buildList {
                    add(progressText)
                    if (clockText.isNotBlank()) add(clockText)
                    batteryPct?.let { add("$it%") }
                }.joinToString(" · ")
                Text(
                    text = rightTelemetry,
                    color = palette.muted,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                )
            }

            // Floating Auto-Scroll Control Pill
            AnimatedVisibility(
                visible = autoScrolling && !effectiveChromeVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 14.dp, bottom = 36.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = palette.surface.copy(alpha = 0.94f),
                    border = BorderStroke(0.8.dp, palette.border),
                    shadowElevation = 4.dp,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Surface(
                            onClick = {
                                onUpdateConfig { it.copy(autoScrollSpeedPxPerSec = it.autoScrollSpeedPxPerSec - 15f) }
                            },
                            shape = CircleShape,
                            color = palette.background,
                        ) {
                            Text(
                                text = "-",
                                color = palette.title,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                            )
                        }
                        Text(
                            text = "${config.autoScrollSpeedPxPerSec.toInt()}",
                            color = palette.muted,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                        Surface(
                            onClick = {
                                onUpdateConfig { it.copy(autoScrollSpeedPxPerSec = it.autoScrollSpeedPxPerSec + 15f) }
                            },
                            shape = CircleShape,
                            color = palette.background,
                        ) {
                            Text(
                                text = "+",
                                color = palette.title,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                            )
                        }
                        Surface(
                            onClick = { autoScrolling = false },
                            shape = CircleShape,
                            color = colors.primarySoft,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Pause,
                                    contentDescription = "暂停自动阅读",
                                    tint = colors.primary,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = "暂停",
                                    color = colors.primary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
            }

            // Overlay Top Chrome Bar
            AnimatedVisibility(
                visible = effectiveChromeVisible,
                enter = slideInVertically { -it } + fadeIn(),
                exit = slideOutVertically { -it } + fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                Surface(
                    color = palette.surface.copy(alpha = 0.98f),
                    shadowElevation = 3.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .padding(horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            KinoIconButton(
                                icon = KinoIcons.ArrowBack,
                                contentDescription = "退出阅读模式",
                                tint = palette.title,
                                onClick = {
                                    saveCurrentProgressNow()
                                    onDismiss()
                                },
                            )
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 4.dp),
                            ) {
                                Text(
                                    text = if (state.isLocalTxt) state.title else "阅读模式",
                                    color = palette.title,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val subtitleText = buildList {
                                    if (state.chapters.size > 1) {
                                        add("第 ${state.currentChapterIndex + 1}/${state.chapters.size} 章")
                                    }
                                    val extra = if (state.isLocalTxt) state.charsetName else state.siteName
                                    if (extra.isNotBlank()) add(extra)
                                    if (!state.isLocalTxt && state.matchedRuleName.isNotBlank()) {
                                        add("规则:${state.matchedRuleName}")
                                    }
                                    if (state.purifiedHitCount > 0) {
                                        add("净化${state.purifiedHitCount}处")
                                    }
                                }.joinToString(" · ")
                                if (subtitleText.isNotBlank()) {
                                    Text(
                                        text = subtitleText,
                                        color = palette.muted,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            KinoIconButton(
                                icon = Icons.Rounded.AutoFixHigh,
                                contentDescription = "正文净化替换",
                                tint = if (state.purifiedHitCount > 0) colors.primary else palette.title,
                                visualSize = 34.dp,
                                iconSize = 18.dp,
                                onClick = {
                                    activeBottomPanel = ReaderBottomPanel.NONE
                                    autoScrolling = false
                                    purifySheetOpen = true
                                },
                            )
                            if (!state.isLocalTxt && onToggleBookshelf != null) {
                                KinoIconButton(
                                    icon = if (isOnBookshelf) Icons.Rounded.BookmarkAdded else Icons.Rounded.BookmarkAdd,
                                    contentDescription = if (isOnBookshelf) "已加入书架" else "加入书架",
                                    tint = if (isOnBookshelf) colors.primary else palette.title,
                                    visualSize = 34.dp,
                                    iconSize = 18.dp,
                                    onClick = onToggleBookshelf,
                                )
                            }
                            if (!state.isLocalTxt) {
                                KinoIconButton(
                                    icon = KinoIcons.Sliders,
                                    contentDescription = "站点阅读规则",
                                    tint = if (state.matchedRuleName.isNotBlank()) colors.primary else palette.title,
                                    visualSize = 34.dp,
                                    iconSize = 18.dp,
                                    onClick = {
                                        activeBottomPanel = ReaderBottomPanel.NONE
                                        autoScrolling = false
                                        siteRuleSheetOpen = true
                                    },
                                )
                            }
                            KinoIconButton(
                                icon = KinoIcons.Search,
                                contentDescription = "搜索全文",
                                tint = if (searchOpen) colors.primary else palette.title,
                                visualSize = 34.dp,
                                iconSize = 18.dp,
                                onClick = {
                                    searchOpen = !searchOpen
                                    if (searchOpen) {
                                        activeBottomPanel = ReaderBottomPanel.NONE
                                        autoScrolling = false
                                    } else {
                                        searchResultsListOpen = false
                                        searchFieldState.clearText()
                                    }
                                },
                            )
                            if (hasTocEntry) {
                                KinoIconButton(
                                    icon = Icons.AutoMirrored.Rounded.FormatListBulleted,
                                    contentDescription = "章节目录",
                                    tint = palette.title,
                                    visualSize = 36.dp,
                                    iconSize = 19.dp,
                                    onClick = {
                                        chapterFilter = ""
                                        tocOpen = true
                                        onRequestWebToc()
                                    },
                                )
                            }
                        }

                        if (searchOpen) {
                            HorizontalDivider(thickness = 0.6.dp, color = palette.border)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(palette.surface)
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = KinoIcons.Search,
                                    contentDescription = null,
                                    tint = colors.primary,
                                    modifier = Modifier.size(17.dp),
                                )
                                BasicTextField(
                                    state = searchFieldState,
                                    lineLimits = TextFieldLineLimits.SingleLine,
                                    textStyle = TextStyle(color = palette.title, fontSize = 13.5.sp),
                                    cursorBrush = SolidColor(colors.primary),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                    onKeyboardAction = { jumpToMatch(1) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(horizontal = 4.dp),
                                    decorator = { inner ->
                                        Box(contentAlignment = Alignment.CenterStart) {
                                            if (searchFieldState.text.isEmpty()) {
                                                Text(
                                                    text = if (state.isLocalTxt) "搜索全书关键词…" else "搜索本文关键词…",
                                                    color = palette.muted,
                                                    fontSize = 13.5.sp,
                                                )
                                            }
                                            inner()
                                        }
                                    },
                                )
                                if (activeSearchQuery.isNotEmpty() || isSearching) {
                                    val countLabel = when {
                                        isSearching -> "…"
                                        searchMatches.isEmpty() -> "0/0"
                                        else -> "${activeMatchIdx + 1}/${searchMatches.size}${if (searchResultsListOpen) " ▴" else " ▾"}"
                                    }
                                    Surface(
                                        onClick = {
                                            if (searchMatches.isNotEmpty()) {
                                                searchResultsListOpen = !searchResultsListOpen
                                            }
                                        },
                                        enabled = searchMatches.isNotEmpty() && !isSearching,
                                        shape = CircleShape,
                                        color = if (searchResultsListOpen && searchMatches.isNotEmpty()) colors.primarySoft else palette.background,
                                        border = BorderStroke(
                                            0.6.dp,
                                            if (searchResultsListOpen && searchMatches.isNotEmpty()) colors.primary.copy(alpha = 0.45f) else palette.border,
                                        ),
                                    ) {
                                        Text(
                                            text = countLabel,
                                            color = when {
                                                !isSearching && searchMatches.isEmpty() -> colors.error
                                                searchResultsListOpen && searchMatches.isNotEmpty() -> colors.primary
                                                else -> palette.title
                                            },
                                            fontSize = 11.5.sp,
                                            fontFamily = FontFamily.Monospace,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        )
                                    }
                                }
                                KinoIconButton(
                                    icon = Icons.Rounded.KeyboardArrowUp,
                                    contentDescription = "上一处",
                                    enabled = searchMatches.isNotEmpty(),
                                    tint = palette.title,
                                    visualSize = 30.dp,
                                    iconSize = 19.dp,
                                    onClick = { jumpToMatch(-1) },
                                )
                                KinoIconButton(
                                    icon = Icons.Rounded.KeyboardArrowDown,
                                    contentDescription = "下一处",
                                    enabled = searchMatches.isNotEmpty(),
                                    tint = palette.title,
                                    visualSize = 30.dp,
                                    iconSize = 19.dp,
                                    onClick = { jumpToMatch(1) },
                                )
                                KinoIconButton(
                                    icon = KinoIcons.Close,
                                    contentDescription = "关闭搜索",
                                    tint = palette.muted,
                                    visualSize = 30.dp,
                                    iconSize = 17.dp,
                                    onClick = {
                                        searchOpen = false
                                        searchResultsListOpen = false
                                        searchFieldState.clearText()
                                    },
                                )
                            }
                        }

                        if (state.loading) {
                            KinoLinearProgressBar(
                                progress = null,
                                color = colors.primary,
                                trackColor = palette.border,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(2.5.dp),
                            )
                        } else {
                            HorizontalDivider(thickness = 0.6.dp, color = palette.border)
                        }
                    }
                }
            }

            // Overlay Bottom Panels + Quick Bar
            AnimatedVisibility(
                visible = effectiveChromeVisible && !searchOpen,
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                Surface(
                    color = palette.surface.copy(alpha = 0.98f),
                    shadowElevation = 6.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        HorizontalDivider(thickness = 0.6.dp, color = palette.border)

                        // Expandable Brightness & Theme Panel
                        if (activeBottomPanel == ReaderBottomPanel.BRIGHTNESS) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text("亮度", color = palette.title, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    Slider(
                                        value = config.customBrightness,
                                        onValueChange = { v ->
                                            onUpdateConfig {
                                                it.copy(
                                                    followSystemBrightness = false,
                                                    customBrightness = v.coerceIn(0.05f, 1.0f),
                                                )
                                            }
                                        },
                                        valueRange = 0.05f..1.0f,
                                        colors = SliderDefaults.colors(
                                            thumbColor = colors.primary,
                                            activeTrackColor = colors.primary,
                                            inactiveTrackColor = palette.border,
                                        ),
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = if (config.followSystemBrightness) "系统" else "${(config.customBrightness * 100).toInt()}%",
                                        color = palette.muted,
                                        fontSize = 11.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    ReaderToggleChip(
                                        label = "跟随系统",
                                        selected = config.followSystemBrightness,
                                        palette = palette,
                                        accent = colors.primary,
                                        accentSoft = colors.primarySoft,
                                        onClick = { onUpdateConfig { it.copy(followSystemBrightness = !it.followSystemBrightness) } },
                                    )
                                    ReaderToggleChip(
                                        label = "保持常亮",
                                        selected = config.keepScreenOn,
                                        palette = palette,
                                        accent = colors.primary,
                                        accentSoft = colors.primarySoft,
                                        onClick = { onUpdateConfig { it.copy(keepScreenOn = !it.keepScreenOn) } },
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text("底色", color = palette.title, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        ReaderTheme.entries.forEach { option ->
                                            val selected = option == config.theme
                                            val optPal = readerPaletteFor(option)
                                            Surface(
                                                onClick = { onUpdateConfig { it.copy(theme = option) } },
                                                shape = RoundedCornerShape(10.dp),
                                                color = optPal.background,
                                                border = BorderStroke(
                                                    width = if (selected) 1.5.dp else 0.8.dp,
                                                    color = if (selected) colors.primary else palette.border,
                                                ),
                                            ) {
                                                Text(
                                                    text = option.label,
                                                    color = optPal.title,
                                                    fontSize = 11.5.sp,
                                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            HorizontalDivider(thickness = 0.6.dp, color = palette.border)
                        }

                        // Expandable Typography Panel
                        if (activeBottomPanel == ReaderBottomPanel.TYPOGRAPHY) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .verticalScroll(rememberScrollState())
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                // Font Size
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text("字号", color = palette.title, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        ReaderToggleChip(
                                            label = "A-",
                                            selected = false,
                                            enabled = config.fontSizeSp > 14f,
                                            palette = palette,
                                            accent = colors.primary,
                                            accentSoft = colors.primarySoft,
                                            onClick = { onUpdateConfig { it.copy(fontSizeSp = it.fontSizeSp - 1.5f) } },
                                        )
                                        Text(
                                            text = "${config.fontSizeSp.toInt()}sp",
                                            color = palette.muted,
                                            fontSize = 12.sp,
                                            fontFamily = FontFamily.Monospace,
                                        )
                                        ReaderToggleChip(
                                            label = "A+",
                                            selected = false,
                                            enabled = config.fontSizeSp < 28f,
                                            palette = palette,
                                            accent = colors.primary,
                                            accentSoft = colors.primarySoft,
                                            onClick = { onUpdateConfig { it.copy(fontSizeSp = it.fontSizeSp + 1.5f) } },
                                        )
                                    }
                                }

                                // Line Height
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text("行距", color = palette.title, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        listOf(1.45f to "紧凑", 1.75f to "舒适", 2.0f to "宽松", 2.15f to "超宽").forEach { (ratio, label) ->
                                            ReaderToggleChip(
                                                label = label,
                                                selected = kotlin.math.abs(config.lineHeightRatio - ratio) < 0.08f,
                                                palette = palette,
                                                accent = colors.primary,
                                                accentSoft = colors.primarySoft,
                                                onClick = { onUpdateConfig { it.copy(lineHeightRatio = ratio) } },
                                            )
                                        }
                                    }
                                }

                                // Paragraph Spacing
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text("段距", color = palette.title, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        listOf(8f to "紧凑", 14f to "适中", 22f to "宽松").forEach { (dpVal, label) ->
                                            ReaderToggleChip(
                                                label = label,
                                                selected = kotlin.math.abs(config.paragraphSpacingDp - dpVal) < 2f,
                                                palette = palette,
                                                accent = colors.primary,
                                                accentSoft = colors.primarySoft,
                                                onClick = { onUpdateConfig { it.copy(paragraphSpacingDp = dpVal) } },
                                            )
                                        }
                                    }
                                }

                                // Horizontal Margins
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text("边距", color = palette.title, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        listOf(12f to "窄", 20f to "适中", 30f to "宽").forEach { (dpVal, label) ->
                                            ReaderToggleChip(
                                                label = label,
                                                selected = kotlin.math.abs(config.horizontalPaddingDp - dpVal) < 2f,
                                                palette = palette,
                                                accent = colors.primary,
                                                accentSoft = colors.primarySoft,
                                                onClick = { onUpdateConfig { it.copy(horizontalPaddingDp = dpVal) } },
                                            )
                                        }
                                    }
                                }

                                // Font Family
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text("字体", color = palette.title, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        ReaderFontStyle.entries.forEach { fs ->
                                            ReaderToggleChip(
                                                label = fs.label,
                                                selected = config.fontStyle == fs,
                                                palette = palette,
                                                accent = colors.primary,
                                                accentSoft = colors.primarySoft,
                                                onClick = { onUpdateConfig { it.copy(fontStyle = fs) } },
                                            )
                                        }
                                    }
                                }

                                // Format & Reading Toggles (2 tidy rows)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    ReaderToggleChip(
                                        label = "首行缩进",
                                        selected = config.firstLineIndent,
                                        palette = palette,
                                        accent = colors.primary,
                                        accentSoft = colors.primarySoft,
                                        onClick = { onUpdateConfig { it.copy(firstLineIndent = !it.firstLineIndent) } },
                                    )
                                    ReaderToggleChip(
                                        label = "加粗",
                                        selected = config.boldText,
                                        palette = palette,
                                        accent = colors.primary,
                                        accentSoft = colors.primarySoft,
                                        onClick = { onUpdateConfig { it.copy(boldText = !it.boldText) } },
                                    )
                                    ReaderToggleChip(
                                        label = "音量翻页",
                                        selected = config.volumeKeyPaging,
                                        palette = palette,
                                        accent = colors.primary,
                                        accentSoft = colors.primarySoft,
                                        onClick = { onUpdateConfig { it.copy(volumeKeyPaging = !it.volumeKeyPaging) } },
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    ReaderToggleChip(
                                        label = "自动下章",
                                        selected = config.autoNextChapter,
                                        palette = palette,
                                        accent = colors.primary,
                                        accentSoft = colors.primarySoft,
                                        onClick = { onUpdateConfig { it.copy(autoNextChapter = !it.autoNextChapter) } },
                                    )
                                    ReaderToggleChip(
                                        label = "预载下章",
                                        selected = config.preloadNextChapter,
                                        palette = palette,
                                        accent = colors.primary,
                                        accentSoft = colors.primarySoft,
                                        onClick = { onUpdateConfig { it.copy(preloadNextChapter = !it.preloadNextChapter) } },
                                    )
                                }
                            }
                            HorizontalDivider(thickness = 0.6.dp, color = palette.border)
                        }

                        // Chapter Navigation Row
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "上一章",
                                color = if (hasPrevChapter) palette.title else palette.muted,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(enabled = hasPrevChapter) {
                                        autoScrolling = false
                                        goPrevChapter()
                                    }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                            val centerMeta = when {
                                config.pageMode == ReaderPageMode.PAGED && pages.isNotEmpty() && state.chapters.size > 1 ->
                                    "第 ${state.currentChapterIndex + 1}/${state.chapters.size} 章 · ${pagerState.currentPage + 1}/${pages.size} 页"
                                config.pageMode == ReaderPageMode.PAGED && pages.isNotEmpty() ->
                                    "第 ${pagerState.currentPage + 1}/${pages.size} 页"
                                state.chapters.size > 1 ->
                                    "第 ${state.currentChapterIndex + 1}/${state.chapters.size} 章 · $scrollProgressPct%"
                                else -> "$scrollProgressPct%"
                            }
                            Text(
                                text = centerMeta,
                                color = palette.muted,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                            )
                            Text(
                                text = when {
                                    !state.isLocalTxt && state.nextPreloaded -> "下一章 ⚡"
                                    !state.isLocalTxt && state.isPreloadingNext -> "下一章…"
                                    else -> "下一章"
                                },
                                color = if (hasNextChapter) colors.primary else palette.muted,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(enabled = hasNextChapter) {
                                        autoScrolling = false
                                        goNextChapter()
                                    }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }

                        // 5-Action Legado-style Quick Bar
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ReaderQuickActionButton(
                                icon = Icons.AutoMirrored.Rounded.FormatListBulleted,
                                label = "目录",
                                active = false,
                                enabled = hasTocEntry,
                                palette = palette,
                                accent = colors.primary,
                                onClick = {
                                    chapterFilter = ""
                                    tocOpen = true
                                    onRequestWebToc()
                                },
                            )
                            ReaderQuickActionButton(
                                icon = if (autoScrolling) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                label = if (autoScrolling) "暂停滚动" else "自动阅读",
                                active = autoScrolling,
                                palette = palette,
                                accent = colors.primary,
                                onClick = {
                                    autoScrolling = !autoScrolling
                                    if (autoScrolling) {
                                        activeBottomPanel = ReaderBottomPanel.NONE
                                        chromeVisible = false
                                    }
                                },
                            )
                            ReaderQuickActionButton(
                                icon = Icons.Rounded.Brightness6,
                                label = "亮度",
                                active = activeBottomPanel == ReaderBottomPanel.BRIGHTNESS,
                                palette = palette,
                                accent = colors.primary,
                                onClick = {
                                    activeBottomPanel = if (activeBottomPanel == ReaderBottomPanel.BRIGHTNESS) {
                                        ReaderBottomPanel.NONE
                                    } else {
                                        ReaderBottomPanel.BRIGHTNESS
                                    }
                                },
                            )
                            ReaderQuickActionButton(
                                icon = if (config.pageMode == ReaderPageMode.PAGED) Icons.Rounded.ViewStream else Icons.Rounded.AutoStories,
                                label = if (config.pageMode == ReaderPageMode.PAGED) "滚屏" else "翻页",
                                active = config.pageMode == ReaderPageMode.PAGED,
                                palette = palette,
                                accent = colors.primary,
                                onClick = {
                                    val nextMode = if (config.pageMode == ReaderPageMode.SCROLL) {
                                        ReaderPageMode.PAGED
                                    } else {
                                        ReaderPageMode.SCROLL
                                    }
                                    onUpdateConfig { it.copy(pageMode = nextMode) }
                                },
                            )
                            ReaderQuickActionButton(
                                icon = KinoIcons.FormatSize,
                                label = "排版",
                                active = activeBottomPanel == ReaderBottomPanel.TYPOGRAPHY,
                                palette = palette,
                                accent = colors.primary,
                                onClick = {
                                    activeBottomPanel = if (activeBottomPanel == ReaderBottomPanel.TYPOGRAPHY) {
                                        ReaderBottomPanel.NONE
                                    } else {
                                        ReaderBottomPanel.TYPOGRAPHY
                                    }
                                },
                            )
                        }
                    }
                }
            }

            // Full-Text Search Results Overlay
            if (searchOpen && searchResultsListOpen && (activeSearchQuery.isNotEmpty() || isSearching)) {
                LaunchedEffect(searchResultsListOpen, searchMatches) {
                    if (searchResultsListOpen && searchMatches.isNotEmpty()) {
                        searchResultsListState.scrollToItem(activeMatchIdx.coerceIn(0, searchMatches.lastIndex))
                    }
                }
                Surface(
                    color = palette.background,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = 98.dp),
                ) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(palette.surface)
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            val summaryText = when {
                                isSearching -> "正在搜索全文…"
                                searchMatches.isEmpty() -> "未找到匹配内容"
                                else -> "共 ${searchMatches.size}${if (searchMatches.size >= 500) "+" else ""} 处匹配 · 点击跳转"
                            }
                            Text(text = summaryText, color = palette.muted, fontSize = 12.sp)
                            Surface(
                                onClick = { searchResultsListOpen = false },
                                shape = CircleShape,
                                color = palette.background,
                                border = BorderStroke(0.6.dp, palette.border),
                            ) {
                                Text(
                                    text = "收起",
                                    color = palette.title,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                )
                            }
                        }
                        HorizontalDivider(thickness = 0.6.dp, color = palette.border)
                        if (isSearching) {
                            KinoLinearProgressBar(
                                progress = null,
                                color = colors.primary,
                                trackColor = palette.border,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(3.dp),
                            )
                        } else if (searchMatches.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 24.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "未找到与「$activeSearchQuery」匹配的内容",
                                    color = palette.muted,
                                    fontSize = 13.5.sp,
                                )
                            }
                        } else {
                            LazyColumn(
                                state = searchResultsListState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(vertical = 6.dp),
                            ) {
                                itemsIndexed(searchMatches) { idx, hit ->
                                    if (idx > 0) {
                                        HorizontalDivider(
                                            thickness = 0.6.dp,
                                            color = palette.border,
                                            modifier = Modifier.padding(horizontal = 16.dp),
                                        )
                                    }
                                    val isSelected = idx == activeMatchIdx
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(if (isSelected) colors.primary.copy(alpha = 0.08f) else Color.Transparent)
                                            .clickable { selectMatch(idx, closeList = true) }
                                            .padding(horizontal = 16.dp, vertical = 12.dp),
                                        verticalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Text(
                                                text = hit.chapterTitle.ifBlank { "第 ${hit.chapterIndex + 1} 章" },
                                                color = if (isSelected) colors.primary else palette.muted,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f),
                                            )
                                            if (hit.chapterIndex == state.currentChapterIndex) {
                                                Text(
                                                    text = "当前章",
                                                    color = colors.primary,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                )
                                            }
                                            Text(
                                                text = "#${idx + 1}",
                                                color = palette.muted,
                                                fontSize = 11.sp,
                                                fontFamily = FontFamily.Monospace,
                                            )
                                        }
                                        Text(
                                            text = buildHighlightedReaderText(
                                                text = hit.snippet,
                                                query = activeSearchQuery,
                                                isActiveBlock = false,
                                                activeStart = -1,
                                                activeEnd = -1,
                                                passiveHighlightBg = colors.warning.copy(alpha = 0.34f),
                                                activeHighlightBg = colors.primary,
                                                activeTextColor = Color.White,
                                            ),
                                            color = palette.body,
                                            fontSize = 13.5.sp,
                                            lineHeight = 20.sp,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (tocOpen) {
        val visibleChapters = remember(state.chapters, chapterFilter, tocReversed) {
            val f = chapterFilter.trim().lowercase()
            val filtered = if (f.isEmpty()) state.chapters else state.chapters.filter { it.title.lowercase().contains(f) }
            if (tocReversed) filtered.asReversed() else filtered
        }
        val tocListState = rememberLazyListState()
        LaunchedEffect(tocOpen, state.chapters.size, state.currentChapterIndex) {
            if (tocOpen && chapterFilter.isBlank() && visibleChapters.isNotEmpty()) {
                val target = visibleChapters.indexOfFirst { it.index == state.currentChapterIndex }
                if (target >= 0) {
                    tocListState.scrollToItem(target)
                }
            }
        }
        val tocTitle = if (state.chapters.isNotEmpty()) "章节目录（${state.chapters.size}）" else "章节目录"
        KinoModalBottomSheet(
            onDismiss = { tocOpen = false },
            title = tocTitle,
        ) { hide ->
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (state.tocLoading) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(text = "正在抓取网页章节目录…", color = colors.textMuted, fontSize = 12.sp)
                        KinoLinearProgressBar(
                            progress = null,
                            color = colors.primary,
                            trackColor = colors.surfaceTrack,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp),
                        )
                    }
                }
                if (state.chapters.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        KinoTextField(
                            value = chapterFilter,
                            onValueChange = { chapterFilter = it },
                            placeholder = "筛选章节标题…",
                            modifier = Modifier.weight(1f),
                        )
                        Surface(
                            onClick = {
                                tocReversed = !tocReversed
                                scope.launch { tocListState.scrollToItem(0) }
                            },
                            shape = CircleShape,
                            color = if (tocReversed) colors.primarySoft else colors.surfaceSubtle,
                            border = BorderStroke(
                                0.6.dp,
                                if (tocReversed) colors.primary.copy(alpha = 0.45f) else colors.borderHairline,
                            ),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.SwapVert,
                                    contentDescription = if (tocReversed) "切换为正序" else "切换为倒序",
                                    tint = if (tocReversed) colors.primary else colors.textSecondary,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = if (tocReversed) "倒序" else "正序",
                                    color = if (tocReversed) colors.primaryDeep else colors.textSecondary,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }
                }
                if (!state.isLocalTxt && !state.tocLoading && state.chapters.isEmpty()) {
                    KinoCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(text = "未能自动解析出目录列表", color = colors.textSecondary, fontSize = 13.sp)
                            if (state.tocUrl.isNotBlank()) {
                                Surface(
                                    onClick = {
                                        hide()
                                        onOpenTocInBrowser()
                                    },
                                    shape = CircleShape,
                                    color = colors.primarySoft,
                                ) {
                                    Text(
                                        text = "在原网页打开目录",
                                        color = colors.primaryDeep,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                    )
                                }
                            }
                        }
                    }
                } else if (state.chapters.isNotEmpty() && visibleChapters.isEmpty()) {
                    KinoCard(modifier = Modifier.fillMaxWidth()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 22.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(text = "未找到匹配的章节", color = colors.textSecondary, fontSize = 13.sp)
                        }
                    }
                } else if (visibleChapters.isNotEmpty()) {
                    KinoCard(modifier = Modifier.fillMaxWidth()) {
                        LazyColumn(
                            state = tocListState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(340.dp),
                        ) {
                            itemsIndexed(visibleChapters, key = { _, ch -> ch.index }) { rowIdx, ch ->
                                val isCurrent = ch.index == state.currentChapterIndex
                                if (rowIdx > 0) {
                                    KinoDivider(horizontalInset = 14.dp)
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            hide()
                                            autoScrolling = false
                                            when {
                                                state.isLocalTxt -> onSelectChapter(ch.index, 0)
                                                ch.url.isNotBlank() -> onOpenWebChapter(ch.url)
                                                ch.anchorBlockIndex >= 0 -> {
                                                    if (config.pageMode == ReaderPageMode.PAGED) {
                                                        pendingPagedJumpBlock = ch.anchorBlockIndex
                                                    } else {
                                                        scope.launch {
                                                            listState.animateScrollToItem((ch.anchorBlockIndex + 1).coerceAtLeast(0))
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = ch.title,
                                        color = if (isCurrent) colors.primary else colors.textPrimary,
                                        fontSize = 13.5.sp,
                                        fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (isCurrent) {
                                        Text(
                                            text = "当前",
                                            color = colors.primary,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(start = 8.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (purifySheetOpen) {
        ReaderPurifySheet(
            currentHost = if (state.isLocalTxt) "" else ReaderRuleEngine.extractHost(state.sourceUrl),
            purifiedHitCount = state.purifiedHitCount,
            rules = replaceRules,
            onUpsert = onUpsertReplaceRule,
            onToggle = onToggleReplaceRule,
            onDelete = onDeleteReplaceRule,
            onResetBuiltIn = onResetBuiltInReplaceRules,
            onDismiss = { purifySheetOpen = false },
        )
    }

    if (siteRuleSheetOpen && !state.isLocalTxt) {
        ReaderSiteRuleSheet(
            currentHost = ReaderRuleEngine.extractHost(state.sourceUrl),
            currentUrl = state.sourceUrl,
            matchedRuleName = state.matchedRuleName,
            rules = siteRules,
            onUpsert = onUpsertSiteRule,
            onToggle = onToggleSiteRule,
            onDelete = onDeleteSiteRule,
            onDismiss = { siteRuleSheetOpen = false },
        )
    }
}

@Composable
private fun ReaderPurifySheet(
    currentHost: String,
    purifiedHitCount: Int,
    rules: List<ReaderReplaceRule>,
    onUpsert: (ReaderReplaceRule) -> Unit,
    onToggle: (String, Boolean) -> Unit,
    onDelete: (String) -> Unit,
    onResetBuiltIn: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = KinoTheme.colors
    var editingRule by remember { mutableStateOf<ReaderReplaceRule?>(null) }
    var editorOpen by remember { mutableStateOf(false) }

    var draftName by remember { mutableStateOf("") }
    var draftPattern by remember { mutableStateOf("") }
    var draftReplacement by remember { mutableStateOf("") }
    var draftIsRegex by remember { mutableStateOf(false) }
    var draftScopeToHost by remember { mutableStateOf(false) }
    var draftApplyTitle by remember { mutableStateOf(false) }

    val validationError = remember(draftPattern, draftIsRegex) {
        if (!editorOpen) null else ReaderRuleEngine.validateReplaceRule(draftPattern, draftIsRegex)
    }

    fun openEditor(rule: ReaderReplaceRule?) {
        editingRule = rule
        draftName = rule?.name.orEmpty()
        draftPattern = rule?.pattern.orEmpty()
        draftReplacement = rule?.replacement.orEmpty()
        draftIsRegex = rule?.isRegex ?: false
        draftScopeToHost = rule?.scopeHost?.isNotBlank() == true
        draftApplyTitle = rule?.applyToTitle ?: false
        editorOpen = true
    }

    KinoModalBottomSheet(
        onDismiss = onDismiss,
        title = if (editorOpen) (if (editingRule == null) "新建净化规则" else "编辑净化规则") else "正文净化替换",
        subtitle = if (editorOpen) {
            "支持普通文本或正则替换，保存后立即对当前章节生效"
        } else {
            if (purifiedHitCount > 0) "当前章节已净化 $purifiedHitCount 处内容" else "自动去除零宽字符、小说尾注广告与自定义内容"
        },
    ) {
        if (editorOpen) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                KinoTextField(
                    value = draftName,
                    onValueChange = { draftName = it },
                    placeholder = "规则名称（可选）",
                    modifier = Modifier.fillMaxWidth(),
                )
                KinoTextField(
                    value = draftPattern,
                    onValueChange = { draftPattern = it },
                    placeholder = if (draftIsRegex) "正则表达式，例如：广告.*$" else "要查找/移除的文本",
                    singleLine = false,
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (validationError != null && draftPattern.isNotEmpty()) {
                    Text(
                        text = validationError,
                        color = colors.error,
                        fontSize = 11.5.sp,
                    )
                }
                KinoTextField(
                    value = draftReplacement,
                    onValueChange = { draftReplacement = it },
                    placeholder = "替换为（留空表示删除）",
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SheetOptionChip(
                        label = "正则匹配",
                        selected = draftIsRegex,
                        onClick = { draftIsRegex = !draftIsRegex },
                    )
                    if (currentHost.isNotBlank()) {
                        SheetOptionChip(
                            label = "仅当前站点",
                            selected = draftScopeToHost,
                            onClick = { draftScopeToHost = !draftScopeToHost },
                        )
                    }
                    SheetOptionChip(
                        label = "作用于标题",
                        selected = draftApplyTitle,
                        onClick = { draftApplyTitle = !draftApplyTitle },
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp, bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        onClick = { editorOpen = false },
                        shape = CircleShape,
                        color = colors.surfaceSubtle,
                        modifier = Modifier.weight(1f),
                    ) {
                        Box(
                            modifier = Modifier.padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("返回", color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                    val canSave = validationError == null
                    Surface(
                        onClick = {
                            if (!canSave) return@Surface
                            val base = editingRule
                            val scope = if (draftScopeToHost && currentHost.isNotBlank()) currentHost else (base?.scopeHost?.takeIf { draftScopeToHost }.orEmpty())
                            onUpsert(
                                ReaderReplaceRule(
                                    id = base?.id ?: UUID.randomUUID().toString(),
                                    name = draftName.trim().ifBlank { draftPattern.trim().take(18) },
                                    pattern = draftPattern,
                                    replacement = draftReplacement,
                                    isRegex = draftIsRegex,
                                    enabled = base?.enabled ?: true,
                                    scopeHost = scope,
                                    applyToTitle = draftApplyTitle,
                                    isBuiltIn = base?.isBuiltIn ?: false,
                                ),
                            )
                            editorOpen = false
                        },
                        enabled = canSave,
                        shape = CircleShape,
                        color = if (canSave) colors.primary else colors.surfaceTrack,
                        modifier = Modifier.weight(1f),
                    ) {
                        Box(
                            modifier = Modifier.padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "保存并应用",
                                color = if (canSave) colors.onPrimary else colors.textMuted,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        onClick = { openEditor(null) },
                        shape = CircleShape,
                        color = colors.primarySoft,
                        border = BorderStroke(0.8.dp, colors.primary.copy(alpha = 0.45f)),
                    ) {
                        Text(
                            text = "+ 新建规则",
                            color = colors.primary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                    Surface(
                        onClick = onResetBuiltIn,
                        shape = CircleShape,
                        color = colors.surfaceSubtle,
                    ) {
                        Text(
                            text = "重置内置规则",
                            color = colors.textSecondary,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false),
                    contentPadding = PaddingValues(vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(rules, key = { _, r -> r.id }) { _, rule ->
                        KinoCard(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { openEditor(rule) },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(3.dp),
                                ) {
                                    Text(
                                        text = rule.name.ifBlank { rule.pattern },
                                        color = colors.textPrimary,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val badge = buildList {
                                        if (rule.isBuiltIn) add("内置")
                                        add(if (rule.isRegex) "正则" else "文本")
                                        add(if (rule.scopeHost.isBlank()) "全局" else rule.scopeHost)
                                    }.joinToString(" · ")
                                    Text(
                                        text = "$badge  |  ${rule.pattern}",
                                        color = colors.textSecondary,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        fontFamily = FontFamily.Monospace,
                                    )
                                }
                                if (!rule.isBuiltIn) {
                                    KinoIconButton(
                                        icon = Icons.Rounded.DeleteOutline,
                                        contentDescription = "删除规则",
                                        tint = colors.error,
                                        visualSize = 30.dp,
                                        iconSize = 17.dp,
                                        onClick = { onDelete(rule.id) },
                                    )
                                }
                                KinoSwitch(
                                    checked = rule.enabled,
                                    onCheckedChange = { onToggle(rule.id, it) },
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
            }
        }
    }
}

@Composable
private fun ReaderSiteRuleSheet(
    currentHost: String,
    currentUrl: String,
    matchedRuleName: String,
    rules: List<ReaderSiteRule>,
    onUpsert: (ReaderSiteRule) -> Unit,
    onToggle: (String, Boolean) -> Unit,
    onDelete: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = KinoTheme.colors
    val presets = remember { ReaderRuleEngine.siteRulePresets() }
    var editingRule by remember { mutableStateOf<ReaderSiteRule?>(null) }
    var editorOpen by remember { mutableStateOf(false) }

    var draftName by remember { mutableStateOf("") }
    var draftHost by remember { mutableStateOf("") }
    var draftTitleSel by remember { mutableStateOf("") }
    var draftContentSel by remember { mutableStateOf("") }
    var draftRemoveSel by remember { mutableStateOf("") }
    var draftPrevSel by remember { mutableStateOf("") }
    var draftNextSel by remember { mutableStateOf("") }
    var draftTocSel by remember { mutableStateOf("") }

    fun openEditor(rule: ReaderSiteRule?) {
        editingRule = rule
        draftName = rule?.name.orEmpty()
        draftHost = rule?.hostPattern?.ifBlank { currentHost } ?: currentHost
        draftTitleSel = rule?.titleSelector.orEmpty()
        draftContentSel = rule?.contentSelector.orEmpty()
        draftRemoveSel = rule?.removeSelectors.orEmpty()
        draftPrevSel = rule?.prevSelector.orEmpty()
        draftNextSel = rule?.nextSelector.orEmpty()
        draftTocSel = rule?.tocSelector.orEmpty()
        editorOpen = true
    }

    fun applyPreset(preset: ReaderRuleEngine.SiteRulePreset) {
        if (draftName.isBlank()) draftName = preset.name
        if (draftHost.isBlank()) draftHost = currentHost
        draftTitleSel = preset.titleSelector
        draftContentSel = preset.contentSelector
        draftRemoveSel = preset.removeSelectors
        draftPrevSel = preset.prevSelector
        draftNextSel = preset.nextSelector
        draftTocSel = preset.tocSelector
    }

    KinoModalBottomSheet(
        onDismiss = onDismiss,
        title = if (editorOpen) (if (editingRule == null) "新建站点阅读规则" else "编辑站点阅读规则") else "站点阅读规则",
        subtitle = if (matchedRuleName.isNotBlank()) {
            "当前站点：$currentHost · 已生效：$matchedRuleName"
        } else {
            "当前站点：${currentHost.ifBlank { "未知" }} · 默认智能提取"
        },
    ) {
        if (editorOpen) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 500.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("常用模板（一键填入）", color = colors.textSecondary, fontSize = 11.5.sp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    presets.forEach { preset ->
                        SheetOptionChip(
                            label = preset.label,
                            selected = false,
                            onClick = { applyPreset(preset) },
                        )
                    }
                }
                KinoTextField(
                    value = draftName,
                    onValueChange = { draftName = it },
                    placeholder = "规则名称",
                    modifier = Modifier.fillMaxWidth(),
                )
                KinoTextField(
                    value = draftHost,
                    onValueChange = { draftHost = it },
                    placeholder = "匹配域名（如 *.example.com，支持逗号分隔）",
                    modifier = Modifier.fillMaxWidth(),
                )
                KinoTextField(
                    value = draftContentSel,
                    onValueChange = { draftContentSel = it },
                    placeholder = "正文容器 CSS 选择器（如 #content, .txtnav）",
                    modifier = Modifier.fillMaxWidth(),
                )
                KinoTextField(
                    value = draftTitleSel,
                    onValueChange = { draftTitleSel = it },
                    placeholder = "标题 CSS 选择器（可选，如 .bookname h1）",
                    modifier = Modifier.fillMaxWidth(),
                )
                KinoTextField(
                    value = draftRemoveSel,
                    onValueChange = { draftRemoveSel = it },
                    placeholder = "排除元素 CSS 选择器（每行一个，不改动原网页）",
                    singleLine = false,
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
                KinoTextField(
                    value = draftPrevSel,
                    onValueChange = { draftPrevSel = it },
                    placeholder = "上一章链接选择器（可选）",
                    modifier = Modifier.fillMaxWidth(),
                )
                KinoTextField(
                    value = draftNextSel,
                    onValueChange = { draftNextSel = it },
                    placeholder = "下一章链接选择器（可选）",
                    modifier = Modifier.fillMaxWidth(),
                )
                KinoTextField(
                    value = draftTocSel,
                    onValueChange = { draftTocSel = it },
                    placeholder = "目录链接选择器（可选）",
                    modifier = Modifier.fillMaxWidth(),
                )
                val canSave = draftHost.isNotBlank() && (
                    draftTitleSel.isNotBlank() ||
                        draftContentSel.isNotBlank() ||
                        draftRemoveSel.isNotBlank() ||
                        draftPrevSel.isNotBlank() ||
                        draftNextSel.isNotBlank() ||
                        draftTocSel.isNotBlank()
                    )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp, bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        onClick = { editorOpen = false },
                        shape = CircleShape,
                        color = colors.surfaceSubtle,
                        modifier = Modifier.weight(1f),
                    ) {
                        Box(
                            modifier = Modifier.padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("返回", color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                    Surface(
                        onClick = {
                            if (!canSave) return@Surface
                            val base = editingRule
                            onUpsert(
                                ReaderSiteRule(
                                    id = base?.id ?: UUID.randomUUID().toString(),
                                    name = draftName.trim().ifBlank { draftHost.trim() },
                                    hostPattern = draftHost.trim(),
                                    enabled = base?.enabled ?: true,
                                    titleSelector = draftTitleSel.trim(),
                                    contentSelector = draftContentSel.trim(),
                                    removeSelectors = draftRemoveSel.trim(),
                                    prevSelector = draftPrevSel.trim(),
                                    nextSelector = draftNextSel.trim(),
                                    tocSelector = draftTocSel.trim(),
                                    isBuiltIn = base?.isBuiltIn ?: false,
                                ),
                            )
                            editorOpen = false
                        },
                        enabled = canSave,
                        shape = CircleShape,
                        color = if (canSave) colors.primary else colors.surfaceTrack,
                        modifier = Modifier.weight(1f),
                    ) {
                        Box(
                            modifier = Modifier.padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "保存并重提",
                                color = if (canSave) colors.onPrimary else colors.textMuted,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        onClick = { openEditor(null) },
                        shape = CircleShape,
                        color = colors.primarySoft,
                        border = BorderStroke(0.8.dp, colors.primary.copy(alpha = 0.45f)),
                    ) {
                        Text(
                            text = "+ 为当前站点新建",
                            color = colors.primary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
                if (rules.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 28.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "暂无自定义站点规则，点击上方按钮或选择模板快速添加",
                            color = colors.textSecondary,
                            fontSize = 12.5.sp,
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false),
                        contentPadding = PaddingValues(vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        itemsIndexed(rules, key = { _, r -> r.id }) { _, rule ->
                            val isActiveMatch = rule.enabled && ReaderRuleEngine.matchesHostPattern(rule.hostPattern, currentUrl)
                            KinoCard(
                                modifier = Modifier.fillMaxWidth(),
                                onClick = { openEditor(rule) },
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(3.dp),
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Text(
                                                text = rule.name,
                                                color = colors.textPrimary,
                                                fontSize = 13.5.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            if (isActiveMatch) {
                                                Text(
                                                    text = "当前匹配",
                                                    color = colors.primary,
                                                    fontSize = 10.5.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                )
                                            }
                                        }
                                        Text(
                                            text = rule.hostPattern + if (rule.contentSelector.isNotBlank()) " · ${rule.contentSelector}" else "",
                                            color = colors.textSecondary,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            fontFamily = FontFamily.Monospace,
                                        )
                                    }
                                    KinoIconButton(
                                        icon = Icons.Rounded.DeleteOutline,
                                        contentDescription = "删除站点规则",
                                        tint = colors.error,
                                        visualSize = 30.dp,
                                        iconSize = 17.dp,
                                        onClick = { onDelete(rule.id) },
                                    )
                                    KinoSwitch(
                                        checked = rule.enabled,
                                        onCheckedChange = { onToggle(rule.id, it) },
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
            }
        }
    }
}

@Composable
private fun SheetOptionChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = KinoTheme.colors
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) colors.primarySoft else colors.surfaceSubtle,
        border = BorderStroke(0.8.dp, if (selected) colors.primary else colors.borderHairline),
    ) {
        Text(
            text = label,
            color = if (selected) colors.primary else colors.textPrimary,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun ReaderChapterHeaderBlock(
    title: String,
    metaLine: String,
    palette: ReaderPalette,
    fontSizeSp: Float,
    fontFamily: FontFamily,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            color = palette.title,
            fontSize = (fontSizeSp + 6f).sp,
            lineHeight = ((fontSizeSp + 6f) * 1.35f).sp,
            fontWeight = FontWeight.Bold,
            fontFamily = fontFamily,
        )
        if (metaLine.isNotBlank()) {
            Text(
                text = metaLine,
                color = palette.muted,
                fontSize = 12.5.sp,
                fontFamily = fontFamily,
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        HorizontalDivider(thickness = 0.6.dp, color = palette.border)
    }
}

@Composable
private fun ReaderImageBlock(
    src: String,
    caption: String,
    palette: ReaderPalette,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        AsyncImage(
            model = src,
            contentDescription = caption.ifBlank { null },
            contentScale = ContentScale.FillWidth,
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 640.dp)
                .clip(RoundedCornerShape(10.dp)),
        )
        if (caption.isNotBlank()) {
            Text(text = caption, color = palette.muted, fontSize = 11.5.sp)
        }
    }
}

@Composable
private fun ReaderStyledTextBlock(
    type: String,
    styledText: AnnotatedString,
    palette: ReaderPalette,
    fontSizeSp: Float,
    lineHeightRatio: Float,
    fontFamily: FontFamily,
    bodyWeight: FontWeight,
) {
    when (type) {
        "h2" -> {
            Text(
                text = styledText,
                color = palette.title,
                fontSize = (fontSizeSp + 2.5f).sp,
                lineHeight = ((fontSizeSp + 2.5f) * 1.4f).sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = fontFamily,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        "quote" -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.surface)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                Text(
                    text = styledText,
                    color = palette.muted,
                    fontSize = (fontSizeSp - 0.5f).sp,
                    lineHeight = ((fontSizeSp - 0.5f) * lineHeightRatio).sp,
                    fontFamily = fontFamily,
                    fontWeight = bodyWeight,
                )
            }
        }
        "code" -> {
            Surface(
                color = palette.codeBg,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(0.6.dp, palette.border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = styledText,
                    color = palette.body,
                    fontSize = (fontSizeSp - 3f).coerceAtLeast(12f).sp,
                    lineHeight = ((fontSizeSp - 3f).coerceAtLeast(12f) * 1.45f).sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }
        else -> {
            Text(
                text = styledText,
                color = palette.body,
                fontSize = fontSizeSp.sp,
                lineHeight = (fontSizeSp * lineHeightRatio).sp,
                fontFamily = fontFamily,
                fontWeight = bodyWeight,
            )
        }
    }
}

@Composable
private fun ReaderToggleChip(
    label: String,
    selected: Boolean,
    enabled: Boolean = true,
    palette: ReaderPalette,
    accent: Color,
    accentSoft: Color,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = if (selected) accentSoft else palette.background,
        border = BorderStroke(0.8.dp, if (selected) accent else palette.border),
    ) {
        Text(
            text = label,
            color = when {
                !enabled -> palette.muted.copy(alpha = 0.5f)
                selected -> accent
                else -> palette.title
            },
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun ReaderQuickActionButton(
    icon: ImageVector,
    label: String,
    active: Boolean,
    enabled: Boolean = true,
    palette: ReaderPalette,
    accent: Color,
    onClick: () -> Unit,
) {
    val tint = when {
        !enabled -> palette.muted.copy(alpha = 0.45f)
        active -> accent
        else -> palette.title
    }
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = label,
            color = tint,
            fontSize = 11.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

private fun buildHighlightedReaderText(
    text: String,
    query: String,
    isActiveBlock: Boolean,
    activeStart: Int,
    activeEnd: Int,
    passiveHighlightBg: Color,
    activeHighlightBg: Color,
    activeTextColor: Color,
): AnnotatedString {
    if (query.isBlank()) return AnnotatedString(text)
    return buildAnnotatedString {
        append(text)
        var from = 0
        while (from < text.length) {
            val hit = text.indexOf(query, startIndex = from, ignoreCase = true)
            if (hit < 0) break
            val end = hit + query.length
            val isFocused = isActiveBlock && hit == activeStart && end == activeEnd
            addStyle(
                style = SpanStyle(
                    background = if (isFocused) activeHighlightBg else passiveHighlightBg,
                    color = if (isFocused) activeTextColor else Color.Unspecified,
                    fontWeight = if (isFocused) FontWeight.SemiBold else FontWeight.Normal,
                ),
                start = hit,
                end = end,
            )
            from = end
        }
    }
}
