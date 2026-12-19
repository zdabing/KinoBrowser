package com.zweb.browser.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.zweb.browser.browser.MediaSniffRules
import com.zweb.browser.model.DetectedMedia
import com.zweb.browser.model.MediaKind
import com.zweb.browser.model.QualityOption
import com.zweb.browser.model.RemoteDownloaderConfig
import com.zweb.browser.model.RemoteDownloaderType
import com.zweb.browser.model.SubtitleOption
import com.zweb.browser.player.CinemaPlayerController
import com.zweb.browser.service.SelectedVideoDownload
import com.zweb.browser.ui.components.KinoCard
import com.zweb.browser.ui.components.KinoIconButton
import com.zweb.browser.ui.components.KinoModalBottomSheet
import com.zweb.browser.ui.components.KinoPrimaryPillButton
import com.zweb.browser.ui.components.KinoSwitch
import com.zweb.browser.ui.components.KinoTextField
import com.zweb.browser.ui.theme.KinoCinemaColors
import com.zweb.browser.ui.theme.KinoTheme
import com.zweb.browser.ui.theme.LocalKinoColors
import com.zweb.browser.ui.theme.darkKinoColors
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DownloaderBottomSheet(
    primaryMedia: DetectedMedia,
    allSources: List<DetectedMedia> = emptyList(),
    allSubtitles: List<SubtitleOption> = emptyList(),
    playlistGroups: List<String>,
    remoteConfig: RemoteDownloaderConfig = RemoteDownloaderConfig(),
    remotePushBusy: Boolean = false,
    probingResources: Boolean = false,
    immersiveFullscreen: Boolean = false,
    onDismiss: () -> Unit,
    onRefreshProbe: () -> Unit = {},
    onAddPlaylistGroup: (String) -> Unit,
    onPreviewVideo: (DetectedMedia) -> Unit = {},
    onStartBatchDownload: (List<SelectedVideoDownload>, List<SubtitleOption>, String, String, Boolean) -> Unit,
    onStartMseRecord: (String, String, Boolean) -> Unit = { _, _, _ -> },
    onSendBatchToRemote: (List<SelectedVideoDownload>, List<SubtitleOption>, String, RemoteDownloaderConfig?) -> Unit = { _, _, _, _ -> },
) {
    val context = LocalContext.current
    val colors = KinoTheme.colors
    val maxSheetContentHeight = (LocalConfiguration.current.screenHeightDp * 0.84f).coerceAtLeast(380f).dp

    // Merge and rank detected videos: recommended feature stream first, suspected ads last
    val sortedVideos = remember(primaryMedia, allSources) {
        val merged = (allSources + listOf(primaryMedia))
            .filter { it.url.isNotBlank() }
            .associateBy { it.url }
            .values
            .toList()
        merged.sortedWith(
            compareByDescending<DetectedMedia> { !isSuspectedAdSource(it) }
                .thenByDescending { src ->
                    val bestUrl = src.variants.firstOrNull()?.url?.ifBlank { src.url } ?: src.url
                    MediaSniffRules.isRemotePushableHttpUrl(bestUrl)
                }
                .thenByDescending { it.url == primaryMedia.url }
                .thenByDescending { it.durationSec }
                .thenByDescending { maxOf(it.videoHeight, it.variants.maxOfOrNull { v -> v.height } ?: 0) }
                .thenByDescending {
                    when (it.kind) {
                        MediaKind.HLS, MediaKind.DASH -> 2
                        MediaKind.MP4, MediaKind.WEBM -> 1
                        MediaKind.OTHER -> 0
                    }
                }
        )
    }

    val uniqueSubtitles = remember(primaryMedia, allSources, allSubtitles) {
        (allSubtitles + primaryMedia.subtitles + allSources.flatMap { it.subtitles })
            .filter { it.url.isNotBlank() }
            .distinctBy { it.url }
    }

    val recommendedVideoKey = remember(sortedVideos) {
        val picked = sortedVideos.firstOrNull { src ->
            val bestUrl = src.variants.firstOrNull()?.url?.ifBlank { src.url } ?: src.url
            !isSuspectedAdSource(src) && MediaSniffRules.isRemotePushableHttpUrl(bestUrl)
        } ?: sortedVideos.firstOrNull { !isSuspectedAdSource(it) }
        picked?.let { it.id.ifBlank { it.url } }
    }
    val adCount = remember(sortedVideos) { sortedVideos.count { isSuspectedAdSource(it) } }

    var hideAds by remember { mutableStateOf(false) }
    val visibleVideos = remember(sortedVideos, hideAds) {
        if (!hideAds) sortedVideos
        else sortedVideos.filterNot { isSuspectedAdSource(it) }.ifEmpty { sortedVideos }
    }

    // Multi-select state: keyed by stable DetectedMedia.id so token-refresh URL rewrites do not uncheck items
    val selectedVideoKeys = remember(primaryMedia.id) {
        mutableStateMapOf<String, Boolean>().apply {
            val defaultKey = recommendedVideoKey ?: sortedVideos.firstOrNull()?.let { it.id.ifBlank { it.url } }
            if (!defaultKey.isNullOrBlank()) {
                this[defaultKey] = true
            }
        }
    }
    val selectedQualityIdByKey = remember(primaryMedia.id) { mutableStateMapOf<String, String>() }
    val selectedSubtitleUrls = remember(primaryMedia.id) {
        mutableStateMapOf<String, Boolean>().apply {
            val preferred = pickPreferredSubtitle(uniqueSubtitles)
            if (preferred != null) {
                this[preferred.url] = true
            }
        }
    }

    // Auto-select preferred subtitle if subtitles arrive shortly after opening the sheet
    var autoSelectedSubOnce by remember(primaryMedia.id) { mutableStateOf(uniqueSubtitles.isNotEmpty()) }
    LaunchedEffect(uniqueSubtitles.size) {
        if (!autoSelectedSubOnce && uniqueSubtitles.isNotEmpty() && selectedSubtitleUrls.values.none { it }) {
            pickPreferredSubtitle(uniqueSubtitles)?.let { sub ->
                selectedSubtitleUrls[sub.url] = true
                autoSelectedSubOnce = true
            }
        }
    }

    var title by remember(primaryMedia.id) { mutableStateOf(primaryMedia.title.ifBlank { "网页视频" }) }
    var editingTitle by remember { mutableStateOf(false) }
    var selectedGroup by remember { mutableStateOf(playlistGroups.firstOrNull() ?: "默认下载") }
    var showFolderPicker by remember { mutableStateOf(false) }
    var addingGroup by remember { mutableStateOf(false) }
    var newGroupName by remember { mutableStateOf("") }
    var showAdvanced by remember { mutableStateOf(false) }
    var keepRawTs by remember { mutableStateOf(false) }
    var showRemoteQuickSetup by remember { mutableStateOf(false) }
    var quickRemoteType by remember(remoteConfig) { mutableStateOf(remoteConfig.type) }
    var quickRemoteUrl by remember(remoteConfig) { mutableStateOf(remoteConfig.serverUrl) }
    var quickRemoteSecret by remember(remoteConfig) { mutableStateOf(remoteConfig.secret) }

    val videoSelectionSnapshot = selectedVideoKeys.toMap()
    val qualitySelectionSnapshot = selectedQualityIdByKey.toMap()
    val subtitleSelectionSnapshot = selectedSubtitleUrls.toMap()

    val chosenVideos = remember(visibleVideos, videoSelectionSnapshot, qualitySelectionSnapshot) {
        visibleVideos.mapNotNull { src ->
            val selKey = src.id.ifBlank { src.url }
            if (videoSelectionSnapshot[selKey] != true) return@mapNotNull null
            val variants = src.variants.ifEmpty {
                listOf(QualityOption("default", formatResolutionTag(src.videoWidth, src.videoHeight).ifBlank { "原画" }, src.url, width = src.videoWidth, height = src.videoHeight))
            }
            val chosenQuality = variants.firstOrNull { it.id == qualitySelectionSnapshot[selKey] } ?: variants.first()
            SelectedVideoDownload(src, chosenQuality)
        }
    }
    val chosenSubtitles = remember(uniqueSubtitles, subtitleSelectionSnapshot) {
        uniqueSubtitles.filter { subtitleSelectionSnapshot[it.url] == true }
    }
    val totalSelectedCount = chosenVideos.size + chosenSubtitles.size
    val totalResourceCount = visibleVideos.size + uniqueSubtitles.size
    val hasAnyHlsSelected = remember(chosenVideos) {
        chosenVideos.any {
            it.media.kind == MediaKind.HLS || it.quality.url.contains(".m3u8", ignoreCase = true)
        }
    }
    val isOnlyMseSelected = remember(chosenVideos, chosenSubtitles) {
        chosenVideos.isNotEmpty() &&
            chosenVideos.all { it.media.url.startsWith("mse-record://") } &&
            chosenSubtitles.isEmpty()
    }

    val copyUrlToClipboard: (String) -> Unit = { url ->
        runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("media_url", url))
            Toast.makeText(context, "已复制直链", Toast.LENGTH_SHORT).show()
        }
    }

    val sheetBody: @Composable (compact: Boolean, onRequestClose: () -> Unit) -> Unit = { compact, onRequestClose ->
        val colors = KinoTheme.colors
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (compact) Modifier.fillMaxHeight()
                    else Modifier.heightIn(max = maxSheetContentHeight),
                ),
        ) {
            // 1. Compact Sheet Header (Stitch v3)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = if (compact) 8.dp else 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "发现资源",
                    color = colors.textPrimary,
                    fontSize = if (compact) 16.sp else 18.sp,
                    fontWeight = FontWeight.Bold,
                )
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(colors.primarySoft)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "$totalResourceCount",
                        color = colors.primaryDeep,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                    )
                }

                Spacer(modifier = Modifier.weight(1f))

                if (adCount > 0) {
                    Surface(
                        onClick = { hideAds = !hideAds },
                        shape = CircleShape,
                        color = if (hideAds) colors.primarySoft else colors.surfaceSubtle,
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (hideAds) colors.primary else colors.borderHairline,
                        ),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(if (hideAds) colors.primary else colors.textMuted),
                            )
                            Text(
                                text = "隐藏广告",
                                color = if (hideAds) colors.primaryDeep else colors.textSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }

                ProbeRefreshButton(
                    probing = probingResources,
                    onClick = onRefreshProbe,
                )

                KinoIconButton(
                    icon = Icons.Rounded.Close,
                    contentDescription = "关闭",
                    onClick = onRequestClose,
                    tint = colors.textSecondary,
                    containerColor = colors.surfaceSubtle,
                    visualSize = 34.dp,
                    iconSize = 18.dp,
                )
            }

            // 2. Scrollable Vertical Grouped Resource Checklist
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = compact)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 12.dp),
            ) {
                // Group A: Video Streams
                if (visibleVideos.isNotEmpty()) {
                    val allVideosSelected = visibleVideos.all { selectedVideoKeys[it.id.ifBlank { it.url }] == true }
                    SectionHeaderRow(
                        title = "视频流 · ${visibleVideos.size}",
                        actionLabel = if (allVideosSelected) "取消全选" else "全选",
                        onActionClick = {
                            val target = !allVideosSelected
                            visibleVideos.forEach { selectedVideoKeys[it.id.ifBlank { it.url }] = target }
                        },
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        visibleVideos.forEach { src ->
                            val selKey = src.id.ifBlank { src.url }
                            val variants = remember(src.url, src.variants, src.videoWidth, src.videoHeight) {
                                src.variants.ifEmpty {
                                    listOf(
                                        QualityOption(
                                            id = "default",
                                            label = formatResolutionTag(src.videoWidth, src.videoHeight).ifBlank { "原画" },
                                            url = src.url,
                                            width = src.videoWidth,
                                            height = src.videoHeight,
                                            estimatedBytes = src.sizeBytes,
                                            segmentCount = src.segmentCount,
                                        )
                                    )
                                }
                            }
                            val activeQuality = variants.firstOrNull { it.id == selectedQualityIdByKey[selKey] } ?: variants.first()
                            val isChecked = selectedVideoKeys[selKey] == true
                            val isRecommended = selKey == recommendedVideoKey && !isSuspectedAdSource(src)
                            val isAd = isSuspectedAdSource(src)

                            VideoResourceRowCard(
                                media = src,
                                variants = variants,
                                activeQuality = activeQuality,
                                checked = isChecked,
                                isRecommended = isRecommended,
                                isSuspectedAd = isAd,
                                isCurrentPlaying = immersiveFullscreen && src.url == primaryMedia.url,
                                probing = probingResources,
                                onToggleCheck = { selectedVideoKeys[selKey] = !isChecked },
                                onSelectQuality = { q ->
                                    selectedQualityIdByKey[selKey] = q.id
                                },
                                onPreview = { onPreviewVideo(src) },
                                onCopyUrl = { copyUrlToClipboard(activeQuality.url.ifBlank { src.url }) },
                            )
                        }
                    }
                }

                // Group B: Subtitle Files (VTT / SRT / ASS)
                if (uniqueSubtitles.isNotEmpty()) {
                    val allSubsSelected = uniqueSubtitles.all { selectedSubtitleUrls[it.url] == true }
                    Spacer(modifier = Modifier.height(2.dp))
                    SectionHeaderRow(
                        title = "字幕文件 · ${uniqueSubtitles.size}",
                        actionLabel = if (allSubsSelected) "取消全选" else "全选",
                        onActionClick = {
                            val target = !allSubsSelected
                            uniqueSubtitles.forEach { selectedSubtitleUrls[it.url] = target }
                        },
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        uniqueSubtitles.forEach { sub ->
                            val isChecked = selectedSubtitleUrls[sub.url] == true
                            SubtitleResourceRowCard(
                                subtitle = sub,
                                checked = isChecked,
                                onToggleCheck = { selectedSubtitleUrls[sub.url] = !isChecked },
                                onCopyUrl = { copyUrlToClipboard(sub.url) },
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
            }

            // 3. Sticky Bottom Action Footer (Always Visible)
            HorizontalDivider(
                thickness = 0.8.dp,
                color = colors.borderHairline,
                modifier = Modifier.padding(top = if (compact) 6.dp else 8.dp, bottom = if (compact) 6.dp else 10.dp),
            )

            // Expandable inline panels above the sticky buttons (bounded in landscape so CTAs stay visible)
            Column(
                modifier = if (compact && (editingTitle || showFolderPicker || showAdvanced || showRemoteQuickSetup)) {
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 170.dp)
                        .verticalScroll(rememberScrollState())
                } else {
                    Modifier.fillMaxWidth()
                },
            ) {
            AnimatedVisibility(visible = editingTitle) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    KinoTextField(
                        value = title,
                        onValueChange = { title = it },
                        placeholder = "输入保存文件名前缀",
                        modifier = Modifier.weight(1f),
                    )
                    Surface(
                        onClick = { editingTitle = false },
                        shape = CircleShape,
                        color = colors.primary,
                    ) {
                        Text(
                            text = "完成",
                            color = colors.onPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        )
                    }
                }
            }

            AnimatedVisibility(visible = showFolderPicker) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(playlistGroups) { group ->
                            val selected = group == selectedGroup
                            Surface(
                                onClick = {
                                    selectedGroup = group
                                    showFolderPicker = false
                                },
                                shape = CircleShape,
                                color = if (selected) colors.primary else colors.surfaceCard,
                                border = BorderStroke(1.dp, if (selected) colors.primary else colors.borderHairline),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Folder,
                                        contentDescription = null,
                                        tint = if (selected) colors.onPrimary else colors.textSecondary,
                                        modifier = Modifier.size(13.dp),
                                    )
                                    Text(
                                        text = group,
                                        color = if (selected) colors.onPrimary else colors.textPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                            }
                        }
                        item {
                            Surface(
                                onClick = { addingGroup = !addingGroup },
                                shape = CircleShape,
                                color = colors.surfaceTrack,
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(Icons.Rounded.Add, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(14.dp))
                                    Text("新建", color = colors.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                    }
                    if (addingGroup) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            KinoTextField(
                                value = newGroupName,
                                onValueChange = { newGroupName = it },
                                placeholder = "输入新目录名称",
                                modifier = Modifier.weight(1f),
                            )
                            Surface(
                                onClick = {
                                    val trimmed = newGroupName.trim()
                                    if (trimmed.isNotEmpty()) {
                                        onAddPlaylistGroup(trimmed)
                                        selectedGroup = trimmed
                                        newGroupName = ""
                                        addingGroup = false
                                        showFolderPicker = false
                                    }
                                },
                                shape = CircleShape,
                                color = colors.primary,
                            ) {
                                Text(
                                    text = "确认",
                                    color = colors.onPrimary,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                )
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(visible = showAdvanced) {
                KinoCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp),
                    contentPadding = PaddingValues(12.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (hasAnyHlsSelected || visibleVideos.any { it.kind == MediaKind.HLS }) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .toggleable(
                                        value = keepRawTs,
                                        role = Role.Switch,
                                        onValueChange = { keepRawTs = it },
                                    ),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "保留原始分片流 (TS/HLS)",
                                        color = colors.textPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    Text(
                                        text = "不封装 MP4，直接合并输出 .ts 文件",
                                        color = colors.textMuted,
                                        fontSize = 11.sp,
                                    )
                                }
                                KinoSwitch(
                                    checked = keepRawTs,
                                    onCheckedChange = {},
                                    interactive = false,
                                )
                            }
                        }

                        HorizontalDivider(thickness = 0.6.dp, color = colors.borderHairline)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Surface(
                                onClick = { onStartMseRecord(title.trim(), selectedGroup, true) },
                                shape = RoundedCornerShape(10.dp),
                                color = colors.mediaAccentSoft,
                                modifier = Modifier.weight(1f),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                ) {
                                    Icon(Icons.Rounded.Bolt, contentDescription = null, tint = colors.mediaAccent, modifier = Modifier.size(15.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "MSE 极速缓存",
                                        color = colors.mediaAccent,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                    )
                                }
                            }
                            Surface(
                                onClick = { onStartMseRecord(title.trim(), selectedGroup, false) },
                                shape = RoundedCornerShape(10.dp),
                                color = colors.surfaceSubtle,
                                border = BorderStroke(0.8.dp, colors.borderHairline),
                                modifier = Modifier.weight(1f),
                            ) {
                                Box(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "MSE 1x 边播边存",
                                        color = colors.textPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(visible = showRemoteQuickSetup) {
                KinoCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp),
                    contentPadding = PaddingValues(12.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            RemoteDownloaderType.entries.forEach { t ->
                                val sel = quickRemoteType == t
                                Surface(
                                    onClick = { quickRemoteType = t },
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (sel) colors.primarySoft else colors.surfaceSubtle,
                                    border = BorderStroke(1.dp, if (sel) colors.primary else colors.borderHairline),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Box(
                                        modifier = Modifier.padding(vertical = 8.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = t.label,
                                            color = if (sel) colors.primaryDeep else colors.textPrimary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                }
                            }
                        }
                        KinoTextField(
                            value = quickRemoteUrl,
                            onValueChange = { quickRemoteUrl = it },
                            placeholder = if (quickRemoteType == RemoteDownloaderType.STREAMDOCK) {
                                "http://192.168.1.10:8080"
                            } else {
                                "http://192.168.1.10:17800"
                            },
                        )
                        KinoTextField(
                            value = quickRemoteSecret,
                            onValueChange = { quickRemoteSecret = it },
                            placeholder = if (quickRemoteType == RemoteDownloaderType.STREAMDOCK) {
                                "访问密码 (DS_SECRET)"
                            } else {
                                "API Token"
                            },
                        )
                        KinoPrimaryPillButton(
                            text = "保存并发送 (${totalSelectedCount}项) 到 ${quickRemoteType.shortLabel}",
                            enabled = quickRemoteUrl.trim().startsWith("http") && !remotePushBusy && totalSelectedCount > 0,
                            onClick = {
                                val cfg = RemoteDownloaderConfig(
                                    type = quickRemoteType,
                                    serverUrl = quickRemoteUrl.trim(),
                                    secret = quickRemoteSecret.trim(),
                                )
                                showRemoteQuickSetup = false
                                onSendBatchToRemote(chosenVideos, chosenSubtitles, title.trim(), cfg)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            }

            // Compact Metadata & Options Strip (Filename · Folder · Advanced)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = if (compact) 8.dp else 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    onClick = {
                        editingTitle = !editingTitle
                        if (editingTitle) {
                            showFolderPicker = false
                            showAdvanced = false
                            showRemoteQuickSetup = false
                        }
                    },
                    shape = RoundedCornerShape(10.dp),
                    color = if (editingTitle) colors.primarySoft else colors.surfaceSubtle,
                    border = BorderStroke(
                        width = 0.8.dp,
                        color = if (editingTitle) colors.primary else colors.borderHairline,
                    ),
                    modifier = Modifier.weight(1f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = title.ifBlank { "网页视频" },
                            color = colors.textPrimary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = "编辑文件名",
                            tint = colors.textMuted,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                }

                Surface(
                    onClick = {
                        showFolderPicker = !showFolderPicker
                        if (showFolderPicker) {
                            editingTitle = false
                            showAdvanced = false
                            showRemoteQuickSetup = false
                        }
                    },
                    shape = RoundedCornerShape(10.dp),
                    color = if (showFolderPicker) colors.primarySoft else colors.surfaceSubtle,
                    border = BorderStroke(
                        width = 0.8.dp,
                        color = if (showFolderPicker) colors.primary else colors.borderHairline,
                    ),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Folder,
                            contentDescription = null,
                            tint = if (showFolderPicker) colors.primary else colors.textSecondary,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = selectedGroup.take(6),
                            color = if (showFolderPicker) colors.primaryDeep else colors.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }

                Surface(
                    onClick = {
                        showAdvanced = !showAdvanced
                        if (showAdvanced) {
                            editingTitle = false
                            showFolderPicker = false
                            showRemoteQuickSetup = false
                        }
                    },
                    shape = RoundedCornerShape(10.dp),
                    color = if (showAdvanced || keepRawTs) colors.primarySoft else colors.surfaceSubtle,
                    border = BorderStroke(
                        width = 0.8.dp,
                        color = if (showAdvanced || keepRawTs) colors.primary else colors.borderHairline,
                    ),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = "高级选项",
                            tint = if (showAdvanced || keepRawTs) colors.primary else colors.textSecondary,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = "高级",
                            color = if (showAdvanced || keepRawTs) colors.primaryDeep else colors.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }

            // Dual Primary Action CTAs (Thumb-Zone Sticky Buttons)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Primary Filled CTA: Local Download (or MSE fast cache if only MSE selected)
                val primaryLabel = when {
                    totalSelectedCount == 0 -> "请选择资源"
                    isOnlyMseSelected -> "MSE 极速缓存"
                    else -> "本地下载 (${totalSelectedCount}项)"
                }
                Surface(
                    onClick = {
                        if (totalSelectedCount == 0) return@Surface
                        if (isOnlyMseSelected) {
                            onStartMseRecord(title.trim(), selectedGroup, true)
                        } else {
                            onStartBatchDownload(
                                chosenVideos,
                                chosenSubtitles,
                                title.trim(),
                                selectedGroup,
                                keepRawTs && hasAnyHlsSelected,
                            )
                        }
                    },
                    enabled = totalSelectedCount > 0,
                    shape = CircleShape,
                    color = if (totalSelectedCount > 0) colors.primary else colors.surfaceTrack,
                    shadowElevation = if (totalSelectedCount > 0) 4.dp else 0.dp,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = if (isOnlyMseSelected) Icons.Rounded.Bolt else Icons.Rounded.Download,
                            contentDescription = null,
                            tint = if (totalSelectedCount > 0) colors.onPrimary else colors.textMuted,
                            modifier = Modifier.size(17.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = primaryLabel,
                            color = if (totalSelectedCount > 0) colors.onPrimary else colors.textMuted,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                // Secondary Outlined CTA: Push to Remote Downloader (StreamDock / FluxDown)
                val remoteEnabled = totalSelectedCount > 0 && !remotePushBusy && !isOnlyMseSelected
                val remoteLabel = when {
                    remotePushBusy -> "发送中…"
                    remoteConfig.isConfigured -> "发到 ${remoteConfig.type.shortLabel}"
                    else -> "远程下载"
                }
                Surface(
                    onClick = {
                        if (!remoteEnabled) return@Surface
                        if (remoteConfig.isConfigured) {
                            onSendBatchToRemote(chosenVideos, chosenSubtitles, title.trim(), null)
                        } else {
                            showRemoteQuickSetup = !showRemoteQuickSetup
                            if (showRemoteQuickSetup) {
                                editingTitle = false
                                showFolderPicker = false
                                showAdvanced = false
                            }
                        }
                    },
                    enabled = remoteEnabled,
                    shape = CircleShape,
                    color = colors.surfaceCard,
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (remoteEnabled) colors.borderHairline else colors.borderHairline.copy(alpha = 0.5f),
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CloudUpload,
                            contentDescription = null,
                            tint = if (remoteEnabled) colors.primary else colors.textMuted,
                            modifier = Modifier.size(17.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = remoteLabel,
                            color = if (remoteEnabled) colors.textPrimary else colors.textMuted,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }

    if (immersiveFullscreen) {
        val cinemaColors = remember(colors.primary) { darkKinoColors(colors.primary) }
        var entered by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { entered = true }
        BackHandler(onBack = onDismiss)
        CompositionLocalProvider(LocalKinoColors provides cinemaColors) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(30f),
            ) {
                val wide = maxWidth > maxHeight
                AnimatedVisibility(
                    visible = entered,
                    enter = fadeIn(tween(160)),
                    exit = fadeOut(tween(140)),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0x52000000))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = onDismiss,
                            ),
                    )
                }
                if (wide) {
                    val drawerW = (maxWidth * 0.50f)
                        .coerceIn(340.dp, 460.dp)
                        .coerceAtMost((maxWidth - 24.dp).coerceAtLeast(280.dp))
                    AnimatedVisibility(
                        visible = entered,
                        modifier = Modifier.align(Alignment.CenterEnd),
                        enter = slideInHorizontally(tween(220)) { it } + fadeIn(tween(160)),
                        exit = slideOutHorizontally(tween(180)) { it } + fadeOut(tween(120)),
                    ) {
                        Surface(
                            modifier = Modifier
                                .fillMaxHeight()
                                .width(drawerW),
                            color = Color(0xF011141C),
                            shape = RoundedCornerShape(topStart = 22.dp, bottomStart = 22.dp),
                            border = BorderStroke(1.dp, KinoCinemaColors.HudBorder),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .displayCutoutPadding()
                                    .navigationBarsPadding()
                                    .imePadding()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                            ) {
                                sheetBody(true, onDismiss)
                            }
                        }
                    }
                } else {
                    AnimatedVisibility(
                        visible = entered,
                        modifier = Modifier.align(Alignment.BottomCenter),
                        enter = slideInVertically(tween(220)) { it } + fadeIn(tween(160)),
                        exit = slideOutVertically(tween(180)) { it } + fadeOut(tween(120)),
                    ) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = maxHeight * 0.74f),
                            color = Color(0xF411141C),
                            shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
                            border = BorderStroke(1.dp, KinoCinemaColors.HudBorder),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .navigationBarsPadding()
                                    .imePadding()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.CenterHorizontally)
                                        .padding(bottom = 10.dp)
                                        .size(width = 36.dp, height = 4.dp)
                                        .clip(CircleShape)
                                        .background(Color(0x3DFFFFFF)),
                                )
                                sheetBody(false, onDismiss)
                            }
                        }
                    }
                }
            }
        }
    } else {
        KinoModalBottomSheet(
            onDismiss = onDismiss,
            title = null,
        ) { hide ->
            sheetBody(false, hide)
        }
    }
}

