package com.zweb.browser.browser

import org.junit.Assert.assertEquals
import org.junit.Test

class WebTocParserTest {

    @Test
    fun `parseChapterLinks extracts ascending chapter list, handles latest preview duplicates, and matches current URL`() {
        val html = """
            <html>
            <body>
              <header><a href="/">首页</a><a href="/shelf">书架</a></header>
              <nav><a href="/login">登录</a></nav>
              <div class="latest">
                <a href="/book/100/99.html">第3章 七玄门 &amp; 试炼</a>
              </div>
              <div id="list">
                <dl>
                  <dd><a href="/book/100/1.html">第1章 山边小村</a></dd>
                  <dd><a href="2.html">第2章 青牛镇</a></dd>
                  <dd><a href="/book/100/99.html">第3章 七玄门 &amp; 试炼</a></dd>
                  <dd><a href="/book/100/100.html">第4章 墨大夫</a></dd>
                </dl>
              </div>
              <footer><a href="/about">关于我们</a></footer>
            </body>
            </html>
        """.trimIndent()

        val (items, curIdx) = WebTocParser.parseChapterLinks(
            html = html,
            tocBaseUrl = "https://novel.example.org/book/100/",
            currentChapterUrl = "https://novel.example.org/book/100/2.html",
        )

        assertEquals(
            listOf("第1章 山边小村", "第2章 青牛镇", "第3章 七玄门 & 试炼", "第4章 墨大夫"),
            items.map { it.title },
        )
        assertEquals(
            listOf(
                "https://novel.example.org/book/100/1.html",
                "https://novel.example.org/book/100/2.html",
                "https://novel.example.org/book/100/99.html",
                "https://novel.example.org/book/100/100.html",
            ),
            items.map { it.url },
        )
        assertEquals(1, curIdx)
    }

    @Test
    fun `parseChapterLinks prioritizes same-directory chapters over sidebar links from other books`() {
        val html = """
            <html>
            <body>
              <aside class="hot">
                <a href="/book/200/1.html">第1章 隔壁热门小说一</a>
                <a href="/book/200/2.html">第2章 隔壁热门小说二</a>
              </aside>
              <div id="list">
                <a href="/book/100/1.html">第1章 山边小村</a>
                <a href="/book/100/2.html">第2章 青牛镇</a>
                <a href="/book/100/3.html">第3章 七玄门</a>
              </div>
            </body>
            </html>
        """.trimIndent()

        val (items, _) = WebTocParser.parseChapterLinks(
            html = html,
            tocBaseUrl = "https://novel.example.org/book/100/",
            currentChapterUrl = "https://novel.example.org/book/100/2.html",
        )

        assertEquals(
            listOf("第1章 山边小村", "第2章 青牛镇", "第3章 七玄门"),
            items.map { it.title },
        )
    }
}
