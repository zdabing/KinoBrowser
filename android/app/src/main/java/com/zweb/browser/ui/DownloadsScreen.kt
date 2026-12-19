package com.zweb.browser.ui

import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.OpenableColumns
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import android.widget.Toast
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import com.zweb.browser.bridge.CoreBridge
import com.zweb.browser.model.AppRoute
import com.zweb.browser.model.FileDownloadStatus
import com.zweb.browser.model.GenericFileDownloadTask
import com.zweb.browser.service.GenericFileDownloadManager
import com.zweb.browser.service.MediaDownloadService
import com.zweb.browser.service.MediaExportHelper
import com.zweb.browser.ui.components.KinoAppBottomNavBar
import com.zweb.browser.ui.components.KinoBadgePill
import com.zweb.browser.ui.components.KinoBottomNavTab
import com.zweb.browser.ui.components.KinoCard
import com.zweb.browser.ui.components.KinoDivider
import com.zweb.browser.ui.components.KinoEmptyStateCard
import com.zweb.browser.ui.components.KinoIconButton
import com.zweb.browser.ui.components.KinoIcons
import com.zweb.browser.ui.components.KinoLinearProgressBar
import com.zweb.browser.ui.components.KinoModalBottomSheet
import com.zweb.browser.ui.components.KinoPrimaryPillButton
import com.zweb.browser.ui.components.KinoSecondaryPillButton
import com.zweb.browser.ui.components.KinoSectionHeader
import com.zweb.browser.ui.components.KinoTextField
import com.zweb.browser.ui.components.KinoTopBar
import com.zweb.browser.ui.components.KinoTopBarActionPill
import com.zweb.browser.ui.theme.KinoTheme
import uniffi.zbrowser_core.DownloadTaskSnapshot
import uniffi.zbrowser_core.DownloadTaskState
import java.util.Locale

