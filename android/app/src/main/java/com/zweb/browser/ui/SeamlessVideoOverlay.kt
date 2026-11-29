package com.zweb.browser.ui

import android.app.Activity
import android.content.Context
import android.media.AudioManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zweb.browser.model.ActivePageVideoState
import com.zweb.browser.model.AspectRatioMode
import com.zweb.browser.model.GestureOverlayState
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.ProgressIndicatorDefaults
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.icons.useful.Back
import top.yukonga.miuix.kmp.icon.icons.useful.Pause
import top.yukonga.miuix.kmp.icon.icons.useful.Play
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Transparent Cinema HUD + axis-locked gesture overlay rendered directly over the live
 * expanded webpage `<video>` inside GeckoView/WebView for zero-buffer fullscreen switching.
 */
@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
fun SeamlessVideoOverlay(
    videoState: ActivePageVideoState,
    fallbackTitle: String,
    swipeGestureEnabled: Boolean,
    longPressSpeed: Float,
    onExit: () -> Unit,
    onTogglePlay: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSeekBy: (Long) -> Unit,
    onSetSpeed: (Float) -> Unit,
    onSetAspect: (AspectRatioMode) -> Unit,
    onSetLoop: (Boolean) -> Unit,
    onDownload: () -> Unit,
    onBackgroundAudio: () -> Unit,
    onPip: () -> Unit,
    onSwitchToExoPlayer: () -> Unit,
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val accent = MiuixTheme.colorScheme.primary

    var hudVisible by remember { mutableStateOf(true) }
    var isLocked by remember { mutableStateOf(false) }
    var lockRevealTick by remember { mutableIntStateOf(0) }
    var showControlDrawer by remember { mutableStateOf(false) }
    var aspectMode by remember { mutableStateOf(AspectRatioMode.FIT) }
    var loopEnabled by remember { mutableStateOf(false) }
    var selectedSpeed by remember { mutableFloatStateOf(videoState.playbackRate.coerceIn(0.25f, 4.0f)) }
    var speedBeforeBoost by remember { mutableFloatStateOf(1.0f) }
    var gestureOverlay by remember { mutableStateOf<GestureOverlayState>(GestureOverlayState.Hidden) }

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
    var toastText by remember { mutableStateOf<String?>(null) }

    val posMs = (videoState.currentTimeSec * 1000.0).toLong().coerceAtLeast(0L)
    val durMs = (videoState.durationSec * 1000.0).toLong().coerceAtLeast(0L)
    val bufferedMs = (videoState.bufferedSec * 1000.0).toLong().coerceAtLeast(posMs)

    val latestPosMs by rememberUpdatedState(posMs)
    val latestDurMs by rememberUpdatedState(durMs)
    val latestLocked by rememberUpdatedState(isLocked)
    val latestDrawerOpen by rememberUpdatedState(showControlDrawer)
    val latestSpeed by rememberUpdatedState(selectedSpeed)

    LaunchedEffect(videoState.playbackRate) {
        if (gestureOverlay !is GestureOverlayState.SpeedBoost) {
            selectedSpeed = videoState.playbackRate.coerceIn(0.25f, 4.0f)
        }
    }

    LaunchedEffect(toastText) {
        if (toastText != null) {
            delay(1800L)
            toastText = null
        }
    }

    LaunchedEffect(hudVisible, videoState.playing, isLocked, showControlDrawer, isDraggingSeek) {
        if (hudVisible && videoState.playing && !isLocked && !showControlDrawer && !isDraggingSeek) {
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

    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(longPressSpeed) {
                    detectTapGestures(
                        onTap = {
                            if (latestDrawerOpen) {
                                showControlDrawer = false
                            } else {
                                hudVisible = !hudVisible
                                if (latestLocked && hudVisible) lockRevealTick++
                            }
                        },
                        onDoubleTap = { offset ->
                            if (latestLocked || latestDrawerOpen) return@detectTapGestures
                            when {
                                offset.x < size.width * 0.30f -> {
                                    onSeekBy(-10_000L)
                                    toastText = "快退 10 秒"
                                }
                                offset.x > size.width * 0.70f -> {
                                    onSeekBy(10_000L)
                                    toastText = "快进 10 秒"
                                }
                                else -> onTogglePlay()
                            }
                        },
                        onLongPress = {
                            if (!latestLocked && !latestDrawerOpen) {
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
                            if (latestLocked || latestDrawerOpen) {
                                mode = -1
                                return@detectDragGestures
                            }
                            mode = 0
                            startX = offset.x
                            totalDx = 0f
                            totalDy = 0f
                            dragSeekTargetMs = latestPosMs
                            isDraggingSeek = false
                        },
                        onDragEnd = {
                            if (mode == 3) {
                                onSeekTo(dragSeekTargetMs)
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
                                    val dur = latestDurMs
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
                                        deltaMs = dragSeekTargetMs - latestPosMs,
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

        if (videoState.isBuffering) {
            CircularProgressIndicator(
                colors = ProgressIndicatorDefaults.progressIndicatorColors(foregroundColor = Color.White),
                strokeWidth = 2.5.dp,
                size = 32.dp,
                modifier = Modifier.align(Alignment.Center),
            )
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

        toastText?.let { msg ->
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

            AnimatedVisibility(
                visible = hudVisible && !isLocked && !videoState.isBuffering && !showControlDrawer,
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
                            .clickable { onSeekBy(-10_000L) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Replay10, contentDescription = "快退10秒", tint = Color.White, modifier = Modifier.size(28.dp))
                    }

                    Box(
                        modifier = Modifier
                            .size(58.dp)
                            .clip(CircleShape)
                            .background(Color(0x5A000000))
                            .clickable { onTogglePlay() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (videoState.playing) MiuixIcons.Useful.Pause else MiuixIcons.Useful.Play,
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
                            .clickable { onSeekBy(10_000L) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Forward10, contentDescription = "快进10秒", tint = Color.White, modifier = Modifier.size(28.dp))
                    }
                }
            }

            AnimatedVisibility(
                visible = hudVisible && !isLocked && !showControlDrawer,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    val displayTitle = videoState.title.ifBlank { fallbackTitle }.ifBlank { "网页视频" }
                    val resText = if (videoState.videoWidth > 0 && videoState.videoHeight > 0) {
                        "${videoState.videoWidth} × ${videoState.videoHeight}"
                    } else ""
                    val qLabel = resolveDisplayQualityLabel("", resText)

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter)
                            .background(Brush.verticalGradient(listOf(Color(0xB3000000), Color.Transparent)))
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = onExit) {
                            Icon(MiuixIcons.Useful.Back, contentDescription = "退出全屏", tint = Color.White)
                        }
                        Text(
                            text = displayTitle,
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                        )
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = Color.White.copy(alpha = 0.14f),
                        ) {
                            Text(
                                text = "零缓冲",
                                color = Color.White.copy(alpha = 0.86f),
                                fontSize = 10.sp,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = currentClock(),
                            color = Color.White.copy(alpha = 0.85f),
                            fontSize = 12.sp,
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(Icons.Rounded.BatteryFull, contentDescription = null, tint = Color.White.copy(alpha = 0.78f), modifier = Modifier.size(15.dp))
                        Text(
                            text = "$batteryPct%",
                            color = Color.White.copy(alpha = 0.78f),
                            fontSize = 11.sp,
                            modifier = Modifier.padding(start = 2.dp, end = 4.dp),
                        )
                        IconButton(onClick = { showControlDrawer = true }) {
                            Icon(Icons.Rounded.Tune, contentDescription = "更多控制", tint = Color.White, modifier = Modifier.size(21.dp))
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
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = resText.ifBlank { qLabel },
                                color = Color.White.copy(alpha = 0.7f),
                                fontSize = 11.sp,
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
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
                                    text = "${selectedSpeed}x",
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { showControlDrawer = true }
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                                Text(
                                    text = aspectMode.label,
                                    color = Color.White.copy(alpha = 0.9f),
                                    fontSize = 12.sp,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            val list = listOf(AspectRatioMode.FIT, AspectRatioMode.FILL, AspectRatioMode.STRETCH)
                                            val next = list[(list.indexOf(aspectMode) + 1) % list.size]
                                            aspectMode = next
                                            onSetAspect(next)
                                            toastText = "画面比例：${next.label}"
                                        }
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                                IconButton(onClick = onDownload, minWidth = 34.dp, minHeight = 34.dp) {
                                    Icon(Icons.Rounded.Download, contentDescription = "下载视频", tint = Color.White, modifier = Modifier.size(20.dp))
                                }
                                IconButton(onClick = { showControlDrawer = true }, minWidth = 34.dp, minHeight = 34.dp) {
                                    Icon(Icons.Rounded.Tune, contentDescription = "播放设置", tint = Color.White, modifier = Modifier.size(20.dp))
                                }
                            }
                        }

                        val shownPosMs = if (isDraggingSeek) dragSeekTargetMs else posMs
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            IconButton(onClick = onTogglePlay, minWidth = 30.dp, minHeight = 30.dp) {
                                Icon(
                                    imageVector = if (videoState.playing) MiuixIcons.Useful.Pause else MiuixIcons.Useful.Play,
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
                                bufferedMs = bufferedMs,
                                durationMs = durMs,
                                onSeekPreview = { target ->
                                    isDraggingSeek = true
                                    dragSeekTargetMs = target
                                },
                                onSeekCommit = { target ->
                                    onSeekTo(target)
                                    isDraggingSeek = false
                                },
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = formatClockMs(durMs),
                                color = Color.White.copy(alpha = 0.75f),
                                fontSize = 12.sp,
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = showControlDrawer,
                modifier = Modifier.align(Alignment.CenterEnd),
                enter = slideInHorizontally { it },
                exit = slideOutHorizontally { it },
            ) {
                Surface(
                    modifier = Modifier.fillMaxHeight().width(280.dp),
                    color = Color(0xEB12151C),
                    shape = RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp),
                ) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp, vertical = 16.dp)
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
                                Text("播放控制", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    text = "关闭",
                                    color = accent,
                                    fontSize = 13.sp,
                                    modifier = Modifier.clickable { showControlDrawer = false },
                                )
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
                                        selected = abs(selectedSpeed - spd) < 0.01f,
                                        accent = accent,
                                        onClick = {
                                            selectedSpeed = spd
                                            onSetSpeed(spd)
                                        },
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
                                listOf(AspectRatioMode.FIT, AspectRatioMode.FILL, AspectRatioMode.STRETCH).forEach { mode ->
                                    DrawerPillChip(
                                        label = mode.label,
                                        selected = aspectMode == mode,
                                        accent = accent,
                                        onClick = {
                                            aspectMode = mode
                                            onSetAspect(mode)
                                        },
                                    )
                                }
                            }
                        }

                        item {
                            DrawerSectionTitle("高级功能")
                            Spacer(modifier = Modifier.height(8.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                DrawerPillChip(
                                    label = "循环播放",
                                    selected = loopEnabled,
                                    accent = accent,
                                    onClick = {
                                        loopEnabled = !loopEnabled
                                        onSetLoop(loopEnabled)
                                    },
                                )
                                DrawerPillChip(
                                    label = "后台音频",
                                    selected = false,
                                    accent = accent,
                                    onClick = {
                                        showControlDrawer = false
                                        onBackgroundAudio()
                                    },
                                )
                                DrawerPillChip(
                                    label = "画中画",
                                    selected = false,
                                    accent = accent,
                                    onClick = {
                                        showControlDrawer = false
                                        onPip()
                                    },
                                )
                                DrawerPillChip(
                                    label = "下载视频",
                                    selected = false,
                                    accent = accent,
                                    onClick = {
                                        showControlDrawer = false
                                        onDownload()
                                    },
                                )
                            }
                        }

                        item {
                            DrawerSectionTitle("专业播放器 / 投屏")
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0xFF232834))
                                    .clickable {
                                        showControlDrawer = false
                                        onSwitchToExoPlayer()
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(Icons.Rounded.Cast, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                                Column {
                                    Text("原生解码 / 投屏 (ExoPlayer)", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    Text("用于 DLNA 投屏、多音轨/字幕或硬解信息", color = Color.White.copy(alpha = 0.6f), fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
