package com.zweb.browser.service

import android.webkit.CookieManager
import com.zweb.browser.browser.MediaSniffRules
import com.zweb.browser.model.DetectedMedia
import com.zweb.browser.model.MediaKind
import com.zweb.browser.model.QualityOption
import com.zweb.browser.model.RemoteDownloaderConfig
import com.zweb.browser.model.RemoteDownloaderType
import com.zweb.browser.model.SubtitleOption
import com.zweb.browser.network.CronetHttpClient
import java.net.InetAddress
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class SelectedVideoDownload(
    val media: DetectedMedia,
    val quality: QualityOption,
)

data class RemotePushResult(
    val ok: Boolean,
    val message: String,
)

/**
 * Native HTTP push client for remote Docker / desktop downloaders:
 * - StreamDock (m3u8-dl): POST /api/cat-catch (aligned with m3u8-dl cat_catch.rs + scriptcat-downloader.user.js)
 * - FluxDown (zerx-lab/FluxDown): POST /api/v1/tasks (Bearer + X-FluxDown-Token)
 */
object RemoteDownloaderClient {

    suspend fun pushMedia(
        config: RemoteDownloaderConfig,
        media: DetectedMedia,
        quality: QualityOption,
        editedTitle: String,
        tokenSessionJson: String,
    ): RemotePushResult = pushBatch(
        config = config,
        videos = listOf(SelectedVideoDownload(media, quality)),
        subtitles = media.subtitles,
        editedTitle = editedTitle,
        pageUrl = media.pageUrl,
        defaultReferer = media.referer,
        defaultOrigin = media.origin,
        defaultUserAgent = media.userAgent,
        defaultCookie = media.cookie,
        defaultCookieSourceUrl = media.url,
        tokenSessionJson = tokenSessionJson,
    )

    internal fun isPrivateOrLanHost(host: String): Boolean {
        val h = host.trim().lowercase().removePrefix("[").removeSuffix("]")
        if (h.isEmpty()) return false
        if (h == "localhost" || h == "127.0.0.1" || h == "::1" || h.endsWith(".local") || h.endsWith(".lan")) {
            return true
        }
        return runCatching {
            val addr = InetAddress.getByName(h)
            addr.isLoopbackAddress || addr.isSiteLocalAddress || addr.isLinkLocalAddress
        }.getOrDefault(false)
    }

