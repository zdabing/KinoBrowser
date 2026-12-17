package com.zweb.browser.browser

import android.util.Log
import com.zweb.browser.bridge.CoreBridge
import com.zweb.browser.model.DetectedMedia
import com.zweb.browser.model.MediaKind
import com.zweb.browser.model.QualityOption
import com.zweb.browser.model.SubtitleOption
import com.zweb.browser.network.CronetHttpClient
import com.zweb.browser.proxy.LocalMediaProxy
import java.util.UUID

/**
 * Single source of truth for media manifest probing (HLS/DASH), inline M3U8 handling,
 * redirect-following text fetch, and resolution labeling for Chromium WebView + Cronet.
 */
object MediaProbePipeline {
    private const val TAG = "MediaProbePipeline"

    data class ProbeRequest(
        val rawUrl: String,
        val explicitKind: String = "",
        val pageUrl: String,
        val pageTitle: String,
        val poster: String = "",
        val durationSec: Double = 0.0,
        val videoWidth: Int = 0,
        val videoHeight: Int = 0,
        val referer: String = "",
        val origin: String = "",
        val userAgent: String = "",
        val cookie: String = "",
    )

    data class InlineM3u8Resolution(
        val url: String,
        val kind: MediaKind,
        val isProprietaryEncrypted: Boolean,
    )

    fun resolveMediaKind(rawUrl: String, explicitKind: String = ""): MediaKind =
        when (explicitKind.lowercase()) {
            "hls" -> MediaKind.HLS
            "dash" -> MediaKind.DASH
            "mp4" -> MediaKind.MP4
            "webm" -> MediaKind.WEBM
            else -> when {
                rawUrl.contains(".m3u8", ignoreCase = true) -> MediaKind.HLS
                rawUrl.contains(".mpd", ignoreCase = true) -> MediaKind.DASH
                rawUrl.contains(".mp4", ignoreCase = true) -> MediaKind.MP4
                rawUrl.contains(".webm", ignoreCase = true) -> MediaKind.WEBM
                else -> MediaKind.OTHER
            }
        }

    fun formatResolutionLabel(width: Int, height: Int): String = when {
        height >= 2160 || width >= 3840 -> "4K"
        height >= 1440 || width >= 2560 -> "2K"
        height >= 1080 || width >= 1920 -> "1080p"
        height >= 720 || width >= 1280 -> "720p"
        height >= 480 -> "480p"
        height > 0 -> "${height}p"
        else -> "高清"
    }

