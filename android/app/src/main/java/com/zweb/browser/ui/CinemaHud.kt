package com.zweb.browser.ui

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.Role
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zweb.browser.model.AspectRatioMode
import com.zweb.browser.model.AudioTrackOption
import com.zweb.browser.model.QualityOption
import com.zweb.browser.model.SubtitleOption
import com.zweb.browser.ui.components.KinoSwitch
import com.zweb.browser.ui.theme.KinoCinemaColors
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// =====================================================================================
// Shared building blocks for the cinema player (fullscreen overlay + portrait layout).
// One visual language: 40dp icon buttons, 30dp chips, right-side (wide) / bottom (narrow)
// panels, white-on-glass, accent only for "selected / active".
// =====================================================================================

internal object PlayerHudColors {
    val ChipBg = Color(0x1AFFFFFF)
    val ChipBorder = Color(0x0FFFFFFF)
    val ChipText = Color(0xFFE8ECF3)
    val ActiveBg = Color(0x2E3B82FF)
    val ActiveBorder = Color(0x593B82FF)
    val ActiveText = Color(0xFF8DB6FF)
    val AccentBright = Color(0xFF3B82FF)
    val PanelBg = Color(0xF20E1016)
    val CardBg = Color(0x0BFFFFFF)
    val CardBorder = Color(0x0FFFFFFF)
    val Divider = Color(0x0FFFFFFF)
    val Dim = Color(0xFF9AA3B2)
    val Warn = Color(0xFFFFB400)
    val BatteryLow = Color(0xFFFF5A5F)
    val BatteryCharging = Color(0xFF34C77B)
}

enum class PlayerPanel { NONE, QUALITY, SPEED, SUBTITLE, AUDIO, MORE }

/** Everything the quick panels need; built by both the fullscreen overlay and the portrait screen. */
class PlayerControlsModel(
    val qualityOptions: List<QualityOption>,
    val selectedQualityId: String,
    val qualityLabel: String,
    val speed: Float,
    val longPressSpeed: Float,
    val subtitleOptions: List<SubtitleOption>,
    val selectedSubtitleUrl: String?,
    val subtitleLoadingUrl: String?,
    val subtitleFontSizeSp: Float?,
    val subtitleBgAlpha: Float?,
    val subtitleBottomFraction: Float? = null,
    val audioTrackOptions: List<AudioTrackOption> = emptyList(),
    val selectedAudioTrackId: String = "",
    val aspectMode: AspectRatioMode,
    val supportedAspects: List<AspectRatioMode>,
    val loopEnabled: Boolean,
    val skipIntroEnabled: Boolean?,
    val sleepTimerMinutes: Int,
    val kernelLabel: String,
    val switchKernelLabel: String,
    val techRows: List<Pair<String, String>>,
    val onSelectQuality: ((QualityOption) -> Unit)?,
    val onSetSpeed: (Float) -> Unit,
    val onSelectSubtitle: ((String?) -> Unit)?,
    val onSubtitleFontSize: ((Float) -> Unit)?,
    val onSubtitleBgAlpha: ((Float) -> Unit)?,
    val onSubtitleBottomFraction: ((Float) -> Unit)? = null,
    val onSelectAudioTrack: ((AudioTrackOption) -> Unit)? = null,
    val onSetAspect: (AspectRatioMode) -> Unit,
    val onSetLoop: (Boolean) -> Unit,
    val onToggleSkipIntro: (() -> Unit)?,
    val onSetSleepTimer: ((Int) -> Unit)?,
    val onDownload: (() -> Unit)?,
    val onBackgroundAudio: (() -> Unit)?,
    val onScreenshot: (() -> Unit)?,
    val onCast: () -> Unit,
    val onSwitchKernel: (() -> Unit)?,
    val onPickLocalSubtitle: (() -> Unit)? = null,
)

// ---------------------------------------------------------------- atoms

