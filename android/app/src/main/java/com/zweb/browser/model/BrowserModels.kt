package com.zweb.browser.model

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

@Serializable
enum class MediaKind {
    HLS,
    DASH,
    MP4,
    WEBM,
    OTHER,
}

@Immutable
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
    val segmentCount: Int = 0,
)

@Immutable
@Serializable
data class SubtitleOption(
    val url: String,
    val label: String,
    val lang: String = "",
    val isDefault: Boolean = false,
    val sizeBytes: Long = 0L,
)

@Immutable
data class AudioTrackOption(
    val id: String,
    val groupIndex: Int,
    val trackIndex: Int,
    val label: String,
    val lang: String = "",
    val meta: String = "",
)

@Immutable
@Serializable
data class DetectedMedia(
    val id: String,
    val url: String,
    val kind: MediaKind,
    val pageUrl: String,
    val title: String,
    val posterUrl: String = "",
    val durationSec: Double = 0.0,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val segmentCount: Int = 0,
    val sizeBytes: Long = 0L,
    val isLive: Boolean = false,
    val isEncrypted: Boolean = false,
    val referer: String = "",
    val origin: String = "",
    val userAgent: String = "",
    val cookie: String = "",
    val variants: List<QualityOption> = emptyList(),
    val subtitles: List<SubtitleOption> = emptyList(),
    val tokenExpiresAtMs: Long = 0L,
    val detectedAtMs: Long = System.currentTimeMillis(),
)

@Immutable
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
    val viewportHeight: Int = 0,
    val viewportWidth: Int = 0,
)

@Immutable
data class WebPageError(
    val url: String,
    val errorCode: Int,
    val description: String,
    val isSslError: Boolean = false,
)

@Immutable
data class WebContextMenuTarget(
    val tabId: String,
    val linkUrl: String? = null,
    val imageUrl: String? = null,
)

@Immutable
data class GenericDownloadPrompt(
    val tabId: String,
    val url: String,
    val userAgent: String,
    val contentDisposition: String,
    val mimeType: String,
    val contentLength: Long,
    val pageUrl: String,
    val cookie: String,
    val suggestedFileName: String,
    val isApk: Boolean,
)

@Immutable
data class HttpAuthPrompt(
    val tabId: String,
    val host: String,
    val realm: String,
)

@Immutable
data class WebPermissionPrompt(
    val tabId: String,
    val origin: String,
    val resources: List<String>,
    val isGeolocation: Boolean,
)

@Immutable
data class ExternalSchemePrompt(
    val tabId: String,
    val url: String,
    val scheme: String,
)

@Immutable
data class FileChooserPrompt(
    val tabId: String,
    val acceptTypes: List<String>,
    val allowMultiple: Boolean,
)

enum class JsDialogKind {
    ALERT,
    CONFIRM,
    PROMPT,
}

@Immutable
data class JsDialogPrompt(
    val tabId: String,
    val kind: JsDialogKind,
    val host: String,
    val message: String,
    val defaultValue: String = "",
    val showSuppressOption: Boolean = false,
)

@Immutable
data class FindInPageState(
    val activeMatchOrdinal: Int = 0,
    val numberOfMatches: Int = 0,
    val isDoneCounting: Boolean = true,
)

@Immutable
data class ClosedTabUndo(
    val index: Int,
    val tab: BrowserTab,
)

@Immutable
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
    val detectedSubtitles: List<SubtitleOption> = emptyList(),
    val activeVideoState: ActivePageVideoState = ActivePageVideoState(),
    val tokenSessionJson: String = "",
    val surfaceGeneration: Int = 0,
    val pageError: WebPageError? = null,
)

@Serializable
enum class RemoteDownloaderType(val label: String, val shortLabel: String) {
    STREAMDOCK("StreamDock (m3u8-dl)", "StreamDock"),
    FLUXDOWN("FluxDown", "FluxDown"),
}

@Serializable
data class RemoteDownloaderConfig(
    val type: RemoteDownloaderType = RemoteDownloaderType.STREAMDOCK,
    val serverUrl: String = "",
    val secret: String = "",
) {
    val isConfigured: Boolean
        get() {
            val u = serverUrl.trim().lowercase()
            return u.startsWith("http://") || u.startsWith("https://")
        }
}

@Serializable
enum class MediaPanelPosition(val label: String) {
    VIDEO_BOTTOM_RIGHT("视频右下角"),
    PAGE_BOTTOM_RIGHT("页面右下角"),
}

@Serializable
enum class AddressBarPosition(val label: String) {
    BOTTOM("底部"),
    TOP("顶部"),
}

@Immutable
@Serializable
data class BookmarkItem(
    val id: String,
    val title: String,
    val url: String,
    val folder: String = "默认书签",
    val createdAtMs: Long = System.currentTimeMillis(),
    val pinnedToHome: Boolean = false,
)

@Immutable
@Serializable
data class HistoryEntry(
    val id: String,
    val title: String,
    val url: String,
    val visitedAtMs: Long = System.currentTimeMillis(),
)

@Immutable
@Serializable
data class PrivacyShieldConfig(
    val canvasProtection: Boolean = true,
    val webglProtection: Boolean = true,
    val audioProtection: Boolean = true,
    val fontHardwareProtection: Boolean = true,
    val webrtcGuard: Boolean = true,
    val adBlockEnabled: Boolean = true,
    val popupBlockerEnabled: Boolean = true,
    val clearUrlsEnabled: Boolean = true,
    val blockThirdPartyCookies: Boolean = false,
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
    val fontSizeSp: Float = 18f,
    val textColorHex: Long = 0xFFFFFFFF,
    val bgAlpha: Float = 0f,
    val bottomPaddingFraction: Float = 0.06f,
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
    SETTINGS,
}

enum class PageTranslateMode {
    OFF,
    BILINGUAL,
    REPLACE,
}

enum class TranslateTargetLang(
    val code: String,
    val googleCode: String,
    val bingCode: String,
    val label: String,
    val shortLabel: String,
) {
    ZH_CN("zh-CN", "zh-CN", "zh-Hans", "简体中文", "中文"),
    ZH_TW("zh-TW", "zh-TW", "zh-Hant", "繁體中文", "繁中"),
    EN("en", "en", "en", "英语", "EN"),
    JA("ja", "ja", "ja", "日语", "日语"),
    KO("ko", "ko", "ko", "韩语", "韩语");

    companion object {
        fun fromCode(code: String): TranslateTargetLang =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: ZH_CN
    }
}

@Immutable
data class PageTranslateState(
    val barVisible: Boolean = false,
    val mode: PageTranslateMode = PageTranslateMode.OFF,
    val targetLang: TranslateTargetLang = TranslateTargetLang.ZH_CN,
    val isTranslating: Boolean = false,
    val translatedBlocks: Int = 0,
    val totalBlocks: Int = 0,
    val errorMessage: String? = null,
)
