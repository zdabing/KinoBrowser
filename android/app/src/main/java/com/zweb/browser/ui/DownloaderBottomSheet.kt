package com.zweb.browser.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.zweb.browser.model.DetectedMedia
import com.zweb.browser.model.QualityOption
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.TabRowWithContour
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.extra.SuperBottomSheet
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.icons.useful.Edit
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import java.util.Locale

@Composable
fun DownloaderBottomSheet(
    show: MutableState<Boolean>,
    media: DetectedMedia,
    playlistGroups: List<String>,
    onDismiss: () -> Unit,
    onStartDownload: (QualityOption, String, String, Boolean) -> Unit,
) {
    val colorScheme = MiuixTheme.colorScheme
    var title by remember(media.id) { mutableStateOf(media.title) }
    var editingTitle by remember(media.id) { mutableStateOf(false) }
    val formatOptions = remember { listOf("MP4 封装", "原流 TS") }
    var formatIdx by remember(media.id) { mutableIntStateOf(0) }
    var selectedQuality by remember(media.id) {
        mutableStateOf(media.variants.firstOrNull() ?: QualityOption("default", "默认画质", media.url))
    }
    var selectedGroup by remember { mutableStateOf(playlistGroups.firstOrNull() ?: "稍后观看") }

    SuperBottomSheet(
        show = show,
        title = "视频下载",
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .overScrollVertical()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Thumbnail + duration + editable title
            Card(
                modifier = Modifier.fillMaxWidth(),
                insideMargin = PaddingValues(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 96.dp, height = 58.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(colorScheme.secondaryContainer),
                    ) {
                        if (media.posterUrl.isNotBlank()) {
                            AsyncImage(
                                model = media.posterUrl,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.matchParentSize(),
                            )
                        }
                        if (media.durationSec > 0) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(4.dp)
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(Color(0xC8000000))
                                    .padding(horizontal = 5.dp, vertical = 2.dp),
                            ) {
                                Text(
                                    text = formatDuration(media.durationSec.toLong()),
                                    color = Color.White,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }

                    if (editingTitle) {
                        TextField(
                            value = title,
                            onValueChange = { title = it },
                            label = "文件名",
                            useLabelAsPlaceholder = true,
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        Text(
                            text = title,
                            color = colorScheme.onSurface,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    IconButton(onClick = { editingTitle = !editingTitle }) {
                        Icon(
                            imageVector = MiuixIcons.Useful.Edit,
                            contentDescription = "编辑文件名",
                            tint = colorScheme.onSurfaceVariantActions,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }

            // Format TabRowWithContour
            TabRowWithContour(
                tabs = formatOptions,
                selectedTabIndex = formatIdx,
                onTabSelected = { formatIdx = it },
                modifier = Modifier.fillMaxWidth(),
            )

            // Quality list
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                media.variants.forEach { option ->
                    val isSelected = selectedQuality.id == option.id
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (isSelected) colorScheme.primaryContainer.copy(alpha = 0.14f) else colorScheme.surfaceContainer,
                        border = if (isSelected) BorderStroke(1.2.dp, colorScheme.primary) else null,
                        onClick = { selectedQuality = option },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = isSelected,
                                onCheckedChange = { selectedQuality = option },
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = option.label,
                                    color = colorScheme.onSurface,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = buildSpecLine(option),
                                    color = colorScheme.onSurfaceVariantSummary,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            // Playlist group selector
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Folder,
                        contentDescription = null,
                        tint = colorScheme.onSurfaceVariantActions,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("保存分组", color = colorScheme.onSurfaceSecondary, fontSize = 13.sp)
                }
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
                                .padding(horizontal = 11.dp, vertical = 6.dp),
                        )
                    }
                }
            }

            TextButton(
                text = "添加到下载队列",
                onClick = {
                    onStartDownload(
                        selectedQuality,
                        title,
                        selectedGroup,
                        formatIdx == 1,
                    )
                },
                colors = ButtonDefaults.textButtonColorsPrimary(),
                cornerRadius = 24.dp,
                minHeight = 48.dp,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}

private fun formatDuration(totalSec: Long): String {
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%02d:%02d", m, s)
}

private fun buildSpecLine(option: QualityOption): String {
    val parts = mutableListOf<String>()
    if (option.estimatedBytes > 0) {
        val mb = option.estimatedBytes / (1024.0 * 1024.0)
        parts.add(
            if (mb >= 1024) String.format(Locale.US, "%.2f GB", mb / 1024.0)
            else String.format(Locale.US, "%.1f MB", mb)
        )
    }
    if (option.width > 0 && option.height > 0) parts.add("${option.width}×${option.height}")
    if (option.bandwidthBps > 0) parts.add(String.format(Locale.US, "%.1f Mb/s", option.bandwidthBps / 1_000_000.0))
    if (option.codecs.isNotBlank()) parts.add(option.codecs)
    return if (parts.isEmpty()) "自适应流" else parts.joinToString(" · ")
}
