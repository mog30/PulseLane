package com.mog30.pulselane.data.parser.usc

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
 * Converts parsed [UscDocument] (v1 or v2) into editable [Chart] IR (and [LevelDataJson]).
 * Mirrors `Sources/sonolus-next-sekai-editor/src/chart/parse/usc/index.ts` and
 * `Sources/sonolus-next-sekai-engine/js/src/usc/convert.ts`.
 */
object UscToChartConverter {

    fun convert(uscJson: String): Chart = convert(UscParser.parse(uscJson))

    fun convertToLevelData(uscJson: String): LevelDataJson =
        ChartToLevelDataSerializer.serialize(convert(uscJson))

    fun convert(doc: UscDocument): Chart {
        val stageId = ChartNote.DEFAULT_STAGE_ID
        val tsGroups = doc.objects.filterIsInstance<UscTimeScaleGroup>()
        val groupCount = maxOf(1, tsGroups.size)
        val groups = List(groupCount) { idx -> ChartGroup(id = "g$idx") }

        fun groupIdAt(index: Int?): String {
            val safeIdx = (index ?: 0).coerceIn(0, groups.lastIndex)
            return groups[safeIdx].id
        }

        val bpms = mutableListOf<ChartBpm>()
        val timeScales = mutableListOf<ChartTimeScale>()
        val slides = mutableListOf<List<ChartNote>>()

        var currentGroupIndex = 0
        for (obj in doc.objects) {
            when (obj) {
                is UscBpmChange -> {
                    bpms.add(ChartBpm(beat = obj.beat, bpm = obj.bpm))
                }
                is UscTimeScaleChange -> {
                    timeScales.add(
                        ChartTimeScale(
                            groupId = groupIdAt(0),
                            beat = obj.beat,
                            timeScale = obj.timeScale,
                        ),
                    )
                }
                is UscTimeScaleGroup -> {
                    val gid = groupIdAt(currentGroupIndex++)
                    for (change in obj.changes) {
                        timeScales.add(
                            ChartTimeScale(
                                groupId = gid,
                                beat = change.beat,
                                timeScale = change.timeScale,
                            ),
                        )
                    }
                }
                is UscSingleNote -> {
                    slides.add(
                        listOf(
                            ChartNote(
                                groupId = groupIdAt(obj.timeScaleGroup),
                                stageId = stageId,
                                beat = obj.beat,
                                noteType = if (obj.trace) ChartNoteType.TRACE else ChartNoteType.DEFAULT,
                                isAttached = false,
                                left = obj.lane - obj.size,
                                size = obj.size * 2.0,
                                isCritical = obj.critical,
                                flickDirection = mapDirection(obj.direction),
                                connectorType = ChartConnectorType.ACTIVE,
                                connectorEase = ChartConnectorEase.LINEAR,
                                connectorActiveIsCritical = obj.critical,
                            ),
                        ),
                    )
                }
                is UscDamageNote -> {
                    slides.add(
                        listOf(
                            ChartNote(
                                groupId = groupIdAt(obj.timeScaleGroup),
                                stageId = stageId,
                                beat = obj.beat,
                                noteType = ChartNoteType.DAMAGE,
                                isAttached = false,
                                left = obj.lane - obj.size,
                                size = obj.size * 2.0,
                                isCritical = false,
                                flickDirection = ChartFlickDirection.NONE,
                                connectorType = ChartConnectorType.ACTIVE,
                                connectorEase = ChartConnectorEase.LINEAR,
                            ),
                        ),
                    )
                }
                is UscSlideNote -> {
                    if (obj.connections.isEmpty()) continue
                    val connectorType = if (obj.active) ChartConnectorType.ACTIVE else ChartConnectorType.GUIDE
                    val isSeparator = !obj.active
                    val connectorColor = when {
                        obj.active -> ChartColor.DEFAULT
                        obj.critical -> ChartColor.YELLOW
                        else -> ChartColor.GREEN
                    }
                    val connectorLayer = if (obj.active) ChartConnectorLayer.TOP else ChartConnectorLayer.BOTTOM
                    val denom = (obj.connections.size - 1).coerceAtLeast(1).toDouble()

                    val notes = obj.connections.mapIndexed { i, conn ->
                        val guideAlpha = if (obj.active) {
                            1.0
                        } else {
                            ((obj.connections.size - 1 - i) / denom) * 1.0 + (i / denom) * 0.2
                        }
                        when (conn) {
                            is UscSlideStartConnection -> ChartNote(
                                groupId = groupIdAt(conn.timeScaleGroup),
                                stageId = stageId,
                                beat = conn.beat,
                                noteType = mapJudgeType(conn.judgeType),
                                isAttached = false,
                                left = conn.lane - conn.size,
                                size = conn.size * 2.0,
                                isCritical = conn.critical,
                                flickDirection = ChartFlickDirection.NONE,
                                isConnectorSeparator = isSeparator,
                                connectorType = connectorType,
                                connectorEase = mapEase(conn.ease),
                                connectorColor = connectorColor,
                                connectorActiveIsCritical = obj.active && obj.critical,
                                connectorGuideAlpha = guideAlpha,
                                connectorLayer = connectorLayer,
                            )
                            is UscSlideTickConnection -> ChartNote(
                                groupId = groupIdAt(conn.timeScaleGroup),
                                stageId = stageId,
                                beat = conn.beat,
                                noteType = when {
                                    conn.trace -> ChartNoteType.TRACE
                                    conn.critical == null -> ChartNoteType.ANCHOR
                                    else -> ChartNoteType.DEFAULT
                                },
                                isAttached = false,
                                left = conn.lane - conn.size,
                                size = conn.size * 2.0,
                                isCritical = conn.critical ?: obj.critical,
                                flickDirection = ChartFlickDirection.NONE,
                                isConnectorSeparator = isSeparator,
                                connectorType = connectorType,
                                connectorEase = mapEase(conn.ease),
                                connectorColor = connectorColor,
                                connectorActiveIsCritical = obj.active && obj.critical,
                                connectorGuideAlpha = guideAlpha,
                                connectorLayer = connectorLayer,
                            )
                            is UscSlideAttachConnection -> ChartNote(
                                groupId = groupIdAt(conn.timeScaleGroup),
                                stageId = stageId,
                                beat = conn.beat,
                                noteType = if (conn.critical == null) ChartNoteType.ANCHOR else ChartNoteType.DEFAULT,
                                isAttached = true,
                                left = 0.0,
                                size = 0.0,
                                isCritical = conn.critical ?: obj.critical,
                                flickDirection = ChartFlickDirection.NONE,
                                isConnectorSeparator = isSeparator,
                                connectorType = connectorType,
                                connectorEase = ChartConnectorEase.LINEAR,
                                connectorColor = connectorColor,
                                connectorActiveIsCritical = obj.active && obj.critical,
                                connectorGuideAlpha = guideAlpha,
                                connectorLayer = connectorLayer,
                            )
                            is UscSlideIgnoreConnection -> ChartNote(
                                groupId = groupIdAt(conn.timeScaleGroup),
                                stageId = stageId,
                                beat = conn.beat,
                                noteType = ChartNoteType.ANCHOR,
                                isAttached = false,
                                left = conn.lane - conn.size,
                                size = conn.size * 2.0,
                                isCritical = false,
                                flickDirection = ChartFlickDirection.NONE,
                                isConnectorSeparator = isSeparator,
                                connectorType = connectorType,
                                connectorEase = mapEase(conn.ease),
                                connectorColor = connectorColor,
                                connectorActiveIsCritical = obj.active && obj.critical,
                                connectorGuideAlpha = guideAlpha,
                                connectorLayer = connectorLayer,
                            )
                            is UscSlideEndConnection -> ChartNote(
                                groupId = groupIdAt(conn.timeScaleGroup),
                                stageId = stageId,
                                beat = conn.beat,
                                noteType = mapJudgeType(conn.judgeType),
                                isAttached = false,
                                left = conn.lane - conn.size,
                                size = conn.size * 2.0,
                                isCritical = conn.critical,
                                flickDirection = mapDirection(conn.direction),
                                isConnectorSeparator = isSeparator,
                                connectorType = connectorType,
                                connectorEase = ChartConnectorEase.LINEAR,
                                connectorColor = connectorColor,
                                connectorActiveIsCritical = obj.active && obj.critical,
                                connectorGuideAlpha = guideAlpha,
                                connectorLayer = connectorLayer,
                            )
                        }
                    }
                    slides.add(notes)
                }
                is UscGuideNote -> {
                    if (obj.midpoints.isEmpty()) continue
                    val color = mapGuideColor(obj.color)
                    val startAlpha = when (obj.fade.lowercase()) {
                        "in" -> 0.0
                        else -> 1.0
                    }
                    val endAlpha = when (obj.fade.lowercase()) {
                        "out" -> 0.0
                        else -> 1.0
                    }
                    val notes = obj.midpoints.mapIndexed { i, midpoint ->
                        ChartNote(
                            groupId = groupIdAt(midpoint.timeScaleGroup),
                            stageId = stageId,
                            beat = midpoint.beat,
                            noteType = ChartNoteType.ANCHOR,
                            isAttached = false,
                            left = midpoint.lane - midpoint.size,
                            size = midpoint.size * 2.0,
                            isCritical = false,
                            flickDirection = ChartFlickDirection.NONE,
                            connectorType = ChartConnectorType.GUIDE,
                            connectorEase = mapEase(midpoint.ease),
                            connectorColor = color,
                            connectorGuideAlpha = if (i == 0) startAlpha else endAlpha,
                            connectorLayer = ChartConnectorLayer.TOP,
                        )
                    }
                    slides.add(notes)
                }
            }
        }

        return Chart(
            bgmOffset = doc.offset,
            initialLife = 1000,
            isDynamicStages = false,
            bpms = bpms,
            groups = groups,
            stages = listOf(ChartStage(id = stageId)),
            timeScales = timeScales,
            slides = slides,
        )
    }

