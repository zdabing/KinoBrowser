package com.zweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PullRefreshGestureTrackerTest {

    private fun newTracker(): PullRefreshGestureTracker =
        PullRefreshGestureTracker(density = 1f, scaledTouchSlopPx = 8f)

    @Test
    fun `inner scrollable container without top overscroll never activates pull`() {
        val tracker = newTracker()
        tracker.onTouchDown(
            x = 200f,
            y = 300f,
            viewWidth = 400,
            viewHeight = 800,
            scrollY = 0,
            canScrollUp = false,
            pointerCount = 1,
            uptimeMs = 1_000L,
            enabled = true,
            blockedContext = false,
        )

        val move = tracker.onTouchMove(
            x = 200f,
            y = 520f,
            scrollY = 0,
            canScrollUp = false,
            pointerCount = 1,
            uptimeMs = 1_050L,
        )
        assertFalse(move.active)
        assertFalse(move.emitUpdate)

        val up = tracker.onTouchUp(isCancel = false, scrollY = 0)
        assertFalse(up.shouldRefresh)
        assertFalse(up.resetUi)
    }

    @Test
    fun `top overscroll drag activates past slop, emits progress, fires ready haptic once, and refreshes`() {
        val tracker = newTracker()
        tracker.onTouchDown(
            x = 200f,
            y = 200f,
            viewWidth = 400,
            viewHeight = 800,
            scrollY = 0,
            canScrollUp = false,
            pointerCount = 1,
            uptimeMs = 1_000L,
            enabled = true,
            blockedContext = false,
        )

        val smallMove = tracker.onTouchMove(
            x = 200f,
            y = 208f,
            scrollY = 0,
            canScrollUp = false,
            pointerCount = 1,
            uptimeMs = 1_016L,
        )
        assertFalse(smallMove.active)
        assertFalse(tracker.onOverScrolled(scrollY = 0, clampedY = true))

        // 208f + 24f slop = 232f; + 74f = 306f -> progress ~0.5
        val halfMove = tracker.onTouchMove(
            x = 200f,
            y = 306f,
            scrollY = 0,
            canScrollUp = false,
            pointerCount = 1,
            uptimeMs = 1_040L,
        )
        assertTrue(halfMove.active)
        assertTrue(halfMove.emitUpdate)
        assertFalse(halfMove.triggerReadyHaptic)
        assertEquals(0.5f, halfMove.progress, 0.01f)

        // 208f + 24f + 150f = 382f -> past 1.0f ready threshold
        val readyMove = tracker.onTouchMove(
            x = 200f,
            y = 382f,
            scrollY = 0,
            canScrollUp = false,
            pointerCount = 1,
            uptimeMs = 1_080L,
        )
        assertTrue(readyMove.active)
        assertTrue(readyMove.progress >= 1.0f)
        assertTrue(readyMove.triggerReadyHaptic)

        // Subsequent drag further down must not replay the ready haptic.
        val extraMove = tracker.onTouchMove(
            x = 200f,
            y = 420f,
            scrollY = 0,
            canScrollUp = false,
            pointerCount = 1,
            uptimeMs = 1_110L,
        )
        assertTrue(extraMove.active)
        assertFalse(extraMove.triggerReadyHaptic)

        val up = tracker.onTouchUp(isCancel = false, scrollY = 0)
        assertTrue(up.shouldRefresh)
        assertTrue(up.resetUi)
    }

    @Test
    fun `scroll chaining anchors pullOriginY when overscroll starts`() {
        val tracker = newTracker()
        tracker.onTouchDown(
            x = 200f,
            y = 200f,
            viewWidth = 400,
            viewHeight = 800,
            scrollY = 0,
            canScrollUp = false,
            pointerCount = 1,
            uptimeMs = 1_000L,
            enabled = true,
            blockedContext = false,
        )

        // User drags 120dp inside an inner container first before hitting the top.
        val innerDrag = tracker.onTouchMove(
            x = 200f,
            y = 320f,
            scrollY = 0,
            canScrollUp = false,
            pointerCount = 1,
            uptimeMs = 1_040L,
        )
        assertFalse(innerDrag.active)

        // Chromium confirms top overscroll only now; pullOriginY must anchor at 320f.
        tracker.onOverScrolled(scrollY = 0, clampedY = true)

        val justPastOrigin = tracker.onTouchMove(
            x = 200f,
            y = 335f,
            scrollY = 0,
            canScrollUp = false,
            pointerCount = 1,
            uptimeMs = 1_060L,
        )
        assertFalse(justPastOrigin.active)

        // Dragging 24f slop + 74f from 320f (= 418f) should start near 0.5f, never jumping past 1.0f.
        val postChainPull = tracker.onTouchMove(
            x = 200f,
            y = 418f,
            scrollY = 0,
            canScrollUp = false,
            pointerCount = 1,
            uptimeMs = 1_090L,
        )
        assertTrue(postChainPull.active)
        assertEquals(0.5f, postChainPull.progress, 0.01f)
    }

    @Test
    fun `post-scroll cooldown blocks immediate rebound pull and allows pull after cooldown`() {
        val tracker = newTracker()
        assertFalse(tracker.onScrollChanged(scrollY = 40, uptimeMs = 1_000L))

        // At t = 1300 (300ms < 500ms cooldown), pull must stay blocked.
        tracker.onTouchDown(
            x = 200f,
            y = 200f,
            viewWidth = 400,
            viewHeight = 800,
            scrollY = 0,
            canScrollUp = false,
            pointerCount = 1,
            uptimeMs = 1_300L,
            enabled = true,
            blockedContext = false,
        )
        tracker.onTouchMove(200f, 210f, scrollY = 0, canScrollUp = false, pointerCount = 1, uptimeMs = 1_316L)
        tracker.onOverScrolled(scrollY = 0, clampedY = true)
        val blockedMove = tracker.onTouchMove(200f, 450f, scrollY = 0, canScrollUp = false, pointerCount = 1, uptimeMs = 1_360L)
        assertFalse(blockedMove.active)
        assertFalse(tracker.onTouchUp(isCancel = false, scrollY = 0).shouldRefresh)

        // At t = 1600 (600ms >= 500ms cooldown), pull works normally.
        tracker.onTouchDown(
            x = 200f,
            y = 200f,
            viewWidth = 400,
            viewHeight = 800,
            scrollY = 0,
            canScrollUp = false,
            pointerCount = 1,
            uptimeMs = 1_600L,
            enabled = true,
            blockedContext = false,
        )
        tracker.onTouchMove(200f, 210f, scrollY = 0, canScrollUp = false, pointerCount = 1, uptimeMs = 1_616L)
        tracker.onOverScrolled(scrollY = 0, clampedY = true)
        val allowedMove = tracker.onTouchMove(200f, 450f, scrollY = 0, canScrollUp = false, pointerCount = 1, uptimeMs = 1_660L)
        assertTrue(allowedMove.active)
        assertTrue(tracker.onTouchUp(isCancel = false, scrollY = 0).shouldRefresh)
    }

    @Test
    fun `screen edge touch zones reject pull-to-refresh`() {
        val cases = listOf(
            200f to 30f,   // top edge (<= 40dp)
            200f to 770f,  // bottom edge (>= 800 - 48)
            16f to 200f,   // left edge (<= 24dp)
            384f to 200f,  // right edge (>= 400 - 24)
        )
        cases.forEach { (x, y) ->
            val tracker = newTracker()
            tracker.onTouchDown(
                x = x,
                y = y,
                viewWidth = 400,
                viewHeight = 800,
                scrollY = 0,
                canScrollUp = false,
                pointerCount = 1,
                uptimeMs = 1_000L,
                enabled = true,
                blockedContext = false,
            )
            tracker.onTouchMove(x, y + 10f, scrollY = 0, canScrollUp = false, pointerCount = 1, uptimeMs = 1_016L)
            tracker.onOverScrolled(scrollY = 0, clampedY = true)
            val move = tracker.onTouchMove(x, y + 220f, scrollY = 0, canScrollUp = false, pointerCount = 1, uptimeMs = 1_080L)
            assertFalse("Edge ($x, $y) should not activate pull", move.active)
        }
    }

    @Test
    fun `diagonal or horizontal drag is rejected`() {
        val tracker = newTracker()
        tracker.onTouchDown(
            x = 200f,
            y = 200f,
            viewWidth = 400,
            viewHeight = 800,
            scrollY = 0,
            canScrollUp = false,
            pointerCount = 1,
            uptimeMs = 1_000L,
            enabled = true,
            blockedContext = false,
        )
        // dx = 80, dy = 100 -> dy / dx = 1.25 < 2.2 verticalityRatio
        tracker.onTouchMove(280f, 300f, scrollY = 0, canScrollUp = false, pointerCount = 1, uptimeMs = 1_020L)
        tracker.onOverScrolled(scrollY = 0, clampedY = true)
        val move = tracker.onTouchMove(300f, 450f, scrollY = 0, canScrollUp = false, pointerCount = 1, uptimeMs = 1_060L)
        assertFalse(move.active)
    }

    @Test
    fun `multi-touch pointer down cancels active pull`() {
        val tracker = newTracker()
        tracker.onTouchDown(200f, 200f, 400, 800, 0, false, 1, 1_000L, true, false)
        tracker.onTouchMove(200f, 210f, 0, false, 1, 1_016L)
        tracker.onOverScrolled(scrollY = 0, clampedY = true)
        val activeMove = tracker.onTouchMove(200f, 350f, 0, false, 1, 1_050L)
        assertTrue(activeMove.active)

        assertTrue(tracker.onPointerDown())
        val up = tracker.onTouchUp(isCancel = false, scrollY = 0)
        assertFalse(up.shouldRefresh)
        assertFalse(up.resetUi)
    }

    @Test
    fun `dragging back up below ready or flicking upward before release prevents refresh`() {
        // Case A: drag back up below 1.0f before release
        val trackerA = newTracker()
        trackerA.onTouchDown(200f, 200f, 400, 800, 0, false, 1, 1_000L, true, false)
        trackerA.onTouchMove(200f, 210f, 0, false, 1, 1_016L)
        trackerA.onOverScrolled(0, true)
        assertTrue(trackerA.onTouchMove(200f, 400f, 0, false, 1, 1_050L).progress >= 1.0f)
        val pulledBack = trackerA.onTouchMove(200f, 280f, 0, false, 1, 1_080L)
        assertTrue(pulledBack.active)
        assertTrue(pulledBack.progress < 1.0f)
        assertFalse(trackerA.onTouchUp(isCancel = false, scrollY = 0).shouldRefresh)

        // Case B: still above 1.0f overall, but last move was a quick upward flick > 6dp
        val trackerB = newTracker()
        trackerB.onTouchDown(200f, 200f, 400, 800, 0, false, 1, 1_000L, true, false)
        trackerB.onTouchMove(200f, 210f, 0, false, 1, 1_016L)
        trackerB.onOverScrolled(0, true)
        assertTrue(trackerB.onTouchMove(200f, 440f, 0, false, 1, 1_050L).progress >= 1.0f)
        val slightUpFlick = trackerB.onTouchMove(200f, 420f, 0, false, 1, 1_065L)
        assertTrue(slightUpFlick.progress >= 1.0f)
        val up = trackerB.onTouchUp(isCancel = false, scrollY = 0)
        assertFalse(up.shouldRefresh)
        assertTrue(up.resetUi)
    }

    @Test
    fun `disabled or blocked context never activates pull`() {
        val disabledTracker = newTracker()
        disabledTracker.onTouchDown(200f, 200f, 400, 800, 0, false, 1, 1_000L, enabled = false, blockedContext = false)
        disabledTracker.onTouchMove(200f, 210f, 0, false, 1, 1_016L)
        disabledTracker.onOverScrolled(0, true)
        assertFalse(disabledTracker.onTouchMove(200f, 420f, 0, false, 1, 1_060L).active)

        val blockedTracker = newTracker()
        blockedTracker.onTouchDown(200f, 200f, 400, 800, 0, false, 1, 1_000L, enabled = true, blockedContext = true)
        blockedTracker.onTouchMove(200f, 210f, 0, false, 1, 1_016L)
        blockedTracker.onOverScrolled(0, true)
        assertFalse(blockedTracker.onTouchMove(200f, 420f, 0, false, 1, 1_060L).active)
    }
}
