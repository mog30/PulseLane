package com.mog30.pulselane.core.model.chart

enum class ChartGenerateSimLines(val code: Int) {
    GLOBAL(0),
    ISOLATED(1),
}

enum class ChartTimeScaleEase(val code: Int) {
    NONE(0),
    LINEAR(1),
    IN_QUAD(2),
    OUT_QUAD(3),
    IN_OUT_QUAD(4),
    OUT_IN_QUAD(5),
}

enum class ChartTimeScaleTransition(val code: Int) {
    TIMESCALE(0),
    SCROLL(1),
}

enum class ChartNoteType {
    DEFAULT,
    TRACE,
    ANCHOR,
    DAMAGE,
    FORCE_TICK,
    FORCE_NON_TICK,
}

enum class ChartFlickDirection(val code: Int) {
    NONE(0),
    UP(0),
    UP_LEFT(1),
    UP_RIGHT(2),
    DOWN(3),
    DOWN_LEFT(4),
    DOWN_RIGHT(5),
}

enum class ChartColor(val code: Int) {
    DEFAULT(0),
    NEUTRAL(1),
    RED(2),
    GREEN(3),
    BLUE(4),
    YELLOW(5),
    PURPLE(6),
    CYAN(7),
    BLACK(8),
}

enum class ChartNoteSfx(val code: Int) {
    DEFAULT(0),
    NONE(1),
    NORMAL_TAP(2),
    NORMAL_FLICK(3),
    NORMAL_TRACE(4),
    NORMAL_TICK(5),
    CRITICAL_TAP(6),
    CRITICAL_FLICK(7),
    CRITICAL_TRACE(8),
    CRITICAL_TICK(9),
    DAMAGE(10),
}

enum class ChartConnectorType {
    ACTIVE,
    GUIDE,
    DAMAGE,
}

enum class ChartConnectorEase(val code: Int) {
    NONE(0),
    LINEAR(1),
    IN(2),
    OUT(3),
    IN_OUT(4),
    OUT_IN(5),
}

enum class ChartConnectorLayer(val code: Int) {
    TOP(0),
    BOTTOM(1),
    UNDER(2),
    OVER(3),
}

enum class ChartConnectorPresentation(val code: Int) {
    DEFAULT(0),
    FULL_SCREEN(1),
}

data class ChartBpm(
    val beat: Double,
    val bpm: Double,
    val meter: Double = 4.0,
)

data class ChartGroup(
    val id: String,
    val editorName: String? = null,
    val forceNoteSpeed: Double? = null,
)

data class ChartStage(
    val id: String,
    val editorName: String? = null,
    val isFromStart: Boolean = true,
    val isUntilEnd: Boolean = true,
    val generateSimLines: ChartGenerateSimLines = ChartGenerateSimLines.GLOBAL,
)

data class ChartTimeScale(
    val groupId: String,
    val beat: Double,
    val timeScale: Double,
    val skip: Double = 0.0,
    val ease: ChartTimeScaleEase = ChartTimeScaleEase.NONE,
    val transition: ChartTimeScaleTransition = ChartTimeScaleTransition.TIMESCALE,
    val hideNotes: Boolean = false,
    val editorLane: Double = -6.0,
)

/**
 * Editable chart note (Intermediate Representation matching `sonolus-next-sekai-editor`).
 * Uses [left] (leftmost lane edge, typically -6..6) and full width [size] (typically 1..12),
 * converting to Next SEKAI `LevelData` center `lane = left + size / 2` and half-width `size / 2`.
 */
data class ChartNote(
    val groupId: String,
    val stageId: String = DEFAULT_STAGE_ID,
    val beat: Double,
    val noteType: ChartNoteType = ChartNoteType.DEFAULT,
    val isAttached: Boolean = false,
    val left: Double,
    val size: Double,
    val elevation: Double = 0.0,
    val isCritical: Boolean = false,
    val flickDirection: ChartFlickDirection = ChartFlickDirection.NONE,
    val noteColor: ChartColor = ChartColor.DEFAULT,
    val isFake: Boolean = false,
    val sfx: ChartNoteSfx = ChartNoteSfx.DEFAULT,
    val isConnectorSeparator: Boolean = false,
    val connectorType: ChartConnectorType = ChartConnectorType.ACTIVE,
    val connectorEase: ChartConnectorEase = ChartConnectorEase.LINEAR,
    val connectorColor: ChartColor = ChartColor.DEFAULT,
    val connectorIsFake: Boolean = false,
    val connectorActiveIsCritical: Boolean = false,
    val connectorGuideAlpha: Double = 1.0,
    val connectorLayer: ChartConnectorLayer = ChartConnectorLayer.TOP,
    val connectorIsPassThrough: Boolean = false,
    val connectorPresentation: ChartConnectorPresentation = ChartConnectorPresentation.DEFAULT,
) {
    val centerLane: Double get() = left + size / 2.0
    val halfSize: Double get() = size / 2.0

    companion object {
        const val DEFAULT_GROUP_ID = "g0"
        const val DEFAULT_STAGE_ID = "s0"
    }
}

data class Chart(
    val bgmOffset: Double = 0.0,
    val initialLife: Int = 1000,
    val isDynamicStages: Boolean = false,
    val bpms: List<ChartBpm> = emptyList(),
    val groups: List<ChartGroup> = listOf(ChartGroup(id = ChartNote.DEFAULT_GROUP_ID)),
    val stages: List<ChartStage> = listOf(ChartStage(id = ChartNote.DEFAULT_STAGE_ID)),
    val timeScales: List<ChartTimeScale> = emptyList(),
    val slides: List<List<ChartNote>> = emptyList(),
)
