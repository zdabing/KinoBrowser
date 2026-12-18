package com.zweb.browser.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zweb.browser.BuildConfig
import com.zweb.browser.bridge.CoreBridge
import com.zweb.browser.model.AddressBarPosition
import com.zweb.browser.model.AppRoute
import com.zweb.browser.model.AppUpdateUiState
import com.zweb.browser.model.MediaPanelPosition
import com.zweb.browser.model.RemoteDownloaderConfig
import com.zweb.browser.model.RemoteDownloaderType
import com.zweb.browser.ui.components.KinoAppBottomNavBar
import com.zweb.browser.ui.components.KinoBottomNavTab
import com.zweb.browser.ui.components.KinoCard
import com.zweb.browser.ui.components.KinoDivider
import com.zweb.browser.ui.components.KinoIcons
import com.zweb.browser.ui.components.KinoModalBottomSheet
import com.zweb.browser.ui.components.KinoPrimaryPillButton
import com.zweb.browser.ui.components.KinoSectionHeader
import com.zweb.browser.ui.components.KinoSegmentedControl
import com.zweb.browser.ui.components.KinoSettingRow
import com.zweb.browser.ui.components.KinoSwitch
import com.zweb.browser.ui.components.KinoTextField
import com.zweb.browser.ui.components.KinoTopBar
import com.zweb.browser.ui.theme.AppColorPalette
import com.zweb.browser.ui.theme.AppThemeMode
import com.zweb.browser.ui.theme.KinoTheme
import kotlin.math.abs

