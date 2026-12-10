package com.mog30.pulselane.engine.layout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI

class Geometry2DTest {

    @Test
    fun vec2RotationAndOrthogonalAreExact() {
        val v = MutableVec2(3.0, 4.0)
        assertEquals(5.0, v.magnitude(), 1e-12)

        v.orthogonalInPlace()
        assertEquals(-4.0, v.x, 1e-12)
        assertEquals(3.0, v.y, 1e-12)

        val unit = MutableVec2(1.0, 0.0).rotateInPlace(PI * 0.5)
        assertEquals(0.0, unit.x, 1e-12)
        assertEquals(1.0, unit.y, 1e-12)
    }

    @Test
    fun quadContainsPointWorksForBothCcwAndCwWinding() {
        val ccw = MutableQuad().set(
            blX = -1.0, blY = -1.0,
            brX = 1.0, brY = -1.0,
            tlX = -1.0, tlY = 1.0,
            trX = 1.0, trY = 1.0,
        )
        assertTrue(ccw.containsPoint(0.0, 0.0))
        assertTrue(ccw.containsPoint(1.0, 1.0))
        assertFalse(ccw.containsPoint(1.1, 0.0))

        // Flipped winding (mirrored horizontally)
        val cw = MutableQuad().set(
            blX = 1.0, blY = -1.0,
            brX = -1.0, brY = -1.0,
            tlX = 1.0, tlY = 1.0,
            trX = -1.0, trY = 1.0,
        )
        assertTrue(cw.containsPoint(0.0, 0.0))
        assertFalse(cw.containsPoint(0.0, -1.5))
    }

    @Test
    fun stageScreenTransformInverseAndRankOnePseudoinverse() {
        val tr = MutableStageTransform(sr = 0.4, px = 0.2, py = -0.3, tx = 0.5, ty = -0.1)
        val screenTr = StageScreenTransform()
        tr.toScreenTransform(screenTr)

        val forward = MutableVec2()
        val back = MutableVec2()
        screenTr.apply(1.25, -0.75, forward)
        screenTr.applyInverse(forward.x, forward.y, back)
        assertEquals(1.25, back.x, 1e-10)
        assertEquals(-0.75, back.y, 1e-10)

        // Degenerate rank-1 projection onto x-axis: y' = 0, x' = 2*x + 1
        val flat = StageScreenTransform(a00 = 2.0, a01 = 0.0, a02 = 1.0, a10 = 0.0, a11 = 0.0, a12 = 0.0)
        flat.applyInverse(5.0, 99.0, back)
        assertEquals(2.0, back.x, 1e-10)
        assertEquals(0.0, back.y, 1e-10)
    }

    @Test
    fun hitboxClosenessScoreMeasuresNegativeDistanceToSegment() {
        val hb = MutableHitbox()
        hb.targetL.set(-2.0, 0.0)
        hb.targetR.set(2.0, 0.0)

        assertEquals(0.0, hb.closenessScore(0.5, 0.0), 1e-12)
        assertEquals(-3.0, hb.closenessScore(0.0, 3.0), 1e-12)
        assertEquals(-5.0, hb.closenessScore(5.0, 4.0), 1e-12) // dist to (2,0) is sqrt(9+16)=5
    }
}