@Composable
internal fun HudIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    iconSize: Dp = 22.dp,
    glass: Boolean = false,
    tint: Color = Color.White,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .then(
                if (glass) Modifier
                    .background(KinoCinemaColors.HudGlassDark)
                    .border(1.dp, KinoCinemaColors.HudBorder, CircleShape)
                else Modifier
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = contentDescription, tint = tint, modifier = Modifier.size(iconSize))
    }
}

@Composable
internal fun HudChip(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    leadingIcon: ImageVector? = null,
    loading: Boolean = false,
) {
    Row(
        modifier = modifier
            .height(30.dp)
            .clip(CircleShape)
            .background(if (active) PlayerHudColors.ActiveBg else PlayerHudColors.ChipBg)
            .border(1.dp, if (active) PlayerHudColors.ActiveBorder else PlayerHudColors.ChipBorder, CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        val color = if (active) PlayerHudColors.ActiveText else PlayerHudColors.ChipText
        if (loading) {
            CircularProgressIndicator(color = color, strokeWidth = 1.6.dp, modifier = Modifier.size(11.dp))
        } else if (leadingIcon != null) {
            Icon(leadingIcon, contentDescription = null, tint = color, modifier = Modifier.size(15.dp))
        }
        Text(
            text = label,
            color = color,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Battery glyph + number, so it reads as "battery" at a glance (red when low, green bolt when charging). */
@Composable
internal fun BatteryIndicator(percent: Int, charging: Boolean, modifier: Modifier = Modifier) {
    val pct = percent.coerceIn(0, 100)
    val fillColor = when {
        charging -> PlayerHudColors.BatteryCharging
        pct <= 20 -> PlayerHudColors.BatteryLow
        else -> Color(0xFFDCE2EC)
    }
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Canvas(modifier = Modifier.size(width = 23.dp, height = 12.dp)) {
            val stroke = 1.2.dp.toPx()
            val bodyW = size.width - 2.dp.toPx()
            drawRoundRect(
                color = Color(0xCCDCE2EC),
                topLeft = Offset(stroke / 2, stroke / 2),
                size = Size(bodyW - stroke, size.height - stroke),
                cornerRadius = CornerRadius(2.6.dp.toPx()),
                style = Stroke(width = stroke),
            )
            val inset = 2.2.dp.toPx()
            val innerW = (bodyW - inset * 2) * (pct / 100f)
            if (innerW > 0f) {
                drawRoundRect(
                    color = fillColor,
                    topLeft = Offset(inset, inset),
                    size = Size(innerW, size.height - inset * 2),
                    cornerRadius = CornerRadius(1.4.dp.toPx()),
                )
            }
            drawRoundRect(
                color = Color(0xCCDCE2EC),
                topLeft = Offset(bodyW + 0.4.dp.toPx(), size.height * 0.32f),
                size = Size(1.6.dp.toPx(), size.height * 0.36f),
                cornerRadius = CornerRadius(0.8.dp.toPx()),
            )
        }
        if (charging) {
            Icon(Icons.Rounded.Bolt, contentDescription = "充电中", tint = PlayerHudColors.BatteryCharging, modifier = Modifier.size(12.dp))
        }
        Text("$pct", color = Color(0xFFDCE2EC), fontSize = 12.sp)
    }
}

internal data class BatteryStatus(val percent: Int, val charging: Boolean)

internal fun readBatteryStatus(context: Context): BatteryStatus = runCatching {
    val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
    val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
    val pct = if (level >= 0 && scale > 0) (level * 100) / scale else 100
    BatteryStatus(pct, status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL)
}.getOrDefault(BatteryStatus(100, false))

@Composable
internal fun PanelSectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, color = PlayerHudColors.Dim, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = modifier)
}

@Composable
internal fun PanelCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(PlayerHudColors.CardBg)
            .border(1.dp, PlayerHudColors.CardBorder, RoundedCornerShape(16.dp))
            .padding(4.dp),
    ) { content() }
}

