package com.zweb.browser.engine

import kotlin.math.abs

/**
 * Pure-Kotlin state machine governing WebView pull-to-refresh eligibility, overscroll gating,
 * post-scroll cooldown, edge exclusions, directional dead-zone, and release validation.
 */
class PullRefreshGestureTracker(
    density: Float,
    scaledTouchSlopPx: Float,
) {
    data class MoveResult(
        val active: Boolean,
        val progress: Float,
        val emitUpdate: Boolean,
        val triggerReadyHaptic: Boolean,
    )

    data class UpResult(
        val shouldRefresh: Boolean,
        val resetUi: Boolean,
    )

    private val topEdgeExclusionPx = 40f * density
    private val bottomEdgeExclusionPx = 48f * density
    private val horizontalEdgeExclusionPx = 24f * density
    private val postScrollCooldownMs = 500L
    private val minConfirmMoveDyPx = 3f * density
    private val activationSlopPx = maxOf(scaledTouchSlopPx * 1.5f, 24f * density)
    private val triggerDistancePx = 148f * density
    private val verticalityRatio = 2.2f
    private val earlyHorizontalRejectPx = 12f * density
    private val upwardRejectPx = 10f * density
    private val upwardReleaseFlickPx = 6f * density

    private var pointerDown = false
    private var eligible = false
    private var topOverScrollConfirmed = false
    private var pullActive = false
    private var readyHapticPlayed = false

    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var lastStepDy = 0f
    private var pullOriginY = 0f
    private var lastProgress = 0f
    private var lastEmittedProgress = 0f
    private var lastNonZeroScrollMs = Long.MIN_VALUE / 4

    fun onScrollChanged(scrollY: Int, uptimeMs: Long): Boolean {
        if (scrollY > 2) {
            lastNonZeroScrollMs = uptimeMs
            return cancel()
        }
        return false
    }

    fun onOverScrolled(scrollY: Int, clampedY: Boolean): Boolean {
        if (scrollY > 0 || !clampedY) {
            return cancel()
        }
        if (pointerDown && eligible && !topOverScrollConfirmed) {
            val dy = lastY - downY
            val dx = abs(lastX - downX)
            if (dy >= minConfirmMoveDyPx && dy > dx * verticalityRatio) {
                topOverScrollConfirmed = true
                // Anchor at the moment overscroll begins so inner-scroll chaining starts from 0%.
                pullOriginY = lastY
            }
        }
        return false
    }

    fun onTouchDown(
        x: Float,
        y: Float,
        viewWidth: Int,
        viewHeight: Int,
        scrollY: Int,
        canScrollUp: Boolean,
        pointerCount: Int,
        uptimeMs: Long,
        enabled: Boolean,
        blockedContext: Boolean,
    ) {
        pointerDown = true
        eligible = false
        topOverScrollConfirmed = false
        pullActive = false
        readyHapticPlayed = false
        downX = x
        downY = y
        lastX = x
        lastY = y
        lastStepDy = 0f
        pullOriginY = y
        lastProgress = 0f
        lastEmittedProgress = 0f

        val inTopEdge = y <= topEdgeExclusionPx
        val inBottomEdge = viewHeight > 0 && y >= viewHeight - bottomEdgeExclusionPx
        val inSideEdge = viewWidth > 0 &&
            (x <= horizontalEdgeExclusionPx || x >= viewWidth - horizontalEdgeExclusionPx)
        val inCooldown = (uptimeMs - lastNonZeroScrollMs) < postScrollCooldownMs

        eligible = enabled &&
            !blockedContext &&
            pointerCount == 1 &&
            scrollY <= 1 &&
            !canScrollUp &&
            !inCooldown &&
            !inTopEdge &&
            !inBottomEdge &&
            !inSideEdge
    }

    fun onPointerDown(): Boolean = cancel()

    fun onTouchMove(
        x: Float,
        y: Float,
        scrollY: Int,
        canScrollUp: Boolean,
        pointerCount: Int,
        uptimeMs: Long,
    ): MoveResult {
        val stepDy = y - lastY
        lastX = x
        lastY = y
        lastStepDy = stepDy

        if (scrollY > 2) {
            lastNonZeroScrollMs = uptimeMs
        }
        if (pointerCount > 1 || scrollY > 2 || canScrollUp) {
            val reset = cancel()
            return MoveResult(
                active = false,
                progress = 0f,
                emitUpdate = reset,
                triggerReadyHaptic = false,
            )
        }
        if (!eligible) {
            return MoveResult(active = false, progress = 0f, emitUpdate = false, triggerReadyHaptic = false)
        }

        val dx = abs(x - downX)
        val dy = y - downY
        if (!pullActive) {
            if (dy < -upwardRejectPx || (dx > earlyHorizontalRejectPx && dy < dx * verticalityRatio)) {
                eligible = false
                return MoveResult(active = false, progress = 0f, emitUpdate = false, triggerReadyHaptic = false)
            }
            if (topOverScrollConfirmed && (y - pullOriginY) >= activationSlopPx && dy > dx * verticalityRatio) {
                pullActive = true
            }
        }
        if (!pullActive) {
            return MoveResult(active = false, progress = 0f, emitUpdate = false, triggerReadyHaptic = false)
        }

        val rawPull = (y - pullOriginY - activationSlopPx).coerceAtLeast(0f)
        if (rawPull <= 0f) {
            val reset = cancel()
            return MoveResult(active = false, progress = 0f, emitUpdate = reset, triggerReadyHaptic = false)
        }

        val damped = if (rawPull <= triggerDistancePx) {
            rawPull / triggerDistancePx
        } else {
            1f + ((rawPull - triggerDistancePx) / (triggerDistancePx * 3.5f)).coerceAtMost(0.28f)
        }
        if (damped < 0.5f && dx > dy * 0.75f) {
            val reset = cancel()
            return MoveResult(active = false, progress = 0f, emitUpdate = reset, triggerReadyHaptic = false)
        }

        val wasReady = lastProgress >= 1.0f
        val isReady = damped >= 1.0f
        lastProgress = damped

        var fireHaptic = false
        if (isReady && !readyHapticPlayed) {
            readyHapticPlayed = true
            fireHaptic = true
        } else if (!isReady) {
            readyHapticPlayed = false
        }

        val crossedReady = isReady != wasReady
        val emit = crossedReady ||
            abs(damped - lastEmittedProgress) >= 0.04f ||
            lastEmittedProgress == 0f
        if (emit) {
            lastEmittedProgress = damped
        }

        return MoveResult(
            active = true,
            progress = damped,
            emitUpdate = emit,
            triggerReadyHaptic = fireHaptic,
        )
    }

    fun onTouchUp(isCancel: Boolean, scrollY: Int): UpResult {
        val shouldRefresh = !isCancel &&
            pullActive &&
            lastProgress >= 1.0f &&
            scrollY <= 1 &&
            lastStepDy >= -upwardReleaseFlickPx
        val resetUi = cancel()
        return UpResult(shouldRefresh = shouldRefresh, resetUi = resetUi)
    }

    fun cancel(): Boolean {
        val wasActive = pullActive
        pointerDown = false
        eligible = false
        topOverScrollConfirmed = false
        pullActive = false
        readyHapticPlayed = false
        lastProgress = 0f
        lastEmittedProgress = 0f
        lastStepDy = 0f
        return wasActive
    }
}
