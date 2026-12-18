package com.zweb.browser.browser

import java.nio.charset.Charset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalTxtReaderEngineTest {

    @Test
    fun `detectCharset handles UTF-8, UTF-8 BOM, UTF-16LE BOM, and GB18030`() {
        val utf8Bytes = "第一行测试中文\n第二行Hello".toByteArray(Charsets.UTF_8)
        assertEquals(Charsets.UTF_8, LocalTxtReaderEngine.detectCharset(utf8Bytes))

        val bomUtf8 = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + utf8Bytes
        val (decodedBom, csBom) = LocalTxtReaderEngine.decodeText(bomUtf8)
        assertEquals("UTF-8", csBom)
        assertEquals("第一行测试中文\n第二行Hello", decodedBom)

        val utf16Le = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "你好TXT".toByteArray(Charsets.UTF_16LE)
        val (decoded16, cs16) = LocalTxtReaderEngine.decodeText(utf16Le)
        assertEquals("UTF-16LE", cs16)
        assertEquals("你好TXT", decoded16)

        val gbk = Charset.forName("GB18030")
        val gbkBytes = "这是一个GBK编码的本地小说测试章节".toByteArray(gbk)
        val (decodedGbk, csGbk) = LocalTxtReaderEngine.decodeText(gbkBytes)
        assertEquals("GB18030", csGbk)
        assertEquals("这是一个GBK编码的本地小说测试章节", decodedGbk)

        val tinyGbk = "中".toByteArray(gbk)
        val (decodedTiny, csTiny) = LocalTxtReaderEngine.decodeText(tinyGbk)
        assertEquals("GB18030", csTiny)
        assertEquals("中", decodedTiny)
    }

    @Test
    fun `parseBook splits prologue, Chinese chapters, English chapters, and epilogue`() {
        val sample = """
            故事开始之前的一段简介文字，用来验证序言保留逻辑是否正常生效。

            第一章 初入江湖
            风吹过山谷。
            少年走上石阶。

            第二章 剑影重重
            夜色沉沉，灯火未熄。

            Chapter 3 Awakening
            Light broke over the horizon.

            番外 后记
            多年以后重逢。
        """.trimIndent()

        val book = LocalTxtReaderEngine.parseBook(
            bookKey = "demo|1",
            rawTitle = "测试小说.txt",
            bytes = sample.toByteArray(Charsets.UTF_8),
        )
        assertEquals("测试小说", book.title)
        assertEquals(5, book.chapters.size)
        assertEquals("序言 / 开头", book.chapters[0].title)
        assertEquals("第一章 初入江湖", book.chapters[1].title)
        assertEquals("第二章 剑影重重", book.chapters[2].title)
        assertEquals("Chapter 3 Awakening", book.chapters[3].title)
        assertEquals("番外 后记", book.chapters[4].title)

        val ch1Blocks = LocalTxtReaderEngine.buildBlocksForChapter(book, 1)
        assertEquals(listOf("风吹过山谷。", "少年走上石阶。"), ch1Blocks.map { it.text })
    }

    @Test
    fun `large txt without headings chunks cleanly`() {
        val line = "这是一段没有章节标题的长文本内容，用来验证自动分节。"
        val bigText = buildString {
            repeat(900) {
                append(line).append('\n')
            }
        }
        val chapters = LocalTxtReaderEngine.parseChapters(bigText, "无章节长文")
        assertTrue(chapters.size >= 2)
        assertEquals("第 1 节", chapters.first().title)
    }

    @Test
    fun `searchTxtBook locates matches accurately across chapters`() {
        val sample = """
            第一章 起风了
            这里出现了一次 Kino 关键词。
            无关紧要的段落。

            第二章 落雪了
            第一行普通内容。
            另一段提到 kino 与 KINO 的内容。
        """.trimIndent()
        val book = LocalTxtReaderEngine.parseBook(
            bookKey = "search|1",
            rawTitle = "search.txt",
            bytes = sample.toByteArray(Charsets.UTF_8),
        )

        val hits = LocalTxtReaderEngine.searchTxtBook(book, "kino")
        assertEquals(3, hits.size)
        assertEquals(0, hits[0].chapterIndex)
        assertEquals(0, hits[0].blockIndex)
        assertEquals(1, hits[1].chapterIndex)
        assertEquals(1, hits[1].blockIndex)
        assertEquals(1, hits[2].chapterIndex)
        assertEquals(1, hits[2].blockIndex)
        assertTrue(hits[2].startInBlock > hits[1].startInBlock)
    }

    @Test
    fun `parseChapters deduplicates repeated headings and skips leading TOC list`() {
        val sample = """
            第1章 山边小村
            第2章 青牛镇
            第3章 七玄门

            第1章 山边小村

            第1章 山边小村
            二愣子睁大着双眼，直直望着茅草和烂泥糊成的黑屋顶。

            第2章 青牛镇
            第2章 青牛镇
            清晨的山雾缓缓散去。

            第3章 七玄门
            山门巍峨矗立在云端之上。
        """.trimIndent()

        val book = LocalTxtReaderEngine.parseBook(
            bookKey = "dedup|1",
            rawTitle = "凡人修仙传.txt",
            bytes = sample.toByteArray(Charsets.UTF_8),
        )
        assertEquals(
            listOf("第1章 山边小村", "第2章 青牛镇", "第3章 七玄门"),
            book.chapters.map { it.title },
        )
        val ch0Blocks = LocalTxtReaderEngine.buildBlocksForChapter(book, 0)
        assertEquals(
            listOf("二愣子睁大着双眼，直直望着茅草和烂泥糊成的黑屋顶。"),
            ch0Blocks.map { it.text },
        )
    }
}
