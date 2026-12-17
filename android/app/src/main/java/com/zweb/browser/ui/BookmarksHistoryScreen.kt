package com.zweb.browser.ui

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zweb.browser.model.AppRoute
import com.zweb.browser.model.BookmarkItem
import com.zweb.browser.ui.components.KinoCard
import com.zweb.browser.ui.components.KinoDivider
import com.zweb.browser.ui.components.KinoEmptyStateCard
import com.zweb.browser.ui.components.KinoIconButton
import com.zweb.browser.ui.components.KinoPrimaryPillButton
import com.zweb.browser.ui.components.KinoSectionHeader
import com.zweb.browser.ui.components.KinoSegmentedControl
import com.zweb.browser.ui.components.KinoSiteFavicon
import com.zweb.browser.ui.components.KinoTextField
import com.zweb.browser.ui.components.KinoTopBar
import com.zweb.browser.ui.theme.KinoTheme
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BookmarksHistoryScreen(
    viewModel: BrowserViewModel,
    initialTab: Int = 0,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val colors = KinoTheme.colors
    val bookmarks by viewModel.bookmarks.collectAsState()
    val history by viewModel.history.collectAsState()

    val pagerState = rememberPagerState(initialPage = initialTab.coerceIn(0, 1), pageCount = { 2 })
    val scope = rememberCoroutineScope()
    val tabIndex = pagerState.currentPage
    var searchQuery by remember { mutableStateOf("") }
    var searchOpen by remember { mutableStateOf(false) }
    var activeBookmarkFolder by remember { mutableStateOf("全部") }
    var editingFolderBookmark by remember { mutableStateOf<BookmarkItem?>(null) }
    var historySelectMode by remember { mutableStateOf(false) }
    var selectedHistoryIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    val searchFocusRequester = remember { FocusRequester() }
    LaunchedEffect(searchOpen) {
        if (searchOpen) {
            runCatching { searchFocusRequester.requestFocus() }
        }
    }

    val importHtmlLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val html = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
                val imported = viewModel.importBookmarksHtml(html)
                Toast.makeText(context, "已导入 $imported 条书签", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val exportHtmlLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/html"),
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val html = viewModel.exportBookmarksHtml()
                context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(html) }
                Toast.makeText(context, "已导出书签 HTML", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val q = searchQuery.trim().lowercase()
    val bookmarkFolders = remember(bookmarks) {
        listOf("全部") + bookmarks.map { it.folder.ifBlank { "默认书签" } }.distinct()
    }
    val filteredBookmarks = remember(bookmarks, q, activeBookmarkFolder) {
        bookmarks.filter { bm ->
            val folderOk = activeBookmarkFolder == "全部" || bm.folder.ifBlank { "默认书签" } == activeBookmarkFolder
            val queryOk = q.isEmpty() || bm.title.lowercase().contains(q) || bm.url.lowercase().contains(q)
            folderOk && queryOk
        }
    }
    val filteredHistory = remember(history, q) {
        if (q.isEmpty()) history
        else history.filter { it.title.lowercase().contains(q) || it.url.lowercase().contains(q) }
    }
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val dateFmt = remember { SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()) }
    val groupedHistory = remember(filteredHistory) {
        val cal = Calendar.getInstance()
        val todayStr = dateFmt.format(cal.time)
        cal.add(Calendar.DAY_OF_YEAR, -1)
        val yesterdayStr = dateFmt.format(cal.time)
        filteredHistory.groupBy { entry ->
            val d = dateFmt.format(Date(entry.visitedAtMs))
            when (d) {
                todayStr -> "今天"
                yesterdayStr -> "昨天"
                else -> d
            }
        }
    }

    Scaffold(
        containerColor = colors.background,
        topBar = {
            KinoTopBar(
                title = "书签与历史",
                onBack = onBack,
                actions = {
                    KinoIconButton(
                        onClick = {
                            if (searchOpen) searchQuery = ""
                            searchOpen = !searchOpen
                        },
                        containerColor = if (searchOpen) colors.primarySoft else colors.surfaceTrack,
                        visualSize = 38.dp,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = "搜索",
                            tint = if (searchOpen) colors.primary else colors.textPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    if (tabIndex == 0) {
                        KinoIconButton(
                            onClick = { importHtmlLauncher.launch(arrayOf("text/html", "*/*")) },
                            containerColor = colors.surfaceTrack,
                            visualSize = 38.dp,
                        ) {
                            Icon(Icons.Rounded.FileUpload, contentDescription = "导入 HTML 书签", tint = colors.textPrimary, modifier = Modifier.size(18.dp))
                        }
                        KinoIconButton(
                            onClick = { exportHtmlLauncher.launch("kinobrowser_bookmarks.html") },
                            containerColor = colors.surfaceTrack,
                            visualSize = 38.dp,
                        ) {
                            Icon(Icons.Rounded.FileDownload, contentDescription = "导出 HTML 书签", tint = colors.textPrimary, modifier = Modifier.size(18.dp))
                        }
                    } else if (history.isNotEmpty()) {
                        KinoIconButton(
                            onClick = {
                                historySelectMode = !historySelectMode
                                if (!historySelectMode) selectedHistoryIds = emptySet()
                            },
                            containerColor = if (historySelectMode) colors.primarySoft else colors.surfaceTrack,
                            visualSize = 38.dp,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Checklist,
                                contentDescription = "批量管理历史",
                                tint = if (historySelectMode) colors.primary else colors.textPrimary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        if (historySelectMode && selectedHistoryIds.isNotEmpty()) {
                            Surface(
                                onClick = {
                                    viewModel.deleteHistoryEntries(selectedHistoryIds)
                                    selectedHistoryIds = emptySet()
                                    historySelectMode = false
                                    Toast.makeText(context, "已删除选中记录", Toast.LENGTH_SHORT).show()
                                },
                                shape = CircleShape,
                                color = colors.errorSoft,
                            ) {
                                Text(
                                    text = "删 ${selectedHistoryIds.size}",
                                    color = colors.error,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                )
                            }
                        } else {
                            Surface(
                                onClick = {
                                    viewModel.clearBrowsingData(clearHistory = true, clearCookies = false, clearCache = false)
                                    Toast.makeText(context, "浏览历史已清空", Toast.LENGTH_SHORT).show()
                                },
                                shape = CircleShape,
                                color = colors.errorSoft,
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(Icons.Rounded.DeleteSweep, contentDescription = null, tint = colors.error, modifier = Modifier.size(15.dp))
                                    Text("清空", color = colors.error, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                KinoSegmentedControl(
                    items = listOf("书签 · ${bookmarks.size}", "历史记录 · ${history.size}"),
                    selectedIndex = tabIndex,
                    onSelect = { target ->
                        scope.launch { pagerState.animateScrollToPage(target) }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                AnimatedVisibility(visible = searchOpen) {
                    KinoTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = if (tabIndex == 0) "搜索书签标题或网址…" else "搜索浏览历史…",
                        modifier = Modifier.focusRequester(searchFocusRequester),
                    )
                }
            }

            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) { page ->
                if (page == 0) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (bookmarkFolders.size > 2) {
                            item {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(bookmarkFolders) { folder ->
                                        val selected = folder == activeBookmarkFolder
                                        Surface(
                                            onClick = { activeBookmarkFolder = folder },
                                            shape = CircleShape,
                                            color = if (selected) colors.primary else colors.surfaceCard,
                                            border = BorderStroke(0.8.dp, if (selected) colors.primary else colors.borderHairline),
                                        ) {
                                            Text(
                                                text = folder,
                                                color = if (selected) colors.onPrimary else colors.textSecondary,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Medium,
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (filteredBookmarks.isEmpty()) {
                            item {
                                KinoEmptyStateCard(
                                    icon = Icons.Rounded.BookmarkBorder,
                                    title = "暂无匹配书签",
                                    description = "浏览网页时在底部快捷菜单中点击“收藏本页”，或点击右上角导入 Netscape HTML 书签。",
                                )
                            }
                        } else {
                            item {
                                KinoCard(modifier = Modifier.fillMaxWidth()) {
                                    filteredBookmarks.forEachIndexed { idx, bm ->
                                        if (idx > 0) KinoDivider()
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .combinedClickable(
                                                    onClick = {
                                                        viewModel.navigateTo(bm.url)
                                                        viewModel.navigateRoute(AppRoute.BROWSER)
                                                    },
                                                    onLongClick = { editingFolderBookmark = bm },
                                                )
                                                .padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            KinoSiteFavicon(
                                                url = bm.url,
                                                title = bm.title,
                                                containerSize = 34.dp,
                                                iconSize = 20.dp,
                                                cornerRadius = 9.dp,
                                            )
                                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                Text(
                                                    text = bm.title,
                                                    color = colors.textPrimary,
                                                    fontSize = 14.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Text(
                                                    text = "${bm.folder} · ${bm.url}",
                                                    color = colors.textMuted,
                                                    fontSize = 12.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            KinoIconButton(onClick = { editingFolderBookmark = bm }) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Folder,
                                                    contentDescription = "编辑分组",
                                                    tint = colors.textMuted,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                            }
                                            KinoIconButton(onClick = { viewModel.togglePinBookmark(bm.id) }) {
                                                Icon(
                                                    imageVector = Icons.Rounded.PushPin,
                                                    contentDescription = "固定主页",
                                                    tint = if (bm.pinnedToHome) colors.primary else colors.textMuted.copy(alpha = 0.55f),
                                                    modifier = Modifier.size(19.dp),
                                                )
                                            }
                                            KinoIconButton(onClick = { viewModel.deleteBookmark(bm.id) }) {
                                                Icon(
                                                    imageVector = Icons.Rounded.DeleteOutline,
                                                    contentDescription = "删除书签",
                                                    tint = colors.textMuted,
                                                    modifier = Modifier.size(19.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (groupedHistory.isEmpty()) {
                            item {
                                KinoEmptyStateCard(
                                    icon = Icons.Rounded.History,
                                    title = "暂无浏览历史",
                                    description = "正常浏览网页时会自动记录访问轨迹；无痕标签页不会留下任何历史记录。",
                                )
                            }
                        } else {
                            groupedHistory.forEach { (dayLabel, dayEntries) ->
                                item(key = "header_$dayLabel") {
                                    KinoSectionHeader(title = dayLabel)
                                }
                                item(key = "card_$dayLabel") {
                                    KinoCard(modifier = Modifier.fillMaxWidth()) {
                                        dayEntries.forEachIndexed { idx, entry ->
                                            if (idx > 0) KinoDivider()
                                            val host = runCatching { Uri.parse(entry.url).host.orEmpty() }.getOrDefault("")
                                            val checked = entry.id in selectedHistoryIds
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .combinedClickable(
                                                        onClick = {
                                                            if (historySelectMode) {
                                                                selectedHistoryIds = if (checked) {
                                                                    selectedHistoryIds - entry.id
                                                                } else {
                                                                    selectedHistoryIds + entry.id
                                                                }
                                                            } else {
                                                                viewModel.navigateTo(entry.url)
                                                                viewModel.navigateRoute(AppRoute.BROWSER)
                                                            }
                                                        },
                                                        onLongClick = {
                                                            historySelectMode = true
                                                            selectedHistoryIds = selectedHistoryIds + entry.id
                                                        },
                                                    )
                                                    .padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            ) {
                                                if (historySelectMode) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.CheckCircle,
                                                        contentDescription = null,
                                                        tint = if (checked) colors.primary else colors.textMuted.copy(alpha = 0.35f),
                                                        modifier = Modifier.size(20.dp),
                                                    )
                                                }
                                                KinoSiteFavicon(
                                                    url = entry.url,
                                                    title = entry.title,
                                                    containerSize = 32.dp,
                                                    iconSize = 18.dp,
                                                    cornerRadius = 9.dp,
                                                )
                                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                    Text(
                                                        text = entry.title,
                                                        color = colors.textPrimary,
                                                        fontSize = 14.sp,
                                                        fontWeight = FontWeight.Medium,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                    Text(
                                                        text = "${timeFmt.format(Date(entry.visitedAtMs))} · $host",
                                                        color = colors.textMuted,
                                                        fontSize = 12.sp,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                                if (!historySelectMode) {
                                                    KinoIconButton(onClick = { viewModel.deleteHistoryEntry(entry.id) }) {
                                                        Icon(
                                                            imageVector = Icons.Rounded.DeleteOutline,
                                                            contentDescription = "删除历史",
                                                            tint = colors.textMuted,
                                                            modifier = Modifier.size(19.dp),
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
            }
        }
    }

    editingFolderBookmark?.let { bm ->
        var folderInput by remember(bm.id) { mutableStateOf(bm.folder) }
        AlertDialog(
            onDismissRequest = { editingFolderBookmark = null },
            containerColor = colors.surfaceCard,
            title = { Text("修改书签分组", color = colors.textPrimary, fontWeight = FontWeight.Bold) },
            text = {
                KinoTextField(
                    value = folderInput,
                    onValueChange = { folderInput = it },
                    placeholder = "例如：视频 / 工具 / 资讯",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.updateBookmarkFolder(bm.id, folderInput)
                        editingFolderBookmark = null
                    },
                ) {
                    Text("保存", color = colors.primaryDeep, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { editingFolderBookmark = null }) {
                    Text("取消", color = colors.textSecondary)
                }
            },
        )
    }
}
