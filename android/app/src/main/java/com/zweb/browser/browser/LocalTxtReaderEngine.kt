package com.zweb.browser.browser

import com.zweb.browser.model.ReaderBlock
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * Pure-Kotlin local TXT parser & unified reader search engine supporting BOM + UTF-8/GB18030
 * encoding detection, automatic Chinese/English chapter segmentation, large-file chunking,
 * and cross-chapter full-text search.
 */
object LocalTxtReaderEngine {
    const val MAX_TXT_BYTES = 32 * 1024 * 1024
    private const val CHUNK_TRIGGER_CHARS = 18_000
    private const val CHUNK_TARGET_CHARS = 12_000

    data class TxtChapter(
        val index: Int,
        val title: String,
        val startOffset: Int,
        val endOffset: Int,
    )

    data class TxtBook(
        val bookKey: String,
        val title: String,
        val charsetName: String,
        val fullText: String,
        val chapters: List<TxtChapter>,
    )

    data class ReaderSearchMatch(
        val chapterIndex: Int,
        val chapterTitle: String,
        val blockIndex: Int,
        val startInBlock: Int,
        val endInBlock: Int,
        val snippet: String,
    )

    private val CHAPTER_HEADING_RE = Regex(
        """^(?:正文\s*)?(?:""" +
            """第[0-9零一二三四五六七八九十百千万两〇]+[章节回卷集部篇](?:[\s：:.\-—·、]+.*)?|""" +
            """(?:Chapter|Part|Section|Book|Vol\.?)\s+[0-9IVXLCM]+(?:[\s：:.\-—·]+.*)?|""" +
            """(?:序章|序言|前言|楔子|引子|尾声|终章|后记|番外(?:\s*[0-9一二三四五六七八九十]*)?)(?:[\s：:.\-—·]+.*)?""" +
            """)$""",
        RegexOption.IGNORE_CASE,
    )

    fun detectCharset(bytes: ByteArray): Charset {
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            return Charsets.UTF_8
        }
        if (bytes.size >= 2 &&
            bytes[0] == 0xFF.toByte() &&
            bytes[1] == 0xFE.toByte()
        ) {
            return Charsets.UTF_16LE
        }
        if (bytes.size >= 2 &&
            bytes[0] == 0xFE.toByte() &&
            bytes[1] == 0xFF.toByte()
        ) {
            return Charsets.UTF_16BE
        }

        val sampleLen = minOf(bytes.size, 64 * 1024)
        // Trim up to 3 trailing bytes in case the 64KB boundary bisects a multi-byte UTF-8 char.
        for (trim in 0..minOf(3, sampleLen)) {
            val len = sampleLen - trim
            if (len <= 0) break
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            val validUtf8 = runCatching {
                decoder.decode(ByteBuffer.wrap(bytes, 0, len))
                true
            }.getOrDefault(false)
            if (validUtf8) return Charsets.UTF_8
        }