@Composable
internal fun PanelRadioRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    meta: String? = null,
    tag: String? = null,
    tagColor: Color = PlayerHudColors.Dim,
    loading: Boolean = false,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = title,
                color = if (selected) Color.White else Color(0xFFE2E6EE),
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (!tag.isNullOrBlank()) {
                Text(
                    text = tag,
                    color = tagColor,
                    fontSize = 10.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(tagColor.copy(alpha = 0.14f))
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
            if (!meta.isNullOrBlank()) {
                Text(meta, color = PlayerHudColors.Dim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        when {
            loading -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                CircularProgressIndicator(color = PlayerHudColors.ActiveText, strokeWidth = 1.6.dp, modifier = Modifier.size(12.dp))
                Text("加载中", color = PlayerHudColors.ActiveText, fontSize = 11.sp)
            }
            selected -> Box(
                modifier = Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(PlayerHudColors.AccentBright),
                contentAlignment = Alignment.Center,
            ) {
                Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(Color.White))
            }
            else -> Box(
                modifier = Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .border(2.dp, Color(0x4DFFFFFF), CircleShape),
            )
        }
    }
}

@Composable
internal fun SegmentedPills(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(Color(0x12FFFFFF))
            .padding(3.dp),
    ) {
        options.forEachIndexed { i, label ->
            val sel = i == selectedIndex
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(30.dp)
                    .clip(CircleShape)
                    .background(if (sel) Color.White else Color.Transparent)
                    .clickable { onSelect(i) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = if (sel) Color(0xFF0E1116) else Color(0xFFAEB6C4),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
    }
}

/** Slider with a visible thumb and optional snapping. */
@Composable
internal fun KinoStepSlider(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    step: Float = 0f,
) {
    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(0.0001f)
    val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)
    val latest by rememberUpdatedState(onValueChange)
    fun valueAt(frac: Float): Float {
        val raw = valueRange.start + frac.coerceIn(0f, 1f) * span
        return if (step > 0f) {
            (valueRange.start + ((raw - valueRange.start) / step).roundToInt() * step)
                .coerceIn(valueRange.start, valueRange.endInclusive)
        } else raw
    }
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(32.dp)
            .pointerInput(valueRange, step) {
                detectTapGestures { o -> latest(valueAt(o.x / size.width.coerceAtLeast(1))) }
            }
            .pointerInput(valueRange, step) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    latest(valueAt(change.position.x / size.width.coerceAtLeast(1)))
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val thumb = 18.dp
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(CircleShape)
                .background(Color(0x4DFFFFFF)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .fillMaxHeight()
                    .background(PlayerHudColors.AccentBright),
            )
        }
        Box(
            modifier = Modifier
                .offset(x = ((maxWidth - thumb).coerceAtLeast(0.dp)) * fraction)
                .size(thumb)
                .clip(CircleShape)
                .background(Color.White)
                .border(1.5.dp, PlayerHudColors.AccentBright, CircleShape),
        )
    }
}

// ---------------------------------------------------------------- panel host

/**
 * Hosts a quick panel: slides in from the right on wide (landscape) screens and from the bottom
 * on narrow (portrait) screens. Tapping outside dismisses.
 */