    suspend fun pushBatch(
        config: RemoteDownloaderConfig,
        videos: List<SelectedVideoDownload>,
        subtitles: List<SubtitleOption>,
        editedTitle: String,
        pageUrl: String,
        defaultReferer: String,
        defaultOrigin: String = "",
        defaultUserAgent: String,
        defaultCookie: String,
        defaultCookieSourceUrl: String = "",
        tokenSessionJson: String,
    ): RemotePushResult = withContext(Dispatchers.IO) {
        val rawServer = config.serverUrl.trim()
        if (!rawServer.startsWith("http://", ignoreCase = true) &&
            !rawServer.startsWith("https://", ignoreCase = true)
        ) {
            return@withContext RemotePushResult(false, "请先填写有效的服务器地址（以 http:// 或 https:// 开头）")
        }
        val parsedUri = runCatching { URI(rawServer) }.getOrNull()
        val serverHost = parsedUri?.host.orEmpty()
        if (rawServer.startsWith("http://", ignoreCase = true) && !isPrivateOrLanHost(serverHost)) {
            return@withContext RemotePushResult(false, "公网远程下载器必须使用 https:// 加密传输（局域网/本机允许 http://）")
        }

        val normalizedVideos = videos.mapNotNull { sel ->
            val rawTarget = sel.quality.url.ifBlank { sel.media.url }.trim()
            val normUrl = MediaSniffRules.normalizeRemotePushUrl(rawTarget) ?: return@mapNotNull null
            sel.copy(quality = sel.quality.copy(url = normUrl))
        }
        val httpVideos = normalizedVideos.distinctBy { it.quality.url }
        val normalizedSubtitles = subtitles.mapNotNull { sub ->
            val normUrl = MediaSniffRules.normalizeRemotePushUrl(sub.url) ?: return@mapNotNull null
            sub.copy(url = normUrl)
        }
        val httpSubtitles = normalizedSubtitles.distinctBy { it.url }
        val droppedLocalOrInvalid = (videos.size - normalizedVideos.size) + (subtitles.size - normalizedSubtitles.size)
        if (httpVideos.isEmpty() && httpSubtitles.isEmpty()) {
            val hasMse = videos.any { it.media.url.startsWith("mse-record://") }
            val hasLocalLoopback = videos.any { sel ->
                val u = sel.quality.url.ifBlank { sel.media.url }.trim()
                MediaSniffRules.isLoopbackOrLocalProxyUrl(u)
            }
            val msg = when {
                hasMse -> "当前所选为本地 MSE 录制流，无法直接推送到远程下载器"
                hasLocalLoopback -> "当前所选为本机内存代理流 (127.0.0.1)，无法发送给其他设备，请选择远端直链或使用本地下载"
                else -> "请至少勾选 1 个可推送的远端视频或字幕资源"
            }
            return@withContext RemotePushResult(false, msg)
        }

        val rawFallbackTitle = httpVideos.firstOrNull()?.media?.title?.ifBlank { "视频" } ?: "字幕"
        val cleanedEdited = MediaSniffRules.cleanMediaTitle(editedTitle, pageUrl).ifBlank { editedTitle.trim() }
        val cleanedFallback = MediaSniffRules.cleanMediaTitle(rawFallbackTitle, pageUrl).ifBlank { rawFallbackTitle }
        val safeTitle = cleanedEdited
            .ifBlank { cleanedFallback }
            .replace(Regex("[\\\\/:*?\"<>|\\x00-\\x1f]"), "_")
            .take(100)
            .ifBlank { "视频" }

        return@withContext when (config.type) {
            RemoteDownloaderType.STREAMDOCK -> pushBatchToStreamDock(
                serverUrl = rawServer,
                secret = config.secret.trim(),
                videos = httpVideos,
                subtitles = httpSubtitles,
                safeTitle = safeTitle,
                pageUrl = pageUrl,
                defaultReferer = defaultReferer,
                defaultOrigin = defaultOrigin,
                defaultUserAgent = defaultUserAgent,
                defaultCookie = defaultCookie,
                defaultCookieSourceUrl = defaultCookieSourceUrl,
                tokenSessionJson = tokenSessionJson,
                droppedLocalOrInvalid = droppedLocalOrInvalid,
            )
            RemoteDownloaderType.FLUXDOWN -> pushBatchToFluxDown(
                serverUrl = rawServer,
                secret = config.secret.trim(),
                videos = httpVideos,
                subtitles = httpSubtitles,
                safeTitle = safeTitle,
                pageUrl = pageUrl,
                defaultReferer = defaultReferer,
                defaultOrigin = defaultOrigin,
                defaultUserAgent = defaultUserAgent,
                defaultCookie = defaultCookie,
                defaultCookieSourceUrl = defaultCookieSourceUrl,
                droppedLocalOrInvalid = droppedLocalOrInvalid,
            )
        }
    }

    private fun sanitizeHeaderValue(raw: String): String =
        raw.replace("\r", "").replace("\n", "").replace("\u0000", "").trim()

    private fun resolveScopedCookie(
        capturedCookie: String,
        cookieSourceUrl: String,
        targetUrl: String,
    ): String {
        val cleanCaptured = sanitizeHeaderValue(capturedCookie)
        if (cleanCaptured.isNotEmpty() &&
            (cookieSourceUrl.isBlank() || MediaSniffRules.isSameOrigin(cookieSourceUrl, targetUrl))
        ) {
            return cleanCaptured
        }
        val webViewCookie = runCatching {
            CookieManager.getInstance().getCookie(targetUrl).orEmpty()
        }.getOrDefault("")
        return sanitizeHeaderValue(webViewCookie)
    }

