package com.airgesture.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HandFeaturesTest {

    /** Upright hand with the wrist at (wx, 0.8) and knuckles at y = 0.6. */
    private fun hand(othersExtended: Boolean, wx: Float = 0.5f): Pair<FloatArray, FloatArray> {
        val xs = FloatArray(21)
        val ys = FloatArray(21)
        fun set(i: Int, x: Float, y: Float) { xs[i] = x - 0.5f + wx; ys[i] = y }
        set(0, 0.5f, 0.8f)
        set(1, 0.42f, 0.75f); set(2, 0.38f, 0.7f); set(3, 0.36f, 0.66f); set(4, 0.35f, 0.62f)
        val knuckleX = floatArrayOf(0.44f, 0.49f, 0.54f, 0.59f)
        for (f in 0 until 4) {
            val mcp = 5 + f * 4
            val kx = knuckleX[f]
            set(mcp, kx, 0.6f)
            if (othersExtended || f == 0) {
                set(mcp + 1, kx, 0.52f); set(mcp + 2, kx, 0.47f); set(mcp + 3, kx, 0.43f)
            } else {
                set(mcp + 1, kx, 0.55f); set(mcp + 2, kx, 0.6f); set(mcp + 3, kx, 0.66f)
            }
        }
        return xs to ys
    }

    @Test fun openPalmIsFlagged() {
        val (xs, ys) = hand(othersExtended = true)
        assertTrue(HandFeatures.extract(xs, ys, 0.75f)!!.openPalm)
    }

    @Test fun fistIsNotOpenPalm() {
        val (xs, ys) = hand(othersExtended = false)
        assertFalse(HandFeatures.extract(xs, ys, 0.75f)!!.openPalm)
    }

    @Test fun anyHandShapeIsTracked() {
        val (xs, ys) = hand(othersExtended = false)
        val s = HandFeatures.extract(xs, ys, 0.75f)!!
        assertEquals(0.512f, s.x, 0.01f)
        assertEquals(0.64f, s.y, 0.01f)
    }

    @Test fun lowConfidenceIsIgnored() {
        val (xs, ys) = hand(othersExtended = true)
        org.junit.Assert.assertNull(HandFeatures.extract(xs, ys, 0.75f, score = 0.5f))
    }

    @Test fun mostlyOutOfFrameIsIgnored() {
        val (xs, ys) = hand(othersExtended = true, wx = 1.1f)   // hand hanging off the right edge
        org.junit.Assert.assertNull(HandFeatures.extract(xs, ys, 0.75f))
    }

    @Test fun sizeIsWristToMiddleKnuckle() {
        val (xs, ys) = hand(othersExtended = true)
        assertEquals(0.2f, HandFeatures.extract(xs, ys, 1f)!!.size, 0.005f)
    }

    @Test fun movingWholeHandMovesSignal() {
        val (ax, ay) = hand(true, wx = 0.3f)
        val (bx, by) = hand(true, wx = 0.7f)
        val a = HandFeatures.extract(ax, ay, 0.75f)!!
        val b = HandFeatures.extract(bx, by, 0.75f)!!
        assertEquals(0.4f, b.x - a.x, 1e-4f)
    }
}
