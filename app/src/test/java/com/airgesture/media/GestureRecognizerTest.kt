package com.airgesture.media

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class GestureRecognizerTest {
    private val frameMs = 40L
    private var t = 1000L

    private fun feed(r: GestureRecognizer, pts: List<Pair<Float, Float>>, open: Boolean = false): List<Gesture> {
        val out = ArrayList<Gesture>()
        for ((x, y) in pts) {
            r.onFrame(t, HandSample(x, y, open))?.let(out::add); t += frameMs
        }
        return out
    }

    private fun gone(r: GestureRecognizer, ms: Long = 300): List<Gesture> {
        val out = ArrayList<Gesture>()
        val end = t + ms
        while (t < end) { r.onFrame(t, null)?.let(out::add); t += frameMs }
        return out
    }

    private fun hold(x: Float, y: Float, ms: Long) = (0 until (ms / frameMs).toInt()).map { x to y }

    private fun line(x0: Float, y0: Float, x1: Float, y1: Float, n: Int = 8) =
        (0 until n).map { i -> val f = i / (n - 1f); (x0 + (x1 - x0) * f) to (y0 + (y1 - y0) * f) }

    private fun circle(cx: Float, cy: Float, r: Float, n: Int = 24, turns: Double = 1.05) =
        (0 until n).map { i ->
            val a = 2 * Math.PI * turns * i / (n - 1)
            (cx + r * cos(a)).toFloat() to (cy + r * sin(a)).toFloat()
        }

    /** Arm in the centre, do [move], then the hand leaves view. */
    private fun gesture(r: GestureRecognizer, move: List<Pair<Float, Float>>, armMs: Long = 1100): List<Gesture> =
        feed(r, hold(0.5f, 0.5f, armMs)) + feed(r, move) + gone(r)

    @Test fun swipeRight() = assertEquals(listOf(Gesture.SWIPE_RIGHT), gesture(GestureRecognizer(), line(0.5f, 0.5f, 0.9f, 0.52f)))
    @Test fun swipeLeft() = assertEquals(listOf(Gesture.SWIPE_LEFT), gesture(GestureRecognizer(), line(0.5f, 0.5f, 0.1f, 0.47f)))
    @Test fun swipeUp() = assertEquals(listOf(Gesture.SWIPE_UP), gesture(GestureRecognizer(), line(0.5f, 0.5f, 0.48f, 0.1f)))
    @Test fun swipeDown() = assertEquals(listOf(Gesture.SWIPE_DOWN), gesture(GestureRecognizer(), line(0.5f, 0.5f, 0.53f, 0.9f)))

    @Test fun swipeEndingWithHandStillAlsoCounts() {
        val r = GestureRecognizer()
        val out = feed(r, hold(0.5f, 0.5f, 1100)) + feed(r, line(0.5f, 0.5f, 0.9f, 0.5f)) + feed(r, hold(0.9f, 0.5f, 400))
        assertEquals(listOf(Gesture.SWIPE_RIGHT), out)
    }

    @Test fun circleMotionDoesNothing() =
        assertEquals(emptyList<Gesture>(), gesture(GestureRecognizer(), circle(0.5f, 0.5f, 0.15f).map { (x, y) -> x - 0.15f to y }))

    @Test fun noGestureWithoutHoldingStill() {
        // hand sweeps straight across without pausing in the middle
        val r = GestureRecognizer()
        assertEquals(emptyList<Gesture>(), feed(r, line(0.05f, 0.5f, 0.95f, 0.5f)) + gone(r))
    }

    @Test fun holdTooShortDoesNothing() =
        assertEquals(emptyList<Gesture>(), gesture(GestureRecognizer(), line(0.5f, 0.5f, 0.9f, 0.5f), armMs = 200))

    @Test fun shortHoldArms() =
        assertEquals(listOf(Gesture.SWIPE_RIGHT), gesture(GestureRecognizer(), line(0.5f, 0.5f, 0.9f, 0.5f), armMs = 360))

    @Test fun slowSwipeWithoutPauseDoesNotArm() {
        // a slow, steady swipe that never holds still
        val r = GestureRecognizer()
        assertEquals(emptyList<Gesture>(), feed(r, line(0.3f, 0.5f, 0.9f, 0.5f, n = 20)) + gone(r))
    }

    @Test fun holdingNearEdgeAlsoArms() {
        val r = GestureRecognizer()
        val out = feed(r, hold(0.15f, 0.2f, 400)) + feed(r, line(0.15f, 0.2f, 0.15f, 0.8f)) + gone(r)
        assertEquals(listOf(Gesture.SWIPE_DOWN), out)
    }

    @Test fun holdingInCornerThenSwipeLeftWorks() {
        val r = GestureRecognizer()
        val out = feed(r, hold(0.85f, 0.85f, 400)) + feed(r, line(0.85f, 0.85f, 0.3f, 0.82f)) + gone(r)
        assertEquals(listOf(Gesture.SWIPE_LEFT), out)
    }

    @Test fun lockoutBlocksQuickSecondGesture() {
        val r = GestureRecognizer()
        val a = gesture(r, line(0.5f, 0.5f, 0.9f, 0.5f))
        // straight back to the centre and swipe again within 1.5 s
        val b = feed(r, hold(0.5f, 0.5f, 400)) + feed(r, line(0.5f, 0.5f, 0.1f, 0.5f)) + gone(r)
        assertEquals(listOf(Gesture.SWIPE_RIGHT), a + b)
    }

    @Test fun secondGestureWorksAfterLockoutAndRearm() {
        val r = GestureRecognizer()
        val a = gesture(r, line(0.5f, 0.5f, 0.9f, 0.5f))
        t += 1500
        val b = gesture(r, line(0.5f, 0.5f, 0.9f, 0.5f))
        assertEquals(listOf(Gesture.SWIPE_RIGHT, Gesture.SWIPE_RIGHT), a + b)
    }

    @Test fun returnMovementAfterSwipeIgnored() {
        val r = GestureRecognizer()
        val a = gesture(r, line(0.5f, 0.5f, 0.9f, 0.5f))
        val back = feed(r, line(0.9f, 0.5f, 0.5f, 0.5f)) + feed(r, line(0.5f, 0.5f, 0.1f, 0.5f)) + gone(r)
        assertEquals(listOf(Gesture.SWIPE_RIGHT), a + back)
    }

    @Test fun jitterInCentreDoesNothing() {
        val rnd = Random(3)
        val r = GestureRecognizer()
        val pts = (0 until 150).map { (0.5f + rnd.nextFloat() * 0.015f) to (0.5f + rnd.nextFloat() * 0.015f) }
        assertEquals(emptyList<Gesture>(), feed(r, pts) + gone(r))
    }

    private fun feedSized(r: GestureRecognizer, pts: List<Pair<Float, Float>>, size: Float): List<Gesture> {
        val out = ArrayList<Gesture>()
        for ((x, y) in pts) { r.onFrame(t, HandSample(x, y, false, size))?.let(out::add); t += frameMs }
        return out
    }

    @Test fun slowDriftIsNotASwipe() {
        // 0.3 of the frame over ~1.1 s: long and straight, but no quick burst
        val r = GestureRecognizer()
        val out = feed(r, hold(0.4f, 0.5f, 400)) + feed(r, line(0.4f, 0.5f, 0.7f, 0.5f, n = 28)) + gone(r)
        assertEquals(emptyList<Gesture>(), out)
    }

    @Test fun smallSwipeCountsForFarHand() {
        // far away: hand looks small, a 0.15 move is a real swipe
        val r = GestureRecognizer()
        val out = feedSized(r, hold(0.5f, 0.5f, 400), 0.08f) +
            feedSized(r, line(0.5f, 0.5f, 0.65f, 0.5f, n = 5), 0.08f) + gone(r)
        assertEquals(listOf(Gesture.SWIPE_RIGHT), out)
    }

    @Test fun sameSmallMoveIgnoredForCloseHand() {
        // close up: hand looks big, the same 0.15 move is just a twitch
        val r = GestureRecognizer()
        val out = feedSized(r, hold(0.5f, 0.5f, 400), 0.3f) +
            feedSized(r, line(0.5f, 0.5f, 0.65f, 0.5f, n = 5), 0.3f) + gone(r)
        assertEquals(emptyList<Gesture>(), out)
    }

    @Test fun diagonalIsIgnored() =
        assertEquals(emptyList<Gesture>(), gesture(GestureRecognizer(), line(0.5f, 0.5f, 0.8f, 0.78f)))

    @Test fun palmHold() {
        val r = GestureRecognizer()
        assertEquals(listOf(Gesture.PALM_HOLD), feed(r, hold(0.5f, 0.5f, 2200), open = true))
    }

    @Test fun handDropAfterPalmHoldIgnored() {
        val r = GestureRecognizer()
        val out = feed(r, hold(0.5f, 0.5f, 2200), open = true) +
            feed(r, line(0.5f, 0.5f, 0.52f, 0.95f)) + gone(r)
        assertEquals(listOf(Gesture.PALM_HOLD), out)
    }

    @Test fun restingOpenHandFiresPalmHoldOnlyOnce() {
        val r = GestureRecognizer()
        assertEquals(listOf(Gesture.PALM_HOLD), feed(r, hold(0.5f, 0.5f, 10_000), open = true))
    }

    @Test fun palmHoldWorksAgainAfterClosingHand() {
        val r = GestureRecognizer()
        val a = feed(r, hold(0.5f, 0.5f, 3000), open = true)
        val b = feed(r, hold(0.5f, 0.5f, 200), open = false)
        val c = feed(r, hold(0.5f, 0.5f, 1500), open = true)
        assertEquals(listOf(Gesture.PALM_HOLD, Gesture.PALM_HOLD), a + b + c)
    }

    @Test fun palmHoldWorksAgainAfterHandLeaves() {
        val r = GestureRecognizer()
        val a = feed(r, hold(0.5f, 0.5f, 3000), open = true) + gone(r)
        val b = feed(r, hold(0.5f, 0.5f, 1500), open = true)
        assertEquals(listOf(Gesture.PALM_HOLD, Gesture.PALM_HOLD), a + b)
    }

    @Test fun swipeStillWorksWhilePalmLatched() {
        val r = GestureRecognizer()
        // palm hold fires, lockout ends, hand stays open and re-arms, then swipes
        val a = feed(r, hold(0.5f, 0.5f, 3400), open = true)
        val b = feed(r, line(0.5f, 0.5f, 0.9f, 0.5f), open = true) + gone(r)
        assertEquals(listOf(Gesture.PALM_HOLD, Gesture.SWIPE_RIGHT), a + b)
    }

    @Test fun fistHoldIsNotPalmHold() {
        val r = GestureRecognizer()
        assertEquals(emptyList<Gesture>(), feed(r, hold(0.5f, 0.5f, 3000), open = false))
    }
}