        return runCatching { Charset.forName("GB18030") }
            .recoverCatching { Charset.forName("GBK") }
            .getOrDefault(Charsets.UTF_8)
    }

    fun decodeText(bytes: ByteArray): Pair<String, String> {
        val charset = detectCharset(bytes)
        val startOffset = when {
            bytes.size >= 3 &&
                bytes[0] == 0xEF.toByte() &&
                bytes[1] == 0xBB.toByte() &&
                bytes[2] == 0xBF.toByte() -> 3
            bytes.size >= 2 &&
                ((bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) ||
                    (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte())) -> 2
            else -> 0
        }
        val text = String(bytes, startOffset, (bytes.size - startOffset).coerceAtLeast(0), charset)
        return text to charset.name()
    }

    fun parseBook(bookKey: String, rawTitle: String, bytes: ByteArray): TxtBook {
        val (decoded, charsetName) = decodeText(bytes)
        val normalized = decoded.replace("\r\n", "\n").replace('\r', '\n')
        val cleanTitle = rawTitle
            .trim()
            .removeSuffix(".txt")
            .removeSuffix(".TXT")
            .removeSuffix(".md")
            .removeSuffix(".MD")
            .ifBlank { "本地文档" }
        val chapters = parseChapters(normalized, cleanTitle)
        return TxtBook(
            bookKey = bookKey,
            title = cleanTitle,
            charsetName = charsetName,
            fullText = normalized,
            chapters = chapters,
        )
    }

    private data class RawHeading(
        val lineStart: Int,
        val lineEnd: Int,
        val title: String,
    )

    private fun normalizeChapterTitle(raw: String): String =
        raw.lowercase().replace(Regex("""[\s\u3000:：\-—_·.、,，()（）\[\]【】]"""), "")

    private fun countNonWhitespace(text: String, start: Int, end: Int): Int {
        var count = 0
        var i = start.coerceAtLeast(0)
        val limit = end.coerceAtMost(text.length)
        while (i < limit) {
            if (!text[i].isWhitespace()) {
                count++
                if (count >= 40) return count
            }
            i++
        }
        return count
    }

    private fun isTocDump(text: String): Boolean {
        var totalLines = 0
        var headingLines = 0
        var pos = 0
        val len = text.length
        while (pos < len) {
            val nl = text.indexOf('\n', pos)
            val end = if (nl >= 0) nl else len
            val trimmed = text.substring(pos, end).trim()
            if (trimmed.isNotEmpty()) {
                totalLines++
                if (trimmed.length <= 52 && CHAPTER_HEADING_RE.matches(trimmed)) {
                    headingLines++
                }
            }
            pos = if (nl >= 0) nl + 1 else len
        }
        return totalLines >= 3 && headingLines * 2 >= totalLines
    }

    fun parseChapters(fullText: String, fallbackTitle: String): List<TxtChapter> {
        if (fullText.isBlank()) {
            return listOf(TxtChapter(index = 0, title = fallbackTitle, startOffset = 0, endOffset = fullText.length))
        }

        val rawHeadings = mutableListOf<RawHeading>()
        var lineStart = 0
        val len = fullText.length
        while (lineStart < len) {
            val nl = fullText.indexOf('\n', lineStart)
            val lineEnd = if (nl >= 0) nl else len
            val trimmed = fullText.substring(lineStart, lineEnd).trim()
            if (trimmed.isNotEmpty() && trimmed.length <= 52 && CHAPTER_HEADING_RE.matches(trimmed)) {
                rawHeadings.add(RawHeading(lineStart = lineStart, lineEnd = lineEnd, title = trimmed))
            }
            lineStart = if (nl >= 0) nl + 1 else len
        }

        val headings = mutableListOf<RawHeading>()
        for (i in rawHeadings.indices) {
            val cur = rawHeadings[i]
            val next = rawHeadings.getOrNull(i + 1)
            if (next != null) {
                val bodyNonWs = countNonWhitespace(fullText, cur.lineEnd, next.lineStart)
                if (bodyNonWs == 0) {
                    // Skip empty TOC lines or repeated heading immediately followed by another heading.
                    continue
                }
                if (bodyNonWs < 35 && normalizeChapterTitle(cur.title) == normalizeChapterTitle(next.title)) {
                    continue
                }
            }
            headings.add(cur)
        }

        if (headings.isNotEmpty()) {
            val result = mutableListOf<TxtChapter>()
            val firstStart = headings.first().lineStart
            if (firstStart > 0) {
                val prologueText = fullText.substring(0, firstStart)
                if (prologueText.trim().length > 15 && !isTocDump(prologueText)) {
                    result.add(
                        TxtChapter(
                            index = 0,
                            title = "序言 / 开头",
                            startOffset = 0,
                            endOffset = firstStart,
                        )
                    )
                }
            }
            headings.forEachIndexed { idx, item ->
                val end = if (idx + 1 < headings.size) headings[idx + 1].lineStart else len
                if (end > item.lineStart) {
                    result.add(
                        TxtChapter(
                            index = result.size,
                            title = item.title,
                            startOffset = item.lineStart,
                            endOffset = end,
                        )
                    )
                }
            }
            if (result.isNotEmpty()) return result
        }

        if (len <= CHUNK_TRIGGER_CHARS) {
            return listOf(TxtChapter(index = 0, title = fallbackTitle, startOffset = 0, endOffset = len))
        }

        val chunks = mutableListOf<TxtChapter>()
        var cursor = 0
        while (cursor < len) {
            var nextEnd = (cursor + CHUNK_TARGET_CHARS).coerceAtMost(len)
            if (nextEnd < len) {
                val nl = fullText.indexOf('\n', nextEnd)
                if (nl in nextEnd..(nextEnd + 1500)) {
                    nextEnd = nl + 1
                }
            }
            chunks.add(
                TxtChapter(
                    index = chunks.size,
                    title = "第 ${chunks.size + 1} 节",
                    startOffset = cursor,
                    endOffset = nextEnd,
                )
            )
            cursor = nextEnd
        }
        return chunks
    }

    fun buildBlocksForChapter(book: TxtBook, chapterIndex: Int): List<ReaderBlock> {
        val chapter = book.chapters.getOrNull(chapterIndex) ?: return emptyList()
        val raw = book.fullText.substring(chapter.startOffset, chapter.endOffset)
        val lines = raw.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()
        val normTitle = normalizeChapterTitle(chapter.title)
        var startIdx = 0
        while (startIdx < lines.size && normalizeChapterTitle(lines[startIdx]) == normTitle) {
            startIdx++
        }
        val out = mutableListOf<ReaderBlock>()
        for (i in startIdx until lines.size) {
            val line = lines[i]
            if (line.length <= 1200) {
                out.add(ReaderBlock(type = "p", text = line))
            } else {
                splitLongParagraph(line, out)
            }
        }
        return out
    }

    private fun splitLongParagraph(line: String, out: MutableList<ReaderBlock>) {
        var pos = 0
        val len = line.length
        while (pos < len) {
            val softEnd = (pos + 450).coerceAtMost(len)
            var splitAt = softEnd
            if (softEnd < len) {
                val searchWindowEnd = (pos + 620).coerceAtMost(len)
                var punct = -1
                for (k in softEnd until searchWindowEnd) {
                    val ch = line[k]
                    if (ch == '。' || ch == '！' || ch == '？' || ch == '.' || ch == '!' || ch == '?') {
                        punct = k + 1
                        break
                    }
                }
                if (punct > pos) splitAt = punct
            }
            val piece = line.substring(pos, splitAt).trim()
            if (piece.isNotEmpty()) {
                out.add(ReaderBlock(type = "p", text = piece))
            }
            pos = splitAt
        }
    }

    fun searchBlocks(
        blocks: List<ReaderBlock>,
        query: String,
        chapterIndex: Int = 0,
        chapterTitle: String = "",
        maxMatches: Int = 300,
    ): List<ReaderSearchMatch> {
        val needle = query.trim()
        if (needle.isEmpty() || maxMatches <= 0) return emptyList()
        val matches = mutableListOf<ReaderSearchMatch>()
        blocks.forEachIndexed { idx, block ->
            if (matches.size >= maxMatches) return@forEachIndexed
            if (block.type == "img" || block.text.isEmpty()) return@forEachIndexed
            val text = block.text
            var searchFrom = 0
            while (searchFrom < text.length && matches.size < maxMatches) {
                val hit = text.indexOf(needle, startIndex = searchFrom, ignoreCase = true)
                if (hit < 0) break
                val rawStart = hit - 22
                val rawEnd = hit + needle.length + 38
                val snipStart = rawStart.coerceAtLeast(0)
                val snipEnd = rawEnd.coerceAtMost(text.length)
                val prefixEllipsis = if (snipStart > 0) "…" else ""
                val suffixEllipsis = if (snipEnd < text.length) "…" else ""
                matches.add(
                    ReaderSearchMatch(
                        chapterIndex = chapterIndex,
                        chapterTitle = chapterTitle,
                        blockIndex = idx,
                        startInBlock = hit,
                        endInBlock = hit + needle.length,
                        snippet = prefixEllipsis + text.substring(snipStart, snipEnd) + suffixEllipsis,
                    )
                )
                searchFrom = hit + needle.length
            }
        }
        return matches
    }

    fun searchTxtBook(
        book: TxtBook,
        query: String,
        maxMatches: Int = 500,
    ): List<ReaderSearchMatch> {
        val needle = query.trim()
        if (needle.isEmpty() || maxMatches <= 0) return emptyList()
        val all = mutableListOf<ReaderSearchMatch>()
        for (ch in book.chapters) {
            if (all.size >= maxMatches) break
            val chText = book.fullText.substring(ch.startOffset, ch.endOffset)
            if (!chText.contains(needle, ignoreCase = true)) continue
            val blocks = buildBlocksForChapter(book, ch.index)
            val hits = searchBlocks(
                blocks = blocks,
                query = needle,
                chapterIndex = ch.index,
                chapterTitle = ch.title,
                maxMatches = maxMatches - all.size,
            )
            all.addAll(hits)
        }
        return all
    }
}
