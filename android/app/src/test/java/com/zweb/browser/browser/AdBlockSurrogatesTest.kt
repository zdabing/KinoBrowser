package com.zweb.browser.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AdBlockSurrogatesTest {

    @Test
    fun iframeRequestsReturnCollapsedHtml() {
        val payload = AdBlockSurrogates.selectSurrogate(
            url = "https://doubleclick.net/frame",
            fetchDest = "iframe",
            accept = "text/html",
        )
        assertEquals("text/html", payload.mimeType)
        assertEquals("utf-8", payload.encoding)
        assertTrue(payload.bodyText().contains("display:none!important"))
    }

    @Test
    fun adScriptRequestsReturnSpecificSurrogates() {
        val adsbygoogle = AdBlockSurrogates.selectSurrogate(
            url = "https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js",
            fetchDest = "script",
            accept = "*/*",
        )
        assertEquals("application/javascript", adsbygoogle.mimeType)
        assertTrue(adsbygoogle.bodyText().contains("window.adsbygoogle"))

        val gpt = AdBlockSurrogates.selectSurrogate(
            url = "https://securepubads.g.doubleclick.net/tag/js/gpt.js",
            fetchDest = "script",
            accept = "*/*",
        )
        assertEquals("application/javascript", gpt.mimeType)
        assertTrue(gpt.bodyText().contains("window.googletag"))

        val analytics = AdBlockSurrogates.selectSurrogate(
            url = "https://www.googletagmanager.com/gtag/js?id=G-123",
            fetchDest = "script",
            accept = "*/*",
        )
        assertEquals("application/javascript", analytics.mimeType)
        assertTrue(analytics.bodyText().contains("window.gtag"))

        val bait = AdBlockSurrogates.selectSurrogate(
            url = "https://cdn.example.com/js/fuckadblock.min.js",
            fetchDest = "script",
            accept = "*/*",
        )
        assertEquals("application/javascript", bait.mimeType)
        assertTrue(bait.bodyText().contains("onNotDetected"))

        val generic = AdBlockSurrogates.selectSurrogate(
            url = "https://ads.example.com/tracker.js?v=2",
            fetchDest = "",
            accept = "*/*",
        )
        assertEquals("application/javascript", generic.mimeType)
        assertTrue(generic.bodyText().contains("window.canRunAds=true"))
    }

    @Test
    fun imageRequestsReturnValid1x1TransparentGif() {
        val payload = AdBlockSurrogates.selectSurrogate(
            url = "https://pixel.example.com/track?a=1",
            fetchDest = "image",
            accept = "image/webp,*/*",
        )
        assertEquals("image/gif", payload.mimeType)
        assertEquals("", payload.encoding)
        assertEquals(43, payload.bytes.size)
        val header = String(payload.bytes.copyOfRange(0, 6))
        assertEquals("GIF89a", header)
    }

    @Test
    fun cssJsonAndFallbackPayloadsMatchMimeTypes() {
        val css = AdBlockSurrogates.selectSurrogate("https://ads.example.com/a.css", "style", "text/css")
        assertEquals("text/css", css.mimeType)

        val json = AdBlockSurrogates.selectSurrogate("https://ads.example.com/config", "empty", "application/json")
        assertEquals("application/json", json.mimeType)
        assertEquals("{}", json.bodyText())

        val fallback = AdBlockSurrogates.selectSurrogate("https://ads.example.com/ping", "empty", "*/*")
        assertEquals("text/plain", fallback.mimeType)
        assertEquals(0, fallback.bytes.size)
    }
}
