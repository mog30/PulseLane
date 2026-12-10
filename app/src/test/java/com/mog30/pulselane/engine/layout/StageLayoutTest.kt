package com.mog30.pulselane.engine.layout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI

class StageLayoutTest {

    @Test
    fun approachAndInverseRoundTripAcrossTiltsAndCurves() {
        val configs = listOf(
            LayoutConfig(alternativeApproachCurve = false),
            LayoutConfig(alternativeApproachCurve = true),
            LayoutConfig(stageCover = 0.3, stageCoverCompensation = StageCoverCompensation.FIXED_ONLY),
        )
        val tilts = doubleArrayOf(0.0, 0.025, 0.05, 0.4, 1.0)
        val progresses = doubleArrayOf(0.0, 0.25, 0.5, 0.75, 1.0)

        for (cfg in configs) {
            val layout = StageLayout(cfg)
            for (tilt in tilts) {
                for (p in progresses) {
                    val travel = layout.approachAtTilt(p, tilt)
                    val back = layout.inverseApproachAtTilt(travel, tilt)
                    assertEquals("round-trip cfg=$cfg tilt=$tilt p=$p", p, back, 1e-4)
                }
                // Progress 1.0 always lands on judge depth 1.0
                assertEquals("judge depth at tilt=$tilt", 1.0, layout.approachAtTilt(1.0, tilt), 1e-9)
            }
        }
    }

    @Test
    fun touchToLaneInvertsProjectedPointsWithCameraRotationZoomAndStageTransform() {
        val layout = StageLayout(LayoutConfig(aspectRatio = 20.0 / 9.0, dynamicStages = true, hasStageTransforms = true))
        val camera = CameraState(
            lane = 1.5,
            size = 5.0,
            zoom = 1.25,
            zoomTargetX = 0.1,
            zoomTargetY = -0.2,
            zoomAnchorX = 0.0,
            zoomAnchorY = -0.5,
            rotate = PI / 7.0,
            stageTilt = 0.65,
        )
        layout.refreshLayout(camera)

        val camTransform = LayoutTransform()
        layout.snapshotCurrentTransform(camTransform)

        val stageTr = MutableStageTransform()
        layout.computeStageTransform(
            camera = camTransform,
            stageRotate = -PI / 10.0,
            xLaneTranslate = 1.2,
            yLaneTranslate = -0.4,
            maskLane = 0.5,
            centerWeight = 0.5,
            elevation = 0.8,
            out = stageTr,
        )
        val screenTr = StageScreenTransform()
        stageTr.toScreenTransform(screenTr)

        val pt = MutableVec2()
        for (lane in doubleArrayOf(-5.5, -2.0, 0.0, 2.75, 5.5)) {
            for (travel in doubleArrayOf(0.35, 0.7, 1.0)) {
                layout.transformedVecAt(lane, travel, pt)
                screenTr.applyInPlace(pt)
                val recovered = layout.touchToLane(pt.x, pt.y, screenTr)
                assertEquals("lane=$lane travel=$travel", lane, recovered, 1e-7)
            }
        }
    }

    @Test
    fun viewportScreenNdcConversionsRoundTrip() {
        val layout = StageLayout(LayoutConfig(aspectRatio = 2400.0 / 1080.0))
        val scr = MutableVec2()
        val vp = MutableVec2()
        val ndc = MutableVec2()

        layout.viewportToScreen(1200.0, 540.0, 2400.0, 1080.0, scr)
        assertEquals(0.0, scr.x, 1e-12)
        assertEquals(0.0, scr.y, 1e-12)

        layout.viewportToScreen(2400.0, 0.0, 2400.0, 1080.0, scr)
        layout.screenToNdc(scr.x, scr.y, ndc)
        assertEquals(1.0, ndc.x, 1e-12)
        assertEquals(1.0, ndc.y, 1e-12)

        layout.screenToViewport(scr.x, scr.y, 2400.0, 1080.0, vp)
        assertEquals(2400.0, vp.x, 1e-9)
        assertEquals(0.0, vp.y, 1e-9)
    }

    @Test
    fun computeHitboxContainsNoteCenterAndLeniencyMargin() {
        val layout = StageLayout(LayoutConfig(aspectRatio = 16.0 / 9.0))
        val camTr = LayoutTransform()
        layout.snapshotCurrentTransform(camTr)

        val hitbox = MutableHitbox()
        layout.computeHitbox(
            transform = camTr,
            lane = 0.0,
            size = 1.5,
            leniency = 1.0,
            yOffset = 0.0,
            stageTransform = StageScreenTransform.IDENTITY,
            out = hitbox,
        )

        val center = MutableVec2()
        layout.transformedVecAt(0.0, 1.0, center)
        assertTrue(hitbox.containsPoint(center.x, center.y))
        assertEquals(0.0, hitbox.closenessScore(center.x, center.y), 1e-9)

        // Inside leniency margin (lane 2.4 <= 1.5 + 1.0)
        val withinMargin = MutableVec2()
        layout.transformedVecAt(2.4, 1.0, withinMargin)
        assertTrue(hitbox.containsPoint(withinMargin.x, withinMargin.y))

        // Outside leniency margin (lane 2.8 > 2.5)
        val outside = MutableVec2()
        layout.transformedVecAt(2.8, 1.0, outside)
        assertFalse(hitbox.containsPoint(outside.x, outside.y))
    }

    @Test
    fun noteThreeSliceLayoutIsContiguous() {
        val layout = StageLayout(LayoutConfig(aspectRatio = 16.0 / 9.0))
        val qL = MutableQuad()
        val qM = MutableQuad()
        val qR = MutableQuad()
        layout.layoutRegularNoteBodySlices(lane = 0.0, size = 2.0, travel = 1.0, outLeft = qL, outMid = qM, outRight = qR)

        assertEquals(qL.br.x, qM.bl.x, 1e-12)
        assertEquals(qL.tr.x, qM.tl.x, 1e-12)
        assertEquals(qM.br.x, qR.bl.x, 1e-12)
        assertEquals(qM.tr.x, qR.tl.x, 1e-12)
        assertTrue(qL.bl.x < qL.br.x)
        assertTrue(qM.bl.x < qM.br.x)
        assertTrue(qR.bl.x < qR.br.x)
    }
}
