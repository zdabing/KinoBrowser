package com.zweb.browser.browser

import com.zweb.browser.model.ReaderBlock
import kotlin.math.ceil

/**
 * Pure-Kotlin reader indentation & pagination helper used by ReaderModeOverlay's
 * paged (`HorizontalPager`) reading mode. Keeping it framework-free ensures deterministic
 * unit testing without Robolectric/device rendering.
 */
object ReaderPaginator {

    data class ReaderPageItem(
        val blockIndex: Int,
        val type: String,
        val text: String,
        val src: String = "",
        val startOffsetInBlock: Int = 0,
        val isHeader: Boolean = false,
        val metaLine: String = "",
    )

    data class ReaderPage(
        val pageIndex: Int,
        val items: List<ReaderPageItem>,
    )

    fun applyFirstLineIndent(text: String, enabled: Boolean): String {
        if (!enabled || text.isBlank()) return text
        if (text.startsWith("\u3000") || text.startsWith("  ")) return text
        return "\u3000\u3000$text"
    }

    fun estimateCharWidthPx(ch: Char, fontSizePx: Float): Float = when {
        ch.code <= 0x7F -> when {
            ch.isWhitespace() || ch.isDigit() -> 0.52f * fontSizePx
            ch.isUpperCase() -> 0.62f * fontSizePx
            else -> 0.56f * fontSizePx
        }
        else -> 1.02f * fontSizePx
    }

    private data class WrappedLine(
        val text: String,
        val startOffset: Int,
    )

    private fun wrapTextIntoLines(
        text: String,
        maxWidthPx: Float,
        fontSizePx: Float,
    ): List<WrappedLine> {
        if (text.isEmpty()) return emptyList()
        val lines = mutableListOf<WrappedLine>()
        var lineStart = 0
        var idx = 0
        var curWidth = 0f
        var lastBreakableIdx = -1

        while (idx < text.length) {
            val ch = text[idx]
            if (ch == '\n') {
                lines.add(WrappedLine(text.substring(lineStart, idx), lineStart))
                idx++
                lineStart = idx
                curWidth = 0f
                lastBreakableIdx = -1
                continue
            }
            val cw = estimateCharWidthPx(ch, fontSizePx)
            if (curWidth + cw > maxWidthPx && idx > lineStart) {
                val breakIdx = if (ch.code <= 0x7F && ch.isLetterOrDigit() && lastBreakableIdx > lineStart) {
                    lastBreakableIdx + 1
                } else {
                    idx
                }
                lines.add(WrappedLine(text.substring(lineStart, breakIdx), lineStart))
                lineStart = breakIdx
                idx = breakIdx
                curWidth = 0f
                lastBreakableIdx = -1
                continue
            }
            curWidth += cw
            if (ch == ' ' || ch == '\t' || ch == '-' || ch == '/' || ch == '，' || ch == '。' || ch == '；' || ch == '、') {
                lastBreakableIdx = idx
            }
            idx++
        }
        if (lineStart < text.length) {
            lines.add(WrappedLine(text.substring(lineStart), lineStart))
        }
        return lines
    }

