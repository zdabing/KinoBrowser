package com.zweb.browser.browser

import com.zweb.browser.model.TranslateTargetLang
import com.zweb.browser.network.CronetHttpClient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Keyless webpage text translator backed by [CronetHttpClient].
 * Uses Edge/Bing Translator as primary engine with Google Translate free endpoint fallback,
 * LRU sentence/paragraph caching, and guaranteed 1-to-1 batch alignment.
 */
object WebPageTranslator {

    private const val EDGE_AUTH_URL = "https://edge.microsoft.com/translate/auth"
    private const val EDGE_TRANSLATE_BASE = "https://api-edge.cognitive.microsofttranslator.com/translate"
    private const val GOOGLE_TRANSLATE_BASE = "https://translate.googleapis.com/translate_a/single"
    private const val EDGE_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/138.0.0.0 Safari/537.36 Edg/138.0.0.0"
    private const val GOOGLE_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/138.0.0.0 Mobile Safari/537.36"

    private const val CACHE_MAX_ENTRIES = 1200
    private const val MAX_CHUNK_ITEMS = 12
    private const val MAX_CHUNK_CHARS = 2600
    private const val GOOGLE_MAX_ITEMS = 8
    private const val GOOGLE_MAX_ENCODED_CHARS = 1500
    private const val EDGE_TOKEN_TTL_MS = 8 * 60 * 1000L
    private const val STICKY_FALLBACK_MS = 3 * 60 * 1000L
    private const val GOOGLE_BATCH_MARKER = "\n[[ZB_SEG_8391]]\n"
    private val GOOGLE_BATCH_MARKER_ENCODED_LEN =
        URLEncoder.encode(GOOGLE_BATCH_MARKER, StandardCharsets.UTF_8.name()).length
    private val GOOGLE_MARKER_SPLIT_RE = Regex("""\s*\[\[\s*ZB_SEG_8391\s*]]\s*""")

    private val jsonParser = Json { ignoreUnknownKeys = true }

