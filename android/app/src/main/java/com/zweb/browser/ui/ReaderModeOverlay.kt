package com.zweb.browser.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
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
import com.zweb.browser.model.ReaderModeState
import com.zweb.browser.model.ReaderTheme
import com.zweb.browser.ui.components.KinoCard
import com.zweb.browser.ui.components.KinoDivider
import com.zweb.browser.ui.components.KinoIconButton
import com.zweb.browser.ui.components.KinoIcons
import com.zweb.browser.ui.components.KinoLinearProgressBar
import com.zweb.browser.ui.components.KinoModalBottomSheet
import com.zweb.browser.ui.components.KinoTextField
import com.zweb.browser.ui.theme.KinoTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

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

@Composable
fun ReaderModeOverlay(
    state: ReaderModeState,
    fontSizeSp: Float,
    lineHeightRatio: Float,
    theme: ReaderTheme,
    onChangeFontSize: (Float) -> Unit,
    onChangeLineHeight: (Float) -> Unit,
    onChangeTheme: (ReaderTheme) -> Unit,
    onSelectChapter: (chapterIndex: Int, targetBlockIndex: Int) -> Unit = { _, _ -> },
    onOpenWebChapter: (String) -> Unit = {},
    onRequestWebToc: () -> Unit = {},
    onOpenTocInBrowser: () -> Unit = {},
    onSaveProgress: (firstVisibleItemIndex: Int) -> Unit = {},
    onSearch: suspend (String) -> List<LocalTxtReaderEngine.ReaderSearchMatch> = { emptyList() },
    onDismiss: () -> Unit,
) {
    if (!state.visible) return
    val colors = KinoTheme.colors
    val palette = readerPaletteFor(theme)
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var stylePanelOpen by remember { mutableStateOf(false) }
    var searchOpen by remember { mutableStateOf(false) }
    var tocOpen by remember { mutableStateOf(false) }
    var tocReversed by remember { mutableStateOf(false) }
    val searchFieldState = rememberTextFieldState(initialText = "")
    var searchMatches by remember { mutableStateOf<List<LocalTxtReaderEngine.ReaderSearchMatch>>(emptyList()) }
    var activeMatchIdx by remember { mutableIntStateOf(0) }
    var activeSearchQuery by remember { mutableStateOf("") }
    var searchResultsListOpen by remember { mutableStateOf(false) }
    var isSearching by remember { mutableStateOf(false) }
    var chapterFilter by remember { mutableStateOf("") }
    val searchResultsListState = rememberLazyListState()

    val latestSaveProgress by rememberUpdatedState(onSaveProgress)
    val latestOnSearch by rememberUpdatedState(onSearch)
    val latestChapterIndex by rememberUpdatedState(state.currentChapterIndex)
    val latestOnSelectChapter by rememberUpdatedState(onSelectChapter)

    LaunchedEffect(state.bookKey, state.currentChapterIndex, state.scrollNonce) {
        val target = state.initialScrollBlockIndex.coerceAtLeast(0)
        listState.scrollToItem(target)
    }

    LaunchedEffect(listState, state.isLocalTxt, state.bookKey, state.currentChapterIndex) {
        if (!state.isLocalTxt) return@LaunchedEffect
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
                    val targetIdx = if (curChIdx >= 0) curChIdx else 0
                    activeMatchIdx = targetIdx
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

    BackHandler {
        when {
            tocOpen -> tocOpen = false
            searchResultsListOpen -> searchResultsListOpen = false
            searchOpen -> {
                searchOpen = false
                searchResultsListOpen = false
                searchFieldState.clearText()
            }
            stylePanelOpen -> stylePanelOpen = false
            else -> {
                if (state.isLocalTxt) {
                    onSaveProgress(listState.firstVisibleItemIndex)
                }
                onDismiss()
            }
        }
    }

    val currentMatch = searchMatches.getOrNull(activeMatchIdx)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Surface(
                color = palette.background,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.statusBarsPadding()) {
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
                                if (state.isLocalTxt) {
                                    onSaveProgress(listState.firstVisibleItemIndex)
                                }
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
                            val subtitleText = if (state.chapters.size > 1) {
                                val extra = if (state.isLocalTxt) state.charsetName else state.siteName
                                if (extra.isNotBlank()) "第 ${state.currentChapterIndex + 1}/${state.chapters.size} 章 · $extra"
                                else "第 ${state.currentChapterIndex + 1}/${state.chapters.size} 章"
                            } else {
                                state.siteName
                            }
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
                            icon = KinoIcons.Search,
                            contentDescription = "搜索全文",
                            tint = if (searchOpen) colors.primary else palette.title,
                            visualSize = 36.dp,
                            iconSize = 19.dp,
                            onClick = {
                                searchOpen = !searchOpen
                                if (searchOpen) {
                                    stylePanelOpen = false
                                } else {
                                    searchResultsListOpen = false
                                    searchFieldState.clearText()
                                }
                            },
                        )

                        if (state.chapters.size > 1 || state.tocUrl.isNotBlank()) {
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

                        Surface(
                            onClick = {
                                stylePanelOpen = !stylePanelOpen
                                if (stylePanelOpen) searchOpen = false
                            },
                            shape = CircleShape,
                            color = if (stylePanelOpen) colors.primarySoft else palette.surface,
                            border = BorderStroke(0.6.dp, palette.border),
                            modifier = Modifier.padding(end = 6.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = KinoIcons.FormatSize,
                                    contentDescription = "排版设置",
                                    tint = if (stylePanelOpen) colors.primary else palette.title,
                                    modifier = Modifier.size(15.dp),
                                )
                                Text(
                                    text = "Aa",
                                    color = if (stylePanelOpen) colors.primary else palette.title,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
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

            if (stylePanelOpen) {
                Surface(
                    color = palette.surface,
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(0.6.dp, palette.border),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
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
                                Surface(
                                    onClick = { onChangeFontSize(fontSizeSp - 1.5f) },
                                    enabled = fontSizeSp > 14f,
                                    shape = CircleShape,
                                    color = palette.background,
                                    border = BorderStroke(0.6.dp, palette.border),
                                ) {
                                    Text(
                                        text = "A-",
                                        color = if (fontSizeSp > 14f) palette.title else palette.muted,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    )
                                }
                                Text(
                                    text = "${fontSizeSp.toInt()}sp",
                                    color = palette.muted,
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                )
                                Surface(
                                    onClick = { onChangeFontSize(fontSizeSp + 1.5f) },
                                    enabled = fontSizeSp < 26f,
                                    shape = CircleShape,
                                    color = palette.background,
                                    border = BorderStroke(0.6.dp, palette.border),
                                ) {
                                    Text(
                                        text = "A+",
                                        color = if (fontSizeSp < 26f) palette.title else palette.muted,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("行距", color = palette.title, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(1.5f to "紧凑", 1.75f to "舒适", 2.0f to "宽松").forEach { (ratio, label) ->
                                    val selected = kotlin.math.abs(lineHeightRatio - ratio) < 0.08f
                                    Surface(
                                        onClick = { onChangeLineHeight(ratio) },
                                        shape = CircleShape,
                                        color = if (selected) colors.primarySoft else palette.background,
                                        border = BorderStroke(0.8.dp, if (selected) colors.primary else palette.border),
                                    ) {
                                        Text(
                                            text = label,
                                            color = if (selected) colors.primary else palette.title,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                                        )
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("底色", color = palette.title, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ReaderTheme.entries.forEach { option ->
                                    val selected = option == theme
                                    val optPal = readerPaletteFor(option)
                                    Surface(
                                        onClick = { onChangeTheme(option) },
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
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .navigationBarsPadding(),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 22.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                item(key = "reader_header") {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val headerTitle = if (state.isLocalTxt && state.byline.isNotBlank()) {
                            state.byline
                        } else {
                            state.title
                        }
                        Text(
                            text = headerTitle,
                            color = palette.title,
                            fontSize = (fontSizeSp + 6f).sp,
                            lineHeight = ((fontSizeSp + 6f) * 1.35f).sp,
                            fontWeight = FontWeight.Bold,
                        )
                        val metaLine = if (state.isLocalTxt) {
                            listOf(state.title, state.siteName).filter { it.isNotBlank() }.joinToString(" · ")
                        } else {
                            listOf(state.siteName, state.byline).filter { it.isNotBlank() }.joinToString(" · ")
                        }
                        if (metaLine.isNotBlank()) {
                            Text(
                                text = metaLine,
                                color = palette.muted,
                                fontSize = 12.5.sp,
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        HorizontalDivider(thickness = 0.6.dp, color = palette.border)
                    }
                }

                items(
                    items = state.blocks.indices.toList(),
                    key = { idx -> "rb_${state.currentChapterIndex}_$idx" },
                ) { idx ->
                    val block = state.blocks[idx]
                    val isActiveBlock = currentMatch != null &&
                        currentMatch.chapterIndex == state.currentChapterIndex &&
                        currentMatch.blockIndex == idx

                    if (block.type == "img") {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            AsyncImage(
                                model = block.src,
                                contentDescription = block.text.ifBlank { null },
                                contentScale = ContentScale.FillWidth,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .widthIn(max = 640.dp)
                                    .clip(RoundedCornerShape(10.dp)),
                            )
                            if (block.text.isNotBlank()) {
                                Text(
                                    text = block.text,
                                    color = palette.muted,
                                    fontSize = 11.5.sp,
                                )
                            }
                        }
                    } else {
                        val styledText = remember(
                            block.text,
                            activeSearchQuery,
                            isActiveBlock,
                            currentMatch?.startInBlock,
                            currentMatch?.endInBlock,
                            theme,
                        ) {
                            buildHighlightedReaderText(
                                text = block.text,
                                query = activeSearchQuery,
                                isActiveBlock = isActiveBlock,
                                activeStart = currentMatch?.startInBlock ?: -1,
                                activeEnd = currentMatch?.endInBlock ?: -1,
                                passiveHighlightBg = colors.warning.copy(alpha = 0.28f),
                                activeHighlightBg = colors.primary,
                                activeTextColor = Color.White,
                            )
                        }
                        when (block.type) {
                            "h2" -> {
                                Text(
                                    text = styledText,
                                    color = palette.title,
                                    fontSize = (fontSizeSp + 2.5f).sp,
                                    lineHeight = ((fontSizeSp + 2.5f) * 1.4f).sp,
                                    fontWeight = FontWeight.SemiBold,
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
                                )
                            }
                        }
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
                            val hasPrev = if (state.isLocalTxt) {
                                state.currentChapterIndex > 0
                            } else {
                                !state.loading && (state.prevUrl.isNotBlank() ||
                                    (state.currentChapterIndex > 0 && state.chapters.getOrNull(state.currentChapterIndex - 1)?.url?.isNotBlank() == true))
                            }
                            val hasNext = if (state.isLocalTxt) {
                                state.currentChapterIndex < state.chapters.lastIndex
                            } else {
                                !state.loading && (state.nextUrl.isNotBlank() ||
                                    (state.currentChapterIndex < state.chapters.lastIndex && state.chapters.getOrNull(state.currentChapterIndex + 1)?.url?.isNotBlank() == true))
                            }
                            val showTocBtn = state.isLocalTxt || state.tocUrl.isNotBlank() || state.chapters.size > 1
                            Surface(
                                onClick = {
                                    if (state.isLocalTxt) {
                                        onSelectChapter(state.currentChapterIndex - 1, 0)
                                    } else {
                                        val target = state.prevUrl.ifBlank {
                                            state.chapters.getOrNull(state.currentChapterIndex - 1)?.url.orEmpty()
                                        }
                                        if (target.isNotBlank()) onOpenWebChapter(target)
                                    }
                                },
                                enabled = hasPrev,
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
                                        color = if (hasPrev) palette.title else palette.muted,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (showTocBtn) {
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
                                onClick = {
                                    if (state.isLocalTxt) {
                                        onSelectChapter(state.currentChapterIndex + 1, 0)
                                    } else {
                                        val target = state.nextUrl.ifBlank {
                                            state.chapters.getOrNull(state.currentChapterIndex + 1)?.url.orEmpty()
                                        }
                                        if (target.isNotBlank()) onOpenWebChapter(target)
                                    }
                                },
                                enabled = hasNext,
                                shape = CircleShape,
                                color = if (hasNext) colors.primary else palette.surface,
                                border = BorderStroke(0.6.dp, if (hasNext) colors.primary else palette.border),
                                modifier = Modifier.weight(1f),
                            ) {
                                Box(
                                    modifier = Modifier.padding(vertical = 10.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = if (state.isLocalTxt) "下一章" else state.nextLabel.ifBlank { "下一章" },
                                        color = if (hasNext) Color.White else palette.muted,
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
                        .navigationBarsPadding(),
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
                            Text(
                                text = summaryText,
                                color = palette.muted,
                                fontSize = 12.sp,
                            )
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
                        Text(
                            text = "正在抓取网页章节目录…",
                            color = colors.textMuted,
                            fontSize = 12.sp,
                        )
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
                            Text(
                                text = "未能自动解析出目录列表",
                                color = colors.textSecondary,
                                fontSize = 13.sp,
                            )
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
                            Text(
                                text = "未找到匹配的章节",
                                color = colors.textSecondary,
                                fontSize = 13.sp,
                            )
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
                                            when {
                                                state.isLocalTxt -> onSelectChapter(ch.index, 0)
                                                ch.url.isNotBlank() -> onOpenWebChapter(ch.url)
                                                ch.anchorBlockIndex >= 0 -> scope.launch {
                                                    listState.animateScrollToItem((ch.anchorBlockIndex + 1).coerceAtLeast(0))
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
