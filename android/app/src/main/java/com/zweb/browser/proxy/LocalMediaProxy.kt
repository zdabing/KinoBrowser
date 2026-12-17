package com.zweb.browser.proxy

import com.zweb.browser.bridge.CoreBridge
import com.zweb.browser.browser.AdBlockFilter
import com.zweb.browser.model.MediaKind
import com.zweb.browser.network.CronetHttpClient
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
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
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class ProxySessionConfig(
    val sessionId: String,
    val authToken: String,
    @Volatile var sourceUrl: String,
    val referer: String = "",
    val origin: String = "",
    val userAgent: String = "",
    val cookie: String = "",
    @Volatile var latestTokenUrl: String? = null,
    val allowedUrls: MutableSet<String> = ConcurrentHashMap.newKeySet(),
)

/**
 * Localhost loopback HTTP proxy (127.0.0.1) allowing ExoPlayer to stream protected HLS/DASH/MP4
 * with preserved Referer/Origin/Cookie headers, format suffixes, redirects, and live token updates.
 */
object LocalMediaProxy {
    private const val MAX_SESSIONS = 64
    private val sessions = ConcurrentHashMap<String, ProxySessionConfig>()
    private val sessionOrder = ConcurrentLinkedQueue<String>()
    private val inlineManifests = ConcurrentHashMap<String, String>()
    private val mseTokens = ConcurrentHashMap<String, String>()
    private val executor = Executors.newCachedThreadPool()
    private val lanTimeoutScheduler = Executors.newSingleThreadScheduledExecutor()
    private val secureRandom = SecureRandom()
    private val started = AtomicBoolean(false)
    private val lanLock = Any()

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var port: Int = 0

    @Volatile
    private var lanSocket: ServerSocket? = null

    @Volatile
    private var lanPort: Int = 0

    @Volatile
    private var lanIdleCloseFuture: ScheduledFuture<*>? = null

