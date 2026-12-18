package com.zweb.browser.browser

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebPageTranslatorTest {

    @Test
    fun buildEdgeRequestJson_formatsTextObjectsInOrder() {
        val raw = WebPageTranslator.buildEdgeRequestJson(listOf("Hello", "World"))
        val arr = Json.parseToJsonElement(raw).jsonArray
        assertEquals(2, arr.size)
        assertEquals("Hello", arr[0].jsonObject["Text"]?.jsonPrimitive?.content)
        assertEquals("World", arr[1].jsonObject["Text"]?.jsonPrimitive?.content)
    }

    @Test
    fun parseEdgeResponseJson_extractsTranslationsOrRejectsMismatch() {
        val okJson = """
            [
              {"translations":[{"text":"你好","to":"zh-Hans"}]},
              {"translations":[{"text":"世界","to":"zh-Hans"}]}
            ]
        """.trimIndent()
        val parsed = WebPageTranslator.parseEdgeResponseJson(okJson, 2)
        assertEquals(listOf("你好", "世界"), parsed)
        assertNull(WebPageTranslator.parseEdgeResponseJson(okJson, 3))
        assertNull(WebPageTranslator.parseEdgeResponseJson("{}", 1))
    }

    @Test
    fun parseGoogleResponseJson_joinsMultiSentenceSegments() {
        val googleJson = """
            [[["你好，","Hello, ",null,null,1],["世界。","world.",null,null,1]],null,"en"]
        """.trimIndent()
        val parsed = WebPageTranslator.parseGoogleResponseJson(googleJson)
        assertNotNull(parsed)
        assertEquals("你好，世界。", parsed)
        assertNull(WebPageTranslator.parseGoogleResponseJson(""))
    }

    @Test
    fun chunkTexts_respectsItemAndCharacterLimits() {
        val inputs = listOf("aaaaa", "bbbbb", "ccccc", "dddddddddd")
        val chunksByChars = WebPageTranslator.chunkTexts(inputs, maxItems = 10, maxChars = 11)
        assertEquals(listOf(listOf("aaaaa", "bbbbb"), listOf("ccccc"), listOf("dddddddddd")), chunksByChars)

        val chunksByCount = WebPageTranslator.chunkTexts(listOf("a", "b", "c", "d", "e"), maxItems = 2, maxChars = 100)
        assertEquals(listOf(listOf("a", "b"), listOf("c", "d"), listOf("e")), chunksByCount)
    }

    @Test
    fun chunkTextsForGoogleGet_boundsUrlEncodedCjkLength() {
        val cjkParagraph = "测试中文网页分段翻译长度限制。".repeat(8) // ~120 chars -> > 1000 URL-encoded chars
        val chunks = WebPageTranslator.chunkTextsForGoogleGet(
            texts = listOf(cjkParagraph, cjkParagraph, cjkParagraph),
            maxEncodedChars = 1500,
            maxItems = 8,
        )
        assertEquals(3, chunks.size)
        chunks.forEach { sub ->
            assertEquals(1, sub.size)
            assertTrue(WebPageTranslator.urlEncodedLength(sub[0]) <= 1500)
        }
    }

    @Test
    fun shouldSkipTranslation_skipsSymbolsNumbersAndUrls() {
        assertTrue(WebPageTranslator.shouldSkipTranslation(""))
        assertTrue(WebPageTranslator.shouldSkipTranslation("A"))
        assertTrue(WebPageTranslator.shouldSkipTranslation("12,345.67"))
        assertTrue(WebPageTranslator.shouldSkipTranslation("--- / •"))
        assertTrue(WebPageTranslator.shouldSkipTranslation("https://example.com/news"))
        assertFalse(WebPageTranslator.shouldSkipTranslation("Breaking News"))
        assertFalse(WebPageTranslator.shouldSkipTranslation("最新記事"))
    }
}
