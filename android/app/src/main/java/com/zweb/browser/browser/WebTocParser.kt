package com.zweb.browser.browser

import com.zweb.browser.model.ReaderChapterItem
import java.net.URI
import java.util.Locale

/**
 * Extracts ordered chapter links from a web novel's table-of-contents HTML page
 * so Reader Mode can display a native TOC drawer and jump directly between chapters.
 */
object WebTocParser {
    private val STRIP_NOISE_RE = Regex(
        """<(script|style|noscript|svg|nav|header|footer)\b[^>]*>[\s\S]*?</\1>""",
        RegexOption.IGNORE_CASE,
    )
    private val ANCHOR_RE = Regex(
        """<a\b[^>]*\bhref\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))[^>]*>([\s\S]*?)</a>""",
        RegexOption.IGNORE_CASE,
    )
    private val TAG_RE = Regex("""<[^>]+>""")
    private val WHITESPACE_RE = Regex("""\s+""")
    private val CHAPTER_TITLE_HINT_RE = Regex(
        """^(?:正文\s*)?(?:""" +
            """第[0-9零一二三四五六七八九十百千万两〇]+[章节回卷集部篇]|""" +
            """(?:Chapter|Part|Section)\s+[0-9IVXLCM]+|""" +
            """[0-9]{1,5}[.\-、\s]+\S+|""" +
            """(?:序章|序言|楔子|引子|尾声|终章|后记|番外)""" +
            """)""",
        RegexOption.IGNORE_CASE,
    )
    private val NON_CHAPTER_TITLE_RE = Regex(
        """^(?:首页|网站首页|返回首页|书架|我的书架|加入书架|投推荐票|推荐|收藏|登录|注册|忘记密码|搜索|排行榜?|书库|分类|完本|全部|历史|阅读记录|评论|吐槽|举报|上一页|下一页|上页|下页|上一章|下一章|首页|尾页|末页|手机版|电脑版|关于我们|联系我们|免责声明)$""",
        RegexOption.IGNORE_CASE,
    )

    private data class RawAnchor(
        val url: String,
        val title: String,
        val looksLikeChapter: Boolean,
        val sameHostAndPrefix: Boolean,
    )

