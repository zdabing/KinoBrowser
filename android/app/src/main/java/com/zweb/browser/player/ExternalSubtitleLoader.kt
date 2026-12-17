package com.zweb.browser.player

import android.content.Context
import android.net.Uri
import android.util.Base64
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.text.CuesWithTiming
import androidx.media3.extractor.text.SubtitleParser
import androidx.media3.extractor.text.ssa.SsaParser
import androidx.media3.extractor.text.subrip.SubripParser
import androidx.media3.extractor.text.ttml.TtmlParser
import androidx.media3.extractor.text.webvtt.WebvttParser
import com.zweb.browser.browser.MediaSniffRules
import com.zweb.browser.network.CronetHttpClient
import java.net.URL
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** A single timed subtitle entry (microseconds, media timeline). */
data class TimedCues(val startUs: Long, val endUs: Long, val cues: List<Cue>)

/**
 * Loads sniffed web subtitles (VTT / SRT / ASS / TTML / HLS WebVTT playlists) out-of-band
 * with the page's Referer/Origin/Cookie, then hands parsed cues to the player.
 *
 * Previously remote subtitles were side-loaded into the ExoPlayer MediaItem. When the subtitle
 * host rejected ExoPlayer's request, or the "subtitle" was actually an HLS `.m3u8` playlist parsed
 * as WebVTT, the merged media period never finished loading and the player spun on "loading" forever.
 * Rendering cues ourselves keeps video playback completely independent of subtitle failures.
 */
@OptIn(UnstableApi::class)
object ExternalSubtitleLoader {
    private const val MAX_HLS_SEGMENTS = 2000
    private const val FETCH_TIMEOUT_MS = 12_000
    private const val MAX_CACHE_ENTRIES = 16
    private const val HLS_SUBTITLE_CONCURRENCY = 8
    const val MAX_SUBTITLE_BYTES = 8 * 1024 * 1024

