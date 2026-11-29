package com.zweb.browser.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import com.zweb.browser.model.MediaPanelPosition
import com.zweb.browser.ui.theme.AppColorPalette
import com.zweb.browser.ui.theme.AppThemeMode
import com.zweb.browser.ui.theme.miuixSuccessColor
import top.yukonga.miuix.kmp.basic.BasicComponent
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
import top.yukonga.miuix.kmp.extra.SuperDropdown
import top.yukonga.miuix.kmp.extra.SuperSwitch
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.icons.useful.Back
import top.yukonga.miuix.kmp.icon.icons.useful.Cancel
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import kotlin.math.abs

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: BrowserViewModel,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = MiuixTheme.colorScheme
    val successColor = miuixSuccessColor()
    val scrollBehavior = MiuixScrollBehavior()

    val appearance by viewModel.appearance.collectAsState()
    val adBlockEnabled by viewModel.adBlockEnabled.collectAsState()
    val privacy by viewModel.privacyConfig.collectAsState()
    val enableMediaPanel by viewModel.enableMediaPanel.collectAsState()
    val mediaPanelPosition by viewModel.mediaPanelPosition.collectAsState()
    val backgroundPlaybackEnabled by viewModel.backgroundPlaybackEnabled.collectAsState()
    val searchEngine by viewModel.searchEngine.collectAsState()
    val customSearchEngines by viewModel.customSearchEngines.collectAsState()
    val downloadConcurrency by viewModel.downloadConcurrency.collectAsState()
    val swipeGesturesEnabled by viewModel.swipeGesturesEnabled.collectAsState()
    val longPressSpeed by viewModel.longPressSpeed.collectAsState()
    val adblockSubs by viewModel.adblockSubscriptions.collectAsState()
    val adblockUpdating by viewModel.adblockUpdating.collectAsState()

    var customAdRule by remember { mutableStateOf("") }
    var newSubUrl by remember { mutableStateOf("") }
    var ruleFeedback by remember { mutableStateOf<String?>(null) }
    var customEngineName by remember { mutableStateOf("") }
    var customEngineUrl by remember { mutableStateOf("") }

    Scaffold(
        popupHost = {},
        topBar = {
            TopAppBar(
                title = "设置",
                scrollBehavior = scrollBehavior,
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.padding(start = 16.dp),
                    ) {
                        Icon(
                            imageVector = MiuixIcons.Useful.Back,
                            contentDescription = "返回",
                            tint = colorScheme.onBackground,
                        )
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
            // 1. Appearance (Miuix HyperOS & Monet)
            item { SmallTitle("外观与主题（Miuix）") }
            item {
                val themeModes = AppThemeMode.entries
                val palettes = AppColorPalette.entries
                Card(modifier = Modifier.fillMaxWidth()) {
                    SuperDropdown(
                        items = themeModes.map { it.label },
                        selectedIndex = themeModes.indexOf(appearance.themeMode).coerceAtLeast(0),
                        title = "深浅模式",
                        onSelectedIndexChange = { idx ->
                            viewModel.updateAppearance { it.copy(themeMode = themeModes[idx]) }
                        },
                    )
                    HorizontalDivider(color = colorScheme.dividerLine, modifier = Modifier.padding(horizontal = 16.dp))
                    SuperDropdown(
                        items = palettes.map { it.label },
                        selectedIndex = palettes.indexOf(appearance.palette).coerceAtLeast(0),
                        title = "主题配色风格",
                        onSelectedIndexChange = { idx ->
                            viewModel.updateAppearance { it.copy(palette = palettes[idx]) }
                        },
                    )
                    HorizontalDivider(color = colorScheme.dividerLine, modifier = Modifier.padding(horizontal = 16.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("强调色快速切换", color = colorScheme.onSurfaceVariantSummary, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        palettes.filter { it.seedColor != null }.forEach { pal ->
                            val selected = appearance.palette == pal
                            val swatch = pal.seedColor ?: colorScheme.primary
                            Box(
                                modifier = Modifier
                                    .size(if (selected) 26.dp else 22.dp)
                                    .clip(CircleShape)
                                    .background(swatch)
                                    .border(
                                        width = if (selected) 2.5.dp else 1.dp,
                                        color = if (selected) colorScheme.onSurface else colorScheme.dividerLine,
                                        shape = CircleShape,
                                    )
                                    .clickable {
                                        viewModel.updateAppearance { it.copy(palette = pal) }
                                    },
                            )
                        }
                    }
                }
            }

            // 2. Player & Floating Video Toolbar
            item { SmallTitle("播放器与悬浮工具条") }
            item {
                val speedValues = listOf(1.5f, 2.0f, 3.0f)
                val speedIdx = speedValues.indexOfFirst { abs(it - longPressSpeed) < 0.01f }.coerceAtLeast(1)
                val posEntries = MediaPanelPosition.entries
                Card(modifier = Modifier.fillMaxWidth()) {
                    SuperSwitch(
                        checked = swipeGesturesEnabled,
                        onCheckedChange = { viewModel.setSwipeGesturesEnabled(it) },
                        title = "滑动手势调节",
                        summary = "左屏上下亮度 · 右屏上下音量 · 横向滑动快进退",
                    )
                    HorizontalDivider(color = colorScheme.dividerLine, modifier = Modifier.padding(horizontal = 16.dp))
                    SuperDropdown(
                        items = speedValues.map { "${it}x" },
                        selectedIndex = speedIdx,
                        title = "长按屏幕临时倍速",
                        onSelectedIndexChange = { idx -> viewModel.setLongPressSpeed(speedValues[idx]) },
                    )
                    HorizontalDivider(color = colorScheme.dividerLine, modifier = Modifier.padding(horizontal = 16.dp))
                    SuperSwitch(
                        checked = enableMediaPanel,
                        onCheckedChange = { viewModel.setEnableMediaPanel(it) },
                        title = "显示悬浮视频工具条",
                        summary = "检测到网页视频时显示快捷下载、画中画与全屏控制",
                    )
                    if (enableMediaPanel) {
                        HorizontalDivider(color = colorScheme.dividerLine, modifier = Modifier.padding(horizontal = 16.dp))
                        SuperDropdown(
                            items = posEntries.map { it.label },
                            selectedIndex = posEntries.indexOf(mediaPanelPosition).coerceAtLeast(0),
                            title = "悬浮视频条位置",
                            onSelectedIndexChange = { idx -> viewModel.setMediaPanelPosition(posEntries[idx]) },
                        )
                    }
                    HorizontalDivider(color = colorScheme.dividerLine, modifier = Modifier.padding(horizontal = 16.dp))
                    SuperSwitch(
                        checked = backgroundPlaybackEnabled,
                        onCheckedChange = { viewModel.setBackgroundPlaybackEnabled(it) },
                        title = "允许后台播放视频",
                        summary = "切到后台或息屏时保持音频播放（无痕模式除外）",
                    )
                }
            }

            // 3. Downloads & Adblock
            item { SmallTitle("下载与广告过滤") }
            item {
                val threadValues = listOf(4, 8, 12, 16)
                val threadIdx = threadValues.indexOf(downloadConcurrency).let { if (it >= 0) it else 1 }
                Card(modifier = Modifier.fillMaxWidth()) {
                    SuperDropdown(
                        items = threadValues.map { "${it} 线程" },
                        selectedIndex = threadIdx,
                        title = "分片并发下载线程数",
                        onSelectedIndexChange = { idx -> viewModel.setDownloadConcurrency(threadValues[idx]) },
                    )
                    HorizontalDivider(color = colorScheme.dividerLine, modifier = Modifier.padding(horizontal = 16.dp))
                    BasicComponent(
                        title = "累计防护统计",
                        summary = "已拦截广告 ${privacy.blockedAdsCount} 次 · 拦截跳转弹窗 ${privacy.blockedPopupsCount} 次",
                        titleColor = TopAppBarTitleColorHelper.defaultTitleColor(),
                    )
                    HorizontalDivider(color = colorScheme.dividerLine, modifier = Modifier.padding(horizontal = 16.dp))
                    SuperSwitch(
                        checked = adBlockEnabled,
                        onCheckedChange = { viewModel.setAdBlockEnabled(it) },
                        title = "广告拦截（Adblock）",
                        summary = "底层拦截常见广告域名、横幅与 VAST/VPAID，保护主站视频流",
                    )
                    HorizontalDivider(color = colorScheme.dividerLine, modifier = Modifier.padding(horizontal = 16.dp))
                    SuperSwitch(
                        checked = privacy.popupBlockerEnabled,
                        onCheckedChange = { viewModel.setPopupBlockerEnabled(it) },
                        title = "弹窗与跳转广告页拦截",
                        summary = "阻止隐蔽弹窗、跨站跳转及调起第三方 App 下载广告页",
                    )
                    HorizontalDivider(color = colorScheme.dividerLine, modifier = Modifier.padding(horizontal = 16.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            TextField(
                                value = customAdRule,
                                onValueChange = { customAdRule = it },
                                label = "添加自定义拦截关键词/域名",
                                useLabelAsPlaceholder = true,
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                text = "添加",
                                onClick = {
                                    if (customAdRule.isNotBlank()) {
                                        viewModel.addCustomAdRule(customAdRule)
                                        ruleFeedback = "已添加规则：${customAdRule.trim()}"
                                        customAdRule = ""
                                    }
                                },
                                colors = ButtonDefaults.textButtonColorsPrimary(),
                            )
                        }
                        if (privacy.customAdRules.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                privacy.customAdRules.forEach { rule ->
                                    Row(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(colorScheme.secondaryContainer)
                                            .clickable { viewModel.removeCustomAdRule(rule) }
                                            .padding(horizontal = 10.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(rule, color = colorScheme.onSurface, fontSize = 12.sp)
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Icon(MiuixIcons.Useful.Cancel, contentDescription = "删除规则", tint = colorScheme.onSurfaceVariantActions, modifier = Modifier.size(14.dp))
                                    }
                                }
                            }
                        }
                        ruleFeedback?.let {
                            Text(it, color = successColor, fontSize = 12.sp)
                        }
                    }
                }
            }

            // 4. Filter list subscriptions
            item { SmallTitle("过滤规则订阅") }
            item {
                val activeRulesTotal = adblockSubs.filter { it.enabled }.sumOf { it.ruleCount }
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("自动异步规则订阅", color = colorScheme.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Text(
                                text = if (adblockUpdating) {
                                    "正在同步最新 EasyList/EasyPrivacy 规则…"
                                } else {
                                    "已启用 ${adblockSubs.count { it.enabled }} 个订阅源 · 共 $activeRulesTotal 条规则（每 24h 自动更新）"
                                },
                                color = colorScheme.onSurfaceVariantSummary,
                                fontSize = 12.sp,
                            )
                        }
                        TextButton(
                            text = if (adblockUpdating) "更新中" else "立即更新",
                            enabled = !adblockUpdating,
                            onClick = { viewModel.refreshAdblockSubscriptionsNow() },
                        )
                    }
                    adblockSubs.forEach { sub ->
                        HorizontalDivider(color = colorScheme.dividerLine, modifier = Modifier.padding(horizontal = 16.dp))
                        val metaText = when {
                            !sub.lastError.isNullOrBlank() -> "更新异常：${sub.lastError}"
                            sub.ruleCount > 0 -> "${sub.ruleCount} 条规则 · 本地缓存已就绪"
                            else -> "内置基础规则 + 待同步"
                        }
                        SuperSwitch(
                            checked = sub.enabled,
                            onCheckedChange = { viewModel.toggleAdblockSubscription(sub.id, it) },
                            title = sub.name,
                            summary = metaText,
                            rightActions = {
                                if (!sub.isBuiltin) {
                                    IconButton(
                                        onClick = { viewModel.removeAdblockSubscription(sub.id) },
                                        minWidth = 34.dp,
                                        minHeight = 34.dp,
                                    ) {
                                        Icon(
                                            imageVector = MiuixIcons.Useful.Cancel,
                                            contentDescription = "删除订阅",
                                            tint = colorScheme.onSurfaceVariantActions,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            },
                        )
                    }
                    HorizontalDivider(color = colorScheme.dividerLine, modifier = Modifier.padding(horizontal = 16.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TextField(
                            value = newSubUrl,
                            onValueChange = { newSubUrl = it },
                            label = "添加 EasyList 订阅链接（https://.../*.txt）",
                            useLabelAsPlaceholder = true,
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            text = "订阅",
                            onClick = {
                                if (newSubUrl.isNotBlank()) {
                                    viewModel.addAdblockSubscription("", newSubUrl)
                                    newSubUrl = ""
                                }
                            },
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                        )
                    }
                }
            }

            // 5. Search Engine & System Integration
            item { SmallTitle("搜索引擎与系统集成") }
            item {
                val engines = listOf(
                    "Google" to "https://www.google.com/search?q=%s",
                    "Bing" to "https://www.bing.com/search?q=%s",
                    "DuckDuckGo" to "https://duckduckgo.com/?q=%s",
                ) + customSearchEngines
                val engineIdx = engines.indexOfFirst { it.second == searchEngine }.coerceAtLeast(0)
                Card(modifier = Modifier.fillMaxWidth()) {
                    SuperDropdown(
                        items = engines.map { it.first },
                        selectedIndex = engineIdx,
                        title = "默认搜索引擎",
                        onSelectedIndexChange = { idx -> viewModel.setSearchEngine(engines[idx].second) },
                    )
                    HorizontalDivider(color = colorScheme.dividerLine, modifier = Modifier.padding(horizontal = 16.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextField(
                                value = customEngineName,
                                onValueChange = { customEngineName = it },
                                label = "名称",
                                useLabelAsPlaceholder = true,
                                singleLine = true,
                                modifier = Modifier.weight(0.35f),
                            )
                            TextField(
                                value = customEngineUrl,
                                onValueChange = { customEngineUrl = it },
                                label = "https://.../search?q=%s",
                                useLabelAsPlaceholder = true,
                                singleLine = true,
                                modifier = Modifier.weight(0.65f),
                            )
                        }
                        TextButton(
                            text = "添加自定义搜索引擎",
                            onClick = {
                                viewModel.addCustomSearchEngine(customEngineName, customEngineUrl)
                                customEngineName = ""
                                customEngineUrl = ""
                            },
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    HorizontalDivider(color = colorScheme.dividerLine, modifier = Modifier.padding(horizontal = 16.dp))
                    SuperArrow(
                        title = "设为系统默认浏览器",
                        onClick = {
                            runCatching {
                                context.startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
                            }
                        },
                    )
                }
            }
        }
    }
}

private object TopAppBarTitleColorHelper {
    @Composable
    fun defaultTitleColor() = top.yukonga.miuix.kmp.basic.BasicComponentDefaults.titleColor()
}