@Composable
fun DownloadsScreen(
    tabCount: Int,
    playlistGroups: List<String>,
    onPlayLocal: (String, String) -> Unit,
    onPlayActiveDownload: (DownloadTaskSnapshot) -> Unit = {},
    onPlayLocalUri: (Uri, String, Pair<Uri, String>?) -> Unit = { _, _, _ -> },
    onAddManualDownloads: (String, String, String) -> Unit,
    onInstallApk: (File) -> Unit = {},
    onOpenLocalTxt: (File) -> Unit = {},
    onNavigateRoute: (AppRoute) -> Unit,
    onOpenTabs: () -> Unit,
) {
    val context = LocalContext.current
    val colors = KinoTheme.colors
    val tasks by MediaDownloadService.tasks.collectAsState()
    val fileTasks by GenericFileDownloadManager.tasks.collectAsState()
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            GenericFileDownloadManager.init(context)
            MediaDownloadService.refreshNow(context, forceDiskScan = true)
        }
    }

    var activeFilter by remember { mutableStateOf("全部") }
    var activeGroup by remember { mutableStateOf("全部") }
    var manualSheetOpen by remember { mutableStateOf(false) }
    var localPlaySheetOpen by remember { mutableStateOf(false) }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedTaskIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var pendingDeleteTasks by remember { mutableStateOf<List<DownloadTaskSnapshot>>(emptyList()) }
    var activeActionTask by remember { mutableStateOf<DownloadTaskSnapshot?>(null) }
    val ioScope = rememberCoroutineScope()

    BackHandler(enabled = selectionMode) {
        selectionMode = false
        selectedTaskIds = emptySet()
    }

    val activeTasks = remember(tasks) {
        tasks.filter { it.state != DownloadTaskState.COMPLETED }
    }
    val completedTasks = remember(tasks) {
        tasks.filter { it.state == DownloadTaskState.COMPLETED }
    }
    val activeFileTasks = remember(fileTasks) {
        fileTasks.filter { it.status == FileDownloadStatus.DOWNLOADING }
    }
    val completedFileTasks = remember(fileTasks) {
        fileTasks.filter { it.status == FileDownloadStatus.COMPLETED }
    }
    val failedFileTasks = remember(fileTasks) {
        fileTasks.filter { it.status == FileDownloadStatus.FAILED || it.status == FileDownloadStatus.CANCELED }
    }

    val storageStats by produceState(initialValue = 0L to 0L, tasks, fileTasks) {
        value = withContext(Dispatchers.IO) {
            val usedBytes = tasks.sumOf { it.downloadedBytes } + fileTasks.sumOf { it.downloadedBytes }
            val availBytes = runCatching {
                val stat = StatFs((context.getExternalFilesDir(null) ?: Environment.getDataDirectory()).path)
                stat.availableBytes
            }.getOrDefault(0L)
            usedBytes to availBytes
        }
    }

    val filteredActive = remember(activeTasks, activeFilter, activeGroup) {
        if (activeFilter == "已完成" || activeFilter == "文件") emptyList()
        else activeTasks.filter { activeGroup == "全部" || it.playlistGroup == activeGroup }
    }
    val filteredCompleted = remember(completedTasks, activeFilter, activeGroup) {
        if (activeFilter == "下载中" || activeFilter == "文件") emptyList()
        else completedTasks.filter { activeGroup == "全部" || it.playlistGroup == activeGroup }
    }
    val filteredFileTasks = remember(fileTasks, activeFileTasks, completedFileTasks, failedFileTasks, activeFilter) {
        when (activeFilter) {
            "下载中" -> activeFileTasks + failedFileTasks
            "已完成" -> completedFileTasks
            "播放列表" -> emptyList()
            else -> fileTasks
        }
    }

    Scaffold(
        containerColor = colors.background,
        topBar = {
            KinoTopBar(
                title = "媒体与下载",
                actions = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        KinoTopBarActionPill(
                            text = "本地播放",
                            leadingIcon = Icons.Rounded.VideoLibrary,
                            containerColor = colors.primarySoft,
                            contentColor = colors.primaryDeep,
                            onClick = { localPlaySheetOpen = true },
                        )
                        KinoTopBarActionPill(
                            text = "新建链接",
                            leadingIcon = Icons.Rounded.Add,
                            containerColor = colors.primary,
                            contentColor = colors.onPrimary,
                            onClick = { manualSheetOpen = true },
                        )
                    }
                },
            )
        },
        bottomBar = {
            if (selectionMode) {
                val selectedList = filteredCompleted.filter { it.taskId in selectedTaskIds }
                val allSelected = filteredCompleted.isNotEmpty() && selectedList.size == filteredCompleted.size
                val selectedBytes = selectedList.sumOf { it.downloadedBytes }
                Surface(
                    color = colors.surfaceCard,
                    shadowElevation = 6.dp,
                    border = BorderStroke(0.6.dp, colors.borderHairline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Surface(
                                onClick = {
                                    selectedTaskIds = if (allSelected) {
                                        emptySet()
                                    } else {
                                        filteredCompleted.map { it.taskId }.toSet()
                                    }
                                },
                                shape = CircleShape,
                                color = colors.surfaceTrack,
                            ) {
                                Text(
                                    text = if (allSelected) "取消全选" else "全选",
                                    color = colors.textPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                )
                            }
                            Column {
                                Text(
                                    text = "已选 ${selectedList.size} 部",
                                    color = colors.textPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                if (selectedBytes > 0L) {
                                    Text(
                                        text = "共 ${formatBytesCompact(selectedBytes)}",
                                        color = colors.textMuted,
                                        fontSize = 11.sp,
                                    )
                                }
                            }
                        }
                        Surface(
                            onClick = {
                                if (selectedList.isNotEmpty()) {
                                    pendingDeleteTasks = selectedList
                                }
                            },
                            enabled = selectedList.isNotEmpty(),
                            shape = CircleShape,
                            color = if (selectedList.isNotEmpty()) colors.error else colors.surfaceTrack,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = null,
                                    tint = if (selectedList.isNotEmpty()) Color.White else colors.textMuted,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = "删除所选",
                                    color = if (selectedList.isNotEmpty()) Color.White else colors.textMuted,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
            } else {
                KinoAppBottomNavBar(
                    activeTab = KinoBottomNavTab.MEDIA,
                    tabCount = tabCount,
                    hasActiveDownloads = activeTasks.any { it.state == DownloadTaskState.DOWNLOADING } || activeFileTasks.isNotEmpty(),
                    onSelectHome = { onNavigateRoute(AppRoute.BROWSER) },
                    onSelectMedia = {},
                    onOpenTabs = onOpenTabs,
                    onSelectSettings = { onNavigateRoute(AppRoute.SETTINGS) },
                )
            }
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (tasks.isNotEmpty() || fileTasks.isNotEmpty()) {
                // 1. Horizontal Filter Pills
                item {
                    val activeTotal = activeTasks.size + activeFileTasks.size + failedFileTasks.size
                    val completedTotal = completedTasks.size + completedFileTasks.size
                    val filterChips = listOf(
                        "全部" to null,
                        "下载中" to activeTotal.takeIf { it > 0 },
                        "文件" to fileTasks.size.takeIf { it > 0 },
                        "已完成" to completedTotal.takeIf { it > 0 },
                        "播放列表" to null,
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(filterChips) { (label, count) ->
                            val selected = activeFilter == label
                            Surface(
                                onClick = { activeFilter = label },
                                shape = CircleShape,
                                color = if (selected) colors.primary else colors.surfaceTrack,
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 15.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = label,
                                        color = if (selected) colors.onPrimary else colors.textSecondary,
                                        fontSize = 13.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    )
                                    if (count != null) {
                                        Box(
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .background(if (selected) colors.onPrimary.copy(alpha = 0.24f) else colors.primarySoft)
                                                .padding(horizontal = 6.dp, vertical = 1.dp),
                                        ) {
                                            Text(
                                                text = count.toString(),
                                                color = if (selected) colors.onPrimary else colors.primaryDeep,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Optional Playlist Group Filter Row
                if (activeFilter == "播放列表" && playlistGroups.isNotEmpty()) {
                    item {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(listOf("全部") + playlistGroups) { grp ->
                                val selected = activeGroup == grp
                                Surface(
                                    onClick = { activeGroup = grp },
                                    shape = CircleShape,
                                    color = if (selected) colors.primarySoft else colors.surfaceCard,
                                    border = BorderStroke(1.dp, if (selected) colors.primary else colors.borderHairline),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        Icon(Icons.Rounded.Folder, contentDescription = null, tint = if (selected) colors.primary else colors.textMuted, modifier = Modifier.size(14.dp))
                                        Text(grp, color = if (selected) colors.primaryDeep else colors.textSecondary, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                }

                // 2. Compact Storage Indicator Strip
                item {
                    val (usedBytes, availBytes) = storageStats
                    val totalCap = (usedBytes + availBytes).coerceAtLeast(1L)
                    val usedFraction = (usedBytes.toFloat() / totalCap.toFloat()).coerceIn(0.02f, 1f)
                    KinoCard(
                        modifier = Modifier.fillMaxWidth(),
                        cornerRadius = 16.dp,
                        containerColor = colors.surfaceSubtle,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(Icons.Rounded.Storage, contentDescription = null, tint = colors.primary, modifier = Modifier.size(16.dp))
                                Text(
                                    text = "本地缓存已用 ${formatBytesCompact(usedBytes)}",
                                    color = colors.textPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            Text(
                                text = "剩余 ${formatBytesCompact(availBytes)}",
                                color = colors.textMuted,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        KinoLinearProgressBar(
                            progress = usedFraction,
                            color = colors.primary,
                            trackColor = colors.surfaceTrack,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(7.dp),
                        )
                    }
                }
            }

            // 3. Active Downloading Section
            if (filteredActive.isNotEmpty()) {
                item {
                    KinoSectionHeader(title = "正在下载 · ${filteredActive.size}")
                }
                items(filteredActive, key = { it.taskId }) { task ->
                    ActiveDownloadCard(
                        task = task,
                        onPlay = { onPlayActiveDownload(task) },
                        onTogglePause = {
                            if (task.state == DownloadTaskState.DOWNLOADING) {
                                MediaDownloadService.pauseTask(context, task.taskId)
                            } else {
                                MediaDownloadService.startTask(context, task.taskId)
                            }
                        },
                        onRetry = {
                            MediaDownloadService.startTask(context, task.taskId)
                            MediaDownloadService.refreshNow()
                        },
                        onDelete = {
                            pendingDeleteTasks = listOf(task)
                        },
                    )
                }
            }

            // 3b. Built-in Generic & APK File Downloads
            if (filteredFileTasks.isNotEmpty()) {
                item {
                    KinoSectionHeader(title = "文件与安装包 · ${filteredFileTasks.size}")
                }
                items(filteredFileTasks, key = { it.id }) { fileTask ->
                    GenericFileDownloadCard(
                        task = fileTask,
                        onInstallApk = {
                            val f = File(fileTask.localPath)
                            if (f.isFile) {
                                onInstallApk(f)
                            } else {
                                Toast.makeText(context, "安装包文件不存在，请重新下载", Toast.LENGTH_SHORT).show()
                            }
                        },
                        onOpenFile = {
                            val f = File(fileTask.localPath)
                            val ext = f.extension.lowercase()
                            if (f.isFile && (ext == "txt" || ext == "md" || fileTask.mimeType.startsWith("text/plain", ignoreCase = true))) {
                                onOpenLocalTxt(f)
                            } else {
                                MediaExportHelper.openGenericFile(context, f, fileTask.mimeType).onFailure { err ->
                                    Toast.makeText(context, err.message ?: "无法打开该文件", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        onShareFile = {
                            val f = File(fileTask.localPath)
                            MediaExportHelper.shareGenericFile(context, f, fileTask.mimeType).onFailure { err ->
                                Toast.makeText(context, err.message ?: "无法分享该文件", Toast.LENGTH_SHORT).show()
                            }
                        },
                        onCancel = { GenericFileDownloadManager.cancel(context, fileTask.id) },
                        onRetry = { GenericFileDownloadManager.retry(context, fileTask.id) },
                        onDelete = { GenericFileDownloadManager.delete(context, fileTask.id) },
                    )
                }
            } else if (activeFilter == "文件") {
                item {
                    KinoEmptyStateCard(
                        icon = KinoIcons.Download,
                        title = "暂无已下载的文件",
                        description = "在网页中下载 APK 安装包或文件时，会保留在这里",
                        actionLabel = "前往浏览",
                        actionIcon = Icons.Rounded.Explore,
                        onAction = { onNavigateRoute(AppRoute.BROWSER) },
                    )
                }
            }

            // 4. Completed Offline Library Section (with Dedicated Empty State!)
            if (activeFilter != "下载中" && activeFilter != "文件") {
                if (filteredCompleted.isNotEmpty() || (filteredFileTasks.isEmpty() && filteredActive.isEmpty())) {
                    item {
                        KinoSectionHeader(
                            title = "已完成影片${if (filteredCompleted.isNotEmpty()) " · ${filteredCompleted.size}" else ""}",
                            trailing = {
                                if (filteredCompleted.isNotEmpty()) {
                                    Surface(
                                        onClick = {
                                            if (selectionMode) {
                                                selectionMode = false
                                                selectedTaskIds = emptySet()
                                            } else {
                                                selectionMode = true
                                                selectedTaskIds = emptySet()
                                            }
                                        },
                                        shape = CircleShape,
                                        color = if (selectionMode) colors.primary else colors.surfaceTrack,
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Checklist,
                                                contentDescription = null,
                                                tint = if (selectionMode) colors.onPrimary else colors.textSecondary,
                                                modifier = Modifier.size(14.dp),
                                            )
                                            Text(
                                                text = if (selectionMode) "完成" else "批量管理",
                                                color = if (selectionMode) colors.onPrimary else colors.textSecondary,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Medium,
                                            )
                                        }
                                    }
                                }
                            },
                        )
                    }
                }
                if (filteredCompleted.isEmpty()) {
                    if (filteredFileTasks.isEmpty() && filteredActive.isEmpty()) {
                        item {
                            KinoEmptyStateCard(
                                icon = Icons.Rounded.CloudDownload,
                                title = "暂无已保存的离线影片",
                                description = "播放网页视频时，点击下载按钮即可保存到这里",
                                actionLabel = "前往浏览发现视频",
                                actionIcon = Icons.Rounded.Explore,
                                onAction = { onNavigateRoute(AppRoute.BROWSER) },
                            )
                        }
                    }
                } else {
                    item {
                        KinoCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 18.dp) {
                            filteredCompleted.forEachIndexed { idx, task ->
                                if (idx > 0) KinoDivider()
                                val isSelected = task.taskId in selectedTaskIds
                                CompletedMediaCard(
                                    task = task,
                                    selectionMode = selectionMode,
                                    selected = isSelected,
                                    onPlay = {
                                        if (selectionMode) {
                                            selectedTaskIds = if (isSelected) selectedTaskIds - task.taskId else selectedTaskIds + task.taskId
                                        } else {
                                            onPlayLocal(task.outputPath, task.title)
                                        }
                                    },
                                    onLongClick = {
                                        if (!selectionMode) {
                                            selectionMode = true
                                            selectedTaskIds = setOf(task.taskId)
                                        } else {
                                            selectedTaskIds = if (isSelected) selectedTaskIds - task.taskId else selectedTaskIds + task.taskId
                                        }
                                    },
                                    onMoreActions = {
                                        activeActionTask = task
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (pendingDeleteTasks.isNotEmpty()) {
        val count = pendingDeleteTasks.size
        val totalBytes = pendingDeleteTasks.sumOf { it.downloadedBytes }
        val isSingle = count == 1
        val singleTask = pendingDeleteTasks.first()
        KinoModalBottomSheet(
            onDismiss = { pendingDeleteTasks = emptyList() },
            title = if (isSingle) "确认删除影片？" else "确认批量删除 $count 部影片？",
            subtitle = if (totalBytes > 0L) "将释放 ${formatBytesCompact(totalBytes)} 本地空间" else null,
        ) { _ ->
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                KinoCard(
                    modifier = Modifier.fillMaxWidth(),
                    containerColor = colors.errorSoft,
                    borderColor = colors.error.copy(alpha = 0.35f),
                    contentPadding = PaddingValues(14.dp),
                ) {
                    Text(
                        text = if (isSingle) {
                            "确定删除「${singleTask.title}」？本地视频文件将一并清理，无法恢复。"
                        } else {
                            "确定删除选中的 $count 部影片？本地视频文件将一并清理，无法恢复。"
                        },
                        color = colors.error,
                        fontSize = 13.5.sp,
                        lineHeight = 19.sp,
                    )
                }
                KinoPrimaryPillButton(
                    text = "确认删除",
                    leadingIcon = Icons.Rounded.DeleteOutline,
                    containerColor = colors.error,
                    contentColor = Color.White,
                    onClick = {
                        val toDelete = pendingDeleteTasks
                        pendingDeleteTasks = emptyList()
                        toDelete.forEach { MediaDownloadService.deleteTask(context, it) }
                        if (selectionMode) {
                            selectedTaskIds = selectedTaskIds - toDelete.map { it.taskId }.toSet()
                            if (selectedTaskIds.isEmpty()) selectionMode = false
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                KinoSecondaryPillButton(
                    text = "取消",
                    contentColor = colors.textSecondary,
                    onClick = { pendingDeleteTasks = emptyList() },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    if (manualSheetOpen) {
        ManualDownloadSheet(
            playlistGroups = playlistGroups,
            onDismiss = { manualSheetOpen = false },
            onSubmit = { urls, ref, grp ->
                manualSheetOpen = false
                onAddManualDownloads(urls, ref, grp)
            },
        )
    }

    if (localPlaySheetOpen) {
        LocalVideoPlayerSheet(
            onDismiss = { localPlaySheetOpen = false },
            onStartPlay = { videoUri, videoTitle, subPair ->
                localPlaySheetOpen = false
                onPlayLocalUri(videoUri, videoTitle, subPair)
            },
        )
    }

    activeActionTask?.let { actionTask ->
        val sourceFile = File(actionTask.outputPath)
        KinoModalBottomSheet(
            onDismiss = { activeActionTask = null },
            title = actionTask.title,
            subtitle = "${formatBytesCompact(actionTask.downloadedBytes)} · ${actionTask.playlistGroup}",
        ) { hide ->
            com.zweb.browser.ui.components.KinoSettingRow(
                title = "在 Kino 影院播放",
                icon = Icons.Rounded.PlayArrow,
                iconTint = colors.primary,
                iconBg = colors.primarySoft,
                showChevron = true,
                onClick = {
                    hide()
                    onPlayLocal(actionTask.outputPath, actionTask.title)
                },
            )
            KinoDivider()
            com.zweb.browser.ui.components.KinoSettingRow(
                title = "导出到系统相册",
                subtitle = "保存到 Movies/KinoBrowser",
                icon = Icons.Rounded.PhotoLibrary,
                iconTint = colors.shield,
                iconBg = colors.shieldSoft,
                onClick = {
                    hide()
                    Toast.makeText(context, "正在导出到系统相册…", Toast.LENGTH_SHORT).show()
                    ioScope.launch(Dispatchers.IO) {
                        val res = MediaExportHelper.exportVideoToGallery(context, sourceFile, actionTask.title)
                        withContext(Dispatchers.Main) {
                            res.onSuccess {
                                Toast.makeText(context, "已导出至相册：$it", Toast.LENGTH_SHORT).show()
                            }.onFailure { err ->
                                Toast.makeText(context, "导出失败：${err.message}", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                },
            )
            KinoDivider()
            com.zweb.browser.ui.components.KinoSettingRow(
                title = "分享视频给其他应用",
                icon = Icons.Rounded.Share,
                iconTint = colors.mediaAccent,
                iconBg = colors.mediaAccentSoft,
                onClick = {
                    hide()
                    MediaExportHelper.shareLocalMedia(context, sourceFile, actionTask.title).onFailure {
                        Toast.makeText(context, "无法分享：${it.message}", Toast.LENGTH_SHORT).show()
                    }
                },
            )
            KinoDivider()
            com.zweb.browser.ui.components.KinoSettingRow(
                title = "用其他播放器打开",
                icon = Icons.Rounded.OpenInNew,
                iconTint = colors.warning,
                iconBg = colors.warningSoft,
                onClick = {
                    hide()
                    MediaExportHelper.openWithExternalPlayer(context, sourceFile).onFailure {
                        Toast.makeText(context, "未找到可用的外部播放器", Toast.LENGTH_SHORT).show()
                    }
                },
            )
            KinoDivider()
            com.zweb.browser.ui.components.KinoSettingRow(
                title = "删除本地影片",
                icon = Icons.Rounded.DeleteOutline,
                iconTint = colors.error,
                iconBg = colors.errorSoft,
                onClick = {
                    hide()
                    pendingDeleteTasks = listOf(actionTask)
                },
            )
        }
    }
}

@Composable
private fun ActiveDownloadCard(
    task: DownloadTaskSnapshot,
    onPlay: () -> Unit,
    onTogglePause: () -> Unit,
    onRetry: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = KinoTheme.colors
    val muxInfo by remember(task.taskId) {
        MediaDownloadService.muxProgress
            .map { if (task.state == DownloadTaskState.MUXING) it[task.taskId] else null }
            .distinctUntilChanged()
    }.collectAsState(initial = null)
    val progress = when {
        task.state == DownloadTaskState.MUXING && muxInfo != null -> (muxInfo!!.first / 100f).coerceIn(0f, 1f)
        task.totalSegments > 0 -> (task.completedSegments.toFloat() / task.totalSegments).coerceIn(0f, 1f)
        else -> 0f
    }
    val pct = (progress * 100).toInt()
    val isFailed = task.state == DownloadTaskState.FAILED

    KinoCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 13.dp, vertical = 12.dp),
        onClick = onPlay,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            // Compact Left Play + Format Badge
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF161B26)),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = "边下边播",
                        tint = Color.White.copy(alpha = 0.92f),
                        modifier = Modifier.size(19.dp),
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(if (isFailed) colors.error else colors.mediaAccent)
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    ) {
                        Text(
                            text = task.containerType.uppercase(Locale.US).ifBlank { "MP4" },
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }

            // Right Content: Title + Compact Action Icons / Full-Width Bar / Full-Width Telemetry
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = task.title,
                        color = colors.textPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 4.dp),
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        KinoIconButton(
                            onClick = if (isFailed || task.failedSegments > 0) onRetry else onTogglePause,
                            containerColor = if (isFailed) colors.error.copy(alpha = 0.14f) else colors.primarySoft,
                            visualSize = 32.dp,
                        ) {
                            Icon(
                                imageVector = when {
                                    isFailed || task.failedSegments > 0 -> Icons.Rounded.Refresh
                                    task.state == DownloadTaskState.DOWNLOADING -> Icons.Rounded.Pause
                                    else -> Icons.Rounded.PlayArrow
                                },
                                contentDescription = "控制下载",
                                tint = if (isFailed) colors.error else colors.primary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        KinoIconButton(
                            onClick = onDelete,
                            containerColor = colors.surfaceTrack,
                            visualSize = 32.dp,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "删除",
                                tint = colors.textMuted,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
                KinoLinearProgressBar(
                    progress = progress,
                    color = if (isFailed) colors.error else colors.primary,
                    trackColor = colors.surfaceTrack,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(7.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = muxInfo?.second ?: formatTaskStatus(task),
                        color = if (isFailed) colors.error else if (muxInfo != null) colors.primaryDeep else colors.textMuted,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp),
                    )
                    Text(
                        text = if (isFailed) "失败" else "$pct%",
                        color = if (isFailed) colors.error else colors.primaryDeep,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
        }
    }
}

private data class LocalVideoMeta(
    val thumbnail: ImageBitmap?,
    val resolutionLabel: String,
    val durationLabel: String,
)

private object LocalVideoMetaCache {
    private val cache = LruCache<String, LocalVideoMeta>(48)

    suspend fun load(path: String): LocalVideoMeta? = withContext(Dispatchers.IO) {
        if (path.isBlank()) return@withContext null
        val file = File(path)
        if (!file.exists() || file.length() <= 1024L) return@withContext null
        val key = "$path:${file.lastModified()}:${file.length()}"
        cache.get(key)?.let { return@withContext it }

        val retriever = MediaMetadataRetriever()
        val meta = runCatching {
            retriever.setDataSource(path)
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L

            // Pick a frame past black intro fade-in (10% into the video, clamped to 3s..30s)
            val sampleMs = when {
                durationMs > 300_000L -> 30_000L
                durationMs > 30_000L -> (durationMs / 10L).coerceIn(3_000L, 30_000L)
                durationMs > 4_000L -> durationMs / 3L
                else -> 1_000L
            }
            val bmp = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                    retriever.getScaledFrameAtTime(
                        sampleMs * 1000L,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        320,
                        180,
                    )
                } else {
                    retriever.getFrameAtTime(sampleMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                }
            }.getOrNull() ?: runCatching {
                retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }.getOrNull()

            LocalVideoMeta(
                thumbnail = bmp?.asImageBitmap(),
                resolutionLabel = formatResolutionBadge(width, height),
                durationLabel = formatDurationCompact(durationMs),
            )
        }.getOrNull()
        runCatching { retriever.release() }
        if (meta != null) cache.put(key, meta)
        meta
    }

    private fun formatResolutionBadge(width: Int, height: Int): String {
        if (width <= 0 || height <= 0) return ""
        val maxDim = maxOf(width, height)
        val minDim = minOf(width, height)
        return when {
            maxDim >= 3600 || minDim >= 2000 -> "4K"
            maxDim >= 2400 || minDim >= 1350 -> "2K"
            maxDim >= 1800 || minDim >= 1000 -> "1080P"
            maxDim >= 1200 || minDim >= 680 -> "720P"
            maxDim >= 800 || minDim >= 440 -> "480P"
            else -> "${minDim}P"
        }
    }

    private fun formatDurationCompact(durationMs: Long): String {
        if (durationMs <= 0L) return ""
        val totalSec = durationMs / 1000L
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0L) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%02d:%02d", m, s)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CompletedMediaCard(
    task: DownloadTaskSnapshot,
    selectionMode: Boolean,
    selected: Boolean,
    onPlay: () -> Unit,
    onLongClick: () -> Unit,
    onMoreActions: () -> Unit,
) {
    val colors = KinoTheme.colors
    val videoMeta by produceState<LocalVideoMeta?>(initialValue = null, key1 = task.outputPath) {
        value = LocalVideoMetaCache.load(task.outputPath)
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (selectionMode && selected) colors.primarySoft.copy(alpha = 0.45f) else Color.Transparent)
            .combinedClickable(
                onClick = onPlay,
                onLongClick = onLongClick,
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (selectionMode) {
                Box(
                    modifier = Modifier.size(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (selected) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = "已选中",
                            tint = colors.primary,
                            modifier = Modifier.size(22.dp),
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .border(1.8.dp, colors.textMuted.copy(alpha = 0.6f), CircleShape),
                        )
                    }
                }
            }
            Box(
                modifier = Modifier
                    .size(width = 84.dp, height = 48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(Color(0xFF1A2236), Color(0xFF101522)),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                val thumb = videoMeta?.thumbnail
                if (thumb != null) {
                    Image(
                        bitmap = thumb,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(20.dp),
                    )
                }
                val durLabel = videoMeta?.durationLabel.orEmpty()
                if (durLabel.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(3.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color.Black.copy(alpha = 0.72f))
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                    ) {
                        Text(
                            text = durLabel,
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = task.title,
                    color = colors.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val resLabel = videoMeta?.resolutionLabel.orEmpty()
                    if (resLabel.isNotBlank()) {
                        KinoBadgePill(
                            text = resLabel,
                            containerColor = colors.primarySoft,
                            contentColor = colors.primaryDeep,
                        )
                    } else {
                        KinoBadgePill(
                            text = task.containerType.uppercase(Locale.US).ifBlank { "MP4" },
                            containerColor = colors.shieldSoft,
                            contentColor = colors.shield,
                        )
                    }
                    Text(
                        text = "${formatBytesCompact(task.downloadedBytes)} · ${task.playlistGroup}",
                        color = colors.textMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (!selectionMode) {
                KinoIconButton(onClick = onMoreActions) {
                    Icon(Icons.Rounded.MoreVert, contentDescription = "更多操作", tint = colors.textMuted, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun ManualDownloadSheet(
    playlistGroups: List<String>,
    onDismiss: () -> Unit,
    onSubmit: (String, String, String) -> Unit,
) {
    var urlsText by remember { mutableStateOf("") }
    var refererText by remember { mutableStateOf("") }
    var selectedGroup by remember { mutableStateOf(playlistGroups.firstOrNull() ?: "默认下载") }

    KinoModalBottomSheet(
        onDismiss = onDismiss,
        title = "手动新建下载链接",
    ) { hide ->
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            KinoTextField(
                value = urlsText,
                onValueChange = { urlsText = it },
                placeholder = "https://example.com/master.m3u8",
                singleLine = false,
                minLines = 3,
            )
            KinoTextField(
                value = refererText,
                onValueChange = { refererText = it },
                placeholder = "Referer 来源网址（可选，防盗链时填写）",
            )
            KinoPrimaryPillButton(
                text = "加入多线程下载队列",
                enabled = urlsText.isNotBlank(),
                onClick = {
                    hide()
                    onSubmit(urlsText, refererText, selectedGroup)
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun LocalVideoPlayerSheet(
    onDismiss: () -> Unit,
    onStartPlay: (Uri, String, Pair<Uri, String>?) -> Unit,
) {
    val context = LocalContext.current
    val colors = KinoTheme.colors
    var pickedVideoUri by remember { mutableStateOf<Uri?>(null) }
    var pickedVideoName by remember { mutableStateOf("") }
    var pickedSubUri by remember { mutableStateOf<Uri?>(null) }
    var pickedSubName by remember { mutableStateOf("") }

    fun queryDisplayName(uri: Uri, fallback: String): String {
        val name = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) c.getString(idx) else null
                } else null
            }
        }.getOrNull()?.trim()
        return name?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: fallback
    }

    val videoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            pickedVideoUri = uri
            pickedVideoName = queryDisplayName(uri, "本地视频")
        }
    }

    val subtitlePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            pickedSubUri = uri
            pickedSubName = queryDisplayName(uri, "本地字幕")
        }
    }

    KinoModalBottomSheet(
        onDismiss = onDismiss,
        title = "播放本地视频",
        subtitle = "选择手机里的视频，并可外挂本地字幕 (.srt / .vtt / .ass)",
    ) { hide ->
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            KinoCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { videoPickerLauncher.launch(arrayOf("video/*")) }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.primarySoft),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.VideoLibrary,
                            contentDescription = null,
                            tint = colors.primaryDeep,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (pickedVideoUri == null) "选择本地视频" else pickedVideoName,
                            color = colors.textPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (pickedVideoUri == null) "支持 MP4 / MKV / WebM / M3U8 等" else "点击可更换视频文件",
                            color = colors.textMuted,
                            fontSize = 12.sp,
                            maxLines = 1,
                        )
                    }
                }
                KinoDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { subtitlePickerLauncher.launch(arrayOf("*/*")) }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.surfaceTrack),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Subtitles,
                            contentDescription = null,
                            tint = if (pickedSubUri != null) colors.primaryDeep else colors.textSecondary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (pickedSubUri == null) "外挂本地字幕（可选）" else pickedSubName,
                            color = colors.textPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (pickedSubUri == null) "可选 · 支持 .srt / .vtt / .ass / .ssa" else "播放时自动默认开启该字幕",
                            color = colors.textMuted,
                            fontSize = 12.sp,
                            maxLines = 1,
                        )
                    }
                    if (pickedSubUri != null) {
                        KinoIconButton(
                            icon = Icons.Rounded.Close,
                            contentDescription = "清除字幕",
                            onClick = {
                                pickedSubUri = null
                                pickedSubName = ""
                            },
                            visualSize = 32.dp,
                        )
                    }
                }
            }

            KinoPrimaryPillButton(
                text = "开始播放",
                enabled = pickedVideoUri != null,
                onClick = {
                    val vUri = pickedVideoUri ?: return@KinoPrimaryPillButton
                    val title = pickedVideoName.substringBeforeLast('.').ifBlank { "本地视频" }
                    val subPair = pickedSubUri?.let { it to pickedSubName.ifBlank { "本地字幕" } }
                    hide()
                    onStartPlay(vUri, title, subPair)
                },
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

@Composable
private fun GenericFileDownloadCard(
    task: GenericFileDownloadTask,
    onInstallApk: () -> Unit,
    onOpenFile: () -> Unit,
    onShareFile: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = KinoTheme.colors
    val badgeBg = when {
        task.status == FileDownloadStatus.FAILED || task.status == FileDownloadStatus.CANCELED -> colors.errorSoft
        task.isApk -> colors.warningSoft
        else -> colors.primarySoft
    }
    val badgeTint = when {
        task.status == FileDownloadStatus.FAILED || task.status == FileDownloadStatus.CANCELED -> colors.error
        task.isApk -> colors.warning
        else -> colors.primary
    }
    val extLabel = File(task.fileName).extension.uppercase(Locale.US).ifBlank { "FILE" }

    KinoCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 13.dp, vertical = 12.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(11.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(badgeBg)
                        .border(0.7.dp, badgeTint.copy(alpha = 0.22f), RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (task.isApk) KinoIcons.SystemUpdate else KinoIcons.Download,
                        contentDescription = null,
                        tint = badgeTint,
                        modifier = Modifier.size(21.dp),
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = task.fileName,
                        color = colors.textPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    when (task.status) {
                        FileDownloadStatus.DOWNLOADING -> {
                            val hasTotal = task.totalBytes > 0L
                            val pct = if (hasTotal) ((task.downloadedBytes * 100L) / task.totalBytes).toInt().coerceIn(0, 100) else 0
                            val speedKb = task.speedBytesPerSec / 1024.0
                            val speedStr = if (speedKb >= 1024.0) String.format(Locale.US, "%.1f MB/s", speedKb / 1024.0)
                            else String.format(Locale.US, "%.0f KB/s", speedKb)
                            val dlStr = formatBytesCompact(task.downloadedBytes)
                            val totalStr = if (hasTotal) " / ${formatBytesCompact(task.totalBytes)} ($pct%)" else ""
                            Text(
                                text = "$dlStr$totalStr · $speedStr",
                                color = colors.textMuted,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                            )
                        }
                        FileDownloadStatus.COMPLETED -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                KinoBadgePill(
                                    text = if (task.isApk) "安装包" else extLabel,
                                    containerColor = if (task.isApk) colors.warningSoft else colors.primarySoft,
                                    contentColor = if (task.isApk) colors.warning else colors.primaryDeep,
                                )
                                Text(
                                    text = formatBytesCompact(task.downloadedBytes),
                                    color = colors.textMuted,
                                    fontSize = 11.5.sp,
                                )
                            }
                        }
                        FileDownloadStatus.FAILED, FileDownloadStatus.CANCELED -> {
                            Text(
                                text = task.errorMessage?.takeIf { it.isNotBlank() } ?: "下载未完成",
                                color = colors.error,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                when (task.status) {
                    FileDownloadStatus.DOWNLOADING -> {
                        KinoIconButton(
                            icon = KinoIcons.Close,
                            contentDescription = "取消下载",
                            tint = colors.textSecondary,
                            visualSize = 32.dp,
                            iconSize = 18.dp,
                            onClick = onCancel,
                        )
                    }
                    FileDownloadStatus.COMPLETED -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Surface(
                                onClick = { if (task.isApk) onInstallApk() else onOpenFile() },
                                shape = CircleShape,
                                color = colors.primarySoft,
                            ) {
                                Text(
                                    text = if (task.isApk) "安装" else "打开",
                                    color = colors.primaryDeep,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            }
                            KinoIconButton(
                                icon = Icons.Rounded.Share,
                                contentDescription = "分享",
                                tint = colors.textSecondary,
                                visualSize = 30.dp,
                                iconSize = 17.dp,
                                onClick = onShareFile,
                            )
                            KinoIconButton(
                                icon = Icons.Rounded.DeleteOutline,
                                contentDescription = "删除",
                                tint = colors.textMuted,
                                visualSize = 30.dp,
                                iconSize = 17.dp,
                                onClick = onDelete,
                            )
                        }
                    }
                    FileDownloadStatus.FAILED, FileDownloadStatus.CANCELED -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Surface(
                                onClick = onRetry,
                                shape = CircleShape,
                                color = colors.primarySoft,
                            ) {
                                Text(
                                    text = "重试",
                                    color = colors.primaryDeep,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                )
                            }
                            KinoIconButton(
                                icon = Icons.Rounded.DeleteOutline,
                                contentDescription = "删除",
                                tint = colors.textMuted,
                                visualSize = 30.dp,
                                iconSize = 17.dp,
                                onClick = onDelete,
                            )
                        }
                    }
                }
            }

            if (task.status == FileDownloadStatus.DOWNLOADING) {
                val fraction = if (task.totalBytes > 0L) {
                    (task.downloadedBytes.toFloat() / task.totalBytes.toFloat()).coerceIn(0f, 1f)
                } else {
                    null
                }
                KinoLinearProgressBar(
                    progress = fraction,
                    color = colors.primary,
                    trackColor = colors.surfaceTrack,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(7.dp),
                )
            }
        }
    }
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
    val totalStr = if (task.totalBytesEstimate > 0) " / ${formatBytesCompact(task.totalBytesEstimate)}" else ""
    val etaStr = formatEta(task.etaSeconds)
    return when (task.state) {
        DownloadTaskState.QUEUED -> "排队中 · ${task.playlistGroup}"
        DownloadTaskState.DOWNLOADING -> "$dlStr$totalStr · $speedStr$etaStr"
        DownloadTaskState.REFRESHING_TOKEN -> "加密 Token 续租中…"
        DownloadTaskState.RELAYING -> "403 自动接力 (${task.relayAttempts}/${task.maxRelayAttempts})…"
        DownloadTaskState.MUXING -> "无损封装 MP4 中…"
        DownloadTaskState.PAUSED -> "已暂停 · $dlStr$totalStr"
        DownloadTaskState.COMPLETED -> "已完成 · $dlStr"
        DownloadTaskState.FAILED -> "失败：${task.errorMessage ?: "网络异常"}"
    }
}