    private val cueCache = object : LinkedHashMap<String, List<TimedCues>>(MAX_CACHE_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<TimedCues>>?): Boolean =
            size > MAX_CACHE_ENTRIES
    }

    fun getCached(url: String): List<TimedCues>? = synchronized(cueCache) { cueCache[url] }

    fun putCached(url: String, cues: List<TimedCues>) {
        synchronized(cueCache) { cueCache[url] = cues }
    }

    data class RequestHeaders(
        val referer: String = "",
        val origin: String = "",
        val userAgent: String = "",
        val cookie: String = "",
    )

    /** Suspends while fetching/parsing on IO. Throws with a user-readable message on failure. */
    suspend fun load(
        context: Context,
        url: String,
        headers: RequestHeaders,
        allowLocalUri: Boolean = false,
    ): List<TimedCues> {
        getCached(url)?.let { return it }
        val text = kotlinx.coroutines.withContext(Dispatchers.IO) {
            decodeText(fetchBytes(context, url, headers, allowLocalUri))
        }
        val trimmed = text.trimStart()
        val result = if (trimmed.startsWith("#EXTM3U")) {
            loadHlsSubtitlePlaylist(context, url, trimmed, headers)
        } else {
            parseDocument(text, url)
        }
        if (result.isEmpty()) error("字幕文件为空或格式不受支持")
        val sorted = result.sortedBy { it.startUs }
        putCached(url, sorted)
        return sorted
    }

    private suspend fun loadHlsSubtitlePlaylist(
        context: Context,
        playlistUrl: String,
        body: String,
        headers: RequestHeaders,
        depth: Int = 0,
    ): List<TimedCues> {
        if (depth >= 3) error("字幕播放列表嵌套过深")
        val lines = body.lines().map { it.trim() }
        // Master playlist pointing at a subtitle media playlist: follow the first entry.
        if (lines.any { it.startsWith("#EXT-X-STREAM-INF") || it.startsWith("#EXT-X-MEDIA:") } &&
            lines.none { it.startsWith("#EXTINF") }
        ) {
            val mediaUri = Regex("URI=\"([^\"]+)\"").find(body)?.groupValues?.get(1)
                ?: lines.firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
                ?: error("字幕播放列表无可用轨道")
            val childUrl = resolve(playlistUrl, mediaUri)
            val childHeaders = scopeHeadersForUrl(playlistUrl, childUrl, headers)
            val child = kotlinx.coroutines.withContext(Dispatchers.IO) {
                decodeText(fetchBytes(context, childUrl, childHeaders)).trimStart()
            }
            if (!child.startsWith("#EXTM3U")) return parseDocument(child, childUrl)
            return loadHlsSubtitlePlaylist(context, childUrl, child, childHeaders, depth + 1)
        }

        val segmentUrls = lines.filter { it.isNotEmpty() && !it.startsWith("#") }
            .take(MAX_HLS_SEGMENTS)
            .map { resolve(playlistUrl, it) }
        if (segmentUrls.isEmpty()) error("字幕播放列表为空")

        val sem = Semaphore(HLS_SUBTITLE_CONCURRENCY)
        val fetched = coroutineScope {
            segmentUrls.map { segUrl ->
                async(Dispatchers.IO) {
                    sem.withPermit {
                        runCatching {
                            val segHeaders = scopeHeadersForUrl(playlistUrl, segUrl, headers)
                            val segText = decodeText(fetchBytes(context, segUrl, segHeaders))
                            segUrl to segText
                        }
                    }
                }
            }.awaitAll()
        }

        val out = ArrayList<TimedCues>()
        var baseOffsetUs: Long? = null
        var firstError: Throwable? = null
        for (res in fetched) {
            val pair = res.getOrElse { err ->
                if (firstError == null) firstError = err
                null
            } ?: continue
            val (segUrl, segText) = pair
            // HLS WebVTT segments carry X-TIMESTAMP-MAP=MPEGTS:<90kHz>,LOCAL:<vtt time>. Normalise all
            // segments against the first one so the timeline starts where the video does.
            val segOffsetUs = parseTimestampMapOffsetUs(segText)
            val base = baseOffsetUs ?: segOffsetUs.also { baseOffsetUs = it }
            val shift = segOffsetUs - base
            parseDocument(segText, segUrl).forEach { tc ->
                out.add(tc.copy(startUs = tc.startUs + shift, endUs = tc.endUs + shift))
            }
        }
        if (out.isEmpty() && firstError != null) {
            throw firstError!!
        }
        // Segments frequently repeat cues that straddle boundaries.
        return out.distinctBy { Triple(it.startUs, it.endUs, it.cues.joinToString("|") { c -> c.text.toString() }) }
    }

    private fun parseTimestampMapOffsetUs(segment: String): Long {
        val line = segment.lineSequence().take(10).firstOrNull { it.startsWith("X-TIMESTAMP-MAP") } ?: return 0L
        val mpegts = Regex("MPEGTS:(\\d+)").find(line)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val local = Regex("LOCAL:([0-9:.]+)").find(line)?.groupValues?.get(1)?.let(::vttTimeToUs) ?: 0L
        return mpegts * 1_000_000L / 90_000L - local
    }

    private fun vttTimeToUs(s: String): Long {
        val parts = s.split(":")
        var total = 0.0
        for (p in parts) total = total * 60 + (p.toDoubleOrNull() ?: 0.0)
        return (total * 1_000_000).toLong()
    }

    private fun parseDocument(text: String, url: String): List<TimedCues> {
        val trimmed = text.trimStart()
        val lowerUrl = url.substringBefore('?').lowercase()
        val parser: SubtitleParser = when {
            trimmed.startsWith("WEBVTT") -> WebvttParser()
            trimmed.startsWith("[Script Info]", ignoreCase = true) ||
                trimmed.contains("[Events]", ignoreCase = true) -> SsaParser(null)
            trimmed.startsWith("<?xml") || trimmed.startsWith("<tt") -> TtmlParser()
            Regex("\\d{1,2}:\\d{2}:\\d{2}[,.]\\d{1,3}\\s*-->").containsMatchIn(trimmed) -> {
                // SRT-style timings without a WEBVTT header.
                if (lowerUrl.endsWith(".vtt")) return parseDocument("WEBVTT\n\n$trimmed", url) else SubripParser()
            }
            lowerUrl.endsWith(".srt") -> SubripParser()
            lowerUrl.endsWith(".ass") || lowerUrl.endsWith(".ssa") -> SsaParser(null)
            lowerUrl.endsWith(".ttml") || lowerUrl.endsWith(".dfxp") || lowerUrl.endsWith(".xml") -> TtmlParser()
            else -> WebvttParser()
        }
        val bytes = text.toByteArray(StandardCharsets.UTF_8)
        val out = ArrayList<TimedCues>()
        parser.parse(bytes, SubtitleParser.OutputOptions.allCues()) { cwt: CuesWithTiming ->
            if (cwt.cues.isEmpty() || cwt.startTimeUs == C.TIME_UNSET) return@parse
            val end = when {
                cwt.endTimeUs != C.TIME_UNSET -> cwt.endTimeUs
                cwt.durationUs != C.TIME_UNSET -> cwt.startTimeUs + cwt.durationUs
                else -> cwt.startTimeUs + 5_000_000L
            }
            out.add(TimedCues(cwt.startTimeUs, end, cwt.cues))
        }
        return out
    }

    fun isAllowedWebSubtitleUrl(url: String): Boolean {
        val lower = url.trim().lowercase()
        return lower.startsWith("http://") || lower.startsWith("https://")
    }

    private fun readBoundedBytes(stream: java.io.InputStream, maxBytes: Int = MAX_SUBTITLE_BYTES): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val n = stream.read(buf)
            if (n <= 0) break
            total += n
            if (total > maxBytes) error("字幕文件超过大小限制 (${maxBytes / (1024 * 1024)} MB)")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun fetchBytes(
        context: Context,
        url: String,
        headers: RequestHeaders,
        allowLocalUri: Boolean = false,
    ): ByteArray {
        val lower = url.trim().lowercase()
        return when {
            isAllowedWebSubtitleUrl(url) -> {
                CronetHttpClient.fetchBytesWithRedirects(
                    startUrl = url,
                    referer = headers.referer,
                    origin = headers.origin,
                    userAgent = headers.userAgent,
                    cookie = headers.cookie,
                    timeoutMs = FETCH_TIMEOUT_MS,
                    maxBytes = MAX_SUBTITLE_BYTES,
                ).first
            }
            lower.startsWith("data:") -> {
                if (url.length > MAX_SUBTITLE_BYTES * 2) error("data 字幕过大")
                val comma = url.indexOf(',')
                if (comma < 0) error("无效的 data 字幕")
                val meta = url.substring(5, comma)
                val payload = url.substring(comma + 1)
                val decoded = if (meta.contains(";base64", ignoreCase = true)) {
                    Base64.decode(payload, Base64.DEFAULT)
                } else {
                    Uri.decode(payload).toByteArray(StandardCharsets.UTF_8)
                }
                if (decoded.size > MAX_SUBTITLE_BYTES) error("字幕文件过大")
                decoded
            }
            allowLocalUri && (lower.startsWith("file:") || lower.startsWith("content:")) -> {
                context.contentResolver.openInputStream(Uri.parse(url))?.use { readBoundedBytes(it) }
                    ?: error("无法读取本地字幕")
            }
            lower.startsWith("file:") || lower.startsWith("content:") -> {
                error("网页禁止读取本地文件字幕")
            }
            lower.startsWith("blob:") -> error("网页 blob 字幕无法在外部播放器读取")
            else -> error("不支持的字幕地址")
        }
    }

    /** UTF-8/UTF-16 with BOM, strict UTF-8, then GB18030 (common for Chinese .srt/.ass). */
    private fun decodeText(bytes: ByteArray): String {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, StandardCharsets.UTF_8)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, 2, bytes.size - 2, StandardCharsets.UTF_16LE)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, StandardCharsets.UTF_16BE)
        }
        val strictUtf8 = runCatching {
            StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        }.getOrNull()
        if (strictUtf8 != null) return strictUtf8
        val gb = runCatching { Charset.forName("GB18030") }.getOrNull()
        return if (gb != null) String(bytes, gb) else String(bytes, StandardCharsets.UTF_8)
    }

    private fun scopeHeadersForUrl(baseUrl: String, targetUrl: String, headers: RequestHeaders): RequestHeaders {
        if (MediaSniffRules.isSameOrigin(baseUrl, targetUrl)) return headers
        val originOnly = runCatching {
            val u = URL(baseUrl)
            val p = if (u.port != -1) ":${u.port}" else ""
            "${u.protocol}://${u.host}$p"
        }.getOrDefault("")
        return headers.copy(
            cookie = "",
            origin = "",
            referer = originOnly,
        )
    }

    private fun resolve(base: String, ref: String): String = runCatching {
        val baseObj = URL(base)
        val resolved = URL(baseObj, ref).toString()
        val baseQuery = baseObj.query?.takeIf { it.isNotBlank() } ?: return@runCatching resolved
        if (resolved.contains('?')) return@runCatching resolved
        val hashIdx = resolved.indexOf('#')
        if (hashIdx >= 0) {
            resolved.substring(0, hashIdx) + "?" + baseQuery + resolved.substring(hashIdx)
        } else {
            "$resolved?$baseQuery"
        }
    }.getOrDefault(ref)
}