    private val INLINE_URI_ATTR_RE = Regex("""URI="([^"]+)"""")

    fun resolveInlineM3u8(content: String): InlineM3u8Resolution? {
        val trimmed = content.trim()
        if (!trimmed.startsWith("#EXTM3U")) return null
        val proprietary = MediaSniffRules.isProprietaryEncryptedM3u8(trimmed)
        if (proprietary) {
            return InlineM3u8Resolution(
                url = "mse-record://inline",
                kind = MediaKind.OTHER,
                isProprietaryEncrypted = true,
            )
        }

        // Only treat an #EXTM3U buffer as a standalone inline manifest if EVERY segment/variant/key URI
        // is already an absolute http(s):// URL. Relative URIs prove the buffer was decoded by hls.js/video.js
        // from a real remote .m3u8 request (which is already captured with its true remote URL), and serving
        // relative URIs from 127.0.0.1/inline/ would 404 while polluting remote push with 127.0.0.1.
        val lines = trimmed.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        val uriLines = lines.filterNot { it.startsWith("#") }
        if (uriLines.isEmpty()) return null
        val allAbsoluteHttp = uriLines.all {
            it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
        }
        if (!allAbsoluteHttp) return null

        val hasRelativeAttrUri = lines.asSequence()
            .filter { it.startsWith("#") && it.contains("URI=\"") }
            .flatMap { INLINE_URI_ATTR_RE.findAll(it).map { m -> m.groupValues[1].trim() } }
            .any { u ->
                u.isNotEmpty() &&
                    !u.startsWith("http://", ignoreCase = true) &&
                    !u.startsWith("https://", ignoreCase = true) &&
                    !u.startsWith("data:", ignoreCase = true)
            }
        if (hasRelativeAttrUri) return null

        val isMaster = lines.any { it.startsWith("#EXT-X-STREAM-INF:", ignoreCase = true) }
        if (isMaster && uriLines.size == 1) {
            return InlineM3u8Resolution(
                url = uriLines.first(),
                kind = MediaKind.HLS,
                isProprietaryEncrypted = false,
            )
        }

        val proxyUrl = LocalMediaProxy.registerInlineManifest(UUID.randomUUID().toString(), trimmed)
        return InlineM3u8Resolution(
            url = proxyUrl,
            kind = MediaKind.HLS,
            isProprietaryEncrypted = false,
        )
    }

    fun fetchTextWithRedirects(
        startUrl: String,
        referer: String,
        origin: String = "",
        userAgent: String,
        cookie: String,
    ): Pair<String, String> = CronetHttpClient.fetchTextWithRedirects(
        startUrl = startUrl,
        referer = referer,
        origin = origin,
        userAgent = userAgent,
        cookie = cookie,
    )

    fun probeContentLength(
        startUrl: String,
        referer: String = "",
        origin: String = "",
        userAgent: String = "",
        cookie: String = "",
    ): Long = runCatching {
        CronetHttpClient.probeContentLength(
            startUrl = startUrl,
            referer = referer,
            origin = origin,
            userAgent = userAgent,
            cookie = cookie,
        )
    }.getOrDefault(0L)

    fun probeSubtitleSize(
        sub: SubtitleOption,
        referer: String = "",
        origin: String = "",
        userAgent: String = "",
        cookie: String = "",
    ): SubtitleOption {
        if (sub.sizeBytes > 0L) return sub
        val len = probeContentLength(sub.url, referer, origin, userAgent, cookie)
        return if (len > 0L) sub.copy(sizeBytes = len) else sub
    }

    fun probeAndBuildDetectedMedia(request: ProbeRequest): DetectedMedia? {
        val kind = resolveMediaKind(request.rawUrl, request.explicitKind)
        val variants = mutableListOf<QualityOption>()
        val subtitles = mutableListOf<SubtitleOption>()
        var resolvedDuration = request.durationSec
        var resolvedWidth = request.videoWidth
        var resolvedHeight = request.videoHeight
        var segmentCount = 0
        var sizeBytes = 0L
        var isLive = false
        var isEncrypted = false
        var finalUrl = request.rawUrl
        var finalKind = kind

        if (kind == MediaKind.HLS) {
            var validPlaylist = true
            runCatching {
                val fetched = CronetHttpClient.fetchBytesWithFinalUrl(
                    startUrl = request.rawUrl,
                    referer = request.referer,
                    origin = request.origin,
                    userAgent = request.userAgent,
                    cookie = request.cookie,
                )
                val body = String(fetched.bytes, java.nio.charset.StandardCharsets.UTF_8)
                val ct = fetched.contentType
                val resolvedManifestUrl = fetched.finalUrl
                finalUrl = resolvedManifestUrl
                val trimmed = body.trimStart()
                if (!trimmed.startsWith("#EXTM3U")) {
                    if (ct.contains("text/html") || ct.contains("application/json") || trimmed.startsWith("<")) {
                        validPlaylist = false
                    }
                } else if (MediaSniffRules.isProprietaryEncryptedM3u8(trimmed)) {
                    finalUrl = "mse-record://inline"
                    finalKind = MediaKind.OTHER
                } else {
                    val parsed = CoreBridge.parsePlaylist(resolvedManifestUrl, body)
                    if (parsed.totalDurationSecs > 0.0) {
                        resolvedDuration = parsed.totalDurationSecs
                    }
                    isLive = parsed.isLive
                    if (parsed.segments.isNotEmpty()) {
                        segmentCount = parsed.segments.size
                        isEncrypted = parsed.segments.any { !it.keyUri.isNullOrBlank() }
                    }
                    if (parsed.isMaster) {
                        val sorted = parsed.variants.sortedByDescending { it.height }
                        // Probe primary child media playlist once to extract real #EXTINF duration & segment count
                        val primaryVariantUrl = sorted.firstOrNull()?.url
                        if (!primaryVariantUrl.isNullOrBlank() && (resolvedDuration <= 0.0 || segmentCount == 0)) {
                            runCatching {
                                val childCookie = if (MediaSniffRules.isSameOrigin(resolvedManifestUrl, primaryVariantUrl)) {
                                    request.cookie
                                } else ""
                                val childFetched = CronetHttpClient.fetchBytesWithFinalUrl(
                                    startUrl = primaryVariantUrl,
                                    referer = request.referer,
                                    origin = request.origin,
                                    userAgent = request.userAgent,
                                    cookie = childCookie,
                                )
                                val childBody = String(childFetched.bytes, java.nio.charset.StandardCharsets.UTF_8)
                                val childTrimmed = childBody.trimStart()
                                if (childTrimmed.startsWith("#EXTM3U")) {
                                    val childParsed = CoreBridge.parsePlaylist(childFetched.finalUrl, childBody)
                                    if (childParsed.totalDurationSecs > 0.0) {
                                        resolvedDuration = childParsed.totalDurationSecs
                                    }
                                    if (childParsed.segments.isNotEmpty()) {
                                        segmentCount = childParsed.segments.size
                                        isEncrypted = childParsed.segments.any { !it.keyUri.isNullOrBlank() }
                                    }
                                    isLive = childParsed.isLive
                                }
                            }
                        }
                        sorted.forEachIndexed { idx, v ->
                            if (idx == 0 && v.height > 0) {
                                resolvedWidth = v.width
                                resolvedHeight = v.height
                            }
                            val label = if (v.height > 0) "${v.height}p" else "清晰度 ${idx + 1}"
                            val est = if (resolvedDuration > 0 && v.bandwidthBps > 0) {
                                ((v.bandwidthBps * resolvedDuration) / 8.0).toLong()
                            } else {
                                v.estimatedBytes
                            }
                            variants.add(
                                QualityOption(
                                    id = "v_$idx",
                                    label = label,
                                    url = v.url,
                                    width = v.width,
                                    height = v.height,
                                    bandwidthBps = v.bandwidthBps,
                                    codecs = v.codecs,
                                    estimatedBytes = est,
                                    segmentCount = segmentCount,
                                )
                            )
                        }
                    }
                    parsed.subtitles.forEach { s ->
                        subtitles.add(
                            SubtitleOption(
                                url = s.url,
                                label = s.name,
                                lang = s.language,
                                isDefault = s.isDefault,
                            )
                        )
                    }
                }
            }.onFailure { err ->
                Log.w(TAG, "HLS probe failed for ${request.rawUrl}: ${err.message}")
            }
            if (!validPlaylist) return null
        } else if (kind == MediaKind.DASH) {
            var dashOk = false
            runCatching {
                val fetched = CronetHttpClient.fetchBytesWithFinalUrl(
                    startUrl = request.rawUrl,
                    referer = request.referer,
                    origin = request.origin,
                    userAgent = request.userAgent,
                    cookie = request.cookie,
                )
                val body = String(fetched.bytes, java.nio.charset.StandardCharsets.UTF_8)
                finalUrl = fetched.finalUrl
                val dash = CoreBridge.parseDash(fetched.finalUrl, body)
                if (dash.durationSecs > 0.0) {
                    resolvedDuration = dash.durationSecs
                }
                val bestAudioUrl = dash.audioTracks.firstOrNull()?.url
                dash.videoTracks.forEachIndexed { idx, v ->
                    if (idx == 0 && v.height > 0) {
                        resolvedWidth = v.width
                        resolvedHeight = v.height
                    }
                    val label = if (v.height > 0) "${v.height}p DASH" else "DASH ${idx + 1}"
                    val est = if (resolvedDuration > 0 && v.bandwidthBps > 0) {
                        ((v.bandwidthBps * resolvedDuration) / 8.0).toLong()
                    } else 0L
                    variants.add(
                        QualityOption(
                            id = "dash_$idx",
                            label = label,
                            url = v.url,
                            audioUrl = bestAudioUrl,
                            width = v.width,
                            height = v.height,
                            bandwidthBps = v.bandwidthBps,
                            codecs = v.codecs,
                            estimatedBytes = est,
                        )
                    )
                }
                dashOk = variants.isNotEmpty()
            }.onFailure { err ->
                Log.w(TAG, "DASH probe failed for ${request.rawUrl}: ${err.message}")
            }
            if (!dashOk) return null
        } else if (kind == MediaKind.MP4 || kind == MediaKind.WEBM) {
            sizeBytes = probeContentLength(
                startUrl = request.rawUrl,
                referer = request.referer,
                origin = request.origin,
                userAgent = request.userAgent,
                cookie = request.cookie,
            )
        }

        if (variants.isEmpty()) {
            variants.add(
                QualityOption(
                    id = "default",
                    label = formatResolutionLabel(resolvedWidth, resolvedHeight),
                    url = finalUrl,
                    width = resolvedWidth,
                    height = resolvedHeight,
                    estimatedBytes = sizeBytes,
                    segmentCount = segmentCount,
                )
            )
        }

        val cleanedTitle = MediaSniffRules.cleanMediaTitle(request.pageTitle, request.pageUrl)
            .ifBlank { request.pageTitle.trim() }
            .ifBlank { "网页视频" }

        return DetectedMedia(
            id = UUID.randomUUID().toString(),
            url = finalUrl,
            kind = finalKind,
            pageUrl = request.pageUrl,
            title = cleanedTitle,
            posterUrl = request.poster,
            durationSec = resolvedDuration,
            videoWidth = resolvedWidth,
            videoHeight = resolvedHeight,
            segmentCount = segmentCount,
            sizeBytes = sizeBytes,
            isLive = isLive,
            isEncrypted = isEncrypted,
            referer = request.referer,
            origin = request.origin,
            userAgent = request.userAgent,
            cookie = request.cookie,
            variants = variants,
            subtitles = subtitles,
        )
    }

    /**
     * Re-probes missing HLS duration/segmentCount or MP4/WEBM Content-Length for an already-detected item.
     */
    fun refreshMediaMetadata(media: DetectedMedia): DetectedMedia {
        if (!media.url.startsWith("http://", ignoreCase = true) &&
            !media.url.startsWith("https://", ignoreCase = true)
        ) {
            return media
        }
        return when (media.kind) {
            MediaKind.HLS -> {
                if (media.durationSec > 1.0 && media.segmentCount > 0 && media.variants.isNotEmpty()) {
                    return media
                }
                val reprobed = probeAndBuildDetectedMedia(
                    ProbeRequest(
                        rawUrl = media.url,
                        explicitKind = "hls",
                        pageUrl = media.pageUrl,
                        pageTitle = media.title,
                        poster = media.posterUrl,
                        durationSec = media.durationSec,
                        videoWidth = media.videoWidth,
                        videoHeight = media.videoHeight,
                        referer = media.referer,
                        origin = media.origin,
                        userAgent = media.userAgent,
                        cookie = media.cookie,
                    )
                ) ?: return media
                media.copy(
                    durationSec = if (reprobed.durationSec > 0.0) reprobed.durationSec else media.durationSec,
                    videoWidth = if (reprobed.videoWidth > 0) reprobed.videoWidth else media.videoWidth,
                    videoHeight = if (reprobed.videoHeight > 0) reprobed.videoHeight else media.videoHeight,
                    segmentCount = if (reprobed.segmentCount > 0) reprobed.segmentCount else media.segmentCount,
                    isLive = reprobed.isLive,
                    isEncrypted = reprobed.isEncrypted || media.isEncrypted,
                    variants = if (reprobed.variants.isNotEmpty()) reprobed.variants else media.variants,
                    subtitles = (media.subtitles + reprobed.subtitles).distinctBy { it.url },
                )
            }
            MediaKind.MP4, MediaKind.WEBM -> {
                if (media.sizeBytes > 0L) return media
                val len = probeContentLength(media.url, media.referer, media.origin, media.userAgent, media.cookie)
                if (len <= 0L) media
                else media.copy(
                    sizeBytes = len,
                    variants = media.variants.mapIndexed { idx, q ->
                        if (idx == 0 && q.estimatedBytes <= 0L) q.copy(estimatedBytes = len) else q
                    },
                )
            }
            else -> media
        }
    }
}