@Composable
internal fun PlayerPanelHost(
    panel: PlayerPanel,
    onDismiss: () -> Unit,
    content: @Composable (PlayerPanel) -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val wide = maxWidth > maxHeight
        var lastPanel by remember { mutableStateOf(PlayerPanel.NONE) }
        if (panel != PlayerPanel.NONE) lastPanel = panel
        val open = panel != PlayerPanel.NONE

        AnimatedVisibility(visible = open, enter = fadeIn(tween(160)), exit = fadeOut(tween(160))) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0x40000000))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss,
                    ),
            )
        }
        if (wide) {
            val sheetW = (maxWidth * 0.44f).coerceIn(300.dp, 380.dp).coerceAtMost(maxWidth)
            AnimatedVisibility(
                visible = open,
                modifier = Modifier.align(Alignment.CenterEnd),
                enter = slideInHorizontally(tween(200)) { it },
                exit = slideOutHorizontally(tween(180)) { it },
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(sheetW),
                    color = PlayerHudColors.PanelBg,
                    shape = RoundedCornerShape(topStart = 22.dp, bottomStart = 22.dp),
                    border = BorderStroke(1.dp, KinoCinemaColors.HudBorder),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .statusBarsPadding()
                            .navigationBarsPadding()
                            .verticalScroll(rememberScrollState())
                            .padding(20.dp),
                    ) { content(lastPanel) }
                }
            }
        } else {
            AnimatedVisibility(
                visible = open,
                modifier = Modifier.align(Alignment.BottomCenter),
                enter = slideInVertically(tween(220)) { it },
                exit = slideOutVertically(tween(180)) { it },
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = maxHeight * 0.72f),
                    color = PlayerHudColors.PanelBg,
                    shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
                    border = BorderStroke(1.dp, KinoCinemaColors.HudBorder),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterHorizontally)
                                .size(width = 36.dp, height = 4.dp)
                                .clip(CircleShape)
                                .background(Color(0x33FFFFFF)),
                        )
                        Spacer(Modifier.height(12.dp))
                        content(lastPanel)
                    }
                }
            }
        }
    }
}

/** Renders the right panel for [panel]. */
@Composable
internal fun PlayerPanelContent(panel: PlayerPanel, model: PlayerControlsModel, onDismiss: () -> Unit) {
    when (panel) {
        PlayerPanel.QUALITY -> QualityPanel(model, onDismiss)
        PlayerPanel.SPEED -> SpeedPanel(model)
        PlayerPanel.SUBTITLE -> SubtitlePanel(model)
        PlayerPanel.AUDIO -> AudioTrackPanel(model)
        PlayerPanel.MORE -> MorePanel(model, onDismiss)
        PlayerPanel.NONE -> Unit
    }
}

@Composable
private fun PanelTitle(text: String, trailing: (@Composable () -> Unit)? = null) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        trailing?.invoke()
    }
}

// ---------------------------------------------------------------- panels

@Composable
private fun QualityPanel(model: PlayerControlsModel, onDismiss: () -> Unit) {
    PanelTitle("清晰度")
    val selectQuality = model.onSelectQuality
    if (model.qualityOptions.size <= 1 || selectQuality == null) {
        PanelCard {
            PanelRadioRow(title = model.qualityLabel, selected = true, onClick = {}, meta = "当前")
        }
        Spacer(Modifier.height(10.dp))
        Text("该视频只提供这一种清晰度", color = PlayerHudColors.Dim, fontSize = 12.sp)
        return
    }
    PanelCard {
        model.qualityOptions.forEach { q ->
            val tier = qualityTierLabel(q.width, q.height)
            val metaParts = buildList {
                if (q.width > 0 && q.height > 0) add("${q.width}×${q.height}")
                if (q.bandwidthBps > 0) add(String.format(Locale.US, "%.1f Mbps", q.bandwidthBps / 1_000_000.0))
            }
            PanelRadioRow(
                title = tier ?: normalizeQualityLabel(q.label),
                selected = q.id == model.selectedQualityId,
                meta = metaParts.joinToString(" · ").ifBlank { null },
                onClick = {
                    onDismiss()
                    if (q.id != model.selectedQualityId) selectQuality(q)
                },
            )
        }
    }
}

private val SPEED_PRESETS = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 3.0f)

@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpeedPanel(model: PlayerControlsModel) {
    PanelTitle("播放速度") {
        Text(
            text = formatSpeed(model.speed),
            color = PlayerHudColors.ActiveText,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
        )
    }
    KinoStepSlider(
        value = model.speed,
        valueRange = 0.5f..3.0f,
        step = 0.25f,
        onValueChange = { v -> if (kotlin.math.abs(v - model.speed) > 0.001f) model.onSetSpeed(v) },
    )
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        listOf("0.5", "1.0", "1.5", "2.0", "2.5", "3.0").forEach {
            Text(it, color = PlayerHudColors.Dim, fontSize = 11.sp)
        }
    }
    Spacer(Modifier.height(18.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SPEED_PRESETS.forEach { s ->
            HudChip(
                label = formatSpeed(s),
                active = kotlin.math.abs(model.speed - s) < 0.01f,
                onClick = { model.onSetSpeed(s) },
            )
        }
    }
    Spacer(Modifier.height(18.dp))
    PanelCard {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text("长按画面加速", color = Color.White, fontSize = 13.sp)
            Text(
                "按住画面临时 ${formatSpeed(model.longPressSpeed)} 播放，松手恢复（可在设置中修改）",
                color = PlayerHudColors.Dim,
                fontSize = 11.sp,
            )
        }
    }
}

