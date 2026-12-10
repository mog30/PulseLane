package com.mog30.pulselane.engine.timing

import com.mog30.pulselane.engine.math.EaseType
import org.junit.Assert.assertEquals
import org.junit.Test

class TimeScaleMathTest {

    private fun numericalIntegral(
        v0: Double,
        v1: Double,
        ease: EaseType,
        start: Double,
        end: Double,
        left: Double,
        right: Double,
        steps: Int = 10_000,
    ): Double {
        val h = (right - left) / steps
        var sum = 0.0
        for (i in 0 until steps) {
            val mid = left + (i + 0.5) * h
            sum += TimeScaleMath.speedAt(v0, v1, ease, start, end, mid) * h
        }
        return sum
    }

    @Test
    fun timePositionPreservesSmallDifferencesAtLargeMagnitude() {
        val base = TimePosition.of(10_000_000.0)
        val shifted = base.add(0.000125)
        assertEquals(0.000125, shifted.difference(base), 1e-12)

        val neg = TimePosition.of(5.0).add(-0.75).add(-0.5)
        assertEquals(3.75, neg.toDouble(), 1e-12)

        val mut = MutableTimePosition()
        mut.set(10_000_000.0)
        mut.addInPlace(0.000125)
        assertEquals(0.000125, mut.difference(base.whole, base.fraction), 1e-12)
    }

    @Test
    fun analyticalIntegrationMatchesRiemannSumAcrossAllSupportedEases() {
        val supportedEases = EaseType.entries.filter { it.overshoot() == 0.0 }
        val start = 2.0
        val end = 6.0

        for (ease in supportedEases) {
            // Rising speed curve
            val fullRising = TimeScaleMath.integrateTimes(0.5, 2.5, ease, start, end, start, end)
            val refRising = numericalIntegral(0.5, 2.5, ease, start, end, start, end)
            assertEquals("rising full $ease", refRising, fullRising, 1e-3)

            // Falling speed curve crossing midpoint
            val partialFalling = TimeScaleMath.integrateTimes(3.0, -1.0, ease, start, end, 2.7, 5.1)
            val refFalling = numericalIntegral(3.0, -1.0, ease, start, end, 2.7, 5.1)
            assertEquals("falling partial $ease", refFalling, partialFalling, 1e-3)

            // Reversed bounds negate the integral
            val reversed = TimeScaleMath.integrateTimes(3.0, -1.0, ease, start, end, 5.1, 2.7)
            assertEquals("reverse orientation $ease", -partialFalling, reversed, 1e-12)
        }

        // Exact closed-form check for discontinuous IN_OUT_STEP: 1.3 * 3.0 + 1.1 * (-1.0) = 2.8
        assertEquals(2.8, TimeScaleMath.integrateTimes(3.0, -1.0, EaseType.IN_OUT_STEP, 2.0, 6.0, 2.7, 5.1), 1e-12)
    }

    @Test
    fun speedAtMatchesEndpointsAndFallingMidpoint() {
        assertEquals(2.0, TimeScaleMath.speedAt(2.0, 0.5, EaseType.IN_QUAD, 1.0, 5.0, 0.0), 1e-9)
        assertEquals(0.5, TimeScaleMath.speedAt(2.0, 0.5, EaseType.IN_QUAD, 1.0, 5.0, 6.0), 1e-9)
        assertEquals(2.0, TimeScaleMath.speedAt(2.0, 0.5, EaseType.NONE, 1.0, 5.0, 3.0), 1e-9)

        // Falling curve at exact midpoint keeps direct u = 0.5 evaluation
        val midSpeed = TimeScaleMath.speedAt(2.0, 0.0, EaseType.IN_QUAD, 0.0, 4.0, 2.0)
        assertEquals(1.5, midSpeed, 1e-9)
    }
}