    internal fun resolveEffectiveVideoReferer(
        explicitReferer: String,
        sessionPlayerUrl: String,
        defaultReferer: String,
        pageUrl: String,
    ): String = sanitizeHeaderValue(explicitReferer)
        .ifEmpty { sanitizeHeaderValue(sessionPlayerUrl) }
        .ifEmpty { sanitizeHeaderValue(defaultReferer) }
        .ifEmpty {
            val cleanPage = sanitizeHeaderValue(pageUrl)
            if (MediaSniffRules.isRemotePushableHttpUrl(cleanPage)) cleanPage else ""
        }

    internal fun resolveEffectiveOrigin(
        explicitOrigin: String,
        sourcePageUrl: String,
        targetUrl: String,
    ): String {
        val cleanExplicit = sanitizeHeaderValue(explicitOrigin)
        if (cleanExplicit.isNotEmpty()) return cleanExplicit
        if (sourcePageUrl.isNotBlank() && !MediaSniffRules.isSameOrigin(sourcePageUrl, targetUrl)) {
            return MediaSniffRules.extractOriginOrEmpty(sourcePageUrl)
        }
        return ""
    }

    private fun isDashMpdUrl(targetUrl: String, kind: MediaKind): Boolean {
        val pathOnly = targetUrl.substringBefore('?').substringBefore('#').lowercase()
        return pathOnly.endsWith(".mpd") || (kind == MediaKind.DASH && !pathOnly.endsWith(".mp4") && !pathOnly.endsWith(".webm"))
    }

    private fun videoMimeAndExt(media: DetectedMedia, targetUrl: String): Pair<String, String> {
        val pathOnly = targetUrl.substringBefore('?').substringBefore('#').lowercase()
        val isHls = media.kind == MediaKind.HLS || pathOnly.endsWith(".m3u8") || pathOnly.endsWith(".m3u")
        return when {
            isHls -> "application/vnd.apple.mpegurl" to ".mp4"
            media.kind == MediaKind.WEBM || pathOnly.endsWith(".webm") -> "video/webm" to ".webm"
            pathOnly.endsWith(".mkv") -> "video/x-matroska" to ".mkv"
            pathOnly.endsWith(".mov") -> "video/quicktime" to ".mov"
            else -> "video/mp4" to ".mp4"
        }
    }

    /**
     * Validates & normalizes tokenSession strictly against m3u8-dl cat_catch.rs `parse_token_session`:
     * origin and playerUrl must both be valid http(s) URLs with identical origins, and movieId/sessionId/apiSecret
     * must be non-empty.
     */
    private fun normalizeValidTokenSession(tokenSessionJson: String): JSONObject? {
        if (tokenSessionJson.isBlank()) return null
        return runCatching {
            val raw = JSONObject(tokenSessionJson)
            val playerUrl = raw.optString("playerUrl").ifBlank { raw.optString("player_url") }.trim()
            if (!MediaSniffRules.isRemotePushableHttpUrl(playerUrl)) return@runCatching null
            val playerOrigin = MediaSniffRules.extractOriginOrEmpty(playerUrl)
            if (playerOrigin.isEmpty()) return@runCatching null
            val rawOrigin = raw.optString("origin").trim()
            val normalizedOrigin = if (rawOrigin.isNotEmpty()) {
                MediaSniffRules.extractOriginOrEmpty(rawOrigin)
            } else {
                playerOrigin
            }
            if (normalizedOrigin.isEmpty() || normalizedOrigin != playerOrigin) return@runCatching null

            val sessionId = raw.optString("sessionId").ifBlank { raw.optString("session_id") }.trim()
            val movieId = raw.optString("movieId").ifBlank { raw.optString("movie_id") }.trim()
            val apiSecret = raw.optString("apiSecret").ifBlank { raw.optString("api_secret") }.trim()
            if (sessionId.isEmpty() || movieId.isEmpty() || apiSecret.isEmpty()) return@runCatching null

            val guidId = raw.optString("guidId").ifBlank { raw.optString("guid_id") }.trim()
            val timeDiffMs = when {
                raw.has("timeDiffMs") -> raw.optLong("timeDiffMs", 0L)
                raw.has("timeDiff") -> raw.optLong("timeDiff", 0L)
                raw.has("time_diff_ms") -> raw.optLong("time_diff_ms", 0L)
                else -> 0L
            }
            val rawCookie = sanitizeHeaderValue(raw.optString("cookie"))
            val effectiveCookie = rawCookie.ifEmpty {
                sanitizeHeaderValue(
                    runCatching { CookieManager.getInstance().getCookie(playerUrl).orEmpty() }.getOrDefault("")
                )
            }

            JSONObject().apply {
                put("origin", playerOrigin)
                put("playerUrl", playerUrl)
                put("sessionId", sessionId)
                put("movieId", movieId)
                put("guidId", guidId)
                put("apiSecret", apiSecret)
                put("timeDiffMs", timeDiffMs)
                val issued = raw.opt("apiSecretIssuedAt") ?: raw.opt("api_secret_issued_at")
                if (issued != null && issued != JSONObject.NULL && issued.toString().isNotBlank()) {
                    put("apiSecretIssuedAt", issued)
                }
                if (effectiveCookie.isNotEmpty()) {
                    put("cookie", effectiveCookie)
                }
            }
        }.getOrNull()
    }

