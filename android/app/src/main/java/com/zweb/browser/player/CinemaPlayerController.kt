package com.zweb.browser.player

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import com.zweb.browser.model.AspectRatioMode
import com.zweb.browser.model.MediaTechInfo
import com.zweb.browser.model.PlayerSettings
import com.zweb.browser.model.QualityOption
import com.zweb.browser.model.RepeatModeOption
import com.zweb.browser.model.SubtitleOption
import com.zweb.browser.model.SubtitleStyleConfig
import com.zweb.browser.proxy.LocalMediaProxy
import com.zweb.browser.service.SharedPlaybackHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class CinemaPlayerState(
    val title: String = "",
    val posterUrl: String = "",
    val currentStreamUrl: String = "",
    val currentSessionId: String? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = true,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val bufferedMs: Long = 0L,
    val liveBytesPerSec: Long = 0L,
    val settings: PlayerSettings = PlayerSettings(),
    val qualityOptions: List<QualityOption> = emptyList(),
    val selectedQualityId: String = "",
    val subtitleOptions: List<SubtitleOption> = emptyList(),
    val selectedSubtitleUrl: String? = null,
    val techInfo: MediaTechInfo = MediaTechInfo(),
    val toastMessage: String? = null,
    val errorMessage: String? = null,
    val dlnaDevices: List<DlnaDevice> = emptyList(),
    val isScanningDlna: Boolean = false,
)

/**
 * Single-engine Media3 ExoPlayer controller powering CinemaPlayerScreen, PiP,
 * background audio, real decoder telemetry, and DLNA casting.
 */
