package com.zweb.browser.browser

import android.net.Uri
import com.zweb.browser.bridge.CoreBridge
import com.zweb.browser.model.PrivacyShieldConfig
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

/**
 * Shared native Adblock + Pop-up/Ad-redirect filter backed by Rust `adblock-rust`.
 */
object AdBlockFilter {
    private val POPUNDER_URL_RE = Regex(
        "(?i)(?:/4/\\d{6,}\\b|/\\d{6,}/?\\?var=[a-z0-9]{5,}|/ad\\?[^#]*spotid=|\\bdovr=true\\b)"
    )

    private val AD_SUBDOMAIN_RE = Regex(
        "^(ad[sx]?\\d*|adserver|adservice|pop(under|up)?|smartpop|syndication|clicks?|trk|tracker|pixel|aff)\\."
    )

    private val SEARCH_AND_PORTAL_DOMAINS = setOf(
        "google.com", "google.com.hk", "google.com.vn",
        "bing.com", "duckduckgo.com", "baidu.com",
        "yandex.ru", "yahoo.com", "sogou.com",
        "github.com", "stackoverflow.com", "wikipedia.org",
        "reddit.com", "zhihu.com",
    )

    private val BLOCKED_SCHEMES = setOf(
        "intent",
        "market",
        "alipays",
        "alipay",
        "weixin",
        "wechat",
        "tbopen",
        "openapp",
        "snssdk1128",
        "snssdk1112",
        "kwai",
        "pinduoduo",
        "jdmobile",
        "baiduboxapp",
        "ucbrowser",
    )

    private val MULTI_PART_TLDS = setOf(
        "com.cn", "net.cn", "org.cn", "gov.cn", "edu.cn",
        "co.uk", "org.uk", "ac.uk",
        "com.vn", "net.vn", "org.vn",
        "com.tw", "com.hk", "co.jp", "ne.jp", "or.jp", "co.kr",
        "com.au", "com.br", "com.sg", "com.my",
        "github.io", "pages.dev", "vercel.app", "netlify.app", "appspot.com",
    )

    private val cacheEpoch = AtomicInteger(1)

    fun extractHost(url: String?): String {
        val raw = url?.trim().orEmpty()
        if (raw.isEmpty()) return ""
        val start = when {
            raw.startsWith("https://", ignoreCase = true) -> 8
            raw.startsWith("http://", ignoreCase = true) -> 7
            else -> return runCatching { Uri.parse(raw).host.orEmpty().trim().lowercase() }.getOrDefault("")
        }
        var slashIdx = raw.length
        for (i in start until raw.length) {
            val ch = raw[i]
            if (ch == '/' || ch == '?' || ch == '#') {
                slashIdx = i
                break
            }
        }
        var hostStart = start
        for (i in start until slashIdx) {
            if (raw[i] == '@') {
                hostStart = i + 1
            }
        }
        if (hostStart >= slashIdx) return ""
        if (raw[hostStart] == '[') {
            return runCatching { Uri.parse(raw).host.orEmpty().trim().lowercase() }.getOrDefault("")
        }
        var hostEnd = slashIdx
        for (i in hostStart until slashIdx) {
            if (raw[i] == ':') {
                hostEnd = i
                break
            }
        }
        if (hostEnd <= hostStart) return ""
        var hasUpper = false
        for (i in hostStart until hostEnd) {
            val c = raw[i]
            if (c in 'A'..'Z') {
                hasUpper = true
                break
            }
        }
        val slice = raw.substring(hostStart, hostEnd)
        return if (hasUpper) slice.lowercase() else slice
    }

    fun extractRegistrableDomain(host: String): String {
        val clean = host.trim().lowercase().trimEnd('.')
        if (clean.isEmpty() || clean.all { it.isDigit() || it == '.' }) return clean
        val parts = clean.split('.').filter { it.isNotEmpty() }
        if (parts.size <= 2) return clean
        val lastTwo = "${parts[parts.size - 2]}.${parts.last()}"
        return if (lastTwo in MULTI_PART_TLDS && parts.size >= 3) {
            "${parts[parts.size - 3]}.$lastTwo"
        } else {
            lastTwo
        }
    }