@Composable
private fun SectionHeaderRow(
    title: String,
    actionLabel: String,
    onActionClick: () -> Unit,
) {
    val colors = KinoTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            color = colors.textSecondary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = actionLabel,
            color = colors.primaryDeep,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onActionClick)
                .padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VideoResourceRowCard(
    media: DetectedMedia,
    variants: List<QualityOption>,
    activeQuality: QualityOption,
    checked: Boolean,
    isRecommended: Boolean,
    isSuspectedAd: Boolean,
    isCurrentPlaying: Boolean = false,
    probing: Boolean,
    onToggleCheck: () -> Unit,
    onSelectQuality: (QualityOption) -> Unit,
    onPreview: () -> Unit,
    onCopyUrl: () -> Unit,
) {
    val colors = KinoTheme.colors
    val isMse = media.url.startsWith("mse-record://")
    val kindTag = when {
        isMse -> "MSE"
        media.kind == MediaKind.HLS -> "HLS"
        media.kind == MediaKind.DASH -> "DASH"
        media.kind == MediaKind.MP4 -> "MP4"
        media.kind == MediaKind.WEBM -> "WEBM"
        else -> "流"
    }
    val kindBg = when (kindTag) {
        "HLS", "MSE" -> colors.mediaAccentSoft
        "DASH" -> colors.primarySoft
        else -> colors.surfaceTrack
    }
    val kindFg = when (kindTag) {
        "HLS", "MSE" -> colors.mediaAccent
        "DASH" -> colors.primaryDeep
        else -> colors.textSecondary
    }

    val width = if (activeQuality.width > 0) activeQuality.width else media.videoWidth
    val height = if (activeQuality.height > 0) activeQuality.height else media.videoHeight
    val resTag = formatResolutionTag(width, height)
    val segCount = if (activeQuality.segmentCount > 0) activeQuality.segmentCount else media.segmentCount
    val exactSize = if (media.sizeBytes > 0L) media.sizeBytes else activeQuality.estimatedBytes

    // Accurate format-aware telemetry: HLS shows segment count + duration; MP4/WEBM shows exact size
    val telemetryLine = buildList {
        if (resTag.isNotEmpty()) add(resTag)
        if (media.isLive) {
            add("直播")
        } else if (media.durationSec > 1.0) {
            add(formatDurationSec(media.durationSec))
        }
        when {
            isMse -> add("加密明文缓存")
            media.kind == MediaKind.HLS -> {
                if (segCount > 0) add("$segCount 分片")
                else if (activeQuality.estimatedBytes > 0L) add("~${formatSizeBytes(activeQuality.estimatedBytes)}")
            }
            media.kind == MediaKind.MP4 || media.kind == MediaKind.WEBM -> {
                if (exactSize > 0L) add(formatSizeBytes(exactSize))
            }
            else -> {
                if (exactSize > 0L) add("~${formatSizeBytes(exactSize)}")
            }
        }
        if (isEmpty()) {
            add(if (probing) "探测参数中…" else "网页视频流")
        }
    }.joinToString(" · ")

    val sourceSubLine = remember(media.url, activeQuality.url, width, height) {
        val target = activeQuality.url.ifBlank { media.url }
        buildList {
            if (width > 0 && height > 0) add("${width}×${height}")
            if (isMse) {
                add("本地 MSE 解密通道")
            } else if (MediaSniffRules.isLoopbackOrLocalProxyUrl(target)) {
                add("本机内存清单 (仅限本地下载)")
            } else {
                val parsed = runCatching { Uri.parse(target) }.getOrNull()
                val fileName = parsed?.lastPathSegment?.takeIf { it.isNotBlank() }?.take(28)
                val host = parsed?.host?.removePrefix("www.")?.takeIf { it.isNotBlank() }
                if (!fileName.isNullOrBlank()) add(fileName)
                if (!host.isNullOrBlank()) add(host)
            }
        }.joinToString(" · ").ifBlank { media.url.take(40) }
    }

    val shape = RoundedCornerShape(16.dp)
    Surface(
        shape = shape,
        color = colors.surfaceCard,
        border = BorderStroke(
            width = if (checked) 1.5.dp else 0.8.dp,
            color = if (checked) colors.primary.copy(alpha = 0.65f) else colors.borderHairline,
        ),
        shadowElevation = 0.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // Left: Dedicated circular multi-select checkbox hit target
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .toggleable(
                        value = checked,
                        role = Role.Checkbox,
                        onValueChange = { onToggleCheck() },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(if (checked) colors.primary else Color.Transparent)
                        .border(
                            width = 1.5.dp,
                            color = if (checked) colors.primary else colors.borderHairline,
                            shape = CircleShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (checked) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }

            // Center: Format + Telemetry + Status Pills + Source Line + Optional Quality Chips
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(kindBg)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = kindTag,
                            color = kindFg,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                    Text(
                        text = telemetryLine,
                        color = colors.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                    )
                    if (isCurrentPlaying) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(colors.primarySoft)
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = "当前播放",
                                color = colors.primaryDeep,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    if (isRecommended) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(colors.shieldSoft)
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = "推荐正片",
                                color = colors.shield,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    } else if (isSuspectedAd) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(colors.surfaceTrack)
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = "疑似广告",
                                color = colors.textMuted,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                    if (media.isEncrypted) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(colors.surfaceTrack)
                                .padding(horizontal = 5.dp, vertical = 1.5.dp),
                        ) {
                            Text(
                                text = "AES",
                                color = colors.textSecondary,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                    }
                }

                Text(
                    text = sourceSubLine,
                    color = colors.textMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                // Inline quality chips ONLY when multiple variants exist
                if (variants.size > 1) {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(top = 2.dp),
                    ) {
                        items(variants, key = { it.id }) { q ->
                            val qSelected = q.id == activeQuality.id
                            val qLabel = q.label.ifBlank { formatResolutionTag(q.width, q.height).ifBlank { "原画" } }
                            Surface(
                                onClick = { onSelectQuality(q) },
                                shape = CircleShape,
                                color = if (qSelected) colors.primary else colors.surfaceSubtle,
                            ) {
                                Text(
                                    text = qLabel,
                                    color = if (qSelected) Color.White else colors.textSecondary,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (qSelected) FontWeight.SemiBold else FontWeight.Medium,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                }
            }

            // Right: Compact quick-preview & copy link actions
            if (!isMse) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (!isCurrentPlaying) {
                        KinoIconButton(
                            icon = Icons.Rounded.PlayArrow,
                            contentDescription = "快速预览",
                            onClick = onPreview,
                            tint = colors.textPrimary,
                            containerColor = colors.surfaceSubtle,
                            visualSize = 32.dp,
                            iconSize = 16.dp,
                        )
                    }
                    KinoIconButton(
                        icon = Icons.Rounded.ContentCopy,
                        contentDescription = "复制链接",
                        onClick = onCopyUrl,
                        tint = colors.textMuted,
                        visualSize = 32.dp,
                        iconSize = 15.dp,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SubtitleResourceRowCard(
    subtitle: SubtitleOption,
    checked: Boolean,
    onToggleCheck: () -> Unit,
    onCopyUrl: () -> Unit,
) {
    val colors = KinoTheme.colors
    val extTag = remember(subtitle.url) {
        when {
            subtitle.url.contains(".srt", ignoreCase = true) -> "SRT"
            subtitle.url.contains(".ass", ignoreCase = true) -> "ASS"
            subtitle.url.contains(".ssa", ignoreCase = true) -> "SSA"
            else -> "VTT"
        }
    }
    val fileName = remember(subtitle.url) {
        runCatching {
            val seg = Uri.parse(subtitle.url).lastPathSegment.orEmpty()
            Uri.decode(seg)
        }.getOrDefault("").ifBlank { subtitle.url.takeLast(32) }
    }
    val displayTitle = remember(subtitle.label, subtitle.lang, fileName) {
        val lbl = subtitle.label.trim()
        val lang = subtitle.lang.trim()
        when {
            lbl.isNotBlank() && lang.isNotBlank() && !lbl.contains(lang, ignoreCase = true) -> "$lbl ($lang)"
            lbl.isNotBlank() -> lbl
            lang.isNotBlank() -> lang
            else -> fileName
        }
    }

    val shape = RoundedCornerShape(16.dp)
    Surface(
        shape = shape,
        color = colors.surfaceCard,
        border = BorderStroke(
            width = if (checked) 1.5.dp else 1.dp,
            color = if (checked) colors.primary.copy(alpha = 0.65f) else colors.borderHairline,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, end = 12.dp, top = 11.dp, bottom = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .toggleable(
                        value = checked,
                        role = Role.Checkbox,
                        onValueChange = { onToggleCheck() },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(if (checked) colors.primary else Color.Transparent)
                        .border(
                            width = 1.5.dp,
                            color = if (checked) colors.primary else colors.borderHairline,
                            shape = CircleShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (checked) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(colors.primarySoft)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = extTag,
                            color = colors.primaryDeep,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                    Text(
                        text = displayTitle,
                        color = colors.textPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (subtitle.sizeBytes > 0L) {
                        Text(
                            text = formatSizeBytes(subtitle.sizeBytes),
                            color = colors.textSecondary,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                    if (subtitle.isDefault) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(colors.surfaceTrack)
                                .padding(horizontal = 6.dp, vertical = 1.5.dp),
                        ) {
                            Text(
                                text = "默认",
                                color = colors.textSecondary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
                Text(
                    text = fileName,
                    color = colors.textMuted,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            KinoIconButton(
                icon = Icons.Rounded.ContentCopy,
                contentDescription = "复制字幕链接",
                onClick = onCopyUrl,
                tint = colors.textMuted,
                visualSize = 32.dp,
                iconSize = 15.dp,
            )
        }
    }
}

@Composable
private fun ProbeRefreshButton(
    probing: Boolean,
    onClick: () -> Unit,
) {
    val colors = KinoTheme.colors
    val angle = if (probing) {
        val transition = rememberInfiniteTransition(label = "probe_spin")
        val anim by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart),
            label = "probe_angle",
        )
        anim
    } else {
        0f
    }
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(enabled = !probing, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(colors.surfaceSubtle),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Refresh,
                contentDescription = "重新探测",
                tint = if (probing) colors.primary else colors.textSecondary,
                modifier = Modifier
                    .size(18.dp)
                    .graphicsLayer { rotationZ = angle },
            )
        }
    }
}

private fun isSuspectedAdSource(src: DetectedMedia): Boolean {
    val lower = src.url.lowercase()
    if (lower.contains("apd-vlive") ||
        lower.contains("v.gdt.qq.com") ||
        lower.contains("advideo") ||
        lower.contains("preroll") ||
        lower.contains("/advert") ||
        lower.contains("commercial")
    ) {
        return true
    }
    return src.kind != MediaKind.HLS && src.durationSec in 1.0..75.0
}

private fun pickPreferredSubtitle(subtitles: List<SubtitleOption>): SubtitleOption? =
    CinemaPlayerController.pickPreferredSubtitle(subtitles)

private fun formatResolutionTag(width: Int, height: Int): String = when {
    height >= 2160 || width >= 3840 -> "4K"
    height >= 1440 || width >= 2560 -> "2K"
    height >= 1080 || width >= 1920 -> "1080P"
    height >= 720 || width >= 1280 -> "720P"
    height >= 480 -> "480P"
    height > 0 -> "${height}P"
    else -> ""
}

private fun formatDurationSec(sec: Double): String {
    val total = sec.toLong().coerceAtLeast(0L)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%02d:%02d", m, s)
}

private fun formatSizeBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}
