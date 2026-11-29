package com.zweb.browser.model

import kotlinx.serialization.Serializable

@Serializable
enum class MediaKind {
    HLS,
    DASH,
    MP4,
    WEBM,
    OTHER,
}

@Serializable
data class QualityOption(
    val id: String,
    val label: String,
    val url: String,
    val audioUrl: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val bandwidthBps: Long = 0L,
    val codecs: String = "",
    val estimatedBytes: Long = 0L,
)

@Serializable
data class SubtitleOption(
    val url: String,
    val label: String,
    val lang: String = "",
    val isDefault: Boolean = false,
)

@Serializable
data class DetectedMedia(
    val id: String,
    val url: String,
    val kind: MediaKind,
    val pageUrl: String,
    val title: String,
    val posterUrl: String = "",
    val durationSec: Double = 0.0,
    val referer: String = "",
    val userAgent: String = "",
    val cookie: String = "",
    val variants: List<QualityOption> = emptyList(),
    val subtitles: List<SubtitleOption> = emptyList(),
    val tokenExpiresAtMs: Long = 0L,
    val detectedAtMs: Long = System.currentTimeMillis(),
)

data class ActivePageVideoState(
    val hasVideo: Boolean = false,
    val playing: Boolean = false,
    val currentSrc: String = "",
    val poster: String = "",
    val title: String = "",
    val durationSec: Double = 0.0,
    val currentTimeSec: Double = 0.0,
    val bufferedSec: Double = 0.0,
    val playbackRate: Float = 1.0f,
    val isBuffering: Boolean = false,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val rectTop: Int = 0,
    val rectBottom: Int = 0,
    val rectLeft: Int = 0,
    val rectRight: Int = 0,
)

data class BrowserTab(
    val id: String,
    val title: String = "新标签页",
    val url: String = "about:blank",
    val isIncognito: Boolean = false,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val progress: Int = 0,
    val isLoading: Boolean = false,
    val pageBlockedAdsCount: Int = 0,
    val detectedMedia: List<DetectedMedia> = emptyList(),
    val activeVideoState: ActivePageVideoState = ActivePageVideoState(),
)

@Serializable
enum class MediaPanelPosition(val label: String) {
    VIDEO_BOTTOM_RIGHT("视频右下角"),
    PAGE_BOTTOM_RIGHT("页面右下角"),
}

@Serializable
data class BookmarkItem(
    val id: String,
    val title: String,
    val url: String,
    val folder: String = "默认书签",
    val createdAtMs: Long = System.currentTimeMillis(),
    val pinnedToHome: Boolean = false,
)

@Serializable
data class HistoryEntry(
    val id: String,
    val title: String,
    val url: String,
    val visitedAtMs: Long = System.currentTimeMillis(),
)

@Serializable
data class PrivacyShieldConfig(
    val canvasProtection: Boolean = true,
    val webglProtection: Boolean = true,
    val audioProtection: Boolean = true,
    val fontHardwareProtection: Boolean = true,
    val webrtcGuard: Boolean = true,
    val adBlockEnabled: Boolean = true,
    val popupBlockerEnabled: Boolean = true,
    val exemptHosts: List<String> = emptyList(),
    val adExemptHosts: List<String> = emptyList(),
    val popupExemptHosts: List<String> = emptyList(),
    val customAdRules: List<String> = emptyList(),
    val blockedAdsCount: Long = 0L,
    val blockedPopupsCount: Long = 0L,
    val blockedTrackersCount: Long = 0L,
)

data class PendingRedirectPrompt(
    val sourceHost: String,
    val targetUrl: String,
    val targetHost: String,
    val isKnownAd: Boolean,
)

data class OmniboxSuggestion(
    val title: String,
    val url: String,
    val isBookmark: Boolean,
)

enum class AspectRatioMode(val label: String) {
    FIT("适应"),
    FILL("填充"),
    STRETCH("拉伸"),
    RATIO_16_9("16:9"),
}

enum class RepeatModeOption(val label: String) {
    OFF("关闭"),
    ONE("单集循环"),
}

data class SubtitleStyleConfig(
    val fontSizeSp: Float = 16f,
    val textColorHex: Long = 0xFFFFFFFF,
    val bgAlpha: Float = 0.45f,
    val bottomPaddingFraction: Float = 0.08f,
)

data class PlayerSettings(
    val speed: Float = 1.0f,
    val aspectRatio: AspectRatioMode = AspectRatioMode.FIT,
    val repeatMode: RepeatModeOption = RepeatModeOption.OFF,
    val sleepTimerMinutes: Int = 0,
    val skipIntroOutro: Boolean = false,
    val swipeGestureEnabled: Boolean = true,
    val longPressSpeed: Float = 2.0f,
    val subtitleStyle: SubtitleStyleConfig = SubtitleStyleConfig(),
)

data class MediaTechInfo(
    val resolution: String = "—",
    val frameRate: Float = 0f,
    val videoMime: String = "—",
    val videoDecoder: String = "—",
    val videoHardwareAccel: Boolean = true,
    val audioMime: String = "—",
    val audioChannels: Int = 0,
    val audioSampleRateHz: Int = 0,
    val audioDecoder: String = "—",
    val bitrateBps: Long = 0L,
)

sealed interface GestureOverlayState {
    data object Hidden : GestureOverlayState
    data class Volume(val percent: Int) : GestureOverlayState
    data class Brightness(val percent: Int) : GestureOverlayState
    data class Seek(val targetMs: Long, val deltaMs: Long, val durationMs: Long) : GestureOverlayState
    data class SpeedBoost(val speed: Float) : GestureOverlayState
}

enum class AppRoute {
    BROWSER,
    PLAYER,
    DOWNLOADS,
    BOOKMARKS,
    HISTORY,
    PRIVACY,
    EXTENSIONS,
    SETTINGS,
}
