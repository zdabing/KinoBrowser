package com.zweb.browser.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zweb.browser.BuildConfig
import com.zweb.browser.model.AppUpdateInfo
import com.zweb.browser.model.AppUpdateUiState
import com.zweb.browser.ui.components.KinoBadgePill
import com.zweb.browser.ui.components.KinoCard
import com.zweb.browser.ui.components.KinoIcons
import com.zweb.browser.ui.components.KinoLinearProgressBar
import com.zweb.browser.ui.components.KinoModalBottomSheet
import com.zweb.browser.ui.components.KinoPrimaryPillButton
import com.zweb.browser.ui.theme.KinoTheme
import com.zweb.browser.update.AppUpdateManager
import java.io.File

@Composable
fun AppUpdateBottomSheet(
    state: AppUpdateUiState,
    onDismiss: () -> Unit,
    onStartDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onInstallApk: (File) -> Unit,
    onSkipVersion: (String) -> Unit,
    onRetryCheck: () -> Unit,
    onOpenReleasePage: (String) -> Unit,
) {
    val colors = KinoTheme.colors
    val info: AppUpdateInfo? = when (state) {
        is AppUpdateUiState.Available -> state.info
        is AppUpdateUiState.Downloading -> state.info
        is AppUpdateUiState.Verifying -> state.info
        is AppUpdateUiState.ReadyToInstall -> state.info
        is AppUpdateUiState.Error -> state.info
        else -> null
    }

    val title = when (state) {
        is AppUpdateUiState.ReadyToInstall -> "新版本已准备就绪"
        is AppUpdateUiState.Downloading -> "正在下载更新"
        is AppUpdateUiState.Verifying -> "正在校验安装包"
        is AppUpdateUiState.Error -> if (info == null) "检查更新失败" else "更新下载失败"
        else -> "发现新版本"
    }

    KinoModalBottomSheet(
        onDismiss = onDismiss,
        title = title,
        subtitle = info?.let { "v${BuildConfig.VERSION_NAME} → v${it.versionName}" },
    ) { _ ->
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (info != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    KinoBadgePill(
                        text = info.tag.ifBlank { "v${info.versionName}" },
                        containerColor = colors.primarySoft,
                        contentColor = colors.primaryDeep,
                        leadingDot = true,
                    )
                    if (info.sizeBytes > 0L) {
                        KinoBadgePill(
                            text = AppUpdateManager.formatFileSize(info.sizeBytes),
                            containerColor = colors.surfaceSubtle,
                            contentColor = colors.textSecondary,
                        )
                    }
                    if (info.signingMode == "debug") {
                        KinoBadgePill(
                            text = "Debug 签名",
                            containerColor = colors.warningSoft,
                            contentColor = colors.warning,
                        )
                    }
                }

                KinoCard(
                    modifier = Modifier.fillMaxWidth(),
                    containerColor = colors.surfaceSubtle,
                    contentPadding = PaddingValues(14.dp),
                ) {
                    Text(
                        text = "更新内容",
                        color = colors.textSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        Text(
                            text = info.changelog.ifBlank { "暂无更新说明" },
                            color = colors.textPrimary,
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                        )
                    }
                }
            }

            when (state) {
                is AppUpdateUiState.Available -> {
                    KinoPrimaryPillButton(
                        text = if (state.info.sizeBytes > 0L) {
                            "立即下载更新 (${AppUpdateManager.formatFileSize(state.info.sizeBytes)})"
                        } else {
                            "立即下载更新"
                        },
                        leadingIcon = KinoIcons.Download,
                        onClick = onStartDownload,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SecondarySheetButton(
                            text = "忽略此版本",
                            onClick = { onSkipVersion(state.info.versionName) },
                            modifier = Modifier.weight(1f),
                        )
                        SecondarySheetButton(
                            text = "稍后提醒",
                            onClick = onDismiss,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                is AppUpdateUiState.Downloading -> {
                    val total = state.totalBytes
                    val hasTotal = total > 0L
                    val fraction = if (hasTotal) {
                        (state.downloadedBytes.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    KinoCard(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(14.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (hasTotal) {
                                    "${(fraction * 100).toInt()}%"
                                } else {
                                    "正在下载…"
                                },
                                color = colors.textPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = if (hasTotal) {
                                    "${AppUpdateManager.formatFileSize(state.downloadedBytes)} / ${AppUpdateManager.formatFileSize(total)}"
                                } else {
                                    AppUpdateManager.formatFileSize(state.downloadedBytes)
                                },
                                color = colors.textMuted,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        KinoLinearProgressBar(
                            progress = if (hasTotal) fraction else null,
                            color = colors.primary,
                            trackColor = colors.surfaceTrack,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SecondarySheetButton(
                            text = "取消下载",
                            onClick = onCancelDownload,
                            modifier = Modifier.weight(1f),
                        )
                        SecondarySheetButton(
                            text = "后台下载",
                            onClick = onDismiss,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                is AppUpdateUiState.Verifying -> {
                    KinoCard(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(14.dp),
                    ) {
                        Text(
                            text = "正在校验安装包…",
                            color = colors.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        KinoLinearProgressBar(
                            progress = null,
                            color = colors.primary,
                            trackColor = colors.surfaceTrack,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp),
                        )
                    }
                }

                is AppUpdateUiState.ReadyToInstall -> {
                    if (!state.signatureWarning.isNullOrBlank()) {
                        KinoCard(
                            modifier = Modifier.fillMaxWidth(),
                            containerColor = colors.warningSoft,
                            borderColor = colors.warning.copy(alpha = 0.35f),
                            contentPadding = PaddingValues(12.dp),
                        ) {
                            Text(
                                text = state.signatureWarning,
                                color = colors.warning,
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp,
                            )
                        }
                    }
                    KinoPrimaryPillButton(
                        text = "立即安装",
                        leadingIcon = KinoIcons.SystemUpdate,
                        onClick = { onInstallApk(state.apkFile) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    SecondarySheetButton(
                        text = "稍后安装",
                        onClick = onDismiss,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                is AppUpdateUiState.Error -> {
                    KinoCard(
                        modifier = Modifier.fillMaxWidth(),
                        containerColor = colors.errorSoft,
                        borderColor = colors.error.copy(alpha = 0.35f),
                        contentPadding = PaddingValues(12.dp),
                    ) {
                        Text(
                            text = state.message,
                            color = colors.error,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                        )
                    }
                    KinoPrimaryPillButton(
                        text = "重试",
                        leadingIcon = KinoIcons.Refresh,
                        onClick = { if (state.info != null) onStartDownload() else onRetryCheck() },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    val releaseUrl = state.info?.releaseUrl
                        ?: "https://github.com/${AppUpdateManager.GITHUB_REPO}/releases/latest"
                    SecondarySheetButton(
                        text = "在浏览器查看 Release",
                        onClick = { onOpenReleasePage(releaseUrl) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                else -> Unit
            }
        }
    }
}

@Composable
private fun SecondarySheetButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = KinoTheme.colors
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = colors.surfaceTrack,
        border = BorderStroke(1.dp, colors.borderHairline),
        modifier = modifier,
    ) {
        Box(
            modifier = Modifier.padding(vertical = 12.dp, horizontal = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text,
                color = colors.textPrimary,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}
