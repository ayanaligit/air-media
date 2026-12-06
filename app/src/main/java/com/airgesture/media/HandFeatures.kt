package com.airgesture.media

import kotlin.math.hypot

/** Turns 21 MediaPipe hand landmarks into a whole-hand position (palm centre), open-palm flag and size. */
object HandFeatures {
    private const val WRIST = 0
    private val PALM = intArrayOf(0, 5, 9, 13, 17)

    /** Hands with this many landmarks outside the frame are too cut off to trust. */
    private const val MAX_OUTSIDE = 4
    const val MIN_SCORE = 0.75f

    /**
     * @param xs,ys 21 landmarks, normalised 0..1, already mirrored so +x is the user's right.
     * @param aspect image width / height, used so lengths aren't skewed by the frame shape.
     * @param score MediaPipe's confidence that this really is a hand.
     * @return null for low-confidence or mostly-out-of-frame detections.
     */
    fun extract(xs: FloatArray, ys: FloatArray, aspect: Float, score: Float = 1f): HandSample? {
        if (xs.size < 21 || ys.size < 21) return null
        if (score < MIN_SCORE) return null
        var outside = 0
        for (i in 0 until 21) {
            if (xs[i] < -0.02f || xs[i] > 1.02f || ys[i] < -0.02f || ys[i] > 1.02f) outside++
        }
        if (outside > MAX_OUTSIDE) return null

        var cx = 0f
        var cy = 0f
        for (i in PALM) { cx += xs[i]; cy += ys[i] }
        cx /= PALM.size
        cy /= PALM.size

        fun d(a: Int, b: Int) = hypot((xs[a] - xs[b]) * aspect, ys[a] - ys[b])
        fun extended(tip: Int, pip: Int) = d(tip, WRIST) > d(pip, WRIST) * 1.15f
        val open = extended(8, 6) && extended(12, 10) && extended(16, 14) && extended(20, 18)

        return HandSample(cx, cy, open, size = d(WRIST, 9))
    }
}
