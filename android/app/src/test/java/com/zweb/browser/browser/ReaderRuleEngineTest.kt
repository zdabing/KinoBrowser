package com.zweb.browser.browser

import com.zweb.browser.model.ReaderBlock
import com.zweb.browser.model.ReaderReplaceRule
import com.zweb.browser.model.ReaderSiteRule
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderRuleEngineTest {

    @Test
    fun matchesHostPattern_handlesExactSubdomainWildcardAndMultiToken() {
        assertTrue(ReaderRuleEngine.matchesHostPattern("example.com", "https://example.com/ch/1"))
        assertTrue(ReaderRuleEngine.matchesHostPattern("example.com", "https://m.example.com/ch/1"))
        assertTrue(ReaderRuleEngine.matchesHostPattern("*.example.com", "https://sub.example.com/1"))
        assertTrue(ReaderRuleEngine.matchesHostPattern("*.example.com", "https://example.com/1"))
        assertTrue(ReaderRuleEngine.matchesHostPattern("foo.com, bar.org\n*.baz.net", "https://a.baz.net/p"))
        assertTrue(ReaderRuleEngine.matchesHostPattern("*", "https://any.site/page"))
        assertFalse(ReaderRuleEngine.matchesHostPattern("", "https://example.com"))
        assertFalse(ReaderRuleEngine.matchesHostPattern("example.com", "https://notexample.com/1"))
    }

    @Test
    fun findMatchingSiteRule_prefersMostSpecificAndSkipsDisabledOrEmpty() {
        val broad = ReaderSiteRule(
            id = "broad",
            name = "Broad",
            hostPattern = "*.example.com",
            contentSelector = "#content",
            isBuiltIn = true,
        )
        val specific = ReaderSiteRule(
            id = "specific",
            name = "Specific",
            hostPattern = "novel.example.com",
            contentSelector = ".txtnav",
        )
        val disabled = ReaderSiteRule(
            id = "disabled",
            name = "Disabled",
            hostPattern = "novel.example.com",
            contentSelector = ".dead",
            enabled = false,
        )
        val emptySelectors = ReaderSiteRule(
            id = "empty",
            name = "Empty",
            hostPattern = "novel.example.com",
        )

        val matched = ReaderRuleEngine.findMatchingSiteRule(
            listOf(broad, disabled, emptySelectors, specific),
            "https://novel.example.com/book/1.html",
        )
        assertEquals("specific", matched?.id)
        assertEquals("broad", ReaderRuleEngine.findMatchingSiteRule(listOf(broad, specific), "https://other.example.com/1")?.id)
        assertNull(ReaderRuleEngine.findMatchingSiteRule(listOf(disabled, emptySelectors), "https://novel.example.com/1"))
    }

    @Test
    fun toExtractorRuleJson_serializesNullAndMultilineRemoveSelectors() {
        assertEquals("null", ReaderRuleEngine.toExtractorRuleJson(null))
        val rule = ReaderSiteRule(
            id = "r1",
            name = "TestSite",
            hostPattern = "example.com",
            titleSelector = ".bookname h1",
            contentSelector = "#content",
            removeSelectors = "  .ad  \n\n#banner\n.tips ",
            prevSelector = "a.prev",
            nextSelector = "a.next",
            tocSelector = "a.toc",
        )
        val obj = JSONObject(ReaderRuleEngine.toExtractorRuleJson(rule))
        assertEquals("TestSite", obj.getString("name"))
        assertEquals(".bookname h1", obj.getString("titleSelector"))
        assertEquals("#content", obj.getString("contentSelector"))
        val rem = obj.getJSONArray("removeSelectors")
        assertEquals(3, rem.length())
        assertEquals(".ad", rem.getString(0))
        assertEquals("#banner", rem.getString(1))
        assertEquals(".tips", rem.getString(2))
    }

    @Test
    fun purifyArticle_appliesLiteralRegexScopeTitleAndSkipsImgAndCode() {
        val rules = listOf(
            ReaderReplaceRule(id = "lit", name = "Literal", pattern = "水印字", replacement = "", isRegex = false),
            ReaderReplaceRule(id = "rx", name = "Regex", pattern = """第\d+广告""", replacement = "", isRegex = true),
            ReaderReplaceRule(id = "bad", name = "InvalidRegex", pattern = """[unclosed""", replacement = "", isRegex = true),
            ReaderReplaceRule(id = "scope_other", name = "Other", pattern = "保留词", replacement = "X", scopeHost = "other.com"),
            ReaderReplaceRule(id = "title_rule", name = "Title", pattern = " - 盗版站", replacement = "", applyToTitle = true),
        )
        val blocks = listOf(
            ReaderBlock(type = "p", text = "正文含水印字与第3广告以及保留词。"),
            ReaderBlock(type = "p", text = "水印字"), // becomes empty and should be dropped
            ReaderBlock(type = "code", text = "val x = \"水印字\""),
            ReaderBlock(type = "img", text = "水印字", src = "https://example.com/a.jpg"),
        )
        val res = ReaderRuleEngine.purifyArticle(
            title = "第一章 - 盗版站",
            blocks = blocks,
            sourceUrl = "https://example.com/ch1",
            rules = rules,
        )
        assertFalse(res.fellBackToRaw)
        assertEquals("第一章", res.title)
        assertEquals(3, res.blocks.size)
        assertEquals("正文含与以及保留词。", res.blocks[0].text)
        assertEquals("val x = \"水印字\"", res.blocks[1].text)
        assertEquals("img", res.blocks[2].type)
        assertTrue(res.hitCount >= 4)
    }

    @Test
    fun purifyArticle_builtInRulesStripZeroWidthAndNovelPromos() {
        val builtIns = ReaderRuleEngine.defaultBuiltInReplaceRules()
        val blocks = listOf(
            ReaderBlock(type = "p", text = "他\u200B缓步走入大殿。"),
            ReaderBlock(type = "p", text = "请记住本书首发域名：https://example.org 最新章节请访问。"),
            ReaderBlock(type = "p", text = "剑光骤然亮起（求月票，求推荐票）。"),
        )
        val res = ReaderRuleEngine.purifyArticle("第二章", blocks, "https://example.org/2", builtIns)
        assertFalse(res.fellBackToRaw)
        assertEquals(2, res.blocks.size)
        assertEquals("他缓步走入大殿。", res.blocks[0].text)
        assertEquals("剑光骤然亮起。", res.blocks[1].text)
    }

    @Test
    fun purifyArticle_fallsBackToRawWhenEverythingWouldBeRemoved() {
        val wipeAll = listOf(
            ReaderReplaceRule(id = "wipe", name = "Wipe", pattern = ".*", replacement = "", isRegex = true),
        )
        val blocks = listOf(ReaderBlock(type = "p", text = "这是仅有的一段正文。"))
        val res = ReaderRuleEngine.purifyArticle("标题", blocks, "https://example.com/1", wipeAll)
        assertTrue(res.fellBackToRaw)
        assertEquals(blocks, res.blocks)
        assertEquals(0, res.hitCount)
    }

    @Test
    fun mergeBuiltInReplaceRules_preservesUserTogglesAndAppendsNewBuiltIns() {
        val defaults = ReaderRuleEngine.defaultBuiltInReplaceRules()
        val customizedFirst = defaults.first().copy(enabled = false)
        val custom = ReaderReplaceRule(id = "custom_1", name = "Custom", pattern = "foo")
        val merged = ReaderRuleEngine.mergeBuiltInReplaceRules(listOf(customizedFirst, custom))
        assertEquals(defaults.size + 1, merged.size)
        assertFalse(merged.first { it.id == customizedFirst.id }.enabled)
        assertTrue(merged.any { it.id == "custom_1" })
        assertTrue(merged.any { it.id == defaults.last().id })
    }

    @Test
    fun validateReplaceRule_checksBlankLengthAndRegexSyntax() {
        assertNotNull(ReaderRuleEngine.validateReplaceRule("   ", false))
        assertNotNull(ReaderRuleEngine.validateReplaceRule("a".repeat(ReaderRuleEngine.MAX_REPLACE_PATTERN_LENGTH + 1), false))
        assertNotNull(ReaderRuleEngine.validateReplaceRule("[invalid", true))
        assertNull(ReaderRuleEngine.validateReplaceRule("[invalid", false))
        assertNull(ReaderRuleEngine.validateReplaceRule("""第\d+章""", true))
    }

    @Test
    fun shouldPreloadNextChapter_enforcesIncognitoDomainAndSsrfGuards() {
        assertTrue(ReaderRuleEngine.shouldPreloadNextChapter("https://m.example.com/1", "https://m.example.com/2", false))
        assertTrue(ReaderRuleEngine.shouldPreloadNextChapter("https://www.example.com/1", "https://read.example.com/2", false))
        assertTrue(ReaderRuleEngine.shouldPreloadNextChapter("https://a.example.com.cn/1", "https://b.example.com.cn/2", false))
        assertFalse(ReaderRuleEngine.shouldPreloadNextChapter("https://m.example.com/1", "https://m.example.com/2", true))
        assertFalse(ReaderRuleEngine.shouldPreloadNextChapter("https://example.com/1", "https://example.com/1#top", false))
        assertFalse(ReaderRuleEngine.shouldPreloadNextChapter("https://example.com/1", "https://ad-network.org/click", false))
        assertFalse(ReaderRuleEngine.shouldPreloadNextChapter("https://example.com/1", "http://127.0.0.1:8080/x", false))
        assertFalse(ReaderRuleEngine.shouldPreloadNextChapter("https://example.com/1", "http://192.168.1.5/x", false))
        assertFalse(ReaderRuleEngine.shouldPreloadNextChapter("https://example.com/1", "http://localhost/x", false))
        assertFalse(ReaderRuleEngine.shouldPreloadNextChapter("https://a.com.cn/1", "https://b.com.cn/2", false))
        assertFalse(ReaderRuleEngine.shouldPreloadNextChapter("https://example.com/1", "javascript:void(0)", false))
    }

    @Test
    fun stripHtmlNoiseForDomParser_removesExecutableTagsCommentsAndCapsLength() {
        val raw = "<html><head><script>alert(1)</script><style>body{}</style></head><body><!-- secret --><svg><path/></svg><noscript>nojs</noscript><p>Hello World</p></body></html>"
        val cleaned = ReaderRuleEngine.stripHtmlNoiseForDomParser(raw)
        assertFalse(cleaned.contains("alert(1)"))
        assertFalse(cleaned.contains("body{}"))
        assertFalse(cleaned.contains("secret"))
        assertFalse(cleaned.contains("<svg"))
        assertFalse(cleaned.contains("<noscript"))
        assertTrue(cleaned.contains("<p>Hello World</p>"))
        val capped = ReaderRuleEngine.stripHtmlNoiseForDomParser("a".repeat(200), maxChars = 50)
        assertEquals(50, capped.length)
    }
}
