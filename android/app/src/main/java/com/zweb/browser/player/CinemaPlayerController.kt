package com.zweb.browser.player

import android.content.Context
import android.net.Uri
import android.util.Log
import android.webkit.CookieManager
import androidx.annotation.OptIn
import androidx.compose.runtime.Immutable
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.text.Cue
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import com.zweb.browser.browser.MediaSniffRules
import com.zweb.browser.model.AspectRatioMode
import com.zweb.browser.model.AudioTrackOption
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
import kotlinx.coroutines.withContext
import java.util.UUID

@Immutable
data class PlaybackProgressState(
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val bufferedMs: Long = 0L,
    val liveBytesPerSec: Long = 0L,
)

@Immutable
data class CinemaPlayerState(
    val title: String = "",
    val posterUrl: String = "",
    val currentStreamUrl: String = "",
    val currentSessionId: String? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = true,
    val settings: PlayerSettings = PlayerSettings(),
    val qualityOptions: List<QualityOption> = emptyList(),
    val selectedQualityId: String = "",
    val subtitleOptions: List<SubtitleOption> = emptyList(),
    val selectedSubtitleUrl: String? = null,
    /** Non-null while an external subtitle is being fetched/parsed. */
    val subtitleLoadingUrl: String? = null,
    val audioTrackOptions: List<AudioTrackOption> = emptyList(),
    val selectedAudioTrackId: String = "",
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
            20_000,
            60_000,
            250,
            500,
        )
        .setBackBuffer(30_000, true)
        .build()

    @Volatile
    private var exoPlayerInitialized = false

    val exoPlayer: ExoPlayer by lazy(LazyThreadSafetyMode.NONE) {
        ExoPlayer.Builder(context)
            .setLoadControl(loadControl)
            .build()
            .also {
                exoPlayerInitialized = true
                it.setSeekParameters(SeekParameters.CLOSEST_SYNC)
                // Keep Media3's built-in text renderer disabled once up front; external subtitles are
                // fetched and rendered out-of-band so toggling tracks never triggers ExoPlayer rebuffering.
                it.trackSelectionParameters = it.trackSelectionParameters.buildUpon()
                    .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    .build()
                attachPlayerListeners(it)
                SharedPlaybackHolder.attachPrimaryPlayer(it)
            }
    }

    private val bandwidthMeter by lazy(LazyThreadSafetyMode.NONE) {
        DefaultBandwidthMeter.getSingletonInstance(context)
    }
    private val _state = MutableStateFlow(CinemaPlayerState())
    val state: StateFlow<CinemaPlayerState> = _state.asStateFlow()

    private val _progressState = MutableStateFlow(PlaybackProgressState())
    val progressState: StateFlow<PlaybackProgressState> = _progressState.asStateFlow()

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

    // Out-of-band subtitle rendering (see ExternalSubtitleLoader)
    private val _externalCues = MutableStateFlow<List<Cue>>(emptyList())
    /** Cues to draw on the PlayerView's SubtitleView for the current position. */
    val externalCues: StateFlow<List<Cue>> = _externalCues.asStateFlow()
    private var activeTimedCues: List<TimedCues> = emptyList()
    private var subtitleLoadJob: Job? = null
    private var cueTickerJob: Job? = null

    // WebView fullscreen overlay subtitles (zero video reload/rebuffering)
    private val _webSelectedSubtitleUrl = MutableStateFlow<String?>(null)
    val webSelectedSubtitleUrl: StateFlow<String?> = _webSelectedSubtitleUrl.asStateFlow()
    private val _webSubtitleLoadingUrl = MutableStateFlow<String?>(null)
    val webSubtitleLoadingUrl: StateFlow<String?> = _webSubtitleLoadingUrl.asStateFlow()
    private val _webSubtitleUserDismissed = MutableStateFlow(false)
    val webSubtitleUserDismissed: StateFlow<Boolean> = _webSubtitleUserDismissed.asStateFlow()
    private val _webTimedCues = MutableStateFlow<List<TimedCues>>(emptyList())
    val webTimedCues: StateFlow<List<TimedCues>> = _webTimedCues.asStateFlow()
    private val _webLocalSubtitles = MutableStateFlow<List<SubtitleOption>>(emptyList())
    val webLocalSubtitles: StateFlow<List<SubtitleOption>> = _webLocalSubtitles.asStateFlow()
    private var webSubtitleLoadJob: Job? = null
    private var userDisabledSubtitleForTitle: String? = null
    private val userPickedLocalSubtitleUris = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    var onSubtitleStyleChanged: ((SubtitleStyleConfig) -> Unit)? = null

    private val _isPortraitVideo = MutableStateFlow(false)
    /** True when the current video is taller than wide (after rotation / pixel aspect), e.g. short-video sites. */
    val isPortraitVideo: StateFlow<Boolean> = _isPortraitVideo.asStateFlow()

    /** Pre-seed orientation from sniffed dimensions so fullscreen opens in the right orientation immediately. */
    fun hintVideoSize(width: Int, height: Int) {
        if (width > 0 && height > 0) _isPortraitVideo.value = height > width
    }

    fun isPlayingOrReady(): Boolean =
        exoPlayerInitialized && (exoPlayer.isPlaying || exoPlayer.playWhenReady)

    fun currentPositionMs(): Long =
        if (exoPlayerInitialized) exoPlayer.currentPosition.coerceAtLeast(0L) else 0L

    private fun attachPlayerListeners(player: ExoPlayer) {
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                updatePlaybackSnapshot(isBuffering = playbackState == Player.STATE_BUFFERING && _state.value.errorMessage == null)
                if (playbackState == Player.STATE_ENDED || playbackState == Player.STATE_IDLE) {
                    if (!player.playWhenReady) stopTicker()
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                updatePlaybackSnapshot(isBuffering = player.playbackState == Player.STATE_BUFFERING && _state.value.errorMessage == null)
                if (isPlaying || player.playbackState == Player.STATE_BUFFERING) {
                    startTicker()
                } else {
                    stopTicker()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                stopTicker()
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
                        startPositionMs = player.currentPosition.coerceAtLeast(0L),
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
                    val rotated = videoSize.unappliedRotationDegrees == 90 || videoSize.unappliedRotationDegrees == 270
                    val displayW = videoSize.width * (if (videoSize.pixelWidthHeightRatio > 0f) videoSize.pixelWidthHeightRatio else 1f)
                    val displayH = videoSize.height.toFloat()
                    _isPortraitVideo.value = if (rotated) displayW > displayH else displayH > displayW
                    _state.value = _state.value.copy(
                        techInfo = cur.copy(resolution = "${videoSize.width} × ${videoSize.height}")
                    )
                    syncDetectedResolutionToQuality(videoSize.width, videoSize.height)
                }
            }
        })

        player.addAnalyticsListener(object : AnalyticsListener {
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
        if (sessionId == null || sessionId != _state.value.currentSessionId || title != _state.value.title) {
            _isPortraitVideo.value = false
        }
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
        // Subtitles are NOT side-loaded into the MediaItem: a failing/hanging subtitle request would
        // stall the whole merged media period (endless loading). They are fetched and rendered
        // out-of-band by selectSubtitle() instead.
        val itemBuilder = MediaItem.Builder()
            .setUri(streamUrl)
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
        _progressState.value = PlaybackProgressState(positionMs = startPositionMs.coerceAtLeast(0L))
        if (title != _state.value.title) {
            userDisabledSubtitleForTitle = null
        }
        val keepSubtitleUrl = _state.value.selectedSubtitleUrl?.takeIf { url -> subtitles.any { it.url == url } }
        val autoSubtitleUrl = if (userDisabledSubtitleForTitle == title) {
            null
        } else {
            keepSubtitleUrl ?: pickPreferredSubtitle(subtitles)?.url
        }
        val previousSubtitleUrl = _state.value.selectedSubtitleUrl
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
            selectedSubtitleUrl = previousSubtitleUrl?.takeIf { it == autoSubtitleUrl },
            audioTrackOptions = emptyList(),
            selectedAudioTrackId = "",
        )

        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
            .buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
            .build()
        exoPlayer.setMediaSource(finalSource, startPositionMs)
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
        startTicker()

        if (autoSubtitleUrl != null) {
            if (autoSubtitleUrl != previousSubtitleUrl || activeTimedCues.isEmpty()) {
                selectSubtitle(autoSubtitleUrl, announce = false)
            }
        } else {
            val loading = _state.value.subtitleLoadingUrl
            if (loading != null && subtitles.none { it.url == loading }) {
                subtitleLoadJob?.cancel()
                _state.value = _state.value.copy(subtitleLoadingUrl = null)
            }
            if (activeTimedCues.isNotEmpty()) {
                clearExternalSubtitle()
            }
        }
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
        if (!exoPlayerInitialized) return
        if (exoPlayer.isPlaying) exoPlayer.pause()
        exoPlayer.playWhenReady = false
        stopTicker()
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

    fun registerLocalSubtitleUris(uris: Collection<String>) {
        uris.forEach { uri ->
            if (uri.isNotBlank()) userPickedLocalSubtitleUris.add(uri)
        }
    }

    fun attachLocalSubtitle(uriString: String, label: String) {
        if (uriString.isBlank()) return
        userPickedLocalSubtitleUris.add(uriString)
        val cleanLabel = label.ifBlank { "本地字幕" }
        val existing = _state.value.subtitleOptions
        if (existing.none { it.url == uriString }) {
            _state.value = _state.value.copy(
                subtitleOptions = existing + SubtitleOption(
                    url = uriString,
                    label = cleanLabel,
                    lang = "und",
                    isDefault = true,
                ),
            )
        }
        selectSubtitle(uriString, announce = true)
    }

    fun selectSubtitle(url: String?, announce: Boolean = true) {
        subtitleLoadJob?.cancel()
        if (url == null) {
            if (announce) {
                userDisabledSubtitleForTitle = _state.value.title
            }
            clearExternalSubtitle()
            _state.value = _state.value.copy(selectedSubtitleUrl = null, subtitleLoadingUrl = null)
            if (announce) showToast("字幕: 关闭")
            return
        }
        userDisabledSubtitleForTitle = null
        val option = _state.value.subtitleOptions.firstOrNull { it.url == url }
        val label = option?.label?.ifBlank { null } ?: "字幕"

        ExternalSubtitleLoader.getCached(url)?.let { cached ->
            activateExternalSubtitle(cached)
            _state.value = _state.value.copy(selectedSubtitleUrl = url, subtitleLoadingUrl = null)
            if (announce) showToast("字幕: $label")
            return
        }

        val previousUrl = _state.value.selectedSubtitleUrl
        _state.value = _state.value.copy(subtitleLoadingUrl = url)
        if (announce) showToast("正在加载字幕…")
        val req = lastRequest
        val isLocalMedia = req?.sessionId == null && req?.streamUrl?.let {
            it.startsWith("file:", ignoreCase = true) || it.startsWith("content:", ignoreCase = true)
        } == true
        val allowLocal = isLocalMedia || url in userPickedLocalSubtitleUris
        val headers = buildScopedSubtitleHeaders(
            subtitleUrl = url,
            mediaUrl = req?.streamUrl.orEmpty(),
            referer = req?.referer.orEmpty(),
            userAgent = req?.userAgent.orEmpty(),
            mediaCookie = req?.cookie.orEmpty(),
        )
        subtitleLoadJob = scope.launch(Dispatchers.Main) {
            val result = runCatching {
                kotlinx.coroutines.withTimeout(45_000L) {
                    ExternalSubtitleLoader.load(context, url, headers, allowLocalUri = allowLocal)
                }
            }
            if (_state.value.subtitleLoadingUrl != url) return@launch
            result.onSuccess { cues ->
                activateExternalSubtitle(cues)
                _state.value = _state.value.copy(selectedSubtitleUrl = url, subtitleLoadingUrl = null)
                showToast("字幕: $label (${cues.size} 条)")
            }.onFailure { err ->
                Log.w("ZBrowserPlayer", "Subtitle load failed for $url", err)
                val reason = when (err) {
                    is kotlinx.coroutines.TimeoutCancellationException -> "请求超时"
                    else -> err.message?.take(60) ?: "未知错误"
                }
                val keep = previousUrl?.takeIf { ExternalSubtitleLoader.getCached(it) != null }
                if (keep == null) clearExternalSubtitle()
                _state.value = _state.value.copy(selectedSubtitleUrl = keep, subtitleLoadingUrl = null)
                showToast("字幕加载失败：$reason")
            }
        }
    }

    fun selectWebSubtitle(
        url: String?,
        label: String,
        referer: String,
        userAgent: String,
        cookie: String,
        announce: Boolean = true,
        onToast: (String) -> Unit = {},
    ) {
        webSubtitleLoadJob?.cancel()
        if (url == null) {
            _webSubtitleUserDismissed.value = true
            _webTimedCues.value = emptyList()
            _webSelectedSubtitleUrl.value = null
            _webSubtitleLoadingUrl.value = null
            if (announce) onToast("字幕: 关闭")
            return
        }
        _webSubtitleUserDismissed.value = false
        val cleanLabel = label.ifBlank { "字幕" }
        ExternalSubtitleLoader.getCached(url)?.let { cached ->
            _webTimedCues.value = cached
            _webSelectedSubtitleUrl.value = url
            _webSubtitleLoadingUrl.value = null
            if (announce) onToast("字幕: $cleanLabel")
            return
        }
        val previousUrl = _webSelectedSubtitleUrl.value
        _webSubtitleLoadingUrl.value = url
        if (announce) onToast("正在加载字幕…")
        val headers = buildScopedSubtitleHeaders(
            subtitleUrl = url,
            mediaUrl = referer,
            referer = referer,
            userAgent = userAgent,
            mediaCookie = cookie,
        )
        webSubtitleLoadJob = scope.launch(Dispatchers.Main) {
            val result = runCatching {
                kotlinx.coroutines.withTimeout(45_000L) {
                    ExternalSubtitleLoader.load(
                        context = context,
                        url = url,
                        headers = headers,
                        allowLocalUri = url in userPickedLocalSubtitleUris,
                    )
                }
            }
            if (_webSubtitleLoadingUrl.value != url) return@launch
            result.onSuccess { cues ->
                _webTimedCues.value = cues
                _webSelectedSubtitleUrl.value = url
                _webSubtitleLoadingUrl.value = null
                if (announce) onToast("字幕: $cleanLabel (${cues.size} 条)")
            }.onFailure { err ->
                Log.w("ZBrowserPlayer", "Web subtitle load failed for $url", err)
                val reason = when (err) {
                    is kotlinx.coroutines.TimeoutCancellationException -> "请求超时"
                    else -> err.message?.take(60) ?: "未知错误"
                }
                val keep = previousUrl?.takeIf { ExternalSubtitleLoader.getCached(it) != null }
                if (keep == null) _webTimedCues.value = emptyList()
                _webSelectedSubtitleUrl.value = keep
                _webSubtitleLoadingUrl.value = null
                if (announce) onToast("字幕加载失败：$reason")
            }
        }
    }

    fun attachLocalWebSubtitle(uriString: String, label: String, onToast: (String) -> Unit) {
        if (uriString.isBlank()) return
        userPickedLocalSubtitleUris.add(uriString)
        val cleanLabel = label.ifBlank { "本地字幕" }
        val existing = _webLocalSubtitles.value
        if (existing.none { it.url == uriString }) {
            _webLocalSubtitles.value = existing + SubtitleOption(
                url = uriString,
                label = cleanLabel,
                lang = "und",
                isDefault = true,
            )
        }
        selectWebSubtitle(
            url = uriString,
            label = cleanLabel,
            referer = "",
            userAgent = "",
            cookie = "",
            onToast = onToast,
            announce = true,
        )
    }

    fun clearWebSubtitle() {
        webSubtitleLoadJob?.cancel()
        webSubtitleLoadJob = null
        _webSubtitleUserDismissed.value = false
        _webSubtitleLoadingUrl.value = null
        _webSelectedSubtitleUrl.value = null
        _webTimedCues.value = emptyList()
        _webLocalSubtitles.value = emptyList()
    }

    private fun buildScopedSubtitleHeaders(
        subtitleUrl: String,
        mediaUrl: String,
        referer: String,
        userAgent: String,
        mediaCookie: String,
    ): ExternalSubtitleLoader.RequestHeaders {
        val sameMediaOrigin = MediaSniffRules.isSameOrigin(mediaUrl, subtitleUrl) ||
            MediaSniffRules.isSameOrigin(referer, subtitleUrl)
        val scopedReferer = if (sameMediaOrigin) referer else originOf(referer)
        val scopedCookie = when {
            sameMediaOrigin -> mediaCookie
            mediaCookie.isBlank() -> ""
            else -> runCatching { CookieManager.getInstance().getCookie(subtitleUrl).orEmpty().trim() }.getOrDefault("")
        }
        return ExternalSubtitleLoader.RequestHeaders(
            referer = scopedReferer,
            origin = originOf(referer),
            userAgent = userAgent,
            cookie = scopedCookie,
        )
    }

    private fun originOf(url: String): String = runCatching {
        val u = Uri.parse(url)
        if (u.scheme.isNullOrBlank() || u.host.isNullOrBlank()) "" else {
            val port = if (u.port > 0) ":${u.port}" else ""
            "${u.scheme}://${u.host}$port"
        }
    }.getOrDefault("")

    private fun activateExternalSubtitle(cues: List<TimedCues>) {
        activeTimedCues = cues
        cueTickerJob?.cancel()
        cueTickerJob = scope.launch(Dispatchers.Main) {
            var lastKey: List<TimedCues> = emptyList()
            while (isActive) {
                val posUs = exoPlayer.currentPosition.coerceAtLeast(0L) * 1000L
                val active = activeTimedCues.filter { posUs >= it.startUs && posUs < it.endUs }
                if (active != lastKey) {
                    lastKey = active
                    _externalCues.value = active.flatMap { it.cues }
                }
                delay(100L)
            }
        }
    }

    private fun clearExternalSubtitle() {
        cueTickerJob?.cancel()
        cueTickerJob = null
        activeTimedCues = emptyList()
        _externalCues.value = emptyList()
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

    fun applySubtitleStyle(style: SubtitleStyleConfig) {
        val cur = _state.value.settings
        if (cur.subtitleStyle == style) return
        _state.value = _state.value.copy(
            settings = cur.copy(subtitleStyle = style)
        )
    }

    fun updateSubtitleStyle(transform: (SubtitleStyleConfig) -> SubtitleStyleConfig) {
        val cur = _state.value.settings
        val next = transform(cur.subtitleStyle)
        _state.value = _state.value.copy(
            settings = cur.copy(subtitleStyle = next)
        )
        onSubtitleStyleChanged?.invoke(next)
    }

    fun togglePlayPause() {
        if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
    }

    fun seekTo(ms: Long) {
        val dur = exoPlayer.duration
        val target = if (dur > 0L) ms.coerceIn(0L, dur) else ms.coerceAtLeast(0L)
        exoPlayer.seekTo(target)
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
            val currentStream = _state.value.currentStreamUrl
            val castUrl = withContext(Dispatchers.IO) {
                if (!sessionId.isNullOrBlank()) {
                    LocalMediaProxy.startLanRelayForCast(sessionId) ?: currentStream
                } else {
                    currentStream
                }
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

    fun castExternalMediaToDlna(
        device: DlnaDevice,
        rawStreamUrl: String,
        title: String,
        referer: String,
        userAgent: String,
        cookie: String,
        onCastSuccess: () -> Unit = {},
    ) {
        scope.launch {
            val castUrl = withContext(Dispatchers.IO) {
                val sessionId = UUID.randomUUID().toString()
                LocalMediaProxy.registerSessionConfig(
                    sessionId = sessionId,
                    sourceUrl = rawStreamUrl,
                    referer = referer,
                    userAgent = userAgent,
                    cookie = cookie,
                )
                LocalMediaProxy.startLanRelayForCast(sessionId) ?: rawStreamUrl
            }
            val ok = DlnaCastManager.castMedia(device, castUrl, title)
            if (ok) {
                onCastSuccess()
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
        var bitrate = cur.bitrateBps

        val audioTracks = ArrayList<AudioTrackOption>()
        var selectedAudioId = ""
        for ((groupIdx, group) in tracks.groups.withIndex()) {
            for (i in 0 until group.length) {
                val fmt = group.getTrackFormat(i)
                when (group.type) {
                    C.TRACK_TYPE_VIDEO -> {
                        if (group.isTrackSelected(i)) {
                            if (fmt.width > 0 && fmt.height > 0) {
                                res = "${fmt.width} × ${fmt.height}"
                                syncDetectedResolutionToQuality(fmt.width, fmt.height)
                            }
                            if (fmt.frameRate > 0f) fps = fmt.frameRate
                            vMime = fmt.sampleMimeType ?: vMime
                            if (fmt.bitrate > 0) bitrate = fmt.bitrate.toLong()
                        }
                    }
                    C.TRACK_TYPE_AUDIO -> {
                        if (group.isTrackSelected(i)) {
                            aMime = fmt.sampleMimeType ?: aMime
                        }
                        if (group.isTrackSupported(i)) {
                            val trackId = "$groupIdx:$i"
                            val displayLabel = formatAudioTrackLabel(fmt, audioTracks.size + 1)
                            val meta = formatAudioTrackMeta(fmt)
                            audioTracks.add(
                                AudioTrackOption(
                                    id = trackId,
                                    groupIndex = groupIdx,
                                    trackIndex = i,
                                    label = displayLabel,
                                    lang = fmt.language.orEmpty(),
                                    meta = meta,
                                )
                            )
                            if (group.isTrackSelected(i)) {
                                selectedAudioId = trackId
                            }
                        }
                    }
                }
            }
        }
        _state.value = _state.value.copy(
            audioTrackOptions = audioTracks,
            selectedAudioTrackId = selectedAudioId,
            techInfo = cur.copy(
                resolution = res,
                frameRate = fps,
                videoMime = vMime,
                audioMime = aMime,
                bitrateBps = bitrate,
            )
        )
    }

    fun selectAudioTrack(option: AudioTrackOption) {
        if (!exoPlayerInitialized) return
        val group = exoPlayer.currentTracks.groups.getOrNull(option.groupIndex) ?: return
        if (group.type != C.TRACK_TYPE_AUDIO || option.trackIndex !in 0 until group.length) return
        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
            .buildUpon()
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, listOf(option.trackIndex)))
            .build()
        _state.value = _state.value.copy(selectedAudioTrackId = option.id)
        showToast("音轨: ${option.label}")
    }

    private fun formatAudioTrackLabel(fmt: Format, ordinal: Int): String {
        val rawLang = fmt.language?.trim().orEmpty()
        val langName = when (rawLang.lowercase()) {
            "", "und" -> ""
            "zh", "zho", "chi", "zh-cn", "zh_cn" -> "中文"
            "zh-tw", "zh_tw", "zh-hk", "zh_hk" -> "繁体中文"
            "yue" -> "粤语"
            "en", "eng", "en-us", "en_us" -> "英语"
            "ja", "jpn" -> "日语"
            "ko", "kor" -> "韩语"
            "fr", "fre", "fra" -> "法语"
            "de", "ger", "deu" -> "德语"
            "es", "spa" -> "西班牙语"
            "ru", "rus" -> "俄语"
            else -> java.util.Locale.forLanguageTag(rawLang).displayLanguage.takeIf {
                it.isNotBlank() && !it.equals(rawLang, ignoreCase = true)
            } ?: rawLang.uppercase()
        }
        val rawLabel = fmt.label?.trim().orEmpty()
        return when {
            langName.isNotBlank() && rawLabel.isNotBlank() && !rawLabel.equals(langName, ignoreCase = true) ->
                "$langName · $rawLabel"
            langName.isNotBlank() -> langName
            rawLabel.isNotBlank() -> rawLabel
            else -> "音轨 $ordinal"
        }
    }

    private fun formatAudioTrackMeta(fmt: Format): String {
        val parts = mutableListOf<String>()
        when (fmt.channelCount) {
            1 -> parts.add("单声道")
            2 -> parts.add("立体声")
            6 -> parts.add("5.1")
            8 -> parts.add("7.1")
            else -> if (fmt.channelCount > 0) parts.add("${fmt.channelCount}ch")
        }
        val mime = fmt.sampleMimeType.orEmpty().lowercase()
        val codec = when {
            "eac3" in mime || "e-ac3" in mime -> "E-AC3"
            "ac3" in mime -> "AC3"
            "opus" in mime -> "Opus"
            "flac" in mime -> "FLAC"
            "dts" in mime -> "DTS"
            "mpeg" in mime -> "MP3"
            "aac" in mime || "mp4a" in mime -> "AAC"
            else -> mime.substringAfter('/').uppercase().takeIf { it.isNotBlank() } ?: ""
        }
        if (codec.isNotBlank()) parts.add(codec)
        if (fmt.bitrate > 0) parts.add("${fmt.bitrate / 1000}kbps")
        return parts.joinToString(" · ")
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
        if (!exoPlayerInitialized) return
        if (tickerJob?.isActive == true) return
        tickerJob = scope.launch(Dispatchers.Main) {
            while (isActive) {
                updatePlaybackSnapshot(exoPlayer.playbackState == Player.STATE_BUFFERING)
                delay(400L)
            }
        }
    }

    private fun stopTicker() {
        tickerJob?.cancel()
        tickerJob = null
    }

    private fun updatePlaybackSnapshot(isBuffering: Boolean) {
        if (!exoPlayerInitialized) return
        val throughput = if (measuredLoadBytesPerSec > 0L) measuredLoadBytesPerSec else (bandwidthMeter.bitrateEstimate / 8L)
        _progressState.value = PlaybackProgressState(
            positionMs = exoPlayer.currentPosition.coerceAtLeast(0L),
            durationMs = exoPlayer.duration.coerceAtLeast(0L),
            bufferedMs = exoPlayer.bufferedPosition.coerceAtLeast(0L),
            liveBytesPerSec = throughput.coerceAtLeast(0L),
        )
        val playing = exoPlayer.isPlaying
        val effectiveBuffering = isBuffering && !playing
        val cur = _state.value
        if (cur.isPlaying != playing || cur.isBuffering != effectiveBuffering) {
            _state.value = cur.copy(
                isPlaying = playing,
                isBuffering = effectiveBuffering,
            )
        }
    }

    fun release() {
        stopTicker()
        sleepJob?.cancel()
        subtitleLoadJob?.cancel()
        webSubtitleLoadJob?.cancel()
        cueTickerJob?.cancel()
        LocalMediaProxy.stopLanRelay()
        if (exoPlayerInitialized) {
            exoPlayer.release()
            if (SharedPlaybackHolder.player === exoPlayer) {
                SharedPlaybackHolder.player = null
            }
        }
    }

    companion object {
        private fun isChineseSubtitle(sub: SubtitleOption): Boolean {
            val tag = (sub.lang + " " + sub.label + " " + sub.url).lowercase()
            return tag.contains("zh") ||
                tag.contains("chs") ||
                tag.contains("cht") ||
                tag.contains("chinese") ||
                tag.contains("中") ||
                tag.contains("简") ||
                tag.contains("繁") ||
                Regex("(?:^|[^a-z])cn(?:[^a-z]|$)").containsMatchIn(tag)
        }

        fun pickPreferredSubtitle(subtitles: List<SubtitleOption>): SubtitleOption? {
            if (subtitles.isEmpty()) return null
            val zhTracks = subtitles.filter(::isChineseSubtitle)
            if (zhTracks.isNotEmpty()) {
                return zhTracks.firstOrNull { it.isDefault } ?: zhTracks.first()
            }
            return subtitles.firstOrNull { it.isDefault } ?: subtitles.first()
        }
    }
}