@OptIn(UnstableApi::class)
class CinemaPlayerController(
    private val context: Context,
    private val scope: CoroutineScope,
) {
    private val loadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(
            15_000,
            50_000,
            500,
            1_000,
        )
        .build()

    val exoPlayer: ExoPlayer = ExoPlayer.Builder(context)
        .setLoadControl(loadControl)
        .build()
        .also {
            SharedPlaybackHolder.player = it
        }

    private val bandwidthMeter = DefaultBandwidthMeter.getSingletonInstance(context)
    private val _state = MutableStateFlow(CinemaPlayerState())
    val state: StateFlow<CinemaPlayerState> = _state.asStateFlow()

    @Volatile
    private var measuredLoadBytesPerSec: Long = 0L
    private var tickerJob: Job? = null
    private var sleepJob: Job? = null

    private data class PlaybackRequest(
        val streamUrl: String,
        val title: String,
        val posterUrl: String,
        val qualities: List<QualityOption>,
        val selectedQualityId: String,
        val subtitles: List<SubtitleOption>,
        val sessionId: String?,
        val mimeType: String?,
        val audioUrl: String?,
        val directFallbackUrl: String?,
        val referer: String,
        val userAgent: String,
        val cookie: String,
    )

    private var lastRequest: PlaybackRequest? = null
    private var triedDirectFallback: Boolean = false

    init {
        exoPlayer.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                updatePlaybackSnapshot(isBuffering = playbackState == Player.STATE_BUFFERING && _state.value.errorMessage == null)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                updatePlaybackSnapshot(isBuffering = exoPlayer.playbackState == Player.STATE_BUFFERING && _state.value.errorMessage == null)
            }

            override fun onPlayerError(error: PlaybackException) {
                Log.e("ZBrowserPlayer", "Playback error (${error.errorCodeName}): ${error.message}", error)
                val req = lastRequest
                val fallback = req?.directFallbackUrl
                if (req != null && !triedDirectFallback && !fallback.isNullOrBlank() && fallback != _state.value.currentStreamUrl) {
                    triedDirectFallback = true
                    showToast("正在尝试直连播放…")
                    preparePlayback(
                        streamUrl = fallback,
                        title = req.title,
                        posterUrl = req.posterUrl,
                        qualities = req.qualities,
                        selectedQualityId = req.selectedQualityId,
                        subtitles = req.subtitles,
                        sessionId = req.sessionId,
                        mimeType = req.mimeType,
                        audioUrl = req.audioUrl,
                        referer = req.referer,
                        userAgent = req.userAgent,
                        cookie = req.cookie,
                        startPositionMs = exoPlayer.currentPosition.coerceAtLeast(0L),
                    )
                    return
                }
                _state.value = _state.value.copy(
                    isBuffering = false,
                    isPlaying = false,
                    errorMessage = "无法播放该视频 (${error.errorCodeName})：${error.cause?.message ?: error.message ?: "视频流不可访问或受加密保护"}",
                )
            }

            override fun onTracksChanged(tracks: Tracks) {
                extractTrackFormats(tracks)
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                val cur = _state.value.techInfo
                if (videoSize.width > 0 && videoSize.height > 0) {
                    _state.value = _state.value.copy(
                        techInfo = cur.copy(resolution = "${videoSize.width} × ${videoSize.height}")
                    )
                    syncDetectedResolutionToQuality(videoSize.width, videoSize.height)
                }
            }
        })

        exoPlayer.addAnalyticsListener(object : AnalyticsListener {
            override fun onVideoDecoderInitialized(
                eventTime: AnalyticsListener.EventTime,
                decoderName: String,
                initializedTimestampMs: Long,
                initializationDurationMs: Long,
            ) {
                val isHardware = !decoderName.contains("c2.android.", ignoreCase = true) &&
                    !decoderName.contains("OMX.google.", ignoreCase = true) &&
                    !decoderName.contains("ffmpeg", ignoreCase = true)
                val cur = _state.value.techInfo
                _state.value = _state.value.copy(
                    techInfo = cur.copy(
                        videoDecoder = decoderName,
                        videoHardwareAccel = isHardware,
                    )
                )
            }

            override fun onAudioDecoderInitialized(
                eventTime: AnalyticsListener.EventTime,
                decoderName: String,
                initializedTimestampMs: Long,
                initializationDurationMs: Long,
            ) {
                val cur = _state.value.techInfo
                _state.value = _state.value.copy(
                    techInfo = cur.copy(audioDecoder = decoderName)
                )
            }

            override fun onVideoInputFormatChanged(
                eventTime: AnalyticsListener.EventTime,
                format: Format,
                decoderReuseEvaluation: DecoderReuseEvaluation?,
            ) {
                val cur = _state.value.techInfo
                _state.value = _state.value.copy(
                    techInfo = cur.copy(
                        resolution = if (format.width > 0 && format.height > 0) "${format.width} × ${format.height}" else cur.resolution,
                        frameRate = if (format.frameRate > 0f) format.frameRate else cur.frameRate,
                        videoMime = format.sampleMimeType ?: cur.videoMime,
                        bitrateBps = if (format.bitrate > 0) format.bitrate.toLong() else cur.bitrateBps,
                    )
                )
                if (format.width > 0 && format.height > 0) {
                    syncDetectedResolutionToQuality(format.width, format.height)
                }
            }

            override fun onLoadCompleted(
                eventTime: AnalyticsListener.EventTime,
                loadEventInfo: LoadEventInfo,
                mediaLoadData: MediaLoadData,
            ) {
                if (loadEventInfo.bytesLoaded > 0 && loadEventInfo.loadDurationMs > 0) {
                    measuredLoadBytesPerSec = (loadEventInfo.bytesLoaded * 1000L) / loadEventInfo.loadDurationMs
                }
            }
        })

        startTicker()
    }

    fun playMedia(
        streamUrl: String,
        title: String,
        posterUrl: String,
        qualities: List<QualityOption>,
        selectedQualityId: String,
        subtitles: List<SubtitleOption>,
        sessionId: String? = null,
        startPositionMs: Long = 0L,
        mimeType: String? = null,
        audioUrl: String? = null,
        directFallbackUrl: String? = null,
        referer: String = "",
        userAgent: String = "",
        cookie: String = "",
    ) {
        triedDirectFallback = false
        lastRequest = PlaybackRequest(
            streamUrl = streamUrl,
            title = title,
            posterUrl = posterUrl,
            qualities = qualities,
            selectedQualityId = selectedQualityId,
            subtitles = subtitles,
            sessionId = sessionId,
            mimeType = mimeType,
            audioUrl = audioUrl,
            directFallbackUrl = directFallbackUrl,
            referer = referer,
            userAgent = userAgent,
            cookie = cookie,
        )
        preparePlayback(
            streamUrl = streamUrl,
            title = title,
            posterUrl = posterUrl,
            qualities = qualities,
            selectedQualityId = selectedQualityId,
            subtitles = subtitles,
            sessionId = sessionId,
            mimeType = mimeType,
            audioUrl = audioUrl,
            referer = referer,
            userAgent = userAgent,
            cookie = cookie,
            startPositionMs = startPositionMs,
        )
    }

    private fun preparePlayback(
        streamUrl: String,
        title: String,
        posterUrl: String,
        qualities: List<QualityOption>,
        selectedQualityId: String,
        subtitles: List<SubtitleOption>,
        sessionId: String?,
        mimeType: String?,
        audioUrl: String?,
        referer: String,
        userAgent: String,
        cookie: String,
        startPositionMs: Long,
    ) {
        val subtitleConfigs = subtitles.map { sub ->
            val subMime = when {
                sub.url.contains(".srt", ignoreCase = true) -> MimeTypes.APPLICATION_SUBRIP
                sub.url.contains(".ass", ignoreCase = true) || sub.url.contains(".ssa", ignoreCase = true) -> MimeTypes.TEXT_SSA
                else -> MimeTypes.TEXT_VTT
            }
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(sub.url))
                .setMimeType(subMime)
                .setLanguage(sub.lang.ifBlank { "und" })
                .setLabel(sub.label)
                .setSelectionFlags(if (sub.isDefault) C.SELECTION_FLAG_DEFAULT else 0)
                .build()
        }

        val itemBuilder = MediaItem.Builder()
            .setUri(streamUrl)
            .setSubtitleConfigurations(subtitleConfigs)
        if (!mimeType.isNullOrBlank()) {
            itemBuilder.setMimeType(mimeType)
        }
        val item = itemBuilder.build()

        val httpHeaders = mutableMapOf<String, String>()
        if (referer.isNotBlank()) httpHeaders["Referer"] = referer
        if (cookie.isNotBlank()) httpHeaders["Cookie"] = cookie
        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(30_000)
        if (userAgent.isNotBlank()) {
            httpFactory.setUserAgent(userAgent)
        }
        if (httpHeaders.isNotEmpty()) {
            httpFactory.setDefaultRequestProperties(httpHeaders)
        }
        val dataSourceFactory = DefaultDataSource.Factory(context, httpFactory)
        val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory)
        val primarySource = mediaSourceFactory.createMediaSource(item)
        val finalSource = if (!audioUrl.isNullOrBlank()) {
            val audioItem = MediaItem.Builder().setUri(audioUrl).build()
            MergingMediaSource(primarySource, mediaSourceFactory.createMediaSource(audioItem))
        } else {
            primarySource
        }

        measuredLoadBytesPerSec = 0L
        _state.value = _state.value.copy(
            title = title,
            posterUrl = posterUrl,
            currentStreamUrl = streamUrl,
            currentSessionId = sessionId,
            isBuffering = true,
            errorMessage = null,
            qualityOptions = qualities,
            selectedQualityId = selectedQualityId,
            subtitleOptions = subtitles,
            selectedSubtitleUrl = subtitles.firstOrNull { it.isDefault }?.url,
        )

        exoPlayer.setMediaSource(finalSource, startPositionMs)
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
    }

    fun retryCurrent() {
        val req = lastRequest ?: return
        triedDirectFallback = false
        preparePlayback(
            streamUrl = req.streamUrl,
            title = req.title,
            posterUrl = req.posterUrl,
            qualities = req.qualities,
            selectedQualityId = req.selectedQualityId,
            subtitles = req.subtitles,
            sessionId = req.sessionId,
            mimeType = req.mimeType,
            audioUrl = req.audioUrl,
            referer = req.referer,
            userAgent = req.userAgent,
            cookie = req.cookie,
            startPositionMs = exoPlayer.currentPosition.coerceAtLeast(0L),
        )
    }

    fun pause() {
        if (exoPlayer.isPlaying) exoPlayer.pause()
        exoPlayer.playWhenReady = false
    }

    fun switchQuality(option: QualityOption) {
        val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
        val prev = lastRequest
        playMedia(
            streamUrl = option.url,
            title = _state.value.title,
            posterUrl = _state.value.posterUrl,
            qualities = _state.value.qualityOptions,
            selectedQualityId = option.id,
            subtitles = _state.value.subtitleOptions,
            sessionId = _state.value.currentSessionId,
            startPositionMs = pos,
            mimeType = prev?.mimeType,
            audioUrl = option.audioUrl,
            referer = prev?.referer.orEmpty(),
            userAgent = prev?.userAgent.orEmpty(),
            cookie = prev?.cookie.orEmpty(),
        )
        showToast("画质: ${option.label}")
    }

    fun selectSubtitle(url: String?) {
        val builder = exoPlayer.trackSelectionParameters.buildUpon()
        if (url == null) {
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            showToast("字幕: 关闭")
        } else {
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            val label = _state.value.subtitleOptions.firstOrNull { it.url == url }?.label ?: "已开启"
            showToast("字幕: $label")
        }
        exoPlayer.trackSelectionParameters = builder.build()
        _state.value = _state.value.copy(selectedSubtitleUrl = url)
    }

    fun setSpeed(speed: Float) {
        exoPlayer.setPlaybackSpeed(speed)
        _state.value = _state.value.copy(settings = _state.value.settings.copy(speed = speed))
    }

    fun applyGesturePreferences(swipeEnabled: Boolean, longPressSpeed: Float) {
        _state.value = _state.value.copy(
            settings = _state.value.settings.copy(
                swipeGestureEnabled = swipeEnabled,
                longPressSpeed = longPressSpeed,
            )
        )
    }

    fun setAspectRatio(mode: AspectRatioMode) {
        _state.value = _state.value.copy(settings = _state.value.settings.copy(aspectRatio = mode))
        showToast("比例: ${mode.label}")
    }

    fun setRepeatMode(mode: RepeatModeOption) {
        exoPlayer.repeatMode = when (mode) {
            RepeatModeOption.OFF -> Player.REPEAT_MODE_OFF
            RepeatModeOption.ONE -> Player.REPEAT_MODE_ONE
        }
        _state.value = _state.value.copy(settings = _state.value.settings.copy(repeatMode = mode))
    }

    fun setSleepTimer(minutes: Int) {
        sleepJob?.cancel()
        _state.value = _state.value.copy(settings = _state.value.settings.copy(sleepTimerMinutes = minutes))
        if (minutes > 0) {
            sleepJob = scope.launch {
                delay(minutes * 60_000L)
                exoPlayer.pause()
                _state.value = _state.value.copy(settings = _state.value.settings.copy(sleepTimerMinutes = 0))
            }
            showToast("睡眠定时: ${minutes}分钟")
        } else {
            showToast("睡眠定时: 关闭")
        }
    }

    fun toggleSkipIntroOutro() {
        val next = !_state.value.settings.skipIntroOutro
        _state.value = _state.value.copy(settings = _state.value.settings.copy(skipIntroOutro = next))
        if (next && exoPlayer.currentPosition < 85_000L && exoPlayer.duration > 180_000L) {
            exoPlayer.seekTo(90_000L)
            showToast("已跳过片头 90 秒")
        }
    }

    fun updateSubtitleStyle(transform: (SubtitleStyleConfig) -> SubtitleStyleConfig) {
        val cur = _state.value.settings
        _state.value = _state.value.copy(
            settings = cur.copy(subtitleStyle = transform(cur.subtitleStyle))
        )
    }

    fun togglePlayPause() {
        if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
    }

    fun seekTo(ms: Long) {
        exoPlayer.seekTo(ms.coerceIn(0L, exoPlayer.duration.coerceAtLeast(0L)))
        updatePlaybackSnapshot(exoPlayer.playbackState == Player.STATE_BUFFERING)
    }

    fun scanDlnaDevices() {
        scope.launch {
            _state.value = _state.value.copy(isScanningDlna = true)
            val devices = DlnaCastManager.discoverDevices()
            _state.value = _state.value.copy(dlnaDevices = devices, isScanningDlna = false)
        }
    }

    fun castToDlna(device: DlnaDevice) {
        scope.launch {
            val sessionId = _state.value.currentSessionId
            val castUrl = if (!sessionId.isNullOrBlank()) {
                LocalMediaProxy.startLanRelayForCast(sessionId) ?: _state.value.currentStreamUrl
            } else {
                _state.value.currentStreamUrl
            }
            val ok = DlnaCastManager.castMedia(device, castUrl, _state.value.title)
            if (ok) {
                exoPlayer.pause()
                showToast("已投屏至 ${device.friendlyName}")
            } else {
                showToast("投屏失败，请检查 Wi-Fi 与电视")
            }
        }
    }

    fun showToast(message: String) {
        _state.value = _state.value.copy(toastMessage = message)
        scope.launch {
            delay(1800L)
            if (_state.value.toastMessage == message) {
                _state.value = _state.value.copy(toastMessage = null)
            }
        }
    }

    private fun extractTrackFormats(tracks: Tracks) {
        val cur = _state.value.techInfo
        var res = cur.resolution
        var fps = cur.frameRate
        var vMime = cur.videoMime
        var aMime = cur.audioMime
        var aChannels = cur.audioChannels
        var aRate = cur.audioSampleRateHz
        var bitrate = cur.bitrateBps

        for (group in tracks.groups) {
            if (!group.isSelected) continue
            for (i in 0 until group.length) {
                if (!group.isTrackSelected(i)) continue
                val fmt = group.getTrackFormat(i)
                when (group.type) {
                    C.TRACK_TYPE_VIDEO -> {
                        if (fmt.width > 0 && fmt.height > 0) {
                            res = "${fmt.width} × ${fmt.height}"
                            syncDetectedResolutionToQuality(fmt.width, fmt.height)
                        }
                        if (fmt.frameRate > 0f) fps = fmt.frameRate
                        vMime = fmt.sampleMimeType ?: vMime
                        if (fmt.bitrate > 0) bitrate = fmt.bitrate.toLong()
                    }
                    C.TRACK_TYPE_AUDIO -> {
                        aMime = fmt.sampleMimeType ?: aMime
                        aChannels = fmt.channelCount.coerceAtLeast(0)
                        aRate = fmt.sampleRate.coerceAtLeast(0)
                    }
                }
            }
        }
        _state.value = _state.value.copy(
            techInfo = cur.copy(
                resolution = res,
                frameRate = fps,
                videoMime = vMime,
                audioMime = aMime,
                audioChannels = aChannels,
                audioSampleRateHz = aRate,
                bitrateBps = bitrate,
            )
        )
    }

    private fun syncDetectedResolutionToQuality(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val resLabel = formatResolutionBadge(width, height)
        val curState = _state.value
        val selectedId = curState.selectedQualityId
        var changed = false
        val updated = curState.qualityOptions.map { q ->
            val isGeneric = q.label.isBlank() ||
                q.label in setOf("高清", "默认", "默认画质", "MP4 原流", "原画 HLS", "原画 DASH", "WebM 原流")
            if (q.id == selectedId && isGeneric) {
                changed = true
                q.copy(label = resLabel, width = width, height = height)
            } else {
                q
            }
        }
        if (changed) {
            _state.value = curState.copy(qualityOptions = updated)
        }
    }

    private fun formatResolutionBadge(width: Int, height: Int): String = when {
        height >= 2160 || width >= 3840 -> "4K"
        height >= 1440 || width >= 2560 -> "2K"
        height >= 1080 || width >= 1920 -> "1080p"
        height >= 720 || width >= 1280 -> "720p"
        height >= 480 -> "480p"
        height > 0 -> "${height}p"
        else -> "高清"
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch(Dispatchers.Main) {
            while (isActive) {
                updatePlaybackSnapshot(exoPlayer.playbackState == Player.STATE_BUFFERING)
                delay(400L)
            }
        }
    }

    private fun updatePlaybackSnapshot(isBuffering: Boolean) {
        val throughput = if (measuredLoadBytesPerSec > 0L) measuredLoadBytesPerSec else (bandwidthMeter.bitrateEstimate / 8L)
        _state.value = _state.value.copy(
            isPlaying = exoPlayer.isPlaying,
            isBuffering = isBuffering,
            positionMs = exoPlayer.currentPosition.coerceAtLeast(0L),
            durationMs = exoPlayer.duration.coerceAtLeast(0L),
            bufferedMs = exoPlayer.bufferedPosition.coerceAtLeast(0L),
            liveBytesPerSec = throughput.coerceAtLeast(0L),
        )
    }

    fun release() {
        tickerJob?.cancel()
        sleepJob?.cancel()
        exoPlayer.release()
        if (SharedPlaybackHolder.player === exoPlayer) {
            SharedPlaybackHolder.player = null
        }
    }
}
