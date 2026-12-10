package com.mog30.pulselane.engine.judgment

import com.mog30.pulselane.engine.layout.FlickDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI

class JudgmentAndScoreTest {

    @Test
    fun tapNormalAndCriticalWindowsMatchExact60FpsFrames() {
        val target = 10.0
        // Normal tap: ±2.5f P, ±5f Gr, ±6.5f Go
        assertEquals(Judgment.PERFECT, SekaiWindow.TAP_NORMAL.judge(target + 2.4 / 60.0, target))
        assertEquals(Judgment.GREAT, SekaiWindow.TAP_NORMAL.judge(target + 3.0 / 60.0, target))
        assertEquals(Judgment.GOOD, SekaiWindow.TAP_NORMAL.judge(target + 6.0 / 60.0, target))
        assertEquals(Judgment.MISS, SekaiWindow.TAP_NORMAL.judge(target + 7.0 / 60.0, target))

        // Critical tap has wider perfect (±3.3f) and narrower great (±4.5f)
        assertEquals(Judgment.PERFECT, SekaiWindow.TAP_CRITICAL.judge(target + 3.2 / 60.0, target))
        assertEquals(Judgment.GREAT, SekaiWindow.TAP_CRITICAL.judge(target + 4.4 / 60.0, target))
        assertEquals(Judgment.GOOD, SekaiWindow.TAP_CRITICAL.judge(target + 5.0 / 60.0, target))

        // Asymmetric slide end: (-3.5f, +4.0f) P, (-6.5f, +8.0f) Gr, (-7.5f, +8.5f) Go
        assertEquals(Judgment.PERFECT, SekaiWindow.SLIDE_END_NORMAL.judge(target + 3.9 / 60.0, target))
        assertEquals(Judgment.GREAT, SekaiWindow.SLIDE_END_NORMAL.judge(target - 3.6 / 60.0, target))
        assertEquals(Judgment.GREAT, SekaiWindow.SLIDE_END_NORMAL.judge(target + 7.9 / 60.0, target))
        assertEquals(Judgment.GOOD, SekaiWindow.SLIDE_END_NORMAL.judge(target + 8.4 / 60.0, target))

        // Wrong-way flick downgrades PERFECT -> GREAT, keeps GREAT/GOOD unchanged
        assertEquals(Judgment.GREAT, SekaiWindow.FLICK_NORMAL.judgeWrongWay(target, target))
        assertEquals(Judgment.GOOD, SekaiWindow.FLICK_NORMAL.judgeWrongWay(target + 7.8 / 60.0, target))
    }

    @Test
    fun flickDirectionMatchingRespectsCameraAndStageRotation() {
        assertTrue(FlickMath.directionMatches(FlickDirection.UP_OMNI, -PI / 2.0))
        assertTrue(FlickMath.directionMatches(FlickDirection.UP_LEFT, PI * 0.5 + 1.0))
        assertFalse(FlickMath.directionMatches(FlickDirection.UP_LEFT, -PI * 0.5 + 1.0))

        // Rotating camera by +pi/2 shifts matching angle by -pi/2
        val targetUpRight = PI * 0.5 - 1.0
        assertTrue(
            FlickMath.directionMatches(
                direction = FlickDirection.UP_RIGHT,
                touchAngleRad = targetUpRight - PI * 0.5,
                cameraRotateRad = PI * 0.5,
            ),
        )
        assertEquals(FlickDirection.UP_RIGHT, FlickMath.mirrorDirection(FlickDirection.UP_LEFT))
    }

    @Test
    fun noteKindParsesRealAndFakeArchetypes() {
        val (tapKind, tapFake) = NoteKind.parseArchetype("CriticalFlickNote")!!
        assertEquals(NoteKind.CRIT_FLICK, tapKind)
        assertFalse(tapFake)
        assertTrue(tapKind.isCritical)
        assertTrue(tapKind.hasTapInput)
        assertTrue(tapKind.hasFlickInput)
        assertEquals(30, tapKind.weightedScoreMultiplier)
        assertEquals(-80, tapKind.missLifeDelta)

        val (fakeKind, isFake) = NoteKind.parseArchetype("FakeNormalHeadTapNote")!!
        assertEquals(NoteKind.NORM_HEAD_TAP, fakeKind)
        assertTrue(isFake)
        assertTrue(fakeKind.isHead)

        assertNotNull(NoteKind.parseArchetype("TransientHiddenTickNote"))
        assertEquals(0.0, NoteKind.DAMAGE.leniency, 0.0)
        assertEquals(-40, NoteKind.DAMAGE.missLifeDelta)
    }

    @Test
    fun scoreAndLifeEngineNormalizesAllPerfectAndTracksComboAndLife() {
        val kinds = List(150) { i ->
            when {
                i % 10 == 0 -> NoteKind.CRIT_FLICK
                i % 5 == 0 -> NoteKind.NORM_TICK
                else -> NoteKind.NORM_TAP
            }
        }
        val engine = ScoreAndLifeEngine.create(kinds, ScoreMode.WEIGHTED_COMBO, initialLife = 1000)

        for (k in kinds) {
            engine.recordJudgment(k, Judgment.PERFECT, errorSeconds = 0.005)
        }
        assertEquals(1_000_000, engine.normalizedScore)
        assertEquals(150, engine.combo)
        assertEquals(150, engine.maxCombo)
        assertEquals(1.0, engine.accuracy, 1e-9)
        assertEquals(5.0, engine.meanErrorMs, 1e-6)
        assertEquals(ClearStatus.ALL_PERFECT, engine.clearStatus)
        assertEquals(ScoreRank.S_PLUS, engine.rank)
        assertEquals(1000, engine.life)

        // Reset and test misses draining life to 0
        engine.reset()
        repeat(12) {
            engine.recordJudgment(NoteKind.NORM_TAP, Judgment.MISS)
        }
        assertEquals(40, engine.life) // 1000 - 12 * 80 = 40
        assertFalse(engine.isDead)
        engine.recordJudgment(NoteKind.NORM_TICK, Judgment.MISS) // -40 -> 0
        assertTrue(engine.isDead)
        assertEquals(0, engine.life)
        assertEquals(ClearStatus.FAILED, engine.clearStatus)
    }

    @Test
    fun comboMultiplierStepsEvery100AndCapsAt1000() {
        assertEquals(1.0, ScoreAndLifeEngine.comboMultiplier(0), 1e-9)
        assertEquals(1.0, ScoreAndLifeEngine.comboMultiplier(99), 1e-9)
        assertEquals(1.1, ScoreAndLifeEngine.comboMultiplier(100), 1e-9)
        assertEquals(1.5, ScoreAndLifeEngine.comboMultiplier(540), 1e-9)
        assertEquals(2.0, ScoreAndLifeEngine.comboMultiplier(1000), 1e-9)
        assertEquals(2.0, ScoreAndLifeEngine.comboMultiplier(2500), 1e-9)
    }
}