    private fun subtitleExtension(url: String): String {
        val pathOnly = url.substringBefore('?').substringBefore('#')
        return when {
            pathOnly.contains(".srt", ignoreCase = true) || url.contains(".srt", ignoreCase = true) -> ".srt"
            pathOnly.contains(".ass", ignoreCase = true) || url.contains(".ass", ignoreCase = true) -> ".ass"
            pathOnly.contains(".ssa", ignoreCase = true) || url.contains(".ssa", ignoreCase = true) -> ".ssa"
            else -> ".vtt"
        }
    }

    private fun subtitleMime(ext: String): String = when (ext) {
        ".srt" -> "application/x-subrip"
        ".ass" -> "text/x-ass"
        ".ssa" -> "text/x-ssa"
        else -> "text/vtt"
    }

    private fun subtitleFileName(safeTitle: String, sub: SubtitleOption, index: Int, totalCount: Int): String {
        val ext = subtitleExtension(sub.url)
        if (totalCount <= 1) return "$safeTitle$ext"
        val langTag = sub.lang.trim()
            .ifBlank { sub.label.trim() }
            .replace(Regex("[^A-Za-z0-9\\u4e00-\\u9fa5_-]"), "_")
            .take(16)
            .ifBlank { "sub${index + 1}" }
        return "$safeTitle.$langTag$ext"
    }