@Composable
private fun SubtitlePanel(model: PlayerControlsModel) {
    PanelTitle(
        text = "字幕",
        trailing = model.onPickLocalSubtitle?.let { pickLocalSub ->
            { HudChip(label = "导入本地", onClick = pickLocalSub) }
        },
    )
    val select = model.onSelectSubtitle
    if (model.subtitleOptions.isEmpty() || select == null) {
        Text(
            "暂无检测到在线字幕",
            color = PlayerHudColors.Dim,
            fontSize = 12.sp,
        )
    } else {
        PanelCard {
            PanelRadioRow(
                title = "关闭字幕",
                selected = model.selectedSubtitleUrl == null && model.subtitleLoadingUrl == null,
                onClick = { select(null) },
            )
            model.subtitleOptions.forEach { sub ->
                PanelRadioRow(
                    title = sub.label.ifBlank { sub.lang.ifBlank { "字幕" } },
                    tag = subtitleFormatTag(sub.url),
                    selected = model.selectedSubtitleUrl == sub.url,
                    loading = model.subtitleLoadingUrl == sub.url,
                    onClick = { select(sub.url) },
                )
            }
        }
    }
    val size = model.subtitleFontSizeSp
    val onSize = model.onSubtitleFontSize
    if (size != null && onSize != null) {
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            PanelSectionLabel("字号")
            Text("${size.roundToInt()}sp", color = Color.White, fontSize = 12.sp)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("A", color = PlayerHudColors.Dim, fontSize = 11.sp)
            KinoStepSlider(
                value = size,
                valueRange = 12f..32f,
                step = 1f,
                onValueChange = onSize,
                modifier = Modifier.weight(1f),
            )
            Text("A", color = PlayerHudColors.Dim, fontSize = 17.sp)
        }
    }
    val bg = model.subtitleBgAlpha
    val onBg = model.onSubtitleBgAlpha
    if (bg != null && onBg != null) {
        Spacer(Modifier.height(10.dp))
        PanelSectionLabel("背景")
        Spacer(Modifier.height(6.dp))
        val levels = listOf(0f, 0.45f, 0.85f)
        val idx = levels.indices.minByOrNull { kotlin.math.abs(levels[it] - bg) } ?: 1
        SegmentedPills(listOf("无", "半透明", "不透明"), idx, onSelect = { onBg(levels[it]) })
    }
    val bottomPos = model.subtitleBottomFraction
    val onBottomPos = model.onSubtitleBottomFraction
    if (bottomPos != null && onBottomPos != null) {
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            PanelSectionLabel("位置（距底部）")
            Text("${(bottomPos * 100).roundToInt()}%", color = Color.White, fontSize = 12.sp)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("低", color = PlayerHudColors.Dim, fontSize = 11.sp)
            KinoStepSlider(
                value = bottomPos,
                valueRange = 0.05f..0.35f,
                step = 0.01f,
                onValueChange = onBottomPos,
                modifier = Modifier.weight(1f),
            )
            Text("高", color = PlayerHudColors.Dim, fontSize = 11.sp)
        }
    }
}

@Composable
private fun AudioTrackPanel(model: PlayerControlsModel) {
    PanelTitle("音轨")
    val select = model.onSelectAudioTrack
    if (model.audioTrackOptions.isEmpty() || select == null) {
        Text("当前视频仅有一条默认音轨", color = PlayerHudColors.Dim, fontSize = 12.sp)
        return
    }
    PanelCard {
        model.audioTrackOptions.forEach { track ->
            PanelRadioRow(
                title = track.label,
                meta = track.meta.ifBlank { null },
                selected = track.id == model.selectedAudioTrackId,
                onClick = { select(track) },
            )
        }
    }
}

