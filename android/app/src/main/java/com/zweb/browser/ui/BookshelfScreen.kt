package com.zweb.browser.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zweb.browser.browser.BookshelfHelper
import com.zweb.browser.model.BookSourceType
import com.zweb.browser.model.BookshelfItem
import com.zweb.browser.ui.components.KinoBadgePill
import com.zweb.browser.ui.components.KinoCard
import com.zweb.browser.ui.components.KinoEmptyStateCard
import com.zweb.browser.ui.components.KinoIconButton
import com.zweb.browser.ui.components.KinoIcons
import com.zweb.browser.ui.components.KinoLinearProgressBar
import com.zweb.browser.ui.components.KinoModalBottomSheet
import com.zweb.browser.ui.components.KinoPrimaryPillButton
import com.zweb.browser.ui.components.KinoTextField
import com.zweb.browser.ui.components.KinoTopBar
import com.zweb.browser.ui.components.KinoTopBarActionPill
import com.zweb.browser.ui.theme.KinoTheme

@Composable
fun BookshelfScreen(
    viewModel: BrowserViewModel,
    onBack: () -> Unit,
) {
    val colors = KinoTheme.colors
    val shelf by viewModel.bookshelf.collectAsState()

    var filterMode by remember { mutableIntStateOf(0) } // 0=全部 1=本地TXT 2=网页追更
    var searchQuery by remember { mutableStateOf("") }
    var actionTarget by remember { mutableStateOf<BookshelfItem?>(null) }
    var renaming by remember { mutableStateOf(false) }
    var renameDraft by remember { mutableStateOf("") }

    val txtPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.openLocalTxtUri(uri)
        }
    }

    val hasLocal = remember(shelf) { shelf.any { it.sourceType == BookSourceType.LOCAL_TXT } }
    val hasWeb = remember(shelf) { shelf.any { it.sourceType == BookSourceType.WEB_NOVEL } }

    val filteredShelf = remember(shelf, filterMode, searchQuery) {
        val byType = when (filterMode) {
            1 -> shelf.filter { it.sourceType == BookSourceType.LOCAL_TXT }
            2 -> shelf.filter { it.sourceType == BookSourceType.WEB_NOVEL }
            else -> shelf
        }
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) byType else byType.filter {
            it.title.lowercase().contains(q) ||
                it.currentChapterTitle.lowercase().contains(q) ||
                it.siteName.lowercase().contains(q)
        }
    }

    Scaffold(
        containerColor = colors.background,
        topBar = {
            KinoTopBar(
                title = "我的书架",
                onBack = onBack,
                actions = {
                    KinoTopBarActionPill(
                        text = "导入 TXT",
                        leadingIcon = KinoIcons.Plus,
                        containerColor = colors.primarySoft,
                        contentColor = colors.primaryDeep,
                        onClick = {
                            txtPickerLauncher.launch(arrayOf("text/plain", "text/*", "*/*"))
                        },
                    )
                },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (shelf.isEmpty()) {
                item {
                    KinoEmptyStateCard(
                        icon = KinoIcons.ReaderMode,
                        title = "书架空空如也",
                        description = "导入本地 TXT 会自动保存副本与阅读进度；网页小说在阅读模式右上角点击书架图标即可收藏追更",
                        actionLabel = "导入本地 TXT",
                        onAction = {
                            txtPickerLauncher.launch(arrayOf("text/plain", "text/*", "*/*"))
                        },
                    )
                }
            } else {
                if (shelf.size >= 5) {
                    item(key = "bookshelf_search") {
                        KinoTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = "搜索书名、章节或站点…",
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                if (hasLocal && hasWeb) {
                    item(key = "bookshelf_filters") {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            listOf(
                                0 to "全部 (${shelf.size})",
                                1 to "本地 TXT (${shelf.count { it.sourceType == BookSourceType.LOCAL_TXT }})",
                                2 to "网页追更 (${shelf.count { it.sourceType == BookSourceType.WEB_NOVEL }})",
                            ).forEach { (mode, label) ->
                                val selected = filterMode == mode
                                Surface(
                                    onClick = { filterMode = mode },
                                    shape = CircleShape,
                                    color = if (selected) colors.primarySoft else colors.surfaceSubtle,
                                    border = BorderStroke(
                                        0.8.dp,
                                        if (selected) colors.primary else colors.borderHairline,
                                    ),
                                ) {
                                    Text(
                                        text = label,
                                        color = if (selected) colors.primaryDeep else colors.textSecondary,
                                        fontSize = 12.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                if (filteredShelf.isEmpty()) {
                    item(key = "bookshelf_filtered_empty") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 36.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "未找到匹配的书籍",
                                color = colors.textMuted,
                                fontSize = 13.5.sp,
                            )
                        }
                    }
                } else {
                    items(filteredShelf, key = { it.id }) { item ->
                        BookshelfBookCard(
                            item = item,
                            onOpen = { viewModel.openBookshelfItem(item) },
                            onMore = {
                                actionTarget = item
                                renaming = false
                                renameDraft = item.title
                            },
                        )
                    }
                }
            }
        }
    }

    actionTarget?.let { target ->
        KinoModalBottomSheet(
            onDismiss = {
                actionTarget = null
                renaming = false
            },
            title = if (renaming) "重命名书籍" else target.title,
            subtitle = if (renaming) null else buildList {
                add(if (target.sourceType == BookSourceType.LOCAL_TXT) "本地 TXT" else "网页追更")
                if (target.siteName.isNotBlank()) add(target.siteName)
                if (target.fileSizeBytes > 0L) add(BookshelfHelper.formatFileSize(target.fileSizeBytes))
            }.joinToString(" · "),
        ) { hide ->
            if (renaming) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    KinoTextField(
                        value = renameDraft,
                        onValueChange = { renameDraft = it },
                        placeholder = "输入新书名",
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Surface(
                            onClick = { renaming = false },
                            shape = RoundedCornerShape(14.dp),
                            color = colors.surfaceSubtle,
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text("返回", color = colors.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                        KinoPrimaryPillButton(
                            text = "保存",
                            enabled = renameDraft.trim().isNotEmpty(),
                            onClick = {
                                viewModel.renameBookshelfItem(target.id, renameDraft)
                                hide()
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    BookshelfSheetActionRow(
                        icon = Icons.Rounded.PushPin,
                        label = if (target.pinned) "取消置顶" else "置顶书籍",
                        tint = colors.primary,
                        onClick = {
                            viewModel.toggleBookshelfPin(target.id)
                            hide()
                        },
                    )
                    BookshelfSheetActionRow(
                        icon = Icons.Rounded.DriveFileRenameOutline,
                        label = "重命名",
                        tint = colors.textPrimary,
                        onClick = {
                            renameDraft = target.title
                            renaming = true
                        },
                    )
                    BookshelfSheetActionRow(
                        icon = Icons.Rounded.DeleteOutline,
                        label = if (target.sourceType == BookSourceType.LOCAL_TXT) "移出书架并删除副本" else "从书架移除",
                        tint = colors.error,
                        onClick = {
                            viewModel.deleteBookshelfItem(target.id)
                            hide()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun BookshelfBookCard(
    item: BookshelfItem,
    onOpen: () -> Unit,
    onMore: () -> Unit,
) {
    val colors = KinoTheme.colors
    val isLocal = item.sourceType == BookSourceType.LOCAL_TXT
    val coverBrush = if (isLocal) {
        Brush.verticalGradient(listOf(colors.primary, colors.primaryDeep))
    } else {
        Brush.verticalGradient(listOf(colors.shield, colors.primaryDeep))
    }
    val coverGlyph = item.title.trim().firstOrNull()?.toString().orEmpty().ifBlank { if (isLocal) "书" else "网" }
    val progressFraction = if (item.totalChapters > 0) {
        ((item.currentChapterIndex + 1).toFloat() / item.totalChapters.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val metaLine = buildList {
        if (item.totalChapters > 1) {
            add("${item.currentChapterIndex + 1}/${item.totalChapters} 章")
        }
        if (isLocal) {
            if (item.fileSizeBytes > 0L) add(BookshelfHelper.formatFileSize(item.fileSizeBytes))
        } else {
            if (item.siteName.isNotBlank()) add(item.siteName)
        }
        add(BookshelfHelper.formatRelativeReadTime(item.lastReadAtMs))
    }.joinToString(" · ")

    KinoCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(12.dp),
        onClick = onOpen,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .width(44.dp)
                    .height(58.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(coverBrush),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = coverGlyph,
                    color = Color.White,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = item.title,
                        color = colors.textPrimary,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (item.pinned) {
                        KinoBadgePill(
                            text = "置顶",
                            containerColor = colors.warningSoft,
                            contentColor = colors.warning,
                        )
                    }
                    KinoBadgePill(
                        text = if (isLocal) "TXT" else "网文",
                        containerColor = if (isLocal) colors.primarySoft else colors.shieldSoft,
                        contentColor = if (isLocal) colors.primaryDeep else colors.shield,
                    )
                }
                Text(
                    text = item.currentChapterTitle.ifBlank {
                        if (item.totalChapters > 0) "第 ${item.currentChapterIndex + 1} 章" else "尚未开始阅读"
                    },
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.totalChapters > 1) {
                    KinoLinearProgressBar(
                        progress = progressFraction,
                        color = if (isLocal) colors.primary else colors.shield,
                        trackColor = colors.surfaceTrack,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(CircleShape),
                    )
                }
                Text(
                    text = metaLine,
                    color = colors.textMuted,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            KinoIconButton(
                icon = Icons.Rounded.MoreVert,
                contentDescription = "更多操作",
                tint = colors.textMuted,
                visualSize = 34.dp,
                iconSize = 19.dp,
                onClick = onMore,
            )
        }
    }
}

@Composable
private fun BookshelfSheetActionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit,
) {
    val colors = KinoTheme.colors
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = colors.surfaceSubtle,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(19.dp))
            Text(text = label, color = tint, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        }
    }
}
