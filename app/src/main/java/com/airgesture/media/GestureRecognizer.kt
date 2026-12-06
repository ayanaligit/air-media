package com.airgesture.media

import kotlin.math.abs
import kotlin.math.hypot

enum class Gesture(val label: String, val action: String) {
    SWIPE_RIGHT("Swipe right → next track", "Next track"),
    SWIPE_LEFT("Swipe left → previous track", "Previous track"),
    SWIPE_UP("Swipe up → volume up", "Volume up"),
    SWIPE_DOWN("Swipe down → volume down", "Volume down"),
    PALM_HOLD("Palm hold → play / pause", "Play / pause"),
}

/** Where the recognizer is in its cycle; shown in the app's live view. */
enum class Phase { IDLE, ARMING, ARMED, COOLDOWN }

/**
 * One hand observation. Coordinates are normalised 0..1 in a mirrored "selfie" view:
 * x grows towards the user's right, y grows downwards.
 */
data class HandSample(
    val x: Float,
    val y: Float,
    val openPalm: Boolean,
    /** Wrist-to-middle-knuckle length in frame heights: bigger = closer to the camera. */
    val size: Float = 0.18f,
)

/**
 * Turns a stream of palm positions into gestures. Pure Kotlin so it can be unit tested.
 *
 * Cycle:
 *  1. IDLE → ARMING: a hand appears anywhere in view.
 *  2. ARMING → ARMED: it's held still (within [ARM_DRIFT]) for [ARM_MS]. Moving restarts the hold.
 *  3. ARMED: the next movement out of rest is one stroke. When the hand stops or leaves view,
 *     the stroke is classified as a swipe. Holding an open palm still for another
 *     [PALM_EXTRA_MS] counts as play/pause.
 *  4. COOLDOWN for [COOLDOWN_MS] after a gesture: everything is ignored, then back to IDLE,
 *     so the hand has to be held still again before the next gesture.
 */