@Composable
private fun MorePanel(model: PlayerControlsModel, onDismiss: () -> Unit) {
    PanelTitle("更多")
    // Tools grid
    val tools = buildList<Triple<ImageVector, String, () -> Unit>> {
        model.onDownload?.let { add(Triple(Icons.Rounded.Download, "离线下载", it)) }
        model.onBackgroundAudio?.let { add(Triple(Icons.Rounded.Headphones, "后台听音", it)) }
        model.onScreenshot?.let { add(Triple(Icons.Rounded.CameraAlt, "截图", it)) }
        add(Triple(Icons.Rounded.Cast, "投屏", model.onCast))
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        tools.forEach { (icon, label, action) ->
            ToolTile(icon, label, Modifier.weight(1f)) {
                onDismiss()
                action()
            }
        }
        repeat((4 - tools.size).coerceAtLeast(0)) { Spacer(Modifier.weight(1f)) }
    }

    Spacer(Modifier.height(18.dp))
    PanelSectionLabel("画面比例")
    Spacer(Modifier.height(8.dp))
    SegmentedPills(
        options = model.supportedAspects.map { it.label },
        selectedIndex = model.supportedAspects.indexOf(model.aspectMode).coerceAtLeast(0),
        onSelect = { model.onSetAspect(model.supportedAspects[it]) },
    )

    Spacer(Modifier.height(18.dp))
    PanelCard {
        SwitchRow("循环播放", null, model.loopEnabled) { model.onSetLoop(!model.loopEnabled) }
        val skip = model.skipIntroEnabled
        val onSkip = model.onToggleSkipIntro
        if (skip != null && onSkip != null) {
            RowDivider()
            SwitchRow("跳过片头", "开启后从 90 秒处开始", skip, onSkip)
        }
        val onSleep = model.onSetSleepTimer
        if (onSleep != null) {
            RowDivider()
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                Text("睡眠定时", color = Color.White, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                val opts = listOf(0, 15, 30, 60)
                SegmentedPills(
                    options = listOf("关", "15分", "30分", "60分"),
                    selectedIndex = opts.indexOf(model.sleepTimerMinutes).coerceAtLeast(0),
                    onSelect = { onSleep(opts[it]) },
                )
            }
        }
    }

    Spacer(Modifier.height(14.dp))
    PanelCard {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("播放内核", color = Color.White, fontSize = 13.sp)
                Text("当前：${model.kernelLabel}", color = PlayerHudColors.Dim, fontSize = 11.sp)
            }
            val sw = model.onSwitchKernel
            if (sw != null) {
                HudChip(label = model.switchKernelLabel, onClick = {
                    onDismiss()
                    sw()
                })
            }
        }
    }

    if (model.techRows.isNotEmpty()) {
        Spacer(Modifier.height(14.dp))
        var expanded by remember { mutableStateOf(false) }
        PanelCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 12.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("视频信息", color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
                Icon(
                    imageVector = if (expanded) Icons.Rounded.KeyboardArrowDown else Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = PlayerHudColors.Dim,
                    modifier = Modifier.size(18.dp),
                )
            }
            if (expanded) {
                Column(
                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    model.techRows.forEach { (k, v) ->
                        Row {
                            Text(k, color = PlayerHudColors.Dim, fontSize = 12.sp, modifier = Modifier.width(76.dp))
                            Text(v, color = Color.White, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ToolTile(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(PlayerHudColors.CardBg)
            .border(1.dp, PlayerHudColors.CardBorder, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(21.dp))
        Text(label, color = Color(0xFFDCE2EC), fontSize = 11.sp, maxLines = 1)
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String?, checked: Boolean, onToggle: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .toggleable(value = checked, role = Role.Switch, onValueChange = { onToggle() })
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 13.sp)
            if (!subtitle.isNullOrBlank()) Text(subtitle, color = PlayerHudColors.Dim, fontSize = 11.sp)
        }
        KinoSwitch(checked = checked, onCheckedChange = {}, interactive = false)
    }
}

@Composable
private fun RowDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .height(1.dp)
            .background(PlayerHudColors.Divider),
    )
}

// ---------------------------------------------------------------- helpers

internal fun formatSpeed(speed: Float): String {
    val s = String.format(Locale.US, "%.2f", speed).trimEnd('0').let { if (it.endsWith('.')) it + "0" else it }
    return "${s}x"
}

internal fun subtitleFormatTag(url: String): String? {
    val path = url.substringBefore('?').substringBefore('#').lowercase(Locale.US)
    return when {
        path.endsWith(".vtt") || path.endsWith(".webvtt") -> "VTT"
        path.endsWith(".srt") -> "SRT"
        path.endsWith(".ass") || path.endsWith(".ssa") -> "ASS"
        path.endsWith(".m3u8") -> "HLS"
        path.endsWith(".ttml") || path.endsWith(".dfxp") || path.endsWith(".xml") -> "TTML"
        else -> null
    }
}

/** Quality tier from the real pixel size; uses both sides so 854×363 / 1920×800 / portrait videos map correctly. */
internal fun qualityTierLabel(width: Int, height: Int): String? {
    if (width <= 0 || height <= 0) return null
    val short = min(width, height)
    val long = max(width, height)
    val byShort = when {
        short >= 2160 -> 4
        short >= 1440 -> 3
        short >= 1080 -> 2
        short >= 720 -> 1
        short >= 480 -> 0
        short >= 360 -> -1
        else -> -2
    }
    val byLong = when {
        long >= 3840 -> 4
        long >= 2560 -> 3
        long >= 1920 -> 2
        long >= 1280 -> 1
        long >= 854 -> 0
        long >= 640 -> -1
        else -> -2
    }
    return when (max(byShort, byLong)) {
        4 -> "4K"
        3 -> "2K"
        2 -> "1080P"
        1 -> "720P"
        0 -> "480P"
        -1 -> "360P"
        else -> "${short}P"
    }
}

internal fun normalizeQualityLabel(label: String): String {
    val t = label.trim()
    if (t.isEmpty() || t in setOf("默认", "默认画质", "高清", "default")) return "自动"
    return Regex("(\\d{3,4})p\\b", RegexOption.IGNORE_CASE).replace(t) { "${it.groupValues[1]}P" }
}

private val TITLE_SEPARATOR_RE = Regex("\\s*[-_|｜—–]+\\s*")
private val TITLE_JUNK_RE = Regex("(免费|在线|观看|播放|高清|全集|视频网|影院|影视|电影网|电视剧网|网站|官网|首页|蓝光|无删减|手机版|迅雷|下载)")
private val TITLE_BRACKET_JUNK_RE = Regex("[【\\[(（][^】\\])）]*(免费|在线|观看|高清|全集)[^】\\])）]*[】\\])）]")

/** Strips site suffixes such as "-免费在线观看-XX影院" so the actual video name fits. */
internal fun cleanPlayerTitle(raw: String): String {
    var t = raw.trim()
    if (t.isEmpty()) return t
    t = TITLE_BRACKET_JUNK_RE.replace(t, "").trim()
    for (m in TITLE_SEPARATOR_RE.findAll(t)) {
        if (m.range.first <= 0) continue
        val after = t.substring(m.range.last + 1)
        val segment = TITLE_SEPARATOR_RE.find(after)?.let { after.substring(0, it.range.first) } ?: after
        if (TITLE_JUNK_RE.containsMatchIn(segment)) {
            val head = t.substring(0, m.range.first).trim()
            if (head.length >= 2) return head
        }
    }
    return t.ifBlank { raw.trim() }
}

internal fun hostOf(url: String): String =
    runCatching { android.net.Uri.parse(url).host.orEmpty().removePrefix("www.") }.getOrDefault("")