    private fun pushBatchToStreamDock(
        serverUrl: String,
        secret: String,
        videos: List<SelectedVideoDownload>,
        subtitles: List<SubtitleOption>,
        safeTitle: String,
        pageUrl: String,
        defaultReferer: String,
        defaultOrigin: String,
        defaultUserAgent: String,
        defaultCookie: String,
        defaultCookieSourceUrl: String,
        tokenSessionJson: String,
        droppedLocalOrInvalid: Int = 0,
    ): RemotePushResult {
        val supportedVideos = videos.filterNot { sel ->
            val targetUrl = sel.quality.url.ifBlank { sel.media.url }.trim()
            isDashMpdUrl(targetUrl, sel.media.kind)
        }
        val totalDropped = droppedLocalOrInvalid + (videos.size - supportedVideos.size)
        if (supportedVideos.isEmpty() && subtitles.isEmpty()) {
            return RemotePushResult(false, "StreamDock (m3u8-dl) 暂不支持 DASH (.mpd) 清单，请选择 HLS/MP4 资源或使用本地下载")
        }

        val base = serverUrl.trimEnd('/').replace(Regex("/api/cat-catch$", RegexOption.IGNORE_CASE), "")
        val endpoint = "$base/api/cat-catch"
        val normalizedSession = normalizeValidTokenSession(tokenSessionJson)
        val sessionPlayerUrl = normalizedSession?.optString("playerUrl")?.trim().orEmpty()

        val dataArray = JSONArray().apply {
            supportedVideos.forEachIndexed { idx, sel ->
                val media = sel.media
                val targetUrl = MediaSniffRules.normalizeRemotePushUrl(
                    sel.quality.url.ifBlank { media.url }.trim(),
                ) ?: return@forEachIndexed
                val srcPage = media.pageUrl.ifBlank { pageUrl }.trim()
                val (mime, ext) = videoMimeAndExt(media, targetUrl)
                val isHls = mime == "application/vnd.apple.mpegurl"
                val fileName = if (supportedVideos.size <= 1) "$safeTitle$ext" else "${safeTitle}_${idx + 1}$ext"

                val effReferer = resolveEffectiveVideoReferer(
                    explicitReferer = media.referer,
                    sessionPlayerUrl = sessionPlayerUrl,
                    defaultReferer = defaultReferer,
                    pageUrl = srcPage,
                )
                val effOrigin = resolveEffectiveOrigin(media.origin, effReferer.ifEmpty { srcPage }, targetUrl)
                val effCookie = resolveScopedCookie(media.cookie, media.url, targetUrl)
                val effUa = sanitizeHeaderValue(media.userAgent)
                val reqHeaders = JSONObject().apply {
                    if (effReferer.isNotEmpty()) put("referer", effReferer)
                    if (effOrigin.isNotEmpty()) put("origin", effOrigin)
                    if (effUa.isNotEmpty()) put("user-agent", effUa)
                    if (effCookie.isNotEmpty()) put("cookie", effCookie)
                }
                put(
                    JSONObject().apply {
                        put("url", targetUrl)
                        put("type", mime)
                        put("name", fileName)
                        if (MediaSniffRules.isRemotePushableHttpUrl(srcPage)) {
                            put("sourceUrl", srcPage)
                        }
                        put("requestHeaders", reqHeaders)
                        val isSignedHls = MediaSniffRules.isSignedHlsUrl(targetUrl) ||
                            MediaSniffRules.isSignedHlsUrl(media.url)
                        if (isHls && normalizedSession != null && isSignedHls) {
                            put("tokenSession", JSONObject(normalizedSession.toString()))
                        }
                    }
                )
            }

            subtitles.forEachIndexed { idx, sub ->
                val targetSubUrl = MediaSniffRules.normalizeRemotePushUrl(sub.url.trim()) ?: return@forEachIndexed
                val subExt = subtitleExtension(targetSubUrl)
                val subMime = subtitleMime(subExt)
                val subName = subtitleFileName(safeTitle, sub, idx, subtitles.size)
                val subRef = resolveEffectiveVideoReferer(
                    explicitReferer = defaultReferer.takeIf { it.trim() != pageUrl.trim() }.orEmpty(),
                    sessionPlayerUrl = sessionPlayerUrl,
                    defaultReferer = defaultReferer,
                    pageUrl = pageUrl,
                )
                val subOrigin = resolveEffectiveOrigin(defaultOrigin, subRef.ifEmpty { pageUrl }, targetSubUrl)
                val subCookie = resolveScopedCookie(defaultCookie, defaultCookieSourceUrl, targetSubUrl)
                val subUa = sanitizeHeaderValue(defaultUserAgent)
                val subHeaders = JSONObject().apply {
                    if (subRef.isNotEmpty()) put("referer", subRef)
                    if (subOrigin.isNotEmpty()) put("origin", subOrigin)
                    if (subUa.isNotEmpty()) put("user-agent", subUa)
                    if (subCookie.isNotEmpty()) put("cookie", subCookie)
                }
                put(
                    JSONObject().apply {
                        put("url", targetSubUrl)
                        put("type", subMime)
                        put("name", subName)
                        if (MediaSniffRules.isRemotePushableHttpUrl(pageUrl)) {
                            put("sourceUrl", pageUrl.trim())
                        }
                        put("requestHeaders", subHeaders)
                    }
                )
            }
        }

        val body = JSONObject().apply {
            put("action", "catch")
            put("data", dataArray)
        }.toString()

        val headers = buildMap {
            put("Content-Type", "application/json; charset=utf-8")
            if (secret.isNotBlank()) put("Authorization", sanitizeHeaderValue(secret))
        }

        val droppedSuffix = if (totalDropped > 0) "，已忽略 $totalDropped 项不支持/本机资源" else ""
        val batchAttempt = try {
            CronetHttpClient.postJson(
                endpoint = endpoint,
                headers = headers,
                jsonBody = body,
                timeoutMs = 20_000,
            )
        } catch (err: Exception) {
            return RemotePushResult(false, "无法连接远程下载器：${err.message ?: "网络异常"}")
        }
        val (batchStatus, batchText) = batchAttempt
        val batchResult = parseStreamDockResponse(
            status = batchStatus,
            text = batchText,
            expectedCount = dataArray.length(),
            summary = buildSelectionLabel(supportedVideos.size, subtitles.size),
            droppedSuffix = droppedSuffix,
        )
        if (batchResult.ok || dataArray.length() <= 1 || (batchStatus != 400 && batchStatus != 422)) {
            return batchResult
        }

        // Batch returned 400/422: retry each item individually so one bad URL/header does not drop the rest.
        var addedTotal = 0
        var skippedTotal = 0
        val failedReasons = mutableListOf<String>()
        for (i in 0 until dataArray.length()) {
            val item = dataArray.getJSONObject(i)
            val itemName = item.optString("name").ifBlank { "第 ${i + 1} 项" }
            val singleBody = JSONObject().apply {
                put("action", "catch")
                put("data", JSONArray().put(item))
            }.toString()
            val singleResp = try {
                CronetHttpClient.postJson(
                    endpoint = endpoint,
                    headers = headers,
                    jsonBody = singleBody,
                    timeoutMs = 20_000,
                )
            } catch (err: Exception) {
                failedReasons.add("$itemName: ${err.message ?: "网络异常"}")
                continue
            }
            val parsed = runCatching { JSONObject(singleResp.second.trim()) }.getOrNull()
            val code = parsed?.optInt("code", -1) ?: -1
            if (singleResp.first in 200..299 && code == 0) {
                val d = parsed?.optJSONObject("data")
                addedTotal += d?.optInt("added", 1) ?: 1
                skippedTotal += d?.optInt("skipped", 0) ?: 0
            } else {
                val msg = parsed?.optString("message")?.ifBlank { null } ?: "HTTP ${singleResp.first}"
                failedReasons.add("$itemName: $msg")
            }
        }
        val accepted = addedTotal + skippedTotal
        return if (accepted > 0) {
            val failPart = if (failedReasons.isNotEmpty()) {
                "；失败 ${failedReasons.size} 项（${failedReasons.joinToString("，")}）"
            } else ""
            RemotePushResult(
                true,
                "已逐条发送到 StreamDock（新增 $addedTotal，跳过 $skippedTotal$droppedSuffix$failPart）",
            )
        } else {
            RemotePushResult(
                false,
                failedReasons.firstOrNull() ?: batchResult.message,
            )
        }
    }

