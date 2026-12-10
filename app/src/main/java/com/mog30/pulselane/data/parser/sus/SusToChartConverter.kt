package com.mog30.pulselane.data.parser.sus

import com.mog30.pulselane.core.model.chart.Chart
import com.mog30.pulselane.core.model.chart.ChartBpm
import com.mog30.pulselane.core.model.chart.ChartColor
import com.mog30.pulselane.core.model.chart.ChartConnectorEase
import com.mog30.pulselane.core.model.chart.ChartConnectorLayer
import com.mog30.pulselane.core.model.chart.ChartConnectorType
import com.mog30.pulselane.core.model.chart.ChartFlickDirection
import com.mog30.pulselane.core.model.chart.ChartGroup
import com.mog30.pulselane.core.model.chart.ChartNote
import com.mog30.pulselane.core.model.chart.ChartNoteType
import com.mog30.pulselane.core.model.chart.ChartStage
import com.mog30.pulselane.core.model.chart.ChartTimeScale
import com.mog30.pulselane.core.model.sonolus.LevelDataJson
import com.mog30.pulselane.data.parser.chart.ChartToLevelDataSerializer

/**
 * Converts parsed [SusScore] into editable [Chart] IR (and optionally [LevelDataJson]).
 * Mirrors `Sources/sonolus-next-sekai-editor/src/chart/parse/sus/index.ts`.
 */
object SusToChartConverter {

    fun convert(susText: String): Chart = convert(SusParser.parse(susText))

    fun convertToLevelData(susText: String): LevelDataJson =
        ChartToLevelDataSerializer.serialize(convert(susText))