class GestureRecognizer(
    @Volatile var sensitivity: Float = 1f,
) {
    private class P(val t: Long, val x: Float, val y: Float)

    @Volatile var phase = Phase.IDLE
        private set

    /** 0..1 while ARMING. */
    @Volatile var armProgress = 0f
        private set

    private val stroke = ArrayList<P>()
    private var lastSeen = Long.MIN_VALUE / 2
    private var dwellStart = -1L
    private var dwellX = 0f
    private var dwellY = 0f
    private var cooldownUntil = 0L
    private var moving = false
    private var movingSince = 0L
    private var stillSince = -1L
    private var restX = 0f
    private var restY = 0f
    private var handSize = 0.18f
    private var palmStart = -1L

    // After a palm hold, another one can't fire until the hand closes, moves away or leaves view;
    // otherwise a resting open hand would toggle play/pause every few seconds.
    private var palmLatched = false
    private var latchX = 0f
    private var latchY = 0f

    private fun updatePalmLatch(hand: HandSample?) {
        if (!palmLatched) return
        if (hand == null || !hand.openPalm || hypot(hand.x - latchX, hand.y - latchY) > PALM_RELEASE_MOVE) {
            palmLatched = false
        }
    }

    fun reset() {
        phase = Phase.IDLE
        armProgress = 0f
        dwellStart = -1
        stroke.clear()
        moving = false
    }

    /** Feed one frame. [hand] is null when no hand is visible. Returns a gesture when one completes. */
    fun onFrame(t: Long, hand: HandSample?): Gesture? {
        if (hand != null || t - lastSeen >= LOST_MS) updatePalmLatch(hand)
        if (phase == Phase.COOLDOWN) {
            if (t < cooldownUntil) return null
            reset()
        }

        if (hand == null) {
            if (t - lastSeen < LOST_MS) return null   // brief tracking dropout
            return when (phase) {
                Phase.ARMING -> { reset(); null }
                Phase.ARMED -> if (moving) finish(t) else { reset(); null }
                else -> null
            }
        }
        lastSeen = t

        return when (phase) {
            Phase.IDLE, Phase.ARMING -> { dwell(t, hand); null }
            Phase.ARMED -> armed(t, hand)
            Phase.COOLDOWN -> null
        }
    }

    private fun dwell(t: Long, hand: HandSample) {
        // The hand can be anywhere in view, but must be held still, not just passing through.
        if (dwellStart < 0 || hypot(hand.x - dwellX, hand.y - dwellY) > ARM_DRIFT) {
            dwellStart = t
            dwellX = hand.x
            dwellY = hand.y
            phase = Phase.ARMING
        }
        armProgress = ((t - dwellStart).toFloat() / ARM_MS).coerceIn(0f, 1f)
        if (t - dwellStart >= ARM_MS) {
            phase = Phase.ARMED
            moving = false
            stillSince = -1
            restX = hand.x
            restY = hand.y
            handSize = hand.size
            palmStart = if (hand.openPalm) t else -1
            stroke.clear()
            stroke.add(P(t, hand.x, hand.y))
        }
    }

    private fun armed(t: Long, hand: HandSample): Gesture? {
        val p = P(t, hand.x, hand.y)

        if (!moving) {
            val startMove = (START_MOVE_HAND_LENGTHS * handSize).coerceIn(START_MOVE_FLOOR, START_MOVE_CEIL)
            if (hypot(hand.x - restX, hand.y - restY) > startMove) {
                moving = true
                movingSince = t
                stillSince = -1
                // Measure the swipe from where the hand was resting, so its first part isn't lost.
                val prevT = stroke.lastOrNull()?.t ?: t
                stroke.clear()
                stroke.add(P(prevT, restX, restY))
                stroke.add(p)
                return null
            }
            // Resting while armed: check for a palm hold.
            stroke.clear()
            stroke.add(p)
            if (hand.openPalm && !palmLatched) {
                if (palmStart < 0) palmStart = t
                if (t - palmStart >= PALM_EXTRA_MS) {
                    palmLatched = true
                    latchX = hand.x
                    latchY = hand.y
                    return fire(t, Gesture.PALM_HOLD)
                }
            } else {
                palmStart = -1
            }
            return null
        }

        val prev = stroke.last()
        stroke.add(p)
        val dt = (t - prev.t).coerceAtLeast(1) / 1000f
        val speed = hypot(hand.x - prev.x, hand.y - prev.y) / dt
        if (speed < STILL_SPEED) {
            if (stillSince < 0) stillSince = t
            if (t - stillSince >= STILL_MS) return finish(t)
        } else {
            stillSince = -1
        }
        if (t - movingSince > MAX_STROKE_MS) return finish(t)
        return null
    }

    private fun finish(t: Long): Gesture? {
        val g = classify(stroke)
        stroke.clear()
        if (g == null) {
            reset()   // not a recognisable gesture: hold still again to retry
            return null
        }
        return fire(t, g)
    }

    private fun fire(t: Long, g: Gesture): Gesture {
        phase = Phase.COOLDOWN
        cooldownUntil = t + COOLDOWN_MS
        armProgress = 0f
        dwellStart = -1
        stroke.clear()
        moving = false
        return g
    }

    private fun classify(pts: List<P>): Gesture? {
        if (pts.size < 3) return null
        val s = sensitivity.coerceIn(0.5f, 2f)
        val first = pts.first()
        val last = pts.last()

        var len = 0f
        var peak = 0f
        for (i in 1 until pts.size) {
            val seg = hypot(pts[i].x - pts[i - 1].x, pts[i].y - pts[i - 1].y)
            len += seg
            // Segment 1 starts at the remembered rest point, not a real frame-to-frame move.
            if (i >= 2 || pts.size == 2) {
                val dt = (pts[i].t - pts[i - 1].t).coerceAtLeast(1) / 1000f
                peak = maxOf(peak, seg / dt)
            }
        }
        if (len <= 0f) return null
        val dx = last.x - first.x
        val dy = last.y - first.y
        val d = hypot(dx, dy)
        val duration = last.t - first.t

        // Thresholds follow how big the hand looks, so near and far hands behave the same.
        val minSwipe = (SWIPE_HAND_LENGTHS * handSize).coerceIn(MIN_SWIPE_FLOOR, MIN_SWIPE_CEIL) / s
        val minPeak = (PEAK_HAND_LENGTHS_PER_S * handSize).coerceIn(MIN_PEAK_FLOOR, MIN_PEAK_CEIL) / s
        // A swipe needs a quick burst of movement; slow drifting or repositioning doesn't count.
        if (peak < minPeak) return null

        if (d >= minSwipe && d / len >= STRAIGHTNESS && duration <= MAX_SWIPE_MS) {
            // Require a clear dominant direction so diagonals don't pick a random action.
            val ax = abs(dx)
            val ay = abs(dy)
            if (maxOf(ax, ay) < DOMINANCE * minOf(ax, ay)) return null
            return if (ax >= ay) {
                if (dx > 0) Gesture.SWIPE_RIGHT else Gesture.SWIPE_LEFT
            } else {
                if (dy > 0) Gesture.SWIPE_DOWN else Gesture.SWIPE_UP
            }
        }
        return null
    }

    companion object {
        const val ARM_MS = 300L
        const val ARM_DRIFT = 0.06f        // how far the hand may wander while holding to arm
        const val COOLDOWN_MS = 1500L
        const val PALM_EXTRA_MS = 1000L    // open palm held still this long after arming
        const val PALM_RELEASE_MOVE = 0.12f
        const val LOST_MS = 150L
        const val START_MOVE_HAND_LENGTHS = 0.28f
        const val START_MOVE_FLOOR = 0.03f
        const val START_MOVE_CEIL = 0.06f
        const val MAX_STROKE_MS = 2500L
        const val STILL_SPEED = 0.15f      // frame-widths per second
        const val STILL_MS = 180L
        const val SWIPE_HAND_LENGTHS = 1.0f        // swipe ≥ about one palm length
        const val MIN_SWIPE_FLOOR = 0.12f
        const val MIN_SWIPE_CEIL = 0.28f
        const val PEAK_HAND_LENGTHS_PER_S = 4.0f   // peak speed ≥ ~4 palm lengths per second
        const val MIN_PEAK_FLOOR = 0.4f
        const val MIN_PEAK_CEIL = 1.0f
        const val STRAIGHTNESS = 0.7f
        const val DOMINANCE = 1.4f
        const val MAX_SWIPE_MS = 1200L
    }
}
