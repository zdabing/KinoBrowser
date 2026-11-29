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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.zweb.browser.engine.InstalledExtensionItem
import com.zweb.browser.model.AppRoute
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
import top.yukonga.miuix.kmp.extra.SuperArrow
import top.yukonga.miuix.kmp.extra.SuperSwitch
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.icons.useful.Back
import top.yukonga.miuix.kmp.icon.icons.useful.Delete
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

@Composable
fun ExtensionsScreen(
    viewModel: BrowserViewModel,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = MiuixTheme.colorScheme
    val scrollBehavior = MiuixScrollBehavior()
    val extensions by viewModel.extensions.collectAsState()
    val statusMsg by viewModel.extensionStatusMessage.collectAsState()
    var inputUrlOrId by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        viewModel.refreshExtensions()
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@runCatching
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: "extension.crx"
                viewModel.installExtensionBytes(bytes, name)
            }
        }
    }

    Scaffold(
        popupHost = {},
        topBar = {
            TopAppBar(
                title = "扩展插件管理",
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
                bottom = innerPadding.calculateBottomPadding() + 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    insideMargin = PaddingValues(14.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Extension, contentDescription = null, tint = colorScheme.primary, modifier = Modifier.size(22.dp))
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "内核：${viewModel.engineName}",
                                color = colorScheme.onSurface,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = if (viewModel.supportsNativeExtensions) {
                                    "支持 Chrome .crx / .zip 自动转包与 Firefox .xpi 原生扩展（含 uBlock、油猴、翻译等）"
                                } else {
                                    "当前为 Lite 轻量版内核，如需完整扩展请安装 Gecko 版 APK"
                                },
                                color = colorScheme.onSurfaceVariantSummary,
                                fontSize = 12.sp,
                            )
                        }
                    }
                }
            }

            if (viewModel.supportsNativeExtensions) {
                item { SmallTitle("获取与安装扩展") }
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = "Chrome 商店链接 / 32位ID / XPI 链接",
                                color = colorScheme.onSurface,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            TextField(
                                value = inputUrlOrId,
                                onValueChange = { inputUrlOrId = it },
                                label = "粘贴商店链接、.xpi/.crx 链接或扩展 ID",
                                useLabelAsPlaceholder = true,
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                TextButton(
                                    text = "本地导入",
                                    onClick = { filePicker.launch(arrayOf("*/*")) },
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(
                                    text = "下载并安装",
                                    onClick = {
                                        if (inputUrlOrId.isNotBlank()) {
                                            viewModel.installExtensionUrl(inputUrlOrId)
                                            inputUrlOrId = ""
                                        }
                                    },
                                    colors = ButtonDefaults.textButtonColorsPrimary(),
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                        HorizontalDivider(color = colorScheme.dividerLine, modifier = Modifier.padding(horizontal = 16.dp))
                        SuperArrow(
                            title = "打开 Chrome 应用商店",
                            onClick = {
                                viewModel.navigateRoute(AppRoute.BROWSER)
                                viewModel.navigateTo("https://chromewebstore.google.com")
                            },
                        )
                        HorizontalDivider(color = colorScheme.dividerLine, modifier = Modifier.padding(horizontal = 16.dp))
                        SuperArrow(
                            title = "打开 Firefox 附加组件",
                            onClick = {
                                viewModel.navigateRoute(AppRoute.BROWSER)
                                viewModel.navigateTo("https://addons.mozilla.org/zh-CN/android/")
                            },
                        )
                    }
                }
            }

            statusMsg?.let { msg ->
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        insideMargin = PaddingValues(14.dp),
                    ) {
                        Text(msg, color = colorScheme.primary, fontSize = 13.sp)
                    }
                }
            }

            item { SmallTitle("已安装扩展") }

            if (extensions.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        insideMargin = PaddingValues(16.dp),
                    ) {
                        Text("暂未安装第三方扩展", color = colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "内置视频嗅探扩展（sniffer@zbrowser.internal）已在后台运行。你可以从商店或本地导入扩展。",
                            color = colorScheme.onSurfaceVariantSummary,
                            fontSize = 12.sp,
                        )
                    }
                }
            } else {
                items(extensions, key = { it.id }) { ext ->
                    ExtensionItemCard(
                        item = ext,
                        onToggle = { enabled -> viewModel.toggleExtension(ext.id, enabled) },
                        onOpenPopup = { viewModel.openExtensionPopup(ext.id) },
                        onOpenOptions = {
                            ext.optionsPageUrl?.let { url ->
                                viewModel.navigateRoute(AppRoute.BROWSER)
                                viewModel.navigateTo(url)
                            }
                        },
                        onUninstall = { viewModel.uninstallExtension(ext.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ExtensionItemCard(
    item: InstalledExtensionItem,
    onToggle: (Boolean) -> Unit,
    onOpenPopup: () -> Unit,
    onOpenOptions: () -> Unit,
    onUninstall: () -> Unit,
) {
    val colorScheme = MiuixTheme.colorScheme
    Card(modifier = Modifier.fillMaxWidth()) {
        SuperSwitch(
            checked = item.enabled,
            onCheckedChange = onToggle,
            title = "${item.name}  v${item.version}",
            summary = item.description.ifBlank { null },
        )
        if ((item.hasPopup && item.enabled) || !item.optionsPageUrl.isNullOrBlank() || true) {
            HorizontalDivider(color = colorScheme.dividerLine, modifier = Modifier.padding(horizontal = 16.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (item.hasPopup && item.enabled) {
                    TextButton(
                        text = "弹窗",
                        onClick = onOpenPopup,
                        minHeight = 34.dp,
                        insideMargin = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
                if (!item.optionsPageUrl.isNullOrBlank()) {
                    TextButton(
                        text = "选项",
                        onClick = onOpenOptions,
                        minHeight = 34.dp,
                        insideMargin = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
                IconButton(onClick = onUninstall, minWidth = 34.dp, minHeight = 34.dp) {
                    Icon(MiuixIcons.Useful.Delete, contentDescription = "卸载", tint = colorScheme.onSurfaceVariantActions, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}
