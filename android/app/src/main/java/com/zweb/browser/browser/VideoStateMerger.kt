package com.zweb.browser.browser

import com.zweb.browser.model.ActivePageVideoState

/**
 * Active video state & bounding-rect merger for Chromium WebView:
 * - Prevents rapid hasVideo flicker across frames (5s hold)
 * - Preserves top-frame video coordinates when video lives inside a child iframe
 * - Protects page title from being overwritten by iframe player titles
 */
class VideoStateMerger(
    // The page script now only reports from the top frame (child iframes are translated there), so a
    // short guard is enough; the old 5s hold kept the floating bar visible long after the video was gone.
    private val flickerGuardMs: Long = 1500L,
) {
    private var lastVideoState = ActivePageVideoState()
    private var lastTopRect = intArrayOf(0, 0, 0, 0)
    private var lastPositiveVideoAtMs = 0L

    @Synchronized
    fun reset() {
        lastVideoState = ActivePageVideoState()
        lastTopRect = intArrayOf(0, 0, 0, 0)
        lastPositiveVideoAtMs = 0L
    }

    @Synchronized
    fun mergeRect(top: Int, bottom: Int, left: Int, right: Int): ActivePageVideoState? {
        if (bottom == 0) return null
        lastTopRect = intArrayOf(top, bottom, left, right)
        val updated = lastVideoState.copy(
            hasVideo = if (bottom > 0) true else lastVideoState.hasVideo,
            rectTop = top,
            rectBottom = bottom,
            rectLeft = left,
            rectRight = right,
        )
        lastVideoState = updated
        return updated
    }

    @Synchronized
    fun mergeState(
        hasVideo: Boolean,
        isTopFrame: Boolean,
        playing: Boolean,
        currentSrc: String,
        poster: String,
        rawTitle: String,
        topPageTitle: String,
        durationSec: Double,
        currentTimeSec: Double,
        bufferedSec: Double,
        playbackRate: Float,
        isBuffering: Boolean,
        videoWidth: Int,
        videoHeight: Int,
        rawTop: Int,
        rawBottom: Int,
        rawLeft: Int,
        rawRight: Int,
        viewportHeight: Int = 0,
        viewportWidth: Int = 0,
    ): ActivePageVideoState? {
        val now = System.currentTimeMillis()
        if (hasVideo) {
            lastPositiveVideoAtMs = now
        } else if ((now - lastPositiveVideoAtMs) < flickerGuardMs) {
            return null
        }

        // Top-frame rects are authoritative even when negative (video scrolled above the viewport).
        val useTopRect = isTopFrame && hasVideo
        if (useTopRect) {
            lastTopRect = intArrayOf(rawTop, rawBottom, rawLeft, rawRight)
        } else if (!hasVideo) {
            lastTopRect = intArrayOf(0, 0, 0, 0)
        }

        val cleanRaw = rawTitle.trim()
        val cleanTop = topPageTitle.trim()
        val resolvedTitle = when {
            isTopFrame && cleanRaw.isNotBlank() -> cleanRaw
            cleanTop.isNotBlank() && cleanTop != "新标签页" -> cleanTop
            isTopFrame -> cleanRaw
            else -> ""
        }

        val next = ActivePageVideoState(
            hasVideo = hasVideo,
            playing = playing,
            currentSrc = currentSrc,
            poster = poster,
            title = resolvedTitle,
            durationSec = durationSec,
            currentTimeSec = currentTimeSec,
            bufferedSec = bufferedSec,
            playbackRate = playbackRate,
            isBuffering = isBuffering,
            videoWidth = videoWidth,
            videoHeight = videoHeight,
            rectTop = if (useTopRect) rawTop else lastTopRect[0],
            rectBottom = if (useTopRect) rawBottom else lastTopRect[1],
            rectLeft = if (useTopRect) rawLeft else lastTopRect[2],
            rectRight = if (useTopRect) rawRight else lastTopRect[3],
            viewportHeight = if (viewportHeight > 0) viewportHeight else lastVideoState.viewportHeight,
            viewportWidth = if (viewportWidth > 0) viewportWidth else lastVideoState.viewportWidth,
        )
        lastVideoState = next
        return next
    }
}
