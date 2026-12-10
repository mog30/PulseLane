package com.mog30.pulselane.data.parser.usc

import com.mog30.pulselane.core.model.chart.ChartColor
import com.mog30.pulselane.core.model.chart.ChartConnectorEase
import com.mog30.pulselane.core.model.chart.ChartConnectorType
import com.mog30.pulselane.core.model.chart.ChartNoteType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UscParserAndConverterTest {

    @Test
    fun parsesUscV2AndCompilesToNextSekaiLevelData() {
        val uscV2 = """
            {
              "version": 2,
              "usc": {
                "offset": 0.1,
                "objects": [
                  {"type": "bpm", "beat": 0, "bpm": 180},
                  {"type": "timeScaleGroup", "changes": [{"beat": 0, "timeScale": 1.0}, {"beat": 4, "timeScale": 0.5}]},
                  {"type": "single", "beat": 1, "timeScaleGroup": 0, "lane": -2, "size": 1, "critical": false, "trace": false},
                  {"type": "single", "beat": 1, "timeScaleGroup": 0, "lane": 2, "size": 1, "critical": true, "trace": true, "direction": "right"},
                  {"type": "damage", "beat": 2, "timeScaleGroup": 0, "lane": 0, "size": 1.5},
                  {
                    "type": "slide",
                    "critical": true,
                    "connections": [
                      {"type": "start", "beat": 4, "timeScaleGroup": 0, "lane": -1, "size": 1, "critical": true, "ease": "inout", "judgeType": "trace"},
                      {"type": "attach", "beat": 5, "critical": true},
                      {"type": "end", "beat": 6, "timeScaleGroup": 0, "lane": 1, "size": 1, "critical": true, "judgeType": "normal"}
                    ]
                  },
                  {
                    "type": "guide",
                    "color": "cyan",
                    "fade": "out",
                    "midpoints": [
                      {"beat": 8, "timeScaleGroup": 0, "lane": 0, "size": 2, "ease": "outin"},
                      {"beat": 10, "timeScaleGroup": 0, "lane": 2, "size": 1, "ease": "linear"}
                    ]
                  }
                ]
              }
            }
        """.trimIndent()

        val doc = UscParser.parse(uscV2)
        assertEquals(2, doc.version)
        assertEquals(0.1, doc.offset, 1e-6)

        val chart = UscToChartConverter.convert(doc)
        assertEquals(1, chart.bpms.size)
        assertEquals(2, chart.timeScales.size)

        val damage = chart.slides.flatten().first { it.noteType == ChartNoteType.DAMAGE }
        assertEquals(-1.5, damage.left, 1e-6)
        assertEquals(3.0, damage.size, 1e-6)

        val guide = chart.slides.first { it.size == 2 && it[0].connectorType == ChartConnectorType.GUIDE }
        assertEquals(ChartColor.CYAN, guide[0].connectorColor)
        assertEquals(ChartConnectorEase.OUT_IN, guide[0].connectorEase)
        assertEquals(1.0, guide[0].connectorGuideAlpha, 1e-6)
        assertEquals(0.0, guide[1].connectorGuideAlpha, 1e-6)

        val levelData = UscToChartConverter.convertToLevelData(uscV2)
        assertTrue(levelData.entities.any { it.archetype == "NormalTapNote" })
        assertTrue(levelData.entities.any { it.archetype == "CriticalTraceFlickNote" && it.getValue("direction") == 2.0 })
        assertTrue(levelData.entities.any { it.archetype == "DamageNote" })
        assertTrue(levelData.entities.any { it.archetype == "CriticalHeadTraceNote" && it.getValue("connectorEase") == 4.0 })
        assertTrue(levelData.entities.any { it.archetype == "CriticalTickNote" && it.getValue("isAttached") == 1.0 })
        assertTrue(levelData.entities.any { it.archetype == "CriticalTailReleaseNote" })
        assertTrue(levelData.entities.any { it.archetype == "SimLine" })
        // Slide from beat 4 to 6 generates hidden ticks at 4.5, 5.0, 5.5
        assertEquals(3, levelData.entities.count { it.archetype == "TransientHiddenTickNote" })
        // Guide anchor carries cyan segmentKind = 107
        assertTrue(levelData.entities.any { it.archetype == "AnchorNote" && it.getValue("segmentKind") == 107.0 })
    }

    @Test
    fun parsesLegacyUscV1FormatWithInactiveGuideSlide() {
        val uscV1 = """
            {
              "offset": -0.02,
              "objects": [
                {"type": "bpm", "beat": 0, "bpm": 140},
                {"type": "timeScale", "beat": 2, "timeScale": 2.0},
                {
                  "type": "slide",
                  "active": false,
                  "critical": false,
                  "connections": [
                    {"type": "ignore", "beat": 0, "lane": -2, "size": 1, "ease": "in"},
                    {"type": "ignore", "beat": 4, "lane": 2, "size": 1, "ease": "linear"}
                  ]
                }
              ]
            }
        """.trimIndent()

        val doc = UscParser.parse(uscV1)
        assertEquals(1, doc.version)
        val levelData = UscToChartConverter.convertToLevelData(uscV1)
        assertEquals(-0.02, levelData.bgmOffset, 1e-6)
        assertTrue(levelData.entities.any { it.archetype == "#TIMESCALE_CHANGE" && it.getValue("#TIMESCALE") == 2.0 })
        assertEquals(2, levelData.entities.count { it.archetype == "AnchorNote" })
        assertEquals(1, levelData.entities.count { it.archetype == "Connector" })
        assertEquals(0, levelData.entities.count { it.archetype == "TransientHiddenTickNote" })
    }
}