    private fun mapJudgeType(judgeType: String): ChartNoteType = when (judgeType.lowercase()) {
        "trace" -> ChartNoteType.TRACE
        "none" -> ChartNoteType.ANCHOR
        else -> ChartNoteType.DEFAULT
    }

    private fun mapDirection(direction: String?): ChartFlickDirection = when (direction?.lowercase()) {
        "up" -> ChartFlickDirection.UP
        "left" -> ChartFlickDirection.UP_LEFT
        "right" -> ChartFlickDirection.UP_RIGHT
        else -> ChartFlickDirection.NONE
    }

    private fun mapEase(ease: String): ChartConnectorEase = when (ease.lowercase()) {
        "in" -> ChartConnectorEase.IN
        "out" -> ChartConnectorEase.OUT
        "inout" -> ChartConnectorEase.IN_OUT
        "outin" -> ChartConnectorEase.OUT_IN
        "none" -> ChartConnectorEase.NONE
        else -> ChartConnectorEase.LINEAR
    }

    private fun mapGuideColor(color: String): ChartColor = when (color.lowercase()) {
        "neutral" -> ChartColor.NEUTRAL
        "red" -> ChartColor.RED
        "green" -> ChartColor.GREEN
        "blue" -> ChartColor.BLUE
        "yellow" -> ChartColor.YELLOW
        "purple" -> ChartColor.PURPLE
        "cyan" -> ChartColor.CYAN
        "black" -> ChartColor.BLACK
        else -> ChartColor.GREEN
    }
}
