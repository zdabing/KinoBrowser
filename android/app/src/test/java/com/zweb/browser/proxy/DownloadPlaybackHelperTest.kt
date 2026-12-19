package com.zweb.browser.proxy

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.io.path.createTempDirectory
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadPlaybackHelperTest {

    @Test
    fun parseAndBuildLocalHlsPlaylist_emitsVodMapWithoutKey() {
        val dir = createTempDirectory("kino_hls_manifest").toFile()
        try {
            val file = File(dir, "playback.json")
            file.writeText(
                """
                {
                  "version": 1,
                  "mediaSequence": 10,
                  "targetDurationSecs": 4.2,
                  "isLive": false,
                  "segExt": "m4s",
                  "initSegmentFile": "init.mp4",
                  "initSegmentUrl": "https://cdn.example.com/init.mp4",
                  "keysHex": {"https://cdn.example.com/k": "000102030405060708090a0b0c0d0e0f"},
                  "segments": [
                    {"index": 0, "file": "seg_000000.m4s", "url": "https://cdn.example.com/0.m4s", "durationSecs": 3.5},
                    {"index": 1, "file": "seg_000001.m4s", "url": "https://cdn.example.com/1.m4s", "durationSecs": 5.1}
                  ]
                }
                """.trimIndent(),
                Charsets.UTF_8,
            )

            val manifest = DownloadPlaybackHelper.parseHlsPlaybackManifest(file)
            assertNotNull(manifest)
            val m3u8 = DownloadPlaybackHelper.buildLocalHlsPlaylist(
                manifest = manifest!!,
                baseUrlPrefix = "http://127.0.0.1:9999/dl/sid1",
                authToken = "tok123",
            )
            assertTrue(m3u8.contains("#EXTM3U"))
            assertTrue(m3u8.contains("#EXT-X-VERSION:6"))
            assertTrue(m3u8.contains("#EXT-X-TARGETDURATION:6"))
            assertTrue(m3u8.contains("#EXT-X-MEDIA-SEQUENCE:10"))
            assertTrue(m3u8.contains("#EXT-X-PLAYLIST-TYPE:VOD"))
            assertTrue(m3u8.contains("#EXT-X-MAP:URI=\"http://127.0.0.1:9999/dl/sid1/init.mp4?tok=tok123\""))
            assertTrue(m3u8.contains("http://127.0.0.1:9999/dl/sid1/seg/0.m4s?tok=tok123"))
            assertTrue(m3u8.contains("http://127.0.0.1:9999/dl/sid1/seg/1.m4s?tok=tok123"))
            assertTrue(m3u8.contains("#EXT-X-ENDLIST"))
            assertFalse(m3u8.contains("#EXT-X-KEY"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun parseHttpRangeHeader_handlesAllFormsAndRejectsInvalid() {
        assertEquals(HttpByteRange(0L, 99L, false), DownloadPlaybackHelper.parseHttpRangeHeader(null, 100L))
        assertEquals(HttpByteRange(0L, 99L, false), DownloadPlaybackHelper.parseHttpRangeHeader("", 100L))
        assertEquals(HttpByteRange(10L, 99L, true), DownloadPlaybackHelper.parseHttpRangeHeader("bytes=10-", 100L))
        assertEquals(HttpByteRange(5L, 19L, true), DownloadPlaybackHelper.parseHttpRangeHeader("bytes=5-19", 100L))
        assertEquals(HttpByteRange(50L, 99L, true), DownloadPlaybackHelper.parseHttpRangeHeader("bytes=50-500", 100L))
        assertEquals(HttpByteRange(90L, 99L, true), DownloadPlaybackHelper.parseHttpRangeHeader("bytes=-10", 100L))
        assertEquals(HttpByteRange(0L, 99L, true), DownloadPlaybackHelper.parseHttpRangeHeader("bytes=-500", 100L))

        assertNull(DownloadPlaybackHelper.parseHttpRangeHeader("bytes=100-120", 100L))
        assertNull(DownloadPlaybackHelper.parseHttpRangeHeader("bytes=20-10", 100L))
        assertNull(DownloadPlaybackHelper.parseHttpRangeHeader("bytes=-0", 100L))
        assertNull(DownloadPlaybackHelper.parseHttpRangeHeader("bytes=0-1,2-3", 100L))
        assertNull(DownloadPlaybackHelper.parseHttpRangeHeader("items=0-10", 100L))
        assertNull(DownloadPlaybackHelper.parseHttpRangeHeader(null, 0L))
    }

    @Test
    fun decryptAes128Cbc_supportsExplicitHexIvAndMediaSequence() {
        val key = ByteArray(16) { (it + 1).toByte() }
        val plain = "KinoBrowser progressive playback AES-128 test payload!".toByteArray(Charsets.UTF_8)

        val explicitIvHex = "0x00112233445566778899aabbccddeeff"
        val explicitIv = DownloadPlaybackHelper.decodeHexBytes("00112233445566778899aabbccddeeff")!!
        val cipherExplicit = encryptAes128Cbc(plain, key, explicitIv)
        assertArrayEquals(
            plain,
            DownloadPlaybackHelper.decryptAes128Cbc(cipherExplicit, key, explicitIvHex, 99L),
        )

        val seq = 42L
        val seqIv = ByteArray(16).apply { this[15] = seq.toByte() }
        val cipherSeq = encryptAes128Cbc(plain, key, seqIv)
        assertArrayEquals(
            plain,
            DownloadPlaybackHelper.decryptAes128Cbc(cipherSeq, key, null, seq),
        )
    }

    @Test
    fun stripDisguisedTsPrefix_preservesFmp4StripsPngAndFixesSyncByte() {
        val fmp4 = ByteArray(200).apply {
            this[4] = 'f'.code.toByte()
            this[5] = 't'.code.toByte()
            this[6] = 'y'.code.toByte()
            this[7] = 'p'.code.toByte()
        }
        assertArrayEquals(fmp4, DownloadPlaybackHelper.stripDisguisedTsPrefix(fmp4))

        val cleanTs = makeSyntheticTs(packets = 4)
        val pngPrefixed = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a) + cleanTs
        assertArrayEquals(cleanTs, DownloadPlaybackHelper.stripDisguisedTsPrefix(pngPrefixed))

        val corruptedFirst = cleanTs.copyOf().apply { this[0] = 0x00 }
        assertArrayEquals(cleanTs, DownloadPlaybackHelper.stripDisguisedTsPrefix(corruptedFirst))
    }

    @Test
    fun localMediaProxy_hlsServesCachedFromDiskDecryptsUncachedAndGuardsToken() {
        val tempDir = createTempDirectory("kino_proxy_hls").toFile()
        val key = ByteArray(16) { (it * 3 + 7).toByte() }
        val keyHex = key.joinToString("") { "%02x".format(it) }
        val cachedSeg0 = makeSyntheticTs(packets = 3, fillByte = 0x11)
        val plainSeg1 = makeSyntheticTs(packets = 3, fillByte = 0x22)
        val pngDisguisedSeg1 = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47) + plainSeg1
        val encSeg1 = encryptAes128Cbc(pngDisguisedSeg1, key, ByteArray(16).apply { this[15] = 6 })

        val hitCount = AtomicInteger(0)
        val upstream = startMockServer { path, _ ->
            hitCount.incrementAndGet()
            when (path) {
                "/seg1.ts" -> MockResponse(200, "video/mp2t", encSeg1)
                else -> MockResponse(404, "text/plain", "not found".toByteArray())
            }
        }
        val sessionId = "test-hls-${System.nanoTime()}"
        try {
            File(tempDir, "seg_000000.ts").writeBytes(cachedSeg0)
            File(tempDir, "playback.json").writeText(
                """
                {
                  "version": 1,
                  "mediaSequence": 5,
                  "targetDurationSecs": 4.0,
                  "isLive": false,
                  "segExt": "ts",
                  "keysHex": {"http://127.0.0.1:${upstream.port}/key": "$keyHex"},
                  "segments": [
                    {"index": 0, "file": "seg_000000.ts", "url": "http://127.0.0.1:${upstream.port}/seg0.ts", "durationSecs": 4.0},
                    {"index": 1, "file": "seg_000001.ts", "url": "http://127.0.0.1:${upstream.port}/seg1.ts", "durationSecs": 4.0, "keyUri": "http://127.0.0.1:${upstream.port}/key"}
                  ]
                }
                """.trimIndent(),
                Charsets.UTF_8,
            )

            val tok = LocalMediaProxy.registerDownloadSession(
                sessionId = sessionId,
                taskId = "task-hls",
                cacheDir = tempDir,
                outputPath = File(tempDir, "out.mp4").absolutePath,
                sourceUrl = "http://127.0.0.1:${upstream.port}/master.m3u8",
                containerType = "ts",
            )
            val playlistUrl = LocalMediaProxy.buildDownloadHlsPlaylistUrl(sessionId)
            val basePrefix = playlistUrl.substringBefore("/index.m3u8")

            // Invalid token must return 403
            val forbiddenResp = httpGet("$basePrefix/seg/0.ts?tok=wrong")
            assertEquals(403, forbiddenResp.status)

            // Playlist response
            val m3u8Resp = httpGet(playlistUrl)
            assertEquals(200, m3u8Resp.status)
            assertTrue(String(m3u8Resp.body, Charsets.UTF_8).contains("/seg/0.ts?tok=$tok"))

            // Cached segment served from disk with zero upstream hits
            val seg0Resp = httpGet("$basePrefix/seg/0.ts?tok=$tok")
            assertEquals(200, seg0Resp.status)
            assertArrayEquals(cachedSeg0, seg0Resp.body)
            assertEquals(0, hitCount.get())

            // Uncached encrypted + PNG-prefixed segment fetched, decrypted, and stripped
            val seg1Resp = httpGet("$basePrefix/seg/1.ts?tok=$tok")
            assertEquals(200, seg1Resp.status)
            assertArrayEquals(plainSeg1, seg1Resp.body)
            assertEquals(1, hitCount.get())
        } finally {
            LocalMediaProxy.unregisterDownloadSession(sessionId)
            upstream.close()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun localMediaProxy_directMp4ServesLocalUpstreamAndSplicesRange() {
        val tempDir = createTempDirectory("kino_proxy_mp4").toFile()
        val fullData = ByteArray(100) { it.toByte() }
        val partData = fullData.copyOfRange(0, 20)
        val hitCount = AtomicInteger(0)

        val upstream = startMockServer { path, rangeHeader ->
            hitCount.incrementAndGet()
            if (path != "/video.mp4") {
                return@startMockServer MockResponse(404, "text/plain", ByteArray(0))
            }
            val range = DownloadPlaybackHelper.parseHttpRangeHeader(rangeHeader, fullData.size.toLong())
                ?: return@startMockServer MockResponse(416, "text/plain", ByteArray(0))
            val slice = fullData.copyOfRange(range.start.toInt(), range.end.toInt() + 1)
            val extra = if (range.isRangeRequest) {
                mapOf("Content-Range" to "bytes ${range.start}-${range.end}/${fullData.size}")
            } else emptyMap()
            MockResponse(if (range.isRangeRequest) 206 else 200, "video/mp4", slice, extra)
        }

        val sessionId = "test-mp4-${System.nanoTime()}"
        val outFile = File(tempDir, "final.mp4")
        try {
            File(tempDir, "download.part").writeBytes(partData)
            File(tempDir, "file_state.json").writeText(
                """{"url":"http://127.0.0.1:${upstream.port}/video.mp4","total":100}""",
                Charsets.UTF_8,
            )

            LocalMediaProxy.registerDownloadSession(
                sessionId = sessionId,
                taskId = "task-mp4",
                cacheDir = tempDir,
                outputPath = outFile.absolutePath,
                sourceUrl = "http://127.0.0.1:${upstream.port}/video.mp4",
                containerType = "mp4",
            )
            val url = LocalMediaProxy.buildDownloadDirectMediaUrl(sessionId, isAudio = false, ext = "mp4")

            // 1. Inside download.part -> 0 upstream hits
            val localOnly = httpGet(url, mapOf("Range" to "bytes=0-9"))
            assertEquals(206, localOnly.status)
            assertArrayEquals(fullData.copyOfRange(0, 10), localOnly.body)
            assertEquals(0, hitCount.get())

            // 2. Beyond download.part -> forwarded upstream
            val remoteOnly = httpGet(url, mapOf("Range" to "bytes=80-99"))
            assertEquals(206, remoteOnly.status)
            assertArrayEquals(fullData.copyOfRange(80, 100), remoteOnly.body)
            assertEquals(1, hitCount.get())

            // 3. Spanning download.part (5..19) + upstream (20..24) -> exact 20 bytes spliced
            val spliced = httpGet(url, mapOf("Range" to "bytes=5-24"))
            assertEquals(206, spliced.status)
            assertArrayEquals(fullData.copyOfRange(5, 25), spliced.body)
            assertEquals(2, hitCount.get())

            // 4. After completion outputPath exists -> served 100% locally
            outFile.writeBytes(fullData)
            val completed = httpGet(url, mapOf("Range" to "bytes=70-89"))
            assertEquals(206, completed.status)
            assertArrayEquals(fullData.copyOfRange(70, 90), completed.body)
            assertEquals(2, hitCount.get())
        } finally {
            LocalMediaProxy.unregisterDownloadSession(sessionId)
            upstream.close()
            tempDir.deleteRecursively()
        }
    }

    private fun makeSyntheticTs(packets: Int, fillByte: Byte = 0x55): ByteArray {
        val out = ByteArray(packets * 188) { fillByte }
        for (i in 0 until packets) {
            out[i * 188] = 0x47
        }
        return out
    }

    private fun encryptAes128Cbc(plain: ByteArray, key: ByteArray, iv: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        return cipher.doFinal(plain)
    }

    private data class MockResponse(
        val status: Int,
        val contentType: String,
        val body: ByteArray,
        val headers: Map<String, String> = emptyMap(),
    )

    private class MockServer(
        private val socket: ServerSocket,
        private val pool: java.util.concurrent.ExecutorService,
    ) : AutoCloseable {
        val port: Int get() = socket.localPort
        override fun close() {
            runCatching { socket.close() }
            pool.shutdownNow()
        }
    }

    private fun startMockServer(handler: (path: String, rangeHeader: String?) -> MockResponse): MockServer {
        val serverSocket = ServerSocket(0, 16, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
        val pool = Executors.newCachedThreadPool()
        pool.submit {
            while (!serverSocket.isClosed) {
                val client = runCatching { serverSocket.accept() }.getOrNull() ?: break
                pool.submit {
                    client.use { sock ->
                        val input = BufferedInputStream(sock.getInputStream())
                        val reqLine = readLine(input) ?: return@use
                        val path = reqLine.split(' ').getOrNull(1)?.substringBefore('?').orEmpty()
                        var rangeHeader: String? = null
                        while (true) {
                            val line = readLine(input) ?: break
                            if (line.isEmpty()) break
                            if (line.startsWith("Range:", ignoreCase = true)) {
                                rangeHeader = line.substringAfter(':').trim()
                            }
                        }
                        val resp = handler(path, rangeHeader)
                        val sb = StringBuilder("HTTP/1.1 ${resp.status} OK\r\n")
                        sb.append("Content-Type: ${resp.contentType}\r\n")
                        sb.append("Content-Length: ${resp.body.size}\r\n")
                        resp.headers.forEach { (k, v) -> sb.append("$k: $v\r\n") }
                        sb.append("Connection: close\r\n\r\n")
                        val out = sock.getOutputStream()
                        out.write(sb.toString().toByteArray(StandardCharsets.US_ASCII))
                        out.write(resp.body)
                        out.flush()
                    }
                }
            }
        }
        return MockServer(serverSocket, pool)
    }

    private fun readLine(input: BufferedInputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b == -1) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
        }
        return sb.toString()
    }

    private data class HttpResult(val status: Int, val body: ByteArray)

    private fun httpGet(url: String, headers: Map<String, String> = emptyMap()): HttpResult {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 5000
            readTimeout = 5000
            requestMethod = "GET"
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val baos = ByteArrayOutputStream()
            stream?.use { it.copyTo(baos) }
            HttpResult(code, baos.toByteArray())
        } finally {
            conn.disconnect()
        }
    }
}