@Composable
fun SettingsScreen(
    viewModel: BrowserViewModel,
    tabCount: Int,
    onNavigateRoute: (AppRoute) -> Unit,
    onOpenTabs: () -> Unit,
) {
    val context = LocalContext.current
    val colors = KinoTheme.colors

    val appearance by viewModel.appearance.collectAsState()
    val searchEngine by viewModel.searchEngine.collectAsState()
    val customSearchEngines by viewModel.customSearchEngines.collectAsState()
    val swipeGesturesEnabled by viewModel.swipeGesturesEnabled.collectAsState()
    val pullToRefreshEnabled by viewModel.pullToRefreshEnabled.collectAsState()
    val autoHideToolbar by viewModel.autoHideToolbar.collectAsState()
    val searchSuggestionsEnabled by viewModel.searchSuggestionsEnabled.collectAsState()
    val userScripts by viewModel.userScripts.collectAsState()
    val longPressSpeed by viewModel.longPressSpeed.collectAsState()
    val enableMediaPanel by viewModel.enableMediaPanel.collectAsState()
    val mediaPanelPosition by viewModel.mediaPanelPosition.collectAsState()
    val addressBarPosition by viewModel.addressBarPosition.collectAsState()
    val backgroundPlaybackEnabled by viewModel.backgroundPlaybackEnabled.collectAsState()
    val downloadConcurrency by viewModel.downloadConcurrency.collectAsState()
    val remoteConfig by viewModel.remoteDownloaderConfig.collectAsState()
    val adblockSubscriptions by viewModel.adblockSubscriptions.collectAsState()
    val webDarkMode by viewModel.webDarkMode.collectAsState()
    val webTextZoom by viewModel.webTextZoom.collectAsState()
    val privacy by viewModel.privacyConfig.collectAsState()
    val adBlockEnabled by viewModel.adBlockEnabled.collectAsState()
    val autoCheckUpdates by viewModel.autoCheckUpdates.collectAsState()
    val updateState by viewModel.updateState.collectAsState()
    var lastHandledUpToDateMs by remember { mutableLongStateOf(0L) }

    LaunchedEffect(updateState) {
        val upToDate = updateState as? AppUpdateUiState.UpToDate ?: return@LaunchedEffect
        if (upToDate.checkedAtMs != lastHandledUpToDateMs) {
            lastHandledUpToDateMs = upToDate.checkedAtMs
            Toast.makeText(context, "当前已是最新版本 v${upToDate.currentVersion}", Toast.LENGTH_SHORT).show()
        }
    }

    var searchSheetOpen by remember { mutableStateOf(false) }
    var textZoomSheetOpen by remember { mutableStateOf(false) }
    var speedSheetOpen by remember { mutableStateOf(false) }
    var mediaPosSheetOpen by remember { mutableStateOf(false) }
    var threadSheetOpen by remember { mutableStateOf(false) }
    var remoteSheetOpen by remember { mutableStateOf(false) }
    var clearDataSheetOpen by remember { mutableStateOf(false) }
    var aboutSheetOpen by remember { mutableStateOf(false) }

    val builtInEngines = remember {
        listOf(
            "Google" to "https://www.google.com/search?q=%s",
            "Bing" to "https://www.bing.com/search?q=%s",
            "DuckDuckGo" to "https://duckduckgo.com/?q=%s",
            "百度" to "https://www.baidu.com/s?wd=%s",
        )
    }
    val allEngines = builtInEngines + customSearchEngines
    val currentEngineName = allEngines.firstOrNull { it.second == searchEngine }?.first ?: "自定义"

    Scaffold(
        containerColor = colors.background,
        topBar = {
            KinoTopBar(title = "设置")
        },
        bottomBar = {
            KinoAppBottomNavBar(
                activeTab = KinoBottomNavTab.SETTINGS,
                tabCount = tabCount,
                onSelectHome = { onNavigateRoute(AppRoute.BROWSER) },
                onSelectMedia = { onNavigateRoute(AppRoute.DOWNLOADS) },
                onOpenTabs = onOpenTabs,
                onSelectSettings = {},
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1. Appearance & Theme
            item { KinoSectionHeader(title = "外观与主题") }
            item {
                val modes = AppThemeMode.entries
                val swatches = remember {
                    listOf(
                        AppColorPalette.COBALT_DEFAULT,
                        AppColorPalette.EMERALD,
                        AppColorPalette.VIOLET,
                        AppColorPalette.AMBER,
                        AppColorPalette.CRIMSON,
                    )
                }
                KinoCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "深浅模式",
                            color = colors.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        KinoSegmentedControl(
                            items = modes.map { it.label },
                            selectedIndex = modes.indexOf(appearance.themeMode).coerceAtLeast(0),
                            onSelect = { idx ->
                                viewModel.updateAppearance { it.copy(themeMode = modes[idx]) }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    KinoDivider()
                    KinoSettingRow(
                        title = "动态取色（Monet）",
                        subtitle = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            "跟随系统壁纸配色"
                        } else {
                            "需 Android 12 及以上系统"
                        },
                        icon = KinoIcons.Palette,
                        iconTint = colors.primary,
                        iconBg = colors.primarySoft,
                        enabled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
                        checked = appearance.palette == AppColorPalette.MONET_DYNAMIC,
                        onCheckedChange = { on ->
                            viewModel.updateAppearance {
                                it.copy(palette = if (on) AppColorPalette.MONET_DYNAMIC else AppColorPalette.COBALT_DEFAULT)
                            }
                        },
                    )
                    KinoDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "主题强调色",
                            color = colors.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            swatches.forEach { pal ->
                                val selected = appearance.palette == pal
                                val swatchColor = pal.seedColor ?: colors.primary
                                Box(
                                    modifier = Modifier
                                        .size(if (selected) 30.dp else 26.dp)
                                        .clip(CircleShape)
                                        .then(
                                            if (selected) {
                                                Modifier
                                                    .border(2.dp, swatchColor, CircleShape)
                                                    .padding(3.dp)
                                                    .clip(CircleShape)
                                            } else Modifier
                                        )
                                        .background(swatchColor)
                                        .clickable {
                                            viewModel.updateAppearance { it.copy(palette = pal) }
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (selected) {
                                        Icon(Icons.Rounded.Check, contentDescription = pal.label, tint = Color.White, modifier = Modifier.size(14.dp))
                                    }
                                }
                            }
                        }
                    }
                    KinoDivider()
                    KinoSettingRow(
                        title = "网页深色适配",
                        subtitle = "深色模式下自动将网页转为暗色",
                        icon = KinoIcons.DarkMode,
                        iconTint = colors.mediaAccent,
                        iconBg = colors.mediaAccentSoft,
                        checked = webDarkMode,
                        onCheckedChange = { viewModel.setWebDarkMode(it) },
                    )
                }
            }

            // 2. Browsing & Search
            item { KinoSectionHeader(title = "浏览与搜索") }
            item {
                KinoCard(modifier = Modifier.fillMaxWidth()) {
                    KinoSettingRow(
                        title = "默认搜索引擎",
                        icon = KinoIcons.Search,
                        iconTint = colors.primary,
                        iconBg = colors.primarySoft,
                        valueText = currentEngineName,
                        showChevron = true,
                        onClick = { searchSheetOpen = true },
                    )
                    KinoDivider()
                    KinoSettingRow(
                        title = "网页字体缩放",
                        icon = KinoIcons.FormatSize,
                        iconTint = colors.mediaAccent,
                        iconBg = colors.mediaAccentSoft,
                        valueText = "$webTextZoom%",
                        showChevron = true,
                        onClick = { textZoomSheetOpen = true },
                    )
                    KinoDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f).padding(end = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = "地址栏位置",
                                color = colors.textPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = if (addressBarPosition == AddressBarPosition.TOP) "顶部经典地址栏（默认）" else "单手底栏",
                                color = colors.textMuted,
                                fontSize = 12.sp,
                            )
                        }
                        KinoSegmentedControl(
                            items = listOf("顶部", "底部"),
                            selectedIndex = if (addressBarPosition == AddressBarPosition.TOP) 0 else 1,
                            onSelect = { idx ->
                                viewModel.setAddressBarPosition(
                                    if (idx == 0) AddressBarPosition.TOP else AddressBarPosition.BOTTOM
                                )
                            },
                            modifier = Modifier.width(136.dp),
                        )
                    }
                    KinoDivider()
                    KinoSettingRow(
                        title = "下拉刷新网页",
                        subtitle = "页面顶部下拉触发刷新",
                        icon = KinoIcons.Refresh,
                        iconTint = colors.primary,
                        iconBg = colors.primarySoft,
                        checked = pullToRefreshEnabled,
                        onCheckedChange = { viewModel.setPullToRefreshEnabled(it) },
                    )
                    KinoDivider()
                    KinoSettingRow(
                        title = "滑动隐藏工具栏",
                        subtitle = "向下滚动网页时自动收起顶栏与底栏",
                        icon = KinoIcons.Fullscreen,
                        iconTint = colors.mediaAccent,
                        iconBg = colors.mediaAccentSoft,
                        checked = autoHideToolbar,
                        onCheckedChange = { viewModel.setAutoHideToolbar(it) },
                    )
                    KinoDivider()
                    KinoSettingRow(
                        title = "搜索联想建议",
                        subtitle = "输入关键词时获取在线搜索补全（无痕除外）",
                        icon = KinoIcons.Search,
                        iconTint = colors.primary,
                        iconBg = colors.primarySoft,
                        checked = searchSuggestionsEnabled,
                        onCheckedChange = { viewModel.setSearchSuggestionsEnabled(it) },
                    )
                    KinoDivider()
                    KinoSettingRow(
                        title = "用户脚本（油猴）",
                        subtitle = "支持导入 .user.js 与自定义页面增强",
                        icon = KinoIcons.Code,
                        iconTint = colors.mediaAccent,
                        iconBg = colors.mediaAccentSoft,
                        valueText = "${userScripts.count { it.enabled }}/${userScripts.size}",
                        showChevron = true,
                        onClick = { onNavigateRoute(AppRoute.USERSCRIPTS) },
                    )
                    KinoDivider()
                    KinoSettingRow(
                        title = "设为默认浏览器",
                        icon = KinoIcons.Globe,
                        iconTint = colors.shield,
                        iconBg = colors.shieldSoft,
                        showChevron = true,
                        onClick = {
                            runCatching {
                                context.startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
                            }.onFailure {
                                Toast.makeText(context, "请在系统设置中将 KinoBrowser 设为默认浏览器", Toast.LENGTH_SHORT).show()
                            }
                        },
                    )
                }
            }

            // 3. Privacy & Security
            item { KinoSectionHeader(title = "隐私与安全") }
            item {
                val totalBlocked = privacy.blockedAdsCount + privacy.blockedTrackersCount + privacy.blockedPopupsCount
                KinoCard(modifier = Modifier.fillMaxWidth()) {
                    KinoSettingRow(
                        title = "隐私护盾与广告拦截",
                        subtitle = if (adBlockEnabled) {
                            "已开启 · 累计拦截 $totalBlocked 次"
                        } else {
                            "已暂停 · 点击管理拦截规则"
                        },
                        icon = KinoIcons.Shield,
                        iconTint = if (adBlockEnabled) colors.shield else colors.textMuted,
                        iconBg = if (adBlockEnabled) colors.shieldSoft else colors.surfaceTrack,
                        valueText = if (adBlockEnabled) "已开启" else "已暂停",
                        showChevron = true,
                        onClick = { onNavigateRoute(AppRoute.PRIVACY) },
                    )
                }
            }

            // 4. Cinema Playback & Downloads
            item { KinoSectionHeader(title = "影院与下载") }
            item {
                KinoCard(modifier = Modifier.fillMaxWidth()) {
                    KinoSettingRow(
                        title = "影院滑动手势",
                        subtitle = "左亮度 · 右音量 · 横滑快进退",
                        icon = KinoIcons.TouchApp,
                        iconTint = colors.mediaAccent,
                        iconBg = colors.mediaAccentSoft,
                        checked = swipeGesturesEnabled,
                        onCheckedChange = { viewModel.setSwipeGesturesEnabled(it) },
                    )
                    KinoDivider()
                    KinoSettingRow(
                        title = "长按临时倍速",
                        icon = KinoIcons.Gauge,
                        iconTint = colors.warning,
                        iconBg = colors.warningSoft,
                        valueText = "${longPressSpeed}x",
                        showChevron = true,
                        onClick = { speedSheetOpen = true },
                    )
                    KinoDivider()
                    KinoSettingRow(
                        title = "悬浮视频嗅探条",
                        icon = KinoIcons.SmartDisplay,
                        iconTint = colors.primary,
                        iconBg = colors.primarySoft,
                        valueText = if (enableMediaPanel) mediaPanelPosition.label else "已关闭",
                        showChevron = true,
                        onClick = { mediaPosSheetOpen = true },
                    )
                    KinoDivider()
                    KinoSettingRow(
                        title = "后台听音播放",
                        subtitle = "切至后台或息屏时保持音频播放（无痕除外）",
                        icon = KinoIcons.Headphones,
                        iconTint = colors.error,
                        iconBg = colors.errorSoft,
                        checked = backgroundPlaybackEnabled,
                        onCheckedChange = { viewModel.setBackgroundPlaybackEnabled(it) },
                    )
                    KinoDivider()
                    KinoSettingRow(
                        title = "分片并发线程",
                        icon = KinoIcons.Bolt,
                        iconTint = colors.warning,
                        iconBg = colors.warningSoft,
                        valueText = "$downloadConcurrency 线程",
                        showChevron = true,
                        onClick = { threadSheetOpen = true },
                    )
                    KinoDivider()
                    KinoSettingRow(
                        title = "远程下载器",
                        subtitle = if (remoteConfig.isConfigured) {
                            "${remoteConfig.type.shortLabel} · ${remoteConfig.serverUrl.removePrefix("https://").removePrefix("http://").trimEnd('/')}"
                        } else null,
                        icon = KinoIcons.CloudUpload,
                        iconTint = colors.primary,
                        iconBg = colors.primarySoft,
                        valueText = if (remoteConfig.isConfigured) "已配置" else "未配置",
                        showChevron = true,
                        onClick = { remoteSheetOpen = true },
                    )
                }
            }

            // 4. Storage & Data
            item { KinoSectionHeader(title = "存储与数据") }
            item {
                KinoCard(modifier = Modifier.fillMaxWidth()) {
                    KinoSettingRow(
                        title = "清理缓存与浏览数据",
                        icon = KinoIcons.Trash,
                        iconTint = colors.error,
                        iconBg = colors.errorSoft,
                        valueText = "立即清理",
                        showChevron = true,
                        onClick = { clearDataSheetOpen = true },
                    )
                }
            }

            // 5. About & Version
            item { KinoSectionHeader(title = "关于与版本") }
            item {
                val hasReadyOrAvailableUpdate = updateState is AppUpdateUiState.Available ||
                    updateState is AppUpdateUiState.ReadyToInstall
                val updateSubtitle = when (val st = updateState) {
                    AppUpdateUiState.Checking -> "正在检查更新…"
                    is AppUpdateUiState.Available -> "发现新版本 v${st.info.versionName}，点击查看"
                    is AppUpdateUiState.Downloading -> {
                        if (st.totalBytes > 0L) {
                            val pct = ((st.downloadedBytes * 100L) / st.totalBytes).coerceIn(0L, 100L)
                            "正在下载 v${st.info.versionName} ($pct%)"
                        } else {
                            "正在下载 v${st.info.versionName}…"
                        }
                    }
                    is AppUpdateUiState.Verifying -> "正在校验 v${st.info.versionName} 安装包…"
                    is AppUpdateUiState.ReadyToInstall -> "v${st.info.versionName} 已就绪，点击立即安装"
                    is AppUpdateUiState.UpToDate -> "当前已是最新版本 v${st.currentVersion}"
                    is AppUpdateUiState.Error -> "上次检查或下载失败，点击重试"
                    AppUpdateUiState.Idle -> "当前版本 v${BuildConfig.VERSION_NAME}"
                }
                val updateValueText = when (updateState) {
                    AppUpdateUiState.Checking -> "检查中"
                    is AppUpdateUiState.Available -> "有更新"
                    is AppUpdateUiState.Downloading -> "下载中"
                    is AppUpdateUiState.Verifying -> "校验中"
                    is AppUpdateUiState.ReadyToInstall -> "去安装"
                    else -> "检查"
                }
                KinoCard(modifier = Modifier.fillMaxWidth()) {
                    KinoSettingRow(
                        title = "检查更新",
                        subtitle = updateSubtitle,
                        icon = KinoIcons.SystemUpdate,
                        iconTint = if (hasReadyOrAvailableUpdate) colors.shield else colors.primary,
                        iconBg = if (hasReadyOrAvailableUpdate) colors.shieldSoft else colors.primarySoft,
                        valueText = updateValueText,
                        showChevron = true,
                        onClick = {
                            when (updateState) {
                                is AppUpdateUiState.Available,
                                is AppUpdateUiState.Downloading,
                                is AppUpdateUiState.Verifying,
                                is AppUpdateUiState.ReadyToInstall,
                                -> viewModel.openUpdateSheet()
                                else -> viewModel.checkForAppUpdate(manual = true)
                            }
                        },
                    )
                    KinoDivider()
                    KinoSettingRow(
                        title = "启动时自动检查更新",
                        subtitle = "启动时自动检查新版本",
                        icon = KinoIcons.Refresh,
                        iconTint = colors.primary,
                        iconBg = colors.primarySoft,
                        checked = autoCheckUpdates,
                        onCheckedChange = { viewModel.setAutoCheckUpdates(it) },
                    )
                    KinoDivider()
                    KinoSettingRow(
                        title = "关于 KinoBrowser",
                        subtitle = "v${BuildConfig.VERSION_NAME} · ${viewModel.engineName}",
                        icon = KinoIcons.Info,
                        iconTint = colors.primary,
                        iconBg = colors.primarySoft,
                        valueText = "详情",
                        showChevron = true,
                        onClick = { aboutSheetOpen = true },
                    )
                }
            }

            item {
                Text(
                    text = "KinoBrowser v${BuildConfig.VERSION_NAME} (${BuildConfig.GIT_SHA})",
                    color = colors.textMuted,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp, bottom = 12.dp),
                )
            }
        }
    }

    // Search Engine Picker Sheet
    if (searchSheetOpen) {
        var customName by remember { mutableStateOf("") }
        var customUrl by remember { mutableStateOf("") }
        KinoModalBottomSheet(
            onDismiss = { searchSheetOpen = false },
            title = "选择默认搜索引擎",
        ) { hide ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                allEngines.forEach { (name, tpl) ->
                    val selected = tpl == searchEngine
                    Surface(
                        onClick = {
                            viewModel.setSearchEngine(tpl)
                            hide()
                        },
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) colors.primarySoft else colors.surfaceCard,
                        border = BorderStroke(1.dp, if (selected) colors.primary else colors.borderHairline),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(name, color = colors.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            if (selected) Icon(Icons.Rounded.Check, contentDescription = null, tint = colors.primary, modifier = Modifier.size(18.dp))
                        }
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                KinoTextField(value = customName, onValueChange = { customName = it }, placeholder = "自定义引擎名称")
                KinoTextField(value = customUrl, onValueChange = { customUrl = it }, placeholder = "搜索模板（如 https://kagi.com/search?q=%s）")
                KinoPrimaryPillButton(
                    text = "添加并启用自定义引擎",
                    enabled = customName.isNotBlank() && customUrl.startsWith("http"),
                    onClick = {
                        viewModel.addCustomSearchEngine(customName, customUrl)
                        hide()
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    // Web Text Zoom Sheet
    if (textZoomSheetOpen) {
        KinoModalBottomSheet(onDismiss = { textZoomSheetOpen = false }, title = "网页字体缩放") { hide ->
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                KinoCard(
                    modifier = Modifier.fillMaxWidth(),
                    containerColor = colors.surfaceSubtle,
                    contentPadding = PaddingValues(14.dp),
                ) {
                    Text(
                        text = "当前缩放：$webTextZoom%",
                        color = colors.textMuted,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "KinoBrowser 正文排版预览文字大小",
                        color = colors.textPrimary,
                        fontSize = (14f * webTextZoom / 100f).sp,
                        lineHeight = (20f * webTextZoom / 100f).sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        onClick = { viewModel.setWebTextZoom((webTextZoom - 5).coerceAtLeast(85)) },
                        enabled = webTextZoom > 85,
                        shape = RoundedCornerShape(12.dp),
                        color = colors.surfaceTrack,
                        modifier = Modifier.weight(1f),
                    ) {
                        Box(
                            modifier = Modifier.padding(vertical = 11.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "A- 缩小",
                                color = if (webTextZoom > 85) colors.textPrimary else colors.textMuted,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    Surface(
                        onClick = { viewModel.setWebTextZoom((webTextZoom + 5).coerceAtMost(150)) },
                        enabled = webTextZoom < 150,
                        shape = RoundedCornerShape(12.dp),
                        color = colors.surfaceTrack,
                        modifier = Modifier.weight(1f),
                    ) {
                        Box(
                            modifier = Modifier.padding(vertical = 11.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "A+ 放大",
                                color = if (webTextZoom < 150) colors.textPrimary else colors.textMuted,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(85, 100, 115, 130, 150).forEach { preset ->
                        val selected = webTextZoom == preset
                        Surface(
                            onClick = {
                                viewModel.setWebTextZoom(preset)
                                hide()
                            },
                            shape = CircleShape,
                            color = if (selected) colors.primarySoft else colors.surfaceCard,
                            border = BorderStroke(1.dp, if (selected) colors.primary else colors.borderHairline),
                            modifier = Modifier.weight(1f),
                        ) {
                            Box(
                                modifier = Modifier.padding(vertical = 9.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "$preset%",
                                    color = if (selected) colors.primaryDeep else colors.textSecondary,
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Long-Press Speed Picker Sheet
    if (speedSheetOpen) {
        KinoModalBottomSheet(onDismiss = { speedSheetOpen = false }, title = "长按临时倍速") { hide ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1.5f, 2.0f, 3.0f).forEach { spd ->
                    val selected = abs(longPressSpeed - spd) < 0.01f
                    OptionSelectRow("${spd}x 倍速", selected) {
                        viewModel.setLongPressSpeed(spd)
                        hide()
                    }
                }
            }
        }
    }

    // Media Sniffer Bar Position Sheet
    if (mediaPosSheetOpen) {
        KinoModalBottomSheet(onDismiss = { mediaPosSheetOpen = false }, title = "悬浮视频嗅探条") { hide ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MediaPanelPosition.entries.forEach { pos ->
                    OptionSelectRow(pos.label, enableMediaPanel && mediaPanelPosition == pos) {
                        viewModel.setEnableMediaPanel(true)
                        viewModel.setMediaPanelPosition(pos)
                        hide()
                    }
                }
                OptionSelectRow("关闭悬浮嗅探条", !enableMediaPanel) {
                    viewModel.setEnableMediaPanel(false)
                    hide()
                }
            }
        }
    }

    // Concurrency Threads Picker Sheet
    if (threadSheetOpen) {
        KinoModalBottomSheet(onDismiss = { threadSheetOpen = false }, title = "分片并发下载线程数") { hide ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(4, 8, 12, 16).forEach { count ->
                    OptionSelectRow("$count 线程${if (count == 8) "（推荐）" else ""}", downloadConcurrency == count) {
                        viewModel.setDownloadConcurrency(count)
                        hide()
                    }
                }
            }
        }
    }

    // Remote Downloader Sheet (StreamDock / FluxDown)
    if (remoteSheetOpen) {
        var selectedType by remember(remoteConfig) { mutableStateOf(remoteConfig.type) }
        var urlInput by remember(remoteConfig) { mutableStateOf(remoteConfig.serverUrl) }
        var secretInput by remember(remoteConfig) { mutableStateOf(remoteConfig.secret) }
        KinoModalBottomSheet(onDismiss = { remoteSheetOpen = false }, title = "远程下载器") { hide ->
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    RemoteDownloaderType.entries.forEach { t ->
                        val selected = selectedType == t
                        Surface(
                            onClick = { selectedType = t },
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) colors.primarySoft else colors.surfaceCard,
                            border = BorderStroke(1.dp, if (selected) colors.primary else colors.borderHairline),
                            modifier = Modifier.weight(1f),
                        ) {
                            Box(
                                modifier = Modifier.padding(vertical = 10.dp, horizontal = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = t.label,
                                    color = if (selected) colors.primaryDeep else colors.textPrimary,
                                    fontSize = 12.5.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                )
                            }
                        }
                    }
                }
                KinoTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    placeholder = if (selectedType == RemoteDownloaderType.STREAMDOCK) {
                        "服务器地址（如 http://192.168.1.10:8080）"
                    } else {
                        "服务器地址（如 http://192.168.1.10:17800）"
                    },
                )
                KinoTextField(
                    value = secretInput,
                    onValueChange = { secretInput = it },
                    placeholder = if (selectedType == RemoteDownloaderType.STREAMDOCK) {
                        "访问密码 (DS_SECRET)"
                    } else {
                        "API Token（Bearer / X-FluxDown-Token）"
                    },
                )
                KinoPrimaryPillButton(
                    text = "保存配置",
                    onClick = {
                        viewModel.updateRemoteDownloaderConfig(
                            RemoteDownloaderConfig(
                                type = selectedType,
                                serverUrl = urlInput.trim(),
                                secret = secretInput.trim(),
                            )
                        )
                        Toast.makeText(context, "远程下载器配置已保存", Toast.LENGTH_SHORT).show()
                        hide()
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    // Clear Browsing Data Sheet
    if (clearDataSheetOpen) {
        var clearHistory by remember { mutableStateOf(true) }
        var clearCache by remember { mutableStateOf(true) }
        var clearCookies by remember { mutableStateOf(false) }
        KinoModalBottomSheet(
            onDismiss = { clearDataSheetOpen = false },
            title = "清理浏览数据",
        ) { hide ->
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                KinoCard(modifier = Modifier.fillMaxWidth()) {
                    KinoSettingRow(
                        title = "浏览历史记录",
                        checked = clearHistory,
                        onCheckedChange = { clearHistory = it },
                    )
                    KinoDivider()
                    KinoSettingRow(
                        title = "网页图片与临时缓存",
                        checked = clearCache,
                        onCheckedChange = { clearCache = it },
                    )
                    KinoDivider()
                    KinoSettingRow(
                        title = "站点 Cookie 与登录态",
                        checked = clearCookies,
                        onCheckedChange = { clearCookies = it },
                    )
                }
                KinoPrimaryPillButton(
                    text = "确认清理",
                    enabled = clearHistory || clearCache || clearCookies,
                    onClick = {
                        viewModel.clearBrowsingData(clearHistory, clearCookies, clearCache)
                        Toast.makeText(context, "已清理所选浏览数据", Toast.LENGTH_SHORT).show()
                        hide()
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    // About & Version Sheet
    if (aboutSheetOpen) {
        val rustVer = remember { runCatching { CoreBridge.version() }.getOrDefault("—") }
        val enabledSubs = adblockSubscriptions.count { it.enabled }
        val totalRules = adblockSubscriptions.filter { it.enabled }.sumOf { it.ruleCount }
        val sysAbi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty()
        val sysInfo = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})" +
            if (sysAbi.isNotBlank()) " · $sysAbi" else ""
        val adblockInfo = "adblock-rust · $enabledSubs 个订阅（$totalRules 条规则）"
        val copyPayload = buildString {
            appendLine("KinoBrowser v${BuildConfig.VERSION_NAME}")
            appendLine("构建号: ${BuildConfig.VERSION_CODE}")
            appendLine("Git 提交: ${BuildConfig.GIT_SHA}")
            appendLine("渲染与网络内核: ${viewModel.engineName}")
            appendLine("Rust 核心: zbrowser-core v$rustVer")
            appendLine("广告过滤引擎: $adblockInfo")
            append("系统环境: $sysInfo")
        }

        KinoModalBottomSheet(
            onDismiss = { aboutSheetOpen = false },
            title = "关于 KinoBrowser",
        ) { _ ->
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                KinoCard(modifier = Modifier.fillMaxWidth()) {
                    AboutInfoRow(label = "应用版本", value = "v${BuildConfig.VERSION_NAME}")
                    KinoDivider()
                    AboutInfoRow(label = "构建号", value = BuildConfig.VERSION_CODE.toString())
                    KinoDivider()
                    AboutInfoRow(label = "Git 提交", value = BuildConfig.GIT_SHA, monospace = true)
                    KinoDivider()
                    AboutInfoRow(label = "渲染与网络内核", value = viewModel.engineName)
                    KinoDivider()
                    AboutInfoRow(label = "Rust 核心", value = "zbrowser-core v$rustVer", monospace = true)
                    KinoDivider()
                    AboutInfoRow(label = "广告过滤引擎", value = adblockInfo)
                    KinoDivider()
                    AboutInfoRow(label = "系统环境", value = sysInfo)
                }
                KinoPrimaryPillButton(
                    text = "复制版本信息",
                    leadingIcon = Icons.Rounded.ContentCopy,
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("KinoBrowser Version", copyPayload))
                        Toast.makeText(context, "版本信息已复制", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun AboutInfoRow(
    label: String,
    value: String,
    monospace: Boolean = false,
) {
    val colors = KinoTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = label,
            color = colors.textSecondary,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Medium,
        )
        Text(
            text = value,
            color = colors.textPrimary,
            fontSize = 13.sp,
            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.SansSerif,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun OptionSelectRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = KinoTheme.colors
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (selected) colors.primarySoft else colors.surfaceCard,
        border = BorderStroke(1.dp, if (selected) colors.primary else colors.borderHairline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(label, color = colors.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            if (selected) {
                Icon(Icons.Rounded.Check, contentDescription = null, tint = colors.primary, modifier = Modifier.size(18.dp))
            }
        }
    }
}
