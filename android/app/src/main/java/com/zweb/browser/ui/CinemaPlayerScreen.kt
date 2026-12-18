package com.zweb.browser.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.media.AudioManager
import android.net.Uri
import android.provider.OpenableColumns
import android.util.TypedValue
import android.view.LayoutInflater
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.BrightnessHigh
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.zweb.browser.R
import com.zweb.browser.model.AspectRatioMode
import com.zweb.browser.model.DetectedMedia
import com.zweb.browser.model.GestureOverlayState
import com.zweb.browser.model.RepeatModeOption
import com.zweb.browser.player.CinemaPlayerController
import com.zweb.browser.player.DlnaDevice
import com.zweb.browser.player.FrameCaptureHelper
import com.zweb.browser.player.PlaybackProgressState
import com.zweb.browser.service.MediaDownloadService
import com.zweb.browser.ui.components.KinoModalBottomSheet
import com.zweb.browser.ui.theme.KinoCinemaColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import uniffi.zbrowser_core.DownloadTaskState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Cinema player powered by Media3 ExoPlayer.
 * - Fullscreen (landscape, or portrait for vertical videos): [UnifiedCinemaFullscreenOverlay].
 * - Portrait: 16:9 stage with a minimal HUD, full title, quick chips (quality / speed / subtitle /
 *   aspect), tool tiles, the other videos found on the page (ads flagged) and offline videos.
 * Both use the same quick panels ([PlayerPanelHost] + [PlayerPanelContent]).
 */
