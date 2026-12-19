package com.zweb.browser.ui

import android.app.Activity
import android.content.Context
import android.media.AudioManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.zweb.browser.model.AspectRatioMode
import com.zweb.browser.model.AudioTrackOption
import com.zweb.browser.model.GestureOverlayState
import com.zweb.browser.model.QualityOption
import com.zweb.browser.model.SubtitleOption
import com.zweb.browser.player.DlnaDevice
import com.zweb.browser.player.PlaybackProgressState
import com.zweb.browser.ui.theme.KinoCinemaColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Single fullscreen / PiP cinema HUD shared by:
 * 1) the web `<video>` takeover (`SeamlessFullscreenHost`, transparent over the WebView), and
 * 2) the native Media3 player (`CinemaPlayerScreen` in landscape / fullscreen).
 *
 * Layout: top bar (back · scrolling title + source line · clock · battery · cast · PiP · more),
 * left-middle lock, right-middle screenshot, frosted center play/pause (no ±10s buttons — double-tap
 * the left/right half instead), bottom progress + one row of uniform chips. Quick panels slide in
 * from the right (landscape) or from the bottom (portrait fullscreen for vertical videos).
 */
@kotlin.OptIn(ExperimentalFoundationApi::class)
@Composable
fun UnifiedCinemaFullscreenOverlay(
    title: String,
    modeBadgeText: String,
    playing: Boolean,
    isBuffering: Boolean,
    errorMessage: String? = null,
    toastMessage: String? = null,
    positionMs: Long = 0L,
    bufferedMs: Long = 0L,
    durationMs: Long = 0L,
    liveBytesPerSec: Long = 0L,
    progressFlow: StateFlow<PlaybackProgressState>? = null,
    resolutionText: String,
    qualityLabel: String,
    playbackRate: Float,
    aspectMode: AspectRatioMode,
    supportedAspects: List<AspectRatioMode> = listOf(AspectRatioMode.FIT, AspectRatioMode.FILL, AspectRatioMode.STRETCH),
    loopEnabled: Boolean,
    sleepTimerMinutes: Int,
    swipeGestureEnabled: Boolean,
    longPressSpeed: Float,
    isInPipMode: Boolean = false,
    qualityOptions: List<QualityOption> = emptyList(),
    selectedQualityId: String = "",
    subtitleOptions: List<SubtitleOption> = emptyList(),
    selectedSubtitleUrl: String? = null,
    subtitleLoadingUrl: String? = null,
    subtitleFontSizeSp: Float? = null,
    dlnaDevices: List<DlnaDevice> = emptyList(),
    isScanningDlna: Boolean = false,
    techLines: List<String> = emptyList(),
    onBack: () -> Unit,
    onExitFullscreenToQueue: (() -> Unit)? = null,
    onTogglePlay: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSeekBy: (Long) -> Unit,
    onSetSpeed: (Float) -> Unit,
    onSetAspect: (AspectRatioMode) -> Unit,
    onSetLoop: (Boolean) -> Unit,
    onSelectQuality: ((QualityOption) -> Unit)? = null,
    onSelectSubtitle: ((String?) -> Unit)? = null,
    onChangeSubtitleFontSize: ((Float) -> Unit)? = null,
    onSetSleepTimer: ((Int) -> Unit)? = null,
    onDownload: (() -> Unit)? = null,
    onBackgroundAudio: (() -> Unit)? = null,
    onRequestPip: () -> Unit,
    onCaptureScreenshot: (() -> Unit)? = null,
    onScanDlna: () -> Unit,
    onCastDlna: (DlnaDevice) -> Unit,
    onSwitchNativeDecoder: (() -> Unit)? = null,
    onRetryError: (() -> Unit)? = null,
    videoBackgroundContent: (@Composable () -> Unit)? = null,
    // ---- redesign additions
    sourceLine: String = "",
    subtitleBgAlpha: Float? = null,
    onChangeSubtitleBgAlpha: ((Float) -> Unit)? = null,
    subtitleBottomFraction: Float? = null,
    onChangeSubtitleBottomFraction: ((Float) -> Unit)? = null,
    skipIntroEnabled: Boolean? = null,
    onToggleSkipIntro: (() -> Unit)? = null,
    kernelLabel: String = modeBadgeText,
    switchKernelLabel: String = "切换为原生硬解",
    onNextSource: (() -> Unit)? = null,
    overlaySubtitleLines: List<String> = emptyList(),
    initialHudDelayMs: Long = 0L,
    overrideCutoutStart: Dp? = null,
    onPickLocalSubtitle: (() -> Unit)? = null,
    audioTrackOptions: List<AudioTrackOption> = emptyList(),
    selectedAudioTrackId: String = "",
    onSelectAudioTrack: ((AudioTrackOption) -> Unit)? = null,
) {
    val context = LocalContext.current
    val activity = context as? Activity

    var hudVisible by remember { mutableStateOf(initialHudDelayMs <= 0L) }
    var userToggledHud by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (initialHudDelayMs > 0L) {
            delay(initialHudDelayMs)
            if (!userToggledHud) hudVisible = true
        }
    }
    var isLocked by remember { mutableStateOf(false) }
    var lockRevealTick by remember { mutableIntStateOf(0) }
    var panel by remember { mutableStateOf(PlayerPanel.NONE) }
    var showDlnaSheet by remember { mutableStateOf(false) }
    var localAspectMode by remember(aspectMode) { mutableStateOf(aspectMode) }
    var localLoopEnabled by remember(loopEnabled) { mutableStateOf(loopEnabled) }
    var selectedSpeed by remember { mutableFloatStateOf(playbackRate.coerceIn(0.25f, 4.0f)) }
    var speedBeforeBoost by remember { mutableFloatStateOf(1.0f) }
    var gestureOverlay by remember { mutableStateOf<GestureOverlayState>(GestureOverlayState.Hidden) }
    var localToast by remember { mutableStateOf<String?>(null) }
    var seekFlash by remember { mutableIntStateOf(0) } // -1 rewind, +1 forward
    var seekFlashDir by remember { mutableIntStateOf(1) }
    var seekFlashTick by remember { mutableIntStateOf(0) }

    val audioManager = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    var brightnessFraction by remember { mutableFloatStateOf(0.6f) }
    var volumeFraction by remember { mutableFloatStateOf(0.5f) }
    LaunchedEffect(Unit) {
        volumeFraction = withContext(Dispatchers.IO) {
            audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() /
                audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        }
    }
    var dragSeekTargetMs by remember { mutableLongStateOf(0L) }
    var isDraggingSeek by remember { mutableStateOf(false) }
    var battery by remember { mutableStateOf(BatteryStatus(100, false)) }
    var clock by remember { mutableStateOf(currentClock()) }

    val latestPosMs by rememberUpdatedState(positionMs)
    val latestDurMs by rememberUpdatedState(durationMs)
    val latestLocked by rememberUpdatedState(isLocked)
    val latestPanelOpen by rememberUpdatedState(panel != PlayerPanel.NONE || showDlnaSheet)
    val latestSpeed by rememberUpdatedState(selectedSpeed)

    LaunchedEffect(playbackRate) {
        if (gestureOverlay !is GestureOverlayState.SpeedBoost) {
            selectedSpeed = playbackRate.coerceIn(0.25f, 4.0f)
        }
    }
    LaunchedEffect(localToast) {
        if (localToast != null) {
            delay(1800L)
            localToast = null
        }
    }
    LaunchedEffect(seekFlashTick) {
        if (seekFlash != 0) {
            delay(650L)
            seekFlash = 0
        }
    }
    LaunchedEffect(hudVisible, playing, isLocked, panel, showDlnaSheet, isDraggingSeek) {
        if (hudVisible && playing && !isLocked && panel == PlayerPanel.NONE && !showDlnaSheet && !isDraggingSeek) {
            delay(4000L)
            hudVisible = false
        }
    }
    LaunchedEffect(lockRevealTick, isLocked) {
        if (isLocked && hudVisible) {
            delay(2500L)
            hudVisible = false
        }
    }
    LaunchedEffect(hudVisible) {
        while (hudVisible) {
            battery = withContext(Dispatchers.IO) { readBatteryStatus(context) }
            clock = currentClock()
            delay(30_000L)
        }
    }
    BackHandler(enabled = panel != PlayerPanel.NONE || showDlnaSheet) {
        when {
            showDlnaSheet -> showDlnaSheet = false
            else -> panel = PlayerPanel.NONE
        }
    }

    val isSpeedBoosting = gestureOverlay is GestureOverlayState.SpeedBoost
    val effectiveHudVisible = hudVisible && !isSpeedBoosting && !isInPipMode
    val panelOpen = panel != PlayerPanel.NONE || showDlnaSheet
    val chromeVisible = effectiveHudVisible && !isLocked && !panelOpen
    val shownToast = toastMessage ?: localToast
    val displayTitle = remember(title) { cleanPlayerTitle(title).ifBlank { "影院播放" } }
    val secondLine = sourceLine.ifBlank { modeBadgeText }
    val activeQuality = resolveDisplayQualityLabel(qualityLabel, resolutionText)
    val selectedSub = subtitleOptions.firstOrNull { it.url == selectedSubtitleUrl }

    val openCast = {
        onScanDlna()
        showDlnaSheet = true
    }
    val model = remember(
        qualityOptions,
        selectedQualityId,
        activeQuality,
        selectedSpeed,
        longPressSpeed,
        subtitleOptions,
        selectedSubtitleUrl,
        subtitleLoadingUrl,
        subtitleFontSizeSp,
        subtitleBgAlpha,
        subtitleBottomFraction,
        localAspectMode,
        supportedAspects,
        localLoopEnabled,
        skipIntroEnabled,
        sleepTimerMinutes,
        kernelLabel,
        switchKernelLabel,
        techLines,
        audioTrackOptions,
        selectedAudioTrackId,
    ) {
        PlayerControlsModel(
            qualityOptions = qualityOptions,
            selectedQualityId = selectedQualityId,
            qualityLabel = activeQuality,
            speed = selectedSpeed,
            longPressSpeed = longPressSpeed,
            subtitleOptions = subtitleOptions,
            selectedSubtitleUrl = selectedSubtitleUrl,
            subtitleLoadingUrl = subtitleLoadingUrl,
            subtitleFontSizeSp = subtitleFontSizeSp,
            subtitleBgAlpha = subtitleBgAlpha,
            subtitleBottomFraction = subtitleBottomFraction,
            audioTrackOptions = audioTrackOptions,
            selectedAudioTrackId = selectedAudioTrackId,
            aspectMode = localAspectMode,
            supportedAspects = supportedAspects,
            loopEnabled = localLoopEnabled,
            skipIntroEnabled = skipIntroEnabled,
            sleepTimerMinutes = sleepTimerMinutes,
            kernelLabel = kernelLabel.ifBlank { "原生播放" },
            switchKernelLabel = switchKernelLabel,
            techRows = techLines.mapNotNull { line ->
                val idx = line.indexOfFirst { it == '：' || it == ':' }
                if (idx <= 0) null else line.substring(0, idx).trim() to line.substring(idx + 1).trim()
            }.filter { it.second.isNotBlank() && it.second != "—" },
            onSelectQuality = onSelectQuality,
            onSetSpeed = { s ->
                selectedSpeed = s
                onSetSpeed(s)
            },
            onSelectSubtitle = onSelectSubtitle,
            onSubtitleFontSize = onChangeSubtitleFontSize,
            onSubtitleBgAlpha = onChangeSubtitleBgAlpha,
            onSubtitleBottomFraction = onChangeSubtitleBottomFraction,
            onSetAspect = { m ->
                localAspectMode = m
                onSetAspect(m)
            },
            onSetLoop = { on ->
                localLoopEnabled = on
                onSetLoop(on)
            },
            onToggleSkipIntro = onToggleSkipIntro,
            onSetSleepTimer = onSetSleepTimer?.let { cb ->
                { mins: Int ->
                    cb(mins)
                    localToast = if (mins > 0) "睡眠定时：${mins}分钟" else "睡眠定时：关闭"
                }
            },
            onDownload = onDownload?.let { cb ->
                {
                    panel = PlayerPanel.NONE
                    chromeVisible = false
                    cb()
                }
            },
            onBackgroundAudio = onBackgroundAudio,
            onScreenshot = onCaptureScreenshot,
            onCast = openCast,
            onSwitchKernel = onSwitchNativeDecoder,
            onPickLocalSubtitle = onPickLocalSubtitle,
            onSelectAudioTrack = onSelectAudioTrack,
        )
    }

    Box(modifier = Modifier.fillMaxSize()) {
        videoBackgroundContent?.invoke()

        // Non-blocking external subtitle overlay (used in WebView seamless fullscreen)
        if (overlaySubtitleLines.isNotEmpty()) {
            val fontSizeSp = subtitleFontSizeSp ?: 18f
            val bgAlpha = (subtitleBgAlpha ?: 0f).coerceIn(0f, 1f)
            val bottomFrac = (subtitleBottomFraction ?: 0.06f).coerceIn(0.05f, 0.35f)
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val bottomPad = maxHeight * bottomFrac
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(start = 24.dp, end = 24.dp, bottom = bottomPad)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0xFF090A0D).copy(alpha = bgAlpha))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = overlaySubtitleLines.joinToString("\n"),
                        color = Color.White,
                        fontSize = fontSizeSp.sp,
                        lineHeight = (fontSizeSp * 1.32f).sp,
                        textAlign = TextAlign.Center,
                        style = TextStyle(
                            shadow = Shadow(
                                color = Color.Black,
                                offset = Offset(1f, 2f),
                                blurRadius = 3f,
                            ),
                        ),
                    )
                }
            }
        }

        // ------------------------------------------------ gesture surface
        if (!isInPipMode) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(longPressSpeed) {
                        detectTapGestures(
                            onTap = {
                                if (latestPanelOpen) {
                                    panel = PlayerPanel.NONE
                                } else {
                                    userToggledHud = true
                                    hudVisible = !hudVisible
                                    if (latestLocked && hudVisible) lockRevealTick++
                                }
                            },
                            onDoubleTap = { offset ->
                                if (latestLocked || latestPanelOpen) return@detectTapGestures
                                when {
                                    offset.x < size.width * 0.35f -> {
                                        onSeekBy(-10_000L)
                                        seekFlash = -1
                                        seekFlashDir = -1
                                        seekFlashTick++
                                    }
                                    offset.x > size.width * 0.65f -> {
                                        onSeekBy(10_000L)
                                        seekFlash = 1
                                        seekFlashDir = 1
                                        seekFlashTick++
                                    }
                                    else -> onTogglePlay()
                                }
                            },
                            onLongPress = {
                                if (!latestLocked && !latestPanelOpen) {
                                    speedBeforeBoost = latestSpeed
                                    onSetSpeed(longPressSpeed)
                                    gestureOverlay = GestureOverlayState.SpeedBoost(longPressSpeed)
                                }
                            },
                            onPress = {
                                tryAwaitRelease()
                                if (gestureOverlay is GestureOverlayState.SpeedBoost) {
                                    onSetSpeed(speedBeforeBoost)
                                    gestureOverlay = GestureOverlayState.Hidden
                                }
                            },
                        )
                    }
                    .pointerInput(swipeGestureEnabled) {
                        if (!swipeGestureEnabled) return@pointerInput
                        var mode = 0
                        var startX = 0f
                        var totalDx = 0f
                        var totalDy = 0f
                        detectDragGestures(
                            onDragStart = { offset ->
                                if (latestLocked || latestPanelOpen) {
                                    mode = -1
                                    return@detectDragGestures
                                }
                                mode = 0
                                startX = offset.x
                                totalDx = 0f
                                totalDy = 0f
                                dragSeekTargetMs = progressFlow?.value?.positionMs ?: latestPosMs
                                isDraggingSeek = false
                            },
                            onDragEnd = {
                                if (mode == 3) onSeekTo(dragSeekTargetMs)
                                isDraggingSeek = false
                                gestureOverlay = GestureOverlayState.Hidden
                                mode = 0
                            },
                            onDragCancel = {
                                isDraggingSeek = false
                                gestureOverlay = GestureOverlayState.Hidden
                                mode = 0
                            },
                            onDrag = { change, dragAmount ->
                                if (mode == -1) return@detectDragGestures
                                change.consume()
                                totalDx += dragAmount.x
                                totalDy += dragAmount.y
                                if (mode == 0) {
                                    if (abs(totalDx) > 12f || abs(totalDy) > 12f) {
                                        mode = if (abs(totalDx) >= abs(totalDy)) {
                                            isDraggingSeek = true
                                            3
                                        } else if (startX < size.width * 0.5f) 1 else 2
                                    } else return@detectDragGestures
                                }
                                when (mode) {
                                    3 -> {
                                        val snap = progressFlow?.value
                                        val dur = snap?.durationMs ?: latestDurMs
                                        val curPos = snap?.positionMs ?: latestPosMs
                                        val spanMs = when {
                                            dur <= 0L -> 180_000L
                                            dur <= 180_000L -> dur.coerceAtLeast(45_000L)
                                            dur <= 1_200_000L -> (dur * 0.45f).toLong().coerceAtLeast(180_000L)
                                            else -> (dur * 0.25f).toLong().coerceIn(300_000L, 1_200_000L)
                                        }
                                        val deltaMs = (dragAmount.x / size.width * spanMs.toFloat()).toLong()
                                        val upper = if (dur > 0L) dur else Long.MAX_VALUE
                                        dragSeekTargetMs = (dragSeekTargetMs + deltaMs).coerceIn(0L, upper)
                                        gestureOverlay = GestureOverlayState.Seek(
                                            targetMs = dragSeekTargetMs,
                                            deltaMs = dragSeekTargetMs - curPos,
                                            durationMs = dur,
                                        )
                                    }
                                    1 -> {
                                        brightnessFraction = (brightnessFraction - dragAmount.y / (size.height * 0.85f)).coerceIn(0.05f, 1f)
                                        activity?.window?.let { win ->
                                            val lp = win.attributes
                                            lp.screenBrightness = brightnessFraction
                                            win.attributes = lp
                                        }
                                        gestureOverlay = GestureOverlayState.Brightness((brightnessFraction * 100).roundToInt())
                                    }
                                    2 -> {
                                        volumeFraction = (volumeFraction - dragAmount.y / (size.height * 0.85f)).coerceIn(0f, 1f)
                                        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, (volumeFraction * maxVol).roundToInt(), 0)
                                        gestureOverlay = GestureOverlayState.Volume((volumeFraction * 100).roundToInt())
                                    }
                                }
                            },
                        )
                    },
            )
        }

        // ------------------------------------------------ buffering / error
        if (isBuffering && !isDraggingSeek && errorMessage == null) {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator(
                    color = Color.White,
                    trackColor = Color.White.copy(alpha = 0.18f),
                    strokeWidth = 2.5.dp,
                    modifier = Modifier.size(36.dp),
                )
                BufferingThroughputLabel(
                    progressFlow = progressFlow,
                    fallbackBytesPerSec = liveBytesPerSec,
                )
            }
        }
        errorMessage?.let { err ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = KinoCinemaColors.HudGlassDark,
                border = BorderStroke(1.dp, KinoCinemaColors.HudBorder),
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 32.dp),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(err, color = Color.White, fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (onRetryError != null) HudChip(label = "重试", active = true, onClick = onRetryError)
                        if (onNextSource != null) HudChip(label = "换个视频源", onClick = onNextSource)
                    }
                }
            }
        }

        // ------------------------------------------------ double-tap seek flash
        AnimatedVisibility(
            visible = seekFlash != 0 && !isInPipMode,
            modifier = Modifier
                .align(if (seekFlashDir < 0) Alignment.CenterStart else Alignment.CenterEnd)
                .padding(horizontal = 72.dp),
            enter = fadeIn(tween(90)),
            exit = fadeOut(tween(200)),
        ) {
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(KinoCinemaColors.HudGlassDark)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = if (seekFlashDir < 0) Icons.Rounded.FastRewind else Icons.Rounded.FastForward,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp),
                )
                Text("10 秒", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        // ------------------------------------------------ HUD
        if (!isInPipMode) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (overrideCutoutStart != null) {
                            Modifier.padding(start = overrideCutoutStart)
                        } else {
                            Modifier.displayCutoutPadding()
                        },
                    ),
            ) {
                // Lock (left middle) — the only control left visible while locked
                AnimatedVisibility(
                    visible = effectiveHudVisible && !panelOpen,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = 16.dp),
                    enter = fadeIn(tween(140)),
                    exit = fadeOut(tween(140)),
                ) {
                    HudIconButton(
                        icon = if (isLocked) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                        contentDescription = if (isLocked) "解锁屏幕" else "锁定屏幕",
                        onClick = {
                            isLocked = !isLocked
                            if (isLocked) lockRevealTick++
                            localToast = if (isLocked) "屏幕已锁定" else "屏幕已解锁"
                        },
                        glass = true,
                        iconSize = 18.dp,
                        tint = if (isLocked) PlayerHudColors.ActiveText else Color.White,
                    )
                }

                // Screenshot (right middle)
                if (onCaptureScreenshot != null) {
                    AnimatedVisibility(
                        visible = chromeVisible,
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(end = 16.dp),
                        enter = fadeIn(tween(140)),
                        exit = fadeOut(tween(140)),
                    ) {
                        HudIconButton(Icons.Rounded.CameraAlt, "截图", onCaptureScreenshot, glass = true, iconSize = 18.dp)
                    }
                }

                // Center play / pause (frosted, white glyph)
                AnimatedVisibility(
                    visible = chromeVisible && !isBuffering && errorMessage == null,
                    modifier = Modifier.align(Alignment.Center),
                    enter = fadeIn(tween(140)),
                    exit = fadeOut(tween(140)),
                ) {
                    HudIconButton(
                        icon = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (playing) "暂停" else "播放",
                        onClick = onTogglePlay,
                        size = 60.dp,
                        iconSize = 30.dp,
                        glass = true,
                    )
                }

                // Top + bottom bars
                AnimatedVisibility(
                    visible = chromeVisible,
                    enter = fadeIn(tween(140)),
                    exit = fadeOut(tween(140)),
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .align(Alignment.TopCenter)
                                .background(Brush.verticalGradient(listOf(Color(0xB8000000), Color.Transparent)))
                                .padding(start = 8.dp, end = 12.dp, top = 10.dp, bottom = 22.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            HudIconButton(Icons.AutoMirrored.Rounded.ArrowBackIos, "返回", onBack, iconSize = 19.dp)
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = displayTitle,
                                    color = Color.White,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    modifier = Modifier.basicMarquee(iterations = 2),
                                )
                                if (secondLine.isNotBlank()) {
                                    Text(
                                        text = secondLine,
                                        color = PlayerHudColors.Dim,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Text(clock, color = Color(0xFFDCE2EC), fontSize = 12.sp)
                            Spacer(Modifier.width(6.dp))
                            BatteryIndicator(battery.percent, battery.charging)
                            Spacer(Modifier.width(6.dp))
                            HudIconButton(Icons.Rounded.Cast, "投屏", openCast, iconSize = 20.dp)
                            HudIconButton(Icons.Rounded.PictureInPictureAlt, "画中画", onRequestPip, iconSize = 20.dp)
                            HudIconButton(Icons.Rounded.MoreHoriz, "更多", { panel = PlayerPanel.MORE }, iconSize = 22.dp)
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .align(Alignment.BottomCenter)
                                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000))))
                                .padding(start = 12.dp, end = 12.dp, top = 28.dp, bottom = 8.dp),
                        ) {
                            FullscreenProgressRow(
                                progressFlow = progressFlow,
                                fallbackPositionMs = positionMs,
                                fallbackBufferedMs = bufferedMs,
                                fallbackDurationMs = durationMs,
                                isDraggingSeek = isDraggingSeek,
                                dragSeekTargetMs = dragSeekTargetMs,
                                onSeekPreview = { target ->
                                    isDraggingSeek = true
                                    dragSeekTargetMs = target
                                },
                                onSeekCommit = { target ->
                                    onSeekTo(target)
                                    isDraggingSeek = false
                                },
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                HudIconButton(
                                    icon = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = if (playing) "暂停" else "播放",
                                    onClick = onTogglePlay,
                                    iconSize = 24.dp,
                                )
                                if (onNextSource != null) {
                                    HudIconButton(Icons.Rounded.SkipNext, "下一个视频源", onNextSource, iconSize = 24.dp)
                                }
                                Spacer(Modifier.weight(1f))
                                Row(
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    HudChip(label = activeQuality, onClick = { panel = PlayerPanel.QUALITY })
                                    val speedActive = abs(selectedSpeed - 1f) > 0.01f
                                    HudChip(
                                        label = if (speedActive) formatSpeed(selectedSpeed) else "倍速",
                                        active = speedActive,
                                        onClick = { panel = PlayerPanel.SPEED },
                                    )
                                    HudChip(
                                        label = when {
                                            subtitleLoadingUrl != null -> "字幕"
                                            selectedSub != null -> shortSubtitleLabel(selectedSub)
                                            else -> "字幕"
                                        },
                                        active = selectedSub != null,
                                        loading = subtitleLoadingUrl != null,
                                        leadingIcon = Icons.Rounded.ClosedCaption,
                                        onClick = { panel = PlayerPanel.SUBTITLE },
                                    )
                                    if (audioTrackOptions.size > 1 && onSelectAudioTrack != null) {
                                        val selectedAudio = audioTrackOptions.firstOrNull { it.id == selectedAudioTrackId }
                                        HudChip(
                                            label = selectedAudio?.label?.take(6) ?: "音轨",
                                            active = selectedAudio != null,
                                            leadingIcon = Icons.Rounded.Audiotrack,
                                            onClick = { panel = PlayerPanel.AUDIO },
                                        )
                                    }
                                    HudChip(
                                        label = localAspectMode.label,
                                        onClick = {
                                            val list = supportedAspects.ifEmpty { listOf(localAspectMode) }
                                            val next = list[(list.indexOf(localAspectMode) + 1).mod(list.size)]
                                            localAspectMode = next
                                            onSetAspect(next)
                                            localToast = "画面比例：${next.label}"
                                        },
                                    )
                                    if (onDownload != null) {
                                        HudIconButton(
                                            Icons.Rounded.Download,
                                            "离线下载",
                                            {
                                                panel = PlayerPanel.NONE
                                                chromeVisible = false
                                                onDownload()
                                            },
                                            iconSize = 21.dp,
                                        )
                                    }
                                    if (onExitFullscreenToQueue != null) {
                                        HudIconButton(Icons.Rounded.FullscreenExit, "退出全屏", onExitFullscreenToQueue, iconSize = 23.dp)
                                    }
                                }
                            }
                        }
                    }
                }

                // Quick panels
                PlayerPanelHost(panel = panel, onDismiss = { panel = PlayerPanel.NONE }) { p ->
                    PlayerPanelContent(p, model) { panel = PlayerPanel.NONE }
                }
            }
        }

        // ------------------------------------------------ gesture capsule + toast
        AnimatedVisibility(
            visible = !isInPipMode && gestureOverlay != GestureOverlayState.Hidden,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .zIndex(12f)
                .displayCutoutPadding()
                .padding(top = if (chromeVisible) 64.dp else 10.dp),
            enter = fadeIn(tween(140)),
            exit = fadeOut(tween(140)),
        ) {
            GestureCapsulePill(gestureOverlay)
        }
        if (!isInPipMode) {
            val gestureShown = gestureOverlay != GestureOverlayState.Hidden
            val toastTop = when {
                chromeVisible && gestureShown -> 104.dp
                chromeVisible -> 64.dp
                gestureShown -> 44.dp
                else -> 14.dp
            }
            shownToast?.let { msg ->
                Surface(
                    shape = CircleShape,
                    color = KinoCinemaColors.HudGlassDark,
                    border = BorderStroke(1.dp, KinoCinemaColors.HudBorder),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .zIndex(11f)
                        .displayCutoutPadding()
                        .padding(top = toastTop),
                ) {
                    Text(
                        text = msg,
                        color = Color.White,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    )
                }
            }
        }
    }

    if (showDlnaSheet) {
        DlnaCastModalSheet(
            dlnaDevices = dlnaDevices,
            isScanningDlna = isScanningDlna,
            onDismiss = { showDlnaSheet = false },
            onSelectDevice = { device ->
                onCastDlna(device)
                showDlnaSheet = false
            },
        )
    }
}

