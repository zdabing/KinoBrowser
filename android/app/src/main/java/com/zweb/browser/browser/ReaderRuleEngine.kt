package com.zweb.browser.browser

import com.zweb.browser.model.ReaderBlock
import com.zweb.browser.model.ReaderReplaceRule
import com.zweb.browser.model.ReaderSiteRule
import java.net.URI
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure-Kotlin rule engine for Reader Mode:
 * - Lightweight CSS-selector site rules
 * - Content purification / text & regex replacement rules (with safety rollback)
 * - Next-chapter preload eligibility checks (incognito, SSRF, same registrable domain)
 * - Noise stripping before detached Blink DOMParser extraction
 */
object ReaderRuleEngine {

    const val MAX_REPLACE_PATTERN_LENGTH = 500
    const val DEFAULT_MAX_PRELOAD_HTML_CHARS = 512_000

    data class SiteRulePreset(
        val label: String,
        val name: String,
        val titleSelector: String,
        val contentSelector: String,
        val removeSelectors: String,
        val prevSelector: String = "",
        val nextSelector: String = "",
        val tocSelector: String = "",
    )

    data class PurifiedResult(
        val title: String,
        val blocks: List<ReaderBlock>,
        val hitCount: Int,
        val fellBackToRaw: Boolean = false,
    )

    private val HOST_SPLIT_RE = Regex("""[,\s]+""")
    private val STRIP_HTML_COMMENT_RE = Regex("""<!--[\s\S]*?-->""")
    private val STRIP_HTML_NOISE_TAGS_RE = Regex(
        """<(script|style|svg|noscript|iframe|canvas)\b[^>]*>[\s\S]*?</\1>""",
        RegexOption.IGNORE_CASE,
    )
    private val IPV4_RE = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")

    private val MULTI_LABEL_PUBLIC_SUFFIXES = setOf(
        "com.cn", "net.cn", "org.cn", "gov.cn", "edu.cn", "ac.cn",
        "co.uk", "org.uk", "ac.uk", "gov.uk",
        "co.jp", "ne.jp", "or.jp", "ac.jp", "go.jp",
        "com.tw", "org.tw", "net.tw", "edu.tw",
        "com.hk", "org.hk", "net.hk", "edu.hk",
        "com.au", "net.au", "org.au",
    )

    fun siteRulePresets(): List<SiteRulePreset> = listOf(
        SiteRulePreset(
            label = "笔趣阁系",
            name = "笔趣阁模板",
            titleSelector = ".bookname h1, h1",
            contentSelector = "#content, #chaptercontent",
            removeSelectors = ".bottem1\n.bottem2\n#content p a\nscript",
            prevSelector = ".bottem1 a:first-child, .bottem2 a:first-child",
            nextSelector = ".bottem1 a:nth-of-type(3), .bottem2 a:nth-of-type(3)",
            tocSelector = ".bottem1 a:nth-of-type(2), .bottem2 a:nth-of-type(2)",
        ),
        SiteRulePreset(
            label = "起点/阅文系",
            name = "起点/阅文模板",
            titleSelector = ".j_chapterName, h3.j_chapterName, h1",
            contentSelector = ".read-content.j_readContent, .read-content",
            removeSelectors = ".review-count\n.admire-wrap\n.j_chapterWordCut",
            prevSelector = "#j_chapterPrev, a.prev",
            nextSelector = "#j_chapterNext, a.next",
            tocSelector = "#j_catalogBtn, a.catalog",
        ),
        SiteRulePreset(
            label = "69书吧/通用书站",
            name = "通用书站模板",
            titleSelector = ".txtnav h1, h1",
            contentSelector = ".txtnav, #nr, #nr1, #BookText, .showtxt",
            removeSelectors = ".txtinfo\n.yueduad\n.bottom-ad\n.page1\n.txtad",
            prevSelector = ".page1 a:first-child, a[rel='prev']",
            nextSelector = ".page1 a:last-child, a[rel='next']",
            tocSelector = ".page1 a:nth-of-type(2)",
        ),
        SiteRulePreset(
            label = "微信公众号",
            name = "微信公众号模板",
            titleSelector = "#activity-name, h1.rich_media_title",
            contentSelector = "#js_content",
            removeSelectors = ".qr_code_pc\n#js_pc_qr_code\n.reward_area",
        ),
        SiteRulePreset(
            label = "通用博客文章",
            name = "通用博客模板",
            titleSelector = "article h1, main h1, h1",
            contentSelector = "article, .post-content, .entry-content, .markdown-body",
            removeSelectors = ".comments\n#comments\n.related-posts\n.share-buttons\n.post-tags",
        ),
    )