    fun isSameRegistrableSite(hostA: String, hostB: String): Boolean {
        if (hostA.isBlank() || hostB.isBlank()) return false
        return extractRegistrableDomain(hostA) == extractRegistrableDomain(hostB)
    }

    fun isHostInExemptList(pageHost: String, exemptList: List<String>): Boolean {
        val clean = pageHost.trim().lowercase()
        if (clean.isEmpty()) return false
        return exemptList.any { raw ->
            val h = raw.trim().lowercase()
            h.isNotEmpty() && (clean == h || clean.endsWith(".$h"))
        }
    }

    fun isBlockedAppScheme(url: String): Boolean {
        val raw = url.trim()
        val colonIdx = raw.indexOf(':')
        val scheme = if (colonIdx > 0 && raw.indexOfAny(charArrayOf('/', '?', '#')).let { it == -1 || colonIdx < it }) {
            raw.substring(0, colonIdx).lowercase()
        } else {
            runCatching { Uri.parse(raw).scheme.orEmpty().lowercase() }.getOrDefault("")
        }
        if (scheme.isBlank() || scheme == "http" || scheme == "https" || scheme == "about" || scheme == "blob" || scheme == "data" || scheme == "javascript") {
            return false
        }
        return scheme in BLOCKED_SCHEMES || raw.startsWith("intent:", ignoreCase = true)
    }

    private val decisionCache: MutableMap<String, Boolean> = Collections.synchronizedMap(
        object : LinkedHashMap<String, Boolean>(512, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean = size > 4096
        }
    )

    fun clearDecisionCache() {
        cacheEpoch.incrementAndGet()
        decisionCache.clear()
    }

    fun inferRequestType(url: String, headers: Map<String, String>? = null): String {
        val dest = headers?.entries
            ?.firstOrNull { it.key.equals("Sec-Fetch-Dest", ignoreCase = true) }
            ?.value
            ?.trim()
            ?.lowercase()
            .orEmpty()
        when (dest) {
            "script" -> return "script"
            "image" -> return "image"
            "style" -> return "stylesheet"
            "iframe", "frame" -> return "subdocument"
            "document" -> return "document"
            "font" -> return "font"
            "video", "audio" -> return "media"
            "object", "embed" -> return "object"
            "empty" -> return "xmlhttprequest"
        }
        val accept = headers?.entries
            ?.firstOrNull { it.key.equals("Accept", ignoreCase = true) }
            ?.value
            ?.lowercase()
            .orEmpty()
        if (accept.contains("text/css")) return "stylesheet"
        if (accept.startsWith("image/")) return "image"

        val lower = url.lowercase()
        if (lower.startsWith("ws://") || lower.startsWith("wss://")) return "websocket"
        val clean = lower.substringBefore('?').substringBefore('#')
        return when {
            clean.endsWith(".js") || clean.endsWith(".mjs") -> "script"
            clean.endsWith(".css") -> "stylesheet"
            clean.endsWith(".png") || clean.endsWith(".jpg") || clean.endsWith(".jpeg") ||
                clean.endsWith(".gif") || clean.endsWith(".webp") || clean.endsWith(".avif") ||
                clean.endsWith(".svg") || clean.endsWith(".ico") -> "image"
            clean.endsWith(".woff2") || clean.endsWith(".woff") || clean.endsWith(".ttf") ||
                clean.endsWith(".otf") -> "font"
            clean.endsWith(".m3u8") || clean.endsWith(".mpd") || clean.endsWith(".mp4") ||
                clean.endsWith(".webm") || clean.endsWith(".ts") || clean.endsWith(".m4s") -> "media"
            clean.endsWith(".html") || clean.endsWith(".htm") -> "subdocument"
            else -> "other"
        }
    }

    fun matchesAdRule(
        url: String,
        pageHost: String,
        customRules: List<String>,
        pageUrl: String = "",
        requestType: String = "other",
    ): Boolean {
        val pageKey = pageUrl.ifBlank { pageHost }
        val cacheKey = "${cacheEpoch.get()}|${customRules.hashCode()}|$requestType|$pageKey|$url"
        decisionCache[cacheKey]?.let { return it }
        val result = computeMatchesAdRule(url, pageHost, customRules, pageUrl, requestType)
        decisionCache[cacheKey] = result
        return result
    }