    fun paginate(
        headerTitle: String,
        metaLine: String,
        blocks: List<ReaderBlock>,
        contentWidthPx: Float,
        contentHeightPx: Float,
        fontSizePx: Float,
        lineHeightRatio: Float,
        paragraphSpacingPx: Float,
        firstLineIndent: Boolean,
    ): List<ReaderPage> {
        val safeFontPx = fontSizePx.coerceAtLeast(10f)
        val safeLineRatio = lineHeightRatio.coerceIn(1.2f, 2.6f)
        val usableWidth = (contentWidthPx * 0.96f).coerceAtLeast(safeFontPx * 4f)
        val usableHeight = (contentHeightPx * 0.92f).coerceAtLeast(safeFontPx * 4f)
        val safeParaGap = paragraphSpacingPx.coerceAtLeast(0f)

        val pages = mutableListOf<ReaderPage>()
        var currentItems = mutableListOf<ReaderPageItem>()
        var usedHeight = 0f

        fun flushPage() {
            if (currentItems.isNotEmpty()) {
                pages.add(ReaderPage(pageIndex = pages.size, items = currentItems))
                currentItems = mutableListOf()
                usedHeight = 0f
            }
        }

        // 1. Header item
        if (headerTitle.isNotBlank() || metaLine.isNotBlank()) {
            val headerFontPx = safeFontPx * 1.33f
            val headerLines = wrapTextIntoLines(headerTitle, usableWidth, headerFontPx).size.coerceAtLeast(1)
            val headerHeight = headerLines * headerFontPx * 1.35f +
                (if (metaLine.isNotBlank()) safeFontPx * 1.4f else 0f) +
                safeFontPx * 0.8f
            currentItems.add(
                ReaderPageItem(
                    blockIndex = -1,
                    type = "header",
                    text = headerTitle,
                    isHeader = true,
                    metaLine = metaLine,
                ),
            )
            usedHeight += headerHeight.coerceAtMost(usableHeight * 0.65f)
        }

        // 2. Body blocks
        blocks.forEachIndexed { blockIndex, block ->
            if (block.type == "img") {
                val imgHeight = minOf(usableHeight * 0.55f, usableWidth * 0.62f)
                val gap = if (currentItems.isNotEmpty()) safeParaGap else 0f
                if (currentItems.isNotEmpty() && usedHeight + gap + imgHeight > usableHeight) {
                    flushPage()
                }
                val activeGap = if (currentItems.isNotEmpty()) safeParaGap else 0f
                currentItems.add(
                    ReaderPageItem(
                        blockIndex = blockIndex,
                        type = "img",
                        text = block.text,
                        src = block.src,
                        startOffsetInBlock = 0,
                    ),
                )
                usedHeight += activeGap + imgHeight
                return@forEachIndexed
            }

            val isBody = block.type != "h2" && block.type != "quote" && block.type != "code"
            val effectiveFontPx = when (block.type) {
                "h2" -> safeFontPx * 1.15f
                "quote" -> safeFontPx * 0.97f
                "code" -> (safeFontPx * 0.84f).coerceAtLeast(10f)
                else -> safeFontPx
            }
            val effectiveLineHeight = when (block.type) {
                "h2" -> effectiveFontPx * 1.4f
                "code" -> effectiveFontPx * 1.45f
                else -> effectiveFontPx * safeLineRatio
            }
            val effectiveWidth = when (block.type) {
                "quote", "code" -> (usableWidth - safeFontPx * 1.5f).coerceAtLeast(safeFontPx * 3f)
                else -> usableWidth
            }
            val boxExtraPad = when (block.type) {
                "quote", "code" -> safeFontPx * 1.1f
                "h2" -> safeFontPx * 0.35f
                else -> 0f
            }

            val displayText = if (isBody) applyFirstLineIndent(block.text, firstLineIndent) else block.text
            val wrapped = wrapTextIntoLines(displayText, effectiveWidth, effectiveFontPx)
            if (wrapped.isEmpty()) return@forEachIndexed

            var lineCursor = 0
            while (lineCursor < wrapped.size) {
                val gap = if (currentItems.isNotEmpty()) safeParaGap else 0f
                val extra = if (lineCursor == 0) boxExtraPad else boxExtraPad * 0.5f
                val remaining = usableHeight - usedHeight - gap - extra
                val maxLinesHere = (remaining / effectiveLineHeight).toInt()
                if (maxLinesHere <= 0) {
                    if (currentItems.isNotEmpty()) {
                        flushPage()
                        continue
                    }
                    // Guarantee forward progress even on tiny viewports.
                }
                val takeCount = if (maxLinesHere <= 0) 1 else minOf(maxLinesHere, wrapped.size - lineCursor)
                val slice = wrapped.subList(lineCursor, lineCursor + takeCount)
                val chunkText = slice.joinToString("") { it.text }.trimEnd('\n')
                val chunkOffset = slice.first().startOffset
                val activeGap = if (currentItems.isNotEmpty()) safeParaGap else 0f
                currentItems.add(
                    ReaderPageItem(
                        blockIndex = blockIndex,
                        type = block.type,
                        text = chunkText,
                        startOffsetInBlock = chunkOffset,
                    ),
                )
                usedHeight += activeGap + extra + ceil(takeCount.toDouble()).toFloat() * effectiveLineHeight
                lineCursor += takeCount
                if (lineCursor < wrapped.size) {
                    flushPage()
                }
            }
        }

        flushPage()
        if (pages.isEmpty()) {
            pages.add(ReaderPage(pageIndex = 0, items = emptyList()))
        }
        return pages
    }

    fun findPageIndexForBlock(pages: List<ReaderPage>, blockIndex: Int): Int {
        if (pages.isEmpty() || blockIndex < 0) return 0
        val idx = pages.indexOfFirst { page -> page.items.any { it.blockIndex == blockIndex } }
        return if (idx >= 0) idx else 0
    }
}
