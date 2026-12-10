package com.mog30.pulselane.data.parser.sus

import com.mog30.pulselane.core.model.chart.ChartConnectorEase
import com.mog30.pulselane.core.model.chart.ChartConnectorType
import com.mog30.pulselane.core.model.chart.ChartFlickDirection
import com.mog30.pulselane.core.model.chart.ChartNoteType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SusParserAndConverterTest {

    @Test
    fun parsesSusMetadataTimingsNotesSlidesAndCompilesToLevelData() {
        val sampleSus = """
            #TITLE "Sample SUS"
            #WAVEOFFSET -0.05
            #REQUEST "ticks_per_beat 480"

            #00002:4
            #BPM01:150
            #00008:01
            #TIL00:"0'0:1.0, 1'0:1.5"

            #00012:12000000
            #00016:22000000
            #00056:32000000

            #00134a:12003200
            #00114:00003200
            #00154:22000000
            #00234a:22000000
            #00254:12000000

            #00298b:12000000
            #00398b:22000000
        """.trimIndent()

        val chart = SusToChartConverter.convert(sampleSus)

        assertEquals(0.05, chart.bgmOffset, 1e-6)
        assertEquals(1, chart.bpms.size)
        assertEquals(150.0, chart.bpms[0].bpm, 1e-6)
        assertEquals(2, chart.timeScales.size)
        assertEquals(4.0, chart.timeScales[1].beat, 1e-6)
        assertEquals(1.5, chart.timeScales[1].timeScale, 1e-6)

        // Two simultaneous single notes at beat 0 (lane 2 -> left=-6, lane 6 -> left=-2)
        val singles = chart.slides.filter { it.size == 1 }.map { it[0] }
        assertEquals(2, singles.size)
        val normalTap = singles.first { !it.isCritical }
        assertEquals(-6.0, normalTap.left, 1e-6)
        assertEquals(2.0, normalTap.size, 1e-6)
        assertEquals(ChartFlickDirection.NONE, normalTap.flickDirection)

        val critFlick = singles.first { it.isCritical }
        assertEquals(-2.0, critFlick.left, 1e-6)
        assertEquals(ChartFlickDirection.UP_LEFT, critFlick.flickDirection)

        // Active slide from beat 4 to beat 8 with attached tick at beat 6 and flick tail at beat 8
        val activeSlide = chart.slides.first { it.size == 3 && it[0].connectorType == ChartConnectorType.ACTIVE }
        assertEquals(4.0, activeSlide[0].beat, 1e-6)
        assertEquals(ChartConnectorEase.IN, activeSlide[0].connectorEase)
        assertTrue(activeSlide[1].isAttached)
        assertEquals(6.0, activeSlide[1].beat, 1e-6)
        assertEquals(8.0, activeSlide[2].beat, 1e-6)
        assertEquals(ChartFlickDirection.UP, activeSlide[2].flickDirection)

        // Guide slide (#...9x) from beat 8 to beat 12
        val guideSlide = chart.slides.first { it.size == 2 && it[0].connectorType == ChartConnectorType.GUIDE }
        assertEquals(ChartNoteType.ANCHOR, guideSlide[0].noteType)
        assertEquals(1.0, guideSlide[0].connectorGuideAlpha, 1e-6)
        assertEquals(0.2, guideSlide[1].connectorGuideAlpha, 1e-6)

        // Compile to LevelDataJson
        val levelData = SusToChartConverter.convertToLevelData(sampleSus)
        assertEquals(0.05, levelData.bgmOffset, 1e-6)
        assertTrue(levelData.entities.any { it.archetype == "Initialization" })
        assertTrue(levelData.entities.any { it.archetype == "NormalTapNote" })
        assertTrue(levelData.entities.any { it.archetype == "CriticalFlickNote" })
        assertTrue(levelData.entities.any { it.archetype == "NormalHeadTapNote" })
        assertTrue(levelData.entities.any { it.archetype == "NormalTickNote" && it.getValue("isAttached") == 1.0 })
        assertTrue(levelData.entities.any { it.archetype == "NormalTailFlickNote" })
        assertTrue(levelData.entities.any { it.archetype == "SimLine" })
        // Active slide beats 4..8 should generate 7 TransientHiddenTickNotes (4.5, 5.0, ..., 7.5)
        val hiddenTicks = levelData.entities.filter { it.archetype == "TransientHiddenTickNote" }
        assertEquals(7, hiddenTicks.size)
        // Two connectors: 1 active slide connector + 1 guide connector
        assertEquals(2, levelData.entities.count { it.archetype == "Connector" })
    }
}
