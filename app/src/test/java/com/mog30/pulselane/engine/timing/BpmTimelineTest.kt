package com.mog30.pulselane.engine.timing

import com.mog30.pulselane.core.model.sonolus.EntityDataEntryJson
import com.mog30.pulselane.core.model.sonolus.LevelDataEntityJson
import com.mog30.pulselane.core.model.sonolus.LevelDataJson
import org.junit.Assert.assertEquals
import org.junit.Test

class BpmTimelineTest {

    @Test
    fun emptyLevelDataDefaultsTo120Bpm() {
        val timeline = BpmTimeline.fromLevelData(LevelDataJson())
        assertEquals(1, timeline.size)
        assertEquals(120.0, timeline.beatToBpm(0.0), 1e-9)
        assertEquals(0.0, timeline.beatToTime(0.0), 1e-9)
        assertEquals(2.0, timeline.beatToTime(4.0), 1e-9)
        assertEquals(4.0, timeline.timeToBeat(2.0), 1e-9)
    }

    @Test
    fun multipleBpmChangesRoundTripAccurately() {
        val levelData = LevelDataJson(
            entities = listOf(
                LevelDataEntityJson(
                    archetype = "#BPM_CHANGE",
                    data = listOf(
                        EntityDataEntryJson("#BEAT", value = 0.0),
                        EntityDataEntryJson("#BPM", value = 120.0), // 0.5s/beat -> beat 4 = 2.0s
                    ),
                ),
                LevelDataEntityJson(
                    archetype = "#BPM_CHANGE",
                    data = listOf(
                        EntityDataEntryJson("#BEAT", value = 4.0),
                        EntityDataEntryJson("#BPM", value = 240.0), // 0.25s/beat -> beat 8 = 3.0s
                    ),
                ),
                LevelDataEntityJson(
                    archetype = "#BPM_CHANGE",
                    data = listOf(
                        EntityDataEntryJson("#BEAT", value = 8.0),
                        EntityDataEntryJson("#BPM", value = 60.0), // 1.0s/beat -> beat 10 = 5.0s
                    ),
                ),
            ),
        )

        val timeline = BpmTimeline.fromLevelData(levelData)
        assertEquals(3, timeline.size)

        assertEquals(0.0, timeline.beatToTime(0.0), 1e-9)
        assertEquals(1.0, timeline.beatToTime(2.0), 1e-9)
        assertEquals(2.0, timeline.beatToTime(4.0), 1e-9)
        assertEquals(2.5, timeline.beatToTime(6.0), 1e-9)
        assertEquals(3.0, timeline.beatToTime(8.0), 1e-9)
        assertEquals(5.0, timeline.beatToTime(10.0), 1e-9)
        assertEquals(-1.0, timeline.beatToTime(-2.0), 1e-9)

        assertEquals(120.0, timeline.beatToBpm(-1.0), 1e-9)
        assertEquals(120.0, timeline.beatToBpm(3.999), 1e-9)
        assertEquals(240.0, timeline.beatToBpm(4.0), 1e-9)
        assertEquals(60.0, timeline.beatToBpm(8.0), 1e-9)

        val sampleBeats = doubleArrayOf(-2.5, 0.0, 1.25, 4.0, 5.75, 8.0, 12.345)
        for (beat in sampleBeats) {
            val time = timeline.beatToTime(beat)
            assertEquals("round-trip beat $beat", beat, timeline.timeToBeat(time), 1e-9)
        }
    }

    @Test
    fun duplicateBeatOverwritesWithLatestBpm() {
        val timeline = BpmTimeline.fromPoints(
            listOf(
                BpmChangePoint(0.0, 100.0),
                BpmChangePoint(0.0, 150.0),
                BpmChangePoint(4.0, 200.0),
            ),
        )
        assertEquals(2, timeline.size)
        assertEquals(150.0, timeline.beatToBpm(0.0), 1e-9)
        assertEquals(1.6, timeline.beatToTime(4.0), 1e-9)
    }
}
