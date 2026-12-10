package com.mog30.pulselane.engine.judgment

import com.mog30.pulselane.engine.layout.MutableQuad
import com.mog30.pulselane.engine.layout.StageLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InputAssignmentSolverTest {

    private fun makeCandidate(
        noteId: Int,
        kind: NoteKind,
        centerX: Double,
        halfW: Double,
        targetTime: Double,
        connectorBounds: MutableQuad? = null,
    ): InputNoteCandidate {
        val c = InputNoteCandidate(
            noteId = noteId,
            kind = kind,
            targetTime = targetTime,
            windowStart = targetTime - 0.12,
            windowEnd = targetTime + 0.12,
            activeConnectorBounds = connectorBounds,
        )
        c.hitbox.targetL.set(centerX - halfW, 0.0)
        c.hitbox.targetR.set(centerX + halfW, 0.0)
        c.hitbox.bounds.set(
            blX = centerX - halfW - 0.2, blY = -0.5,
            brX = centerX + halfW + 0.2, brY = -0.5,
            tlX = centerX - halfW - 0.2, tlY = 0.5,
            trX = centerX + halfW + 0.2, trY = 0.5,
        )
        return c
    }

    @Test
    fun overlappingSimultaneousTapsAssignToClosestNotesWithoutConflict() {
        val solver = InputAssignmentSolver()
        val rawTouches = arrayOf(
            MutableTouch(id = 1, x = -0.35, y = 0.0, time = 1.0, startTime = 1.0, started = true),
            MutableTouch(id = 2, x = 0.35, y = 0.0, time = 1.0, startTime = 1.0, started = true),
        )
        solver.beginFrame(rawTouches, rawTouchCount = 2, fieldH = 2.0, applyEdgeCorrection = false)

        // Two overlapping hitboxes around x = -0.25 and x = +0.25
        val candidates = arrayOf(
            makeCandidate(noteId = 10, kind = NoteKind.NORM_TAP, centerX = -0.25, halfW = 0.3, targetTime = 1.0),
            makeCandidate(noteId = 20, kind = NoteKind.NORM_TAP, centerX = 0.25, halfW = 0.3, targetTime = 1.0),
        )

        solver.preassignTaps(now = 1.0, wScale = 0.2, candidates = candidates, candidateCount = 2)

        assertEquals(1, candidates[0].capturedTouchId)
        assertEquals(2, candidates[1].capturedTouchId)
        assertFalse(solver.isAllowedEmpty(1))
        assertFalse(solver.isAllowedEmpty(2))
        // Non-head taps enforce 0.25s release lockout
        assertFalse(solver.isAllowedRelease(1, targetTime = 1.15))
        assertTrue(solver.isAllowedRelease(1, targetTime = 1.25))
    }

    @Test
    fun releaseLockoutPreventsAccidentalSlideReleaseUnlessLastFingerLifts() {
        val solver = InputAssignmentSolver()
        val connectorQuad = MutableQuad().set(-1.0, -0.5, 1.0, -0.5, -1.0, 0.5, 1.0, 0.5)

        // Frame 1: finger 1 taps a normal tap note at t=1.0 -> gets release lockout until 1.25; finger 2 holds slide
        val frame1 = arrayOf(
            MutableTouch(id = 1, x = 0.0, y = 0.0, time = 1.0, startTime = 1.0, started = true, ended = false),
            MutableTouch(id = 2, x = 0.2, y = 0.0, time = 1.0, startTime = 0.5, started = false, ended = false),
        )
        solver.beginFrame(frame1, 2, fieldH = 2.0, applyEdgeCorrection = false)
        val tapCandidates = arrayOf(
            makeCandidate(noteId = 1, kind = NoteKind.NORM_TAP, centerX = 0.0, halfW = 0.3, targetTime = 1.0),
        )
        solver.preassignTaps(now = 1.0, wScale = 0.2, candidates = tapCandidates, candidateCount = 1)
        assertEquals(1, tapCandidates[0].capturedTouchId)

        // Frame 2 (t=1.10): finger 1 lifts while finger 2 STILL holds the slide connector -> lockout blocks release!
        val frame2 = arrayOf(
            MutableTouch(id = 1, x = 0.0, y = 0.0, time = 1.10, startTime = 1.0, started = false, ended = true),
            MutableTouch(id = 2, x = 0.2, y = 0.0, time = 1.10, startTime = 0.5, started = false, ended = false),
        )
        solver.beginFrame(frame2, 2, fieldH = 2.0, applyEdgeCorrection = false)
        val relCandidate = arrayOf(
            makeCandidate(
                noteId = 2,
                kind = NoteKind.NORM_TAIL_RELEASE,
                centerX = 0.0,
                halfW = 0.4,
                targetTime = 1.12,
                connectorBounds = connectorQuad,
            ),
        )
        solver.preassignReleases(now = 1.10, wScale = 0.2, candidates = relCandidate, candidateCount = 1)
        assertEquals(InputNoteCandidate.NO_TOUCH_ID, relCandidate[0].capturedTouchId)

        // Frame 3 (t=1.11): only finger 1 lifts (no other ongoing finger on connector) -> lockout bypassed!
        val frame3 = arrayOf(
            MutableTouch(id = 1, x = 0.0, y = 0.0, time = 1.11, startTime = 1.0, started = false, ended = true),
        )
        solver.beginFrame(frame3, 1, fieldH = 2.0, applyEdgeCorrection = false)
        solver.preassignReleases(now = 1.11, wScale = 0.2, candidates = relCandidate, candidateCount = 1)
        assertEquals(1, relCandidate[0].capturedTouchId)
    }

    @Test
    fun edgeTouchCorrectionClampsVerticalCoordinateToFieldHeight() {
        val solver = InputAssignmentSolver()
        val raw = arrayOf(
            MutableTouch(id = 7, x = 0.0, y = -1.2, prevY = -1.1, startY = -1.3, time = 1.0, started = true),
        )
        solver.beginFrame(raw, 1, fieldH = 1.6, applyEdgeCorrection = true)
        assertEquals(-0.8, solver.processedTouches[0].y, 1e-12)
        assertEquals(-0.8, solver.processedTouches[0].startY, 1e-12)
        assertEquals(0.0, solver.processedTouches[0].deltaY, 1e-12)
    }
}