/** Short chip label for the active subtitle track ("中文", "English"…). */
internal fun shortSubtitleLabel(sub: SubtitleOption): String {
    val base = sub.label.ifBlank { sub.lang }.ifBlank { "字幕" }
    return if (base.length > 6) base.take(6) + "…" else base
}

internal fun formatThroughputShort(bytesPerSec: Long): String {
    val mb = bytesPerSec / (1024.0 * 1024.0)
    return if (mb >= 1.0) String.format(Locale.US, "%.1f MB/s", mb)
    else String.format(Locale.US, "%.0f KB/s", bytesPerSec / 1024.0)
}

@Composable
private fun BufferingThroughputLabel(
    progressFlow: StateFlow<PlaybackProgressState>?,
    fallbackBytesPerSec: Long,
) {
    val bytesPerSec = if (progressFlow != null) {
        val snap by progressFlow.collectAsState()
        snap.liveBytesPerSec
    } else {
        fallbackBytesPerSec
    }
    if (bytesPerSec >= 1024L) {
        Spacer(Modifier.size(8.dp))
        Text(formatThroughputShort(bytesPerSec), color = Color.White.copy(alpha = 0.8f), fontSize = 11.sp)
    }
}

@Composable
private fun FullscreenProgressRow(
    progressFlow: StateFlow<PlaybackProgressState>?,
    fallbackPositionMs: Long,
    fallbackBufferedMs: Long,
    fallbackDurationMs: Long,
    isDraggingSeek: Boolean,
    dragSeekTargetMs: Long,
    onSeekPreview: (Long) -> Unit,
    onSeekCommit: (Long) -> Unit,
) {
    val snap = progressFlow?.collectAsState()?.value
    val positionMs = snap?.positionMs ?: fallbackPositionMs
    val bufferedMs = snap?.bufferedMs ?: fallbackBufferedMs
    val durationMs = snap?.durationMs ?: fallbackDurationMs
    val shownPosMs = if (isDraggingSeek) dragSeekTargetMs else positionMs
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(formatClockMs(shownPosMs), color = Color(0xFFDCE2EC), fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        CinemaSeekBar(
            positionMs = shownPosMs,
            bufferedMs = bufferedMs,
            durationMs = durationMs,
            onSeekPreview = onSeekPreview,
            onSeekCommit = onSeekCommit,
            modifier = Modifier.weight(1f),
        )
        Text(formatClockMs(durationMs), color = Color(0xFFDCE2EC), fontSize = 12.sp, fontFamily = FontFamily.Monospace)
    }
}
