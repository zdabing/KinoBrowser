package com.zweb.browser.ui

import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.placeCursorAtEnd
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.zweb.browser.model.BookmarkItem
import com.zweb.browser.model.BrowserTab
import com.zweb.browser.model.ClosedTabUndo
import com.zweb.browser.model.RecentlyClosedTab
import com.zweb.browser.ui.components.KinoBadgePill
import com.zweb.browser.ui.components.KinoBrandIcon
import com.zweb.browser.ui.components.KinoCard
import com.zweb.browser.ui.components.KinoDivider
import com.zweb.browser.ui.components.KinoEmptyStateCard
import com.zweb.browser.ui.components.KinoIconButton
import com.zweb.browser.ui.components.KinoIcons
import com.zweb.browser.ui.components.KinoModalBottomSheet
import com.zweb.browser.ui.components.KinoSegmentedControl
import com.zweb.browser.ui.components.KinoSiteFavicon
import com.zweb.browser.ui.components.KinoTopBarActionPill
import com.zweb.browser.ui.theme.KinoTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.runtime.snapshotFlow

@Composable
fun TabsOverlayScreen(
    tabs: List<BrowserTab>,
    activeIndex: Int,
    bookmarks: List<BookmarkItem> = emptyList(),
    closedTabUndo: ClosedTabUndo? = null,
    recentlyClosedTabs: List<RecentlyClosedTab> = emptyList(),
    onUndoCloseTab: () -> Unit = {},
    onRestoreRecentlyClosed: (String) -> Unit = {},
    onClearRecentlyClosed: () -> Unit = {},
    onDismiss: () -> Unit,
    onSelectTab: (Int) -> Unit,
    onCloseTab: (Int) -> Unit,
    onCloseAll: (incognitoOnly: Boolean) -> Unit,
    onNewTab: (incognito: Boolean) -> Unit,
    onNavigateQuery: (String) -> Unit,
) {
    val context = LocalContext.current
    val colors = KinoTheme.colors
    var modeIndex by remember {
        mutableIntStateOf(if (tabs.getOrNull(activeIndex)?.isIncognito == true) 1 else 0)
    }
    var debouncedQuery by remember { mutableStateOf("") }
    var recentlyClosedSheetOpen by remember { mutableStateOf(false) }

    val clipboardUrl = remember {
        runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val text = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
            if (text.startsWith("http://") || text.startsWith("https://")) text else null
        }.getOrNull()
    }

    val isIncognitoMode = modeIndex == 1
    val normalCount = tabs.count { !it.isIncognito }
    val incognitoCount = tabs.count { it.isIncognito }
    val speedDialBookmarks = remember(bookmarks) {
        val pinned = bookmarks.filter { it.pinnedToHome }
        (if (pinned.isNotEmpty()) pinned else bookmarks).take(4)
    }
    val indexedVisibleTabs = remember(tabs, isIncognitoMode, debouncedQuery) {
        val q = debouncedQuery
        tabs.mapIndexed { idx, tab -> idx to tab }
            .filter { (_, tab) -> tab.isIncognito == isIncognitoMode }
            .filter { (_, tab) ->
                q.isEmpty() ||
                    tab.title.lowercase().contains(q) ||
                    tab.url.lowercase().contains(q)
            }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .imePadding(),
    ) {
        // Top Segmented Switcher Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            KinoSegmentedControl(
                items = listOf(
                    "常规标签 · $normalCount",
                    if (incognitoCount > 0) "无痕 · $incognitoCount" else "无痕浏览",
                ),
                selectedIndex = modeIndex,
                onSelect = { modeIndex = it },
                modifier = Modifier.weight(1f),
            )
            if (!isIncognitoMode && recentlyClosedTabs.isNotEmpty()) {
                KinoTopBarActionPill(
                    text = "最近关闭 ${recentlyClosedTabs.size}",
                    leadingIcon = KinoIcons.History,
                    containerColor = colors.surfaceCard,
                    contentColor = colors.textPrimary,
                    onClick = { recentlyClosedSheetOpen = true },
                )
            }
        }

        // 2-Column Tab Preview Cards Grid
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            if (indexedVisibleTabs.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    KinoEmptyStateCard(
                        icon = if (isIncognitoMode) KinoIcons.Incognito else KinoIcons.Globe,
                        title = if (isIncognitoMode) "暂无无痕标签页" else "未找到匹配标签页",
                        description = if (isIncognitoMode) {
                            "无痕浏览不会保存访问历史与 Cookie，退出标签即自动清除痕迹。"
                        } else {
                            "点击底部“+”新建标签页，或在下方搜索框直接输入网址访问。"
                        },
                        actionLabel = if (isIncognitoMode) "新建无痕标签" else "新建标签页",
                        actionIcon = KinoIcons.Plus,
                        onAction = {
                            onNewTab(isIncognitoMode)
                            onDismiss()
                        },
                    )
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(indexedVisibleTabs, key = { (_, tab) -> tab.id }) { (realIndex, tab) ->
                        TabPreviewCard(
                            tab = tab,
                            selected = realIndex == activeIndex,
                            speedDialBookmarks = speedDialBookmarks,
                            onSelect = {
                                onSelectTab(realIndex)
                                onDismiss()
                            },
                            onClose = { onCloseTab(realIndex) },
                        )
                    }
                }
            }
        }

        // Quick Clipboard Chip
        if (!clipboardUrl.isNullOrBlank()) {
            Surface(
                onClick = {
                    onNavigateQuery(clipboardUrl)
                    onDismiss()
                },
                shape = CircleShape,
                color = colors.surfaceCard,
                border = BorderStroke(1.dp, colors.borderHairline),
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentPaste,
                        contentDescription = null,
                        tint = colors.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = "粘贴并访问：$clipboardUrl",
                        color = colors.textSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        if (closedTabUndo != null) {
            Surface(
                shape = CircleShape,
                color = colors.surfaceCard,
                border = BorderStroke(0.6.dp, colors.borderHairline),
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "已关闭「${closedTabUndo.tab.title.take(16)}」",
                        color = colors.textPrimary,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    KinoTopBarActionPill(
                        text = "撤销",
                        containerColor = colors.primarySoft,
                        contentColor = colors.primaryDeep,
                        onClick = onUndoCloseTab,
                    )
                }
            }
        }

        // Bottom Focused Omnibox & 3-Slot Action Dock
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surfaceCard),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(0.6.dp)
                    .background(colors.borderHairline),
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TabsSearchBarLeaf(
                    onDebouncedQueryChanged = { debouncedQuery = it },
                    onNavigateQuery = { q ->
                        onNavigateQuery(q)
                        onDismiss()
                    },
                )

                // 3-Slot Thumb Action Bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "关闭全部",
                        color = colors.textSecondary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { onCloseAll(isIncognitoMode) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    )

                    Box(
                        modifier = Modifier
                            .size(50.dp)
                            .shadow(if (colors.isDark) 0.dp else 8.dp, CircleShape, ambientColor = colors.primary)
                            .clip(CircleShape)
                            .background(colors.primary)
                            .clickable {
                                onNewTab(isIncognitoMode)
                                onDismiss()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = KinoIcons.Plus,
                            contentDescription = "新建标签页",
                            tint = colors.onPrimary,
                            modifier = Modifier.size(24.dp),
                        )
                    }

                    Surface(
                        onClick = onDismiss,
                        shape = CircleShape,
                        color = colors.primarySoft,
                    ) {
                        Text(
                            text = "完成",
                            color = colors.primaryDeep,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp),
                        )
                    }
                }
            }
        }
    }

    if (recentlyClosedSheetOpen) {
        KinoModalBottomSheet(
            onDismiss = { recentlyClosedSheetOpen = false },
            title = "最近关闭的标签页",
        ) { hide ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    Text(
                        text = "清空记录",
                        color = colors.error,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable {
                                onClearRecentlyClosed()
                                hide()
                            }
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
                KinoCard(modifier = Modifier.fillMaxWidth()) {
                    recentlyClosedTabs.forEachIndexed { idx, entry ->
                        if (idx > 0) KinoDivider()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    hide()
                                    onRestoreRecentlyClosed(entry.id)
                                    onDismiss()
                                }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            KinoSiteFavicon(
                                url = entry.url,
                                title = entry.title,
                                containerSize = 32.dp,
                                iconSize = 18.dp,
                                cornerRadius = 9.dp,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = entry.title,
                                    color = colors.textPrimary,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = entry.url,
                                    color = colors.textMuted,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                text = "恢复",
                                color = colors.primary,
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
private fun TabsSearchBarLeaf(
    onDebouncedQueryChanged: (String) -> Unit,
    onNavigateQuery: (String) -> Unit,
) {
    val colors = KinoTheme.colors
    val searchFieldState = rememberTextFieldState(initialText = "")
    val searchScrollState = rememberScrollState()
    var prevSearchQuery by remember { mutableStateOf("") }
    val searchQuery = searchFieldState.text.toString()

    LaunchedEffect(searchFieldState) {
        snapshotFlow { searchFieldState.text.toString().trim().lowercase() }
            .collectLatest { q ->
                if (q.isEmpty()) {
                    onDebouncedQueryChanged("")
                } else {
                    delay(90L)
                    onDebouncedQueryChanged(q)
                }
            }
    }

    LaunchedEffect(searchQuery) {
        if (searchQuery.contains('\n') || searchQuery.contains('\r')) {
            val noNewlines = searchQuery.replace("\r", "").replace("\n", "")
            val isSingleEnter = noNewlines == prevSearchQuery && (searchQuery.length - prevSearchQuery.length) in 1..2
            if (isSingleEnter) {
                searchFieldState.edit {
                    replace(0, length, prevSearchQuery)
                    placeCursorAtEnd()
                }
                val trimmed = prevSearchQuery.trim()
                if (trimmed.isNotEmpty()) {
                    onNavigateQuery(trimmed)
                }
            } else {
                val cleaned = if (noNewlines.trimStart().startsWith("http://", ignoreCase = true) ||
                    noNewlines.trimStart().startsWith("https://", ignoreCase = true)
                ) {
                    noNewlines.trim()
                } else {
                    searchQuery.replace(Regex("[\\r\\n]+"), " ").trim()
                }
                prevSearchQuery = cleaned
                searchFieldState.edit {
                    replace(0, length, cleaned)
                    placeCursorAtEnd()
                }
            }
        } else {
            prevSearchQuery = searchQuery
        }
    }

    val pillShape = RoundedCornerShape(24.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clip(pillShape)
            .background(colors.surfaceSubtle)
            .border(1.dp, colors.borderHairline, pillShape)
            .padding(start = 16.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = KinoIcons.Search,
            contentDescription = null,
            tint = colors.primary,
            modifier = Modifier.size(19.dp),
        )
        BasicTextField(
            state = searchFieldState,
            lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 1, maxHeightInLines = 4),
            scrollState = searchScrollState,
            textStyle = TextStyle(
                color = colors.textPrimary,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Medium,
            ),
            cursorBrush = SolidColor(colors.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
            onKeyboardAction = {
                val trimmed = searchFieldState.text.toString().trim()
                if (trimmed.isNotEmpty()) {
                    onNavigateQuery(trimmed)
                }
            },
            decorator = { innerTextField ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp, bottom = 8.dp, end = 4.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (searchFieldState.text.isEmpty()) {
                        Text(
                            text = "搜索标签页、书签或输入网址",
                            color = colors.textMuted,
                            fontSize = 14.sp,
                            maxLines = 1,
                        )
                    }
                    innerTextField()
                }
            },
            modifier = Modifier.weight(1f),
        )
        if (searchFieldState.text.isNotEmpty()) {
            KinoIconButton(onClick = { searchFieldState.clearText() }) {
                Icon(
                    imageVector = KinoIcons.Close,
                    contentDescription = "清空",
                    tint = colors.textMuted,
                    modifier = Modifier.size(16.dp),
                )
            }
            KinoIconButton(
                onClick = {
                    val trimmed = searchFieldState.text.toString().trim()
                    if (trimmed.isNotEmpty()) {
                        onNavigateQuery(trimmed)
                    }
                },
                containerColor = colors.primary,
                visualSize = 34.dp,
            ) {
                Icon(
                    imageVector = KinoIcons.ArrowForward,
                    contentDescription = "前往",
                    tint = colors.onPrimary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun TabPreviewCard(
    tab: BrowserTab,
    selected: Boolean,
    speedDialBookmarks: List<BookmarkItem>,
    onSelect: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = KinoTheme.colors
    val shape = RoundedCornerShape(18.dp)
    val isStartPage = tab.url == "about:blank" || tab.url.isBlank()
    val host = remember(tab.url, isStartPage) {
        if (isStartPage) "Kino 起始页"
        else runCatching { Uri.parse(tab.url).host.orEmpty().removePrefix("www.") }.getOrDefault(tab.url)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(212.dp)
            .clip(shape)
            .background(colors.surfaceCard)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) colors.primary else colors.borderHairline,
                shape = shape,
            )
            .clickable(onClick = onSelect),
    ) {
        // Card Top Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 10.dp, end = 5.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (tab.isIncognito) {
                Icon(
                    imageVector = KinoIcons.Incognito,
                    contentDescription = null,
                    tint = colors.mediaAccent,
                    modifier = Modifier.size(16.dp),
                )
            } else if (!isStartPage) {
                KinoSiteFavicon(
                    url = tab.url,
                    title = tab.title,
                    containerSize = 18.dp,
                    iconSize = 14.dp,
                    cornerRadius = 9.dp,
                )
            } else {
                KinoBrandIcon(size = 18.dp, cornerRadius = 5.dp)
            }

            Text(
                text = tab.title.ifBlank { host },
                color = colors.textPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )

            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onClose),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(colors.surfaceTrack),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = KinoIcons.Close,
                        contentDescription = "关闭标签",
                        tint = colors.textSecondary,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
        }

        // Visual Preview Surface
        val thumbVer by TabThumbnailStore.version.collectAsState()
        val liveSnapshot = remember(tab.id, thumbVer) { TabThumbnailStore.get(tab.id) }
        val previewShape = RoundedCornerShape(13.dp)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 6.dp, end = 6.dp, bottom = 6.dp)
                .clip(previewShape)
                .border(
                    width = 0.6.dp,
                    color = if (tab.isIncognito) colors.mediaAccent.copy(alpha = 0.22f) else colors.borderHairline,
                    shape = previewShape,
                )
                .background(if (tab.isIncognito) Color(0xFF171A24) else colors.surfaceSubtle),
        ) {
            if (liveSnapshot != null) {
                Image(
                    bitmap = liveSnapshot.asImageBitmap(),
                    contentDescription = tab.title,
                    contentScale = ContentScale.Crop,
                    alignment = Alignment.TopCenter,
                    modifier = Modifier.fillMaxSize(),
                )
            } else if (isStartPage) {
                StartPagePreviewSurface(
                    isIncognito = tab.isIncognito,
                    speedDials = speedDialBookmarks,
                )
            } else if (tab.activeVideoState.poster.isNotBlank()) {
                AsyncImage(
                    model = tab.activeVideoState.poster,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    if (tab.isIncognito) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(colors.mediaAccent.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = KinoIcons.Incognito,
                                contentDescription = null,
                                tint = colors.mediaAccent,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    } else {
                        KinoSiteFavicon(
                            url = tab.url,
                            title = tab.title,
                            containerSize = 34.dp,
                            iconSize = 20.dp,
                            cornerRadius = 10.dp,
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = tab.title.ifBlank { host },
                        color = if (tab.isIncognito) Color.White else colors.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = host,
                        color = if (tab.isIncognito) Color(0xFF9AA3B2) else colors.textMuted,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            if (tab.pageBlockedAdsCount > 0) {
                KinoBadgePill(
                    text = "已拦截 ${tab.pageBlockedAdsCount}",
                    containerColor = colors.shieldSoft,
                    contentColor = colors.shield,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(8.dp),
                )
            }
        }
    }
}

@Composable
private fun StartPagePreviewSurface(
    isIncognito: Boolean,
    speedDials: List<BookmarkItem>,
) {
    val colors = KinoTheme.colors
    if (isIncognito) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color(0xFF1D2233), Color(0xFF121520)),
                    ),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(colors.mediaAccent.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = KinoIcons.Incognito,
                        contentDescription = null,
                        tint = colors.mediaAccent,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "无痕浏览",
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "不保存历史与 Cookie",
                    color = Color(0xFF9AA3B2),
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
        }
    } else {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            colors.primary.copy(alpha = if (colors.isDark) 0.16f else 0.10f),
                            colors.surfaceSubtle,
                            colors.surfaceSubtle,
                        ),
                    ),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    KinoBrandIcon(size = 20.dp, cornerRadius = 6.dp)
                    Text(
                        text = "Kino",
                        color = colors.textPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.4).sp,
                    )
                    Box(
                        modifier = Modifier
                            .padding(top = 6.dp)
                            .size(4.dp)
                            .clip(CircleShape)
                            .background(colors.primary),
                    )
                }

                Spacer(modifier = Modifier.height(11.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(24.dp)
                        .clip(CircleShape)
                        .background(colors.surfaceCard)
                        .border(0.6.dp, colors.borderHairline, CircleShape)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        imageVector = KinoIcons.Search,
                        contentDescription = null,
                        tint = colors.primary,
                        modifier = Modifier.size(10.dp),
                    )
                    Text(
                        text = "搜索或输入网址",
                        color = colors.textMuted,
                        fontSize = 9.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Spacer(modifier = Modifier.height(11.dp))

                if (speedDials.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.surfaceCard.copy(alpha = if (colors.isDark) 0.65f else 0.88f))
                            .border(0.5.dp, colors.borderHairline, RoundedCornerShape(10.dp))
                            .padding(horizontal = 6.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        speedDials.forEach { bm ->
                            KinoSiteFavicon(
                                url = bm.url,
                                title = bm.title,
                                containerSize = 22.dp,
                                iconSize = 13.dp,
                                cornerRadius = 7.dp,
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(colors.surfaceCard.copy(alpha = if (colors.isDark) 0.65f else 0.9f))
                            .border(0.5.dp, colors.borderHairline, CircleShape)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = KinoIcons.Shield,
                            contentDescription = null,
                            tint = colors.shield,
                            modifier = Modifier.size(10.dp),
                        )
                        Text(
                            text = "隐私护盾已开启",
                            color = colors.textMuted,
                            fontSize = 9.sp,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}