@OptIn(UnstableApi::class)
@Composable
fun CinemaPlayerScreen(
    controller: CinemaPlayerController,
    isLandscape: Boolean,
    isInPipMode: Boolean = false,
    detectedSources: List<DetectedMedia>,
    onToggleLandscape: () -> Unit,
    onPlayDetectedSource: (DetectedMedia) -> Unit,
    onOpenDownloader: () -> Unit,
    onPlayLocal: (String, String) -> Unit,
    onBack: () -> Unit,
    onBackgroundAudio: () -> Unit,
    onRequestPip: () -> Unit,
    currentSourceUrl: String? = null,
    isAdSource: (DetectedMedia) -> Boolean = { false },
    onNextSource: (() -> Unit)? = null,
    onAttachLocalSubtitle: ((Uri, String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val state by controller.state.collectAsState()
    val localSubtitleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null && onAttachLocalSubtitle != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val displayName = runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) c.getString(idx) else null
                    } else null
                }
            }.getOrNull()?.trim()
                ?: uri.lastPathSegment?.substringAfterLast('/')
                ?: "本地字幕"
            onAttachLocalSubtitle(uri, displayName)
        }
    }
    val pickLocalSubtitleCallback: (() -> Unit)? = if (onAttachLocalSubtitle != null) {
        { localSubtitleLauncher.launch(arrayOf("*/*")) }
    } else null

    var hudVisible by remember { mutableStateOf(true) }
    var panel by remember { mutableStateOf(PlayerPanel.NONE) }
    var showDlnaSheet by remember { mutableStateOf(false) }
    var gestureOverlay by remember { mutableStateOf<GestureOverlayState>(GestureOverlayState.Hidden) }
    var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }
    val externalCues by controller.externalCues.collectAsState()
    LaunchedEffect(externalCues, playerViewRef) {
        val normalized = externalCues.map { cue ->
            val isBottomPinned = (cue.lineType == Cue.LINE_TYPE_NUMBER && cue.line < 0f) ||
                (cue.lineType == Cue.LINE_TYPE_FRACTION && cue.line >= 0.70f)
            if (isBottomPinned) {
                cue.buildUpon().setLine(Cue.DIMEN_UNSET, Cue.TYPE_UNSET).build()
            } else {
                cue
            }
        }
        playerViewRef?.subtitleView?.setCues(normalized)
    }
    var speedBeforeBoost by remember { mutableFloatStateOf(1.0f) }

    val audioManager = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    var brightnessFraction by remember { mutableFloatStateOf(0.6f) }
    var volumeFraction by remember {
        mutableFloatStateOf(
            audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() /
                audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        )
    }
    var dragSeekTargetMs by remember { mutableLongStateOf(0L) }
    var isDraggingSeek by remember { mutableStateOf(false) }

    val latestState by rememberUpdatedState(state)
    val latestPanelOpen by rememberUpdatedState(panel != PlayerPanel.NONE || showDlnaSheet)

    LaunchedEffect(hudVisible, state.isPlaying, panel, showDlnaSheet, isDraggingSeek) {
        if (hudVisible && state.isPlaying && panel == PlayerPanel.NONE && !showDlnaSheet && !isDraggingSeek) {
            delay(4000L)
            hudVisible = false
        }
    }
    BackHandler(enabled = !isLandscape && (panel != PlayerPanel.NONE || showDlnaSheet)) {
        if (showDlnaSheet) showDlnaSheet = false else panel = PlayerPanel.NONE
    }

    // Pure ExoPlayer surface (shared by fullscreen & portrait)
    val videoPlayerLayer: @Composable (Modifier) -> Unit = { surfaceMod ->
        Box(modifier = surfaceMod.background(Color.Black)) {
            if (state.isBuffering && state.posterUrl.isNotBlank()) {
                AsyncImage(
                    model = state.posterUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .blur(20.dp),
                )
            }
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    (LayoutInflater.from(ctx).inflate(R.layout.kino_texture_player_view, null) as PlayerView).apply {
                        useController = false
                        player = controller.exoPlayer
                        keepScreenOn = true
                        playerViewRef = this
                    }
                },
                update = { pv ->
                    playerViewRef = pv
                    pv.resizeMode = when (state.settings.aspectRatio) {
                        AspectRatioMode.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                        AspectRatioMode.FILL -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        AspectRatioMode.STRETCH -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                        AspectRatioMode.RATIO_16_9 -> AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH
                    }
                    pv.subtitleView?.let { sub ->
                        val style = state.settings.subtitleStyle
                        sub.setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, style.fontSizeSp)
                        val bgAlphaInt = (style.bgAlpha * 255).roundToInt().coerceIn(0, 255)
                        val bgColor = AndroidColor.argb(bgAlphaInt, 9, 10, 13)
                        sub.setStyle(
                            CaptionStyleCompat(
                                style.textColorHex.toInt(),
                                bgColor,
                                AndroidColor.TRANSPARENT,
                                CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW,
                                AndroidColor.BLACK,
                                null,
                            )
                        )
                        sub.setBottomPaddingFraction(style.bottomPaddingFraction)
                    }
                },
            )
        }
    }

    val captureScreenshot = {
        FrameCaptureHelper.captureAndSave(context, playerViewRef?.videoSurfaceView) { _, msg ->
            controller.showToast(msg)
        }
    }
    val openCast = {
        controller.scanDlnaDevices()
        showDlnaSheet = true
    }

    val activeQuality = resolveDisplayQualityLabel(
        state.qualityOptions.firstOrNull { it.id == state.selectedQualityId }?.label.orEmpty(),
        state.techInfo.resolution,
    )
    val currentSource = detectedSources.firstOrNull { it.url == currentSourceUrl }
    val sourceHost = hostOf(currentSource?.pageUrl.orEmpty().ifBlank { currentSource?.url.orEmpty() })
    val kernelLabel = if (state.techInfo.videoHardwareAccel) "原生硬解" else "原生播放"
    val streamKind = currentSource?.kind?.name
        ?: if (state.currentSessionId == null) "本地文件" else null
    val sourceLine = listOfNotNull(sourceHost.ifBlank { null }, kernelLabel).joinToString(" · ")
    val techLines = remember(state.techInfo, streamKind) {
        buildList {
            if (state.techInfo.resolution != "—") add("分辨率：${state.techInfo.resolution}")
            add("视频编码：${state.techInfo.videoMime}")
            add("解码器：${state.techInfo.videoDecoder}")
            if (state.techInfo.frameRate > 0f) add("帧率：${state.techInfo.frameRate.roundToInt()} fps")
            if (state.techInfo.bitrateBps > 0L) add("码率：${String.format(Locale.US, "%.1f Mbps", state.techInfo.bitrateBps / 1_000_000.0)}")
            add("音频：${state.techInfo.audioMime}")
            streamKind?.let { add("流格式：$it") }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(KinoCinemaColors.Canvas),
    ) {
        if (isLandscape || isInPipMode) {
            UnifiedCinemaFullscreenOverlay(
                title = state.title,
                modeBadgeText = kernelLabel,
                sourceLine = sourceLine,
                playing = state.isPlaying,
                isBuffering = state.isBuffering && state.errorMessage == null,
                errorMessage = state.errorMessage,
                toastMessage = state.toastMessage,
                progressFlow = controller.progressState,
                resolutionText = state.techInfo.resolution.takeIf { it != "—" }.orEmpty(),
                qualityLabel = activeQuality,
                playbackRate = state.settings.speed,
                aspectMode = state.settings.aspectRatio,
                supportedAspects = AspectRatioMode.entries,
                loopEnabled = state.settings.repeatMode == RepeatModeOption.ONE,
                sleepTimerMinutes = state.settings.sleepTimerMinutes,
                swipeGestureEnabled = state.settings.swipeGestureEnabled,
                longPressSpeed = state.settings.longPressSpeed,
                isInPipMode = isInPipMode,
                qualityOptions = state.qualityOptions,
                selectedQualityId = state.selectedQualityId,
                subtitleOptions = state.subtitleOptions,
                selectedSubtitleUrl = state.selectedSubtitleUrl,
                subtitleLoadingUrl = state.subtitleLoadingUrl,
                subtitleFontSizeSp = state.settings.subtitleStyle.fontSizeSp,
                subtitleBgAlpha = state.settings.subtitleStyle.bgAlpha,
                onChangeSubtitleBgAlpha = { a -> controller.updateSubtitleStyle { it.copy(bgAlpha = a) } },
                subtitleBottomFraction = state.settings.subtitleStyle.bottomPaddingFraction,
                onChangeSubtitleBottomFraction = { f -> controller.updateSubtitleStyle { it.copy(bottomPaddingFraction = f) } },
                skipIntroEnabled = state.settings.skipIntroOutro,
                onToggleSkipIntro = { controller.toggleSkipIntroOutro() },
                kernelLabel = "$kernelLabel（Media3）",
                dlnaDevices = state.dlnaDevices,
                isScanningDlna = state.isScanningDlna,
                techLines = techLines,
                onBack = onBack,
                onExitFullscreenToQueue = if (isLandscape && !isInPipMode) onToggleLandscape else null,
                onTogglePlay = { controller.togglePlayPause() },
                onSeekTo = { controller.seekTo(it) },
                onSeekBy = { controller.seekTo(controller.progressState.value.positionMs + it) },
                onSetSpeed = { controller.setSpeed(it) },
                onSetAspect = { controller.setAspectRatio(it) },
                onSetLoop = { enabled ->
                    controller.setRepeatMode(if (enabled) RepeatModeOption.ONE else RepeatModeOption.OFF)
                },
                onSelectQuality = if (state.qualityOptions.size > 1) { q -> controller.switchQuality(q) } else null,
                onSelectSubtitle = { controller.selectSubtitle(it) },
                onChangeSubtitleFontSize = { sz -> controller.updateSubtitleStyle { it.copy(fontSizeSp = sz) } },
                onSetSleepTimer = { controller.setSleepTimer(it) },
                onDownload = onOpenDownloader,
                onBackgroundAudio = onBackgroundAudio,
                onRequestPip = onRequestPip,
                onCaptureScreenshot = captureScreenshot,
                onScanDlna = { controller.scanDlnaDevices() },
                onCastDlna = { controller.castToDlna(it) },
                onRetryError = { controller.retryCurrent() },
                onNextSource = onNextSource,
                onPickLocalSubtitle = pickLocalSubtitleCallback,
                audioTrackOptions = state.audioTrackOptions,
                selectedAudioTrackId = state.selectedAudioTrackId,
                onSelectAudioTrack = { controller.selectAudioTrack(it) },
                videoBackgroundContent = { videoPlayerLayer(Modifier.fillMaxSize()) },
            )
        } else {
            // ======================================================== PORTRAIT
            val model = PlayerControlsModel(
                qualityOptions = state.qualityOptions,
                selectedQualityId = state.selectedQualityId,
                qualityLabel = activeQuality,
                speed = state.settings.speed,
                longPressSpeed = state.settings.longPressSpeed,
                subtitleOptions = state.subtitleOptions,
                selectedSubtitleUrl = state.selectedSubtitleUrl,
                subtitleLoadingUrl = state.subtitleLoadingUrl,
                subtitleFontSizeSp = state.settings.subtitleStyle.fontSizeSp,
                subtitleBgAlpha = state.settings.subtitleStyle.bgAlpha,
                subtitleBottomFraction = state.settings.subtitleStyle.bottomPaddingFraction,
                audioTrackOptions = state.audioTrackOptions,
                selectedAudioTrackId = state.selectedAudioTrackId,
                aspectMode = state.settings.aspectRatio,
                supportedAspects = AspectRatioMode.entries,
                loopEnabled = state.settings.repeatMode == RepeatModeOption.ONE,
                skipIntroEnabled = state.settings.skipIntroOutro,
                sleepTimerMinutes = state.settings.sleepTimerMinutes,
                kernelLabel = "$kernelLabel（Media3）",
                switchKernelLabel = "",
                techRows = techLines.mapNotNull { line ->
                    val idx = line.indexOf('：')
                    if (idx <= 0) null else line.substring(0, idx) to line.substring(idx + 1)
                }.filter { it.second.isNotBlank() && it.second != "—" },
                onSelectQuality = if (state.qualityOptions.size > 1) { q -> controller.switchQuality(q) } else null,
                onSetSpeed = { controller.setSpeed(it) },
                onSelectSubtitle = { controller.selectSubtitle(it) },
                onSubtitleFontSize = { sz -> controller.updateSubtitleStyle { it.copy(fontSizeSp = sz) } },
                onSubtitleBgAlpha = { a -> controller.updateSubtitleStyle { it.copy(bgAlpha = a) } },
                onSubtitleBottomFraction = { f -> controller.updateSubtitleStyle { it.copy(bottomPaddingFraction = f) } },
                onSetAspect = { controller.setAspectRatio(it) },
                onSetLoop = { on -> controller.setRepeatMode(if (on) RepeatModeOption.ONE else RepeatModeOption.OFF) },
                onToggleSkipIntro = { controller.toggleSkipIntroOutro() },
                onSetSleepTimer = { controller.setSleepTimer(it) },
                onDownload = onOpenDownloader,
                onBackgroundAudio = onBackgroundAudio,
                onScreenshot = captureScreenshot,
                onCast = openCast,
                onSwitchKernel = null,
                onPickLocalSubtitle = pickLocalSubtitleCallback,
                onSelectAudioTrack = { controller.selectAudioTrack(it) },
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(KinoCinemaColors.Canvas)
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                // ---------------- 16:9 stage
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .background(Color.Black),
                ) {
                    videoPlayerLayer(Modifier.fillMaxSize())

                    // Gestures
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(state.settings.longPressSpeed) {
                                detectTapGestures(
                                    onTap = {
                                        if (latestPanelOpen) panel = PlayerPanel.NONE else hudVisible = !hudVisible
                                    },
                                    onDoubleTap = { offset ->
                                        if (latestPanelOpen) return@detectTapGestures
                                        when {
                                            offset.x < size.width * 0.35f -> {
                                                controller.seekTo(controller.progressState.value.positionMs - 10_000L)
                                                controller.showToast("快退 10 秒")
                                            }
                                            offset.x > size.width * 0.65f -> {
                                                controller.seekTo(controller.progressState.value.positionMs + 10_000L)
                                                controller.showToast("快进 10 秒")
                                            }
                                            else -> controller.togglePlayPause()
                                        }
                                    },
                                    onLongPress = {
                                        if (!latestPanelOpen) {
                                            val boost = latestState.settings.longPressSpeed
                                            speedBeforeBoost = latestState.settings.speed
                                            controller.setSpeed(boost)
                                            gestureOverlay = GestureOverlayState.SpeedBoost(boost)
                                        }
                                    },
                                    onPress = {
                                        tryAwaitRelease()
                                        if (gestureOverlay is GestureOverlayState.SpeedBoost) {
                                            controller.setSpeed(speedBeforeBoost)
                                            gestureOverlay = GestureOverlayState.Hidden
                                        }
                                    },
                                )
                            }
                            .pointerInput(state.settings.swipeGestureEnabled) {
                                if (!state.settings.swipeGestureEnabled) return@pointerInput
                                var mode = 0
                                var startX = 0f
                                var totalDx = 0f
                                var totalDy = 0f
                                detectDragGestures(
                                    onDragStart = { offset ->
                                        if (latestPanelOpen) {
                                            mode = -1
                                            return@detectDragGestures
                                        }
                                        mode = 0
                                        startX = offset.x
                                        totalDx = 0f
                                        totalDy = 0f
                                        dragSeekTargetMs = controller.progressState.value.positionMs
                                        isDraggingSeek = false
                                    },
                                    onDragEnd = {
                                        if (mode == 3) controller.seekTo(dragSeekTargetMs)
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
                                                val prog = controller.progressState.value
                                                val dur = prog.durationMs
                                                val spanMs = if (dur > 0L) (dur * 0.35f).toLong().coerceIn(45_000L, 600_000L) else 180_000L
                                                val deltaMs = (dragAmount.x / size.width * spanMs).toLong()
                                                dragSeekTargetMs = (dragSeekTargetMs + deltaMs).coerceIn(0L, if (dur > 0L) dur else Long.MAX_VALUE)
                                                gestureOverlay = GestureOverlayState.Seek(dragSeekTargetMs, dragSeekTargetMs - prog.positionMs, dur)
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

                    if (state.isBuffering && state.errorMessage == null) {
                        CircularProgressIndicator(
                            color = Color.White,
                            trackColor = Color.White.copy(alpha = 0.18f),
                            strokeWidth = 2.5.dp,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .size(32.dp),
                        )
                    }
                    state.errorMessage?.let { err ->
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = KinoCinemaColors.HudGlassDark,
                            border = BorderStroke(1.dp, KinoCinemaColors.HudBorder),
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(horizontal = 20.dp),
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(err, color = Color.White, fontSize = 12.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    HudChip(label = "重试", active = true, onClick = { controller.retryCurrent() })
                                    if (onNextSource != null) HudChip(label = "换个视频源", onClick = onNextSource)
                                }
                            }
                        }
                    }

                    // Minimal HUD
                    androidx.compose.animation.AnimatedVisibility(
                        visible = hudVisible && gestureOverlay !is GestureOverlayState.SpeedBoost,
                        enter = fadeIn(tween(140)),
                        exit = fadeOut(tween(140)),
                    ) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .align(Alignment.TopCenter)
                                    .background(Brush.verticalGradient(listOf(Color(0x99000000), Color.Transparent)))
                                    .padding(horizontal = 4.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                HudIconButton(Icons.AutoMirrored.Rounded.ArrowBackIos, "返回", onBack, iconSize = 18.dp)
                                Spacer(Modifier.weight(1f))
                                HudIconButton(Icons.Rounded.PictureInPictureAlt, "画中画", onRequestPip, iconSize = 19.dp)
                                HudIconButton(Icons.Rounded.MoreHoriz, "更多", { panel = PlayerPanel.MORE }, iconSize = 21.dp)
                            }
                            if (!state.isBuffering && state.errorMessage == null) {
                                HudIconButton(
                                    icon = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = if (state.isPlaying) "暂停" else "播放",
                                    onClick = { controller.togglePlayPause() },
                                    modifier = Modifier.align(Alignment.Center),
                                    size = 50.dp,
                                    iconSize = 26.dp,
                                    glass = true,
                                )
                            }
                            PortraitProgressRow(
                                progressFlow = controller.progressState,
                                isDraggingSeek = isDraggingSeek,
                                dragSeekTargetMs = dragSeekTargetMs,
                                onSeekPreview = { target ->
                                    isDraggingSeek = true
                                    dragSeekTargetMs = target
                                },
                                onSeekCommit = { target ->
                                    controller.seekTo(target)
                                    isDraggingSeek = false
                                },
                                onToggleLandscape = onToggleLandscape,
                                modifier = Modifier.align(Alignment.BottomCenter),
                            )
                        }
                    }

                    androidx.compose.animation.AnimatedVisibility(
                        visible = gestureOverlay != GestureOverlayState.Hidden,
                        enter = fadeIn(),
                        exit = fadeOut(),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .zIndex(12f)
                            .padding(top = 10.dp),
                    ) {
                        GestureCapsulePill(gestureOverlay)
                    }
                    state.toastMessage?.let { msg ->
                        Surface(
                            shape = CircleShape,
                            color = KinoCinemaColors.HudGlassDark,
                            border = BorderStroke(1.dp, KinoCinemaColors.HudBorder),
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .zIndex(11f)
                                .padding(top = if (gestureOverlay != GestureOverlayState.Hidden) 42.dp else 10.dp),
                        ) {
                            Text(msg, color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp))
                        }
                    }
                }

                // ---------------- details
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = cleanPlayerTitle(state.title).ifBlank { "影院播放" },
                                color = Color.White,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold,
                                lineHeight = 23.sp,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val meta = listOfNotNull(
                                sourceHost.ifBlank { null },
                                activeQuality,
                                streamKind,
                                kernelLabel,
                            ).joinToString(" · ")
                            Text(meta, color = PlayerHudColors.Dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }

                    item {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            HudChip(label = activeQuality, onClick = { panel = PlayerPanel.QUALITY })
                            val speedActive = abs(state.settings.speed - 1f) > 0.01f
                            HudChip(
                                label = if (speedActive) "倍速 ${formatSpeed(state.settings.speed)}" else "倍速",
                                active = speedActive,
                                onClick = { panel = PlayerPanel.SPEED },
                            )
                            val selSub = state.subtitleOptions.firstOrNull { it.url == state.selectedSubtitleUrl }
                            HudChip(
                                label = selSub?.let { "字幕 ${shortSubtitleLabel(it)}" } ?: "字幕",
                                active = selSub != null,
                                loading = state.subtitleLoadingUrl != null,
                                leadingIcon = Icons.Rounded.ClosedCaption,
                                onClick = { panel = PlayerPanel.SUBTITLE },
                            )
                            if (state.audioTrackOptions.size > 1) {
                                val selAudio = state.audioTrackOptions.firstOrNull { it.id == state.selectedAudioTrackId }
                                HudChip(
                                    label = selAudio?.label?.take(6) ?: "音轨",
                                    active = selAudio != null,
                                    leadingIcon = Icons.Rounded.Audiotrack,
                                    onClick = { panel = PlayerPanel.AUDIO },
                                )
                            }
                            HudChip(label = state.settings.aspectRatio.label, onClick = { panel = PlayerPanel.MORE })
                        }
                    }

                    item {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ToolTile(Icons.Rounded.Download, "下载", Modifier.weight(1f), onOpenDownloader)
                            ToolTile(Icons.Rounded.Headphones, "后台听", Modifier.weight(1f), onBackgroundAudio)
                            ToolTile(Icons.Rounded.Cast, "投屏", Modifier.weight(1f), openCast)
                            ToolTile(Icons.Rounded.CameraAlt, "截图", Modifier.weight(1f), captureScreenshot)
                        }
                    }

                    if (detectedSources.isNotEmpty()) {
                        item { PanelSectionLabel("页面中的其他视频 · ${detectedSources.size}") }
                        item {
                            PanelCard {
                                detectedSources.forEach { src ->
                                    val isCurrent = src.url == currentSourceUrl
                                    val isAd = isAdSource(src)
                                    SourceRow(
                                        media = src,
                                        isCurrent = isCurrent,
                                        isAd = isAd,
                                        onClick = { if (!isCurrent) onPlayDetectedSource(src) },
                                    )
                                }
                            }
                        }
                    }

                    item(key = "offline_section") {
                        OfflineCompletedSection(
                            currentTitle = state.title,
                            onPlayLocal = onPlayLocal,
                        )
                    }
                }
            }

            PlayerPanelHost(panel = panel, onDismiss = { panel = PlayerPanel.NONE }) { p ->
                PlayerPanelContent(p, model) { panel = PlayerPanel.NONE }
            }
        }
    }

    if (showDlnaSheet && !isLandscape && !isInPipMode) {
        DlnaCastModalSheet(
            dlnaDevices = state.dlnaDevices,
            isScanningDlna = state.isScanningDlna,
            onDismiss = { showDlnaSheet = false },
            onSelectDevice = { device ->
                controller.castToDlna(device)
                showDlnaSheet = false
            },
        )
    }
}

