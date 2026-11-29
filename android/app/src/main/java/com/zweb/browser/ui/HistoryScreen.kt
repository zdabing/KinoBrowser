package com.zweb.browser.ui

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.History
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.extra.SuperCheckbox
import top.yukonga.miuix.kmp.extra.SuperDialog
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.icons.basic.Search
import top.yukonga.miuix.kmp.icon.icons.useful.Back
import top.yukonga.miuix.kmp.icon.icons.useful.Delete
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Composable
fun HistoryScreen(
    viewModel: BrowserViewModel,
    onBack: () -> Unit,
) {
    val colorScheme = MiuixTheme.colorScheme
    val scrollBehavior = MiuixScrollBehavior()
    val history by viewModel.history.collectAsState()
    var query by remember { mutableStateOf("") }
    val showClearDialog = remember { mutableStateOf(false) }

    val filtered = remember(history, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) history else history.filter {
            it.title.lowercase().contains(q) || it.url.lowercase().contains(q)
        }
    }
    val grouped = remember(filtered) {
        filtered.groupBy { dateBucketLabel(it.visitedAtMs) }
    }

    Scaffold(
        popupHost = {},
        topBar = {
            TopAppBar(
                title = "浏览历史",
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
                        onClick = { showClearDialog.value = true },
                        modifier = Modifier.padding(end = 16.dp),
                    ) {
                        Icon(MiuixIcons.Useful.Delete, contentDescription = "清除浏览数据", tint = colorScheme.error)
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
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                TextField(
                    value = query,
                    onValueChange = { query = it },
                    label = "搜索历史记录",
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

            if (filtered.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        insideMargin = PaddingValues(16.dp),
                    ) {
                        Text("暂无浏览历史", color = colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "普通标签页访问记录会显示在这里；无痕标签页的访问不会留下任何历史记录。",
                            color = colorScheme.onSurfaceVariantSummary,
                            fontSize = 12.sp,
                        )
                    }
                }
            } else {
                grouped.forEach { (bucket, entries) ->
                    item(key = "hdr_$bucket") {
                        SmallTitle(bucket)
                    }
                    item(key = "grp_$bucket") {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            entries.forEachIndexed { idx, entry ->
                                if (idx > 0) {
                                    HorizontalDivider(color = colorScheme.dividerLine, modifier = Modifier.padding(horizontal = 16.dp))
                                }
                                BasicComponent(
                                    title = entry.title,
                                    summary = "${formatTime(entry.visitedAtMs)} · ${entry.url}",
                                    leftAction = {
                                        Icon(
                                            imageVector = Icons.Rounded.History,
                                            contentDescription = null,
                                            tint = colorScheme.onSurfaceVariantActions,
                                            modifier = Modifier.padding(end = 12.dp).size(20.dp),
                                        )
                                    },
                                    rightActions = {
                                        IconButton(
                                            onClick = { viewModel.deleteHistoryEntry(entry.id) },
                                            minWidth = 34.dp,
                                            minHeight = 34.dp,
                                        ) {
                                            Icon(
                                                imageVector = MiuixIcons.Useful.Delete,
                                                contentDescription = "删除",
                                                tint = colorScheme.onSurfaceVariantActions,
                                                modifier = Modifier.size(17.dp),
                                            )
                                        }
                                    },
                                    onClick = {
                                        viewModel.navigateTo(entry.url)
                                        onBack()
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    ClearBrowsingDataDialog(
        show = showClearDialog,
        onDismiss = { showClearDialog.value = false },
        onConfirm = { clearHist, clearCookies, clearCache ->
            showClearDialog.value = false
            viewModel.clearBrowsingData(clearHist, clearCookies, clearCache)
        },
    )
}

@Composable
private fun ClearBrowsingDataDialog(
    show: MutableState<Boolean>,
    onDismiss: () -> Unit,
    onConfirm: (Boolean, Boolean, Boolean) -> Unit,
) {
    val colorScheme = MiuixTheme.colorScheme
    var clearHistory by remember { mutableStateOf(true) }
    var clearCookies by remember { mutableStateOf(true) }
    var clearCache by remember { mutableStateOf(true) }

    SuperDialog(
        show = show,
        title = "清除浏览数据",
        onDismissRequest = onDismiss,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = top.yukonga.miuix.kmp.basic.CardDefaults.defaultColors(color = colorScheme.secondaryContainer),
            ) {
                SuperCheckbox(
                    title = "浏览历史记录",
                    checked = clearHistory,
                    onCheckedChange = { clearHistory = it },
                )
                HorizontalDivider(color = colorScheme.dividerLine, modifier = Modifier.padding(horizontal = 16.dp))
                SuperCheckbox(
                    title = "Cookie 与网站登录状态",
                    checked = clearCookies,
                    onCheckedChange = { clearCookies = it },
                )
                HorizontalDivider(color = colorScheme.dividerLine, modifier = Modifier.padding(horizontal = 16.dp))
                SuperCheckbox(
                    title = "网页缓存与站点存储",
                    checked = clearCache,
                    onCheckedChange = { clearCache = it },
                )
            }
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
                    text = "立即清除",
                    onClick = { onConfirm(clearHistory, clearCookies, clearCache) },
                    colors = ButtonDefaults.textButtonColors(
                        color = colorScheme.error,
                        textColor = colorScheme.onError,
                    ),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

private fun dateBucketLabel(epochMs: Long): String {
    val cal = Calendar.getInstance()
    val todayDay = cal.get(Calendar.DAY_OF_YEAR)
    val todayYear = cal.get(Calendar.YEAR)

    cal.timeInMillis = epochMs
    val targetDay = cal.get(Calendar.DAY_OF_YEAR)
    val targetYear = cal.get(Calendar.YEAR)

    return when {
        targetYear == todayYear && targetDay == todayDay -> "今天"
        targetYear == todayYear && targetDay == todayDay - 1 -> "昨天"
        else -> SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(epochMs))
    }
}

private fun formatTime(epochMs: Long): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(epochMs))
