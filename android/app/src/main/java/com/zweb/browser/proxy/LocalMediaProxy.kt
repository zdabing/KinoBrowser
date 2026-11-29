package com.zweb.browser.proxy

import com.zweb.browser.bridge.CoreBridge
import com.zweb.browser.model.MediaKind
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

data class ProxySessionConfig(
    val sessionId: String,
    @Volatile var sourceUrl: String,
    val referer: String = "",
    val origin: String = "",
    val userAgent: String = "",
    val cookie: String = "",
    @Volatile var latestTokenUrl: String? = null,
)

/**
 * Localhost loopback HTTP proxy (127.0.0.1) allowing ExoPlayer to stream protected HLS/DASH/MP4
 * with preserved Referer/Origin/Cookie headers, format suffixes, redirects, and live token updates.
 */
object LocalMediaProxy {
    private val sessions = ConcurrentHashMap<String, ProxySessionConfig>()
    private val executor = Executors.newCachedThreadPool()
    private val started = AtomicBoolean(false)

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var port: Int = 0

    @Volatile
    private var lanSocket: ServerSocket? = null

    @Volatile
    private var lanPort: Int = 0

    fun ensureStarted(): Int {
        if (started.compareAndSet(false, true)) {
            val socket = ServerSocket(0, 50, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
            serverSocket = socket
            port = socket.localPort
            executor.submit {
                while (!socket.isClosed) {
                    try {
                        val client = socket.accept()
                        executor.submit { handleClient(client, port, "127.0.0.1") }
                    } catch (_: Throwable) {
                        if (socket.isClosed) break
                    }
                }
            }
        }
        return port
    }

    /**
     * Exposes an already-registered proxy session over the local Wi-Fi IPv4 interface
     * on-demand for LAN DLNA TV casting.
     */
    fun startLanRelayForCast(sessionId: String): String? {
        val session = sessions[sessionId] ?: return null
        val lanIp = findLanIpv4Address() ?: return null
        if (lanSocket == null) {
            val socket = ServerSocket(0, 50, InetAddress.getByName("0.0.0.0"))
            lanSocket = socket
            lanPort = socket.localPort
            executor.submit {
                while (!socket.isClosed) {
                    try {
                        val client = socket.accept()
                        executor.submit { handleClient(client, lanPort, lanIp) }
                    } catch (_: Throwable) {
                        if (socket.isClosed) break
                    }
                }
            }
        }
        val suffix = pathSuffixForUrl(session.sourceUrl, inferKindFromUrl(session.sourceUrl))
        val encodedTarget = URLEncoder.encode(session.sourceUrl, StandardCharsets.UTF_8.name())
        return "http://$lanIp:$lanPort/proxy/$sessionId/$suffix?url=$encodedTarget"
    }

    private fun findLanIpv4Address(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces()?.toList()
            ?.filter { it.isUp && !it.isLoopback }
            ?.flatMap { it.inetAddresses.toList() }
            ?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress && it.isSiteLocalAddress }
            ?.hostAddress
    }.getOrNull()

    fun registerSessionConfig(
        sessionId: String,
        sourceUrl: String,
        referer: String,
        userAgent: String,
        cookie: String,
    ) {
        ensureStarted()
        sessions[sessionId] = ProxySessionConfig(
            sessionId = sessionId,
            sourceUrl = sourceUrl,
            referer = referer,
            origin = extractOrigin(referer),
            userAgent = userAgent,
            cookie = cookie,
            latestTokenUrl = null,
        )
    }

    fun buildProxiedUrl(sessionId: String, targetUrl: String, kind: MediaKind): String {
        val localPort = ensureStarted()
        val suffix = pathSuffixForUrl(targetUrl, kind)
        val encodedTarget = URLEncoder.encode(targetUrl, StandardCharsets.UTF_8.name())
        return "http://127.0.0.1:$localPort/proxy/$sessionId/$suffix?url=$encodedTarget"
    }

    fun registerSession(
        sessionId: String,
        sourceUrl: String,
        referer: String,
        userAgent: String,
        cookie: String,
    ): String {
        registerSessionConfig(sessionId, sourceUrl, referer, userAgent, cookie)
        return buildProxiedUrl(sessionId, sourceUrl, inferKindFromUrl(sourceUrl))
    }

    fun updateSessionToken(sessionId: String, freshUrl: String) {
        sessions[sessionId]?.let { session ->
            session.latestTokenUrl = freshUrl
            session.sourceUrl = CoreBridge.patchToken(freshUrl, session.sourceUrl)
        }
    }

