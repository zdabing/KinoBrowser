package com.zweb.browser.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchSuggestionClientTest {

    @Test
    fun `buildSuggestEndpoint maps supported search engines and skips URLs`() {
        assertTrue(
            SearchSuggestionClient.buildSuggestEndpoint("kotlin compose", "https://www.google.com/search?q=%s")
                .startsWith("https://suggestqueries.google.com/complete/search?client=firefox&q="),
        )
        assertTrue(
            SearchSuggestionClient.buildSuggestEndpoint("天气预报", "https://www.baidu.com/s?wd=%s")
                .startsWith("https://suggestion.baidu.com/su?wd="),
        )
        assertTrue(
            SearchSuggestionClient.buildSuggestEndpoint("android webview", "https://duckduckgo.com/?q=%s")
                .startsWith("https://duckduckgo.com/ac/?q="),
        )
        assertTrue(
            SearchSuggestionClient.buildSuggestEndpoint("cronet", "https://www.bing.com/search?q=%s")
                .startsWith("https://api.bing.com/osjson.aspx?query="),
        )

        assertEquals("", SearchSuggestionClient.buildSuggestEndpoint("https://example.com", "https://www.google.com/search?q=%s"))
        assertEquals("", SearchSuggestionClient.buildSuggestEndpoint("github.com/zdabing", "https://www.google.com/search?q=%s"))
        assertEquals("", SearchSuggestionClient.buildSuggestEndpoint("   ", "https://www.google.com/search?q=%s"))
    }

    @Test
    fun `parseOpenSearchSuggestions parses, dedupes, excludes original query, and caps limit`() {
        val raw = """["kotlin",["Kotlin","kotlin coroutines","KOTLIN COROUTINES","kotlin flow","kotlin android","kotlin compose","kotlin multiplatform"]]"""
        val res = SearchSuggestionClient.parseOpenSearchSuggestions(raw, originalQuery = "kotlin", limit = 4)
        assertEquals(
            listOf("kotlin coroutines", "kotlin flow", "kotlin android", "kotlin compose"),
            res,
        )
    }

    @Test
    fun `parseOpenSearchSuggestions tolerates malformed payloads safely`() {
        assertTrue(SearchSuggestionClient.parseOpenSearchSuggestions("").isEmpty())
        assertTrue(SearchSuggestionClient.parseOpenSearchSuggestions("{}").isEmpty())
        assertTrue(SearchSuggestionClient.parseOpenSearchSuggestions("""["onlyOne"]""").isEmpty())
        assertFalse(SearchSuggestionClient.looksLikeUrlOrHost("android browser"))
        assertTrue(SearchSuggestionClient.looksLikeUrlOrHost("example.org"))
    }
}
