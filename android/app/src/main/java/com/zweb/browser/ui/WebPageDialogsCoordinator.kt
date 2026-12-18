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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import com.zweb.browser.ui.components.KinoTextField
import com.zweb.browser.ui.components.KinoTopBarActionPill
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
    val pendingUserScript by viewModel.pendingUserScriptInstall.collectAsState()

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
                        iconTint = colors.primary,
                        iconBg = colors.primarySoft,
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
                        iconTint = colors.mediaAccent,
                        iconBg = colors.mediaAccentSoft,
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
                            iconTint = colors.warning,
                            iconBg = colors.warningSoft,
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
        val sourceHost = AdBlockFilter.extractHost(prompt.url).ifBlank { prompt.url }
        KinoModalBottomSheet(
            onDismiss = { viewModel.dismissGenericDownload() },
            title = if (prompt.isApk) "安装包安全确认" else "下载文件",
            subtitle = sourceHost,
        ) { _ ->
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                KinoCard(
                    modifier = Modifier.fillMaxWidth(),
                    containerColor = colors.surfaceSubtle,
                    contentPadding = PaddingValues(14.dp),
                ) {
                    Text(
                        text = prompt.suggestedFileName,
                        color = colors.textPrimary,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "文件大小：$sizeStr",
                        color = colors.textMuted,
                        fontSize = 12.sp,
                    )
                }
                if (prompt.isApk) {
                    KinoCard(
                        modifier = Modifier.fillMaxWidth(),
                        containerColor = colors.errorSoft,
                        borderColor = colors.error.copy(alpha = 0.35f),
                        contentPadding = PaddingValues(12.dp),
                    ) {
                        Text(
                            text = "此文件为安装包 (.apk)，请确认来源可信。",
                            color = colors.error,
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                        )
                    }
                }
                KinoPrimaryPillButton(
                    text = if (prompt.isApk) "确认下载 APK" else "开始下载",
                    leadingIcon = KinoIcons.Download,
                    containerColor = if (prompt.isApk) colors.error else colors.primary,
                    contentColor = Color.White,
                    onClick = { viewModel.confirmGenericDownload() },
                    modifier = Modifier.fillMaxWidth(),
                )
                KinoSecondaryPillButton(
                    text = "取消",
                    contentColor = colors.textSecondary,
                    onClick = { viewModel.dismissGenericDownload() },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    schemePrompt?.let { prompt ->
        val label = when (prompt.scheme) {
            "tel" -> "拨打电话"
            "mailto" -> "发送邮件"
            "sms", "smsto" -> "发送短信"
            "geo" -> "打开地图应用"
            else -> "打开外部应用 (${prompt.scheme})"
        }
        KinoModalBottomSheet(
            onDismiss = { viewModel.dismissExternalSchemePrompt() },
            title = label,
            subtitle = "网页请求调用系统应用处理",
        ) { _ ->
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                KinoCard(
                    modifier = Modifier.fillMaxWidth(),
                    containerColor = colors.surfaceSubtle,
                    contentPadding = PaddingValues(14.dp),
                ) {
                    Text(
                        text = prompt.url,
                        color = colors.textSecondary,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                KinoPrimaryPillButton(
                    text = "允许打开",
                    onClick = {
                        viewModel.dismissExternalSchemePrompt()
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(prompt.url)))
                        }.onFailure {
                            Toast.makeText(context, "未找到可处理的应用", Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                KinoSecondaryPillButton(
                    text = "取消",
                    contentColor = colors.textSecondary,
                    onClick = { viewModel.dismissExternalSchemePrompt() },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    authPrompt?.let { prompt ->
        var username by remember(prompt) { mutableStateOf("") }
        var password by remember(prompt) { mutableStateOf("") }
        val subtitle = buildString {
            append(prompt.host)
            if (prompt.realm.isNotBlank()) append(" · ${prompt.realm}")
        }
        KinoModalBottomSheet(
            onDismiss = { viewModel.respondHttpAuth(false, "", "") },
            title = "需要身份验证",
            subtitle = subtitle,
        ) { _ ->
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                KinoTextField(
                    value = username,
                    onValueChange = { username = it },
                    placeholder = "用户名",
                )
                KinoTextField(
                    value = password,
                    onValueChange = { password = it },
                    placeholder = "密码",
                    visualTransformation = PasswordVisualTransformation(),
                )
                KinoPrimaryPillButton(
                    text = "登录",
                    leadingIcon = KinoIcons.Lock,
                    onClick = { viewModel.respondHttpAuth(true, username, password) },
                    modifier = Modifier.fillMaxWidth(),
                )
                KinoSecondaryPillButton(
                    text = "取消",
                    contentColor = colors.textSecondary,
                    onClick = { viewModel.respondHttpAuth(false, "", "") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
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
        KinoModalBottomSheet(
            onDismiss = { viewModel.respondWebPermission(false) },
            title = "网站权限请求",
            subtitle = prompt.origin,
        ) { _ ->
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                KinoCard(
                    modifier = Modifier.fillMaxWidth(),
                    containerColor = colors.surfaceSubtle,
                    contentPadding = PaddingValues(14.dp),
                ) {
                    Text(
                        text = "允许 ${prompt.origin} 使用$kindText？",
                        color = colors.textPrimary,
                        fontSize = 13.5.sp,
                        lineHeight = 19.sp,
                    )
                }
                KinoPrimaryPillButton(
                    text = "允许",
                    leadingIcon = KinoIcons.ShieldCheck,
                    onClick = { viewModel.respondWebPermission(true) },
                    modifier = Modifier.fillMaxWidth(),
                )
                KinoSecondaryPillButton(
                    text = "拒绝",
                    contentColor = colors.textSecondary,
                    onClick = { viewModel.respondWebPermission(false) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    jsDialogPrompt?.let { prompt ->
        var inputValue by remember(prompt) { mutableStateOf(prompt.defaultValue) }
        var suppressFuture by remember(prompt) { mutableStateOf(false) }
        KinoModalBottomSheet(
            onDismiss = { viewModel.respondJsDialog(false, null, suppressFuture) },
            title = "${prompt.host.ifBlank { "网页" }} 显示",
        ) { _ ->
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (prompt.message.isNotBlank()) {
                    KinoCard(
                        modifier = Modifier.fillMaxWidth(),
                        containerColor = colors.surfaceSubtle,
                        contentPadding = PaddingValues(14.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 220.dp)
                                .verticalScroll(rememberScrollState()),
                        ) {
                            Text(
                                text = prompt.message,
                                color = colors.textPrimary,
                                fontSize = 13.5.sp,
                                lineHeight = 19.sp,
                            )
                        }
                    }
                }
                if (prompt.kind == JsDialogKind.PROMPT) {
                    KinoTextField(
                        value = inputValue,
                        onValueChange = { inputValue = it },
                        placeholder = "请输入内容",
                    )
                }
                if (prompt.showSuppressOption) {
                    KinoCard(modifier = Modifier.fillMaxWidth()) {
                        KinoSettingRow(
                            title = "禁止此页面继续弹窗",
                            icon = KinoIcons.Ban,
                            iconTint = colors.warning,
                            iconBg = colors.warningSoft,
                            checked = suppressFuture,
                            onCheckedChange = { suppressFuture = it },
                        )
                    }
                }
                KinoPrimaryPillButton(
                    text = "确定",
                    onClick = {
                        viewModel.respondJsDialog(
                            confirm = true,
                            promptValue = if (prompt.kind == JsDialogKind.PROMPT) inputValue else null,
                            suppressFuture = suppressFuture,
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (prompt.kind != JsDialogKind.ALERT) {
                    KinoSecondaryPillButton(
                        text = "取消",
                        contentColor = colors.textSecondary,
                        onClick = {
                            viewModel.respondJsDialog(
                                confirm = false,
                                promptValue = null,
                                suppressFuture = suppressFuture,
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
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
                                    "连接已加密"
                                } else {
                                    "连接未加密，请谨慎输入敏感信息"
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
                                "本页已拦截 ${activeTab.pageBlockedAdsCount} 次请求"
                            } else {
                                "当前站点已暂停拦截"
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

    pendingUserScript?.let { pending ->
        val isUpdate = pending.existingScriptId != null
        KinoModalBottomSheet(
            onDismiss = { viewModel.dismissPendingUserScriptInstall() },
            title = if (isUpdate) "更新用户脚本" else "安装用户脚本",
            subtitle = AdBlockFilter.extractHost(pending.sourceUrl).ifBlank { pending.sourceUrl },
        ) { hide ->
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                KinoCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = pending.name,
                                color = colors.textPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(end = 8.dp),
                            )
                            val verLabel = if (isUpdate && pending.existingVersion.isNotBlank()) {
                                "v${pending.existingVersion} → v${pending.version}"
                            } else {
                                "v${pending.version}"
                            }
                            KinoBadgePill(
                                text = verLabel,
                                containerColor = colors.primarySoft,
                                contentColor = colors.primaryDeep,
                            )
                        }
                        if (pending.description.isNotBlank()) {
                            Text(
                                text = pending.description,
                                color = colors.textSecondary,
                                fontSize = 12.5.sp,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        val matchSummary = pending.matches.take(3).joinToString(" · ") +
                            if (pending.matches.size > 3) " (+${pending.matches.size - 3})" else ""
                        Text(
                            text = "生效规则（${pending.runAt}）：$matchSummary",
                            color = colors.textMuted,
                            fontSize = 11.5.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    KinoSecondaryPillButton(
                        text = "取消",
                        onClick = {
                            hide()
                            viewModel.dismissPendingUserScriptInstall()
                        },
                        modifier = Modifier.weight(1f),
                    )
                    KinoPrimaryPillButton(
                        text = if (isUpdate) "确认更新" else "确认安装",
                        onClick = {
                            hide()
                            viewModel.confirmPendingUserScriptInstall()
                        },
                        modifier = Modifier.weight(1f),
                    )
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
                    KinoTopBarActionPill(
                        text = "撤销",
                        containerColor = colors.primarySoft,
                        contentColor = colors.primaryDeep,
                        onClick = { viewModel.undoCloseTab() },
                    )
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
