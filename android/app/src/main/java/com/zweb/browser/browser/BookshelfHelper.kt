package com.zweb.browser.browser

import com.zweb.browser.model.BookSourceType
import com.zweb.browser.model.BookshelfItem
import java.net.URI
import java.util.Locale

/**
 * Pure-Kotlin helpers for bookshelf identity keys, web-novel matching, sorting, and display labels.
 */
object BookshelfHelper {

    fun computeWebBookKey(tocUrl: String, chapterUrl: String): String {
        val cleanToc = WebTocParser.normalizeChapterUrl(tocUrl)
        if (cleanToc.isNotEmpty()) {
            return "web_toc:$cleanToc"
        }
        val trimmed = chapterUrl.trim()
        if (trimmed.isNotEmpty()) {
            val dirKey = runCatching {
                val uri = URI(trimmed)
                val host = uri.host?.lowercase(Locale.US).orEmpty().removePrefix("www.")
                val path = uri.path.orEmpty()
                val slash = path.lastIndexOf('/')
                if (host.isNotEmpty() && slash > 0) {
                    "$host${path.substring(0, slash + 1)}".lowercase(Locale.US)
                } else {
                    ""
                }
            }.getOrDefault("")
            if (dirKey.isNotEmpty()) {
                return "web_dir:$dirKey"
            }
        }
        return "web_url:${WebTocParser.normalizeChapterUrl(chapterUrl)}"
    }

    fun findMatchingWebBook(
        shelf: List<BookshelfItem>,
        tocUrl: String,
        chapterUrl: String,
    ): BookshelfItem? {
        val webItems = shelf.filter { it.sourceType == BookSourceType.WEB_NOVEL }
        if (webItems.isEmpty()) return null
        val tocNorm = WebTocParser.normalizeChapterUrl(tocUrl)
        val chapterNorm = WebTocParser.normalizeChapterUrl(chapterUrl)
        val computedKey = computeWebBookKey(tocUrl, chapterUrl)
        if (tocNorm.isNotEmpty()) {
            webItems.firstOrNull {
                WebTocParser.normalizeChapterUrl(it.webTocUrl) == tocNorm
            }?.let { return it }
        }
        webItems.firstOrNull { it.bookKey == computedKey }?.let { return it }
        if (chapterNorm.isNotEmpty()) {
            webItems.firstOrNull {
                WebTocParser.normalizeChapterUrl(it.webChapterUrl) == chapterNorm
            }?.let { return it }
        }
        return null
    }

    fun sortBookshelf(items: List<BookshelfItem>): List<BookshelfItem> =
        items.sortedWith(
            compareByDescending<BookshelfItem> { it.pinned }
                .thenByDescending { it.lastReadAtMs }
                .thenByDescending { it.addedAtMs },
        )

    fun upsertAndSort(
        current: List<BookshelfItem>,
        incoming: BookshelfItem,
    ): List<BookshelfItem> {
        val existingIdx = current.indexOfFirst {
            it.id == incoming.id || (incoming.bookKey.isNotBlank() && it.bookKey == incoming.bookKey)
        }
        val next = if (existingIdx >= 0) {
            val prev = current[existingIdx]
            current.toMutableList().apply {
                this[existingIdx] = incoming.copy(
                    id = prev.id,
                    pinned = prev.pinned,
                    addedAtMs = prev.addedAtMs,
                )
            }
        } else {
            listOf(incoming) + current
        }
        return sortBookshelf(next)
    }

    fun formatRelativeReadTime(lastReadAtMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        val diff = (nowMs - lastReadAtMs).coerceAtLeast(0L)
        return when {
            diff < 60_000L -> "刚刚"
            diff < 3_600_000L -> "${diff / 60_000L} 分钟前"
            diff < 86_400_000L -> "${diff / 3_600_000L} 小时前"
            diff < 172_800_000L -> "昨天"
            diff < 2_592_000_000L -> "${diff / 86_400_000L} 天前"
            else -> "较早"
        }
    }

    fun formatFileSize(bytes: Long): String = when {
        bytes <= 0L -> ""
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    }
}
