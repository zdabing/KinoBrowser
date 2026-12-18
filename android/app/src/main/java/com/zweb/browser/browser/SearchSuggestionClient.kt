package com.zweb.browser.browser

import com.zweb.browser.network.CronetHttpClient
import java.net.URI
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray

/**
 * Fetches online search autocomplete suggestions over Cronet using OpenSearch JSON endpoints
 * matching the user's selected search engine.
 */
object SearchSuggestionClient {
    private val json = Json { ignoreUnknownKeys = true }

    internal fun buildSuggestEndpoint(query: String, searchEngineTemplate: String): String {
        val clean = query.trim()
        if (clean.isEmpty() || clean.length > 120 || looksLikeUrlOrHost(clean)) return ""
        val enc = URLEncoder.encode(clean, "UTF-8")
        val baseTemplate = searchEngineTemplate
            .trim()
            .substringBefore('?')
            .substringBefore('#')
            .replace("%s", "q")
        val host = runCatching { URI(baseTemplate).host?.lowercase().orEmpty() }.getOrDefault("")
        return when {
            "google" in host -> "https://suggestqueries.google.com/complete/search?client=firefox&q=$enc"
            "baidu" in host -> "https://suggestion.baidu.com/su?wd=$enc&action=opensearch"
            "duckduckgo" in host -> "https://duckduckgo.com/ac/?q=$enc&type=list"
            else -> "https://api.bing.com/osjson.aspx?query=$enc"
        }
    }

    internal fun looksLikeUrlOrHost(query: String): Boolean {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return false
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("about:", ignoreCase = true)
        ) {
            return true
        }
        return !trimmed.contains(' ') && trimmed.contains('.')
    }

    internal fun parseOpenSearchSuggestions(
        rawJson: String,
        originalQuery: String = "",
        limit: Int = 5,
    ): List<String> {
        val cleanRaw = rawJson.trim()
        if (cleanRaw.isEmpty()) return emptyList()
        val root = runCatching { json.parseToJsonElement(cleanRaw).jsonArray }.getOrNull() ?: return emptyList()
        if (root.size < 2) return emptyList()
        val arr = runCatching { root[1].jsonArray }.getOrNull() ?: return emptyList()
        val origNorm = originalQuery.trim().lowercase()
        val seen = LinkedHashSet<String>()
        for (elem in arr) {
            val text = (elem as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
            if (text.isEmpty()) continue
            val norm = text.lowercase()
            if (norm == origNorm || norm in seen) continue
            seen.add(norm)
            if (seen.size >= limit) break
        }
        // Return original casing preserved by re-scanning matched values.
        val ordered = mutableListOf<String>()
        val emitted = HashSet<String>()
        for (elem in arr) {
            val text = (elem as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
            if (text.isEmpty()) continue
            val norm = text.lowercase()
            if (norm == origNorm || !emitted.add(norm)) continue
            ordered.add(text)
            if (ordered.size >= limit) break
        }
        return ordered
    }

    suspend fun fetchSuggestions(
        query: String,
        searchEngineTemplate: String,
        limit: Int = 5,
    ): List<String> = withContext(Dispatchers.IO) {
        val endpoint = buildSuggestEndpoint(query, searchEngineTemplate)
        if (endpoint.isEmpty()) return@withContext emptyList()
        val (body, _) = runCatching {
            CronetHttpClient.fetchTextWithRedirects(
                startUrl = endpoint,
                referer = "",
                userAgent = "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/138.0.0.0 Mobile Safari/537.36",
                cookie = "",
                timeoutMs = 2500,
                maxBytes = 256 * 1024,
            )
        }.getOrNull() ?: return@withContext emptyList()
        parseOpenSearchSuggestions(body, originalQuery = query, limit = limit)
    }
}
