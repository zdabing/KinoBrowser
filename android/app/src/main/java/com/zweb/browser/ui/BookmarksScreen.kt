package com.zweb.browser.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.TabRow
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.icons.basic.Search
import top.yukonga.miuix.kmp.icon.icons.useful.Back
import top.yukonga.miuix.kmp.icon.icons.useful.Delete
import top.yukonga.miuix.kmp.icon.icons.useful.Stick
import top.yukonga.miuix.kmp.icon.icons.useful.Unstick
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import top.yukonga.miuix.kmp.utils.overScrollVertical
import java.nio.charset.StandardCharsets

@Composable
fun BookmarksScreen(
    viewModel: BrowserViewModel,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = MiuixTheme.colorScheme
    val scrollBehavior = MiuixScrollBehavior()
    val bookmarks by viewModel.bookmarks.collectAsState()
    var query by remember { mutableStateOf("") }
    var activeFolder by remember { mutableStateOf("全部") }
    var feedback by remember { mutableStateOf<String?>(null) }

    val folders = remember(bookmarks) {
        listOf("全部") + bookmarks.map { it.folder }.distinct()
    }
    val selectedFolderIndex = folders.indexOf(activeFolder).coerceAtLeast(0)
    val filtered = remember(bookmarks, query, activeFolder) {
        val q = query.trim().lowercase()
        bookmarks.filter { bm ->
            (activeFolder == "全部" || bm.folder == activeFolder) &&
                (q.isEmpty() || bm.title.lowercase().contains(q) || bm.url.lowercase().contains(q))
        }
    }

    val importHtmlLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val html = context.contentResolver.openInputStream(uri)
                    ?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }
                    ?: return@runCatching
                val count = viewModel.importBookmarksHtml(html)
                feedback = "已导入 $count 条书签"
            }.onFailure {
                feedback = "导入失败：${it.message ?: "文件格式错误"}"
            }
        }
    }

    val exportHtmlLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/html"),
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val html = viewModel.exportBookmarksHtml()
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(html.toByteArray(StandardCharsets.UTF_8))
                }
                feedback = "书签已导出为 HTML（可导入 Chrome / Firefox）"
            }.onFailure {
                feedback = "导出失败：${it.message ?: "写入异常"}"
            }
        }
    }

    Scaffold(
        popupHost = {},
        topBar = {
            TopAppBar(
                title = "书签管理",
                scrollBehavior = scrollBehavior,
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.padding(start = 16.dp),
                    ) {
                        Icon(MiuixIcons.Useful.Back, contentDescription = "返回", tint = colorScheme.onBackground)
                    }
                },
                actions = {
                    IconButton(
                        onClick = { importHtmlLauncher.launch(arrayOf("text/html", "*/*")) },
                    ) {
                        Icon(Icons.Rounded.FileUpload, contentDescription = "导入 HTML", tint = colorScheme.onBackground)
                    }
                    IconButton(
                        onClick = { exportHtmlLauncher.launch("zbrowser_bookmarks.html") },
                        modifier = Modifier.padding(end = 16.dp),
                    ) {
                        Icon(Icons.Rounded.FileDownload, contentDescription = "导出 HTML", tint = colorScheme.onBackground)
                    }
                },
            )
        },
        containerColor = colorScheme.surface,
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(scrollBehavior.nestedScrollConnection)
                .overScrollVertical()
                .consumeWindowInsets(innerPadding),
            contentPadding = PaddingValues(
                start = 12.dp,
                end = 12.dp,
                top = innerPadding.calculateTopPadding() + 6.dp,
                bottom = innerPadding.calculateBottomPadding() + 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                TextField(
                    value = query,
                    onValueChange = { query = it },
                    label = "搜索书签标题或网址",
                    useLabelAsPlaceholder = true,
                    leadingIcon = {
                        Icon(
                            imageVector = MiuixIcons.Basic.Search,
                            contentDescription = null,
                            tint = colorScheme.onSurfaceVariantActions,
                            modifier = Modifier.padding(start = 14.dp).size(18.dp),
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (folders.size > 1) {
                item {
                    TabRow(
                        tabs = folders,
                        selectedTabIndex = selectedFolderIndex,
                        onTabSelected = { idx -> activeFolder = folders[idx] },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            feedback?.let { msg ->
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        insideMargin = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    ) {
                        Text(msg, color = colorScheme.primary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }

            if (filtered.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        insideMargin = PaddingValues(16.dp),
                    ) {
                        Text("暂无匹配书签", color = colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "浏览网页时点击菜单中的收藏星标，或通过右上角按钮导入 Chrome/Firefox 书签 HTML。",
                            color = colorScheme.onSurfaceVariantSummary,
                            fontSize = 12.sp,
                        )
                    }
                }
            } else {
                itemsIndexed(filtered, key = { _, bm -> bm.id }) { _, bm ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        insideMargin = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        pressFeedbackType = PressFeedbackType.Sink,
                        onClick = {
                            viewModel.navigateTo(bm.url)
                            onBack()
                        },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SiteFavicon(
                                url = bm.url,
                                title = bm.title,
                                size = 36.dp,
                                cornerRadius = 10.dp,
                                iconPadding = 5.dp,
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = bm.title,
                                    color = colorScheme.onSurface,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${bm.folder} · ${bm.url}",
                                    color = colorScheme.onSurfaceVariantSummary,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(
                                onClick = { viewModel.togglePinBookmark(bm.id) },
                                minWidth = 36.dp,
                                minHeight = 36.dp,
                            ) {
                                Icon(
                                    imageVector = if (bm.pinnedToHome) MiuixIcons.Useful.Unstick else MiuixIcons.Useful.Stick,
                                    contentDescription = "固定到主页",
                                    tint = if (bm.pinnedToHome) colorScheme.primary else colorScheme.onSurfaceVariantActions,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            IconButton(
                                onClick = { viewModel.deleteBookmark(bm.id) },
                                minWidth = 36.dp,
                                minHeight = 36.dp,
                            ) {
                                Icon(
                                    imageVector = MiuixIcons.Useful.Delete,
                                    contentDescription = "删除",
                                    tint = colorScheme.onSurfaceVariantActions,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