@Composable
private fun SourceRow(
    media: DetectedMedia,
    isCurrent: Boolean,
    isAd: Boolean,
    onClick: () -> Unit,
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
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(if (isCurrent) PlayerHudColors.AccentBright else Color.Transparent),
        )
        val dur = if (media.durationSec > 0.0) formatClockMs((media.durationSec * 1000).toLong()) else null
        val quality = qualityTierLabel(media.videoWidth, media.videoHeight)
        val desc = listOfNotNull(
            if (isAd) "疑似广告" else "视频",
            media.kind.name,
            quality,
            dur,
        ).joinToString(" · ")
        Text(
            text = desc,
            color = if (isAd) PlayerHudColors.Dim else Color.White,
            fontSize = 13.sp,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        when {
            isCurrent -> Text("播放中", color = PlayerHudColors.ActiveText, fontSize = 11.sp)
            isAd -> Text(
                "广告",
                color = PlayerHudColors.Warn,
                fontSize = 10.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(PlayerHudColors.Warn.copy(alpha = 0.15f))
                    .padding(horizontal = 5.dp, vertical = 1.dp),
            )
            else -> Text("播放", color = PlayerHudColors.Dim, fontSize = 11.sp)
        }
    }
}

@Composable
internal fun DlnaCastModalSheet(
    dlnaDevices: List<DlnaDevice>,
    isScanningDlna: Boolean,
    onDismiss: () -> Unit,
    onSelectDevice: (DlnaDevice) -> Unit,
) {
    KinoModalBottomSheet(
        onDismiss = onDismiss,
        title = "无线投屏 (DLNA)",
        subtitle = if (isScanningDlna) "正在扫描局域网电视与投影设备…" else "发现 ${dlnaDevices.size} 台可用设备",
    ) { hide ->
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (isScanningDlna) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text("搜索局域网设备中…", fontSize = 13.sp)
                }
            } else if (dlnaDevices.isEmpty()) {
                Text(
                    text = "未发现 DLNA 设备，请确保手机与电视连接在同一 Wi-Fi 下。",
                    fontSize = 13.sp,
                    modifier = Modifier.padding(vertical = 10.dp),
                )
            } else {
                dlnaDevices.forEach { device ->
                    Surface(
                        onClick = {
                            hide()
                            onSelectDevice(device)
                        },
                        shape = RoundedCornerShape(14.dp),
                        color = KinoCinemaColors.Surface,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(Icons.Rounded.Tv, contentDescription = null, tint = KinoCinemaColors.Accent)
                            Text(device.friendlyName, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun CinemaSeekBar(
    positionMs: Long,
    bufferedMs: Long,
    durationMs: Long,
    onSeekPreview: (Long) -> Unit,
    onSeekCommit: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val safeDur = durationMs.coerceAtLeast(1L)
    val playFrac = (positionMs.toFloat() / safeDur).coerceIn(0f, 1f)
    val bufFrac = (bufferedMs.toFloat() / safeDur).coerceIn(playFrac, 1f)
    var dragMs by remember { mutableLongStateOf(positionMs) }
    var isDragging by remember { mutableStateOf(false) }
    val trackHeight by animateDpAsState(
        targetValue = if (isDragging) 8.dp else 6.dp,
        animationSpec = tween(120),
        label = "seekTrackHeight",
    )
    val thumbSize by animateDpAsState(
        targetValue = if (isDragging) 20.dp else 16.dp,
        animationSpec = tween(120),
        label = "seekThumbSize",
    )

    Box(
        modifier = modifier
            .height(36.dp)
            .pointerInput(durationMs) {
                detectTapGestures { offset ->
                    val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    onSeekCommit((frac * safeDur).toLong())
                }
            }
            .pointerInput(durationMs) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        isDragging = true
                        val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        dragMs = (frac * safeDur).toLong()
                        onSeekPreview(dragMs)
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val frac = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        dragMs = (frac * safeDur).toLong()
                        onSeekPreview(dragMs)
                    },
                    onDragEnd = {
                        isDragging = false
                        onSeekCommit(dragMs)
                    },
                    onDragCancel = {
                        isDragging = false
                        onSeekCommit(dragMs)
                    },
                )
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(trackHeight)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.30f))
                .border(0.5.dp, Color.Black.copy(alpha = 0.30f), CircleShape),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(bufFrac)
                    .fillMaxHeight()
                    .background(KinoCinemaColors.BufferTrack),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(playFrac)
                    .fillMaxHeight()
                    .background(PlayerHudColors.AccentBright),
            )
        }
        androidx.compose.foundation.layout.BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .offset(x = ((maxWidth - thumbSize).coerceAtLeast(0.dp)) * playFrac)
                    .size(thumbSize)
                    .shadow(4.dp, CircleShape)
                    .clip(CircleShape)
                    .background(Color.White)
                    .border(2.dp, PlayerHudColors.AccentBright, CircleShape),
            )
        }
    }
}