    private fun parseStreamDockResponse(
        status: Int,
        text: String,
        expectedCount: Int,
        summary: String,
        droppedSuffix: String,
    ): RemotePushResult {
        val trimmed = text.trim()
        if (trimmed.isNotEmpty()) {
            val parsed = runCatching { JSONObject(trimmed) }.getOrNull()
            if (parsed != null) {
                val code = parsed.optInt("code", -1)
                if (status in 200..299 && code == 0) {
                    val d = parsed.optJSONObject("data")
                    val added = d?.optInt("added", expectedCount) ?: expectedCount
                    val skipped = d?.optInt("skipped", 0) ?: 0
                    return RemotePushResult(
                        true,
                        "已发送到 StreamDock（$summary · 新增 $added，跳过 $skipped$droppedSuffix）",
                    )
                }
                val msg = parsed.optString("message").ifBlank { "服务器拒绝请求 (HTTP $status)" }
                return RemotePushResult(false, msg)
            }
        }
        return when (status) {
            401 -> RemotePushResult(false, "访问密码 (DS_SECRET) 错误或未授权 (HTTP 401)")
            403 -> RemotePushResult(false, "StreamDock 拒绝访问，请检查密码或来源限制 (HTTP 403)")
            404 -> RemotePushResult(false, "未找到 /api/cat-catch 接口，请检查服务器地址 (HTTP 404)")
            502, 503, 504 -> RemotePushResult(false, "StreamDock 服务不可用或网关超时 (HTTP $status)")
            in 200..299 -> RemotePushResult(false, "返回了非 JSON 响应，请检查服务器端口是否正确")
            else -> RemotePushResult(false, "发送失败 (HTTP $status)")
        }
    }

