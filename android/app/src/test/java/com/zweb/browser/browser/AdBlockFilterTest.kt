package com.zweb.browser.browser

import com.zweb.browser.model.PrivacyShieldConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AdBlockFilterTest {

    @Before
    fun resetCache() {
        AdBlockFilter.clearDecisionCache()
    }

    @Test
    fun extractHost_and_registrableDomain_respectsMultiLabelPublicSuffixes() {
        assertEquals("cdn.video.co.uk", AdBlockFilter.extractHost("https://user@cdn.video.co.uk:8443/path?a=1"))
        assertEquals("video.co.uk", AdBlockFilter.extractRegistrableDomain("cdn.video.co.uk"))
        assertEquals("a.github.io", AdBlockFilter.extractRegistrableDomain("sub.a.github.io"))
        assertEquals("example.com.cn", AdBlockFilter.extractRegistrableDomain("static.example.com.cn"))

        assertFalse(AdBlockFilter.isSameRegistrableSite("a.co.uk", "b.co.uk"))
        assertFalse(AdBlockFilter.isSameRegistrableSite("user1.github.io", "user2.github.io"))
        assertTrue(AdBlockFilter.isSameRegistrableSite("cdn.video.co.uk", "www.video.co.uk"))
    }

    @Test
    fun isBlockedAppScheme_blocksDeepLinksAndAllowsWebSchemes() {
        assertTrue(AdBlockFilter.isBlockedAppScheme("intent://scan/#Intent;scheme=zxing;end"))
        assertTrue(AdBlockFilter.isBlockedAppScheme("weixin://dl/business/?t=123"))
        assertFalse(AdBlockFilter.isBlockedAppScheme("https://example.com/watch"))
        assertFalse(AdBlockFilter.isBlockedAppScheme("http://192.168.1.10:8080/live.m3u8"))
        assertFalse(AdBlockFilter.isBlockedAppScheme("about:blank"))
    }

    @Test
    fun shouldPromptExternalRedirect_checksSameSitePortalExemptAndToggle() {
        val cfg = PrivacyShieldConfig(popupBlockerEnabled = true, popupExemptHosts = listOf("trusted.example.com"))

        assertFalse(
            AdBlockFilter.shouldPromptExternalRedirect(
                targetUrl = "https://cdn.site.co.uk/video",
                currentPageUrl = "https://www.site.co.uk/watch",
                cfg = cfg,
            )
        )
        assertFalse(
            AdBlockFilter.shouldPromptExternalRedirect(
                targetUrl = "https://external.org/article",
                currentPageUrl = "https://www.google.com/search?q=kino",
                cfg = cfg,
            )
        )
        assertFalse(
            AdBlockFilter.shouldPromptExternalRedirect(
                targetUrl = "https://partner.org/out",
                currentPageUrl = "https://sub.trusted.example.com/page",
                cfg = cfg,
            )
        )
        assertTrue(
            AdBlockFilter.shouldPromptExternalRedirect(
                targetUrl = "https://other-site.org/landing",
                currentPageUrl = "https://player.example.net/v/1",
                cfg = cfg,
            )
        )
        assertFalse(
            AdBlockFilter.shouldPromptExternalRedirect(
                targetUrl = "https://other-site.org/landing",
                currentPageUrl = "https://player.example.net/v/1",
                cfg = cfg.copy(popupBlockerEnabled = false),
            )
        )
    }

    @Test
    fun matchesAdRule_distinguishesSameHostAndDifferentPageUrlsWithoutStaleCacheHit() {
        val cfg = PrivacyShieldConfig(adBlockEnabled = true, customAdRules = listOf("tracker-script.js"))
        val adUrl = "https://cdn.example.org/assets/tracker-script.js"

        assertTrue(
            AdBlockFilter.shouldBlockAd(
                url = adUrl,
                pageHost = "example.org",
                cfg = cfg,
                pageUrl = "https://example.org/watch/1",
                requestType = "script",
            )
        )
        // Custom rules apply consistently across URLs; changing customRules invalidates decision cache.
        val updatedCfg = cfg.copy(customAdRules = emptyList())
        assertFalse(
            AdBlockFilter.shouldBlockAd(
                url = adUrl,
                pageHost = "example.org",
                cfg = updatedCfg,
                pageUrl = "https://example.org/watch/2",
                requestType = "script",
            )
        )
    }
}
