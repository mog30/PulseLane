package com.mog30.pulselane.data.parser.extended

import com.mog30.pulselane.core.model.sonolus.EntityDataEntryJson
import com.mog30.pulselane.core.model.sonolus.LevelDataEntityJson
import com.mog30.pulselane.core.model.sonolus.LevelDataJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtendedSekaiConverterTest {

    @Test
    fun convertsChcyPjsekaiExtendedLevelDataToNextSekai() {
        val legacy = LevelDataJson(
            bgmOffset = 0.03,
            entities = listOf(
                LevelDataEntityJson(
                    archetype = "#BPM_CHANGE",
                    data = listOf(
                        EntityDataEntryJson("#BEAT", value = 0.0),
                        EntityDataEntryJson("#BPM", value = 160.0),
                    ),
                ),
                LevelDataEntityJson(
                    name = "tsg0",
                    archetype = "TimeScaleGroup",
                    data = listOf(EntityDataEntryJson("first", ref = "tsc0")),
                ),
                LevelDataEntityJson(
                    name = "tsc0",
                    archetype = "TimeScaleChange",
                    data = listOf(
                        EntityDataEntryJson("#BEAT", value = 0.0),
                        EntityDataEntryJson("timeScale", value = 1.25),
                    ),
                ),
                LevelDataEntityJson(
                    name = "head0",
                    archetype = "NormalSlideStartNote",
                    data = listOf(
                        EntityDataEntryJson("#BEAT", value = 2.0),
                        EntityDataEntryJson("lane", value = -2.0),
                        EntityDataEntryJson("size", value = 1.0),
                        EntityDataEntryJson("timeScaleGroup", ref = "tsg0"),
                    ),
                ),
                LevelDataEntityJson(
                    name = "tail0",
                    archetype = "NormalSlideEndFlickNote",
                    data = listOf(
                        EntityDataEntryJson("#BEAT", value = 4.0),
                        EntityDataEntryJson("lane", value = 2.0),
                        EntityDataEntryJson("size", value = 1.0),
                        EntityDataEntryJson("direction", value = -1.0),
                        EntityDataEntryJson("timeScaleGroup", ref = "tsg0"),
                    ),
                ),
                LevelDataEntityJson(
                    name = "conn0",
                    archetype = "NormalSlideConnector",
                    data = listOf(
                        EntityDataEntryJson("head", ref = "head0"),
                        EntityDataEntryJson("tail", ref = "tail0"),
                        EntityDataEntryJson("start", ref = "head0"),
                        EntityDataEntryJson("end", ref = "tail0"),
                        EntityDataEntryJson("ease", value = 1.0),
                    ),
                ),
                LevelDataEntityJson(
                    name = "tick0",
                    archetype = "NormalAttachedSlideTickNote",
                    data = listOf(
                        EntityDataEntryJson("#BEAT", value = 3.0),
                        EntityDataEntryJson("attach", ref = "conn0"),
                        EntityDataEntryJson("timeScaleGroup", ref = "tsg0"),
                    ),
                ),
                LevelDataEntityJson(
                    archetype = "Guide",
                    data = listOf(
                        EntityDataEntryJson("startBeat", value = 5.0),
                        EntityDataEntryJson("startLane", value = 0.0),
                        EntityDataEntryJson("startSize", value = 1.0),
                        EntityDataEntryJson("startTimeScaleGroup", ref = "tsg0"),
                        EntityDataEntryJson("headBeat", value = 5.0),
                        EntityDataEntryJson("headLane", value = 0.0),
                        EntityDataEntryJson("headSize", value = 1.0),
                        EntityDataEntryJson("headTimeScaleGroup", ref = "tsg0"),
                        EntityDataEntryJson("tailBeat", value = 7.0),
                        EntityDataEntryJson("tailLane", value = 1.0),
                        EntityDataEntryJson("tailSize", value = 1.0),
                        EntityDataEntryJson("tailTimeScaleGroup", ref = "tsg0"),
                        EntityDataEntryJson("endBeat", value = 7.0),
                        EntityDataEntryJson("endLane", value = 1.0),
                        EntityDataEntryJson("endSize", value = 1.0),
                        EntityDataEntryJson("endTimeScaleGroup", ref = "tsg0"),
                        EntityDataEntryJson("ease", value = -1.0),
                        EntityDataEntryJson("fade", value = 0.0),
                        EntityDataEntryJson("color", value = 2.0),
                    ),
                ),
            ),
        )

        assertTrue(ExtendedSekaiConverter.isExtendedSekai(legacy))

        val converted = ExtendedSekaiConverter.convertIfNeeded(legacy)
        assertFalse(ExtendedSekaiConverter.isExtendedSekai(converted))
        assertEquals(0.03, converted.bgmOffset, 1e-6)
        assertEquals("Initialization", converted.entities.first().archetype)
        assertTrue(converted.entities.any { it.archetype == "#TIMESCALE_GROUP" })
        assertTrue(converted.entities.any { it.archetype == "#TIMESCALE_CHANGE" && it.getValue("#TIMESCALE") == 1.25 })

        val head = converted.entities.first { it.archetype == "NormalHeadTapNote" }
        assertEquals(2.0, head.getValue("connectorEase")!!, 1e-6) // ease 1 -> IN_QUAD (2)
        assertTrue(head.getRef("next") != null)

        val tail = converted.entities.first { it.archetype == "NormalTailFlickNote" }
        assertEquals(1.0, tail.getValue("direction")!!, 1e-6) // -1 -> UP_LEFT (1)

        val attachedTick = converted.entities.first { it.archetype == "NormalTickNote" }
        assertEquals(1.0, attachedTick.getValue("isAttached")!!, 1e-6)
        assertEquals(head.name, attachedTick.getRef("attachHead"))
        assertEquals(tail.name, attachedTick.getRef("attachTail"))

        // 1 active connector + 1 guide connector
        assertEquals(2, converted.entities.count { it.archetype == "Connector" })
        // Guide color 2 -> GUIDE_GREEN (103)
        assertTrue(converted.entities.any { it.archetype == "AnchorNote" && it.getValue("segmentKind") == 103.0 })
    }
}
