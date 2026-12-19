package com.zweb.browser

import com.zweb.browser.browser.AdBlockFilter
import com.zweb.browser.browser.MediaSniffRules
import com.zweb.browser.browser.ZWebViewController
import com.zweb.browser.data.BrowserRepository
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
import java.io.BufferedInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import org.json.JSONObject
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

    @Test
    fun normalizeRemotePushUrl_encodesUnsafeCharsWithoutDoubleEncoding() {
        assertEquals(
            "https://cdn.example.com/subs/movie%20%5BZH%5D%20it%27s%20(1%29.vtt?a=1%202",
            MediaSniffRules.normalizeRemotePushUrl(
                "https://cdn.example.com/subs/movie [ZH] it's (1).vtt?a=1%202"
            ),
        )
        assertTrue(
            MediaSniffRules.isRemotePushableHttpUrl(
                "https://cdn.example.com/subs/movie [ZH] it's (1).vtt"
            )
        )
        assertNull(MediaSniffRules.normalizeRemotePushUrl("http://127.0.0.1:8080/proxy/a.m3u8"))
        assertNull(MediaSniffRules.normalizeRemotePushUrl("mse-record://live"))
        assertNull(MediaSniffRules.normalizeRemotePushUrl("blob:https://example.com/123"))
        assertNull(MediaSniffRules.normalizeRemotePushUrl("https://user:pass@cdn.example.com/a.mp4"))
    }

    @Test
    fun pushBatchToStreamDock_encodesSubtitleUrlPreservesIframeHeadersAndDeduplicates() {
        val requests = CopyOnWriteArrayList<String>()
        val server = ServerSocket(0, 8, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
        val pool = Executors.newCachedThreadPool()
        pool.submit {
            while (!server.isClosed) {
                val sock = runCatching { server.accept() }.getOrNull() ?: break
                pool.submit {
                    sock.use { s ->
                        val input = BufferedInputStream(s.getInputStream())
                        var contentLen = 0
                        while (true) {
                            val line = readHttpLine(input) ?: break
                            if (line.isEmpty()) break
                            if (line.startsWith("Content-Length:", ignoreCase = true)) {
                                contentLen = line.substringAfter(':').trim().toIntOrNull() ?: 0
                            }
                        }
                        val bodyBytes = ByteArray(contentLen)
                        var off = 0
                        while (off < contentLen) {
                            val n = input.read(bodyBytes, off, contentLen - off)
                            if (n <= 0) break
                            off += n
                        }
                        requests.add(String(bodyBytes, 0, off, StandardCharsets.UTF_8))
                        val respBody = """{"code":0,"data":{"added":2,"skipped":0}}""".toByteArray(StandardCharsets.UTF_8)
                        val resp = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${respBody.size}\r\nConnection: close\r\n\r\n"
                        s.getOutputStream().write(resp.toByteArray(StandardCharsets.US_ASCII))
                        s.getOutputStream().write(respBody)
                        s.getOutputStream().flush()
                    }
                }
            }
        }
        try {
            val videoUrl = "https://cdn.example.net/master.m3u8?token=abc&expires=9999999999"
            val dupMedia = DetectedMedia(
                id = "v1",
                url = videoUrl,
                kind = MediaKind.HLS,
                pageUrl = "https://site.example/watch/1",
                title = "Sample",
                referer = "",
            )
            val dupMedia2 = dupMedia.copy(id = "v2")
            val subWithUnsafe = SubtitleOption(
                url = "https://subs.example.net/it's [ZH] (full).vtt",
                label = "中文",
                lang = "zh",
            )
            val tokenSession = """
                {"origin":"https://player.embed.example","playerUrl":"https://player.embed.example/embed/42","sessionId":"s1","movieId":"m1","apiSecret":"k1"}
            """.trimIndent()
            val result = runBlocking {
                RemoteDownloaderClient.pushBatch(
                    config = RemoteDownloaderConfig(
                        type = RemoteDownloaderType.STREAMDOCK,
                        serverUrl = "http://127.0.0.1:${server.localPort}",
                        secret = "",
                    ),
                    videos = listOf(
                        SelectedVideoDownload(dupMedia, QualityOption("1080p", "1080p", videoUrl)),
                        SelectedVideoDownload(dupMedia2, QualityOption("1080p", "1080p", videoUrl)),
                    ),
                    subtitles = listOf(subWithUnsafe),
                    editedTitle = "Sample",
                    pageUrl = "https://site.example/watch/1",
                    defaultReferer = "https://site.example/watch/1",
                    defaultUserAgent = "KinoTest",
                    defaultCookie = "",
                    tokenSessionJson = tokenSession,
                )
            }
            assertTrue(result.ok)
            assertEquals(1, requests.size)
            val data = JSONObject(requests[0]).getJSONArray("data")
            assertEquals(2, data.length())
            val videoObj = data.getJSONObject(0)
            val subObj = data.getJSONObject(1)
            assertEquals(
                "https://subs.example.net/it%27s%20%5BZH%5D%20(full%29.vtt",
                subObj.getString("url"),
            )
            assertEquals(
                "https://player.embed.example/embed/42",
                videoObj.getJSONObject("requestHeaders").getString("referer"),
            )
            assertEquals(
                "https://player.embed.example",
                videoObj.getJSONObject("requestHeaders").getString("origin"),
            )
            assertEquals(
                "https://player.embed.example/embed/42",
                subObj.getJSONObject("requestHeaders").getString("referer"),
            )
            assertEquals(
                "https://player.embed.example",
                subObj.getJSONObject("requestHeaders").getString("origin"),
            )
        } finally {
            runCatching { server.close() }
            pool.shutdownNow()
        }
    }

    @Test
    fun pushBatchToStreamDock_retriesPerItemOnBatch400() {
        val requests = CopyOnWriteArrayList<String>()
        val server = ServerSocket(0, 8, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
        val pool = Executors.newCachedThreadPool()
        pool.submit {
            while (!server.isClosed) {
                val sock = runCatching { server.accept() }.getOrNull() ?: break
                pool.submit {
                    sock.use { s ->
                        val input = BufferedInputStream(s.getInputStream())
                        var contentLen = 0
                        while (true) {
                            val line = readHttpLine(input) ?: break
                            if (line.isEmpty()) break
                            if (line.startsWith("Content-Length:", ignoreCase = true)) {
                                contentLen = line.substringAfter(':').trim().toIntOrNull() ?: 0
                            }
                        }
                        val bodyBytes = ByteArray(contentLen)
                        var off = 0
                        while (off < contentLen) {
                            val n = input.read(bodyBytes, off, contentLen - off)
                            if (n <= 0) break
                            off += n
                        }
                        val bodyStr = String(bodyBytes, 0, off, StandardCharsets.UTF_8)
                        requests.add(bodyStr)
                        val arr = JSONObject(bodyStr).getJSONArray("data")
                        val (status, respJson) = if (arr.length() > 1) {
                            400 to """{"code":400,"message":"second item rejected"}"""
                        } else {
                            val u = arr.getJSONObject(0).getString("url")
                            if (u.contains("bad")) {
                                400 to """{"code":400,"message":"invalid subtitle"}"""
                            } else {
                                200 to """{"code":0,"data":{"added":1,"skipped":0}}"""
                            }
                        }
                        val respBytes = respJson.toByteArray(StandardCharsets.UTF_8)
                        val resp = "HTTP/1.1 $status Test\r\nContent-Type: application/json\r\nContent-Length: ${respBytes.size}\r\nConnection: close\r\n\r\n"
                        s.getOutputStream().write(resp.toByteArray(StandardCharsets.US_ASCII))
                        s.getOutputStream().write(respBytes)
                        s.getOutputStream().flush()
                    }
                }
            }
        }
        try {
            val result = runBlocking {
                RemoteDownloaderClient.pushBatch(
                    config = RemoteDownloaderConfig(
                        type = RemoteDownloaderType.STREAMDOCK,
                        serverUrl = "http://127.0.0.1:${server.localPort}",
                        secret = "",
                    ),
                    videos = listOf(
                        SelectedVideoDownload(
                            DetectedMedia(
                                id = "v1",
                                url = "https://cdn.example.net/good.mp4",
                                kind = MediaKind.MP4,
                                pageUrl = "https://site.example/watch",
                                title = "Movie",
                            ),
                            QualityOption("orig", "orig", "https://cdn.example.net/good.mp4"),
                        ),
                    ),
                    subtitles = listOf(
                        SubtitleOption(
                            url = "https://subs.example.net/bad.vtt",
                            label = "Bad",
                            lang = "en",
                        ),
                    ),
                    editedTitle = "Movie",
                    pageUrl = "https://site.example/watch",
                    defaultReferer = "https://site.example/watch",
                    defaultUserAgent = "KinoTest",
                    defaultCookie = "",
                    tokenSessionJson = "",
                )
            }
            assertTrue(result.ok)
            assertEquals(3, requests.size)
            assertTrue(result.message.contains("新增 1"))
            assertTrue(result.message.contains("失败 1 项"))
            assertTrue(result.message.contains("invalid subtitle"))
        } finally {
            runCatching { server.close() }
            pool.shutdownNow()
        }
    }

    private fun readHttpLine(input: BufferedInputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b == -1) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
        }
        return sb.toString()
    }

    @Test
    fun pageAndHistoryTitles_rejectAboutBlankAndFallbackToUrl() {
        assertTrue(BrowserRepository.isPlaceholderTitle(""))
        assertTrue(BrowserRepository.isPlaceholderTitle("about:blank"))
        assertTrue(BrowserRepository.isPlaceholderTitle("ABOUT:BLANK"))
        assertTrue(BrowserRepository.isPlaceholderTitle("chrome-error://chromewebdata/"))
        assertTrue(BrowserRepository.isPlaceholderTitle("新标签页"))
        assertFalse(BrowserRepository.isPlaceholderTitle("GitHub - zdabing/KinoBrowser"))

        assertEquals(
            "github.com/BroWo1/Dropdeck",
            BrowserRepository.sanitizeDisplayTitle("about:blank", "https://github.com/BroWo1/Dropdeck"),
        )
        assertEquals(
            "GitHub - BroWo1/Dropdeck",
            BrowserRepository.sanitizeDisplayTitle("GitHub - BroWo1/Dropdeck", "https://github.com/BroWo1/Dropdeck"),
        )

        assertEquals("", ZWebViewController.sanitizeWebViewTitle("about:blank", "https://github.com/BroWo1/Dropdeck"))
        assertEquals("", ZWebViewController.sanitizeWebViewTitle("chrome-error://chromewebdata/", "https://github.com/BroWo1/Dropdeck"))
        assertEquals("Dropdeck", ZWebViewController.sanitizeWebViewTitle("Dropdeck", "https://github.com/BroWo1/Dropdeck"))
    }
}
