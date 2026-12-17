package com.zweb.browser.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zweb.browser.browser.AdBlockFilter
import com.zweb.browser.model.JsDialogKind
import com.zweb.browser.model.WebPageError
import com.zweb.browser.ui.components.KinoBadgePill
import com.zweb.browser.ui.components.KinoCard
import com.zweb.browser.ui.components.KinoDivider
import com.zweb.browser.ui.components.KinoIcons
import com.zweb.browser.ui.components.KinoModalBottomSheet
import com.zweb.browser.ui.components.KinoPrimaryPillButton
import com.zweb.browser.ui.components.KinoSecondaryPillButton
import com.zweb.browser.ui.components.KinoSettingRow
import com.zweb.browser.ui.theme.KinoTheme
import java.util.Locale

@Composable
fun WebPageDialogsCoordinator(viewModel: BrowserViewModel) {
    val context = LocalContext.current
    val colors = KinoTheme.colors

    val contextTarget by viewModel.contextMenuTarget.collectAsState()
    val downloadPrompt by viewModel.genericDownloadPrompt.collectAsState()
    val schemePrompt by viewModel.externalSchemePrompt.collectAsState()
    val authPrompt by viewModel.httpAuthPrompt.collectAsState()
    val permPrompt by viewModel.webPermissionPrompt.collectAsState()
    val jsDialogPrompt by viewModel.jsDialogPrompt.collectAsState()
    val siteInfoOpen by viewModel.siteInfoOpen.collectAsState()

    contextTarget?.let { target ->
        val title = when {
            !target.linkUrl.isNullOrBlank() && !target.imageUrl.isNullOrBlank() -> "图片链接操作"
            !target.imageUrl.isNullOrBlank() -> "图片操作"
            else -> "链接操作"
        }
        val subtitle = target.linkUrl ?: target.imageUrl.orEmpty()
        KinoModalBottomSheet(
            onDismiss = { viewModel.dismissContextMenu() },
            title = title,
            subtitle = subtitle.take(120),
        ) { hide ->
            KinoCard(modifier = Modifier.fillMaxWidth()) {
                var addedRow = false
                target.linkUrl?.let { link ->
                    KinoSettingRow(
                        title = "在新标签页打开",
                        icon = KinoIcons.Plus,
                        iconTint = colors.primary,
                        iconBg = colors.primarySoft,
                        showChevron = true,
                        onClick = {
                            hide()
                            viewModel.openUrlInNewTab(link, isIncognito = false)
                        },
                    )
                    KinoDivider()
                    KinoSettingRow(
                        title = "在无痕标签页打开",
                        icon = KinoIcons.Incognito,
                        iconTint = colors.mediaAccent,
                        iconBg = colors.mediaAccentSoft,
                        showChevron = true,
                        onClick = {
                            hide()
                            viewModel.openUrlInNewTab(link, isIncognito = true)
                        },
                    )
                    KinoDivider()
                    KinoSettingRow(
                        title = "复制链接",
                        icon = Icons.Rounded.ContentCopy,
                        iconTint = colors.textPrimary,
                        iconBg = colors.surfaceTrack,
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("url", link))
                            Toast.makeText(context, "已复制链接", Toast.LENGTH_SHORT).show()
                            hide()
                        },
                    )
                    KinoDivider()
                    KinoSettingRow(
                        title = "分享链接",
                        icon = Icons.Rounded.Share,
                        iconTint = colors.textPrimary,
                        iconBg = colors.surfaceTrack,
                        onClick = {
                            hide()
                            val share = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, link)
                            }
                            context.startActivity(Intent.createChooser(share, "分享链接"))
                        },
                    )
                    addedRow = true
                }
                target.imageUrl?.let { img ->
                    if (addedRow) KinoDivider()
                    KinoSettingRow(
                        title = "保存图片到相册",
                        icon = Icons.Rounded.FileDownload,
                        iconTint = colors.shield,
                        iconBg = colors.shieldSoft,
                        onClick = {
                            hide()
                            viewModel.saveImageFromContextMenu(img)
                        },
                    )
                    if (img.startsWith("http", ignoreCase = true)) {
                        KinoDivider()
                        KinoSettingRow(
                            title = "在新标签页查看图片",
                            icon = Icons.Rounded.Image,
                            iconTint = colors.textPrimary,
                            iconBg = colors.surfaceTrack,
                            showChevron = true,
                            onClick = {
                                hide()
                                viewModel.openUrlInNewTab(img, isIncognito = false)
                            },
                        )
                    }
                }
            }
        }
    }

    downloadPrompt?.let { prompt ->
        val sizeStr = if (prompt.contentLength > 0L) {
            val mb = prompt.contentLength / (1024.0 * 1024.0)
            if (mb >= 1.0) String.format(Locale.US, "%.1f MB", mb)
            else "${(prompt.contentLength / 1024L).coerceAtLeast(1L)} KB"
        } else {
            "未知大小"
        }
        AlertDialog(
            onDismissRequest = { viewModel.dismissGenericDownload() },
            containerColor = colors.surfaceCard,
            title = {
                Text(
                    text = if (prompt.isApk) "安装包安全确认" else "下载文件",
                    color = if (prompt.isApk) colors.error else colors.textPrimary,
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = prompt.suggestedFileName,
                        color = colors.textPrimary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "大小：$sizeStr · 来源：${AdBlockFilter.extractHost(prompt.url).ifBlank { prompt.url }}",
                        color = colors.textMuted,
                        fontSize = 12.sp,
                    )
                    if (prompt.isApk) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = colors.errorSoft,
                        ) {
                            Text(
                                text = "这是 Android 安装包 (.apk)，仅在确认来源可靠后再下载安装。",
                                color = colors.error,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(10.dp),
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.confirmGenericDownload() }) {
                    Text(
                        text = if (prompt.isApk) "确认下载 APK" else "开始下载",
                        color = if (prompt.isApk) colors.error else colors.primaryDeep,
                        fontWeight = FontWeight.Bold,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissGenericDownload() }) {
                    Text("取消", color = colors.textSecondary)
                }
            },
        )
    }

    schemePrompt?.let { prompt ->
        val label = when (prompt.scheme) {
            "tel" -> "拨打电话"
            "mailto" -> "发送邮件"
            "sms", "smsto" -> "发送短信"
            "geo" -> "打开地图应用"
            else -> "打开外部应用 (${prompt.scheme})"
        }
        AlertDialog(
            onDismissRequest = { viewModel.dismissExternalSchemePrompt() },
            containerColor = colors.surfaceCard,
            title = { Text(label, color = colors.textPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = "网页请求调用系统应用处理：\n${prompt.url}",
                    color = colors.textSecondary,
                    fontSize = 13.sp,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.dismissExternalSchemePrompt()
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(prompt.url)))
                        }.onFailure {
                            Toast.makeText(context, "未找到可处理的应用", Toast.LENGTH_SHORT).show()
                        }
                    },
                ) {
                    Text("允许打开", color = colors.primaryDeep, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissExternalSchemePrompt() }) {
                    Text("取消", color = colors.textSecondary)
                }
            },
        )
    }

    authPrompt?.let { prompt ->
        var username by remember(prompt) { mutableStateOf("") }
        var password by remember(prompt) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { viewModel.respondHttpAuth(false, "", "") },
            containerColor = colors.surfaceCard,
            title = { Text("需要身份验证", color = colors.textPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = buildString {
                            append(prompt.host)
                            if (prompt.realm.isNotBlank()) append(" · ${prompt.realm}")
                        },
                        color = colors.textMuted,
                        fontSize = 12.sp,
                    )
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text("用户名") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("密码") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.respondHttpAuth(true, username, password) }) {
                    Text("登录", color = colors.primaryDeep, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.respondHttpAuth(false, "", "") }) {
                    Text("取消", color = colors.textSecondary)
                }
            },
        )
    }

    permPrompt?.let { prompt ->
        val kindText = if (prompt.isGeolocation) {
            "位置信息"
        } else {
            val parts = mutableListOf<String>()
            if (prompt.resources.any { it.contains("VIDEO", ignoreCase = true) }) parts.add("摄像头")
            if (prompt.resources.any { it.contains("AUDIO", ignoreCase = true) }) parts.add("麦克风")
            parts.joinToString(" 与 ").ifBlank { "设备权限" }
        }
        AlertDialog(
            onDismissRequest = { viewModel.respondWebPermission(false) },
            containerColor = colors.surfaceCard,
            title = { Text("网站权限请求", color = colors.textPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = "${prompt.origin} 请求访问您的 $kindText，是否允许本次访问？",
                    color = colors.textSecondary,
                    fontSize = 13.sp,
                )
            },
            confirmButton = {
                TextButton(onClick = { viewModel.respondWebPermission(true) }) {
                    Text("允许", color = colors.primaryDeep, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.respondWebPermission(false) }) {
                    Text("拒绝", color = colors.textSecondary)
                }
            },
        )
    }

    jsDialogPrompt?.let { prompt ->
        var inputValue by remember(prompt) { mutableStateOf(prompt.defaultValue) }
        var suppressFuture by remember(prompt) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { viewModel.respondJsDialog(false, null, suppressFuture) },
            containerColor = colors.surfaceCard,
            title = {
                Text(
                    text = "${prompt.host.ifBlank { "网页" }} 显示",
                    color = colors.textPrimary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (prompt.message.isNotBlank()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 220.dp)
                                .verticalScroll(rememberScrollState()),
                        ) {
                            Text(
                                text = prompt.message,
                                color = colors.textSecondary,
                                fontSize = 13.5.sp,
                                lineHeight = 19.sp,
                            )
                        }
                    }
                    if (prompt.kind == JsDialogKind.PROMPT) {
                        OutlinedTextField(
                            value = inputValue,
                            onValueChange = { inputValue = it },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (prompt.showSuppressOption) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { suppressFuture = !suppressFuture }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = suppressFuture,
                                onCheckedChange = { suppressFuture = it },
                            )
                            Text(
                                text = "禁止此页面继续弹窗",
                                color = colors.textSecondary,
                                fontSize = 12.5.sp,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.respondJsDialog(
                            confirm = true,
                            promptValue = if (prompt.kind == JsDialogKind.PROMPT) inputValue else null,
                            suppressFuture = suppressFuture,
                        )
                    },
                ) {
                    Text("确定", color = colors.primaryDeep, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = if (prompt.kind != JsDialogKind.ALERT) {
                {
                    TextButton(
                        onClick = {
                            viewModel.respondJsDialog(
                                confirm = false,
                                promptValue = null,
                                suppressFuture = suppressFuture,
                            )
                        },
                    ) {
                        Text("取消", color = colors.textSecondary)
                    }
                }
            } else null,
        )
    }

    if (siteInfoOpen) {
        val tabs by viewModel.tabs.collectAsState()
        val activeIdx by viewModel.activeTabIndex.collectAsState()
        val privacy by viewModel.privacyConfig.collectAsState()
        val activeTab = tabs.getOrElse(activeIdx) { tabs.first() }
        val url = activeTab.url
        val host = AdBlockFilter.extractHost(url)
        val isHttps = url.startsWith("https://", ignoreCase = true)
        val isSiteShieldActive = host.isNotBlank() && !AdBlockFilter.isHostInExemptList(host, privacy.exemptHosts)

        KinoModalBottomSheet(
            onDismiss = { viewModel.closeSiteInfo() },
            title = host.ifBlank { "当前页面信息" },
            subtitle = url,
        ) { hide ->
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                KinoCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (isHttps) colors.shieldSoft else colors.warningSoft),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (isHttps) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                                contentDescription = null,
                                tint = if (isHttps) colors.shield else colors.warning,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isHttps) "HTTPS 加密连接" else "非加密 HTTP 连接",
                                color = colors.textPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = if (isHttps) {
                                    "数据传输已加密（已禁止 HTTPS 混合加载 HTTP 资源）"
                                } else {
                                    "明文传输，请勿在此页输入密码或支付信息"
                                },
                                color = colors.textMuted,
                                fontSize = 12.sp,
                                maxLines = 2,
                            )
                        }
                    }
                    if (host.isNotBlank()) {
                        KinoDivider()
                        KinoSettingRow(
                            title = "本站点广告与隐私护盾",
                            subtitle = if (isSiteShieldActive) {
                                "已拦截本页 ${activeTab.pageBlockedAdsCount} 次广告与跟踪请求"
                            } else {
                                "当前站点已停用广告与指纹防护"
                            },
                            icon = KinoIcons.Shield,
                            iconTint = colors.shield,
                            iconBg = colors.shieldSoft,
                            checked = isSiteShieldActive,
                            onCheckedChange = { enabled -> viewModel.setSiteShieldEnabled(host, enabled) },
                        )
                        KinoDivider()
                        KinoSettingRow(
                            title = "清除本站点 Cookie 与缓存",
                            subtitle = "退出当前站点登录状态并重新加载",
                            icon = Icons.Rounded.DeleteOutline,
                            iconTint = colors.error,
                            iconBg = colors.errorSoft,
                            showChevron = true,
                            onClick = {
                                hide()
                                viewModel.clearCurrentSiteData()
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun UndoClosedTabBanner(
    viewModel: BrowserViewModel,
    modifier: Modifier = Modifier,
) {
    val colors = KinoTheme.colors
    val undo by viewModel.closedTabUndo.collectAsState()
    AnimatedVisibility(
        visible = undo != null,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier,
    ) {
        undo?.let { item ->
            Surface(
                shape = CircleShape,
                color = colors.surfaceCard,
                shadowElevation = 4.dp,
                border = BorderStroke(0.6.dp, colors.borderHairline),
            ) {
                Row(
                    modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "已关闭「${item.tab.title.take(14)}」",
                        color = colors.textPrimary,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    TextButton(
                        onClick = { viewModel.undoCloseTab() },
                        shape = CircleShape,
                    ) {
                        Text(
                            text = "撤销",
                            color = colors.primaryDeep,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun BrowserPageErrorOverlay(
    error: WebPageError,
    onRetry: () -> Unit,
    onGoHome: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = KinoTheme.colors
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        KinoCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(if (error.isSslError) colors.errorSoft else colors.surfaceTrack),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (error.isSslError) Icons.Rounded.WarningAmber else Icons.Rounded.CloudOff,
                        contentDescription = null,
                        tint = if (error.isSslError) colors.error else colors.textSecondary,
                        modifier = Modifier.size(30.dp),
                    )
                }
                Text(
                    text = if (error.isSslError) "连接不安全，已拦截访问" else "网页暂时无法打开",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = error.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                )
                KinoBadgePill(
                    text = AdBlockFilter.extractHost(error.url).ifBlank { error.url.take(40) },
                    containerColor = colors.surfaceSubtle,
                    contentColor = colors.textMuted,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    KinoSecondaryPillButton(
                        text = "回到首页",
                        onClick = onGoHome,
                        modifier = Modifier.weight(1f),
                    )
                    KinoPrimaryPillButton(
                        text = "重新加载",
                        onClick = onRetry,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}