    private fun handleClient(client: Socket, activePort: Int, activeHost: String) {
        client.use { socket ->
            runCatching { socket.soTimeout = 30_000 }
            val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
            val requestLine = reader.readLine() ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val pathWithQuery = parts[1]
            var rangeHeader: String? = null
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                if (line.startsWith("Range:", ignoreCase = true)) {
                    rangeHeader = line.substringAfter(":").trim()
                }
            }

            val qIdx = pathWithQuery.indexOf('?')
            val path = if (qIdx >= 0) pathWithQuery.substring(0, qIdx) else pathWithQuery
            val query = if (qIdx >= 0) pathWithQuery.substring(qIdx + 1) else ""
            val sessionId = path.removePrefix("/proxy/").substringBefore("/")
            val session = sessions[sessionId] ?: run {
                writeError(socket.getOutputStream(), 404, "Session not found")
                return
            }

            val rawTarget = query.split("&")
                .firstOrNull { it.startsWith("url=") }
                ?.substringAfter("url=")
                ?.let { URLDecoder.decode(it, StandardCharsets.UTF_8.name()) }
                ?: session.sourceUrl

            val tokenRef = session.latestTokenUrl
            val effectiveUrl = if (!tokenRef.isNullOrBlank()) {
                CoreBridge.patchToken(tokenRef, rawTarget)
            } else {
                rawTarget
            }

            forwardUpstream(
                out = socket.getOutputStream(),
                session = session,
                targetUrl = effectiveUrl,
                method = method,
                rangeHeader = rangeHeader,
                activePort = activePort,
                activeHost = activeHost,
            )
        }
    }

    private fun forwardUpstream(
        out: OutputStream,
        session: ProxySessionConfig,
        targetUrl: String,
        method: String,
        rangeHeader: String?,
        activePort: Int,
        activeHost: String,
    ) {
        var currentUrl = targetUrl
        var activeConn: HttpURLConnection? = null
        try {
            var status = 0
            for (hop in 0..5) {
                val isPlaylistReq = isPlaylistUrl(currentUrl)
                val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 30000
                    instanceFollowRedirects = false
                    requestMethod = if (method == "HEAD" && !isPlaylistReq) "HEAD" else "GET"
                    if (session.referer.isNotBlank()) setRequestProperty("Referer", session.referer)
                    if (session.origin.isNotBlank()) setRequestProperty("Origin", session.origin)
                    if (session.userAgent.isNotBlank()) setRequestProperty("User-Agent", session.userAgent)
                    if (session.cookie.isNotBlank()) setRequestProperty("Cookie", session.cookie)
                    if (!rangeHeader.isNullOrBlank() && !isPlaylistReq) setRequestProperty("Range", rangeHeader)
                    if (isPlaylistReq) setRequestProperty("Accept-Encoding", "identity")
                }
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location")
                    conn.disconnect()
                    if (loc.isNullOrBlank()) {
                        writeError(out, code, "Redirect missing Location")
                        return
                    }
                    currentUrl = URL(URL(currentUrl), loc).toString()
                    continue
                }
                activeConn = conn
                status = code
                break
            }

            val conn = activeConn ?: run {
                writeError(out, 502, "Too many redirects")
                return
            }

            val contentType = conn.contentType ?: "application/octet-stream"
            val isPlaylist = isPlaylistUrl(currentUrl) || contentType.contains("mpegurl", ignoreCase = true)

            if (status !in 200..299) {
                writeError(out, if (status > 0) status else 502, "Upstream error $status")
                return
            }

            if (isPlaylist && method == "HEAD") {
                val header = "HTTP/1.1 200 OK\r\nContent-Type: application/vnd.apple.mpegurl\r\nAccept-Ranges: none\r\nConnection: close\r\n\r\n"
                out.write(header.toByteArray(StandardCharsets.US_ASCII))
                out.flush()
                return
            }

            val input = conn.inputStream
            if (isPlaylist) {
                val text = input.bufferedReader().use { it.readText() }
                val rewritten = rewritePlaylist(text, currentUrl, session.sessionId, activePort, activeHost)
                val bytes = rewritten.toByteArray(StandardCharsets.UTF_8)
                val header = "HTTP/1.1 200 OK\r\nContent-Type: application/vnd.apple.mpegurl\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                out.write(header.toByteArray(StandardCharsets.US_ASCII))
                out.write(bytes)
                out.flush()
            } else {
                val len = conn.contentLengthLong
                val contentRange = conn.getHeaderField("Content-Range")
                val statusReason = if (status == 206) "Partial Content" else "OK"
                val sb = StringBuilder("HTTP/1.1 $status $statusReason\r\n")
                sb.append("Content-Type: $contentType\r\n")
                if (len >= 0) sb.append("Content-Length: $len\r\n")
                if (!contentRange.isNullOrBlank()) sb.append("Content-Range: $contentRange\r\n")
                sb.append("Accept-Ranges: bytes\r\nConnection: close\r\n\r\n")
                out.write(sb.toString().toByteArray(StandardCharsets.US_ASCII))
                if (method != "HEAD") {
                    BufferedInputStream(input).use { bis ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val read = bis.read(buf)
                            if (read <= 0) break
                            out.write(buf, 0, read)
                        }
                    }
                }
                out.flush()
            }
        } catch (t: Throwable) {
            writeError(out, 502, t.message ?: "Proxy error")
        } finally {
            activeConn?.disconnect()
        }
    }

    private fun rewritePlaylist(
        body: String,
        baseUrl: String,
        sessionId: String,
        activePort: Int,
        activeHost: String,
    ): String {
        val base = URL(baseUrl)
        return body.lines().joinToString("\n") { rawLine ->
            val line = rawLine.trim()
            when {
                line.isEmpty() -> rawLine
                line.startsWith("#EXT-X-KEY:") ||
                    line.startsWith("#EXT-X-MEDIA:") ||
                    line.startsWith("#EXT-X-MAP:") ||
                    line.startsWith("#EXT-X-I-FRAME-STREAM-INF:") -> {
                    rewriteUriAttribute(rawLine, base, activePort, activeHost, sessionId)
                }
                line.startsWith("#") -> rawLine
                else -> {
                    val abs = URL(base, line).toString()
                    val enc = URLEncoder.encode(abs, StandardCharsets.UTF_8.name())
                    val suffix = segmentSuffixForUrl(abs)
                    "http://$activeHost:$activePort/proxy/$sessionId/$suffix?url=$enc"
                }
            }
        }
    }

    private fun rewriteUriAttribute(
        line: String,
        base: URL,
        localPort: Int,
        activeHost: String,
        sessionId: String,
    ): String {
        val regex = Regex("""URI="([^"]+)"""")
        return regex.replace(line) { match ->
            val abs = URL(base, match.groupValues[1]).toString()
            val enc = URLEncoder.encode(abs, StandardCharsets.UTF_8.name())
            val suffix = segmentSuffixForUrl(abs)
            """URI="http://$activeHost:$localPort/proxy/$sessionId/$suffix?url=$enc""""
        }
    }

    private fun isPlaylistUrl(url: String): Boolean {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return path.endsWith(".m3u8") || path.endsWith(".m3u")
    }

    private fun inferKindFromUrl(url: String): MediaKind {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return when {
            path.endsWith(".m3u8") || path.endsWith(".m3u") -> MediaKind.HLS
            path.endsWith(".mpd") -> MediaKind.DASH
            path.endsWith(".webm") -> MediaKind.WEBM
            else -> MediaKind.MP4
        }
    }

    private fun pathSuffixForUrl(url: String, kind: MediaKind): String {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return when {
            kind == MediaKind.HLS || path.endsWith(".m3u8") || path.endsWith(".m3u") -> "index.m3u8"
            kind == MediaKind.DASH || path.endsWith(".mpd") -> "manifest.mpd"
            kind == MediaKind.WEBM || path.endsWith(".webm") -> "video.webm"
            else -> "video.mp4"
        }
    }

    private fun segmentSuffixForUrl(url: String): String {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return when {
            path.endsWith(".m3u8") || path.endsWith(".m3u") -> "chunklist.m3u8"
            path.endsWith(".ts") -> "seg.ts"
            path.endsWith(".m4s") -> "seg.m4s"
            path.endsWith(".mp4") -> "seg.mp4"
            path.endsWith(".aac") -> "seg.aac"
            path.endsWith(".vtt") -> "sub.vtt"
            else -> "seg.bin"
        }
    }

    private fun extractOrigin(referer: String): String = runCatching {
        if (referer.isBlank()) return ""
        val uri = URI(referer)
        val scheme = uri.scheme ?: return ""
        val host = uri.host ?: return ""
        val port = if (uri.port > 0) ":${uri.port}" else ""
        "$scheme://$host$port"
    }.getOrDefault("")

    private fun writeError(out: OutputStream, status: Int, msg: String) {
        val body = msg.toByteArray(StandardCharsets.UTF_8)
        val header = "HTTP/1.1 $status Error\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        runCatching {
            out.write(header.toByteArray(StandardCharsets.US_ASCII))
            out.write(body)
            out.flush()
        }
    }
}
