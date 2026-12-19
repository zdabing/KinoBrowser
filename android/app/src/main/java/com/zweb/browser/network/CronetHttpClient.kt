package com.zweb.browser.network

import android.content.Context
import com.zweb.browser.browser.MediaSniffRules
import org.chromium.net.CronetEngine
import org.chromium.net.CronetException
import org.chromium.net.UploadDataProviders
import org.chromium.net.UrlRequest
import org.chromium.net.UrlResponseInfo
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CancellationException
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Bundled Chromium native networking stack (org.chromium.net:cronet-embedded)
 * providing HTTP/2, HTTP/3 (QUIC), Brotli, and authentic Chrome TLS fingerprints
 * for media manifest probing and remote downloader pushes, with automatic
 * HttpURLConnection fallback when Cronet is unavailable (e.g. unit tests).
 */
object CronetHttpClient {
    private val callbackExecutor = Executors.newCachedThreadPool()

    @Volatile
    private var engine: CronetEngine? = null

    @Volatile
    private var initialized = false

    val isAvailable: Boolean
        get() = engine != null

    val versionLabel: String
        get() {
            val raw = runCatching { engine?.versionString }.getOrNull().orEmpty()
            val match = Regex("Cronet/(\\d+)").find(raw)
            val major = match?.groupValues?.getOrNull(1)
            return if (!major.isNullOrBlank()) "Cronet $major" else "Cronet"
        }

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            initialized = true
            engine = runCatching {
                CronetEngine.Builder(context.applicationContext)
                    .enableHttp2(true)
                    .enableQuic(true)
                    .enableBrotli(true)
                    .build()
            }.getOrNull()
        }
    }

    private data class RawResponse(
        val statusCode: Int,
        val headers: Map<String, List<String>>,
        val body: ByteArray,
        val redirectLocation: String? = null,
        val errorMessage: String? = null,
    )

    data class FetchedBytes(
        val bytes: ByteArray,
        val contentType: String,
        val finalUrl: String,
    )

    data class GeneralHttpResponse(
        val statusCode: Int,
        val statusText: String,
        val finalUrl: String,
        val responseHeadersRaw: String,
        val bodyBytes: ByteArray,
        val contentType: String,
        val errorMessage: String? = null,
        val timedOut: Boolean = false,
        val aborted: Boolean = false,
    )

    private val ALLOWED_GM_XHR_METHODS = setOf("GET", "POST", "PUT", "DELETE", "HEAD", "PATCH", "OPTIONS")

    fun executeUserScriptRequest(
        startUrl: String,
        method: String,
        headers: Map<String, String>,
        bodyBytes: ByteArray?,
        timeoutMs: Int,
        maxBytes: Int = 4 * 1024 * 1024,
        shouldAbort: () -> Boolean,
        validateHopUrl: (String) -> String?,
        cookieForUrl: (String) -> String,
    ): GeneralHttpResponse {
        val safeMethod = method.trim().uppercase().takeIf { it in ALLOWED_GM_XHR_METHODS } ?: "GET"
        val effectiveBody = if (safeMethod == "GET" || safeMethod == "HEAD") null else bodyBytes
        val safeTimeout = timeoutMs.coerceIn(1_000, 30_000)
        val hasExplicitCookie = headers.keys.any { it.equals("Cookie", ignoreCase = true) }
        var currentUrl = startUrl.trim()
        val cronet = engine

        repeat(6) {
            if (shouldAbort()) {
                return GeneralHttpResponse(0, "", currentUrl, "", ByteArray(0), "", errorMessage = "请求已取消", aborted = true)
            }
            val blockReason = validateHopUrl(currentUrl)
            if (!blockReason.isNullOrBlank()) {
                return GeneralHttpResponse(0, "", currentUrl, "", ByteArray(0), "", errorMessage = blockReason)
            }
            val hopHeaders = LinkedHashMap<String, String>(headers.size + 1).apply {
                putAll(headers)
                if (!hasExplicitCookie) {
                    val ck = cookieForUrl(currentUrl)
                    if (ck.isNotBlank() && !ck.contains('\r') && !ck.contains('\n')) {
                        put("Cookie", ck)
                    }
                }
            }
            if (cronet != null) {
                val res = executeSingleHop(
                    cronet = cronet,
                    url = currentUrl,
                    method = safeMethod,
                    headers = hopHeaders,
                    bodyBytes = effectiveBody,
                    timeoutMs = safeTimeout,
                    readBody = safeMethod != "HEAD",
                    maxBytes = maxBytes,
                )
                if (shouldAbort()) {
                    return GeneralHttpResponse(0, "", currentUrl, "", ByteArray(0), "", errorMessage = "请求已取消", aborted = true)
                }
                val redir = res.redirectLocation
                if (!redir.isNullOrBlank()) {
                    val nextUrl = runCatching { URL(URL(currentUrl), redir).toString() }.getOrElse {
                        return GeneralHttpResponse(0, "", currentUrl, "", ByteArray(0), "", errorMessage = "重定向地址无效")
                    }
                    currentUrl = nextUrl
                    return@repeat
                }
                if (res.errorMessage != null) {
                    val isTimeout = res.errorMessage.contains("超时", ignoreCase = true) ||
                        res.errorMessage.contains("timeout", ignoreCase = true)
                    return GeneralHttpResponse(
                        statusCode = res.statusCode,
                        statusText = "",
                        finalUrl = currentUrl,
                        responseHeadersRaw = formatHeadersRaw(res.headers),
                        bodyBytes = ByteArray(0),
                        contentType = firstHeaderIgnoreCase(res.headers, "Content-Type"),
                        errorMessage = res.errorMessage,
                        timedOut = isTimeout,
                    )
                }
                return GeneralHttpResponse(
                    statusCode = res.statusCode,
                    statusText = httpReasonPhrase(res.statusCode),
                    finalUrl = currentUrl,
                    responseHeadersRaw = formatHeadersRaw(res.headers),
                    bodyBytes = res.body,
                    contentType = firstHeaderIgnoreCase(res.headers, "Content-Type"),
                )
            } else {
                val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = safeMethod
                    connectTimeout = safeTimeout.coerceAtMost(15_000)
                    readTimeout = safeTimeout
                    instanceFollowRedirects = false
                    hopHeaders.forEach { (k, v) -> setRequestProperty(k, v) }
                    if (effectiveBody != null) {
                        doOutput = true
                    }
                }
                try {
                    if (effectiveBody != null) {
                        conn.outputStream.use { it.write(effectiveBody) }
                    }
                    val code = conn.responseCode
                    if (code in 300..399) {
                        val loc = conn.getHeaderField("Location")
                            ?: return GeneralHttpResponse(code, "", currentUrl, "", ByteArray(0), "", errorMessage = "重定向缺少 Location")
                        currentUrl = URL(URL(currentUrl), loc).toString()
                        return@repeat
                    }
                    val rawHeaders = buildString {
                        conn.headerFields.forEach { (k, vals) ->
                            if (!k.isNullOrBlank()) {
                                vals.forEach { v -> append(k).append(": ").append(v).append("\r\n") }
                            }
                        }
                    }
                    val body = if (safeMethod == "HEAD") {
                        ByteArray(0)
                    } else {
                        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                        val out = ByteArrayOutputStream()
                        if (stream != null) {
                            stream.use { input ->
                                val buf = ByteArray(16 * 1024)
                                var total = 0
                                while (true) {
                                    if (shouldAbort()) {
                                        return GeneralHttpResponse(0, "", currentUrl, "", ByteArray(0), "", errorMessage = "请求已取消", aborted = true)
                                    }
                                    val n = input.read(buf)
                                    if (n <= 0) break
                                    if (total + n > maxBytes) {
                                        return GeneralHttpResponse(code, "", currentUrl, rawHeaders, ByteArray(0), conn.contentType.orEmpty(), errorMessage = "响应体积超过限制 (${maxBytes / (1024 * 1024)} MB)")
                                    }
                                    total += n
                                    out.write(buf, 0, n)
                                }
                            }
                        }
                        out.toByteArray()
                    }
                    return GeneralHttpResponse(
                        statusCode = code,
                        statusText = conn.responseMessage.orEmpty().ifBlank { httpReasonPhrase(code) },
                        finalUrl = currentUrl,
                        responseHeadersRaw = rawHeaders,
                        bodyBytes = body,
                        contentType = conn.contentType.orEmpty(),
                    )
                } catch (e: java.net.SocketTimeoutException) {
                    return GeneralHttpResponse(0, "", currentUrl, "", ByteArray(0), "", errorMessage = "请求超时", timedOut = true)
                } catch (e: Exception) {
                    return GeneralHttpResponse(0, "", currentUrl, "", ByteArray(0), "", errorMessage = e.message ?: "请求失败")
                } finally {
                    conn.disconnect()
                }
            }
        }
        return GeneralHttpResponse(0, "", currentUrl, "", ByteArray(0), "", errorMessage = "重定向次数过多")
    }

    private fun formatHeadersRaw(headers: Map<String, List<String>>): String = buildString {
        headers.forEach { (k, vals) ->
            if (k.isNotBlank()) {
                vals.forEach { v -> append(k).append(": ").append(v).append("\r\n") }
            }
        }
    }

    private fun httpReasonPhrase(code: Int): String = when (code) {
        200 -> "OK"
        201 -> "Created"
        204 -> "No Content"
        206 -> "Partial Content"
        304 -> "Not Modified"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        403 -> "Forbidden"
        404 -> "Not Found"
        429 -> "Too Many Requests"
        500 -> "Internal Server Error"
        502 -> "Bad Gateway"
        503 -> "Service Unavailable"
        else -> ""
    }

    private fun executeSingleHop(
        cronet: CronetEngine,
        url: String,
        method: String,
        headers: Map<String, String>,
        bodyBytes: ByteArray?,
        timeoutMs: Int,
        readBody: Boolean,
        maxBytes: Int = 16 * 1024 * 1024,
    ): RawResponse {
        val latch = CountDownLatch(1)
        val out = ByteArrayOutputStream()
        var finalInfo: UrlResponseInfo? = null
        var redirectUrl: String? = null
        var errorMsg: String? = null
        var totalRead = 0

        val callback = object : UrlRequest.Callback() {
            override fun onRedirectReceived(
                request: UrlRequest,
                info: UrlResponseInfo,
                newLocationUrl: String,
            ) {
                redirectUrl = newLocationUrl
                finalInfo = info
                request.cancel()
            }

            override fun onResponseStarted(request: UrlRequest, info: UrlResponseInfo) {
                finalInfo = info
                if (!readBody) {
                    request.cancel()
                    return
                }
                request.read(ByteBuffer.allocateDirect(32 * 1024))
            }

            override fun onReadCompleted(
                request: UrlRequest,
                info: UrlResponseInfo,
                byteBuffer: ByteBuffer,
            ) {
                byteBuffer.flip()
                val len = byteBuffer.remaining()
                if (len > 0) {
                    if (totalRead + len > maxBytes) {
                        errorMsg = "响应体积超过限制 (${maxBytes / (1024 * 1024)} MB)"
                        request.cancel()
                        return
                    }
                    totalRead += len
                    val tmp = ByteArray(len)
                    byteBuffer.get(tmp)
                    out.write(tmp)
                }
                byteBuffer.clear()
                request.read(byteBuffer)
            }

            override fun onSucceeded(request: UrlRequest, info: UrlResponseInfo) {
                finalInfo = info
                latch.countDown()
            }

            override fun onFailed(
                request: UrlRequest,
                info: UrlResponseInfo?,
                error: CronetException,
            ) {
                if (info != null) finalInfo = info
                errorMsg = error.message ?: "Cronet request failed"
                latch.countDown()
            }

            override fun onCanceled(request: UrlRequest, info: UrlResponseInfo?) {
                if (info != null) finalInfo = info
                latch.countDown()
            }
        }

        val builder = cronet.newUrlRequestBuilder(url, callback, callbackExecutor)
            .setHttpMethod(method)
        headers.forEach { (k, v) ->
            if (k.isNotBlank() && v.isNotBlank()) {
                builder.addHeader(k, v)
            }
        }
        if (bodyBytes != null) {
            builder.setUploadDataProvider(UploadDataProviders.create(bodyBytes), callbackExecutor)
        }
        val req = builder.build()
        req.start()

        val finished = latch.await(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
        if (!finished) {
            req.cancel()
            return RawResponse(0, emptyMap(), ByteArray(0), errorMessage = "请求超时")
        }
        val info = finalInfo
        return RawResponse(
            statusCode = info?.httpStatusCode ?: 0,
            headers = info?.allHeaders ?: emptyMap(),
            body = out.toByteArray(),
            redirectLocation = redirectUrl,
            errorMessage = errorMsg,
        )
    }

    data class StreamResult(
        val statusCode: Int,
        val headers: Map<String, List<String>>,
        val redirectLocation: String? = null,
        val errorMessage: String? = null,
        val clientAborted: Boolean = false,
    )

    /**
     * Streams an HTTP/1.1/2/3 request via Cronet with HTTP/2 & QUIC connection reuse and immediate
     * cancellation when [onHeaders] or [onChunk] returns false (e.g., when ExoPlayer aborts a seek).
     */
    fun streamRequest(
        url: String,
        method: String,
        headers: Map<String, String>,
        idleTimeoutMs: Int = 30_000,
        onHeaders: (statusCode: Int, responseHeaders: Map<String, List<String>>) -> Boolean,
        onChunk: (bytes: ByteArray, length: Int) -> Boolean,
    ): StreamResult {
        val cronet = engine ?: return StreamResult(0, emptyMap(), errorMessage = "Cronet unavailable")
        val latch = CountDownLatch(1)
        val lastActivityMs = AtomicLong(System.currentTimeMillis())
        val abortedByClient = AtomicBoolean(false)
        val scratchBytes = ByteArray(64 * 1024)
        var finalInfo: UrlResponseInfo? = null
        var redirectUrl: String? = null
        var errorMsg: String? = null

        val callback = object : UrlRequest.Callback() {
            override fun onRedirectReceived(
                request: UrlRequest,
                info: UrlResponseInfo,
                newLocationUrl: String,
            ) {
                lastActivityMs.set(System.currentTimeMillis())
                redirectUrl = newLocationUrl
                finalInfo = info
                request.cancel()
            }

            override fun onResponseStarted(request: UrlRequest, info: UrlResponseInfo) {
                lastActivityMs.set(System.currentTimeMillis())
                finalInfo = info
                val shouldRead = runCatching {
                    onHeaders(info.httpStatusCode, info.allHeaders)
                }.getOrDefault(false)
                if (!shouldRead) {
                    request.cancel()
                    return
                }
                request.read(ByteBuffer.allocateDirect(64 * 1024))
            }

            override fun onReadCompleted(
                request: UrlRequest,
                info: UrlResponseInfo,
                byteBuffer: ByteBuffer,
            ) {
                lastActivityMs.set(System.currentTimeMillis())
                byteBuffer.flip()
                val len = byteBuffer.remaining()
                var keepGoing = true
                if (len > 0) {
                    byteBuffer.get(scratchBytes, 0, len)
                    keepGoing = runCatching { onChunk(scratchBytes, len) }.getOrDefault(false)
                }
                if (!keepGoing) {
                    abortedByClient.set(true)
                    request.cancel()
                    return
                }
                byteBuffer.clear()
                request.read(byteBuffer)
            }

            override fun onSucceeded(request: UrlRequest, info: UrlResponseInfo) {
                finalInfo = info
                latch.countDown()
            }

            override fun onFailed(
                request: UrlRequest,
                info: UrlResponseInfo?,
                error: CronetException,
            ) {
                if (info != null) finalInfo = info
                errorMsg = error.message ?: "Cronet request failed"
                latch.countDown()
            }

            override fun onCanceled(request: UrlRequest, info: UrlResponseInfo?) {
                if (info != null) finalInfo = info
                latch.countDown()
            }
        }

        val builder = cronet.newUrlRequestBuilder(url, callback, callbackExecutor)
            .setHttpMethod(method)
        headers.forEach { (k, v) ->
            if (k.isNotBlank() && v.isNotBlank()) {
                builder.addHeader(k, v)
            }
        }
        val req = builder.build()
        req.start()

        val timeoutLong = idleTimeoutMs.toLong().coerceAtLeast(1_000L)
        while (!latch.await(5_000L, TimeUnit.MILLISECONDS)) {
            if (System.currentTimeMillis() - lastActivityMs.get() >= timeoutLong) {
                req.cancel()
                latch.await(1_000L, TimeUnit.MILLISECONDS)
                val info = finalInfo
                return StreamResult(
                    statusCode = info?.httpStatusCode ?: 0,
                    headers = info?.allHeaders ?: emptyMap(),
                    redirectLocation = redirectUrl,
                    errorMessage = "请求超时",
                    clientAborted = abortedByClient.get(),
                )
            }
        }

        val info = finalInfo
        return StreamResult(
            statusCode = info?.httpStatusCode ?: 0,
            headers = info?.allHeaders ?: emptyMap(),
            redirectLocation = redirectUrl,
            errorMessage = errorMsg,
            clientAborted = abortedByClient.get(),
        )
    }

    private fun firstHeaderIgnoreCase(headers: Map<String, List<String>>, name: String): String {
        for ((k, values) in headers) {
            if (k.equals(name, ignoreCase = true)) {
                return values.firstOrNull().orEmpty()
            }
        }
        return ""
    }

    fun fetchTextWithRedirects(
        startUrl: String,
        referer: String,
        origin: String = "",
        userAgent: String,
        cookie: String,
        timeoutMs: Int = 8000,
        maxBytes: Int = 16 * 1024 * 1024,
        extraHeaders: Map<String, String> = emptyMap(),
    ): Pair<String, String> {
        val res = fetchBytesWithFinalUrl(
            startUrl = startUrl,
            referer = referer,
            origin = origin,
            userAgent = userAgent,
            cookie = cookie,
            timeoutMs = timeoutMs,
            maxBytes = maxBytes,
            extraHeaders = extraHeaders,
        )
        return String(res.bytes, StandardCharsets.UTF_8) to res.contentType
    }

    /** Same as [fetchTextWithRedirects] but returns the raw body so callers can detect non-UTF-8 charsets. */
    fun fetchBytesWithRedirects(
        startUrl: String,
        referer: String,
        origin: String = "",
        userAgent: String,
        cookie: String,
        timeoutMs: Int = 8000,
        maxBytes: Int = 16 * 1024 * 1024,
        extraHeaders: Map<String, String> = emptyMap(),
    ): Pair<ByteArray, String> {
        val res = fetchBytesWithFinalUrl(
            startUrl = startUrl,
            referer = referer,
            origin = origin,
            userAgent = userAgent,
            cookie = cookie,
            timeoutMs = timeoutMs,
            maxBytes = maxBytes,
            extraHeaders = extraHeaders,
        )
        return res.bytes to res.contentType
    }

    fun fetchBytesWithFinalUrl(
        startUrl: String,
        referer: String,
        origin: String = "",
        userAgent: String,
        cookie: String,
        timeoutMs: Int = 8000,
        maxBytes: Int = 16 * 1024 * 1024,
        extraHeaders: Map<String, String> = emptyMap(),
    ): FetchedBytes {
        val cronet = engine ?: return fetchBytesFallback(
            startUrl = startUrl,
            referer = referer,
            origin = origin,
            userAgent = userAgent,
            cookie = cookie,
            timeoutMs = timeoutMs,
            maxBytes = maxBytes,
            extraHeaders = extraHeaders,
        )
        var currentUrl = startUrl
        repeat(5) {
            val headers = buildMap {
                extraHeaders.forEach { (k, v) ->
                    if (k.isNotBlank() && v.isNotBlank()) put(k, v)
                }
                if (referer.isNotBlank()) put("Referer", referer)
                if (origin.isNotBlank()) put("Origin", origin)
                if (userAgent.isNotBlank()) put("User-Agent", userAgent)
                if (cookie.isNotBlank() && MediaSniffRules.isSameOrigin(startUrl, currentUrl)) {
                    put("Cookie", cookie)
                }
            }
            val resp = executeSingleHop(
                cronet = cronet,
                url = currentUrl,
                method = "GET",
                headers = headers,
                bodyBytes = null,
                timeoutMs = timeoutMs,
                readBody = true,
                maxBytes = maxBytes,
            )
            val redir = resp.redirectLocation
            if (!redir.isNullOrBlank()) {
                currentUrl = URL(URL(currentUrl), redir).toString()
                return@repeat
            }
            if (resp.errorMessage != null) {
                error(resp.errorMessage)
            }
            if (resp.statusCode in 200..299) {
                val ct = firstHeaderIgnoreCase(resp.headers, "Content-Type").lowercase()
                return FetchedBytes(resp.body, ct, currentUrl)
            }
            error("HTTP ${resp.statusCode}")
        }
        error("Too many redirects for $startUrl")
    }

    fun probeContentLength(
        startUrl: String,
        referer: String = "",
        origin: String = "",
        userAgent: String = "",
        cookie: String = "",
        timeoutMs: Int = 5000,
    ): Long {
        if (!startUrl.startsWith("http://", ignoreCase = true) &&
            !startUrl.startsWith("https://", ignoreCase = true)
        ) {
            return 0L
        }
        val cronet = engine ?: return probeContentLengthFallback(startUrl, referer, origin, userAgent, cookie, timeoutMs)
        var currentUrl = startUrl
        repeat(5) {
            val headers = buildMap {
                if (referer.isNotBlank()) put("Referer", referer)
                if (origin.isNotBlank()) put("Origin", origin)
                if (userAgent.isNotBlank()) put("User-Agent", userAgent)
                if (cookie.isNotBlank() && MediaSniffRules.isSameOrigin(startUrl, currentUrl)) {
                    put("Cookie", cookie)
                }
            }
            val resp = executeSingleHop(
                cronet = cronet,
                url = currentUrl,
                method = "HEAD",
                headers = headers,
                bodyBytes = null,
                timeoutMs = timeoutMs,
                readBody = false,
            )
            val redir = resp.redirectLocation
            if (!redir.isNullOrBlank()) {
                currentUrl = URL(URL(currentUrl), redir).toString()
                return@repeat
            }
            if (resp.statusCode in 200..299) {
                val len = firstHeaderIgnoreCase(resp.headers, "Content-Length").trim().toLongOrNull() ?: 0L
                return if (len > 0L) len else 0L
            }
            return 0L
        }
        return 0L
    }

    fun postJson(
        endpoint: String,
        headers: Map<String, String>,
        jsonBody: String,
        timeoutMs: Int = 20_000,
    ): Pair<Int, String> {
        val cronet = engine ?: return postJsonFallback(endpoint, headers, jsonBody, timeoutMs)
        val bytes = jsonBody.toByteArray(StandardCharsets.UTF_8)
        val mergedHeaders = LinkedHashMap<String, String>(headers).apply {
            if (keys.none { it.equals("Content-Type", ignoreCase = true) }) {
                put("Content-Type", "application/json; charset=utf-8")
            }
        }
        val resp = executeSingleHop(
            cronet = cronet,
            url = endpoint,
            method = "POST",
            headers = mergedHeaders,
            bodyBytes = bytes,
            timeoutMs = timeoutMs,
            readBody = true,
        )
        if (resp.errorMessage != null && resp.statusCode == 0) {
            throw java.io.IOException(resp.errorMessage)
        }
        return resp.statusCode to String(resp.body, StandardCharsets.UTF_8)
    }

    fun downloadFileWithRedirects(
        startUrl: String,
        destFile: File,
        userAgent: String = "",
        headers: Map<String, String> = emptyMap(),
        idleTimeoutMs: Int = 30_000,
        shouldCancel: () -> Boolean = { false },
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): Long {
        val cronet = engine
        var currentUrl = startUrl
        repeat(6) {
            if (shouldCancel()) throw CancellationException("下载已取消")
            val mergedHeaders = buildMap {
                headers.forEach { (k, v) ->
                    if (k.isNotBlank() && v.isNotBlank()) put(k, v)
                }
                if (userAgent.isNotBlank() && keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                    put("User-Agent", userAgent)
                }
            }
            if (cronet != null) {
                var totalBytes = 0L
                var downloaded = 0L
                var redirectTarget: String? = null
                var statusCode = 0
                var streamOut: BufferedOutputStream? = null
                val res = try {
                    streamRequest(
                        url = currentUrl,
                        method = "GET",
                        headers = mergedHeaders,
                        idleTimeoutMs = idleTimeoutMs,
                        onHeaders = { code, respHeaders ->
                            statusCode = code
                            if (code in 300..399) {
                                redirectTarget = firstHeaderIgnoreCase(respHeaders, "Location")
                                false
                            } else if (code in 200..299) {
                                totalBytes = firstHeaderIgnoreCase(respHeaders, "Content-Length")
                                    .trim()
                                    .toLongOrNull()
                                    ?.takeIf { it > 0L }
                                    ?: 0L
                                destFile.parentFile?.mkdirs()
                                streamOut = BufferedOutputStream(FileOutputStream(destFile, false), 64 * 1024)
                                onProgress(0L, totalBytes)
                                true
                            } else {
                                false
                            }
                        },
                        onChunk = { bytes, length ->
                            if (shouldCancel()) return@streamRequest false
                            val out = streamOut ?: return@streamRequest false
                            out.write(bytes, 0, length)
                            downloaded += length
                            onProgress(downloaded, totalBytes)
                            true
                        },
                    )
                } finally {
                    runCatching { streamOut?.close() }
                }

                if (shouldCancel()) throw CancellationException("下载已取消")
                val redir = res.redirectLocation?.takeIf { it.isNotBlank() } ?: redirectTarget
                if (!redir.isNullOrBlank()) {
                    currentUrl = URL(URL(currentUrl), redir).toString()
                    return@repeat
                }
                if (res.errorMessage != null) {
                    throw IOException(res.errorMessage)
                }
                val finalStatus = if (res.statusCode > 0) res.statusCode else statusCode
                if (finalStatus in 200..299) {
                    return downloaded
                }
                throw IOException("HTTP $finalStatus")
            } else {
                val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = idleTimeoutMs.coerceAtMost(15_000)
                    readTimeout = idleTimeoutMs
                    instanceFollowRedirects = false
                    mergedHeaders.forEach { (k, v) -> setRequestProperty(k, v) }
                }
                try {
                    val code = conn.responseCode
                    if (code in 300..399) {
                        val loc = conn.getHeaderField("Location") ?: throw IOException("重定向缺少 Location")
                        currentUrl = URL(URL(currentUrl), loc).toString()
                    } else if (code in 200..299) {
                        val totalBytes = conn.contentLengthLong.takeIf { it > 0L } ?: 0L
                        destFile.parentFile?.mkdirs()
                        var downloaded = 0L
                        onProgress(0L, totalBytes)
                        conn.inputStream.use { input ->
                            BufferedOutputStream(FileOutputStream(destFile, false), 64 * 1024).use { out ->
                                val buf = ByteArray(32 * 1024)
                                while (true) {
                                    if (shouldCancel()) throw CancellationException("下载已取消")
                                    val n = input.read(buf)
                                    if (n <= 0) break
                                    out.write(buf, 0, n)
                                    downloaded += n
                                    onProgress(downloaded, totalBytes)
                                }
                            }
                        }
                        return downloaded
                    } else {
                        throw IOException("HTTP $code")
                    }
                } finally {
                    conn.disconnect()
                }
            }
        }
        throw IOException("重定向次数过多")
    }

    private fun fetchBytesFallback(
        startUrl: String,
        referer: String,
        origin: String,
        userAgent: String,
        cookie: String,
        timeoutMs: Int,
        maxBytes: Int = 16 * 1024 * 1024,
        extraHeaders: Map<String, String> = emptyMap(),
    ): FetchedBytes {
        var currentUrl = startUrl
        repeat(5) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = false
                extraHeaders.forEach { (k, v) ->
                    if (k.isNotBlank() && v.isNotBlank()) setRequestProperty(k, v)
                }
                if (referer.isNotBlank()) setRequestProperty("Referer", referer)
                if (origin.isNotBlank()) setRequestProperty("Origin", origin)
                if (userAgent.isNotBlank()) setRequestProperty("User-Agent", userAgent)
                if (cookie.isNotBlank() && MediaSniffRules.isSameOrigin(startUrl, currentUrl)) {
                    setRequestProperty("Cookie", cookie)
                }
            }
            try {
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location") ?: error("Redirect missing Location")
                    currentUrl = URL(URL(currentUrl), loc).toString()
                } else if (code in 200..299) {
                    val ct = conn.contentType.orEmpty().lowercase()
                    val body = conn.inputStream.use { input ->
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(16 * 1024)
                        var total = 0
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            total += n
                            if (total > maxBytes) error("响应体积超过限制 (${maxBytes / (1024 * 1024)} MB)")
                            out.write(buf, 0, n)
                        }
                        out.toByteArray()
                    }
                    return FetchedBytes(body, ct, currentUrl)
                } else {
                    error("HTTP $code")
                }
            } finally {
                conn.disconnect()
            }
        }
        error("Too many redirects for $startUrl")
    }

    private fun probeContentLengthFallback(
        startUrl: String,
        referer: String,
        origin: String,
        userAgent: String,
        cookie: String,
        timeoutMs: Int,
    ): Long {
        var currentUrl = startUrl
        repeat(5) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "HEAD"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = false
                if (referer.isNotBlank()) setRequestProperty("Referer", referer)
                if (origin.isNotBlank()) setRequestProperty("Origin", origin)
                if (userAgent.isNotBlank()) setRequestProperty("User-Agent", userAgent)
                if (cookie.isNotBlank() && MediaSniffRules.isSameOrigin(startUrl, currentUrl)) {
                    setRequestProperty("Cookie", cookie)
                }
            }
            try {
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location") ?: return 0L
                    currentUrl = URL(URL(currentUrl), loc).toString()
                } else if (code in 200..299) {
                    val len = conn.contentLengthLong
                    return if (len > 0L) len else 0L
                } else {
                    return 0L
                }
            } catch (_: Exception) {
                return 0L
            } finally {
                conn.disconnect()
            }
        }
        return 0L
    }

    private fun postJsonFallback(
        endpoint: String,
        headers: Map<String, String>,
        jsonBody: String,
        timeoutMs: Int,
    ): Pair<Int, String> {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10_000.coerceAtMost(timeoutMs)
                readTimeout = timeoutMs
                doOutput = true
                useCaches = false
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            conn.outputStream.use { out ->
                out.write(jsonBody.toByteArray(Charsets.UTF_8))
            }
            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val respText = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
            status to respText
        } finally {
            conn?.disconnect()
        }
    }
}
