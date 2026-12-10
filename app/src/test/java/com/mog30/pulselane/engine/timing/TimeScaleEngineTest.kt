package com.mog30.pulselane.engine.timing

import com.mog30.pulselane.core.model.sonolus.EntityDataEntryJson
import com.mog30.pulselane.core.model.sonolus.LevelDataEntityJson
import com.mog30.pulselane.core.model.sonolus.LevelDataJson
import com.mog30.pulselane.engine.math.EaseType
import com.mog30.pulselane.engine.math.MathUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TimeScaleEngineTest {

    private val bpm120 = BpmTimeline.fromPoints(listOf(BpmChangePoint(0.0, 120.0))) // 0.5s per beat

    @Test
    fun constantAndNegativeTimeScaleDistancesMatchExactIntegration() {
        // beat 0 (t=0): speed 2.0
        // beat 4 (t=2): speed -1.0
        // beat 6 (t=3): speed 1.0
        val engine = TimeScaleEngine.fromSpecs(
            specs = listOf(
                TimeScaleGroupSpec(
                    name = "main",
                    events = listOf(
                        TimeScaleEventSpec(beat = 0.0, timeScale = 2.0, ease = EaseType.NONE),
                        TimeScaleEventSpec(beat = 4.0, timeScale = -1.0, ease = EaseType.NONE),
                        TimeScaleEventSpec(beat = 6.0, timeScale = 1.0, ease = EaseType.NONE),
                    ),
                ),
            ),
            bpmTimeline = bpm120,
            userNoteSpeed = 10.0,
        )
        val groupIdx = engine.groupIndexOf("main")

        // From t=0 to t=2 at speed 2.0 -> distance 4.0
        assertEquals(4.0, engine.distanceBetween(groupIdx, 0.0, 2.0), 1e-9)
        // From t=1 to t=3 -> (2-1)*2.0 + (3-2)*(-1.0) = 1.0
        assertEquals(1.0, engine.distanceBetween(groupIdx, 1.0, 3.0), 1e-9)
        // From t=0 to t=4 -> 2*2.0 + 1*(-1.0) + 1*1.0 = 4.0
        assertEquals(4.0, engine.distanceBetween(groupIdx, 0.0, 4.0), 1e-9)
        // Before first marker (t=-1 to t=0) uses speed 1.0 -> 1.0 + 2*2.0 = 5.0
        assertEquals(5.0, engine.distanceBetween(groupIdx, -1.0, 2.0), 1e-9)
    }

    @Test
    fun linearEasedTimeScaleAndZeroGcTrajectoryMatchDistanceBetween() {
        val engine = TimeScaleEngine.fromSpecs(
            specs = listOf(
                TimeScaleGroupSpec(
                    name = "eased",
                    events = listOf(
                        TimeScaleEventSpec(beat = 0.0, timeScale = 1.0, ease = EaseType.LINEAR),
                        TimeScaleEventSpec(beat = 8.0, timeScale = 3.0, ease = EaseType.OUT_SINE),
                        TimeScaleEventSpec(beat = 12.0, timeScale = 0.5, ease = EaseType.NONE),
                    ),
                ),
            ),
            bpmTimeline = bpm120,
            userNoteSpeed = 10.0,
        )
        val groupIdx = engine.groupIndexOf("eased")
        val target = MutableTargetPosition()
        val cache = TrajectoryCache()
        val hitTime = 5.5 // beat 11 (inside OUT_SINE segment [4.0, 6.0])
        engine.locateTarget(groupIdx, hitTime, target)

        // Average speed on [0, 4] linear 1..3 is 2.0 -> integral = 8.0
        assertEquals(8.0, engine.distanceBetween(groupIdx, 0.0, 4.0), 1e-9)

        val times = doubleArrayOf(-0.5, 0.0, 1.25, 4.0, 4.75, 5.5, 6.25)
        for (now in times) {
            engine.prepareAll(now)
            engine.prepareTrajectory(groupIdx, hitTime, target, cache, now)
            val fast = engine.evaluateTrajectory(groupIdx, hitTime, target, cache, now)
            val direct = engine.distanceBetween(groupIdx, now, hitTime)
            assertEquals("trajectory vs direct at now=$now", direct, fast, 1e-9)
        }
    }

    @Test
    fun skipIsConvertedByLocalBpm() {
        // 120 BPM => 1 beat = 0.5s, so skip = 2.0 beats => +1.0s jump
        val engine = TimeScaleEngine.fromSpecs(
            specs = listOf(
                TimeScaleGroupSpec(
                    name = "skip",
                    events = listOf(
                        TimeScaleEventSpec(beat = 0.0, timeScale = 1.0),
                        TimeScaleEventSpec(beat = 4.0, timeScale = 1.0, skip = 2.0),
                    ),
                ),
            ),
            bpmTimeline = bpm120,
            userNoteSpeed = 10.0,
        )
        val groupIdx = engine.groupIndexOf("skip")
        // Distance from t=1.0 to t=3.0 crosses beat 4 (t=2.0) with +1.0s skip -> 2.0 + 1.0 = 3.0
        assertEquals(3.0, engine.distanceBetween(groupIdx, 1.0, 3.0), 1e-9)
        // After t=2.0, skip already passed -> t=2.0 to t=3.0 is 1.0
        assertEquals(1.0, engine.distanceBetween(groupIdx, 2.0, 3.0), 1e-9)
    }

    @Test
    fun scrollModeAndMixedRunsRemainContinuousAndMatchTrajectoryCache() {
        // Run 0 (before t=0): TIMESCALE speed 1
        // Run 1 [t=0..2): SCROLL speed 2.0 -> 4.0 (linear)
        // Run 2 [t=2..4): TIMESCALE speed 1.5
        // Run 3 [t=4..6): SCROLL speed 0.5 (with skip = 1 beat = 0.5s at t=4)
        // Run 4 [t=6..inf): TIMESCALE speed 1.0
        val engine = TimeScaleEngine.fromSpecs(
            specs = listOf(
                TimeScaleGroupSpec(
                    name = "mixed",
                    events = listOf(
                        TimeScaleEventSpec(beat = 0.0, timeScale = 2.0, ease = EaseType.LINEAR, transitionStyle = TransitionStyle.SCROLL),
                        TimeScaleEventSpec(beat = 4.0, timeScale = 1.5, ease = EaseType.NONE, transitionStyle = TransitionStyle.TIMESCALE),
                        TimeScaleEventSpec(beat = 8.0, timeScale = 0.5, skip = 1.0, ease = EaseType.NONE, transitionStyle = TransitionStyle.SCROLL),
                        TimeScaleEventSpec(beat = 12.0, timeScale = 1.0, ease = EaseType.NONE, transitionStyle = TransitionStyle.TIMESCALE),
                    ),
                ),
            ),
            bpmTimeline = bpm120,
            userNoteSpeed = 10.0,
        )
        val groupIdx = engine.groupIndexOf("mixed")
        val target = MutableTargetPosition()
        val cache = TrajectoryCache()
        val hitTime = 7.0 // Run 4
        engine.locateTarget(groupIdx, hitTime, target)

        val sampleTimes = doubleArrayOf(-1.0, 0.0, 0.5, 1.5, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0)
        for (now in sampleTimes) {
            engine.prepareAll(now)
            engine.prepareTrajectory(groupIdx, hitTime, target, cache, now)
            val viaCache = engine.evaluateTrajectory(groupIdx, hitTime, target, cache, now)
            val direct = engine.distanceBetween(groupIdx, now, hitTime)
            assertEquals("mixed run match at t=$now", direct, viaCache, 1e-9)
        }

        // Also test target in an earlier run (reverse direction)
        val earlyTarget = MutableTargetPosition()
        val earlyCache = TrajectoryCache()
        val earlyHit = 1.0
        engine.locateTarget(groupIdx, earlyHit, earlyTarget)
        for (now in sampleTimes) {
            engine.prepareAll(now)
            engine.prepareTrajectory(groupIdx, earlyHit, earlyTarget, earlyCache, now)
            val viaCache = engine.evaluateTrajectory(groupIdx, earlyHit, earlyTarget, earlyCache, now)
            val direct = engine.distanceBetween(groupIdx, now, earlyHit)
            assertEquals("mixed run early target match at t=$now", direct, viaCache, 1e-9)
        }
    }

    @Test
    fun hideNotesVisibilityAndForceNoteSpeedAndDisableTimescale() {
        val engine = TimeScaleEngine.fromSpecs(
            specs = listOf(
                TimeScaleGroupSpec(
                    name = "forced",
                    forceNoteSpeed = 12.0,
                    events = listOf(
                        TimeScaleEventSpec(beat = 0.0, timeScale = 2.0, hideNotes = true),
                        TimeScaleEventSpec(beat = 4.0, timeScale = 1.0, hideNotes = false),
                        TimeScaleEventSpec(beat = 8.0, timeScale = 1.0, hideNotes = true),
                    ),
                ),
            ),
            bpmTimeline = bpm120,
            userNoteSpeed = 6.0,
        )
        val idx = engine.groupIndexOf("forced")
        val group = engine.groupAt(idx)!!

        assertEquals(MathUtils.preemptTime(12.0), engine.effectivePreempt(idx), 1e-9)
        assertEquals(MathUtils.preemptTime(6.0), engine.defaultPreempt, 1e-9)

        engine.prepareAll(1.0)
        assertTrue(engine.isNotesHidden(idx))
        engine.prepareAll(2.5)
        assertFalse(engine.isNotesHidden(idx))
        engine.prepareAll(5.0)
        assertTrue(engine.isNotesHidden(idx))

        // Visibility intervals: visible on (-inf, 0) and [2.0, 4.0), hidden on [0, 2) and [4, +inf)
        assertEquals(2.0, group.visibilityStart(0.5), 1e-9)
        assertEquals(Double.POSITIVE_INFINITY, group.visibilityStart(4.0), 1e-9)
        assertEquals(4.0, group.noteVisibilityEnd, 1e-9)

        // With disableTimescale = true, distances ignore timescale changes
        val disabled = TimeScaleEngine.fromSpecs(
            specs = listOf(
                TimeScaleGroupSpec(
                    name = "forced",
                    events = listOf(TimeScaleEventSpec(beat = 0.0, timeScale = 5.0, hideNotes = true)),
                ),
            ),
            bpmTimeline = bpm120,
            userNoteSpeed = 10.0,
            disableTimescale = true,
        )
        val dIdx = disabled.groupIndexOf("forced")
        disabled.prepareAll(1.0)
        assertFalse(disabled.isNotesHidden(dIdx))
        assertEquals(2.0, disabled.distanceBetween(dIdx, 1.0, 3.0), 1e-9)
    }

    @Test
    fun loadsLinkedListAndFallbackGroupsFromLevelDataAndRejectsOvershootEase() {
        val levelData = LevelDataJson(
            entities = listOf(
                LevelDataEntityJson(
                    archetype = "#BPM_CHANGE",
                    data = listOf(
                        EntityDataEntryJson("#BEAT", value = 0.0),
                        EntityDataEntryJson("#BPM", value = 120.0),
                    ),
                ),
                LevelDataEntityJson(
                    name = "g0",
                    archetype = "#TIMESCALE_GROUP",
                    data = listOf(
                        EntityDataEntryJson("first", ref = "c0"),
                        EntityDataEntryJson("forceNoteSpeed", value = 11.0),
                    ),
                ),
                LevelDataEntityJson(
                    name = "c0",
                    archetype = "#TIMESCALE_CHANGE",
                    data = listOf(
                        EntityDataEntryJson("#TIMESCALE_GROUP", ref = "g0"),
                        EntityDataEntryJson("#BEAT", value = 0.0),
                        EntityDataEntryJson("#TIMESCALE", value = 2.0),
                        EntityDataEntryJson("next", ref = "c1"),
                    ),
                ),
                LevelDataEntityJson(
                    name = "c1",
                    archetype = "#TIMESCALE_CHANGE",
                    data = listOf(
                        EntityDataEntryJson("#TIMESCALE_GROUP", ref = "g0"),
                        EntityDataEntryJson("#BEAT", value = 2.0),
                        EntityDataEntryJson("#TIMESCALE", value = 0.5),
                    ),
                ),
                // Invalid group with IN_ELASTIC overshoot ease
                LevelDataEntityJson(
                    name = "gBad",
                    archetype = "#TIMESCALE_GROUP",
                    data = listOf(EntityDataEntryJson("first", ref = "cBad")),
                ),
                LevelDataEntityJson(
                    name = "cBad",
                    archetype = "#TIMESCALE_CHANGE",
                    data = listOf(
                        EntityDataEntryJson("#TIMESCALE_GROUP", ref = "gBad"),
                        EntityDataEntryJson("#BEAT", value = 0.0),
                        EntityDataEntryJson("#TIMESCALE", value = 1.0),
                        EntityDataEntryJson("#TIMESCALE_EASE", value = EaseType.IN_ELASTIC.code.toDouble()),
                    ),
                ),
            ),
        )

        val bpm = BpmTimeline.fromLevelData(levelData)
        val engine = TimeScaleEngine.fromLevelData(levelData, bpm, userNoteSpeed = 10.0)

        val g0 = engine.groupIndexOf("g0")
        assertTrue(engine.groupAt(g0)!!.valid)
        assertEquals(MathUtils.preemptTime(11.0), engine.effectivePreempt(g0), 1e-9)
        // [0, 1] at speed 2.0 -> 2.0; [1, 2] at speed 0.5 -> 0.5 => total 2.5
        assertEquals(2.5, engine.distanceBetween(g0, 0.0, 2.0), 1e-9)

        val gBad = engine.groupIndexOf("gBad")
        assertFalse(engine.groupAt(gBad)!!.valid)
        assertEquals(TimelineError.VALUE, engine.groupAt(gBad)!!.errorCode)
    }
}
