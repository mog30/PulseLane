package com.mog30.pulselane.engine.math

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EaseTypeTest {

    @Test
    fun all42CodesRoundTrip() {
        assertEquals(42, EaseType.entries.size)
        for (i in 0..41) {
            val ease = EaseType.fromCode(i)
            assertEquals(i, ease.code)
        }
        assertEquals(EaseType.NONE, EaseType.fromCode(-1))
        assertEquals(EaseType.NONE, EaseType.fromCode(999))
    }

    @Test
    fun curvedEasesHitExactEndpointsAndMidpointSymmetry() {
        val curved = EaseType.entries.filter { it == EaseType.LINEAR || it.isCurved }
        for (ease in curved) {
            assertEquals("f(0) for $ease", 0.0, Easing.evaluate(ease, 0.0), 1e-6)
            assertEquals("f(1) for $ease", 1.0, Easing.evaluate(ease, 1.0), 1e-6)
            // Clamping outside [0, 1]
            assertEquals("f(-0.5) for $ease", 0.0, Easing.evaluate(ease, -0.5), 1e-6)
            assertEquals("f(1.5) for $ease", 1.0, Easing.evaluate(ease, 1.5), 1e-6)
        }

        // Complement symmetry: f(ease, x) + f(complement, 1 - x) == 1.0 for monotonic families
        val samples = doubleArrayOf(0.1, 0.25, 0.4, 0.5, 0.75, 0.9)
        for (ease in EaseType.entries) {
            if (!ease.isCurved || ease.overshoot() > 0.0) continue
            val comp = ease.complement()
            for (x in samples) {
                val lhs = Easing.evaluate(ease, x)
                val rhs = 1.0 - Easing.evaluate(comp, 1.0 - x)
                assertEquals("complement symmetry $ease vs $comp at $x", rhs, lhs, 1e-9)
            }
        }
    }

    @Test
    fun stepEasesAndInOutStepToleranceWork() {
        assertTrue(EaseType.NONE.isStep)
        assertTrue(EaseType.IN_STEP.isStep)
        assertTrue(EaseType.OUT_STEP.isStep)
        assertTrue(EaseType.IN_OUT_STEP.isStep)
        assertTrue(EaseType.OUT_IN_STEP.isStep)
        assertFalse(EaseType.LINEAR.isStep)

        assertEquals(0.0, Easing.evaluate(EaseType.IN_STEP, 0.5), 0.0)
        assertEquals(1.0, Easing.evaluate(EaseType.OUT_STEP, 0.5), 0.0)
        assertEquals(0.5, Easing.evaluate(EaseType.OUT_IN_STEP, 0.5), 0.0)
        assertEquals(0.0, Easing.evaluate(EaseType.IN_OUT_STEP, 0.49), 0.0)
        assertEquals(1.0, Easing.evaluate(EaseType.IN_OUT_STEP, 0.5), 0.0)

        // Exact right/left limit at jump midpoint
        assertEquals(1.0, Easing.eventProgress(EaseType.IN_OUT_STEP, 2.0, 1.0, 3.0, rightLimit = true, exact = true), 0.0)
        assertEquals(0.0, Easing.eventProgress(EaseType.IN_OUT_STEP, 2.0, 1.0, 3.0, rightLimit = false, exact = true), 0.0)
    }

    @Test
    fun overshootBoundsMatchNextSekai() {
        assertEquals(0.101, EaseType.IN_BACK.overshoot(), 0.0)
        assertEquals(0.101, EaseType.OUT_IN_BACK.overshoot(), 0.0)
        assertEquals(0.374, EaseType.IN_ELASTIC.overshoot(), 0.0)
        assertEquals(0.374, EaseType.OUT_IN_ELASTIC.overshoot(), 0.0)
        assertEquals(0.0, EaseType.IN_CIRC.overshoot(), 0.0)
        assertEquals(0.0, EaseType.LINEAR.overshoot(), 0.0)
        assertEquals(EaseType.OUT_STEP, EaseType.NONE.complement())
    }

    @Test
    fun preemptTimeMatchesNextSekaiEndpoints() {
        assertEquals(4.0, MathUtils.preemptTime(1.0), 1e-9)
        assertEquals(0.35, MathUtils.preemptTime(12.0), 1e-9)
        assertEquals(4.0, MathUtils.preemptTime(0.5), 1e-9) // clamped to 1.0
        assertEquals(0.35, MathUtils.preemptTime(15.0), 1e-9) // clamped to 12.0

        val raw10 = MathUtils.preemptTime(10.0, approachStart = 0.25, compensateFixedCover = false)
        val comp10 = MathUtils.preemptTime(10.0, approachStart = 0.25, compensateFixedCover = true)
        assertEquals(raw10 * 0.75, comp10, 1e-9)
    }
}