    fun defaultBuiltInReplaceRules(): List<ReaderReplaceRule> = listOf(
        ReaderReplaceRule(
            id = "builtin_zero_width",
            name = "清除零宽/水印控制符",
            pattern = """[\u200B-\u200F\u202A-\u202E\u2060\uFEFF]""",
            replacement = "",
            isRegex = true,
            enabled = true,
            scopeHost = "",
            applyToTitle = true,
            isBuiltIn = true,
        ),
        ReaderReplaceRule(
            id = "builtin_novel_promo_tail",
            name = "移除常见小说站尾注广告",
            pattern = """(?i)(?:请记住本书首发域名|天才一秒记住本站地址|手机版阅读网址|最新章节请访问|本章未完[，,、\s]*(?:请点击下一页继续阅读|点击下一页继续阅读)|请大家搜索[（(][^）)]{1,20}[）)]看最全|关注微信公众号|求月票[！!，,]*求推荐票).*$""",
            replacement = "",
            isRegex = true,
            enabled = true,
            scopeHost = "",
            applyToTitle = false,
            isBuiltIn = true,
        ),
        ReaderReplaceRule(
            id = "builtin_bracket_cta",
            name = "移除括号内催更/群号/弹窗提示",
            pattern = """[（(\[【](?:本章未完|未完待续|求推荐|求月票|求收藏|求订阅|ps[:：]?求|书友群[:：\s]*\d{5,}|广告|无弹窗)[^）)\]】]{0,60}[）)\]】]""",
            replacement = "",
            isRegex = true,
            enabled = true,
            scopeHost = "",
            applyToTitle = false,
            isBuiltIn = true,
        ),
        ReaderReplaceRule(
            id = "builtin_inline_urls",
            name = "移除正文内嵌网址链接",
            pattern = """(?i)(?:https?://|www\.)[a-z0-9\-]+(?:\.[a-z0-9\-]+)+(?:/[^\s，。！？）】》]*)?""",
            replacement = "",
            isRegex = true,
            enabled = false,
            scopeHost = "",
            applyToTitle = false,
            isBuiltIn = true,
        ),
        ReaderReplaceRule(
            id = "builtin_leading_spaces",
            name = "移除段首多余空白字符",
            pattern = """^[ \t\u3000]+""",
            replacement = "",
            isRegex = true,
            enabled = false,
            scopeHost = "",
            applyToTitle = false,
            isBuiltIn = true,
        ),
    )

    fun mergeBuiltInReplaceRules(stored: List<ReaderReplaceRule>): List<ReaderReplaceRule> {
        val defaults = defaultBuiltInReplaceRules()
        if (stored.isEmpty()) return defaults
        val existingIds = stored.mapTo(HashSet(stored.size)) { it.id }
        val missing = defaults.filter { it.id !in existingIds }
        return if (missing.isEmpty()) stored else stored + missing
    }

    fun extractHost(urlOrHost: String): String {
        val trimmed = urlOrHost.trim()
        if (trimmed.isEmpty()) return ""
        val candidate = if (trimmed.contains("://")) trimmed else "http://$trimmed"
        val host = runCatching { URI(candidate).host.orEmpty() }.getOrDefault("")
            .ifBlank {
                trimmed
                    .substringAfter("://", trimmed)
                    .substringBefore('/')
                    .substringBefore('?')
                    .substringBefore('#')
                    .substringBefore(':')
            }
        return host.trim().trimEnd('.').lowercase(Locale.US)
    }

    private fun hostTokens(pattern: String): List<String> =
        pattern.split(HOST_SPLIT_RE)
            .map { it.trim().lowercase(Locale.US).trimEnd('.') }
            .filter { it.isNotEmpty() }

    private fun singleHostMatches(token: String, host: String): Boolean {
        if (token.isEmpty() || host.isEmpty()) return false
        if (token == "*") return true
        val cleaned = if (token.startsWith("*.")) {
            token.removePrefix("*.")
        } else if (token.contains("://")) {
            extractHost(token)
        } else {
            token.substringBefore('/').substringBefore(':')
        }.trimEnd('.')
        if (cleaned.isEmpty()) return false
        return host == cleaned || host.endsWith(".$cleaned")
    }