    private fun pushBatchToFluxDown(
        serverUrl: String,
        secret: String,
        videos: List<SelectedVideoDownload>,
        subtitles: List<SubtitleOption>,
        safeTitle: String,
        pageUrl: String,
        defaultReferer: String,
        defaultOrigin: String,
        defaultUserAgent: String,
        defaultCookie: String,
        defaultCookieSourceUrl: String,
        droppedLocalOrInvalid: Int = 0,
    ): RemotePushResult {
        val base = serverUrl.trimEnd('/').replace(Regex("/api/v1/tasks$", RegexOption.IGNORE_CASE), "")
        val endpoint = "$base/api/v1/tasks"
        val cleanSecret = sanitizeHeaderValue(secret)

        val authHeaders = buildMap {
            put("Content-Type", "application/json; charset=utf-8")
            if (cleanSecret.isNotEmpty()) {
                put("Authorization", "Bearer $cleanSecret")
                put("X-FluxDown-Token", cleanSecret)
            }
        }

        val tasks = mutableListOf<Triple<String, String, JSONObject>>()
        videos.forEachIndexed { idx, sel ->
            val media = sel.media
            val targetUrl = MediaSniffRules.normalizeRemotePushUrl(
                sel.quality.url.ifBlank { media.url }.trim(),
            ) ?: return@forEachIndexed
            val srcPage = media.pageUrl.ifBlank { pageUrl }.trim()
            val (_, ext) = videoMimeAndExt(media, targetUrl)
            val fileName = if (videos.size <= 1) "$safeTitle$ext" else "${safeTitle}_${idx + 1}$ext"
            val effRef = resolveEffectiveVideoReferer(
                explicitReferer = media.referer,
                sessionPlayerUrl = "",
                defaultReferer = defaultReferer,
                pageUrl = srcPage,
            )
            val effOrigin = resolveEffectiveOrigin(media.origin, effRef.ifEmpty { srcPage }, targetUrl)
            val effUa = sanitizeHeaderValue(media.userAgent)
            val effCookie = resolveScopedCookie(media.cookie, media.url, targetUrl)
            val reqHeaders = JSONObject().apply {
                if (effRef.isNotEmpty()) put("Referer", effRef)
                if (effOrigin.isNotEmpty()) put("Origin", effOrigin)
                if (effUa.isNotEmpty()) put("User-Agent", effUa)
                if (effCookie.isNotEmpty()) put("Cookie", effCookie)
            }
            tasks.add(Triple(targetUrl, fileName, reqHeaders))
        }
        subtitles.forEachIndexed { idx, sub ->
            val targetSubUrl = MediaSniffRules.normalizeRemotePushUrl(sub.url.trim()) ?: return@forEachIndexed
            val fileName = subtitleFileName(safeTitle, sub, idx, subtitles.size)
            val subRef = resolveEffectiveVideoReferer(
                explicitReferer = defaultReferer,
                sessionPlayerUrl = "",
                defaultReferer = defaultReferer,
                pageUrl = pageUrl,
            )
            val subOrigin = resolveEffectiveOrigin(defaultOrigin, subRef.ifEmpty { pageUrl }, targetSubUrl)
            val subUa = sanitizeHeaderValue(defaultUserAgent)
            val subCookie = resolveScopedCookie(defaultCookie, defaultCookieSourceUrl, targetSubUrl)
            val reqHeaders = JSONObject().apply {
                if (subRef.isNotEmpty()) put("Referer", subRef)
                if (subOrigin.isNotEmpty()) put("Origin", subOrigin)
                if (subUa.isNotEmpty()) put("User-Agent", subUa)
                if (subCookie.isNotEmpty()) put("Cookie", subCookie)
            }
            tasks.add(Triple(targetSubUrl, fileName, reqHeaders))
        }

        var okCount = 0
        var firstError: String? = null
        tasks.forEach { (url, fileName, reqHeaders) ->
            val body = JSONObject().apply {
                put("url", url)
                put("filename", fileName)
                if (reqHeaders.length() > 0) put("headers", reqHeaders)
            }.toString()

            val res = executeJsonPost(endpoint, authHeaders, body) { status, text ->
                if (status in 200..299) {
                    return@executeJsonPost RemotePushResult(true, "OK")
                }
                val parsedMsg = runCatching { JSONObject(text.trim()).optString("message") }.getOrNull().orEmpty()
                if (parsedMsg.isNotBlank()) {
                    return@executeJsonPost RemotePushResult(false, "$parsedMsg (HTTP $status)")
                }
                when (status) {
                    401 -> RemotePushResult(false, "FluxDown Token 错误或未授权 (HTTP 401)")
                    403 -> RemotePushResult(false, "FluxDown 拒绝访问，请确认已开启 Management API (HTTP 403)")
                    404 -> RemotePushResult(false, "未找到 /api/v1/tasks 接口，请检查服务器地址与端口 (HTTP 404)")
                    502, 503, 504 -> RemotePushResult(false, "FluxDown 服务不可用或超时 (HTTP $status)")
                    else -> RemotePushResult(false, "发送失败 (HTTP $status)")
                }
            }
            if (res.ok) okCount++ else if (firstError == null) firstError = res.message
        }

        val total = tasks.size
        val droppedSuffix = if (droppedLocalOrInvalid > 0) "，已忽略 $droppedLocalOrInvalid 项不支持/本机资源" else ""
        return when {
            okCount == total -> RemotePushResult(
                true,
                "已发送到 FluxDown（${buildSelectionLabel(videos.size, subtitles.size)}$droppedSuffix）",
            )
            okCount > 0 -> RemotePushResult(
                true,
                "已发送 $okCount/$total 项到 FluxDown（部分失败：${firstError.orEmpty()}$droppedSuffix）",
            )
            else -> RemotePushResult(false, firstError ?: "发送到 FluxDown 失败")
        }
    }

    private fun buildSelectionLabel(videoCount: Int, subtitleCount: Int): String = buildList {
        if (videoCount > 0) add("$videoCount 视频")
        if (subtitleCount > 0) add("$subtitleCount 字幕")
    }.joinToString(" + ").ifBlank { "0 项" }

    private fun executeJsonPost(
        endpoint: String,
        headers: Map<String, String>,
        jsonBody: String,
        parser: (Int, String) -> RemotePushResult,
    ): RemotePushResult {
        return try {
            val (status, respText) = CronetHttpClient.postJson(
                endpoint = endpoint,
                headers = headers,
                jsonBody = jsonBody,
                timeoutMs = 20_000,
            )
            parser(status, respText)
        } catch (err: Exception) {
            RemotePushResult(false, "无法连接远程下载器：${err.message ?: "网络异常"}")
        }
    }
}
