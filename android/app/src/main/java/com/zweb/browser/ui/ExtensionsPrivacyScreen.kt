package com.zweb.browser.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zweb.browser.ui.components.KinoBadgePill
import com.zweb.browser.ui.components.KinoCard
import com.zweb.browser.ui.components.KinoDivider
import com.zweb.browser.ui.components.KinoIconButton
import com.zweb.browser.ui.components.KinoIcons
import com.zweb.browser.ui.components.KinoModalBottomSheet
import com.zweb.browser.ui.components.KinoSectionHeader
import com.zweb.browser.ui.components.KinoSettingRow
import com.zweb.browser.ui.components.KinoSwitch
import com.zweb.browser.ui.components.KinoTextField
import com.zweb.browser.ui.components.KinoTopBar
import com.zweb.browser.ui.components.KinoTopBarActionPill
import com.zweb.browser.ui.theme.KinoTheme

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PrivacyShieldScreen(
    viewModel: BrowserViewModel,
    onBack: () -> Unit,
) {
    val colors = KinoTheme.colors

    val privacy by viewModel.privacyConfig.collectAsState()
    val adBlockEnabled by viewModel.adBlockEnabled.collectAsState()
    val adblockSubs by viewModel.adblockSubscriptions.collectAsState()
    val adblockUpdating by viewModel.adblockUpdating.collectAsState()

    var rulesSheetOpen by remember { mutableStateOf(false) }
    var elementRulesSheetOpen by remember { mutableStateOf(false) }
    var advancedExpanded by remember { mutableStateOf(false) }

    val totalBlocked = privacy.blockedAdsCount + privacy.blockedTrackersCount + privacy.blockedPopupsCount
    val activeRulesTotal = adblockSubs.filter { it.enabled }.sumOf { it.ruleCount }
    val fingerprintOn = privacy.canvasProtection || privacy.webglProtection || privacy.audioProtection || privacy.fontHardwareProtection

    Scaffold(
        containerColor = colors.background,
        topBar = {
            KinoTopBar(
                title = "隐私护盾",
                onBack = onBack,
                actions = {
                    KinoTopBarActionPill(
                        text = if (adblockUpdating) "同步中…" else "规则同步",
                        leadingIcon = KinoIcons.Refresh,
                        containerColor = colors.primarySoft,
                        contentColor = colors.primaryDeep,
                        onClick = { viewModel.refreshAdblockSubscriptionsNow() },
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
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 1. Privacy Shield Hero Metrics Card
            item {
                KinoCard(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(18.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        KinoBadgePill(
                            text = if (adBlockEnabled) "保护中" else "已暂停",
                            containerColor = if (adBlockEnabled) colors.shieldSoft else colors.surfaceTrack,
                            contentColor = if (adBlockEnabled) colors.shield else colors.textMuted,
                            leadingDot = true,
                        )
                        Text(
                            text = "${activeRulesTotal.coerceAtLeast(adblockSubs.sumOf { it.ruleCount })} 条规则",
                            color = colors.textMuted,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = if (adBlockEnabled) "已开启隐私保护" else "隐私保护已暂停",
                        color = colors.textPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "已累计拦截 $totalBlocked 次请求",
                        color = colors.textSecondary,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                    )

                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        ShieldMetricTile(
                            label = "广告拦截",
                            value = privacy.blockedAdsCount.toString(),
                            unit = "次",
                            accent = colors.primary,
                            modifier = Modifier.weight(1f),
                        )
                        ShieldMetricTile(
                            label = "追踪器",
                            value = privacy.blockedTrackersCount.toString(),
                            unit = "项",
                            accent = colors.shield,
                            modifier = Modifier.weight(1f),
                        )
                        ShieldMetricTile(
                            label = "弹窗拦截",
                            value = privacy.blockedPopupsCount.toString(),
                            unit = "个",
                            accent = colors.mediaAccent,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            // 2. Privacy & Blocking Card
            item { KinoSectionHeader(title = "隐私与拦截") }
            item {
                KinoCard(modifier = Modifier.fillMaxWidth()) {
                    KinoSettingRow(
                        title = "广告与追踪拦截",
                        subtitle = "拦截网页广告与常见追踪脚本",
                        icon = KinoIcons.Shield,
                        iconTint = colors.shield,
                        iconBg = colors.shieldSoft,
                        checked = adBlockEnabled,
                        onCheckedChange = { viewModel.setAdBlockEnabled(it) },
                    )
                    KinoDivider()
                    KinoSettingRow(
                        title = "反指纹保护",
                        subtitle = "随机化 Canvas、WebGL 与音频等设备特征",
                        icon = KinoIcons.Fingerprint,
                        iconTint = colors.primary,
                        iconBg = colors.primarySoft,
                        checked = fingerprintOn,
                        onCheckedChange = { enabled ->
                            viewModel.updatePrivacyConfig {
                                it.copy(
                                    canvasProtection = enabled,
                                    webglProtection = enabled,
                                    audioProtection = enabled,
                                    fontHardwareProtection = enabled,
                                )
                            }
                        },
                    )
                    KinoDivider()
                    KinoSettingRow(
                        title = "弹窗与外部跳转拦截",
                        subtitle = "阻止网页自动弹窗或拉起其他应用",
                        icon = KinoIcons.Ban,
                        iconTint = colors.mediaAccent,
                        iconBg = colors.mediaAccentSoft,
                        checked = privacy.popupBlockerEnabled,
                        onCheckedChange = { viewModel.setPopupBlockerEnabled(it) },
                    )
                    KinoDivider()
                    KinoSettingRow(
                        title = "过滤规则与订阅",
                        subtitle = "已启用 ${adblockSubs.count { it.enabled }} 个订阅源 · ${privacy.customAdRules.size} 条自定义规则",
                        icon = KinoIcons.Sliders,
                        iconTint = colors.warning,
                        iconBg = colors.warningSoft,
                        showChevron = true,
                        onClick = { rulesSheetOpen = true },
                    )
                    KinoDivider()
                    val customElCount = privacy.customElementRules.values.sumOf { it.size }
                    KinoSettingRow(
                        title = "手选元素屏蔽规则",
                        subtitle = if (customElCount > 0) "已为 ${privacy.customElementRules.size} 个站点标记 $customElCount 条元素" else "可在网页快捷菜单中点选广告元素屏蔽",
                        icon = KinoIcons.ElementPicker,
                        iconTint = colors.error,
                        iconBg = colors.errorSoft,
                        valueText = "$customElCount 条",
                        showChevron = true,
                        onClick = { elementRulesSheetOpen = true },
                    )
                    KinoDivider()
                    val advancedEnabledCount = listOf(
                        privacy.webrtcGuard,
                        privacy.clearUrlsEnabled,
                        privacy.blockThirdPartyCookies,
                    ).count { it }
                    KinoSettingRow(
                        title = "更多防护",
                        subtitle = if (advancedExpanded) "收起高级开关" else "已开启 $advancedEnabledCount/3",
                        icon = KinoIcons.ShieldCheck,
                        iconTint = colors.shield,
                        iconBg = colors.shieldSoft,
                        showChevron = true,
                        onClick = { advancedExpanded = !advancedExpanded },
                    )
                    AnimatedVisibility(visible = advancedExpanded) {
                        Column {
                            KinoDivider()
                            KinoSettingRow(
                                title = "阻止第三方 Cookie",
                                subtitle = "限制跨站脚本在常规标签中写入第三方 Cookie",
                                icon = KinoIcons.Cookie,
                                iconTint = colors.mediaAccent,
                                iconBg = colors.mediaAccentSoft,
                                checked = privacy.blockThirdPartyCookies,
                                onCheckedChange = { viewModel.setBlockThirdPartyCookies(it) },
                            )
                            KinoDivider()
                            KinoSettingRow(
                                title = "WebRTC IP 保护",
                                subtitle = "防止网页通过 WebRTC 获取真实 IP",
                                icon = KinoIcons.Globe,
                                iconTint = colors.primary,
                                iconBg = colors.primarySoft,
                                checked = privacy.webrtcGuard,
                                onCheckedChange = { on -> viewModel.updatePrivacyConfig { it.copy(webrtcGuard = on) } },
                            )
                            KinoDivider()
                            KinoSettingRow(
                                title = "清理网址追踪参数",
                                subtitle = "打开网页前自动去除 UTM 等追踪参数",
                                icon = KinoIcons.LinkOff,
                                iconTint = colors.shield,
                                iconBg = colors.shieldSoft,
                                checked = privacy.clearUrlsEnabled,
                                onCheckedChange = { viewModel.setClearUrlsEnabled(it) },
                            )
                        }
                    }
                }
            }
        }
    }

    // Filter Subscriptions & Custom Rules Sheet
    if (rulesSheetOpen) {
        var newRule by remember { mutableStateOf("") }
        var newSubUrl by remember { mutableStateOf("") }
        KinoModalBottomSheet(
            onDismiss = { rulesSheetOpen = false },
            title = "过滤规则与订阅源",
        ) { _ ->
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                adblockSubs.forEach { sub ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .toggleable(
                                value = sub.enabled,
                                role = Role.Switch,
                                onValueChange = { viewModel.toggleAdblockSubscription(sub.id, it) },
                            )
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(sub.name, color = colors.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Text("${sub.ruleCount} 条规则", color = colors.textMuted, fontSize = 11.sp)
                            val err = sub.lastError?.trim()
                            if (!err.isNullOrEmpty()) {
                                Text(err, color = colors.mediaAccent, fontSize = 11.sp)
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (!sub.isBuiltin) {
                                KinoIconButton(
                                    onClick = { viewModel.removeAdblockSubscription(sub.id) },
                                    containerColor = colors.surfaceTrack,
                                    visualSize = 32.dp,
                                ) {
                                    Icon(
                                        imageVector = KinoIcons.Close,
                                        contentDescription = "删除订阅源",
                                        tint = colors.textMuted,
                                        modifier = Modifier.size(15.dp),
                                    )
                                }
                            }
                            KinoSwitch(
                                checked = sub.enabled,
                                onCheckedChange = {},
                                interactive = false,
                            )
                        }
                    }
                }
                KinoDivider(horizontalInset = 0.dp)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    KinoTextField(
                        value = newSubUrl,
                        onValueChange = { newSubUrl = it },
                        placeholder = "添加自定义订阅链接 (https://.../filters.txt)",
                        modifier = Modifier.weight(1f),
                    )
                    Surface(
                        onClick = {
                            if (newSubUrl.isNotBlank()) {
                                viewModel.addAdblockSubscription("", newSubUrl)
                                newSubUrl = ""
                            }
                        },
                        shape = CircleShape,
                        color = colors.shield,
                    ) {
                        Text(
                            text = "订阅",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        )
                    }
                }
                KinoDivider(horizontalInset = 0.dp)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    KinoTextField(
                        value = newRule,
                        onValueChange = { newRule = it },
                        placeholder = "添加自定义拦截规则 / 域名 / 关键词",
                        modifier = Modifier.weight(1f),
                    )
                    Surface(
                        onClick = {
                            if (newRule.isNotBlank()) {
                                viewModel.addCustomAdRule(newRule)
                                newRule = ""
                            }
                        },
                        shape = CircleShape,
                        color = colors.primary,
                    ) {
                        Text(
                            text = "添加",
                            color = colors.onPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        )
                    }
                }
                if (privacy.customAdRules.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        privacy.customAdRules.forEach { rule ->
                            Surface(
                                onClick = { viewModel.removeCustomAdRule(rule) },
                                shape = CircleShape,
                                color = colors.surfaceTrack,
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(rule, color = colors.textPrimary, fontSize = 12.sp)
                                    Icon(KinoIcons.Close, contentDescription = "移除", tint = colors.textMuted, modifier = Modifier.size(13.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (elementRulesSheetOpen) {
        KinoModalBottomSheet(
            onDismiss = { elementRulesSheetOpen = false },
            title = "手选元素屏蔽规则",
        ) { _ ->
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (privacy.customElementRules.isEmpty()) {
                    Text(
                        text = "暂无手选屏蔽规则。浏览网页时点击「更多 -> 工具箱 -> 手选屏蔽」即可点选要隐藏的页面元素。",
                        color = colors.textSecondary,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                    )
                } else {
                    privacy.customElementRules.forEach { (host, selectors) ->
                        KinoCard(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = host,
                                    color = colors.textPrimary,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                selectors.forEach { sel ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            text = sel,
                                            color = colors.textMuted,
                                            fontSize = 11.5.sp,
                                            fontFamily = FontFamily.Monospace,
                                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                                        )
                                        KinoIconButton(
                                            icon = KinoIcons.Close,
                                            contentDescription = "删除规则",
                                            tint = colors.error,
                                            visualSize = 28.dp,
                                            iconSize = 15.dp,
                                            onClick = { viewModel.removeCustomElementRule(host, sel) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShieldMetricTile(
    label: String,
    value: String,
    unit: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val colors = KinoTheme.colors
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surfaceSubtle)
            .padding(vertical = 12.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(label, color = colors.textSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        Text(
            text = value,
            color = accent,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
        )
        Text(unit, color = accent.copy(alpha = 0.85f), fontSize = 11.sp)
    }
}
