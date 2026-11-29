package com.zweb.browser.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color as AndroidColor
import android.media.AudioManager
import android.os.BatteryManager
import android.util.TypedValue
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material.icons.rounded.BrightnessHigh
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.Wifi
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Popup
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.zweb.browser.model.AspectRatioMode
import com.zweb.browser.model.GestureOverlayState
import com.zweb.browser.model.RepeatModeOption
import com.zweb.browser.player.CinemaPlayerController
import com.zweb.browser.player.FrameCaptureHelper
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.ProgressIndicatorDefaults
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.SliderDefaults
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.extra.SuperDialog
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.icons.basic.Check
import top.yukonga.miuix.kmp.icon.icons.useful.Back
import top.yukonga.miuix.kmp.icon.icons.useful.Info
import top.yukonga.miuix.kmp.icon.icons.useful.More
import top.yukonga.miuix.kmp.icon.icons.useful.Pause
import top.yukonga.miuix.kmp.icon.icons.useful.Play
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Cinema-grade single-engine (Media3 ExoPlayer) fullscreen player UI styled with Miuix controls.
 */
@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
fun CinemaPlayerScreen(
    controller: CinemaPlayerController,
    onBack: () -> Unit,
    onBackgroundAudio: () -> Unit,
    onRequestPip: () -> Unit,
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val colorScheme = MiuixTheme.colorScheme
    val accent = colorScheme.primary
    val state by controller.state.collectAsState()

    var hudVisible by remember { mutableStateOf(true) }
    var isLocked by remember { mutableStateOf(false) }
    var lockRevealTick by remember { mutableIntStateOf(0) }
    var showControlDrawer by remember { mutableStateOf(false) }
    val showDlnaDialog = remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var showTechPanel by remember { mutableStateOf(false) }
    var gestureOverlay by remember { mutableStateOf<GestureOverlayState>(GestureOverlayState.Hidden) }
    var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }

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
    var batteryPct by remember { mutableIntStateOf(readBatteryPercent(context)) }

    val latestState by rememberUpdatedState(state)
    val latestLocked by rememberUpdatedState(isLocked)
    val latestDrawerOpen by rememberUpdatedState(showControlDrawer || showTechPanel || showDlnaDialog.value)

    LaunchedEffect(
        hudVisible,
        state.isPlaying,
        isLocked,
        showControlDrawer,
        showDlnaDialog.value,
        showMoreMenu,
        showTechPanel,
        isDraggingSeek,
    ) {
        if (hudVisible && state.isPlaying && !isLocked && !isDraggingSeek &&
            !showControlDrawer && !showDlnaDialog.value && !showMoreMenu && !showTechPanel
        ) {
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
        if (hudVisible) batteryPct = readBatteryPercent(context)
    }

    BackHandler(enabled = !showDlnaDialog.value) {
        when {
            showMoreMenu -> showMoreMenu = false
            showTechPanel -> showTechPanel = false
            showControlDrawer -> showControlDrawer = false
            else -> onBack()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        if (state.isBuffering && state.posterUrl.isNotBlank()) {
            AsyncImage(
                model = state.posterUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .blur(26.dp)
                    .alpha(0.45f),
            )
        }

        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                PlayerView(ctx).apply {
                    player = controller.exoPlayer
                    useController = false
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
                val subCfg = state.settings.subtitleStyle
                pv.subtitleView?.apply {
                    val fgColor = subCfg.textColorHex.toInt()
                    val bgAlphaInt = (subCfg.bgAlpha.coerceIn(0f, 1f) * 255).toInt()
                    val bgColor = AndroidColor.argb(bgAlphaInt, 0, 0, 0)
                    setStyle(
                        CaptionStyleCompat(
                            fgColor,
                            bgColor,
                            AndroidColor.TRANSPARENT,
                            CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW,
                            AndroidColor.BLACK,
                            null,
                        )
                    )
                    setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, subCfg.fontSizeSp)
                    setBottomPaddingFraction(subCfg.bottomPaddingFraction)
                }
            },
        )

        // Gesture layer
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(state.settings.longPressSpeed) {
                    detectTapGestures(
                        onTap = {
                            if (latestDrawerOpen) {
                                showControlDrawer = false
                                showTechPanel = false
                            } else {
                                hudVisible = !hudVisible
                                if (latestLocked && hudVisible) lockRevealTick++
                            }
                        },
                        onDoubleTap = { offset ->
                            if (latestLocked || latestDrawerOpen) return@detectTapGestures
                            val dur = latestState.durationMs.coerceAtLeast(0L)
                            when {
                                offset.x < size.width * 0.30f -> {
                                    val target = (latestState.positionMs - 10_000L).coerceAtLeast(0L)
                                    controller.seekTo(target)
                                    controller.showToast("快退 10 秒")
                                }
                                offset.x > size.width * 0.70f -> {
                                    val target = if (dur > 0L) (latestState.positionMs + 10_000L).coerceAtMost(dur) else latestState.positionMs + 10_000L
                                    controller.seekTo(target)
                                    controller.showToast("快进 10 秒")
                                }
                                else -> controller.togglePlayPause()
                            }
                        },
                        onLongPress = {
                            if (!latestLocked && !latestDrawerOpen) {
                                val boost = latestState.settings.longPressSpeed
                                controller.setSpeed(boost)
                                gestureOverlay = GestureOverlayState.SpeedBoost(boost)
                            }
                        },
                        onPress = {
                            tryAwaitRelease()
                            if (gestureOverlay is GestureOverlayState.SpeedBoost) {
                                controller.setSpeed(1.0f)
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
                            if (latestLocked || latestDrawerOpen) {
                                mode = -1
                                return@detectDragGestures
                            }
                            mode = 0
                            startX = offset.x
                            totalDx = 0f
                            totalDy = 0f
                            dragSeekTargetMs = latestState.positionMs
                            isDraggingSeek = false
                        },
                        onDragEnd = {
                            if (mode == 3) {
                                controller.seekTo(dragSeekTargetMs)
                            }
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
                                    } else if (startX < size.width * 0.5f) {
                                        1
                                    } else {
                                        2
                                    }
                                } else {
                                    return@detectDragGestures
                                }
                            }

                            when (mode) {
                                3 -> {
                                    val dur = latestState.durationMs.coerceAtLeast(0L)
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
                                        deltaMs = dragSeekTargetMs - latestState.positionMs,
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

        if (state.isBuffering && state.errorMessage == null) {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CircularProgressIndicator(
                    colors = ProgressIndicatorDefaults.progressIndicatorColors(foregroundColor = Color.White),
                    strokeWidth = 2.5.dp,
                    size = 34.dp,
                )
                Text(
                    text = formatNetworkSpeed(state.liveBytesPerSec),
                    color = Color.White.copy(alpha = 0.9f),
                    fontSize = 12.sp,
                )
            }
        }

        state.errorMessage?.let { errText ->
            Surface(
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 28.dp),
                shape = RoundedCornerShape(18.dp),
                color = Color(0xE6181B22),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(text = "视频加载失败", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text(text = errText, color = Color.White.copy(alpha = 0.8f), fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TextButton(
                            text = "重试",
                            onClick = { controller.retryCurrent() },
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                        )
                        TextButton(
                            text = "返回网页播放",
                            onClick = onBack,
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = gestureOverlay != GestureOverlayState.Hidden,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .displayCutoutPadding()
                .padding(top = 18.dp),
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            GestureCapsulePill(gestureOverlay)
        }

        state.toastMessage?.let { msg ->
            Surface(
                modifier = Modifier.align(Alignment.Center).padding(top = 104.dp),
                shape = RoundedCornerShape(20.dp),
                color = Color(0xCC14171E),
            ) {
                Text(
                    text = msg,
                    color = Color.White,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .displayCutoutPadding(),
        ) {
            // Lock button
            AnimatedVisibility(
                visible = hudVisible,
                modifier = Modifier.align(Alignment.CenterStart).padding(start = 18.dp),
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(Color(0x55000000))
                        .clickable {
                            isLocked = !isLocked
                            if (isLocked) lockRevealTick++
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (isLocked) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                        contentDescription = "锁定屏幕",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            // Center Transport Controls
            AnimatedVisibility(
                visible = hudVisible && !isLocked && !state.isBuffering && state.errorMessage == null && !showControlDrawer && !showTechPanel,
                modifier = Modifier.align(Alignment.Center),
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(42.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(Color(0x45000000))
                            .clickable {
                                controller.seekTo((state.positionMs - 10_000L).coerceAtLeast(0L))
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Replay10, contentDescription = "快退10秒", tint = Color.White, modifier = Modifier.size(28.dp))
                    }

                    Box(
                        modifier = Modifier
                            .size(58.dp)
                            .clip(CircleShape)
                            .background(Color(0x5A000000))
                            .clickable { controller.togglePlayPause() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (state.isPlaying) MiuixIcons.Useful.Pause else MiuixIcons.Useful.Play,
                            contentDescription = "播放/暂停",
                            tint = Color.White,
                            modifier = Modifier.size(32.dp),
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(Color(0x45000000))
                            .clickable {
                                val target = if (state.durationMs > 0L) {
                                    (state.positionMs + 10_000L).coerceAtMost(state.durationMs)
                                } else {
                                    state.positionMs + 10_000L
                                }
                                controller.seekTo(target)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Forward10, contentDescription = "快进10秒", tint = Color.White, modifier = Modifier.size(28.dp))
                    }
                }
            }

            // Top + Bottom Cinema HUD
            AnimatedVisibility(
                visible = hudVisible && !isLocked && !showControlDrawer && !showTechPanel,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter)
                            .background(Brush.verticalGradient(listOf(Color(0xB3000000), Color.Transparent)))
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = onBack) {
                            Icon(MiuixIcons.Useful.Back, contentDescription = "返回", tint = Color.White)
                        }
                        Text(
                            text = currentClock(),
                            color = Color.White.copy(alpha = 0.85f),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Spacer(modifier = Modifier.weight(1f))
                        Text(
                            text = formatNetworkSpeed(state.liveBytesPerSec),
                            color = Color.White.copy(alpha = 0.78f),
                            fontSize = 11.sp,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Icon(Icons.Rounded.Wifi, contentDescription = null, tint = Color.White.copy(alpha = 0.78f), modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(Icons.Rounded.BatteryFull, contentDescription = null, tint = Color.White.copy(alpha = 0.78f), modifier = Modifier.size(15.dp))
                        Text(
                            text = "$batteryPct%",
                            color = Color.White.copy(alpha = 0.78f),
                            fontSize = 11.sp,
                            modifier = Modifier.padding(start = 2.dp, end = 6.dp),
                        )

                        IconButton(onClick = onRequestPip) {
                            Icon(Icons.Rounded.PictureInPictureAlt, contentDescription = "画中画", tint = Color.White, modifier = Modifier.size(21.dp))
                        }
                        IconButton(onClick = {
                            val all = AspectRatioMode.entries
                            val next = all[(all.indexOf(state.settings.aspectRatio) + 1) % all.size]
                            controller.setAspectRatio(next)
                        }) {
                            Icon(Icons.Rounded.AspectRatio, contentDescription = "画面比例", tint = Color.White, modifier = Modifier.size(21.dp))
                        }
                        Box {
                            IconButton(onClick = { showMoreMenu = true }) {
                                Icon(MiuixIcons.Useful.More, contentDescription = "更多", tint = Color.White, modifier = Modifier.size(21.dp))
                            }
                            if (showMoreMenu) {
                                Popup(
                                    alignment = Alignment.TopEnd,
                                    onDismissRequest = { showMoreMenu = false },
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(16.dp),
                                        color = Color(0xEB161922),
                                        shadowElevation = 8.dp,
                                        modifier = Modifier.padding(top = 44.dp, end = 8.dp).width(196.dp),
                                    ) {
                                        Column(modifier = Modifier.padding(vertical = 6.dp)) {
                                            PlayerMenuRow(Icons.Rounded.Cast, "投屏到设备 (DLNA)") {
                                                showMoreMenu = false
                                                showDlnaDialog.value = true
                                                controller.scanDlnaDevices()
                                            }
                                            PlayerMenuRow(Icons.Rounded.CameraAlt, "截图") {
                                                showMoreMenu = false
                                                val surface = playerViewRef?.videoSurfaceView as? SurfaceView
                                                FrameCaptureHelper.captureAndSave(context, surface) { _, msg ->
                                                    controller.showToast(msg)
                                                }
                                            }
                                            PlayerMenuRow(MiuixIcons.Useful.Info, "媒体信息") {
                                                showMoreMenu = false
                                                showTechPanel = true
                                            }
                                            PlayerMenuRow(Icons.Rounded.SkipNext, "跳过片头/片尾") {
                                                showMoreMenu = false
                                                controller.toggleSkipIntroOutro()
                                            }
                                            PlayerMenuRow(Icons.Rounded.Headphones, "后台纯音频播放") {
                                                showMoreMenu = false
                                                onBackgroundAudio()
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xD6000000))))
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = state.title,
                                    color = Color.White,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val specLine = buildTechSubtitleLine(state.techInfo)
                                if (specLine.isNotEmpty()) {
                                    Text(
                                        text = specLine,
                                        color = Color.White.copy(alpha = 0.65f),
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                    )
                                }
                            }

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                val rawQLabel = state.qualityOptions.firstOrNull { it.id == state.selectedQualityId }?.label.orEmpty()
                                val qLabel = resolveDisplayQualityLabel(rawQLabel, state.techInfo.resolution)
                                Text(
                                    text = qLabel,
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .border(1.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                                        .clickable { showControlDrawer = true }
                                        .padding(horizontal = 10.dp, vertical = 4.dp),
                                )
                                Text(
                                    text = "${state.settings.speed}x",
                                    color = Color.White.copy(alpha = 0.92f),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { showControlDrawer = true }
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                                IconButton(
                                    onClick = { showControlDrawer = true },
                                    minWidth = 34.dp,
                                    minHeight = 34.dp,
                                ) {
                                    Icon(Icons.Rounded.ClosedCaption, contentDescription = "字幕", tint = Color.White, modifier = Modifier.size(21.dp))
                                }
                                IconButton(
                                    onClick = { showControlDrawer = true },
                                    minWidth = 34.dp,
                                    minHeight = 34.dp,
                                ) {
                                    Icon(Icons.Rounded.Tune, contentDescription = "播放设置", tint = Color.White, modifier = Modifier.size(20.dp))
                                }
                            }
                        }

                        val shownPosMs = if (isDraggingSeek) dragSeekTargetMs else state.positionMs
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            IconButton(
                                onClick = { controller.togglePlayPause() },
                                minWidth = 30.dp,
                                minHeight = 30.dp,
                            ) {
                                Icon(
                                    imageVector = if (state.isPlaying) MiuixIcons.Useful.Pause else MiuixIcons.Useful.Play,
                                    contentDescription = "播放/暂停",
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            Text(
                                text = formatClockMs(shownPosMs),
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            CinemaSeekBar(
                                positionMs = shownPosMs,
                                bufferedMs = state.bufferedMs,
                                durationMs = state.durationMs,
                                onSeekPreview = { target ->
                                    isDraggingSeek = true
                                    dragSeekTargetMs = target
                                },
                                onSeekCommit = { target ->
                                    controller.seekTo(target)
                                    isDraggingSeek = false
                                },
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = formatClockMs(state.durationMs),
                                color = Color.White.copy(alpha = 0.75f),
                                fontSize = 12.sp,
                            )
                        }
                    }
                }
            }

            // Right slide-out Control Drawer
            AnimatedVisibility(
                visible = showControlDrawer,
                modifier = Modifier.align(Alignment.CenterEnd),
                enter = slideInHorizontally { it },
                exit = slideOutHorizontally { it },
            ) {
                Surface(
                    modifier = Modifier.fillMaxHeight().width(320.dp),
                    color = Color(0xEB12151C),
                    shape = RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp),
                ) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 18.dp, vertical = 16.dp)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {},
                            ),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("播放控制与偏好", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    text = "关闭",
                                    color = accent,
                                    fontSize = 13.sp,
                                    modifier = Modifier.clickable { showControlDrawer = false },
                                )
                            }
                        }

                        item {
                            DrawerSectionTitle("清晰度")
                            Spacer(modifier = Modifier.height(8.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                state.qualityOptions.forEach { option ->
                                    val selected = option.id == state.selectedQualityId
                                    DrawerPillChip(
                                        label = option.label,
                                        selected = selected,
                                        accent = accent,
                                        onClick = {
                                            showControlDrawer = false
                                            controller.switchQuality(option)
                                        },
                                    )
                                }
                            }
                        }

                        item {
                            DrawerSectionTitle("播放速度")
                            Spacer(modifier = Modifier.height(8.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 3.0f).forEach { spd ->
                                    DrawerPillChip(
                                        label = "${spd}x",
                                        selected = abs(state.settings.speed - spd) < 0.01f,
                                        accent = accent,
                                        onClick = { controller.setSpeed(spd) },
                                    )
                                }
                            }
                        }

                        item {
                            DrawerSectionTitle("画面比例")
                            Spacer(modifier = Modifier.height(8.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                AspectRatioMode.entries.forEach { mode ->
                                    DrawerPillChip(
                                        label = mode.label,
                                        selected = state.settings.aspectRatio == mode,
                                        accent = accent,
                                        onClick = { controller.setAspectRatio(mode) },
                                    )
                                }
                            }
                        }

                        item {
                            DrawerSectionTitle("循环与定时")
                            Spacer(modifier = Modifier.height(8.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                RepeatModeOption.entries.forEach { rpt ->
                                    DrawerPillChip(
                                        label = if (rpt == RepeatModeOption.OFF) "不循环" else rpt.label,
                                        selected = state.settings.repeatMode == rpt,
                                        accent = accent,
                                        onClick = { controller.setRepeatMode(rpt) },
                                    )
                                }
                                listOf(0, 15, 30, 60).forEach { mins ->
                                    DrawerPillChip(
                                        label = if (mins == 0) "不定时" else "${mins}分钟后关",
                                        selected = state.settings.sleepTimerMinutes == mins && mins > 0,
                                        accent = accent,
                                        onClick = { controller.setSleepTimer(mins) },
                                    )
                                }
                            }
                        }

                        item {
                            DrawerSectionTitle("字幕轨道与样式")
                            Spacer(modifier = Modifier.height(8.dp))
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                item {
                                    DrawerPillChip(
                                        label = "关闭字幕",
                                        selected = state.selectedSubtitleUrl == null,
                                        accent = accent,
                                        onClick = { controller.selectSubtitle(null) },
                                    )
                                }
                                items(state.subtitleOptions) { sub ->
                                    DrawerPillChip(
                                        label = sub.label,
                                        selected = state.selectedSubtitleUrl == sub.url,
                                        accent = accent,
                                        onClick = { controller.selectSubtitle(sub.url) },
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text("颜色", color = Color.White.copy(alpha = 0.75f), fontSize = 12.sp)
                                listOf(0xFFFFFFFFL, 0xFFFFEB3BL, 0xFF60A5FAL, 0xFF82D99AL).forEach { hex ->
                                    val selected = state.settings.subtitleStyle.textColorHex == hex
                                    Box(
                                        modifier = Modifier
                                            .size(22.dp)
                                            .clip(CircleShape)
                                            .background(Color(hex))
                                            .border(
                                                if (selected) 2.dp else 1.dp,
                                                if (selected) accent else Color.White.copy(alpha = 0.4f),
                                                CircleShape,
                                            )
                                            .clickable { controller.updateSubtitleStyle { it.copy(textColorHex = hex) } },
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(6.dp))
                            val sliderColors = SliderDefaults.sliderColors(
                                foregroundColor = accent,
                                backgroundColor = Color.White.copy(alpha = 0.25f),
                                thumbColor = Color.White,
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("字号 ${state.settings.subtitleStyle.fontSizeSp.toInt()}sp", color = Color.White.copy(alpha = 0.75f), fontSize = 12.sp)
                                Slider(
                                    value = state.settings.subtitleStyle.fontSizeSp,
                                    onValueChange = { sz -> controller.updateSubtitleStyle { it.copy(fontSizeSp = sz) } },
                                    valueRange = 12f..28f,
                                    colors = sliderColors,
                                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("背景 ${(state.settings.subtitleStyle.bgAlpha * 100).toInt()}%", color = Color.White.copy(alpha = 0.75f), fontSize = 12.sp)
                                Slider(
                                    value = state.settings.subtitleStyle.bgAlpha,
                                    onValueChange = { alpha -> controller.updateSubtitleStyle { it.copy(bgAlpha = alpha) } },
                                    valueRange = 0f..0.9f,
                                    colors = sliderColors,
                                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("位置", color = Color.White.copy(alpha = 0.75f), fontSize = 12.sp)
                                Slider(
                                    value = state.settings.subtitleStyle.bottomPaddingFraction,
                                    onValueChange = { frac -> controller.updateSubtitleStyle { it.copy(bottomPaddingFraction = frac) } },
                                    valueRange = 0.03f..0.25f,
                                    colors = sliderColors,
                                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                                )
                            }
                        }
                    }
                }
            }

            // Tech Info Panel
            AnimatedVisibility(
                visible = showTechPanel,
                modifier = Modifier.align(Alignment.CenterEnd),
                enter = slideInHorizontally { it },
                exit = slideOutHorizontally { it },
            ) {
                Surface(
                    modifier = Modifier.fillMaxHeight().width(320.dp),
                    color = Color(0xEB12151C),
                    shape = RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("媒体技术信息", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            Text("关闭", color = accent, modifier = Modifier.clickable { showTechPanel = false })
                        }
                        TechInfoRow("视频分辨率", state.techInfo.resolution)
                        TechInfoRow("视频编码", state.techInfo.videoMime)
                        TechInfoRow(
                            "视频解码方式",
                            "${if (state.techInfo.videoHardwareAccel) "硬解码" else "软解码"} · ${state.techInfo.videoDecoder}",
                        )
                        TechInfoRow("帧率 / 码率", "${if (state.techInfo.frameRate > 0f) "${state.techInfo.frameRate} fps" else "—"} · ${formatBitrate(state.techInfo.bitrateBps)}")
                        TechInfoRow("音频编码", state.techInfo.audioMime)
                        TechInfoRow("声道 / 采样率", "${state.techInfo.audioChannels} ch · ${state.techInfo.audioSampleRateHz} Hz")
                        TechInfoRow("音频解码器", state.techInfo.audioDecoder)
                        TechInfoRow("播放内核", "AndroidX Media3 (ExoPlayer)")
                    }
                }
            }
        }

        // Miuix SuperDialog for DLNA Cast
        SuperDialog(
            show = showDlnaDialog,
            title = "投屏到设备",
            onDismissRequest = { showDlnaDialog.value = false },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (state.isScanningDlna) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(size = 18.dp, strokeWidth = 2.dp)
                        Text("正在搜索附近设备…请确认电视与手机在同一 Wi-Fi", color = colorScheme.onSurfaceVariantSummary, fontSize = 13.sp)
                    }
                } else if (state.dlnaDevices.isEmpty()) {
                    Text("暂未发现 DLNA 设备，请确认电视端投屏功能已开启。", color = colorScheme.onSurfaceVariantSummary, fontSize = 13.sp)
                } else {
                    LazyColumn(
                        modifier = Modifier.height(160.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(state.dlnaDevices) { dev ->
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.defaultColors(color = colorScheme.secondaryContainer),
                                insideMargin = PaddingValues(12.dp),
                                onClick = {
                                    showDlnaDialog.value = false
                                    controller.castToDlna(dev)
                                },
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Rounded.Tv, contentDescription = null, tint = colorScheme.primary)
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(dev.friendlyName, color = colorScheme.onSurface, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    TextButton(
                        text = "取消",
                        onClick = { showDlnaDialog.value = false },
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        text = "重新扫描",
                        onClick = { controller.scanDlnaDevices() },
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun PlayerMenuRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
        Text(label, color = Color.White, fontSize = 13.sp)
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
    var dragging by remember { mutableStateOf(false) }
    var dragFrac by remember { mutableFloatStateOf(0f) }

    val activeFrac = if (dragging) {
        dragFrac
    } else if (durationMs > 0L) {
        (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
    } else 0f

    val bufferedFrac = if (durationMs > 0L) {
        (bufferedMs.toFloat() / durationMs).coerceIn(0f, 1f)
    } else 0f

    BoxWithConstraints(
        modifier = modifier
            .height(26.dp)
            .pointerInput(durationMs) {
                detectTapGestures { offset ->
                    if (durationMs <= 0L) return@detectTapGestures
                    val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    onSeekCommit((frac * durationMs).toLong())
                }
            }
            .pointerInput(durationMs) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        if (durationMs <= 0L) return@detectHorizontalDragGestures
                        dragging = true
                        dragFrac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        onSeekPreview((dragFrac * durationMs).toLong())
                    },
                    onDragEnd = {
                        if (dragging && durationMs > 0L) {
                            onSeekCommit((dragFrac * durationMs).toLong())
                        }
                        dragging = false
                    },
                    onDragCancel = {
                        dragging = false
                    },
                    onHorizontalDrag = { change, _ ->
                        if (!dragging || durationMs <= 0L) return@detectHorizontalDragGestures
                        change.consume()
                        dragFrac = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        onSeekPreview((dragFrac * durationMs).toLong())
                    },
                )
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val density = LocalDensity.current
        val trackWidthPx = with(density) { maxWidth.toPx() }
        val thumbSize = if (dragging) 13.dp else 10.dp
        val thumbRadiusPx = with(density) { (thumbSize / 2).toPx() }
        val thumbX = ((trackWidthPx * activeFrac) - thumbRadiusPx).roundToInt().coerceIn(0, (trackWidthPx - thumbRadiusPx * 2).roundToInt().coerceAtLeast(0))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(3.5.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Color.White.copy(alpha = 0.25f)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(bufferedFrac)
                    .fillMaxHeight()
                    .background(Color.White.copy(alpha = 0.45f)),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(activeFrac)
                    .fillMaxHeight()
                    .background(Color.White),
            )
        }

        Box(
            modifier = Modifier
                .offset { IntOffset(thumbX, 0) }
                .size(thumbSize)
                .clip(CircleShape)
                .background(Color.White),
        )
    }
}

@Composable
internal fun DrawerSectionTitle(text: String) {
    Text(
        text = text,
        color = Color.White.copy(alpha = 0.6f),
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
    )
}

@Composable
internal fun DrawerPillChip(
    label: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) accent else Color(0xFF232834))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selected) {
            Icon(MiuixIcons.Basic.Check, null, tint = Color.White, modifier = Modifier.size(14.dp))
            Spacer(modifier = Modifier.width(4.dp))
        }
        Text(
            text = label,
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

@Composable
internal fun GestureCapsulePill(state: GestureOverlayState) {
    Surface(shape = RoundedCornerShape(18.dp), color = Color(0xD814171E)) {
        when (state) {
            is GestureOverlayState.Brightness -> {
                Row(
                    modifier = Modifier.width(196.dp).padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Rounded.BrightnessHigh, null, tint = Color.White, modifier = Modifier.size(17.dp))
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color.White.copy(alpha = 0.25f)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth((state.percent / 100f).coerceIn(0f, 1f))
                                .fillMaxHeight()
                                .background(Color.White),
                        )
                    }
                    Text("${state.percent}%", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }
            is GestureOverlayState.Volume -> {
                Row(
                    modifier = Modifier.width(196.dp).padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.VolumeUp, null, tint = Color.White, modifier = Modifier.size(17.dp))
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color.White.copy(alpha = 0.25f)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth((state.percent / 100f).coerceIn(0f, 1f))
                                .fillMaxHeight()
                                .background(Color.White),
                        )
                    }
                    Text("${state.percent}%", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }
            is GestureOverlayState.Seek -> {
                Column(
                    modifier = Modifier.width(210.dp).padding(horizontal = 14.dp, vertical = 9.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Rounded.FastForward, null, tint = Color.White, modifier = Modifier.size(16.dp))
                        val deltaSec = state.deltaMs / 1000L
                        val sign = if (deltaSec >= 0) "+" else ""
                        Text(
                            text = "${formatClockMs(state.targetMs)} / ${formatClockMs(state.durationMs)} ($sign${deltaSec}s)",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    val frac = if (state.durationMs > 0L) (state.targetMs.toFloat() / state.durationMs).coerceIn(0f, 1f) else 0f
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color.White.copy(alpha = 0.25f)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(frac)
                                .fillMaxHeight()
                                .background(Color.White),
                        )
                    }
                }
            }
            is GestureOverlayState.SpeedBoost -> {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.Speed, null, tint = Color.White, modifier = Modifier.size(17.dp))
                    Text("倍速 ${state.speed}x 播放中", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }
            GestureOverlayState.Hidden -> Unit
        }
    }
}

@Composable
private fun TechInfoRow(label: String, value: String) {
    Column {
        Text(label, color = Color.White.copy(alpha = 0.6f), fontSize = 11.sp)
        Text(value, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

internal fun resolveDisplayQualityLabel(optionLabel: String, resolution: String): String {
    val isGeneric = optionLabel.isBlank() ||
        optionLabel in setOf("高清", "默认", "默认画质", "MP4 原流", "原画 HLS", "原画 DASH", "WebM 原流")
    if (!isGeneric) return optionLabel
    val parts = resolution.split("×").mapNotNull { it.trim().toIntOrNull() }
    if (parts.size == 2) {
        val w = parts[0]
        val h = parts[1]
        return when {
            h >= 2160 || w >= 3840 -> "4K"
            h >= 1440 || w >= 2560 -> "2K"
            h >= 1080 || w >= 1920 -> "1080p"
            h >= 720 || w >= 1280 -> "720p"
            h >= 480 -> "480p"
            h > 0 -> "${h}p"
            else -> "高清"
        }
    }
    return optionLabel.ifBlank { "高清" }
}

private fun buildTechSubtitleLine(info: com.zweb.browser.model.MediaTechInfo): String {
    val parts = mutableListOf<String>()
    if (info.resolution != "—") parts.add(info.resolution)
    if (info.frameRate > 0f) parts.add("${info.frameRate.toInt()}fps")
    if (info.videoMime != "—") parts.add(info.videoMime)
    return parts.joinToString(" · ")
}

internal fun readBatteryPercent(context: Context): Int {
    val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
    return if (level >= 0 && scale > 0) ((level * 100f) / scale).toInt() else 100
}

internal fun formatClockMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%02d:%02d", m, s)
}

private fun formatNetworkSpeed(bytesPerSec: Long): String {
    if (bytesPerSec <= 0L) return "0 KB/s"
    val kb = bytesPerSec / 1024.0
    return if (kb >= 1024.0) String.format(Locale.US, "%.1f MB/s", kb / 1024.0)
    else String.format(Locale.US, "%.1f KB/s", kb)
}

private fun formatBitrate(bps: Long): String {
    if (bps <= 0L) return "—"
    return String.format(Locale.US, "%.2f Mbps", bps / 1_000_000.0)
}

internal fun currentClock(): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
