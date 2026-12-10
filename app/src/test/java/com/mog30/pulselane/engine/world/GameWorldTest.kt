package com.mog30.pulselane.engine.world

import com.mog30.pulselane.core.model.chart.Chart
import com.mog30.pulselane.core.model.chart.ChartBpm
import com.mog30.pulselane.core.model.chart.ChartConnectorEase
import com.mog30.pulselane.core.model.chart.ChartConnectorType
import com.mog30.pulselane.core.model.chart.ChartFlickDirection
import com.mog30.pulselane.core.model.chart.ChartNote
import com.mog30.pulselane.core.model.chart.ChartNoteType
import com.mog30.pulselane.engine.judgment.ClearStatus
import com.mog30.pulselane.engine.judgment.Judgment
import com.mog30.pulselane.engine.judgment.MutableTouch
import com.mog30.pulselane.engine.judgment.NoteKind
import com.mog30.pulselane.engine.layout.MutableVec2
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class GameWorldTest {

    private fun sampleMixedChart(): Chart = Chart(
        bpms = listOf(ChartBpm(beat = 0.0, bpm = 120.0)), // 0.5s per beat
        slides = listOf(
            // Simultaneous taps at beat 2.0 (t = 1.0s): left=-4..(-2) (lane -3), right=2..4 (lane +3)
            listOf(
                ChartNote(groupId = ChartNote.DEFAULT_GROUP_ID, beat = 2.0, left = -4.0, size = 2.0),
            ),
            listOf(
                ChartNote(groupId = ChartNote.DEFAULT_GROUP_ID, beat = 2.0, left = 2.0, size = 2.0, isCritical = true),
            ),
            // Directional UP_LEFT flick at beat 4.0 (t = 2.0s), lane 0
            listOf(
                ChartNote(
                    groupId = ChartNote.DEFAULT_GROUP_ID,
                    beat = 4.0,
                    left = -1.0,
                    size = 2.0,
                    flickDirection = ChartFlickDirection.UP_LEFT,
                ),
            ),
            // Active slide from beat 6.0 (t = 3.0s, lane -2) to beat 8.0 (t = 4.0s, lane +2)
            listOf(
                ChartNote(
                    groupId = ChartNote.DEFAULT_GROUP_ID,
                    beat = 6.0,
                    left = -3.0,
                    size = 2.0,
                    connectorType = ChartConnectorType.ACTIVE,
                    connectorEase = ChartConnectorEase.LINEAR,
                ),
                ChartNote(
                    groupId = ChartNote.DEFAULT_GROUP_ID,
                    beat = 8.0,
                    left = 1.0,
                    size = 2.0,
                ),
            ),
            // Damage note at beat 10.0 (t = 5.0s), lane 0
            listOf(
                ChartNote(
                    groupId = ChartNote.DEFAULT_GROUP_ID,
                    beat = 10.0,
                    left = -1.0,
                    size = 2.0,
                    noteType = ChartNoteType.DAMAGE,
                ),
            ),
        ),
    )

    @Test
    fun autoPlayCompletesFullChartWithAllPerfect1000000Score() {
        val world = GameWorld.fromChart(
            chart = sampleMixedChart(),
            config = GameWorldConfig(autoPlay = true),
        )
        assertTrue(world.difficulty.rating > 0.0)
        assertTrue(world.simLines.isNotEmpty())
        assertTrue(world.connectors.isNotEmpty())

        var sawLevelComplete = false
        val dt = 1.0 / 60.0
        var t = 0.0
        while (t <= 6.0) {
            world.step(now = t, dt = dt)
            for (i in 0 until world.events.count) {
                if (world.events.get(i).type == GameEventType.LEVEL_COMPLETE) {
                    sawLevelComplete = true
                }
            }
            t += dt
        }

        assertTrue(world.isFinished)
        assertTrue(sawLevelComplete)
        assertEquals(1_000_000, world.scoreAndLife.normalizedScore)
        assertEquals(ClearStatus.ALL_PERFECT, world.scoreAndLife.clearStatus)
        assertEquals(0, world.scoreAndLife.missCount)
        assertEquals(world.scoreAndLife.totalScoredNotes, world.scoreAndLife.perfectCount)
    }

    @Test
    fun manualTouchesJudgeSimTapsFlicksCurvedSlideAndDodgedDamage() {
        val world = GameWorld.fromChart(
            chart = sampleMixedChart(),
            config = GameWorldConfig(autoPlay = false),
        )
        val screenPtA = MutableVec2()
        val screenPtB = MutableVec2()
        val touches = Array(4) { MutableTouch() }
        val dt = 1.0 / 60.0

        // Advance to t = 0.8s: SimLine for beat 2.0 (t=1.0s) should be visible
        world.step(now = 0.8, dt = dt)
        assertTrue(world.simLines[0].visible)

        // Frame at t = 1.0s: tap both simultaneous notes at lane -3 and lane +3
        world.layout.transformedVecAt(-3.0, 1.0, screenPtA)
        world.layout.transformedVecAt(3.0, 1.0, screenPtB)
        touches[0].setMotion(
            id = 1, x = screenPtA.x, y = screenPtA.y, prevX = screenPtA.x, prevY = screenPtA.y,
            startX = screenPtA.x, startY = screenPtA.y, time = 1.0, startTime = 1.0, dt = dt,
            started = true, ended = false,
        )
        touches[1].setMotion(
            id = 2, x = screenPtB.x, y = screenPtB.y, prevX = screenPtB.x, prevY = screenPtB.y,
            startX = screenPtB.x, startY = screenPtB.y, time = 1.0, startTime = 1.0, dt = dt,
            started = true, ended = false,
        )
        world.step(now = 1.0, dt = dt, rawTouches = touches, rawTouchCount = 2)
        assertEquals(2, world.scoreAndLife.perfectCount)
        assertFalse(world.simLines[0].visible)

        // Frame at t = 1.99s: tap UP_LEFT flick at lane 0, then flick UP_LEFT at t = 2.00s
        world.layout.transformedVecAt(0.0, 1.0, screenPtA)
        touches[0].setMotion(
            id = 3, x = screenPtA.x, y = screenPtA.y, prevX = screenPtA.x, prevY = screenPtA.y,
            startX = screenPtA.x, startY = screenPtA.y, time = 1.99, startTime = 1.99, dt = dt,
            started = true, ended = false,
        )
        world.step(now = 1.99, dt = dt, rawTouches = touches, rawTouchCount = 1)

        val flickAngle = PI * 0.5 + 1.0 // exact UP_LEFT target angle
        val flickDist = world.layout.flickSpeedThreshold * dt * 2.0
        touches[0].setMotion(
            id = 3,
            x = screenPtA.x + cos(flickAngle) * flickDist,
            y = screenPtA.y + sin(flickAngle) * flickDist,
            prevX = screenPtA.x,
            prevY = screenPtA.y,
            startX = screenPtA.x,
            startY = screenPtA.y,
            time = 2.00,
            startTime = 1.99,
            dt = dt,
            started = false,
            ended = false,
        )
        world.step(now = 2.00, dt = dt, rawTouches = touches, rawTouchCount = 1)
        assertEquals(3, world.scoreAndLife.perfectCount)

        // Curved/linear slide from t=3.0 (lane -2) to t=4.0 (lane +2): tap head, slide along, release at t=4.0
        var t = 3.0
        while (t <= 4.0001) {
            val frac = ((t - 3.0) / 1.0).coerceIn(0.0, 1.0)
            val lane = -2.0 + 4.0 * frac
            world.layout.transformedVecAt(lane, 1.0, screenPtA)
            val isStart = t == 3.0
            val isEnd = t + dt > 4.0001
            touches[0].setMotion(
                id = 4, x = screenPtA.x, y = screenPtA.y, prevX = screenPtA.x, prevY = screenPtA.y,
                startX = screenPtA.x, startY = screenPtA.y, time = t, startTime = 3.0, dt = dt,
                started = isStart, ended = isEnd,
            )
            world.step(now = t, dt = dt, rawTouches = touches, rawTouchCount = 1)
            t += dt
        }
        assertEquals(0, world.scoreAndLife.missCount)

        // Dodge damage note at t = 5.0 (no touches) -> expires as PERFECT
        world.step(now = 5.0, dt = dt)
        world.step(now = 5.1, dt = dt)
        world.step(now = 5.6, dt = dt)

        assertTrue(world.isFinished)
        assertEquals(ClearStatus.ALL_PERFECT, world.scoreAndLife.clearStatus)
        assertEquals(1_000_000, world.scoreAndLife.normalizedScore)
    }

    @Test
    fun wrongWayFlickDowngradesToGreatAndTouchingDamageDrainsLifeAndResetClearsState() {
        val world = GameWorld.fromChart(
            chart = sampleMixedChart(),
            config = GameWorldConfig(autoPlay = false),
        )
        val pt = MutableVec2()
        val touches = arrayOf(MutableTouch())
        val dt = 1.0 / 60.0

        // Skip beat 2.0 taps -> 2 late misses (-160 HP -> 840 HP)
        world.step(now = 1.5, dt = dt)
        assertEquals(2, world.scoreAndLife.missCount)
        assertEquals(840, world.scoreAndLife.life)

        // Flick beat 4.0 (UP_LEFT) in WRONG direction (DOWN_RIGHT = -pi/2 + 1) -> downgraded to GREAT!
        world.layout.transformedVecAt(0.0, 1.0, pt)
        touches[0].setMotion(
            id = 10, x = pt.x, y = pt.y, prevX = pt.x, prevY = pt.y,
            startX = pt.x, startY = pt.y, time = 2.0, startTime = 2.0, dt = dt,
            started = true, ended = false,
        )
        world.step(now = 2.0, dt = dt, rawTouches = touches, rawTouchCount = 1)

        val wrongAngle = -PI * 0.5 + 1.0
        val dist = world.layout.flickSpeedThreshold * dt * 2.0
        touches[0].setMotion(
            id = 10,
            x = pt.x + cos(wrongAngle) * dist,
            y = pt.y + sin(wrongAngle) * dist,
            prevX = pt.x,
            prevY = pt.y,
            startX = pt.x,
            startY = pt.y,
            time = 2.01,
            startTime = 2.0,
            dt = dt,
            started = false,
            ended = false,
        )
        world.step(now = 2.01, dt = dt, rawTouches = touches, rawTouchCount = 1)
        assertEquals(1, world.scoreAndLife.greatCount)

        // Touch the damage note at t = 5.0 -> MISS and -40 HP
        val lifeBeforeDamage = world.scoreAndLife.life
        world.layout.transformedVecAt(0.0, 1.0, pt)
        touches[0].setMotion(
            id = 11, x = pt.x, y = pt.y, prevX = pt.x, prevY = pt.y,
            startX = pt.x, startY = pt.y, time = 5.0, startTime = 5.0, dt = dt,
            started = true, ended = false,
        )
        world.step(now = 5.0, dt = dt, rawTouches = touches, rawTouchCount = 1)
        val dmgNote = world.notes.first { it.kind == NoteKind.DAMAGE }
        assertEquals(Judgment.MISS, dmgNote.judgment)
        assertTrue(world.scoreAndLife.life < lifeBeforeDamage)

        // Reset restores clean initial state
        world.reset()
        assertEquals(1000, world.scoreAndLife.life)
        assertEquals(0, world.scoreAndLife.totalJudged)
        assertFalse(world.isFinished)
        assertTrue(world.notes.all { !it.judged && !it.despawned })
    }
}
