package com.zweb.browser.browser

import com.zweb.browser.model.ReaderBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderPaginatorTest {

    @Test
    fun applyFirstLineIndent_addsTwoIdeographicSpacesWithoutDoubling() {
        assertEquals("\u3000\u3000正文第一段。", ReaderPaginator.applyFirstLineIndent("正文第一段。", true))
        assertEquals("\u3000\u3000已缩进。", ReaderPaginator.applyFirstLineIndent("\u3000\u3000已缩进。", true))
        assertEquals("  两空格缩进。", ReaderPaginator.applyFirstLineIndent("  两空格缩进。", true))
        assertEquals("不缩进。", ReaderPaginator.applyFirstLineIndent("不缩进。", false))
        assertEquals("", ReaderPaginator.applyFirstLineIndent("", true))
    }

    @Test
    fun paginate_splitsLongParagraphsAndMapsBlockIndices() {
        val longPara = "这是一个用于测试分页引擎的中文段落，包含 English words 和足够多的文字以触发自动跨页切分。".repeat(12)
        val blocks = listOf(
            ReaderBlock(type = "p", text = "第一章 开篇简短介绍。"),
            ReaderBlock(type = "img", src = "https://example.com/cover.jpg", text = "插图说明"),
            ReaderBlock(type = "p", text = longPara),
            ReaderBlock(type = "h2", text = "小结"),
            ReaderBlock(type = "p", text = "结尾段落。"),
        )

        val pages = ReaderPaginator.paginate(
            headerTitle = "第一章 开篇",
            metaLine = "测试书籍",
            blocks = blocks,
            contentWidthPx = 420f,
            contentHeightPx = 560f,
            fontSizePx = 24f,
            lineHeightRatio = 1.75f,
            paragraphSpacingPx = 16f,
            firstLineIndent = true,
        )

        assertTrue("Expected multiple pages, got ${pages.size}", pages.size >= 3)
        // Header stays on page 0
        assertTrue(pages[0].items.any { it.isHeader })
        // Image block stays intact as a single item
        val imgItems = pages.flatMap { it.items }.filter { it.type == "img" }
        assertEquals(1, imgItems.size)
        // Long paragraph (blockIndex = 2) splits across multiple pages with increasing startOffsetInBlock
        val paraChunks = pages.flatMap { it.items }.filter { it.blockIndex == 2 }
        assertTrue("Expected long paragraph to split across >=2 chunks", paraChunks.size >= 2)
        assertEquals(0, paraChunks.first().startOffsetInBlock)
        assertTrue(paraChunks.last().startOffsetInBlock > 0)
        // findPageIndexForBlock locates the final block accurately
        val lastBlockPage = ReaderPaginator.findPageIndexForBlock(pages, 4)
        assertTrue(lastBlockPage in 1 until pages.size)
    }

    @Test
    fun paginate_emptyBlocksStillReturnsOnePageWithHeader() {
        val pages = ReaderPaginator.paginate(
            headerTitle = "空章节",
            metaLine = "",
            blocks = emptyList(),
            contentWidthPx = 400f,
            contentHeightPx = 600f,
            fontSizePx = 20f,
            lineHeightRatio = 1.75f,
            paragraphSpacingPx = 14f,
            firstLineIndent = true,
        )
        assertEquals(1, pages.size)
        assertEquals(1, pages[0].items.size)
        assertTrue(pages[0].items[0].isHeader)
    }
}
