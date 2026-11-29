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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zweb.browser.ui.theme.miuixSuccessColor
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
import top.yukonga.miuix.kmp.extra.SuperSwitch
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.icons.useful.Back
import top.yukonga.miuix.kmp.icon.icons.useful.Delete
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

@Composable
fun PrivacyCenterScreen(
    viewModel: BrowserViewModel,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = MiuixTheme.colorScheme
    val successColor = miuixSuccessColor()
    val scrollBehavior = MiuixScrollBehavior()
    val privacy by viewModel.privacyConfig.collectAsState()
    val currentTab = viewModel.currentTab()
    val currentHost = remember(currentTab.url) { Uri.parse(currentTab.url).host.orEmpty() }

    var newExemptHost by remember { mutableStateOf("") }
    var passphrase by remember { mutableStateOf("") }
    var backupFeedback by remember { mutableStateOf<String?>(null) }

    val enabledShieldCount = listOf(
        privacy.canvasProtection,
        privacy.webglProtection,
        privacy.audioProtection,
        privacy.fontHardwareProtection,
        privacy.webrtcGuard,
    ).count { it }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val bytes = viewModel.exportEncryptedBackup(passphrase)
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                backupFeedback = "AES-256-GCM 加密备份已保存"
            }.onFailure {
                backupFeedback = "备份失败：${it.message ?: "请检查口令"}"
            }
        }
    }

    val restoreBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: return@runCatching
                val count = viewModel.restoreEncryptedBackup(bytes, passphrase)
                backupFeedback = "解密恢复成功：共合并 $count 条书签与隐私配置"
            }.onFailure {
                backupFeedback = "恢复失败：${it.message ?: "口令错误或文件损坏"}"
            }
        }
    }

    Scaffold(
        popupHost = {},
        topBar = {
            TopAppBar(
                title = "隐私保护与备份",
                scrollBehavior = scrollBehavior,
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.padding(start = 16.dp),
                    ) {
                        Icon(MiuixIcons.Useful.Back, contentDescription = "返回", tint = colorScheme.onBackground)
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
                bottom = innerPadding.calculateBottomPadding() + 28.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Card(modifier = Modifier.weight(1f), insideMargin = PaddingValues(14.dp)) {
                        Text("已拦截请求", color = colorScheme.onSurfaceVariantSummary, fontSize = 11.sp)
                        Text("${privacy.blockedAdsCount}", color = colorScheme.primary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    }
                    Card(modifier = Modifier.weight(1f), insideMargin = PaddingValues(14.dp)) {
                        Text("指纹防护项", color = colorScheme.onSurfaceVariantSummary, fontSize = 11.sp)
                        Text("$enabledShieldCount / 5", color = successColor, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    }
                    Card(modifier = Modifier.weight(1f), insideMargin = PaddingValues(14.dp)) {
                        Text("豁免站点", color = colorScheme.onSurfaceVariantSummary, fontSize = 11.sp)
                        Text("${privacy.exemptHosts.size}", color = colorScheme.onSurface, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            item { SmallTitle("设备指纹防护（同会话确定性保护）") }
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    SuperSwitch(
                        checked = privacy.canvasProtection,
                        onCheckedChange = { v -> viewModel.updatePrivacyConfig { it.copy(canvasProtection = v) } },
                        title = "Canvas 指纹防护",
                        summary = "对 Canvas 像素读取加入同会话确定性微扰，防止画布追踪",
                    )
                    HorizontalDivider(color = colorScheme.dividerLine, modifier = Modifier.padding(horizontal = 16.dp))
                    SuperSwitch(
                        checked = privacy.webglProtection,
                        onCheckedChange = { v -> viewModel.updatePrivacyConfig { it.copy(webglProtection = v) } },
                        title = "WebGL 显卡指纹归一化",
                        summary = "隐藏真实 GPU 型号与驱动指纹",
                    )
                    HorizontalDivider(color = colorScheme.dividerLine, modifier = Modifier.padding(horizontal = 16.dp))
                    SuperSwitch(
                        checked = privacy.audioProtection,
                        onCheckedChange = { v -> viewModel.updatePrivacyConfig { it.copy(audioProtection = v) } },
                        title = "AudioContext 音频指纹防护",
                        summary = "对音频采样输出加入不可察觉的微幅偏移",
                    )
                    HorizontalDivider(color = colorScheme.dividerLine, modifier = Modifier.padding(horizontal = 16.dp))
                    SuperSwitch(
                        checked = privacy.fontHardwareProtection,
                        onCheckedChange = { v -> viewModel.updatePrivacyConfig { it.copy(fontHardwareProtection = v) } },
                        title = "字体与硬件规格归一化",
                        summary = "统一 CPU 核心数、内存容量与文本测量精度",
                    )
                    HorizontalDivider(color = colorScheme.dividerLine, modifier = Modifier.padding(horizontal = 16.dp))
                    SuperSwitch(
                        checked = privacy.webrtcGuard,
                        onCheckedChange = { v -> viewModel.updatePrivacyConfig { it.copy(webrtcGuard = v) } },
                        title = "WebRTC 本地 IP 防泄露",
                        summary = "阻止网页通过 WebRTC STUN 探测真实局域网 / 代理前 IP",
                    )
                }
            }

            item { SmallTitle("指纹防护站点白名单") }
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (currentHost.isNotBlank()) {
                            val isExempt = currentHost in privacy.exemptHosts
                            TextButton(
                                text = if (isExempt) "移出当前站点：$currentHost" else "将当前站点加入白名单：$currentHost",
                                onClick = { viewModel.toggleExemptHost(currentHost) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            TextField(
                                value = newExemptHost,
                                onValueChange = { newExemptHost = it },
                                label = "输入豁免域名（如 bank.example.com）",
                                useLabelAsPlaceholder = true,
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                text = "添加",
                                onClick = {
                                    if (newExemptHost.isNotBlank()) {
                                        viewModel.toggleExemptHost(newExemptHost.trim())
                                        newExemptHost = ""
                                    }
                                },
                                colors = ButtonDefaults.textButtonColorsPrimary(),
                            )
                        }
                    }
                    privacy.exemptHosts.forEach { host ->
                        HorizontalDivider(color = colorScheme.dividerLine, modifier = Modifier.padding(horizontal = 16.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(host, color = colorScheme.onSurface, fontSize = 14.sp)
                            IconButton(
                                onClick = { viewModel.toggleExemptHost(host) },
                                minWidth = 34.dp,
                                minHeight = 34.dp,
                            ) {
                                Icon(MiuixIcons.Useful.Delete, contentDescription = "移除", tint = colorScheme.onSurfaceVariantActions, modifier = Modifier.size(17.dp))
                            }
                        }
                    }
                }
            }

            item { SmallTitle("本地加密备份与恢复（PBKDF2 + AES-256-GCM）") }
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    insideMargin = PaddingValues(16.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Lock, contentDescription = null, tint = colorScheme.primary, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("口令加密导出书签与隐私规则（跨机迁移）", color = colorScheme.onSurface, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        }
                        TextField(
                            value = passphrase,
                            onValueChange = { passphrase = it },
                            label = "输入加密/解密口令",
                            useLabelAsPlaceholder = true,
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            TextButton(
                                text = "导出加密备份",
                                onClick = {
                                    if (passphrase.isBlank()) {
                                        backupFeedback = "请先输入加密口令"
                                    } else {
                                        exportBackupLauncher.launch("zbrowser_backup.zbk")
                                    }
                                },
                                colors = ButtonDefaults.textButtonColorsPrimary(),
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                text = "导入恢复",
                                onClick = {
                                    if (passphrase.isBlank()) {
                                        backupFeedback = "请先输入解密口令"
                                    } else {
                                        restoreBackupLauncher.launch(arrayOf("*/*"))
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        backupFeedback?.let { msg ->
                            Text(msg, color = colorScheme.primary, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}
