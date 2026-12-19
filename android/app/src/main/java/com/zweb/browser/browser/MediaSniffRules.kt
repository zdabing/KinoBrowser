package com.zweb.browser.browser

import android.net.Uri
import com.zweb.browser.proxy.LocalMediaProxy
import java.net.URI
import java.net.URLDecoder

/**
 * Single source of truth for media/subtitle URL classification, proprietary M3U8 detection,
 * and mobile-to-desktop host rewriting for Chromium WebView + Cronet.
 */
object MediaSniffRules {

    private val DISALLOWED_SCRIPT_EXTS = listOf(
        ".php", ".asp", ".aspx", ".jsp", ".html", ".htm", ".js", ".css", ".json",
    )

    private val SUBTITLE_EXTS = listOf(".vtt", ".srt", ".ass", ".ssa")

    private val DIRECT_MEDIA_EXTS = listOf(".m3u8", ".mpd", ".mp4", ".webm", ".mov", ".m4v", ".flv")

    fun isDisallowedScriptEndpoint(url: String): Boolean {
        val pathOnly = url.substringBefore('?').substringBefore('#').lowercase()
        return DISALLOWED_SCRIPT_EXTS.any { pathOnly.endsWith(it) }
    }

    fun isSubtitleUrl(url: String): Boolean {
        val pathOnly = url.substringBefore('?').substringBefore('#').lowercase()
        return SUBTITLE_EXTS.any { pathOnly.endsWith(it) }
    }

    fun extractSubtitleLabel(url: String): String {
        val pathOnly = url.substringBefore('?').substringBefore('#')
        return runCatching {
            URLDecoder.decode(pathOnly.substringAfterLast('/'), "UTF-8")
        }.getOrDefault("外挂字幕").ifBlank { "外挂字幕" }.take(40)
    }

    fun isMediaManifestOrVideoUrl(url: String): Boolean {
        if (isDisallowedScriptEndpoint(url)) return false
        val lower = url.lowercase()
        val pathOnly = lower.substringBefore('?').substringBefore('#')
        if (DIRECT_MEDIA_EXTS.any { pathOnly.endsWith(it) }) return true
        if (lower.contains("googlevideo.com/videoplayback") && lower.contains("mime=video")) return true
        if (lower.contains("douyinvod.com/") && lower.contains("/video/tos/")) return true
        if (lower.contains("bytetos.com/tos-cn-v-") && lower.contains(".mp4")) return true
        return false
    }

    fun isProprietaryEncryptedM3u8(content: String): Boolean =
        content.contains("#GAZE-U4") ||
            content.contains("\n!u4") ||
            content.contains("\r\n!u4")