    fun convert(sus: SusScore): Chart {
        val groupId = ChartNote.DEFAULT_GROUP_ID
        val stageId = ChartNote.DEFAULT_STAGE_ID

        val flickMods = hashMapOf<String, ChartFlickDirection>()
        val traceMods = hashSetOf<String>()
        val criticalMods = hashSetOf<String>()
        val tickRemoveMods = hashSetOf<String>()
        val slideStartEndRemoveMods = hashSetOf<String>()
        val easeMods = hashMapOf<String, ChartConnectorEase>()

        val preventSingles = hashSetOf<String>()
        val dedupeSingles = hashSetOf<String>()
        val dedupeSlides = hashMapOf<String, List<ChartNote>>()

        for (slide in sus.slides) {
            if (slide.type != 3) continue
            for (note in slide.notes) {
                if (note.type == 1 || note.type == 2 || note.type == 3 || note.type == 5) {
                    preventSingles.add(noteKey(note))
                }
            }
        }

        for (note in sus.directionalNotes) {
            val key = noteKey(note)
            when (note.type) {
                1 -> flickMods[key] = ChartFlickDirection.UP
                3 -> flickMods[key] = ChartFlickDirection.UP_LEFT
                4 -> flickMods[key] = ChartFlickDirection.UP_RIGHT
                2 -> easeMods[key] = ChartConnectorEase.IN
                5, 6 -> easeMods[key] = ChartConnectorEase.OUT
            }
        }

        for (note in sus.tapNotes) {
            val key = noteKey(note)
            when (note.type) {
                2 -> criticalMods.add(key)
                5 -> traceMods.add(key)
                6 -> {
                    traceMods.add(key)
                    criticalMods.add(key)
                }
                3 -> tickRemoveMods.add(key)
                7 -> slideStartEndRemoveMods.add(key)
                8 -> {
                    criticalMods.add(key)
                    slideStartEndRemoveMods.add(key)
                }
            }
        }

        val timeScales = sus.timeScaleChanges.map { ts ->
            ChartTimeScale(
                groupId = groupId,
                beat = ts.tick / sus.ticksPerBeat,
                timeScale = ts.timeScale,
            )
        }

        val bpms = sus.bpmChanges.map { bpm ->
            ChartBpm(
                beat = bpm.tick / sus.ticksPerBeat,
                bpm = bpm.bpm,
            )
        }

        val slides = mutableListOf<List<ChartNote>>()

        // Single notes
        for (note in sus.tapNotes) {
            if (note.lane <= 1 || note.lane >= 14) continue
            if (note.type != 1 && note.type != 2 && note.type != 5 && note.type != 6) continue

            val key = noteKey(note)
            if (key in preventSingles || !dedupeSingles.add(key)) continue

            val isCritical = note.type == 2 || note.type == 6
            val isTrace = note.type == 5 || note.type == 6
            slides.add(
                listOf(
                    ChartNote(
                        groupId = groupId,
                        stageId = stageId,
                        beat = note.tick / sus.ticksPerBeat,
                        noteType = if (isTrace) ChartNoteType.TRACE else ChartNoteType.DEFAULT,
                        isAttached = false,
                        left = note.lane - 8.0,
                        size = note.width.toDouble(),
                        isCritical = isCritical,
                        flickDirection = flickMods[key] ?: ChartFlickDirection.NONE,
                        connectorType = ChartConnectorType.ACTIVE,
                        connectorEase = ChartConnectorEase.LINEAR,
                        connectorActiveIsCritical = isCritical,
                    ),
                ),
            )
        }

        // Slide & Guide notes
        for (slide in sus.slides) {
            val startNote = slide.notes.firstOrNull { it.type == 1 || it.type == 2 } ?: continue
            val slideCriticalMod = noteKey(startNote) in criticalMods

            val connectorType = if (slide.type == 3) ChartConnectorType.ACTIVE else ChartConnectorType.GUIDE
            val isSeparator = connectorType == ChartConnectorType.GUIDE
            val connectorColor = when {
                connectorType == ChartConnectorType.ACTIVE -> ChartColor.DEFAULT
                slideCriticalMod -> ChartColor.YELLOW
                else -> ChartColor.GREEN
            }
            val connectorActiveIsCritical = connectorType == ChartConnectorType.ACTIVE && slideCriticalMod
            val connectorLayer = if (connectorType == ChartConnectorType.GUIDE) {
                ChartConnectorLayer.BOTTOM
            } else {
                ChartConnectorLayer.TOP
            }

            val objects = mutableListOf<ChartNote>()
            val denom = (slide.notes.size - 1).coerceAtLeast(1).toDouble()

            for ((i, note) in slide.notes.withIndex()) {
                val key = noteKey(note)
                val beat = note.tick / sus.ticksPerBeat
                val left = note.lane - 8.0
                val size = note.width.toDouble()
                val isCritical = connectorType == ChartConnectorType.ACTIVE &&
                    (slideCriticalMod || key in criticalMods)
                val ease = easeMods[key] ?: ChartConnectorEase.LINEAR
                val guideAlpha = if (connectorType == ChartConnectorType.GUIDE) {
                    ((slide.notes.size - 1 - i) / denom) * 1.0 + (i / denom) * 0.2
                } else {
                    1.0
                }

                when (note.type) {
                    1 -> {
                        val isHidden = connectorType == ChartConnectorType.GUIDE || key in slideStartEndRemoveMods
                        objects.add(
                            ChartNote(
                                groupId = groupId,
                                stageId = stageId,
                                beat = beat,
                                noteType = when {
                                    isHidden -> ChartNoteType.ANCHOR
                                    key in traceMods -> ChartNoteType.TRACE
                                    else -> ChartNoteType.DEFAULT
                                },
                                isAttached = false,
                                left = left,
                                size = size,
                                isCritical = isCritical,
                                flickDirection = ChartFlickDirection.NONE,
                                isConnectorSeparator = isSeparator,
                                connectorType = connectorType,
                                connectorEase = ease,
                                connectorColor = connectorColor,
                                connectorActiveIsCritical = connectorActiveIsCritical,
                                connectorGuideAlpha = guideAlpha,
                                connectorLayer = connectorLayer,
                            ),
                        )
                    }
                    2 -> {
                        val isHidden = connectorType == ChartConnectorType.GUIDE || key in slideStartEndRemoveMods
                        objects.add(
                            ChartNote(
                                groupId = groupId,
                                stageId = stageId,
                                beat = beat,
                                noteType = when {
                                    isHidden -> ChartNoteType.ANCHOR
                                    key in traceMods -> ChartNoteType.TRACE
                                    else -> ChartNoteType.DEFAULT
                                },
                                isAttached = false,
                                left = left,
                                size = size,
                                isCritical = isCritical,
                                flickDirection = if (isHidden) {
                                    ChartFlickDirection.NONE
                                } else {
                                    flickMods[key] ?: ChartFlickDirection.NONE
                                },
                                isConnectorSeparator = isSeparator,
                                connectorType = connectorType,
                                connectorEase = ease,
                                connectorColor = connectorColor,
                                connectorActiveIsCritical = connectorActiveIsCritical,
                                connectorGuideAlpha = guideAlpha,
                                connectorLayer = connectorLayer,
                            ),
                        )
                    }
                    3 -> {
                        val isAttached = key in tickRemoveMods
                        objects.add(
                            ChartNote(
                                groupId = groupId,
                                stageId = stageId,
                                beat = beat,
                                noteType = if (!isAttached && key in traceMods) {
                                    ChartNoteType.TRACE
                                } else {
                                    ChartNoteType.DEFAULT
                                },
                                isAttached = isAttached,
                                left = left,
                                size = size,
                                isCritical = isCritical,
                                flickDirection = ChartFlickDirection.NONE,
                                isConnectorSeparator = isSeparator,
                                connectorType = connectorType,
                                connectorEase = ease,
                                connectorColor = connectorColor,
                                connectorActiveIsCritical = connectorActiveIsCritical,
                                connectorGuideAlpha = guideAlpha,
                                connectorLayer = connectorLayer,
                            ),
                        )
                    }
                    5 -> {
                        if (key in tickRemoveMods) continue
                        objects.add(
                            ChartNote(
                                groupId = groupId,
                                stageId = stageId,
                                beat = beat,
                                noteType = ChartNoteType.ANCHOR,
                                isAttached = false,
                                left = left,
                                size = size,
                                isCritical = isCritical,
                                flickDirection = ChartFlickDirection.NONE,
                                isConnectorSeparator = isSeparator,
                                connectorType = connectorType,
                                connectorEase = ease,
                                connectorColor = connectorColor,
                                connectorActiveIsCritical = connectorActiveIsCritical,
                                connectorGuideAlpha = guideAlpha,
                                connectorLayer = connectorLayer,
                            ),
                        )
                    }
                }
            }

            if (objects.isEmpty()) continue
            slides.add(objects)

            if (connectorType == ChartConnectorType.GUIDE) continue

            val startKey = noteKey(startNote)
            val dupe = dedupeSlides.put(startKey, objects)
            if (dupe != null) {
                slides.remove(dupe)
            }
        }

        return Chart(
            bgmOffset = sus.offset,
            initialLife = 1000,
            isDynamicStages = false,
            bpms = bpms,
            groups = listOf(ChartGroup(id = groupId)),
            stages = listOf(ChartStage(id = stageId)),
            timeScales = timeScales,
            slides = slides,
        )
    }

    private fun noteKey(note: SusNote): String = "${note.lane}-${note.tick}"
}