    private fun computeMatchesAdRule(
        url: String,
        pageHost: String,
        customRules: List<String>,
        pageUrl: String,
        requestType: String,
    ): Boolean {
        val host = extractHost(url)
        if (host.isEmpty()) return false
        val lowerUrl = url.lowercase()
        val cleanPath = lowerUrl.substringBefore('?').substringBefore('#')
        val isMediaAsset = cleanPath.endsWith(".m3u8") ||
            cleanPath.endsWith(".mpd") ||
            cleanPath.endsWith(".mp4") ||
            cleanPath.endsWith(".webm") ||
            cleanPath.endsWith(".ts") ||
            cleanPath.endsWith(".m4s") ||
            cleanPath.endsWith(".html") ||
            cleanPath.endsWith(".htm")

        val isSameSite = pageHost.isNotBlank() && isSameRegistrableSite(host, pageHost)
        if (isSameSite && isMediaAsset) {
            return false
        }

        val effectivePageUrl = pageUrl.ifBlank {
            if (pageHost.isNotBlank()) "https://$pageHost/" else ""
        }
        val nativeDecision = runCatching {
            CoreBridge.checkAdRequest(url, effectivePageUrl, requestType)
        }.getOrNull()
        if (nativeDecision != null) {
            if (nativeDecision.matchedException) {
                return false
            }
            if (nativeDecision.blocked) {
                return true
            }
            return !isSameSite && POPUNDER_URL_RE.containsMatchIn(url)
        }

        // Minimal fallback when native .so is unavailable (e.g. JVM unit tests).
        if (!isSameSite && (AD_SUBDOMAIN_RE.containsMatchIn(host) || POPUNDER_URL_RE.containsMatchIn(url))) {
            return true
        }
        return customRules.any { rule ->
            val r = rule.trim().lowercase()
            r.isNotEmpty() && lowerUrl.contains(r)
        }
    }

    fun isLikelyPopunderOrAd(url: String, pageHost: String, customRules: List<String>): Boolean =
        isBlockedAppScheme(url) || matchesAdRule(url, pageHost, customRules)

    fun shouldBlockAd(
        url: String,
        pageHost: String,
        cfg: PrivacyShieldConfig,
        pageUrl: String = "",
        requestType: String = "other",
    ): Boolean {
        if (!cfg.adBlockEnabled) return false
        if (isHostInExemptList(pageHost, cfg.adExemptHosts)) return false
        return matchesAdRule(url, pageHost, cfg.customAdRules, pageUrl, requestType)
    }

    fun shouldPromptExternalRedirect(
        targetUrl: String,
        currentPageUrl: String,
        cfg: PrivacyShieldConfig,
    ): Boolean {
        if (targetUrl.isBlank() || targetUrl == "about:blank") return false
        if (!targetUrl.startsWith("http://", ignoreCase = true) && !targetUrl.startsWith("https://", ignoreCase = true)) {
            return false
        }
        if (currentPageUrl.isBlank() || currentPageUrl == "about:blank") return false
        val sourceHost = extractHost(currentPageUrl)
        val targetHost = extractHost(targetUrl)
        if (sourceHost.isBlank() || targetHost.isBlank()) return false
        if (isSameRegistrableSite(sourceHost, targetHost)) return false
        if (!cfg.popupBlockerEnabled || isHostInExemptList(sourceHost, cfg.popupExemptHosts)) {
            return false
        }
        if (extractRegistrableDomain(sourceHost) in SEARCH_AND_PORTAL_DOMAINS) {
            return false
        }
        return true
    }

    fun isPopupRedirectBlocked(
        targetUrl: String,
        currentPageUrl: String,
        cfg: PrivacyShieldConfig,
        isNewWindow: Boolean = false,
    ): Boolean {
        if (isBlockedAppScheme(targetUrl)) return true
        val pageHost = extractHost(currentPageUrl)
        if (!cfg.popupBlockerEnabled || isHostInExemptList(pageHost, cfg.popupExemptHosts)) {
            return false
        }
        if (matchesAdRule(targetUrl, pageHost, cfg.customAdRules)) return true
        if (isNewWindow) {
            val targetHost = extractHost(targetUrl)
            if (targetHost.isNotEmpty() && pageHost.isNotEmpty() && !isSameRegistrableSite(targetHost, pageHost)) {
                return true
            }
        }
        return false
    }
}
