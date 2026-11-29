package com.zweb.browser.browser

import android.net.Uri
import com.zweb.browser.bridge.CoreBridge
import com.zweb.browser.model.PrivacyShieldConfig

/**
 * Shared native Adblock + Pop-up/Ad-redirect filter protecting main-site video playback
 * while blocking ad networks, popunders, cam banners, and external hijack redirects.
 */
object AdBlockFilter {
    val DEFAULT_BLOCKED_HOSTS: Set<String> = setOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "adservice.google.com",
        "pagead2.googlesyndication.com",
        "google-analytics.com",
        "googletagmanager.com",
        "an.yandex.ru",
        "sentry-cdn.com",
        "sentry.io",
        "bugsnag.com",
        "d2wy8f7a9ursnm.cloudfront.net",
        "popads.net",
        "popcash.net",
        "propellerads.com",
        "exoclick.com",
        "exosrv.com",
        "exdynsrv.com",
        "juicyads.com",
        "jads.co",
        "adtng.com",
        "trafficjunky.net",
        "trafficfactory.biz",
        "adsterra.com",
        "onclickalgo.com",
        "onclkds.com",
        "onclickmax.com",
        "onclickperformance.com",
        "realsrv.com",
        "tsyndicate.com",
        "magsrv.com",
        "hilltopads.net",
        "clickadu.com",
        "clickadilla.com",
        "admaven.com",
        "monetag.com",
        "alwingulla.com",
        "saawsedge.com",
        "strpst.com",
        "stripchat.com",
        "stripst.com",
        "striptracking.com",
        "doppiocdn.com",
        "doppiocdn.net",
        "doppiocdn.org",
        "doppiocdn.live",
        "xlirdr.com",
        "rmhfrtnd.com",
        "bngpt.com",
        "bongacams.com",
        "chaturbate.com",
        "myavlive.com",
        "livejasmin.com",
        "cam4.com",
        "awempire.com",
        "mnaspm.com",
        "o333o.com",
        "trafficstars.com",
        "ts-srv.com",
        "adspyglass.com",
        "adsco.re",
        "twinrdengine.com",
        "topcreativeformat.com",
        "highperformanceformat.com",
        "profitablecpmrate.com",
        "effectivegatecpm.com",
        "greentrafsa.com",
        "eix304.com",
        "luugy.com",
        "attirecideryeah.com",
        "acscdn.com",
        "dtscout.com",
        "betterbanner.org",
        "pushame.com",
        "wpadmngr.com",
        "bidgear.com",
        "criteo.com",
        "criteo.net",
        "taboola.com",
        "outbrain.com",
        "mgid.com",
        "adnxs.com",
        "rubiconproject.com",
        "pubmatic.com",
        "openx.net",
        "revcontent.com",
        "bidvertiser.com",
        "a-ads.com",
        "adskeeper.co.uk",
        "adcash.com",
        "ero-advertising.com",
        "plugrush.com",
        "adblade.com",
        "infolinks.com",
        "adform.net",
        "smartadserver.com",
        "scorecardresearch.com",
        "quantserve.com",
        "hotjar.com",
        "histats.com",
        "statcounter.com",
        "cloudflareinsights.com",
        "doubleverify.com",
        "moatads.com",
        "mc.yandex.ru",
        "connect.facebook.net",
        "union.baidu.com",
        "cpro.baidu.com",
        "pos.baidu.com",
        "hm.baidu.com",
        "eclick.baidu.com",
        "tanx.com",
        "alimama.com",
        "cnzz.com",
        "51.la",
        "miaozhen.com",
        "pangle-global.com",
        "pangolin-sdk-toutiao.com",
        "ads.youtube.com",
        "ads-twitter.com",
        "amazon-adsystem.com",
        "media.net",
        "casalemedia.com",
        "adsrvr.org",
    )

    val FIRST_PARTY_AD_PATH_HINTS: List<String> = listOf(
        "/banners/pr_advertising",
        "_ads_banner",
        "/ads/ads.js",
        "/pagead/",
        "/vast.xml",
        "/vpaid",
        "/popunder",
        "/adserver/",
        "/ads/prebid",
        "/banner_ad",
        "/adclick",
    )

    val DEFAULT_BLOCKED_PATH_HINTS: List<String> = listOf(
        "/vast.xml",
        "/vpaid",
        "/popunder",
        "/pagead/",
        "/ads/prebid",
        "/adserver/",
        "/adclick",
        "/banner_ad",
        "/banners/",
        "/ads/ads.js",
        "bugsnag.min.js",
        "bugsnag.js",
        "campaignid=",
        "campaigntype=",
        "creativeid=",
        "smartpop",
        "traffictype=",
        "trafficsubtype=",
        "banneriframe",
        "stripcash",
        "widgetv4universal",
        "widgetv4",
        "zoneid=",
        "idzone=",
        "adzone=",
        "/inpage",
        "/ad?",
        "spotid=",
        "dovr=",
        "type=300x250",
        "type=300x100",
    )

    private val POPUNDER_URL_RE = Regex(
        "(?i)(?:/4/\\d{6,}\\b|/\\d{6,}/?\\?var=[a-z0-9]{5,}|/ad\\?[^#]*spotid=|\\bdovr=true\\b)"
    )

    private val AD_SUBDOMAIN_RE = Regex(
        "^(ad[sx]?\\d*|adserver|pop(under|up)?|smartpop|syndication|banners?|clicks?|trk|tracker|pixel|creative|promo|delivery|aff)\\."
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
        "com.tw", "com.hk", "co.jp", "ne.jp", "co.kr",
        "com.au", "com.br", "com.sg", "com.my",
    )

    fun extractHost(url: String?): String = runCatching {
        Uri.parse(url.orEmpty()).host.orEmpty().trim().lowercase()
    }.getOrDefault("")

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
        val scheme = runCatching { Uri.parse(url).scheme.orEmpty().lowercase() }.getOrDefault("")
        if (scheme.isBlank() || scheme == "http" || scheme == "https" || scheme == "about" || scheme == "blob" || scheme == "data" || scheme == "javascript") {
            return false
        }
        return scheme in BLOCKED_SCHEMES || url.startsWith("intent:", ignoreCase = true)
    }

    fun matchesAdRule(url: String, pageHost: String, customRules: List<String>): Boolean {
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

        if (pageHost.isNotBlank() && isSameRegistrableSite(host, pageHost)) {
            if (!isMediaAsset && FIRST_PARTY_AD_PATH_HINTS.any { lowerUrl.contains(it) }) {
                return true
            }
            return runCatching { CoreBridge.isAdBlocked(url, pageHost) }.getOrDefault(false)
        }
        if (DEFAULT_BLOCKED_HOSTS.any { blocked -> host == blocked || host.endsWith(".$blocked") }) {
            return true
        }
        if (AD_SUBDOMAIN_RE.containsMatchIn(host)) {
            return true
        }
        if (!isMediaAsset && DEFAULT_BLOCKED_PATH_HINTS.any { lowerUrl.contains(it) }) {
            return true
        }
        if (POPUNDER_URL_RE.containsMatchIn(url)) {
            return true
        }
        if (customRules.any { rule ->
                val r = rule.trim().lowercase()
                r.isNotEmpty() && lowerUrl.contains(r)
            }
        ) {
            return true
        }
        return runCatching { CoreBridge.isAdBlocked(url, pageHost) }.getOrDefault(false)
    }

    fun isLikelyPopunderOrAd(url: String, pageHost: String, customRules: List<String>): Boolean =
        isBlockedAppScheme(url) || matchesAdRule(url, pageHost, customRules)

    fun shouldBlockAd(url: String, pageHost: String, cfg: PrivacyShieldConfig): Boolean {
        if (!cfg.adBlockEnabled) return false
        if (isHostInExemptList(pageHost, cfg.adExemptHosts)) return false
        return matchesAdRule(url, pageHost, cfg.customAdRules)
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
