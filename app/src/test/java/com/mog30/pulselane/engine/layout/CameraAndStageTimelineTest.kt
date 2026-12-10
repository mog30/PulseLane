package com.mog30.pulselane.engine.layout

import com.mog30.pulselane.core.model.sonolus.EntityDataEntryJson
import com.mog30.pulselane.core.model.sonolus.LevelDataEntityJson
import com.mog30.pulselane.core.model.sonolus.LevelDataJson
import com.mog30.pulselane.engine.math.EaseType
import com.mog30.pulselane.engine.timing.BpmChangePoint
import com.mog30.pulselane.engine.timing.BpmTimeline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI

class CameraAndStageTimelineTest {

    private val bpm120 = BpmTimeline.fromPoints(listOf(BpmChangePoint(0.0, 120.0))) // 0.5s per beat

    private fun sampleLevelData(): LevelDataJson = LevelDataJson(
        entities = listOf(
            LevelDataEntityJson(
                archetype = "Initialization",
                data = listOf(EntityDataEntryJson("firstCamera", ref = "cam0")),
            ),
            LevelDataEntityJson(
                name = "cam0",
                archetype = "CameraChange",
                data = listOf(
                    EntityDataEntryJson("#BEAT", value = 0.0),
                    EntityDataEntryJson("lane", value = 0.0),
                    EntityDataEntryJson("size", value = 6.0),
                    EntityDataEntryJson("zoom", value = 1.0),
                    EntityDataEntryJson("rotate", value = 0.0),
                    EntityDataEntryJson("stageTilt", value = 1.0),
                    EntityDataEntryJson("ease", value = EaseType.LINEAR.code.toDouble()),
                    EntityDataEntryJson("next", ref = "cam1"),
                ),
            ),
            LevelDataEntityJson(
                name = "cam1",
                archetype = "CameraChange",
                data = listOf(
                    EntityDataEntryJson("#BEAT", value = 4.0), // t = 2.0s
                    EntityDataEntryJson("lane", value = 2.0),
                    EntityDataEntryJson("size", value = 4.0),
                    EntityDataEntryJson("zoom", value = 1.5),
                    EntityDataEntryJson("rotate", value = 30.0),
                    EntityDataEntryJson("stageTilt", value = 0.5),
                ),
            ),
            LevelDataEntityJson(
                name = "stage0",
                archetype = "Stage",
                data = listOf(
                    EntityDataEntryJson("fromStart", value = 1.0),
                    EntityDataEntryJson("untilEnd", value = 1.0),
                    EntityDataEntryJson("firstMaskChange", ref = "m0"),
                    EntityDataEntryJson("firstPivotChange", ref = "p0"),
                    EntityDataEntryJson("firstStyleChange", ref = "s0"),
                    EntityDataEntryJson("firstTransformChange", ref = "t0"),
                ),
            ),
            LevelDataEntityJson(
                name = "m0",
                archetype = "StageMaskChange",
                data = listOf(
                    EntityDataEntryJson("stage", ref = "stage0"),
                    EntityDataEntryJson("#BEAT", value = 0.0),
                    EntityDataEntryJson("lane", value = -2.0),
                    EntityDataEntryJson("size", value = 4.0),
                    EntityDataEntryJson("maskNotes", value = 1.0),
                    EntityDataEntryJson("ease", value = EaseType.LINEAR.code.toDouble()),
                    EntityDataEntryJson("next", ref = "m1"),
                ),
            ),
            LevelDataEntityJson(
                name = "m1",
                archetype = "StageMaskChange",
                data = listOf(
                    EntityDataEntryJson("stage", ref = "stage0"),
                    EntityDataEntryJson("#BEAT", value = 4.0),
                    EntityDataEntryJson("lane", value = 2.0),
                    EntityDataEntryJson("size", value = 6.0),
                    EntityDataEntryJson("maskNotes", value = 0.0),
                ),
            ),
            LevelDataEntityJson(
                name = "p0",
                archetype = "StagePivotChange",
                data = listOf(
                    EntityDataEntryJson("stage", ref = "stage0"),
                    EntityDataEntryJson("#BEAT", value = 0.0),
                    EntityDataEntryJson("lane", value = 1.0),
                    EntityDataEntryJson("divisionSize", value = 2.0),
                    EntityDataEntryJson("divisionParity", value = 0.0),
                    EntityDataEntryJson("yOffset", value = 0.1),
                    EntityDataEntryJson("yBeatOffset", value = 1.0), // 0.5s / 1.0s preempt = +0.5 -> total 0.6
                ),
            ),
            LevelDataEntityJson(
                name = "s0",
                archetype = "StageStyleChange",
                data = listOf(
                    EntityDataEntryJson("stage", ref = "stage0"),
                    EntityDataEntryJson("#BEAT", value = 0.0),
                    EntityDataEntryJson("leftBorderStyle", value = StageBorderStyle.LIGHT.code.toDouble()),
                    EntityDataEntryJson("rightBorderStyle", value = StageBorderStyle.DISABLED.code.toDouble()),
                    EntityDataEntryJson("laneAlpha", value = 0.8),
                    EntityDataEntryJson("judgeLineAlpha", value = 1.0),
                    EntityDataEntryJson("noteAlpha", value = 0.5),
                ),
            ),
            LevelDataEntityJson(
                name = "t0",
                archetype = "StageTransformChange",
                data = listOf(
                    EntityDataEntryJson("stage", ref = "stage0"),
                    EntityDataEntryJson("#BEAT", value = 0.0),
                    EntityDataEntryJson("rotate", value = 0.0),
                    EntityDataEntryJson("xLaneTranslate", value = 0.0),
                    EntityDataEntryJson("elevation", value = 0.0),
                    EntityDataEntryJson("ease", value = EaseType.LINEAR.code.toDouble()),
                    EntityDataEntryJson("next", ref = "t1"),
                ),
            ),
            LevelDataEntityJson(
                name = "t1",
                archetype = "StageTransformChange",
                data = listOf(
                    EntityDataEntryJson("stage", ref = "stage0"),
                    EntityDataEntryJson("#BEAT", value = 4.0),
                    EntityDataEntryJson("rotate", value = 45.0),
                    EntityDataEntryJson("xLaneTranslate", value = 2.0),
                    EntityDataEntryJson("elevation", value = 1.0),
                ),
            ),
        ),
    )