    private val cacheLock = Any()
    private val translationCache = object : LinkedHashMap<String, String>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
            size > CACHE_MAX_ENTRIES
    }

    private val tokenLock = Any()
    @Volatile
    private var cachedEdgeToken: String = ""
    @Volatile
    private var cachedEdgeTokenExpiresAtMs: Long = 0L

    @Volatile
    private var preferGoogleUntilMs: Long = 0L

    fun clearCache() {
        synchronized(cacheLock) { translationCache.clear() }
    }

    fun translateBatch(texts: List<String>, targetLang: TranslateTargetLang): Result<List<String>> {
        if (texts.isEmpty()) return Result.success(emptyList())

        val results = arrayOfNulls<String>(texts.size)
        val pendingIndices = ArrayList<Int>(texts.size)
        val pendingTexts = ArrayList<String>(texts.size)

        for (i in texts.indices) {
            val raw = texts[i]
            if (shouldSkipTranslation(raw)) {
                results[i] = raw
                continue
            }
            val cached = getCached(targetLang, raw)
            if (cached != null) {
                results[i] = cached
            } else {
                pendingIndices.add(i)
                pendingTexts.add(raw)
            }
        }

        if (pendingTexts.isEmpty()) {
            return Result.success(results.map { it.orEmpty() })
        }

        val chunks = chunkTexts(pendingTexts, MAX_CHUNK_ITEMS, MAX_CHUNK_CHARS)
        var cursor = 0
        for (chunk in chunks) {
            val translatedChunk = translateChunkWithFallback(chunk, targetLang)
                ?: return Result.failure(IOException("翻译服务暂时不可用，请检查网络"))
            for (j in chunk.indices) {
                val origIndex = pendingIndices[cursor + j]
                val origText = chunk[j]
                val translated = translatedChunk.getOrNull(j)?.takeIf { it.isNotBlank() } ?: origText
                results[origIndex] = translated
                putCached(targetLang, origText, translated)
            }
            cursor += chunk.size
        }

        return Result.success(results.map { it.orEmpty() })
    }

    private fun getCached(lang: TranslateTargetLang, text: String): String? =
        synchronized(cacheLock) { translationCache["${lang.code}|$text"] }

    private fun putCached(lang: TranslateTargetLang, text: String, translated: String) {
        synchronized(cacheLock) { translationCache["${lang.code}|$text"] = translated }
    }

    private fun translateChunkWithFallback(chunk: List<String>, targetLang: TranslateTargetLang): List<String>? {
        val now = System.currentTimeMillis()
        val preferGoogle = now < preferGoogleUntilMs
        return if (preferGoogle) {
            translateViaGoogle(chunk, targetLang)
                ?: translateViaEdge(chunk, targetLang)?.also { preferGoogleUntilMs = 0L }
        } else {
            translateViaEdge(chunk, targetLang) ?: run {
                preferGoogleUntilMs = System.currentTimeMillis() + STICKY_FALLBACK_MS
                translateViaGoogle(chunk, targetLang)
            }
        }
    }

    private fun getEdgeAuthToken(forceRefresh: Boolean = false): String? {
        val now = System.currentTimeMillis()
        if (!forceRefresh && cachedEdgeToken.isNotBlank() && now < cachedEdgeTokenExpiresAtMs) {
            return cachedEdgeToken
        }
        synchronized(tokenLock) {
            val current = System.currentTimeMillis()
            if (!forceRefresh && cachedEdgeToken.isNotBlank() && current < cachedEdgeTokenExpiresAtMs) {
                return cachedEdgeToken
            }
            val token = runCatching {
                CronetHttpClient.fetchTextWithRedirects(
                    startUrl = EDGE_AUTH_URL,
                    referer = "",
                    userAgent = EDGE_USER_AGENT,
                    cookie = "",
                    timeoutMs = 7_000,
                    maxBytes = 32 * 1024,
                ).first.trim()
            }.getOrNull().orEmpty()
            if (token.length >= 24 && token.count { it == '.' } >= 2) {
                cachedEdgeToken = token
                cachedEdgeTokenExpiresAtMs = System.currentTimeMillis() + EDGE_TOKEN_TTL_MS
                return token
            }
            return null
        }
    }

    private fun translateViaEdge(chunk: List<String>, targetLang: TranslateTargetLang): List<String>? {
        val endpoint = "$EDGE_TRANSLATE_BASE?from=&to=${URLEncoder.encode(targetLang.bingCode, "UTF-8")}&api-version=3.0&includeSentenceLength=false"
        val bodyJson = buildEdgeRequestJson(chunk)
        repeat(2) { attempt ->
            val token = getEdgeAuthToken(forceRefresh = attempt > 0) ?: return null
            val resp = runCatching {
                CronetHttpClient.postJson(
                    endpoint = endpoint,
                    headers = mapOf(
                        "Authorization" to "Bearer $token",
                        "User-Agent" to EDGE_USER_AGENT,
                        "Content-Type" to "application/json; charset=utf-8",
                    ),
                    jsonBody = bodyJson,
                    timeoutMs = 10_000,
                )
            }.getOrNull() ?: return null
            val (status, respBody) = resp
            if (status in 200..299) {
                return parseEdgeResponseJson(respBody, chunk.size)
            }
            if (status != 401 && status != 403) {
                return null
            }
        }
        return null
    }

    private fun translateViaGoogle(chunk: List<String>, targetLang: TranslateTargetLang): List<String>? {
        val subChunks = chunkTextsForGoogleGet(chunk)
        val combinedOut = ArrayList<String>(chunk.size)
        for (sub in subChunks) {
            val translatedSub = translateGoogleSubChunk(sub, targetLang) ?: return null
            combinedOut.addAll(translatedSub)
        }
        return combinedOut.takeIf { it.size == chunk.size }
    }

    private fun translateGoogleSubChunk(sub: List<String>, targetLang: TranslateTargetLang): List<String>? {
        if (sub.size == 1) {
            val item = sub[0]
            val encodedLen = urlEncodedLength(item)
            if (encodedLen <= 3500) {
                val single = translateSingleViaGoogle(item, targetLang) ?: return null
                return listOf(single)
            }
            val segments = splitLongTextForGoogleGet(item)
            val sb = StringBuilder()
            for (seg in segments) {
                val piece = translateSingleViaGoogle(seg, targetLang) ?: return null
                if (sb.isNotEmpty()) sb.append(' ')
                sb.append(piece)
            }
            return listOf(sb.toString().ifBlank { item })
        }

        val combined = sub.joinToString(GOOGLE_BATCH_MARKER)
        val rawTranslated = translateSingleViaGoogle(combined, targetLang)
        if (rawTranslated != null) {
            val split = rawTranslated.split(GOOGLE_MARKER_SPLIT_RE)
            if (split.size == sub.size) {
                return split.mapIndexed { idx, s -> s.trim().ifEmpty { sub[idx] } }
            }
        }
        // Fallback: translate item-by-item if separator was altered by Google Translate.
        val individual = ArrayList<String>(sub.size)
        for (item in sub) {
            val single = translateGoogleSubChunk(listOf(item), targetLang)?.firstOrNull() ?: return null
            individual.add(single)
        }
        return individual
    }

    private fun translateSingleViaGoogle(text: String, targetLang: TranslateTargetLang): String? {
        val encodedQuery = URLEncoder.encode(text, StandardCharsets.UTF_8.name())
        val url = "$GOOGLE_TRANSLATE_BASE?client=gtx&sl=auto&tl=${targetLang.googleCode}&dt=t&q=$encodedQuery"
        val body = runCatching {
            CronetHttpClient.fetchTextWithRedirects(
                startUrl = url,
                referer = "https://translate.google.com/",
                userAgent = GOOGLE_USER_AGENT,
                cookie = "",
                timeoutMs = 9_000,
                maxBytes = 512 * 1024,
            ).first
        }.getOrNull() ?: return null
        return parseGoogleResponseJson(body)
    }

    internal fun buildEdgeRequestJson(texts: List<String>): String = buildJsonArray {
        texts.forEach { t ->
            add(buildJsonObject { put("Text", t) })
        }
    }.toString()

    internal fun parseEdgeResponseJson(rawJson: String, expectedCount: Int): List<String>? {
        if (rawJson.isBlank()) return null
        return runCatching {
            val arr = jsonParser.parseToJsonElement(rawJson) as? JsonArray ?: return null
            if (arr.size != expectedCount) return null
            buildList(expectedCount) {
                for (i in 0 until expectedCount) {
                    val item = arr[i].jsonObject
                    val translations = item["translations"]?.jsonArray ?: return null
                    val first = translations.firstOrNull()?.jsonObject ?: return null
                    add(first["text"]?.jsonPrimitive?.contentOrNull ?: "")
                }
            }
        }.getOrNull()
    }

    internal fun parseGoogleResponseJson(rawJson: String): String? {
        if (rawJson.isBlank()) return null
        return runCatching {
            val root = jsonParser.parseToJsonElement(rawJson) as? JsonArray ?: return null
            val segments = root.firstOrNull() as? JsonArray ?: return null
            val sb = StringBuilder()
            for (elem in segments) {
                val seg = elem as? JsonArray ?: continue
                val piece = seg.firstOrNull()?.jsonPrimitive?.contentOrNull.orEmpty()
                if (piece.isNotEmpty() && piece != "null") {
                    sb.append(piece)
                }
            }
            sb.toString().takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    internal fun urlEncodedLength(text: String): Int =
        URLEncoder.encode(text, StandardCharsets.UTF_8.name()).length

    internal fun chunkTextsForGoogleGet(
        texts: List<String>,
        maxEncodedChars: Int = GOOGLE_MAX_ENCODED_CHARS,
        maxItems: Int = GOOGLE_MAX_ITEMS,
    ): List<List<String>> {
        if (texts.isEmpty()) return emptyList()
        val out = ArrayList<List<String>>()
        var cur = ArrayList<String>()
        var curEncoded = 0
        for (text in texts) {
            val encodedLen = urlEncodedLength(text)
            val separatorCost = if (cur.isEmpty()) 0 else GOOGLE_BATCH_MARKER_ENCODED_LEN
            if (cur.isNotEmpty() && (cur.size >= maxItems || curEncoded + separatorCost + encodedLen > maxEncodedChars)) {
                out.add(cur)
                cur = ArrayList()
                curEncoded = 0
            }
            cur.add(text)
            curEncoded += (if (cur.size == 1) 0 else GOOGLE_BATCH_MARKER_ENCODED_LEN) + encodedLen
        }
        if (cur.isNotEmpty()) out.add(cur)
        return out
    }

    private fun splitLongTextForGoogleGet(text: String, maxEncodedChars: Int = GOOGLE_MAX_ENCODED_CHARS): List<String> {
        if (urlEncodedLength(text) <= maxEncodedChars) return listOf(text)
        val out = ArrayList<String>()
        var start = 0
        while (start < text.length) {
            var end = (start + 350).coerceAtMost(text.length)
            while (end > start + 20 && urlEncodedLength(text.substring(start, end)) > maxEncodedChars) {
                end = start + ((end - start) * 2 / 3)
            }
            if (end < text.length) {
                val boundary = text.lastIndexOfAny(charArrayOf('。', '.', '！', '!', '？', '?', '\n', ' ', '，', ','), end - 1)
                if (boundary > start + 20) end = boundary + 1
            }
            out.add(text.substring(start, end))
            start = end
        }
        return out
    }

    internal fun chunkTexts(
        texts: List<String>,
        maxItems: Int = MAX_CHUNK_ITEMS,
        maxChars: Int = MAX_CHUNK_CHARS,
    ): List<List<String>> {
        if (texts.isEmpty()) return emptyList()
        val out = ArrayList<List<String>>()
        var cur = ArrayList<String>()
        var curChars = 0
        for (text in texts) {
            val nextLen = text.length.coerceAtLeast(1)
            if (cur.isNotEmpty() && (cur.size >= maxItems || curChars + nextLen > maxChars)) {
                out.add(cur)
                cur = ArrayList()
                curChars = 0
            }
            cur.add(text)
            curChars += nextLen
        }
        if (cur.isNotEmpty()) out.add(cur)
        return out
    }

    internal fun shouldSkipTranslation(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.length < 2) return true
        val lower = trimmed.lowercase()
        if (lower.startsWith("http://") || lower.startsWith("https://")) return true
        return !trimmed.any { it.isLetter() }
    }
}
