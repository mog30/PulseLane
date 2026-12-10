package com.mog30.pulselane.engine.difficulty

import com.mog30.pulselane.core.model.chart.Chart
import com.mog30.pulselane.core.model.chart.ChartBpm
import com.mog30.pulselane.core.model.chart.ChartFlickDirection
import com.mog30.pulselane.core.model.chart.ChartNote
import com.mog30.pulselane.core.model.chart.ChartNoteType
import com.mog30.pulselane.data.parser.chart.ChartToLevelDataSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DifficultyCalculatorTest {

    private fun buildTapChart(bpm: Double, stepBeats: Double, count: Int, chordSize: Int = 1, withFlicks: Boolean = false): Chart {
        val slides = ArrayList<List<ChartNote>>()
        for (i in 0 until count) {
            val beat = i * stepBeats
            for (c in 0 until chordSize) {
                val left = -5.0 + ((i + c * 3) % 5) * 2.0
                val flick = if (withFlicks && i % 2 == 1) ChartFlickDirection.UP_LEFT else ChartFlickDirection.NONE
                slides.add(
                    listOf(
                        ChartNote(
                            groupId = ChartNote.DEFAULT_GROUP_ID,
                            beat = beat,
                            left = left,
                            size = 2.0,
                            noteType = ChartNoteType.DEFAULT,
                            flickDirection = flick,
                            isCritical = i % 8 == 0,
                        ),
                    ),
                )
            }
        }
        return Chart(
            bpms = listOf(ChartBpm(beat = 0.0, bpm = bpm)),
            slides = slides,
        )
    }

    @Test
    fun emptyChartReturnsZeroBreakdown() {
        val breakdown = DifficultyCalculator.calculate(Chart())
        assertEquals(0.0, breakdown.rating, 0.0)
        assertEquals(0, breakdown.noteCount)
    }

    @Test
    fun difficultyIncreasesMonotonicallyWithSpeedChordsAndFlicks() {
        val easy = DifficultyCalculator.calculate(buildTapChart(bpm = 120.0, stepBeats = 1.0, count = 60))
        val hard = DifficultyCalculator.calculate(buildTapChart(bpm = 160.0, stepBeats = 0.5, count = 120))
        val expert = DifficultyCalculator.calculate(buildTapChart(bpm = 190.0, stepBeats = 0.25, count = 200))
        val master = DifficultyCalculator.calculate(
            buildTapChart(bpm = 190.0, stepBeats = 0.25, count = 200, chordSize = 2, withFlicks = true),
        )
        val append = DifficultyCalculator.calculate(
            buildTapChart(bpm = 200.0, stepBeats = 0.25, count = 200, chordSize = 4, withFlicks = true),
        )

        assertTrue("easy (${easy.rating}) < hard (${hard.rating})", easy.rating < hard.rating)
        assertTrue("hard (${hard.rating}) < expert (${expert.rating})", hard.rating < expert.rating)
        assertTrue("expert (${expert.rating}) < master (${master.rating})", expert.rating < master.rating)
        assertTrue("master (${master.rating}) < append (${append.rating})", master.rating < append.rating)

        assertTrue("flicks boost techRating", master.techRating > expert.techRating)
        assertTrue("4-finger chords boost chordRating", append.chordRating > master.chordRating)
        assertTrue("peakNps >= averageNps", expert.peakNps >= expert.averageNps)
    }

    @Test
    fun chartIrAndSerializedLevelDataProduceConsistentRatings() {
        val chart = buildTapChart(bpm = 175.0, stepBeats = 0.5, count = 80, chordSize = 2, withFlicks = true)
        val levelData = ChartToLevelDataSerializer.serialize(chart)

        val fromChart = DifficultyCalculator.calculate(chart)
        val fromLevelData = DifficultyCalculator.calculate(levelData)

        assertEquals(fromChart.noteCount, fromLevelData.noteCount)
        assertEquals(fromChart.rating, fromLevelData.rating, 0.05)
        assertEquals(fromChart.speedRating, fromLevelData.speedRating, 0.05)
        assertEquals(fromChart.techRating, fromLevelData.techRating, 0.05)
    }
}
