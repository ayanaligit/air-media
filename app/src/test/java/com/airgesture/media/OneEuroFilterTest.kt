package com.airgesture.media

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class OneEuroFilterTest {

    @Test fun stillHandJitterIsReduced() {
        val rnd = Random(7)
        val f = OneEuroFilter()
        val raw = (0 until 100).map { 0.5 + (rnd.nextDouble() - 0.5) * 0.02 }
        val out = raw.mapIndexed { i, x -> f.filter(i * 33L, x) }
        fun spread(v: List<Double>) = v.drop(20).let { s -> s.maxOrNull()!! - s.minOrNull()!! }
        assertTrue("filtered spread ${spread(out)} vs raw ${spread(raw)}", spread(out) < spread(raw) * 0.5)
    }

    @Test fun fastSwipeIsFollowedClosely() {
        val f = OneEuroFilter()
        // 1.5 frame-widths per second for 10 frames at 30 fps
        var last = 0.0
        var lastRaw = 0.0
        for (i in 0..10) {
            lastRaw = 0.3 + 1.5 * i * 0.033
            last = f.filter(i * 33L, lastRaw)
        }
        assertTrue("lag ${lastRaw - last}", abs(lastRaw - last) < 0.06)
    }

    @Test fun smootherResetsAfterHandLeaves() {
        val s = HandSmoother()
        s.apply(0, HandSample(0.2f, 0.2f, false))
        s.apply(33, HandSample(0.2f, 0.2f, false))
        // hand reappears far away after a gap: no gliding from the old spot
        val h = s.apply(1000, HandSample(0.8f, 0.8f, false))!!
        assertTrue(abs(h.x - 0.8f) < 1e-4f)
    }
}