    /**
     * Returns true if the URL points to loopback (127.0.0.0/8, localhost, ::1, 0.0.0.0)
     * or KinoBrowser's in-process LocalMediaProxy. Such URLs are only reachable inside this phone.
     */
    fun isLoopbackOrLocalProxyUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return false
        if (LocalMediaProxy.isLocalProxyUrl(trimmed)) return true
        return runCatching {
            val uri = URI(trimmed)
            val host = uri.host?.trim()?.lowercase()?.removePrefix("[")?.removeSuffix("]").orEmpty()
            host == "localhost" ||
                host == "0.0.0.0" ||
                host == "::1" ||
                host == "0:0:0:0:0:0:0:1" ||
                host.startsWith("127.")
        }.getOrElse {
            val lower = trimmed.lowercase()
            lower.startsWith("http://127.") ||
                lower.startsWith("https://127.") ||
                lower.startsWith("http://localhost") ||
                lower.startsWith("https://localhost") ||
                lower.startsWith("http://[::1]") ||
                lower.startsWith("http://0.0.0.0")
        }
    }

    /**
     * Normalizes a media/subtitle URL for pushing to an external/remote downloader (StreamDock / FluxDown):
     * rejects non-http(s), loopback/local-proxy, and userinfo URLs, and percent-encodes unsafe path/query/fragment
     * characters (spaces, quotes, `)`, brackets, etc.) while preserving `(` for CDN signature compatibility and
     * avoiding double-encoding existing `%XX` escapes.
     */
    fun normalizeRemotePushUrl(rawUrl: String): String? {
        val trimmed = rawUrl.trim()
        if (!trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return null
        }
        if (isLoopbackOrLocalProxyUrl(trimmed)) return null

        val schemeEnd = trimmed.indexOf("://")
        if (schemeEnd < 0) return null
        val afterScheme = schemeEnd + 3
        val tailStart = (afterScheme until trimmed.length).firstOrNull { idx ->
            val c = trimmed[idx]
            c == '/' || c == '?' || c == '#'
        } ?: trimmed.length

        val authorityPart = trimmed.substring(0, tailStart)
        val tail = trimmed.substring(tailStart)
        val encodedTail = if (tail.isEmpty()) {
            ""
        } else {
            buildString(tail.length + 16) {
                var i = 0
                while (i < tail.length) {
                    val c = tail[i]
                    when {
                        c == '%' -> {
                            val hasValidHex = i + 2 < tail.length &&
                                tail[i + 1].digitToIntOrNull(16) != null &&
                                tail[i + 2].digitToIntOrNull(16) != null
                            if (hasValidHex) {
                                append(tail[i])
                                append(tail[i + 1])
                                append(tail[i + 2])
                                i += 3
                                continue
                            } else {
                                append("%25")
                            }
                        }
                        c.code <= 0x20 || c.code == 0x7f || c in UNSAFE_REMOTE_URL_CHARS -> {
                            append('%')
                            append(String.format(java.util.Locale.US, "%02X", c.code))
                        }
                        else -> append(c)
                    }
                    i++
                }
            }
        }
        val encoded = authorityPart + encodedTail
        return runCatching {
            val uri = URI(encoded)
            val scheme = uri.scheme?.lowercase().orEmpty()
            val host = uri.host.orEmpty()
            if ((scheme == "http" || scheme == "https") &&
                host.isNotBlank() &&
                uri.userInfo.isNullOrEmpty()
            ) {
                encoded
            } else {
                null
            }
        }.getOrNull()
    }

    private const val UNSAFE_REMOTE_URL_CHARS = " '\")[]{}|^`<>\\"

    /**
     * Checks whether a media/subtitle URL can be pushed to an external/remote downloader (StreamDock / FluxDown),
     * matching m3u8-dl's normalize_download_url rules while excluding local loopback & mse-record:// streams.
     */
    fun isRemotePushableHttpUrl(rawUrl: String): Boolean = normalizeRemotePushUrl(rawUrl) != null

    /**
     * Matches m3u8-dl's isSignedHlsCandidate: path has `/bcdn_token=` OR query has both `token` and `expires`.
     */
    fun isSignedHlsUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (!trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return false
        }
        return runCatching {
            val parsed = Uri.parse(trimmed)
            val path = parsed.encodedPath.orEmpty()
            if (path.contains("/bcdn_token=")) return@runCatching true
            val token = parsed.getQueryParameter("token").orEmpty().trim()
            val expires = parsed.getQueryParameter("expires").orEmpty().trim()
            token.isNotEmpty() && expires.isNotEmpty()
        }.getOrDefault(false)
    }

    fun normalizeTokenPathValue(raw: String): String {
        var out = raw.trim()
        repeat(2) {
            val lower = out.lowercase()
            if (lower.startsWith("%2f") || lower.startsWith("%252f")) {
                out = runCatching { URLDecoder.decode(out, "UTF-8") }.getOrDefault(out)
            } else {
                return out
            }
        }
        return out
    }

    /**
     * Mirrors m3u8-dl scriptcat-downloader.user.js `applyFreshTokenToUrl`:
     * updates `token`, `expires`, `token_path`, and `vid` on matching signed HLS URLs.
     */
    fun applyFreshTokenToUrl(
        rawUrl: String,
        token: String,
        expires: String,
        tokenPath: String = "",
        vid: String = "",
    ): String {
        val cleanToken = token.trim()
        val cleanExpires = expires.trim()
        if (cleanToken.isEmpty() || cleanExpires.isEmpty()) return rawUrl
        if (!rawUrl.startsWith("http://", ignoreCase = true) &&
            !rawUrl.startsWith("https://", ignoreCase = true)
        ) {
            return rawUrl
        }
        return runCatching {
            val parsed = Uri.parse(rawUrl)
            val hasQueryAuth = !parsed.getQueryParameter("token").isNullOrBlank() &&
                !parsed.getQueryParameter("expires").isNullOrBlank()
            val normPath = normalizeTokenPathValue(tokenPath)
            val urlPath = parsed.encodedPath.orEmpty()
            val datePrefixMatch = Regex("^/\\d{8}(/.*)$").find(urlPath)
            val matchesTokenPath = normPath.isNotEmpty() && (
                urlPath.startsWith(normPath) ||
                    (datePrefixMatch != null && datePrefixMatch.groupValues[1].startsWith(normPath))
                )
            if (!hasQueryAuth && !matchesTokenPath) return@runCatching rawUrl

            val existingNames = parsed.queryParameterNames
            val builder = parsed.buildUpon().clearQuery()
            for (name in existingNames) {
                if (name == "token" || name == "expires" || name == "token_path" || name == "vid") continue
                for (v in parsed.getQueryParameters(name)) {
                    builder.appendQueryParameter(name, v)
                }
            }
            builder.appendQueryParameter("token", cleanToken)
            builder.appendQueryParameter("expires", cleanExpires)
            if (normPath.isNotEmpty()) {
                builder.appendQueryParameter("token_path", normPath)
            } else {
                val prevTp = parsed.getQueryParameter("token_path").orEmpty().trim()
                if (prevTp.isNotEmpty()) builder.appendQueryParameter("token_path", normalizeTokenPathValue(prevTp))
            }
            val cleanVid = vid.trim()
            if (cleanVid.isNotEmpty()) {
                builder.appendQueryParameter("vid", cleanVid)
            } else {
                val prevVid = parsed.getQueryParameter("vid").orEmpty().trim()
                if (prevVid.isNotEmpty()) builder.appendQueryParameter("vid", prevVid)
            }
            builder.build().toString()
        }.getOrDefault(rawUrl)
    }

    fun extractOriginOrEmpty(rawUrl: String): String = runCatching {
        val trimmed = rawUrl.trim()
        if (!trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return@runCatching ""
        }
        val uri = URI(trimmed)
        val scheme = uri.scheme?.lowercase() ?: return@runCatching ""
        val host = uri.host?.lowercase() ?: return@runCatching ""
        val port = uri.port
        val isDefaultPort = (scheme == "http" && port == 80) || (scheme == "https" && port == 443)
        if (port > 0 && !isDefaultPort) "$scheme://$host:$port" else "$scheme://$host"
    }.getOrDefault("")

    fun isSameOrigin(urlA: String, urlB: String): Boolean {
        val a = extractOriginOrEmpty(urlA)
        val b = extractOriginOrEmpty(urlB)
        return a.isNotEmpty() && a == b
    }

    private val GENERIC_MEDIA_TITLE_RE = Regex(
        "^(?:loading|player|video\\s*player|untitled|document|index|play|watch|home|just\\s*a\\s*moment|attention\\s*required|checking\\s*your\\s*browser|404|403|502|503|加载中|正在加载|请稍候|缓冲中|播放器|视频播放|在线播放|视频详情|无标题|未知视频|首页|未命名|网页视频|新标签页)(?:[\\s.!…·-]+)?$",
        RegexOption.IGNORE_CASE,
    )
    private val TITLE_NOISE_SEGMENT_RE = Regex(
        "^(?:(?:免费)?(?:在线|高清|超清|蓝光|流畅)?(?:观看|播放|完整版|未删减)|播放器|影视官网|[a-z0-9-]+(?:\\.[a-z0-9-]+)+)$",
        RegexOption.IGNORE_CASE,
    )
    private val TITLE_TAIL_SPLIT_RE = Regex("^(.*?)\\s*[-_|—·]\\s*([^-_|—·]+)$")

    /**
     * Mirrors m3u8-dl scriptcat-downloader.user.js `cleanTitleCandidate`:
     * strips trailing site domains / "在线观看" noise and rejects generic placeholder titles.
     */
    fun cleanMediaTitle(rawTitle: String, pageUrl: String = ""): String {
        var text = rawTitle.replace(Regex("\\s+"), " ").trim()
        if (text.length < 2) return ""
        if (text.startsWith("http://", ignoreCase = true) || text.startsWith("https://", ignoreCase = true)) {
            return ""
        }
        val lowerHost = runCatching {
            URI(pageUrl.trim()).host?.lowercase()?.removePrefix("www.").orEmpty()
        }.getOrDefault("")

        while (true) {
            val m = TITLE_TAIL_SPLIT_RE.matchEntire(text) ?: break
            val head = m.groupValues[1].trim()
            val tail = m.groupValues[2].trim()
            val tailNorm = tail.lowercase().removePrefix("www.")
            if (head.length >= 2 &&
                (tail.isEmpty() || TITLE_NOISE_SEGMENT_RE.matches(tail) || (lowerHost.isNotEmpty() && tailNorm == lowerHost))
            ) {
                text = head
            } else {
                break
            }
        }
        val textNorm = text.lowercase().removePrefix("www.")
        if (text.length < 2 || GENERIC_MEDIA_TITLE_RE.matches(text) || (lowerHost.isNotEmpty() && textNorm == lowerHost)) {
            return ""
        }
        return text.take(160)
    }

    fun rewriteMobileHostToDesktop(url: String): String? {
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
            return null
        }
        return runCatching {
            val parsed = Uri.parse(url)
            val host = parsed.host?.lowercase().orEmpty()
            if (host.isEmpty()) return null
            val dots = host.count { it == '.' }
            val desktopHost = when {
                host.startsWith("m.") && dots >= 3 -> host.removePrefix("m.")
                host.startsWith("mobile.") && dots >= 3 -> host.removePrefix("mobile.")
                host.startsWith("wap.") && dots >= 3 -> host.removePrefix("wap.")
                host.startsWith("m.") && dots == 2 -> "www." + host.removePrefix("m.")
                host.startsWith("mobile.") && dots == 2 -> "www." + host.removePrefix("mobile.")
                host.startsWith("wap.") && dots == 2 -> "www." + host.removePrefix("wap.")
                else -> return null
            }
            parsed.buildUpon().authority(desktopHost).build().toString()
        }.getOrNull()
    }

    private val LOCAL_HTTP_SUFFIXES = listOf(
        ".localhost", ".local", ".lan", ".home", ".internal", ".localdomain", ".intranet", ".arpa",
    )

    fun shouldDefaultToHttp(hostOrAuthority: String): Boolean {
        val authority = hostOrAuthority.trim()
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
            .substringAfterLast('@')
        if (authority.isEmpty()) return false
        if (authority.startsWith("[")) return true

        val colonIdx = authority.lastIndexOf(':')
        val host: String
        val port: String
        if (colonIdx > 0) {
            host = authority.substring(0, colonIdx)
            port = authority.substring(colonIdx + 1)
        } else {
            host = authority
            port = ""
        }
        if (port == "80") return true

        val lower = host.lowercase()
        if (lower == "localhost" || LOCAL_HTTP_SUFFIXES.any { lower.endsWith(it) }) {
            return true
        }
        val parts = lower.split('.')
        if (parts.size == 4 && parts.all { p ->
                val n = p.toIntOrNull()
                n != null && n in 0..255
            }
        ) {
            return true
        }
        return false
    }

    fun resolveOmniboxUrlOrNull(rawInput: String): String? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            return trimmed
        }
        if (trimmed.contains(' ')) return null
        val authority = trimmed.substringBefore('/').substringBefore('?').substringBefore('#')
        if (shouldDefaultToHttp(authority)) return "http://$trimmed"
        if (trimmed.contains('.')) return "https://$trimmed"
        return null
    }

    fun normalizeShortcutUrl(rawInput: String): String {
        val trimmed = rawInput.trim()
        if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            return trimmed
        }
        val authority = trimmed.substringBefore('/').substringBefore('?').substringBefore('#')
        return if (shouldDefaultToHttp(authority)) "http://$trimmed" else "https://$trimmed"
    }
}