@Composable
internal fun GestureCapsulePill(state: GestureOverlayState) {
    val isSpeedBoost = state is GestureOverlayState.SpeedBoost
    Surface(
        shape = CircleShape,
        color = if (isSpeedBoost) Color(0x6E000000) else Color(0xA610131B),
        shadowElevation = if (isSpeedBoost) 0.dp else 2.dp,
        border = BorderStroke(
            width = if (isSpeedBoost) 0.5.dp else 1.dp,
            color = if (isSpeedBoost) Color.White.copy(alpha = 0.16f) else KinoCinemaColors.HudBorder,
        ),
    ) {
        Row(
            modifier = if (isSpeedBoost) {
                Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
            } else {
                Modifier.padding(horizontal = 11.dp, vertical = 5.dp)
            },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (isSpeedBoost) 4.dp else 6.dp),
        ) {
            when (state) {
                is GestureOverlayState.SpeedBoost -> {
                    Icon(
                        imageVector = Icons.Rounded.FastForward,
                        contentDescription = null,
                        tint = PlayerHudColors.AccentBright,
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        text = "${formatSpeed(state.speed)} 倍速",
                        color = Color.White.copy(alpha = 0.92f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
                is GestureOverlayState.Brightness -> {
                    Icon(Icons.Rounded.BrightnessHigh, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                    Text("亮度 ${state.percent}%", color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                }
                is GestureOverlayState.Volume -> {
                    Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                    Text("音量 ${state.percent}%", color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                }
                is GestureOverlayState.Seek -> {
                    val sign = if (state.deltaMs >= 0) "+" else "-"
                    val deltaSec = abs(state.deltaMs) / 1000
                    Text(
                        text = "${formatClockMs(state.targetMs)} ($sign${deltaSec}s)",
                        color = Color.White,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                GestureOverlayState.Hidden -> Unit
            }
        }
    }
}

internal fun currentClock(): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

internal fun formatClockMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%02d:%02d", m, s)
}

internal fun resolveDisplayQualityLabel(label: String, resolution: String): String {
    // Prefer the real decoded/rendered size ("854 × 363" → 480P) over the sniffed variant label,
    // which for web fullscreen was the highest variant and showed e.g. "2K" for a 480P stream.
    val parts = resolution.split('×', 'x', 'X').map { it.trim().toIntOrNull() ?: 0 }
    if (parts.size == 2) {
        qualityTierLabel(parts[0], parts[1])?.let { return it }
    }
    return normalizeQualityLabel(label)
}

@Composable
private fun PortraitProgressRow(
    progressFlow: StateFlow<PlaybackProgressState>,
    isDraggingSeek: Boolean,
    dragSeekTargetMs: Long,
    onSeekPreview: (Long) -> Unit,
    onSeekCommit: (Long) -> Unit,
    onToggleLandscape: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val prog by progressFlow.collectAsState()
    val shownPosMs = if (isDraggingSeek) dragSeekTargetMs else prog.positionMs
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xB3000000))))
            .padding(start = 12.dp, end = 2.dp, top = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(formatClockMs(shownPosMs), color = Color.White, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        CinemaSeekBar(
            positionMs = shownPosMs,
            bufferedMs = prog.bufferedMs,
            durationMs = prog.durationMs,
            onSeekPreview = onSeekPreview,
            onSeekCommit = onSeekCommit,
            modifier = Modifier.weight(1f),
        )
        Text(formatClockMs(prog.durationMs), color = Color.White.copy(alpha = 0.75f), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        HudIconButton(Icons.Rounded.Fullscreen, "全屏", onToggleLandscape, iconSize = 22.dp)
    }
}

@Composable
private fun OfflineCompletedSection(
    currentTitle: String,
    onPlayLocal: (String, String) -> Unit,
) {
    val downloadTasks by MediaDownloadService.tasks.collectAsState()
    val completedOffline = remember(downloadTasks) {
        downloadTasks.filter { it.state == DownloadTaskState.COMPLETED }
    }
    if (completedOffline.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PanelSectionLabel("已离线 · ${completedOffline.size}")
        PanelCard {
            completedOffline.forEach { task ->
                PanelRadioRow(
                    title = task.title,
                    meta = task.playlistGroup.ifBlank { null },
                    selected = task.title == currentTitle,
                    onClick = { onPlayLocal(task.outputPath, task.title) },
                )
            }
        }
    }
}