    fun parseChapterLinks(
        html: String,
        tocBaseUrl: String,
        currentChapterUrl: String = "",
    ): Pair<List<ReaderChapterItem>, Int> {
        if (html.isBlank() || tocBaseUrl.isBlank()) return emptyList<ReaderChapterItem>() to 0
        val baseUri = runCatching { URI(tocBaseUrl) }.getOrNull() ?: return emptyList<ReaderChapterItem>() to 0
        val baseHost = baseUri.host?.lowercase(Locale.US).orEmpty()
        val currentPrefix = directoryPrefix(currentChapterUrl)
        val currentNorm = normalizeChapterUrl(currentChapterUrl)
        val tocNorm = normalizeChapterUrl(tocBaseUrl)

        val cleanedHtml = STRIP_NOISE_RE.replace(html, " ")
        val rawList = mutableListOf<RawAnchor>()

        ANCHOR_RE.findAll(cleanedHtml).forEach { match ->
            val rawHref = (match.groupValues[1].ifEmpty { match.groupValues[2] }.ifEmpty { match.groupValues[3] }).trim()
            if (rawHref.isEmpty() ||
                rawHref.startsWith('#') ||
                rawHref.startsWith("javascript:", ignoreCase = true) ||
                rawHref.startsWith("mailto:", ignoreCase = true)
            ) {
                return@forEach
            }
            val rawInner = TAG_RE.replace(match.groupValues[4], " ")
            val title = decodeEntities(rawInner).replace(WHITESPACE_RE, " ").trim()
            if (title.isEmpty() || title.length > 60 || NON_CHAPTER_TITLE_RE.matches(title)) return@forEach

            val resolvedUri = runCatching { baseUri.resolve(rawHref) }.getOrNull() ?: return@forEach
            val scheme = resolvedUri.scheme?.lowercase(Locale.US).orEmpty()
            if (scheme != "http" && scheme != "https") return@forEach
            val resolvedHost = resolvedUri.host?.lowercase(Locale.US).orEmpty()
            if (baseHost.isNotEmpty() && resolvedHost != baseHost) return@forEach

            val absUrl = resolvedUri.toString().substringBefore('#')
            val normUrl = normalizeChapterUrl(absUrl)
            if (normUrl == tocNorm) return@forEach

            val looksLikeChapter = CHAPTER_TITLE_HINT_RE.containsMatchIn(title)
            val samePrefix = currentPrefix.isNotEmpty() && directoryPrefix(absUrl) == currentPrefix
            rawList.add(
                RawAnchor(
                    url = absUrl,
                    title = title,
                    looksLikeChapter = looksLikeChapter,
                    sameHostAndPrefix = samePrefix,
                )
            )
        }

        if (rawList.isEmpty()) return emptyList<ReaderChapterItem>() to 0

        val chapterHits = rawList.filter { it.looksLikeChapter }
        val samePrefixChapterHits = chapterHits.filter { it.sameHostAndPrefix }
        val samePrefixHits = rawList.filter { it.sameHostAndPrefix }
        val filtered = when {
            samePrefixChapterHits.size >= 3 -> samePrefixChapterHits
            chapterHits.size >= 3 -> chapterHits
            samePrefixHits.size >= 5 -> samePrefixHits
            else -> rawList.filter { item ->
                item.looksLikeChapter || item.sameHostAndPrefix || item.title.length >= 3
            }
        }
        if (filtered.isEmpty()) return emptyList<ReaderChapterItem>() to 0

        // Novel TOC pages often place "Latest 12 chapters" at the top, followed by the full ascending list.
        // Keeping the last occurrence of duplicate URLs preserves ascending chapter order.
        val lastIndexByUrl = HashMap<String, Int>(filtered.size)
        filtered.forEachIndexed { idx, item ->
            lastIndexByUrl[normalizeChapterUrl(item.url)] = idx
        }
        val deduped = ArrayList<RawAnchor>(lastIndexByUrl.size)
        filtered.forEachIndexed { idx, item ->
            if (lastIndexByUrl[normalizeChapterUrl(item.url)] == idx) {
                deduped.add(item)
            }
        }

        val items = deduped.mapIndexed { idx, item ->
            ReaderChapterItem(
                index = idx,
                title = item.title,
                url = item.url,
            )
        }
        val matchedIndex = if (currentNorm.isNotEmpty()) {
            items.indexOfFirst { normalizeChapterUrl(it.url) == currentNorm }.coerceAtLeast(0)
        } else {
            0
        }
        return items to matchedIndex
    }

    internal fun normalizeChapterUrl(raw: String): String {
        val trimmed = raw.trim().substringBefore('#')
        if (trimmed.isEmpty()) return ""
        return trimmed
            .replaceFirst(Regex("^https?://", RegexOption.IGNORE_CASE), "")
            .trimEnd('/')
            .lowercase(Locale.US)
    }

    private fun directoryPrefix(rawUrl: String): String {
        if (rawUrl.isBlank()) return ""
        val path = runCatching { URI(rawUrl).path.orEmpty() }.getOrDefault("")
        val slash = path.lastIndexOf('/')
        return if (slash > 0) path.substring(0, slash + 1) else ""
    }

    private fun decodeEntities(raw: String): String = raw
        .replace("&nbsp;", " ", ignoreCase = true)
        .replace("&amp;", "&", ignoreCase = true)
        .replace("&lt;", "<", ignoreCase = true)
        .replace("&gt;", ">", ignoreCase = true)
        .replace("&quot;", "\"", ignoreCase = true)
        .replace("&#39;", "'")
        .replace("&apos;", "'", ignoreCase = true)
}
