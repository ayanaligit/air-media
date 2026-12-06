package com.airgesture.media

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max

/**
 * One Euro filter (Casiez et al.): smooths jitter strongly while the signal is slow, and
 * follows quickly when it moves fast, so a still hand stops wobbling without making swipes lag.
 */
class OneEuroFilter(
    private val minCutoff: Double = 1.5,
    private val beta: Double = 5.0,
    private val dCutoff: Double = 1.0,
) {
    private var prev = 0.0
    private var dPrev = 0.0
    private var tPrev = 0L
    private var initialised = false

    fun reset() { initialised = false; dPrev = 0.0 }

    fun filter(tMs: Long, x: Double): Double {
        if (!initialised) {
            prev = x; tPrev = tMs; dPrev = 0.0; initialised = true
            return x
        }
        val dt = max((tMs - tPrev) / 1000.0, 1e-3)
        val dx = (x - prev) / dt
        val ad = alpha(dt, dCutoff)
        val dHat = ad * dx + (1 - ad) * dPrev
        val a = alpha(dt, minCutoff + beta * abs(dHat))
        val xHat = a * x + (1 - a) * prev
        prev = xHat; dPrev = dHat; tPrev = tMs
        return xHat
    }

    private fun alpha(dt: Double, cutoff: Double): Double {
        val tau = 1.0 / (2 * PI * cutoff)
        return 1.0 / (1.0 + tau / dt)
    }
}

/** Smooths a hand's x/y; resets after the hand has been gone a moment so it doesn't glide in. */
class HandSmoother(private val resetAfterMs: Long = 250) {
    private val fx = OneEuroFilter()
    private val fy = OneEuroFilter()
    private var lastSeen = Long.MIN_VALUE / 2

    fun apply(tMs: Long, h: HandSample?): HandSample? {
        if (h == null) return null
        if (tMs - lastSeen > resetAfterMs) { fx.reset(); fy.reset() }
        lastSeen = tMs
        return h.copy(x = fx.filter(tMs, h.x.toDouble()).toFloat(), y = fy.filter(tMs, h.y.toDouble()).toFloat())
    }
}
