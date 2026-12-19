package com.zweb.browser.browser

import com.zweb.browser.model.BookSourceType
import com.zweb.browser.model.BookshelfItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class BookshelfLogicTest {

    @Test
    fun computeWebBookKey_prefersTocUrlAndFallsBackToDirectoryPrefix() {
        val k1 = BookshelfHelper.computeWebBookKey(
            tocUrl = "https://www.example.com/book/123/",
            chapterUrl = "https://www.example.com/book/123/1.html",
        )
        val k2 = BookshelfHelper.computeWebBookKey(
            tocUrl = "http://www.example.com/book/123",
            chapterUrl = "https://www.example.com/book/123/99.html",
        )
        assertEquals(k1, k2)

        val dirA = BookshelfHelper.computeWebBookKey("", "https://www.example.com/novel/a/1.html")
        val dirA2 = BookshelfHelper.computeWebBookKey("", "https://example.com/novel/a/2.html")
        val dirB = BookshelfHelper.computeWebBookKey("", "https://example.com/novel/b/1.html")
        assertEquals(dirA, dirA2)
        assertNotEquals(dirA, dirB)
    }

    @Test
    fun findMatchingWebBook_matchesByTocDirectoryOrChapterUrl() {
        val book = BookshelfItem(
            id = "b1",
            bookKey = BookshelfHelper.computeWebBookKey("https://example.com/book/42/", "https://example.com/book/42/1.html"),
            title = "测试小说",
            sourceType = BookSourceType.WEB_NOVEL,
            webChapterUrl = "https://example.com/book/42/1.html",
            webTocUrl = "https://example.com/book/42/",
        )
        val local = BookshelfItem(
            id = "l1",
            bookKey = "demo.txt|100",
            title = "本地书",
            sourceType = BookSourceType.LOCAL_TXT,
        )
        assertNotNull(BookshelfHelper.findMatchingWebBook(listOf(local, book), "https://example.com/book/42", "https://example.com/book/42/5.html"))
        assertNull(BookshelfHelper.findMatchingWebBook(listOf(local, book), "https://example.com/book/99", "https://example.com/book/99/1.html"))
    }

    @Test
    fun upsertAndSort_preservesPinAndOrdersPinnedThenRecent() {
        val older = BookshelfItem(
            id = "1",
            bookKey = "k1",
            title = "老书",
            sourceType = BookSourceType.LOCAL_TXT,
            pinned = true,
            addedAtMs = 100L,
            lastReadAtMs = 100L,
        )
        val newer = BookshelfItem(
            id = "2",
            bookKey = "k2",
            title = "新书",
            sourceType = BookSourceType.LOCAL_TXT,
            pinned = false,
            addedAtMs = 200L,
            lastReadAtMs = 500L,
        )
        val updatedOlder = older.copy(id = "new_uuid_ignored", pinned = false, lastReadAtMs = 300L, currentChapterIndex = 3)
        val sorted = BookshelfHelper.upsertAndSort(listOf(newer, older), updatedOlder)
        assertEquals("1", sorted.first().id)
        assertEquals(true, sorted.first().pinned)
        assertEquals(100L, sorted.first().addedAtMs)
        assertEquals(3, sorted.first().currentChapterIndex)
    }

    @Test
    fun formatHelpers_returnReadableLabels() {
        assertEquals("刚刚", BookshelfHelper.formatRelativeReadTime(1_000L, 20_000L))
        assertEquals("5 分钟前", BookshelfHelper.formatRelativeReadTime(0L, 5 * 60_000L))
        assertEquals("昨天", BookshelfHelper.formatRelativeReadTime(0L, 30 * 3_600_000L))
        assertEquals("2.0 MB", BookshelfHelper.formatFileSize(2 * 1024L * 1024L))
        assertEquals("512 B", BookshelfHelper.formatFileSize(512L))
    }
}