    fun matchesHostPattern(pattern: String, urlOrHost: String): Boolean {
        if (pattern.isBlank()) return false
        val host = extractHost(urlOrHost)
        if (host.isEmpty()) return false
        return hostTokens(pattern).any { singleHostMatches(it, host) }
    }

    private fun hasAnySelector(rule: ReaderSiteRule): Boolean =
        rule.titleSelector.isNotBlank() ||
            rule.contentSelector.isNotBlank() ||
            rule.removeSelectors.isNotBlank() ||
            rule.prevSelector.isNotBlank() ||
            rule.nextSelector.isNotBlank() ||
            rule.tocSelector.isNotBlank()

    fun findMatchingSiteRule(rules: List<ReaderSiteRule>, url: String): ReaderSiteRule? {
        val host = extractHost(url)
        if (host.isEmpty()) return null
        var bestRule: ReaderSiteRule? = null
        var bestScore = -1
        for (rule in rules) {
            if (!rule.enabled || rule.hostPattern.isBlank() || !hasAnySelector(rule)) continue
            val matchedLen = hostTokens(rule.hostPattern)
                .filter { singleHostMatches(it, host) }
                .maxOfOrNull { it.removePrefix("*.").length }
                ?: continue
            val score = matchedLen * 10 + (if (!rule.isBuiltIn) 1 else 0)
            if (score > bestScore) {
                bestScore = score
                bestRule = rule
            }
        }
        return bestRule
    }

    fun ruleSignature(rule: ReaderSiteRule?): String {
        if (rule == null) return "none"
        return buildString {
            append(rule.id).append('|')
            append(rule.enabled).append('|')
            append(rule.titleSelector.trim()).append('|')
            append(rule.contentSelector.trim()).append('|')
            append(rule.removeSelectors.trim()).append('|')
            append(rule.prevSelector.trim()).append('|')
            append(rule.nextSelector.trim()).append('|')
            append(rule.tocSelector.trim())
        }.hashCode().toString(16)
    }

    fun toExtractorRuleJson(rule: ReaderSiteRule?): String {
        if (rule == null) return "null"
        val removeArr = JSONArray()
        rule.removeSelectors.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .forEach { removeArr.put(it) }
        return JSONObject().apply {
            put("name", rule.name.trim())
            put("titleSelector", rule.titleSelector.trim())
            put("contentSelector", rule.contentSelector.trim())
            put("removeSelectors", removeArr)
            put("prevSelector", rule.prevSelector.trim())
            put("nextSelector", rule.nextSelector.trim())
            put("tocSelector", rule.tocSelector.trim())
        }.toString()
    }

    private data class CompiledReplaceRule(
        val literal: String?,
        val regex: Regex?,
        val replacement: String,
        val applyToTitle: Boolean,
    )

    fun validateReplaceRule(pattern: String, isRegex: Boolean): String? {
        if (pattern.isBlank()) return "匹配规则不能为空"
        if (pattern.length > MAX_REPLACE_PATTERN_LENGTH) {
            return "匹配规则长度不能超过 $MAX_REPLACE_PATTERN_LENGTH 个字符"
        }
        if (isRegex) {
            val err = runCatching { Regex(pattern) }.exceptionOrNull()
            if (err != null) {
                return "正则表达式无效：${err.message?.lineSequence()?.firstOrNull().orEmpty().take(60)}"
            }
        }
        return null
    }

