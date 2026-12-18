package com.zweb.browser.ui

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zweb.browser.ui.components.KinoBadgePill
import com.zweb.browser.ui.components.KinoBrandIcon
import com.zweb.browser.ui.components.KinoCard
import com.zweb.browser.ui.components.KinoIcons
import com.zweb.browser.ui.components.KinoPrimaryPillButton
import com.zweb.browser.ui.components.KinoSwitch
import com.zweb.browser.ui.theme.KinoTheme

@Composable
fun OnboardingScreen(
    onComplete: (enablePrivacyShield: Boolean) -> Unit,
    onImportBookmarksHtml: (String) -> Int,
) {
    val context = LocalContext.current
    val colors = KinoTheme.colors
    var shieldEnabled by remember { mutableStateOf(true) }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val html = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
                val imported = onImportBookmarksHtml(html)
                Toast.makeText(context, "已导入 $imported 条书签", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(context, "书签导入失败", Toast.LENGTH_SHORT).show()
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // Top Safe-Area Skip Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                onClick = { onComplete(shieldEnabled) },
                shape = CircleShape,
                color = colors.surfaceTrack,
            ) {
                Text(
                    text = "跳过",
                    color = colors.textSecondary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                )
            }
        }

        // Scrollable Core Content
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(modifier = Modifier.height(8.dp))

            // Brand Squircle Emblem with Active Dot
            Box(contentAlignment = Alignment.Center) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(colors.primarySoft),
                    contentAlignment = Alignment.Center,
                ) {
                    KinoBrandIcon(size = 44.dp, cornerRadius = 13.dp)
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 2.dp, y = (-2).dp)
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(colors.shield),
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = "纯净浏览，影院随行",
                color = colors.textPrimary,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.5).sp,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "轻快、干净的影音与隐私浏览器",
                color = colors.textSecondary,
                fontSize = 13.5.sp,
                lineHeight = 19.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 16.dp),
            )

            Spacer(modifier = Modifier.height(16.dp))

            // 3 Feature Value Cards
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OnboardingFeatureCard(
                    icon = KinoIcons.Shield,
                    iconTint = colors.primary,
                    iconBg = colors.primarySoft,
                    title = "隐私护盾",
                    badge = "去广告",
                    badgeBg = colors.shieldSoft,
                    badgeColor = colors.shield,
                    description = "内置广告拦截与防追踪，减少弹窗和跳转干扰。",
                )
                OnboardingFeatureCard(
                    icon = KinoIcons.SmartDisplay,
                    iconTint = colors.mediaAccent,
                    iconBg = colors.mediaAccentSoft,
                    title = "网页视频与影院",
                    badge = "离线",
                    badgeBg = colors.mediaAccentSoft,
                    badgeColor = colors.mediaAccent,
                    description = "支持网页视频离线缓存与手势影院播放。",
                )
                OnboardingFeatureCard(
                    icon = KinoIcons.Bolt,
                    iconTint = colors.warning,
                    iconBg = colors.warningSoft,
                    title = "单手浏览",
                    badge = "多标签",
                    badgeBg = colors.primarySoft,
                    badgeColor = colors.primaryDeep,
                    description = "支持单手底栏、多标签切换与书签管理。",
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Opt-In Privacy Toggle Strip
            KinoCard(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(0.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(
                            value = shieldEnabled,
                            role = Role.Switch,
                            onValueChange = { shieldEnabled = it },
                        )
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.shieldSoft),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = KinoIcons.ShieldCheck,
                            contentDescription = null,
                            tint = colors.shield,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Text(
                        text = "默认开启广告拦截与防追踪",
                        color = colors.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    KinoSwitch(
                        checked = shieldEnabled,
                        onCheckedChange = {},
                        interactive = false,
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }

        // Bottom Thumb-Reach Action Dock
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            KinoPrimaryPillButton(
                text = "开始使用 KinoBrowser",
                trailingIcon = KinoIcons.ArrowForward,
                onClick = { onComplete(shieldEnabled) },
                modifier = Modifier.fillMaxWidth(),
            )

            Text(
                text = "导入其他浏览器书签",
                color = colors.textSecondary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { importLauncher.launch(arrayOf("text/html", "*/*")) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun OnboardingFeatureCard(
    icon: ImageVector,
    iconTint: Color,
    iconBg: Color,
    title: String,
    badge: String,
    badgeBg: Color,
    badgeColor: Color,
    description: String,
) {
    val colors = KinoTheme.colors
    KinoCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(iconBg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(22.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = title,
                        color = colors.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    KinoBadgePill(
                        text = badge,
                        containerColor = badgeBg,
                        contentColor = badgeColor,
                    )
                }
                Text(
                    text = description,
                    color = colors.textSecondary,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