    private fun generateToken(): String {
        val bytes = ByteArray(16)
        secureRandom.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun scheduleLanIdleClose() {
        lanIdleCloseFuture?.cancel(false)
        lanIdleCloseFuture = lanTimeoutScheduler.schedule({
            stopLanRelay()
        }, 2L, TimeUnit.HOURS)
    }

    fun stopLanRelay() {
        synchronized(lanLock) {
            lanIdleCloseFuture?.cancel(false)
            lanIdleCloseFuture = null
            runCatching { lanSocket?.close() }
            lanSocket = null
            lanPort = 0
        }
    }

    fun ensureStarted(): Int {
        if (started.compareAndSet(false, true)) {
            val socket = ServerSocket(0, 50, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
            serverSocket = socket
            port = socket.localPort
            executor.submit {
                while (!socket.isClosed) {
                    try {
                        val client = socket.accept()
                        executor.submit { handleClient(client, port, "127.0.0.1", isLanClient = false) }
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
        session.allowedUrls.add(session.sourceUrl)
        val lanIp = findLanIpv4Address() ?: return null
        val activeLanPort = synchronized(lanLock) {
            if (lanSocket == null || lanSocket?.isClosed == true) {
                val socket = ServerSocket(0, 50, InetAddress.getByName("0.0.0.0"))
                lanSocket = socket
                lanPort = socket.localPort
                executor.submit {
                    while (!socket.isClosed) {
                        try {
                            val client = socket.accept()
                            val currentIp = findLanIpv4Address() ?: lanIp
                            scheduleLanIdleClose()
                            executor.submit { handleClient(client, lanPort, currentIp, isLanClient = true) }
                        } catch (_: Throwable) {
                            if (socket.isClosed) break
                        }
                    }
                }
            }
            scheduleLanIdleClose()
            lanPort
        }
        val suffix = pathSuffixForUrl(session.sourceUrl, inferKindFromUrl(session.sourceUrl))
        val encodedTarget = URLEncoder.encode(session.sourceUrl, StandardCharsets.UTF_8.name())
        return "http://$lanIp:$activeLanPort/proxy/$sessionId/$suffix?tok=${session.authToken}&url=$encodedTarget"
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
        val tok = sessions[sessionId]?.authToken ?: generateToken()
        val existed = sessions.put(
            sessionId,
            ProxySessionConfig(
                sessionId = sessionId,
                authToken = tok,
                sourceUrl = sourceUrl,
                referer = referer,
                origin = extractOrigin(referer),
                userAgent = userAgent,
                cookie = cookie,
                latestTokenUrl = null,
            ).apply {
                allowedUrls.add(sourceUrl)
            },
        ) != null
        if (!existed) {
            sessionOrder.add(sessionId)
            while (sessions.size > MAX_SESSIONS) {
                val oldest = sessionOrder.poll() ?: break
                sessions.remove(oldest)
            }
        }
    }

    fun buildProxiedUrl(sessionId: String, targetUrl: String, kind: MediaKind): String {
        val localPort = ensureStarted()
        val session = sessions[sessionId]
        session?.allowedUrls?.add(targetUrl)
        val tok = session?.authToken.orEmpty()
        val suffix = pathSuffixForUrl(targetUrl, kind)
        val encodedTarget = URLEncoder.encode(targetUrl, StandardCharsets.UTF_8.name())
        val tokQuery = if (tok.isNotEmpty()) "tok=$tok&" else ""
        return "http://127.0.0.1:$localPort/proxy/$sessionId/$suffix?${tokQuery}url=$encodedTarget"
    }

    fun registerInlineManifest(id: String, content: String): String {
        val localPort = ensureStarted()
        inlineManifests[id] = content
        if (inlineManifests.size > 64) {
            inlineManifests.keys.firstOrNull()?.let { inlineManifests.remove(it) }
        }
        return "http://127.0.0.1:$localPort/inline/$id.m3u8"
    }

    fun updateSessionToken(sessionId: String, freshUrl: String) {
        sessions[sessionId]?.let { session ->
            session.latestTokenUrl = freshUrl
            val patched = CoreBridge.patchToken(freshUrl, session.sourceUrl)
            session.sourceUrl = patched
            session.allowedUrls.add(patched)
        }
    }

    fun mseChunkEndpoint(sessionId: String): String {
        val localPort = ensureStarted()
        val tok = mseTokens.getOrPut(sessionId) { generateToken() }
        if (mseTokens.size > MAX_SESSIONS) {
            mseTokens.keys.firstOrNull { it != sessionId }?.let { mseTokens.remove(it) }
        }
        return "http://127.0.0.1:$localPort/mse/chunk?sid=$sessionId&tok=$tok"
    }

    fun isLocalProxyUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (!trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return false
        }
        return runCatching {
            val uri = URI(trimmed)
            val host = uri.host?.lowercase().orEmpty()
            val path = uri.path.orEmpty()
            val p = uri.port
            if (host == "127.0.0.1" || host == "localhost" || host == "::1" || host == "[::1]") {
                return@runCatching true
            }
            (p > 0 && (p == port || p == lanPort)) &&
                (path.startsWith("/inline/") || path.startsWith("/proxy/") || path.startsWith("/mse/"))
        }.getOrDefault(false)
    }

    private fun readHttpHeaderLine(input: BufferedInputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b == -1) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
        }
        return sb.toString()
    }

    private fun parseQueryMap(query: String): Map<String, String> =
        if (query.isBlank()) emptyMap()
        else query.split("&").associate { kv ->
            val idx = kv.indexOf('=')
            if (idx > 0) kv.substring(0, idx) to kv.substring(idx + 1) else kv to ""
        }

    private fun decodeQueryComponent(raw: String?): String =
        if (raw.isNullOrEmpty()) ""
        else runCatching { URLDecoder.decode(raw, StandardCharsets.UTF_8.name()) }.getOrDefault(raw)

    private fun handleClient(client: Socket, activePort: Int, activeHost: String, isLanClient: Boolean) {
        client.use { socket ->
            runCatching {
                socket.soTimeout = 30_000
                socket.tcpNoDelay = true
                socket.sendBufferSize = 256 * 1024
            }
            val input = BufferedInputStream(socket.getInputStream(), 16 * 1024)
            var keepAliveCount = 0
            while (keepAliveCount < 200) {
                val requestLine = runCatching { readHttpHeaderLine(input) }.getOrNull() ?: return
                val parts = requestLine.split(" ")
                if (parts.size < 2) return
                val method = parts[0].uppercase()
                val pathWithQuery = parts[1]
                var rangeHeader: String? = null
                var contentLength = 0
                var reqOrigin: String? = null
                var clientConnectionHeader = ""
                while (true) {
                    val line = runCatching { readHttpHeaderLine(input) }.getOrNull() ?: break
                    if (line.isEmpty()) break
                    if (line.startsWith("Range:", ignoreCase = true)) {
                        rangeHeader = line.substringAfter(":").trim()
                    } else if (line.startsWith("Content-Length:", ignoreCase = true)) {
                        contentLength = line.substringAfter(":").trim().toIntOrNull() ?: 0
                    } else if (line.startsWith("Origin:", ignoreCase = true)) {
                        reqOrigin = line.substringAfter(":").trim()
                    } else if (line.startsWith("Connection:", ignoreCase = true)) {
                        clientConnectionHeader = line.substringAfter(":").trim().lowercase()
                    }
                }

                val qIdx = pathWithQuery.indexOf('?')
                val path = if (qIdx >= 0) pathWithQuery.substring(0, qIdx) else pathWithQuery
                val query = if (qIdx >= 0) pathWithQuery.substring(qIdx + 1) else ""
                val queryParams = parseQueryMap(query)

                if (path == "/mse/chunk") {
                    if (isLanClient) {
                        writeError(socket.getOutputStream(), 403, "MSE forbidden on LAN")
                        return
                    }
                    val allowOriginHeader = reqOrigin?.takeIf {
                        it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
                    }?.let { "Access-Control-Allow-Origin: $it\r\nVary: Origin\r\n" }.orEmpty()
                    val wantsClose = clientConnectionHeader == "close" || keepAliveCount >= 199
                    val connHeader = if (wantsClose) {
                        "Connection: close\r\n"
                    } else {
                        "Connection: keep-alive\r\nKeep-Alive: timeout=15, max=200\r\n"
                    }
                    if (method == "OPTIONS") {
                        val cors = "HTTP/1.1 204 No Content\r\n" +
                            allowOriginHeader +
                            "Access-Control-Allow-Methods: POST, OPTIONS\r\n" +
                            "Access-Control-Allow-Headers: Content-Type\r\n" +
                            connHeader + "\r\n"
                        socket.getOutputStream().write(cors.toByteArray(StandardCharsets.UTF_8))
                        socket.getOutputStream().flush()
                        if (wantsClose) return
                        keepAliveCount++
                        continue
                    }
                    val sid = decodeQueryComponent(queryParams["sid"])
                    val tok = decodeQueryComponent(queryParams["tok"])
                    val expectedTok = mseTokens[sid]
                    if (expectedTok.isNullOrBlank() || tok != expectedTok) {
                        writeError(socket.getOutputStream(), 403, "Invalid MSE token")
                        return
                    }
                    val track = decodeQueryComponent(queryParams["track"]).ifBlank { "video" }
                    val bufferId = decodeQueryComponent(queryParams["bid"])
                    val mime = decodeQueryComponent(queryParams["mime"])
                    val isInitHint = queryParams["init"] == "1"
                    if (method == "POST" && contentLength > 0 && contentLength <= 32 * 1024 * 1024) {
                        val body = ByteArray(contentLength)
                        var offset = 0
                        while (offset < contentLength) {
                            val read = input.read(body, offset, contentLength - offset)
                            if (read <= 0) break
                            offset += read
                        }
                        if (offset < contentLength) {
                            return
                        }
                        MseStreamRecorder.appendChunk(
                            sessionId = sid,
                            track = track,
                            bytes = body,
                            bufferId = bufferId,
                            mime = mime,
                            isInitHint = isInitHint,
                        )
                        val ok = "HTTP/1.1 200 OK\r\n" +
                            allowOriginHeader +
                            "Content-Length: 2\r\n" +
                            connHeader + "\r\nOK"
                        socket.getOutputStream().write(ok.toByteArray(StandardCharsets.UTF_8))
                        socket.getOutputStream().flush()
                        if (wantsClose) return
                        keepAliveCount++
                        continue
                    }
                    writeError(socket.getOutputStream(), 400, "Invalid MSE chunk")
                    return
                }

                if (path.startsWith("/inline/")) {
                    if (isLanClient) {
                        writeError(socket.getOutputStream(), 403, "Inline manifest loopback only")
                        return
                    }
                    val id = path.removePrefix("/inline/").removeSuffix(".m3u8")
                    val body = inlineManifests[id]
                    if (body == null) {
                        writeError(socket.getOutputStream(), 404, "Inline manifest not found")
                        return
                    }
                    val bytes = body.toByteArray(StandardCharsets.UTF_8)
                    val header = "HTTP/1.1 200 OK\r\n" +
                        "Content-Type: application/vnd.apple.mpegurl; charset=utf-8\r\n" +
                        "Content-Length: ${bytes.size}\r\n" +
                        "Connection: close\r\n\r\n"
                    socket.getOutputStream().write(header.toByteArray(StandardCharsets.UTF_8))
                    if (method != "HEAD") {
                        socket.getOutputStream().write(bytes)
                    }
                    socket.getOutputStream().flush()
                    return
                }

                val sessionId = path.removePrefix("/proxy/").substringBefore("/")
                val session = sessions[sessionId] ?: run {
                    writeError(socket.getOutputStream(), 404, "Session not found")
                    return
                }
                if (queryParams["tok"].orEmpty() != session.authToken) {
                    writeError(socket.getOutputStream(), 403, "Forbidden")
                    return
                }

                val rawTarget = queryParams["url"]
                    ?.let { URLDecoder.decode(it, StandardCharsets.UTF_8.name()) }
                    ?: session.sourceUrl

                if (isLanClient && rawTarget !in session.allowedUrls) {
                    writeError(socket.getOutputStream(), 403, "Target URL not in session")
                    return
                }

                val tokenRef = session.latestTokenUrl
                val effectiveUrl = if (!tokenRef.isNullOrBlank() && shouldApplySessionTokenPatch(session, rawTarget)) {
                    CoreBridge.patchToken(tokenRef, rawTarget)
                } else {
                    rawTarget
                }

                forwardUpstream(
                    out = socket.getOutputStream(),
                    session = session,
                    targetUrl = effectiveUrl,
                    requestPath = path,
                    method = method,
                    rangeHeader = rangeHeader,
                    activePort = activePort,
                    activeHost = activeHost,
                )
                return
            }
        }
    }

    private fun shouldApplySessionTokenPatch(session: ProxySessionConfig, targetUrl: String): Boolean {
        if (targetUrl == session.sourceUrl) return true
        val srcHost = AdBlockFilter.extractHost(session.sourceUrl)
        val targetHost = AdBlockFilter.extractHost(targetUrl)
        if (srcHost.isBlank() || targetHost.isBlank()) return false
        if (!AdBlockFilter.isSameRegistrableSite(srcHost, targetHost)) return false
        // Only patch manifest/playlist requests or URLs on the same path prefix; leave CDN-signed segment URLs intact.
        return isPlaylistUrl(targetUrl)
    }

    private fun shouldForwardCookie(session: ProxySessionConfig, targetUrl: String): Boolean {
        if (session.cookie.isBlank()) return false
        val targetHost = AdBlockFilter.extractHost(targetUrl)
        if (targetHost.isBlank()) return false
        val srcHost = AdBlockFilter.extractHost(session.sourceUrl)
        if (srcHost.isNotBlank() && AdBlockFilter.isSameRegistrableSite(targetHost, srcHost)) {
            return true
        }
        val refHost = AdBlockFilter.extractHost(session.referer)
        return refHost.isNotBlank() && AdBlockFilter.isSameRegistrableSite(targetHost, refHost)
    }

    private fun firstHeaderIgnoreCase(headers: Map<String, List<String>>, name: String): String {
        for ((k, values) in headers) {
            if (k.equals(name, ignoreCase = true)) {
                return values.firstOrNull().orEmpty()
            }
        }
        return ""
    }

    private fun forwardUpstream(
        out: OutputStream,
        session: ProxySessionConfig,
        targetUrl: String,
        requestPath: String,
        method: String,
        rangeHeader: String?,
        activePort: Int,
        activeHost: String,
    ) {
        if (CronetHttpClient.isAvailable) {
            forwardUpstreamCronet(
                out = out,
                session = session,
                targetUrl = targetUrl,
                requestPath = requestPath,
                method = method,
                rangeHeader = rangeHeader,
                activePort = activePort,
                activeHost = activeHost,
            )
            return
        }
        forwardUpstreamHttpUrlConnection(
            out = out,
            session = session,
            targetUrl = targetUrl,
            requestPath = requestPath,
            method = method,
            rangeHeader = rangeHeader,
            activePort = activePort,
            activeHost = activeHost,
        )
    }

    private fun forwardUpstreamCronet(
        out: OutputStream,
        session: ProxySessionConfig,
        targetUrl: String,
        requestPath: String,
        method: String,
        rangeHeader: String?,
        activePort: Int,
        activeHost: String,
    ) {
        var currentUrl = targetUrl
        val proxyIndicatesPlaylist = requestPath.endsWith(".m3u8", ignoreCase = true) ||
            requestPath.endsWith(".m3u", ignoreCase = true)
        try {
            for (hop in 0..5) {
                val isPlaylistReq = proxyIndicatesPlaylist || isPlaylistUrl(currentUrl)
                val sendCookie = shouldForwardCookie(session, currentUrl)
                val headers = buildMap {
                    if (session.referer.isNotBlank()) put("Referer", session.referer)
                    if (session.origin.isNotBlank()) put("Origin", session.origin)
                    if (session.userAgent.isNotBlank()) put("User-Agent", session.userAgent)
                    if (sendCookie) put("Cookie", session.cookie)
                    if (!rangeHeader.isNullOrBlank() && !isPlaylistReq) put("Range", rangeHeader)
                    if (!isPlaylistReq) put("Accept-Encoding", "identity")
                }

                var isPlaylistResp = false
                var status = 0
                var headersSentToClient = false
                var playlistBuffer: ByteArrayOutputStream? = null

                val res = CronetHttpClient.streamRequest(
                    url = currentUrl,
                    method = if (method == "HEAD" && !isPlaylistReq) "HEAD" else "GET",
                    headers = headers,
                    idleTimeoutMs = 30_000,
                    onHeaders = { code, respHeaders ->
                        status = code
                        if (code !in 200..299) {
                            return@streamRequest false
                        }
                        val contentType = firstHeaderIgnoreCase(respHeaders, "Content-Type")
                            .ifBlank { "application/octet-stream" }
                        isPlaylistResp = isPlaylistUrl(currentUrl) ||
                            contentType.contains("mpegurl", ignoreCase = true) ||
                            (requestPath.endsWith("/chunklist.m3u8", ignoreCase = true) &&
                                !contentType.startsWith("video/", ignoreCase = true))

                        if (isPlaylistResp && method == "HEAD") {
                            val hdr = "HTTP/1.1 200 OK\r\nContent-Type: application/vnd.apple.mpegurl\r\nAccept-Ranges: none\r\nConnection: close\r\n\r\n"
                            out.write(hdr.toByteArray(StandardCharsets.US_ASCII))
                            out.flush()
                            headersSentToClient = true
                            return@streamRequest false
                        }

                        if (isPlaylistResp) {
                            playlistBuffer = ByteArrayOutputStream()
                            return@streamRequest true
                        }

                        val len = firstHeaderIgnoreCase(respHeaders, "Content-Length").trim().toLongOrNull() ?: -1L
                        val contentRange = firstHeaderIgnoreCase(respHeaders, "Content-Range")
                        val statusReason = if (code == 206) "Partial Content" else "OK"
                        val sb = StringBuilder("HTTP/1.1 $code $statusReason\r\n")
                        sb.append("Content-Type: $contentType\r\n")
                        if (len >= 0L) sb.append("Content-Length: $len\r\n")
                        if (contentRange.isNotBlank()) sb.append("Content-Range: $contentRange\r\n")
                        sb.append("Accept-Ranges: bytes\r\nConnection: close\r\n\r\n")
                        out.write(sb.toString().toByteArray(StandardCharsets.US_ASCII))
                        headersSentToClient = true
                        method != "HEAD"
                    },
                    onChunk = { bytes, len ->
                        val pBuf = playlistBuffer
                        if (pBuf != null) {
                            pBuf.write(bytes, 0, len)
                            true
                        } else {
                            try {
                                out.write(bytes, 0, len)
                                true
                            } catch (_: Throwable) {
                                false
                            }
                        }
                    },
                )

                val redir = res.redirectLocation
                if (!redir.isNullOrBlank()) {
                    currentUrl = URL(URL(currentUrl), redir).toString()
                    continue
                }

                if (res.clientAborted) {
                    return
                }
                if (res.errorMessage != null && res.statusCode == 0) {
                    if (!headersSentToClient) writeError(out, 502, res.errorMessage)
                    return
                }
                val effectiveStatus = if (status > 0) status else res.statusCode
                if (effectiveStatus !in 200..299) {
                    if (!headersSentToClient) {
                        writeError(out, if (effectiveStatus > 0) effectiveStatus else 502, "Upstream error $effectiveStatus")
                    }
                    return
                }
                if (isPlaylistResp && method != "HEAD") {
                    val text = playlistBuffer?.toString(StandardCharsets.UTF_8.name()).orEmpty()
                    val rewritten = rewritePlaylist(text, currentUrl, session, activePort, activeHost)
                    val bytes = rewritten.toByteArray(StandardCharsets.UTF_8)
                    val hdr = "HTTP/1.1 200 OK\r\nContent-Type: application/vnd.apple.mpegurl\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                    out.write(hdr.toByteArray(StandardCharsets.US_ASCII))
                    out.write(bytes)
                }
                out.flush()
                return
            }
            writeError(out, 502, "Too many redirects")
        } catch (t: Throwable) {
            writeError(out, 502, t.message ?: "Proxy error")
        }
    }

    private fun forwardUpstreamHttpUrlConnection(
        out: OutputStream,
        session: ProxySessionConfig,
        targetUrl: String,
        requestPath: String,
        method: String,
        rangeHeader: String?,
        activePort: Int,
        activeHost: String,
    ) {
        var currentUrl = targetUrl
        var activeConn: HttpURLConnection? = null
        val proxyIndicatesPlaylist = requestPath.endsWith(".m3u8", ignoreCase = true) ||
            requestPath.endsWith(".m3u", ignoreCase = true)
        try {
            var status = 0
            for (hop in 0..5) {
                val isPlaylistReq = proxyIndicatesPlaylist || isPlaylistUrl(currentUrl)
                val sendCookie = shouldForwardCookie(session, currentUrl)
                val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 30000
                    instanceFollowRedirects = false
                    requestMethod = if (method == "HEAD" && !isPlaylistReq) "HEAD" else "GET"
                    if (session.referer.isNotBlank()) setRequestProperty("Referer", session.referer)
                    if (session.origin.isNotBlank()) setRequestProperty("Origin", session.origin)
                    if (session.userAgent.isNotBlank()) setRequestProperty("User-Agent", session.userAgent)
                    if (sendCookie) setRequestProperty("Cookie", session.cookie)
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
            val isPlaylist = isPlaylistUrl(currentUrl) ||
                contentType.contains("mpegurl", ignoreCase = true) ||
                (requestPath.endsWith("/chunklist.m3u8", ignoreCase = true) && !contentType.startsWith("video/", ignoreCase = true))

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
                val rewritten = rewritePlaylist(text, currentUrl, session, activePort, activeHost)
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
                    BufferedInputStream(input, 64 * 1024).use { bis ->
                        val buf = ByteArray(64 * 1024)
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
        session: ProxySessionConfig,
        activePort: Int,
        activeHost: String,
    ): String {
        val base = URL(baseUrl)
        val sessionId = session.sessionId
        val tok = session.authToken
        val isMasterPlaylist = body.contains("#EXT-X-STREAM-INF:")
        return body.lines().joinToString("\n") { rawLine ->
            val line = rawLine.trim()
            when {
                line.isEmpty() -> rawLine
                line.startsWith("#EXT-X-KEY:") ||
                    line.startsWith("#EXT-X-MEDIA:") ||
                    line.startsWith("#EXT-X-MAP:") ||
                    line.startsWith("#EXT-X-I-FRAME-STREAM-INF:") -> {
                    rewriteUriAttribute(rawLine, base, activePort, activeHost, session)
                }
                line.startsWith("#") -> rawLine
                else -> {
                    val abs = resolveHlsUrl(base, line)
                    if (session.allowedUrls.size < 4096) session.allowedUrls.add(abs)
                    val enc = URLEncoder.encode(abs, StandardCharsets.UTF_8.name())
                    val suffix = if (isMasterPlaylist) "chunklist.m3u8" else segmentSuffixForUrl(abs)
                    "http://$activeHost:$activePort/proxy/$sessionId/$suffix?tok=$tok&url=$enc"
                }
            }
        }
    }

    private fun rewriteUriAttribute(
        line: String,
        base: URL,
        localPort: Int,
        activeHost: String,
        session: ProxySessionConfig,
    ): String {
        val regex = Regex("""URI="([^"]+)"""")
        val sessionId = session.sessionId
        val tok = session.authToken
        return regex.replace(line) { match ->
            val abs = resolveHlsUrl(base, match.groupValues[1])
            if (session.allowedUrls.size < 4096) session.allowedUrls.add(abs)
            val enc = URLEncoder.encode(abs, StandardCharsets.UTF_8.name())
            val suffix = segmentSuffixForUrl(abs)
            """URI="http://$activeHost:$localPort/proxy/$sessionId/$suffix?tok=$tok&url=$enc""""
        }
    }

    private fun resolveHlsUrl(base: URL, rawUri: String): String {
        val resolved = runCatching { URL(base, rawUri).toString() }.getOrElse { return rawUri }
        val baseQuery = base.query?.takeIf { it.isNotBlank() } ?: return resolved
        if (resolved.contains('?')) return resolved
        val hashIdx = resolved.indexOf('#')
        return if (hashIdx >= 0) {
            resolved.substring(0, hashIdx) + "?" + baseQuery + resolved.substring(hashIdx)
        } else {
            "$resolved?$baseQuery"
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