    fun purifyArticle(
        title: String,
        blocks: List<ReaderBlock>,
        sourceUrl: String,
        rules: List<ReaderReplaceRule>,
    ): PurifiedResult {
        if (rules.isEmpty() || (title.isEmpty() && blocks.isEmpty())) {
            return PurifiedResult(title = title, blocks = blocks, hitCount = 0)
        }
        val compiled = ArrayList<CompiledReplaceRule>()
        for (rule in rules) {
            if (!rule.enabled) continue
            if (rule.pattern.isBlank() || rule.pattern.length > MAX_REPLACE_PATTERN_LENGTH) continue
            if (rule.scopeHost.isNotBlank() && !matchesHostPattern(rule.scopeHost, sourceUrl)) continue
            if (rule.isRegex) {
                val rx = runCatching { Regex(rule.pattern) }.getOrNull() ?: continue
                compiled.add(CompiledReplaceRule(null, rx, rule.replacement, rule.applyToTitle))
            } else {
                compiled.add(CompiledReplaceRule(rule.pattern, null, rule.replacement, rule.applyToTitle))
            }
        }
        if (compiled.isEmpty()) {
            return PurifiedResult(title = title, blocks = blocks, hitCount = 0)
        }

        var hits = 0

        fun applyRules(input: String, isTitle: Boolean): String {
            var cur = input
            for (c in compiled) {
                if (isTitle && !c.applyToTitle) continue
                val next = if (c.regex != null) {
                    runCatching { c.regex.replace(cur, c.replacement) }.getOrDefault(cur)
                } else {
                    val lit = c.literal ?: continue
                    if (cur.contains(lit)) cur.replace(lit, c.replacement) else cur
                }
                if (next != cur) {
                    hits++
                    cur = next
                }
            }
            return cur
        }

        val purifiedTitle = applyRules(title, isTitle = true).trim().ifBlank { title }
        val hadContent = blocks.any { it.type == "img" || it.text.isNotBlank() }
        val purifiedBlocks = ArrayList<ReaderBlock>(blocks.size)

        for (block in blocks) {
            if (block.type == "img" || block.type == "code") {
                purifiedBlocks.add(block)
                continue
            }
            val updated = applyRules(block.text, isTitle = false).trim()
            if (updated.isNotEmpty()) {
                purifiedBlocks.add(if (updated == block.text) block else block.copy(text = updated))
            }
        }

        if (hadContent && purifiedBlocks.isEmpty()) {
            return PurifiedResult(title = title, blocks = blocks, hitCount = 0, fellBackToRaw = true)
        }
        return PurifiedResult(title = purifiedTitle, blocks = purifiedBlocks, hitCount = hits)
    }

    private fun isHttpUrl(url: String): Boolean =
        url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)

    private fun isPrivateOrLoopbackHost(host: String): Boolean {
        val h = host.trim().trim('[', ']').lowercase(Locale.US)
        if (h.isEmpty()) return true
        if (h == "localhost" || h.endsWith(".localhost") || h == "::1") return true
        if (h.startsWith("fc") || h.startsWith("fd") || h.startsWith("fe80:")) return true
        val m = IPV4_RE.matchEntire(h) ?: return false
        val a = m.groupValues[1].toIntOrNull() ?: return true
        val b = m.groupValues[2].toIntOrNull() ?: return true
        return a == 127 ||
            a == 10 ||
            a == 0 ||
            (a == 192 && b == 168) ||
            (a == 172 && b in 16..31) ||
            (a == 169 && b == 254)
    }

    private fun registrableDomain(host: String): String {
        val clean = host.trim().trimEnd('.').lowercase(Locale.US)
        val labels = clean.split('.').filter { it.isNotEmpty() }
        if (labels.size <= 2) return clean
        val lastTwo = "${labels[labels.size - 2]}.${labels[labels.size - 1]}"
        return if (lastTwo in MULTI_LABEL_PUBLIC_SUFFIXES && labels.size >= 3) {
            "${labels[labels.size - 3]}.$lastTwo"
        } else {
            lastTwo
        }
    }

    fun shouldPreloadNextChapter(
        currentUrl: String,
        nextUrl: String,
        isIncognito: Boolean,
    ): Boolean {
        if (isIncognito) return false
        val cur = currentUrl.trim()
        val nxt = nextUrl.trim()
        if (!isHttpUrl(cur) || !isHttpUrl(nxt)) return false
        if (WebTocParser.normalizeChapterUrl(cur) == WebTocParser.normalizeChapterUrl(nxt)) return false
        val curHost = extractHost(cur)
        val nextHost = extractHost(nxt)
        if (curHost.isEmpty() || nextHost.isEmpty()) return false
        if (isPrivateOrLoopbackHost(nextHost) && curHost != nextHost) return false
        if (curHost == nextHost) return true
        return registrableDomain(curHost) == registrableDomain(nextHost)
    }

    fun stripHtmlNoiseForDomParser(
        html: String,
        maxChars: Int = DEFAULT_MAX_PRELOAD_HTML_CHARS,
    ): String {
        if (html.isEmpty()) return ""
        val noComments = STRIP_HTML_COMMENT_RE.replace(html, "")
        val stripped = STRIP_HTML_NOISE_TAGS_RE.replace(noComments, "")
        return if (stripped.length > maxChars) stripped.substring(0, maxChars) else stripped
    }
}
