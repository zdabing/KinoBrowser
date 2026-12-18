package com.zweb.browser.browser

import java.nio.charset.StandardCharsets

/**
 * Harmless HTTP 200 OK surrogate responses for blocked ad/tracker requests.
 * Returning neutral stubs instead of HTTP 403 avoids triggering `<script onerror>`,
 * `img.onerror`, or `fetch()` failure checks in anti-adblock detectors.
 */
object AdBlockSurrogates {

    data class SurrogatePayload(
        val mimeType: String,
        val encoding: String,
        val bytes: ByteArray,
    ) {
        fun bodyText(): String = String(bytes, StandardCharsets.UTF_8)

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is SurrogatePayload) return false
            return mimeType == other.mimeType && encoding == other.encoding && bytes.contentEquals(other.bytes)
        }

        override fun hashCode(): Int {
            var result = mimeType.hashCode()
            result = 31 * result + encoding.hashCode()
            result = 31 * result + bytes.contentHashCode()
            return result
        }
    }

    val TRANSPARENT_COLLAPSED_HTML_BYTES: ByteArray =
        "<style>html,body{margin:0!important;padding:0!important;background:transparent!important;display:none!important;overflow:hidden!important}</style>"
            .toByteArray(StandardCharsets.UTF_8)

    // Standard 43-byte 1x1 transparent GIF89a.
    val TRANSPARENT_1X1_GIF_BYTES: ByteArray = byteArrayOf(
        0x47, 0x49, 0x46, 0x38, 0x39, 0x61,
        0x01, 0x00, 0x01, 0x00,
        0x80.toByte(), 0x00, 0x00,
        0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x00, 0x00, 0x00,
        0x21, 0xF9.toByte(), 0x04, 0x01, 0x00, 0x00, 0x00, 0x00,
        0x2C, 0x00, 0x00, 0x00, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00,
        0x02, 0x02, 0x44, 0x01, 0x00,
        0x3B,
    )

    private val SURROGATE_ADSBYGOOGLE_JS: ByteArray = """
        (function(){
          try {
            window.canRunAds = true;
            window.adsLoaded = true;
            var q = Array.isArray(window.adsbygoogle) ? window.adsbygoogle.slice() : [];
            var api = q.slice();
            api.loaded = true;
            api.push = function(item) {
              if (typeof item === 'function') { try { item(); } catch(_) {} }
              return 0;
            };
            window.adsbygoogle = api;
            for (var i = 0; i < q.length; i++) {
              if (typeof q[i] === 'function') { try { q[i](); } catch(_) {} }
            }
          } catch(_) {}
        })();
    """.trimIndent().toByteArray(StandardCharsets.UTF_8)

    private val SURROGATE_GPT_JS: ByteArray = """
        (function(){
          try {
            window.canRunAds = true;
            var noop = function() { return this; };
            var pubadsObj = {
              addEventListener: noop,
              removeEventListener: noop,
              enableSingleRequest: noop,
              collapseEmptyDivs: noop,
              setTargeting: noop,
              clearTargeting: noop,
              setCookieOptions: noop,
              setPrivacySettings: noop,
              disableInitialLoad: noop,
              refresh: noop,
              getSlots: function() { return []; },
              setCentering: noop
            };
            var slotObj = {
              addService: function() { return slotObj; },
              setTargeting: function() { return slotObj; },
              defineSizeMapping: function() { return slotObj; },
              setCollapseEmptyDiv: function() { return slotObj; },
              getSlotElementId: function() { return ''; }
            };
            var mappingObj = {
              addSize: function() { return mappingObj; },
              build: function() { return []; }
            };
            var cmdQueue = (window.googletag && Array.isArray(window.googletag.cmd)) ? window.googletag.cmd.slice() : [];
            var gt = window.googletag || {};
            gt.apiReady = true;
            gt.pubadsReady = true;
            gt.cmd = {
              push: function(fn) {
                if (typeof fn === 'function') { try { fn(); } catch(_) {} }
                return 0;
              }
            };
            gt.pubads = function() { return pubadsObj; };
            gt.companionAds = function() { return pubadsObj; };
            gt.content = function() { return pubadsObj; };
            gt.defineSlot = function() { return slotObj; };
            gt.defineOutOfPageSlot = function() { return slotObj; };
            gt.sizeMapping = function() { return mappingObj; };
            gt.destroySlots = noop;
            gt.enableServices = noop;
            gt.display = noop;
            window.googletag = gt;
            for (var i = 0; i < cmdQueue.length; i++) {
              if (typeof cmdQueue[i] === 'function') { try { cmdQueue[i](); } catch(_) {} }
            }
          } catch(_) {}
        })();
    """.trimIndent().toByteArray(StandardCharsets.UTF_8)

    private val SURROGATE_ANALYTICS_JS: ByteArray = """
        (function(){
          try {
            window.canRunAds = true;
            window.dataLayer = window.dataLayer || [];
            if (typeof window.gtag !== 'function') {
              window.gtag = function() { window.dataLayer.push(arguments); };
            }
            if (typeof window.ga !== 'function') {
              var gaFn = function() {
                var last = arguments[arguments.length - 1];
                if (typeof last === 'function') { try { last(); } catch(_) {} }
                else if (last && typeof last.hitCallback === 'function') { try { last.hitCallback(); } catch(_) {} }
              };
              gaFn.l = Date.now();
              gaFn.q = [];
              gaFn.create = function() {};
              gaFn.getAll = function() { return []; };
              window.ga = gaFn;
            }
            window._hmt = window._hmt || [];
          } catch(_) {}
        })();
    """.trimIndent().toByteArray(StandardCharsets.UTF_8)

    private val SURROGATE_ADBLOCK_BAIT_JS: ByteArray = """
        (function(){
          try {
            window.canRunAds = true;
            window.isAdBlockActive = false;
            window.adblock = false;
            window.adBlockDetected = false;
            window.noBlocker = true;
            window.adsLoaded = true;
            var Detector = function() {};
            Detector.prototype.setOption = function() { return this; };
            Detector.prototype.check = function() { return false; };
            Detector.prototype.emitEvent = function() { return this; };
            Detector.prototype.clearEvent = function() { return this; };
            Detector.prototype.on = function(detected, fn) {
              if (!detected && typeof fn === 'function') { setTimeout(fn, 0); }
              return this;
            };
            Detector.prototype.onDetected = function() { return this; };
            Detector.prototype.onNotDetected = function(fn) {
              if (typeof fn === 'function') { setTimeout(fn, 0); }
              return this;
            };
            window.FuckAdBlock = window.FuckAdBlock || Detector;
            window.BlockAdBlock = window.BlockAdBlock || Detector;
            window.fuckAdBlock = window.fuckAdBlock || new Detector();
            window.blockAdBlock = window.blockAdBlock || new Detector();
            window.sniffAdBlock = window.sniffAdBlock || new Detector();
          } catch(_) {}
        })();
    """.trimIndent().toByteArray(StandardCharsets.UTF_8)

    private val SURROGATE_GENERIC_JS: ByteArray =
        "window.canRunAds=true;window.isAdBlockActive=false;".toByteArray(StandardCharsets.UTF_8)

    private val EMPTY_CSS_BYTES: ByteArray = "/* */\n".toByteArray(StandardCharsets.UTF_8)
    private val EMPTY_JSON_BYTES: ByteArray = "{}".toByteArray(StandardCharsets.UTF_8)
    private val EMPTY_TEXT_BYTES: ByteArray = ByteArray(0)

    fun selectSurrogate(url: String, fetchDest: String, accept: String): SurrogatePayload {
        val dest = fetchDest.trim().lowercase()
        val acc = accept.trim().lowercase()
        val lowerUrl = url.trim().lowercase()
        val path = lowerUrl.substringBefore('?').substringBefore('#')

        if (dest == "iframe" || dest == "frame") {
            return SurrogatePayload(
                mimeType = "text/html",
                encoding = "utf-8",
                bytes = TRANSPARENT_COLLAPSED_HTML_BYTES,
            )
        }

        if (dest == "script" || path.endsWith(".js") || path.endsWith(".mjs") || acc.contains("javascript")) {
            val jsBytes = when {
                lowerUrl.contains("adsbygoogle") ||
                    (lowerUrl.contains("googlesyndication") && lowerUrl.contains("show_ads")) -> SURROGATE_ADSBYGOOGLE_JS
                lowerUrl.contains("gpt.js") ||
                    lowerUrl.contains("securepubads") ||
                    lowerUrl.contains("pubads_impl") -> SURROGATE_GPT_JS
                lowerUrl.contains("gtag/js") ||
                    lowerUrl.contains("googletagmanager") ||
                    lowerUrl.contains("google-analytics") ||
                    lowerUrl.contains("analytics.js") ||
                    lowerUrl.contains("hm.baidu.com") -> SURROGATE_ANALYTICS_JS
                lowerUrl.contains("fuckadblock") ||
                    lowerUrl.contains("blockadblock") ||
                    lowerUrl.contains("adblock") ||
                    path.endsWith("/ads.js") ||
                    path.endsWith("/ad.js") ||
                    path.endsWith("/advert.js") ||
                    lowerUrl.contains("prebid") -> SURROGATE_ADBLOCK_BAIT_JS
                else -> SURROGATE_GENERIC_JS
            }
            return SurrogatePayload(
                mimeType = "application/javascript",
                encoding = "utf-8",
                bytes = jsBytes,
            )
        }

        if (dest == "image" ||
            acc.contains("image/") ||
            path.endsWith(".gif") ||
            path.endsWith(".png") ||
            path.endsWith(".jpg") ||
            path.endsWith(".jpeg") ||
            path.endsWith(".webp") ||
            path.endsWith(".svg") ||
            path.endsWith(".ico")
        ) {
            return SurrogatePayload(
                mimeType = "image/gif",
                encoding = "",
                bytes = TRANSPARENT_1X1_GIF_BYTES,
            )
        }

        if (dest == "style" || path.endsWith(".css") || acc.contains("text/css")) {
            return SurrogatePayload(
                mimeType = "text/css",
                encoding = "utf-8",
                bytes = EMPTY_CSS_BYTES,
            )
        }

        if (acc.contains("application/json") || path.endsWith(".json")) {
            return SurrogatePayload(
                mimeType = "application/json",
                encoding = "utf-8",
                bytes = EMPTY_JSON_BYTES,
            )
        }

        return SurrogatePayload(
            mimeType = "text/plain",
            encoding = "utf-8",
            bytes = EMPTY_TEXT_BYTES,
        )
    }
}
