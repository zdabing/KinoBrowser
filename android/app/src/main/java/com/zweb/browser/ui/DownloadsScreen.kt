package com.zweb.browser.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import com.zweb.browser.bridge.CoreBridge
import com.zweb.browser.service.MediaDownloadService
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.ProgressIndicatorDefaults
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.TabRow
import top.yukonga.miuix.kmp.basic.TabRowWithContour
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.extra.SuperDialog
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.icons.useful.Back
import top.yukonga.miuix.kmp.icon.icons.useful.Delete
import top.yukonga.miuix.kmp.icon.icons.useful.New
import top.yukonga.miuix.kmp.icon.icons.useful.Pause
import top.yukonga.miuix.kmp.icon.icons.useful.Play
import top.yukonga.miuix.kmp.icon.icons.useful.Refresh
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import top.yukonga.miuix.kmp.utils.overScrollVertical
import uniffi.zbrowser_core.DownloadTaskSnapshot
import uniffi.zbrowser_core.DownloadTaskState
import java.util.Locale

@Composable
fun DownloadsScreen(
    playlistGroups: List<String>,
    onBack: () -> Unit,
    onPlayLocal: (String, String) -> Unit,
    onAddManualDownloads: (String, String, String) -> Unit = { _, _, _ -> },
) {
    val context = LocalContext.current
    val colorScheme = MiuixTheme.colorScheme
    val scrollBehavior = MiuixScrollBehavior()
    val tasks by MediaDownloadService.tasks.collectAsState()

    val statusTabs = remember { listOf("全部", "进行中", "已完成", "失败") }
    var activeStatusFilter by remember { mutableStateOf("全部") }
    val groupTabs = remember(playlistGroups) { listOf("全部") + playlistGroups }
    var activeGroup by remember { mutableStateOf("全部") }
    val manualDialogState = remember { mutableStateOf(false) }

    val filtered = remember(tasks, activeStatusFilter, activeGroup) {
        tasks.filter { task ->
            val groupMatch = activeGroup == "全部" || task.playlistGroup == activeGroup
            val statusMatch = when (activeStatusFilter) {
                "进行中" -> task.state != DownloadTaskState.COMPLETED && task.state != DownloadTaskState.FAILED
                "已完成" -> task.state == DownloadTaskState.COMPLETED
                "失败" -> task.state == DownloadTaskState.FAILED || task.failedSegments > 0
                else -> true
            }
            groupMatch && statusMatch
        }
    }

    Scaffold(
        popupHost = {},
        topBar = {
            TopAppBar(
                title = "下载与媒体库",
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
                        onClick = { manualDialogState.value = true },
                        modifier = Modifier.padding(end = 16.dp),
                    ) {
                        Icon(MiuixIcons.Useful.New, contentDescription = "新建下载", tint = colorScheme.primary)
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
                TabRowWithContour(
                    tabs = statusTabs,
                    selectedTabIndex = statusTabs.indexOf(activeStatusFilter).coerceAtLeast(0),
                    onTabSelected = { idx -> activeStatusFilter = statusTabs[idx] },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (groupTabs.size > 1) {
                item {
                    TabRow(
                        tabs = groupTabs,
                        selectedTabIndex = groupTabs.indexOf(activeGroup).coerceAtLeast(0),
                        onTabSelected = { idx -> activeGroup = groupTabs[idx] },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            if (filtered.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        insideMargin = PaddingValues(16.dp),
                    ) {
                        Text("暂无下载任务", color = colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "支持网页嗅探下载、批量粘贴 M3U8/MP4 直链新建任务、fMP4 分片合并与失败分片一键重试。",
                            color = colorScheme.onSurfaceVariantSummary,
                            fontSize = 13.sp,
                        )
                    }
                }
            } else {
                items(filtered, key = { it.taskId }) { task ->
                    DownloadTaskCard(
                        task = task,
                        onTogglePause = {
                            if (task.state == DownloadTaskState.DOWNLOADING) {
                                MediaDownloadService.pauseTask(context, task.taskId)
                            } else {
                                MediaDownloadService.startTask(context, task.taskId)
                            }
                        },
                        onRetryFailed = {
                            runCatching {
                                MediaDownloadService.startTask(context, task.taskId)
                                MediaDownloadService.refreshNow()
                            }
                        },
                        onDelete = {
                            runCatching { CoreBridge.engine.cancelTask(task.taskId) }
                            MediaDownloadService.refreshNow()
                        },
                        onPlay = { onPlayLocal(task.outputPath, task.title) },
                    )
                }
            }
        }
    }

    ManualDownloadDialog(
        show = manualDialogState,
        playlistGroups = playlistGroups,
        onDismiss = { manualDialogState.value = false },
        onSubmit = { rawUrls, referer, group ->
            manualDialogState.value = false
            onAddManualDownloads(rawUrls, referer, group)
        },
    )
}

@Composable
private fun ManualDownloadDialog(
    show: MutableState<Boolean>,
    playlistGroups: List<String>,
    onDismiss: () -> Unit,
    onSubmit: (String, String, String) -> Unit,
) {
    val colorScheme = MiuixTheme.colorScheme
    var urlsText by remember { mutableStateOf("") }
    var refererText by remember { mutableStateOf("") }
    var selectedGroup by remember { mutableStateOf(playlistGroups.firstOrNull() ?: "稍后观看") }

    SuperDialog(
        show = show,
        title = "新建下载任务",
        onDismissRequest = onDismiss,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            TextField(
                value = urlsText,
                onValueChange = { urlsText = it },
                label = "媒体链接（每行一条 M3U8 / MP4 直链）",
                useLabelAsPlaceholder = true,
                minLines = 3,
                maxLines = 6,
                modifier = Modifier.fillMaxWidth(),
            )
            TextField(
                value = refererText,
                onValueChange = { refererText = it },
                label = "来源页 Referer（可选）",
                useLabelAsPlaceholder = true,
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(playlistGroups) { group ->
                    val active = selectedGroup == group
                    Text(
                        text = group,
                        fontSize = 12.sp,
                        color = if (active) colorScheme.onPrimary else colorScheme.onSecondaryContainer,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (active) colorScheme.primary else colorScheme.secondaryContainer)
                            .clickable { selectedGroup = group }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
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
                    text = "开始下载",
                    onClick = {
                        onSubmit(urlsText, refererText, selectedGroup)
                        urlsText = ""
                        refererText = ""
                    },
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun DownloadTaskCard(
    task: DownloadTaskSnapshot,
    onTogglePause: () -> Unit,
    onRetryFailed: () -> Unit,
    onDelete: () -> Unit,
    onPlay: () -> Unit,
) {
    val colorScheme = MiuixTheme.colorScheme
    val progress = if (task.totalSegments > 0) {
        (task.completedSegments.toFloat() / task.totalSegments).coerceIn(0f, 1f)
    } else 0f

    Card(
        modifier = Modifier.fillMaxWidth(),
        insideMargin = PaddingValues(14.dp),
        pressFeedbackType = if (task.state == DownloadTaskState.COMPLETED) PressFeedbackType.Sink else PressFeedbackType.None,
        onClick = if (task.state == DownloadTaskState.COMPLETED) onPlay else null,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(colorScheme.primary.copy(alpha = 0.14f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = task.containerType.uppercase(Locale.US),
                            color = colorScheme.primary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Text(
                        text = task.title,
                        color = colorScheme.onSurface,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = formatTaskStatus(task),
                    color = if (task.state == DownloadTaskState.FAILED) colorScheme.error else colorScheme.onSurfaceVariantSummary,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (task.state == DownloadTaskState.COMPLETED) {
                IconButton(onClick = onPlay, minWidth = 36.dp, minHeight = 36.dp) {
                    Icon(MiuixIcons.Useful.Play, contentDescription = "播放", tint = colorScheme.primary, modifier = Modifier.size(19.dp))
                }
            } else if (task.state == DownloadTaskState.FAILED || task.failedSegments > 0) {
                IconButton(onClick = onRetryFailed, minWidth = 36.dp, minHeight = 36.dp) {
                    Icon(MiuixIcons.Useful.Refresh, contentDescription = "重试失败", tint = colorScheme.primary, modifier = Modifier.size(19.dp))
                }
            } else {
                IconButton(onClick = onTogglePause, minWidth = 36.dp, minHeight = 36.dp) {
                    Icon(
                        imageVector = if (task.state == DownloadTaskState.DOWNLOADING) MiuixIcons.Useful.Pause else MiuixIcons.Useful.Play,
                        contentDescription = "暂停/继续",
                        tint = colorScheme.primary,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }
            IconButton(onClick = onDelete, minWidth = 36.dp, minHeight = 36.dp) {
                Icon(MiuixIcons.Useful.Delete, contentDescription = "删除", tint = colorScheme.onSurfaceVariantActions, modifier = Modifier.size(18.dp))
            }
        }

        if (task.state != DownloadTaskState.COMPLETED) {
            Spacer(modifier = Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = progress,
                height = 5.dp,
                colors = ProgressIndicatorDefaults.progressIndicatorColors(
                    foregroundColor = if (task.state == DownloadTaskState.FAILED) colorScheme.error else colorScheme.primary,
                    backgroundColor = colorScheme.secondaryContainer,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

private fun formatBytesCompact(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1024.0) String.format(Locale.US, "%.2f GB", mb / 1024.0)
    else String.format(Locale.US, "%.1f MB", mb)
}

private fun formatEta(sec: Long): String {
    if (sec <= 0L) return ""
    val h = sec / 3600
    val m = (sec % 3600) / 60
    val s = sec % 60
    return if (h > 0) String.format(Locale.US, " · 剩余 %d:%02d:%02d", h, m, s)
    else String.format(Locale.US, " · 剩余 %02d:%02d", m, s)
}

private fun formatTaskStatus(task: DownloadTaskSnapshot): String {
    val speedKb = task.speedBytesPerSec / 1024.0
    val speedStr = if (speedKb >= 1024.0) String.format(Locale.US, "%.1f MB/s", speedKb / 1024.0)
    else String.format(Locale.US, "%.0f KB/s", speedKb)
    val dlStr = formatBytesCompact(task.downloadedBytes)
    val totalStr = if (task.totalBytesEstimate > 0) "/${formatBytesCompact(task.totalBytesEstimate)}" else ""
    val etaStr = formatEta(task.etaSeconds)
    val failNote = if (task.failedSegments > 0) " · 失败 ${task.failedSegments} 片" else ""

    return when (task.state) {
        DownloadTaskState.QUEUED -> "等待中 · ${task.playlistGroup}"
        DownloadTaskState.DOWNLOADING -> "下载中 ${task.completedSegments}/${task.totalSegments} · $dlStr$totalStr · $speedStr$etaStr$failNote"
        DownloadTaskState.REFRESHING_TOKEN -> "正在续租加密 Token…"
        DownloadTaskState.RELAYING -> "403 自动接力 (${task.relayAttempts}/${task.maxRelayAttempts})…"
        DownloadTaskState.MUXING -> "正在无损封装…"
        DownloadTaskState.PAUSED -> "已暂停 · ${task.completedSegments}/${task.totalSegments} · $dlStr$totalStr"
        DownloadTaskState.COMPLETED -> "已完成 · $dlStr · 点击播放 · ${task.playlistGroup}"
        DownloadTaskState.FAILED -> "失败：${task.errorMessage ?: "未知错误"}$failNote"
    }
}