    @Test
    fun loadsAndInterpolatesCameraAndDynamicStageTracks() {
        val manager = DynamicStageManager.fromLevelData(
            levelData = sampleLevelData(),
            bpmTimeline = bpm120,
            defaultPreempt = 1.0,
            mirror = false,
        )

        assertTrue(manager.hasDynamicStages)
        assertTrue(manager.hasStageTransforms)
        assertTrue(manager.skipDefaultStage)
        assertEquals(1, manager.stageCount)

        val layout = StageLayout(
            LayoutConfig(
                dynamicStages = manager.hasDynamicStages,
                hasStageTransforms = manager.hasStageTransforms,
            ),
        )

        // Midpoint t = 1.0s (p = 0.5)
        manager.prepareFrame(1.0, layout)
        assertEquals(0.75, layout.stageTilt, 1e-9)
        assertEquals(15.0 * PI / 180.0, layout.rotate, 1e-9)

        val stageIdx = manager.stageIndexOf("stage0")
        val stage = manager.stageAt(stageIdx)!!
        assertFalse(stage.isStatic)

        val props = stage.currentProps
        assertEquals(0.0, props.lane, 1e-9)
        assertEquals(5.0, props.width, 1e-9)
        assertTrue(props.maskNotes)
        assertEquals(1.0, props.pivotLane, 1e-9)
        assertEquals(0.6, props.yOffset, 1e-9)
        assertEquals(0.8, props.laneAlpha, 1e-9)
        assertEquals(0.5, props.noteAlpha, 1e-9)
        assertEquals(22.5 * PI / 180.0, props.rotate, 1e-9)
        assertEquals(1.0, props.xLaneTranslate, 1e-9)
        assertEquals(0.5, props.elevation, 1e-9)

        assertFalse(manager.screenTransformForStage(stageIdx).isIdentity())
    }

    @Test
    fun mirrorModeFlipsCameraStageLanesRotationsAndBorders() {
        val manager = DynamicStageManager.fromLevelData(
            levelData = sampleLevelData(),
            bpmTimeline = bpm120,
            defaultPreempt = 1.0,
            mirror = true,
        )
        val layout = StageLayout(LayoutConfig(dynamicStages = true, hasStageTransforms = true))
        val cam = CameraState()
        manager.cameraTimeline.sample(2.0, layout, cam)
        assertEquals(-2.0, cam.lane, 1e-9)
        assertEquals(-30.0 * PI / 180.0, cam.rotate, 1e-9)

        val stage = manager.stageAt(manager.stageIndexOf("stage0"))!!
        val props = MutableStageProps()
        stage.sampleProps(2.0, props)
        assertEquals(-2.0, props.lane, 1e-9)
        assertEquals(-1.0, props.pivotLane, 1e-9)
        assertEquals(-45.0 * PI / 180.0, props.rotate, 1e-9)
        assertEquals(-2.0, props.xLaneTranslate, 1e-9)
        assertEquals(StageBorderStyle.DISABLED, props.leftBorderStyleStart)
        assertEquals(StageBorderStyle.LIGHT, props.rightBorderStyleStart)
    }
}
