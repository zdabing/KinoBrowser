package com.zweb.browser

import com.zweb.browser.browser.AdBlockFilter
import com.zweb.browser.browser.ZWebViewController
import com.zweb.browser.data.PersistedTab
import com.zweb.browser.data.PersistedTabSession
import com.zweb.browser.model.DetectedMedia
import com.zweb.browser.model.MediaKind
import com.zweb.browser.model.QualityOption
import com.zweb.browser.model.RemoteDownloaderConfig
import com.zweb.browser.model.RemoteDownloaderType
import com.zweb.browser.model.SubtitleOption
import com.zweb.browser.player.CinemaPlayerController
import com.zweb.browser.player.ExternalSubtitleLoader
import com.zweb.browser.service.RemoteDownloaderClient
import com.zweb.browser.service.SelectedVideoDownload
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityGuardsTest {

    @Test
    fun webSubtitleUrl_allowsOnlyHttpAndHttps() {
        assertTrue(ExternalSubtitleLoader.isAllowedWebSubtitleUrl("https://cdn.example.com/subs/zh.vtt"))
        assertTrue(ExternalSubtitleLoader.isAllowedWebSubtitleUrl("http://192.168.1.2:8080/sub.srt"))
        assertFalse(ExternalSubtitleLoader.isAllowedWebSubtitleUrl("file:///data/data/com.zweb.browser/files/secret.json"))
        assertFalse(ExternalSubtitleLoader.isAllowedWebSubtitleUrl("content://com.android.providers.downloads/1"))
        assertFalse(ExternalSubtitleLoader.isAllowedWebSubtitleUrl("javascript:alert(1)"))
        assertFalse(ExternalSubtitleLoader.isAllowedWebSubtitleUrl("data:text/vtt,WEBVTT"))
        assertFalse(ExternalSubtitleLoader.isAllowedWebSubtitleUrl("   "))
    }

    @Test
    fun remoteDownloader_allowsLanHttpAndRejectsPublicCleartext() {
        assertTrue(RemoteDownloaderClient.isPrivateOrLanHost("localhost"))
        assertTrue(RemoteDownloaderClient.isPrivateOrLanHost("127.0.0.1"))
        assertTrue(RemoteDownloaderClient.isPrivateOrLanHost("192.168.1.50"))
        assertTrue(RemoteDownloaderClient.isPrivateOrLanHost("10.0.0.12"))
        assertTrue(RemoteDownloaderClient.isPrivateOrLanHost("streamdock.local"))

        // Numeric public IPs stay hermetic (no live DNS lookup during unit tests).
        assertFalse(RemoteDownloaderClient.isPrivateOrLanHost("8.8.8.8"))
        assertFalse(RemoteDownloaderClient.isPrivateOrLanHost("1.1.1.1"))
        assertFalse(RemoteDownloaderClient.isPrivateOrLanHost(""))

        val rejected = runBlocking {
            RemoteDownloaderClient.pushBatch(
                config = RemoteDownloaderConfig(
                    type = RemoteDownloaderType.STREAMDOCK,
                    serverUrl = "http://8.8.8.8:8080",
                    secret = "super-secret",
                ),
                videos = listOf(
                    SelectedVideoDownload(
                        media = DetectedMedia(
                            id = "1",
                            url = "https://cdn.example.com/v.mp4",
                            kind = MediaKind.MP4,
                            pageUrl = "https://example.com/watch",
                            title = "Test",
                        ),
                        quality = QualityOption(
                            id = "1080p",
                            label = "1080p",
                            url = "https://cdn.example.com/v.mp4",
                        ),
                    )
                ),
                subtitles = emptyList(),
                editedTitle = "Test",
                pageUrl = "https://example.com/watch",
                defaultReferer = "https://example.com/",
                defaultUserAgent = "KinoTest",
                defaultCookie = "sid=secret",
                tokenSessionJson = "",
            )
        }
        assertFalse(rejected.ok)
        assertTrue(rejected.message.contains("https://"))
    }

    @Test
    fun preferredSubtitle_prioritizesChineseThenDefaultThenFirst() {
        assertNull(CinemaPlayerController.pickPreferredSubtitle(emptyList()))

        val enDefault = SubtitleOption(
            url = "https://cdn.example.com/en.vtt",
            label = "English",
            lang = "en",
            isDefault = true,
        )
        val zhCn = SubtitleOption(
            url = "https://cdn.example.com/zh-cn.vtt",
            label = "简体中文",
            lang = "zh-CN",
            isDefault = false,
        )
        val zhTwDefault = SubtitleOption(
            url = "https://cdn.example.com/zh-tw.vtt",
            label = "繁體中文",
            lang = "zh-TW",
            isDefault = true,
        )
        val jp = SubtitleOption(
            url = "https://cdn.example.com/ja.vtt",
            label = "Japanese",
            lang = "ja",
            isDefault = false,
        )

        assertEquals(zhCn, CinemaPlayerController.pickPreferredSubtitle(listOf(enDefault, zhCn)))
        assertEquals(zhTwDefault, CinemaPlayerController.pickPreferredSubtitle(listOf(enDefault, zhCn, zhTwDefault)))
        assertEquals(enDefault, CinemaPlayerController.pickPreferredSubtitle(listOf(jp, enDefault)))
        assertEquals(jp, CinemaPlayerController.pickPreferredSubtitle(listOf(jp, enDefault.copy(isDefault = false))))
    }

    @Test
    fun persistedTabSession_roundTripsThroughJson() {
        val original = PersistedTabSession(
            tabs = listOf(
                PersistedTab(id = "t1", url = "https://example.com", title = "Example"),
                PersistedTab(id = "t2", url = "about:blank", title = "新标签页"),
            ),
            activeIndex = 1,
        )
        val encoded = Json.encodeToString(original)
        val decoded = Json.decodeFromString<PersistedTabSession>(encoded)
        assertEquals(original, decoded)
    }

    @Test
    fun externalAppSchemes_notBlockedAsAdSchemes() {
        assertFalse(AdBlockFilter.isBlockedAppScheme("tel:10086"))
        assertFalse(AdBlockFilter.isBlockedAppScheme("mailto:test@example.com"))
        assertFalse(AdBlockFilter.isBlockedAppScheme("sms:10086"))
        assertFalse(AdBlockFilter.isBlockedAppScheme("geo:39.9,116.4"))
        assertTrue(AdBlockFilter.isBlockedAppScheme("tbopen://item"))
        assertTrue(AdBlockFilter.isBlockedAppScheme("intent://foo#Intent;end"))
    }

    @Test
    fun mainFrameSslAndErrorGuards_ignoreSubresourcesAndAborts() {
        assertTrue(ZWebViewController.isMainFrameSslError("https://example.com/watch?a=1", "https://example.com/watch"))
        assertFalse(ZWebViewController.isMainFrameSslError("https://cdn-ads.other.com/pixel.js", "https://example.com/watch"))
        assertFalse(ZWebViewController.isMainFrameSslError("", "https://example.com/watch"))

        assertTrue(ZWebViewController.shouldIgnoreMainFrameError("about:blank", "net::ERR_FAILED", "https://example.com"))
        assertTrue(ZWebViewController.shouldIgnoreMainFrameError("chrome-error://chromewebdata/", "net::ERR_FAILED", "https://example.com"))
        assertTrue(ZWebViewController.shouldIgnoreMainFrameError("bilibili://video/123", "net::ERR_UNKNOWN_URL_SCHEME", "https://m.bilibili.com"))
        assertTrue(ZWebViewController.shouldIgnoreMainFrameError("https://example.com", "net::ERR_ABORTED", "https://example.com"))
        assertTrue(ZWebViewController.shouldIgnoreMainFrameError("https://old.example.com", "net::ERR_TIMED_OUT", "https://new.example.org"))
        assertFalse(ZWebViewController.shouldIgnoreMainFrameError("https://www.google.com/search?q=test", "net::ERR_TIMED_OUT", "https://www.google.com/search?q=test"))
    }

    @Test
    fun iframeTokenSessionAndRemotePushHeaders_preservePlayerOrigin() {
        assertTrue(
            ZWebViewController.isAllowedTokenSessionForOrigin(
                sourceOrigin = "https://player.embed.example",
                playerUrl = "https://player.embed.example/embed/42",
                claimedOrigin = "https://player.embed.example",
            )
        )
        assertFalse(
            ZWebViewController.isAllowedTokenSessionForOrigin(
                sourceOrigin = "https://player.embed.example",
                playerUrl = "https://evil.example/steal",
                claimedOrigin = "https://player.embed.example",
            )
        )
        assertFalse(
            ZWebViewController.isAllowedTokenSessionForOrigin(
                sourceOrigin = "null",
                playerUrl = "https://player.embed.example/embed/42",
                claimedOrigin = "",
            )
        )

        val effRef = RemoteDownloaderClient.resolveEffectiveVideoReferer(
            explicitReferer = "",
            sessionPlayerUrl = "https://player.embed.example/embed/42",
            defaultReferer = "https://site.example/watch/1",
            pageUrl = "https://site.example/watch/1",
        )
        assertEquals("https://player.embed.example/embed/42", effRef)
        assertEquals(
            "https://player.embed.example",
            RemoteDownloaderClient.resolveEffectiveOrigin(
                explicitOrigin = "",
                sourcePageUrl = effRef,
                targetUrl = "https://cdn.example.net/stream.m3u8",
            ),
        )
    }

    @Test
    fun documentStartOrigin_normalizesHttpOriginsAndRejectsNonHttpSchemes() {
        assertEquals(
            "https://example.com",
            ZWebViewController.extractDocumentStartOrigin("https://Example.COM/article?id=1#top"),
        )
        assertEquals(
            "https://example.com",
            ZWebViewController.extractDocumentStartOrigin("https://example.com:443/path"),
        )
        assertEquals(
            "http://example.com:8080",
            ZWebViewController.extractDocumentStartOrigin("http://Example.com:8080/test"),
        )
        assertEquals("", ZWebViewController.extractDocumentStartOrigin("about:blank"))
        assertEquals("", ZWebViewController.extractDocumentStartOrigin("javascript:alert(1)"))
        assertEquals("", ZWebViewController.extractDocumentStartOrigin("file:///sdcard/test.html"))
    }
}
