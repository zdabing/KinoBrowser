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
    val customElementRules: Map<String, List<String>> = emptyMap(),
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
    val isSearchSuggestion: Boolean = false,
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
    USERSCRIPTS,
    BOOKSHELF,
}

@Immutable
@Serializable
data class RecentlyClosedTab(
    val id: String,
    val title: String,
    val url: String,
    val closedAtMs: Long = System.currentTimeMillis(),
)

enum class ReaderTheme(val label: String) {
    PAPER("纸白"),
    SEPIA("护眼"),
    DARK("深灰"),
    AMOLED("纯黑"),
}

enum class ReaderFontStyle(val label: String) {
    SYSTEM("系统"),
    SERIF("衬线"),
    SANS("无衬线"),
}

enum class ReaderPageMode(val label: String) {
    SCROLL("滚屏"),
    PAGED("翻页"),
}

@Immutable
data class ReaderConfig(
    val fontSizeSp: Float = 18f,
    val lineHeightRatio: Float = 1.75f,
    val paragraphSpacingDp: Float = 14f,
    val horizontalPaddingDp: Float = 20f,
    val firstLineIndent: Boolean = true,
    val boldText: Boolean = false,
    val fontStyle: ReaderFontStyle = ReaderFontStyle.SYSTEM,
    val theme: ReaderTheme = ReaderTheme.PAPER,
    val pageMode: ReaderPageMode = ReaderPageMode.SCROLL,
    val volumeKeyPaging: Boolean = true,
    val keepScreenOn: Boolean = true,
    val followSystemBrightness: Boolean = true,
    val customBrightness: Float = 0.5f,
    val autoScrollSpeedPxPerSec: Float = 65f,
    val autoNextChapter: Boolean = true,
    val preloadNextChapter: Boolean = true,
)

@Immutable
data class ReaderBlock(
    val type: String,
    val text: String = "",
    val src: String = "",
)

@Immutable
data class ReaderChapterItem(
    val index: Int,
    val title: String,
    val url: String = "",
    val anchorBlockIndex: Int = -1,
)

@Immutable
data class ReaderOfferBanner(
    val tabId: String,
    val url: String,
    val host: String,
    val title: String,
    val isNovel: Boolean = false,
    val hasNextChapter: Boolean = false,
)

@Immutable
@Serializable
data class LocalTxtProgress(
    val bookKey: String,
    val chapterIndex: Int = 0,
    val firstVisibleItemIndex: Int = 0,
    val updatedAtMs: Long = System.currentTimeMillis(),
)

@Serializable
enum class BookSourceType {
    LOCAL_TXT,
    WEB_NOVEL,
}

@Immutable
@Serializable
data class BookshelfItem(
    val id: String,
    val bookKey: String,
    val title: String,
    val sourceType: BookSourceType,
    val localFilePath: String = "",
    val charsetName: String = "",
    val fileSizeBytes: Long = 0L,
    val totalChapters: Int = 0,
    val currentChapterIndex: Int = 0,
    val currentChapterTitle: String = "",
    val currentBlockIndex: Int = 0,
    val webChapterUrl: String = "",
    val webTocUrl: String = "",
    val siteName: String = "",
    val pinned: Boolean = false,
    val addedAtMs: Long = System.currentTimeMillis(),
    val lastReadAtMs: Long = System.currentTimeMillis(),
)

@Immutable
@Serializable
data class ReaderSiteRule(
    val id: String,
    val name: String,
    val hostPattern: String,
    val enabled: Boolean = true,
    val titleSelector: String = "",
    val contentSelector: String = "",
    val removeSelectors: String = "",
    val prevSelector: String = "",
    val nextSelector: String = "",
    val tocSelector: String = "",
    val isBuiltIn: Boolean = false,
    val updatedAtMs: Long = System.currentTimeMillis(),
)

@Immutable
@Serializable
data class ReaderReplaceRule(
    val id: String,
    val name: String,
    val pattern: String,
    val replacement: String = "",
    val isRegex: Boolean = false,
    val enabled: Boolean = true,
    val scopeHost: String = "",
    val applyToTitle: Boolean = false,
    val isBuiltIn: Boolean = false,
    val updatedAtMs: Long = System.currentTimeMillis(),
)

@Immutable
data class ReaderModeState(
    val visible: Boolean = false,
    val loading: Boolean = false,
    val title: String = "",
    val byline: String = "",
    val siteName: String = "",
    val sourceUrl: String = "",
    val blocks: List<ReaderBlock> = emptyList(),
    val errorMessage: String? = null,
    val isLocalTxt: Boolean = false,
    val bookKey: String = "",
    val charsetName: String = "",
    val chapters: List<ReaderChapterItem> = emptyList(),
    val currentChapterIndex: Int = 0,
    val initialScrollBlockIndex: Int = 0,
    val scrollNonce: Int = 0,
    val prevUrl: String = "",
    val prevLabel: String = "",
    val nextUrl: String = "",
    val nextLabel: String = "",
    val tocUrl: String = "",
    val tocLoading: Boolean = false,
    val matchedRuleName: String = "",
    val purifiedHitCount: Int = 0,
    val nextPreloaded: Boolean = false,
    val isPreloadingNext: Boolean = false,
)

@Immutable
data class ElementPickerState(
    val active: Boolean = false,
    val host: String = "",
    val selectedSelector: String = "",
    val tagName: String = "",
    val matchCount: Int = 0,
    val canExpandParent: Boolean = false,
)

@Immutable
@Serializable
data class UserScriptItem(
    val id: String,
    val name: String,
    val version: String = "1.0",
    val description: String = "",
    val matches: List<String> = listOf("*://*/*"),
    val excludes: List<String> = emptyList(),
    val runAt: String = "document-end",
    val enabled: Boolean = true,
    val code: String = "",
    val sourceUrl: String = "",
    val updatedAtMs: Long = System.currentTimeMillis(),
    val grants: List<String> = emptyList(),
    val connects: List<String> = emptyList(),
    val requires: List<String> = emptyList(),
)

@Immutable
data class PendingUserScriptInstall(
    val sourceUrl: String,
    val name: String,
    val version: String,
    val description: String,
    val matches: List<String>,
    val runAt: String,
    val code: String,
    val existingScriptId: String? = null,
    val existingVersion: String = "",
)

@Immutable
data class UserScriptLogEntry(
    val id: String,
    val scriptId: String,
    val scriptName: String,
    val level: String,
    val message: String,
    val pageUrl: String = "",
    val timestampMs: Long = System.currentTimeMillis(),
)

@Immutable
data class UserScriptMenuCommand(
    val tabId: String,
    val scriptId: String,
    val scriptName: String,
    val commandId: String,
    val caption: String,
)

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

@Serializable
enum class FileDownloadStatus {
    DOWNLOADING,
    COMPLETED,
    FAILED,
    CANCELED,
}

@Immutable
@Serializable
data class GenericFileDownloadTask(
    val id: String,
    val fileName: String,
    val url: String,
    val pageUrl: String = "",
    val mimeType: String = "",
    val isApk: Boolean = false,
    val localPath: String = "",
    val publicPath: String = "",
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val status: FileDownloadStatus = FileDownloadStatus.DOWNLOADING,
    val errorMessage: String? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
)
