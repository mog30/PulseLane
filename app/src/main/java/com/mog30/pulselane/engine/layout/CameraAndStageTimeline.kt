package com.mog30.pulselane.engine.layout

import com.mog30.pulselane.core.model.sonolus.LevelDataEntityJson
import com.mog30.pulselane.core.model.sonolus.LevelDataJson
import com.mog30.pulselane.engine.math.EaseType
import com.mog30.pulselane.engine.math.Easing
import com.mog30.pulselane.engine.math.MathUtils
import com.mog30.pulselane.engine.timing.BpmTimeline
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class DivisionParity(val code: Int) {
    EVEN(0),
    ODD(1);

    companion object {
        fun fromCode(code: Int): DivisionParity = if (code == 1) ODD else EVEN
    }
}

enum class StageBorderStyle(val code: Int) {
    DEFAULT(0),
    LIGHT(1),
    DISABLED(2),
    MEDIUM(3);

    companion object {
        fun fromCode(code: Int): StageBorderStyle = entries.getOrElse(code) { DEFAULT }
    }
}

enum class JudgeLineStyle(val code: Int) {
    DEFAULT(0),
    SINGLE_LINE(1);

    companion object {
        fun fromCode(code: Int): JudgeLineStyle = if (code == 1) SINGLE_LINE else DEFAULT
    }
}

enum class JudgeLineColor(val code: Int) {
    NEUTRAL(0),
    RED(1),
    GREEN(2),
    BLUE(3),
    YELLOW(4),
    PURPLE(5),
    CYAN(6),
    BLACK(7);

    companion object {
        fun fromCode(code: Int): JudgeLineColor = entries.getOrElse(code) { NEUTRAL }
    }
}

/**
 * Helper for exact `query_event_list` binary search over sorted event timestamps.
 * Returns the index `a` of the active preceding event (or `-1` if [key] precedes `times[0]`).
 * The following event index is always `b = if (a + 1 < times.size) a + 1 else -1`.
 */
internal object EventTimelineSearch {
    fun findPrecedingIndex(times: DoubleArray, key: Double, strict: Boolean): Int {
        val n = times.size
        if (n == 0) return -1
        if (strict) {
            if (times[0] >= key) return -1
            if (times[n - 1] < key) return n - 1
            var lo = 0
            var hi = n - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                if (times[mid] < key) {
                    lo = mid + 1
                } else {
                    hi = mid - 1
                }
            }
            return hi
        } else {
            if (times[0] > key) return -1
            if (times[n - 1] <= key) return n - 1
            var lo = 0
            var hi = n - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                if (times[mid] <= key) {
                    lo = mid + 1
                } else {
                    hi = mid - 1
                }
            }
            return hi
        }
    }

    /**
     * Collects linked entities starting at [firstRef] following `next` pointers (with cycle guard),
     * or falls back to [fallbackEntities] sorted stably by `#BEAT` if [firstRef] is absent.
     */
    fun collectChainOrFallback(
        firstRef: String?,
        byName: Map<String, LevelDataEntityJson>,
        fallbackEntities: List<LevelDataEntityJson>,
    ): List<LevelDataEntityJson> {
        if (!firstRef.isNullOrEmpty()) {
            val result = ArrayList<LevelDataEntityJson>()
            val visited = HashSet<String>()
            var ref: String? = firstRef
            while (ref != null && visited.add(ref)) {
                val entity = byName[ref] ?: break
                result.add(entity)
                ref = entity.getRef("next")
            }
            return result
        }
        return fallbackEntities.sortedBy { it.getValue("#BEAT") ?: 0.0 }
    }
}

/**
 * Compiled, flat-array Zero-GC timeline for `CameraChange` events.
 * Exact port of `get_camera_info` in `sekai/lib/layout.py` and `CameraChange.preprocess` in `dynamic_stage.py`.
 */
class CameraTimeline private constructor(
    private val times: DoubleArray,
    private val lanes: DoubleArray,
    private val sizes: DoubleArray,
    private val zooms: DoubleArray,
    private val zoomTargetLanes: DoubleArray,
    private val zoomTargetYs: DoubleArray,
    private val zoomVerticalAligns: IntArray,
    private val rotates: DoubleArray,
    private val stageTilts: DoubleArray,
    private val easeCodes: IntArray,
) {
    val eventCount: Int get() = times.size
    val hasEvents: Boolean get() = times.isNotEmpty()

    private val scratchVecA = MutableVec2()
    private val scratchVecB = MutableVec2()
    private val scratchVecC = MutableVec2()
    private val scratchVecD = MutableVec2()

    fun sample(
        time: Double,
        layout: StageLayout,
        out: CameraState,
        rightLimit: Boolean = true,
        exact: Boolean = false,
    ): CameraState {
        val n = times.size
        if (n == 0) return out.setDefault()

        val aIdx = EventTimelineSearch.findPrecedingIndex(times, time, strict = !rightLimit)
        val bIdx = if (aIdx + 1 < n) aIdx + 1 else -1

        if (aIdx >= 0) {
            val sizeA = max(StageLayout.CAMERA_MIN_SIZE, sizes[aIdx])
            if (bIdx >= 0) {
                val sizeB = max(StageLayout.CAMERA_MIN_SIZE, sizes[bIdx])
                val easeA = EaseType.fromCode(easeCodes[aIdx])
                val p = Easing.eventProgress(easeA, time, times[aIdx], times[bIdx], rightLimit, exact)
                layout.cameraZoomTargetAt(lanes[aIdx], sizeA, zoomTargetLanes[aIdx], zoomTargetYs[aIdx], stageTilts[aIdx], scratchVecA)
                layout.cameraZoomTargetAt(lanes[bIdx], sizeB, zoomTargetLanes[bIdx], zoomTargetYs[bIdx], stageTilts[bIdx], scratchVecB)
                layout.cameraZoomAnchor(ZoomVerticalAlign.fromCode(zoomVerticalAligns[aIdx]), scratchVecC)
                layout.cameraZoomAnchor(ZoomVerticalAlign.fromCode(zoomVerticalAligns[bIdx]), scratchVecD)

                out.lane = MathUtils.lerp(lanes[aIdx], lanes[bIdx], p)
                out.size = max(StageLayout.CAMERA_MIN_SIZE, MathUtils.lerp(sizes[aIdx], sizes[bIdx], p))
                out.zoom = max(StageLayout.CAMERA_MIN_ZOOM, MathUtils.lerp(zooms[aIdx], zooms[bIdx], p))
                out.zoomTargetLane = MathUtils.lerp(zoomTargetLanes[aIdx], zoomTargetLanes[bIdx], p)
                out.zoomTargetX = MathUtils.lerp(scratchVecA.x, scratchVecB.x, p)
                out.zoomTargetY = MathUtils.lerp(scratchVecA.y, scratchVecB.y, p)
                out.zoomAnchorX = MathUtils.lerp(scratchVecC.x, scratchVecD.x, p)
                out.zoomAnchorY = MathUtils.lerp(scratchVecC.y, scratchVecD.y, p)
                out.rotate = MathUtils.lerp(rotates[aIdx], rotates[bIdx], p)
                out.stageTilt = MathUtils.lerp(stageTilts[aIdx], stageTilts[bIdx], p)
                return out
            }
            layout.cameraZoomTargetAt(lanes[aIdx], sizeA, zoomTargetLanes[aIdx], zoomTargetYs[aIdx], stageTilts[aIdx], scratchVecA)
            layout.cameraZoomAnchor(ZoomVerticalAlign.fromCode(zoomVerticalAligns[aIdx]), scratchVecC)
            out.lane = lanes[aIdx]
            out.size = sizeA
            out.zoom = zooms[aIdx]
            out.zoomTargetLane = zoomTargetLanes[aIdx]
            out.zoomTargetX = scratchVecA.x
            out.zoomTargetY = scratchVecA.y
            out.zoomAnchorX = scratchVecC.x
            out.zoomAnchorY = scratchVecC.y
            out.rotate = rotates[aIdx]
            out.stageTilt = stageTilts[aIdx]
            return out
        }

        // Before first event: first event applies
        val sizeB = max(StageLayout.CAMERA_MIN_SIZE, sizes[bIdx])
        layout.cameraZoomTargetAt(lanes[bIdx], sizeB, zoomTargetLanes[bIdx], zoomTargetYs[bIdx], stageTilts[bIdx], scratchVecB)
        layout.cameraZoomAnchor(ZoomVerticalAlign.fromCode(zoomVerticalAligns[bIdx]), scratchVecD)
        out.lane = lanes[bIdx]
        out.size = sizeB
        out.zoom = zooms[bIdx]
        out.zoomTargetLane = zoomTargetLanes[bIdx]
        out.zoomTargetX = scratchVecB.x
        out.zoomTargetY = scratchVecB.y
        out.zoomAnchorX = scratchVecD.x
        out.zoomAnchorY = scratchVecD.y
        out.rotate = rotates[bIdx]
        out.stageTilt = stageTilts[bIdx]
        return out
    }

    companion object {
        val EMPTY = CameraTimeline(
            DoubleArray(0),
            DoubleArray(0),
            DoubleArray(0),
            DoubleArray(0),
            DoubleArray(0),
            DoubleArray(0),
            IntArray(0),
            DoubleArray(0),
            DoubleArray(0),
            IntArray(0),
        )

        fun fromEntities(
            entities: List<LevelDataEntityJson>,
            bpmTimeline: BpmTimeline,
            mirror: Boolean = false,
        ): CameraTimeline {
            if (entities.isEmpty()) return EMPTY
            val n = entities.size
            val times = DoubleArray(n)
            val lanes = DoubleArray(n)
            val sizes = DoubleArray(n)
            val zooms = DoubleArray(n)
            val zoomTargetLanes = DoubleArray(n)
            val zoomTargetYs = DoubleArray(n)
            val zoomVerticalAligns = IntArray(n)
            val rotates = DoubleArray(n)
            val stageTilts = DoubleArray(n)
            val easeCodes = IntArray(n)

            for (i in 0 until n) {
                val e = entities[i]
                val beat = e.getValue("#BEAT") ?: 0.0
                val rawLane = e.getValue("lane") ?: 0.0
                val rawSize = e.getValue("size") ?: 6.0
                val rawZoom = max(StageLayout.CAMERA_MIN_ZOOM, e.getValue("zoom") ?: 1.0)
                val rawTargetLane = e.getValue("zoomTargetLane") ?: 0.0
                val rawTargetY = e.getValue("zoomTargetY") ?: 0.0
                val rawAlign = (e.getValue("zoomVerticalAlign") ?: 0.0).toInt()
                val rawRotateRad = (e.getValue("rotate") ?: 0.0) * PI / 180.0
                val rawTilt = MathUtils.clamp(e.getValue("stageTilt") ?: 1.0, 0.0, 1.0)
                val rawEase = (e.getValue("ease") ?: 0.0).toInt()

                times[i] = bpmTimeline.beatToTime(beat)
                lanes[i] = if (mirror) -rawLane else rawLane
                sizes[i] = if (rawSize > 0.0) rawSize else 6.0
                zooms[i] = rawZoom
                zoomTargetLanes[i] = if (mirror) -rawTargetLane else rawTargetLane
                zoomTargetYs[i] = rawTargetY
                zoomVerticalAligns[i] = ZoomVerticalAlign.fromCode(rawAlign).code
                rotates[i] = if (mirror) -rawRotateRad else rawRotateRad
                stageTilts[i] = rawTilt
                easeCodes[i] = EaseType.fromCode(rawEase).code
            }
            return CameraTimeline(
                times = times,
                lanes = lanes,
                sizes = sizes,
                zooms = zooms,
                zoomTargetLanes = zoomTargetLanes,
                zoomTargetYs = zoomTargetYs,
                zoomVerticalAligns = zoomVerticalAligns,
                rotates = rotates,
                stageTilts = stageTilts,
                easeCodes = easeCodes,
            )
        }
    }
}

/**
 * Mutable, Zero-GC sampled properties of a dynamic stage at a given frame/time.
 * Mirrors `StageProps` in `sekai/lib/stage.py`.
 */
class MutableStageProps(
    var lane: Double = 0.0,
    var width: Double = 6.0,
    var maskNotes: Boolean = false,
    var pivotLane: Double = 0.0,
    var divisionSizeStart: Int = 2,
    var divisionParityStart: DivisionParity = DivisionParity.EVEN,
    var divisionSizeEnd: Int = 2,
    var divisionParityEnd: DivisionParity = DivisionParity.EVEN,
    var divisionProgress: Double = 0.0,
    var yOffset: Double = 0.0,
    var laneColorStart: Int = 0,
    var laneColorEnd: Int = 0,
    var judgeLineColorStart: JudgeLineColor = JudgeLineColor.NEUTRAL,
    var judgeLineColorEnd: JudgeLineColor = JudgeLineColor.NEUTRAL,
    var judgeLineStyleStart: JudgeLineStyle = JudgeLineStyle.DEFAULT,
    var judgeLineStyleEnd: JudgeLineStyle = JudgeLineStyle.DEFAULT,
    var leftBorderStyleStart: StageBorderStyle = StageBorderStyle.DEFAULT,
    var leftBorderStyleEnd: StageBorderStyle = StageBorderStyle.DEFAULT,
    var rightBorderStyleStart: StageBorderStyle = StageBorderStyle.DEFAULT,
    var rightBorderStyleEnd: StageBorderStyle = StageBorderStyle.DEFAULT,
    var styleProgress: Double = 0.0,
    var laneAlpha: Double = 1.0,
    var judgeLineAlpha: Double = 1.0,
    var divisionLineAlpha: Double = 1.0,
    var noteAlpha: Double = 1.0,
    var fullWidth: Double = 0.0,
    var rotate: Double = 0.0,
    var xLaneTranslate: Double = 0.0,
    var yLaneTranslate: Double = 0.0,
    var centerWeight: Double = 0.0,
    var elevation: Double = 0.0,
    var rotationCenterStart: StageRotationCenter = StageRotationCenter.MASK_CENTER,
    var rotationCenterEnd: StageRotationCenter = StageRotationCenter.MASK_CENTER,
    var rotationCenterProgress: Double = 0.0,
    var rotationCenterXOffset: Double = 0.0,
    var rotationCenterYOffset: Double = 0.0,
) {
    fun resetDefaults() {
        lane = 0.0
        width = 6.0
        maskNotes = false
        pivotLane = 0.0
        divisionSizeStart = 2
        divisionParityStart = DivisionParity.EVEN
        divisionSizeEnd = 2
        divisionParityEnd = DivisionParity.EVEN
        divisionProgress = 0.0
        yOffset = 0.0
        laneColorStart = 0
        laneColorEnd = 0
        judgeLineColorStart = JudgeLineColor.NEUTRAL
        judgeLineColorEnd = JudgeLineColor.NEUTRAL
        judgeLineStyleStart = JudgeLineStyle.DEFAULT
        judgeLineStyleEnd = JudgeLineStyle.DEFAULT
        leftBorderStyleStart = StageBorderStyle.DEFAULT
        leftBorderStyleEnd = StageBorderStyle.DEFAULT
        rightBorderStyleStart = StageBorderStyle.DEFAULT
        rightBorderStyleEnd = StageBorderStyle.DEFAULT
        styleProgress = 0.0
        laneAlpha = 1.0
        judgeLineAlpha = 1.0
        divisionLineAlpha = 1.0
        noteAlpha = 1.0
        fullWidth = 0.0
        rotate = 0.0
        xLaneTranslate = 0.0
        yLaneTranslate = 0.0
        centerWeight = 0.0
        elevation = 0.0
        rotationCenterStart = StageRotationCenter.MASK_CENTER
        rotationCenterEnd = StageRotationCenter.MASK_CENTER
        rotationCenterProgress = 0.0
        rotationCenterXOffset = 0.0
        rotationCenterYOffset = 0.0
    }

    fun hasTransform(): Boolean =
        rotate != 0.0 || xLaneTranslate != 0.0 || yLaneTranslate != 0.0 || centerWeight != 0.0 || elevation != 0.0
}

/**
 * Compiled flat-array dynamic stage with 4 independent event tracks
 * (`StageMaskChange`, `StagePivotChange`, `StageStyleChange`, `StageTransformChange`).
 */
class CompiledDynamicStage internal constructor(
    val stageIndex: Int,
    val name: String,
    val fromStart: Boolean,
    val untilEnd: Boolean,
    val startTime: Double,
    val endTime: Double,
    val drawStartTime: Double,
    val drawEndTime: Double,
    val isStatic: Boolean,
    val hasStageTransforms: Boolean,
    // Mask track
    private val maskTimes: DoubleArray,
    private val maskLanes: DoubleArray,
    private val maskSizes: DoubleArray,
    private val maskNotes: BooleanArray,
    private val maskEases: IntArray,
    // Pivot track
    private val pivotTimes: DoubleArray,
    private val pivotLanes: DoubleArray,
    private val pivotDivSizes: IntArray,
    private val pivotDivParities: IntArray,
    private val pivotYOffsets: DoubleArray,
    private val pivotEases: IntArray,
    // Style track
    private val styleTimes: DoubleArray,
    private val styleLaneColors: IntArray,
    private val styleJudgeColors: IntArray,
    private val styleJudgeStyles: IntArray,
    private val styleLeftBorders: IntArray,
    private val styleRightBorders: IntArray,
    private val styleFullWidths: BooleanArray,
    private val styleLaneAlphas: DoubleArray,
    private val styleJudgeAlphas: DoubleArray,
    private val styleDivAlphas: DoubleArray,
    private val styleNoteAlphas: DoubleArray,
    private val styleEases: IntArray,
    // Transform track
    private val trTimes: DoubleArray,
    private val trRotates: DoubleArray,
    private val trXTranslates: DoubleArray,
    private val trYTranslates: DoubleArray,
    private val trCenterWeights: DoubleArray,
    private val trElevations: DoubleArray,
    private val trRotCenters: IntArray,
    private val trRotCenterXOffsets: DoubleArray,
    private val trRotCenterYOffsets: DoubleArray,
    private val trEases: IntArray,
) {
    val currentProps: MutableStageProps = MutableStageProps()
    val currentScreenTransform: StageScreenTransform = StageScreenTransform()
    private val scratchStageTransform = MutableStageTransform()

    fun sampleProps(
        time: Double,
        out: MutableStageProps,
        rightLimit: Boolean = true,
        exact: Boolean = false,
    ): MutableStageProps {
        out.resetDefaults()
        sampleMask(time, out, rightLimit, exact)
        samplePivot(time, out, rightLimit, exact)
        sampleStyle(time, out, rightLimit, exact)
        sampleTransform(time, out, rightLimit, exact)
        return out
    }

    fun prepareFrame(time: Double, layout: StageLayout, cameraTransform: LayoutTransform) {
        sampleProps(time, currentProps, rightLimit = true, exact = false)
        computeScreenTransform(layout, cameraTransform, currentProps, 0.0, currentScreenTransform)
    }

    fun computeScreenTransform(
        layout: StageLayout,
        cameraTransform: LayoutTransform,
        props: MutableStageProps,
        elevationOffset: Double = 0.0,
        out: StageScreenTransform,
    ): StageScreenTransform {
        if (!props.hasTransform() && elevationOffset == 0.0) {
            return out.setIdentity()
        }
        layout.computeStageTransform(
            camera = cameraTransform,
            stageRotate = props.rotate,
            xLaneTranslate = props.xLaneTranslate,
            yLaneTranslate = props.yLaneTranslate,
            maskLane = props.lane,
            centerWeight = props.centerWeight,
            elevation = props.elevation + elevationOffset,
            rotationCenter = props.rotationCenterStart,
            nextRotationCenter = props.rotationCenterEnd,
            rotationCenterProgress = props.rotationCenterProgress,
            rotationCenterXOffset = props.rotationCenterXOffset,
            rotationCenterYOffset = props.rotationCenterYOffset,
            out = scratchStageTransform,
        )
        return scratchStageTransform.toScreenTransform(out)
    }

    private fun sampleMask(time: Double, out: MutableStageProps, rightLimit: Boolean, exact: Boolean) {
        val n = maskTimes.size
        if (n == 0) return
        val a = EventTimelineSearch.findPrecedingIndex(maskTimes, time, strict = !rightLimit)
        val b = if (a + 1 < n) a + 1 else -1
        if (a >= 0) {
            out.lane = maskLanes[a]
            out.width = maskSizes[a]
            out.maskNotes = maskNotes[a]
            if (b >= 0) {
                val p = Easing.eventProgress(EaseType.fromCode(maskEases[a]), time, maskTimes[a], maskTimes[b], rightLimit, exact)
                out.lane = MathUtils.lerp(maskLanes[a], maskLanes[b], p)
                out.width = max(0.0, MathUtils.lerp(maskSizes[a], maskSizes[b], p))
            }
        } else if (b >= 0) {
            out.lane = maskLanes[b]
            out.width = maskSizes[b]
            out.maskNotes = maskNotes[b]
        }
    }

    private fun samplePivot(time: Double, out: MutableStageProps, rightLimit: Boolean, exact: Boolean) {
        val n = pivotTimes.size
        if (n == 0) return
        val a = EventTimelineSearch.findPrecedingIndex(pivotTimes, time, strict = !rightLimit)
        val b = if (a + 1 < n) a + 1 else -1
        if (a >= 0) {
            out.pivotLane = pivotLanes[a]
            out.divisionSizeStart = pivotDivSizes[a]
            out.divisionParityStart = DivisionParity.fromCode(pivotDivParities[a])
            out.divisionSizeEnd = out.divisionSizeStart
            out.divisionParityEnd = out.divisionParityStart
            out.divisionProgress = 0.0
            out.yOffset = pivotYOffsets[a]
            if (b >= 0) {
                val p = Easing.eventProgress(EaseType.fromCode(pivotEases[a]), time, pivotTimes[a], pivotTimes[b], rightLimit, exact)
                out.pivotLane = MathUtils.lerp(pivotLanes[a], pivotLanes[b], p)
                out.divisionSizeEnd = pivotDivSizes[b]
                out.divisionParityEnd = DivisionParity.fromCode(pivotDivParities[b])
                out.divisionProgress = p
                out.yOffset = MathUtils.lerp(pivotYOffsets[a], pivotYOffsets[b], p)
            }
        } else if (b >= 0) {
            out.pivotLane = pivotLanes[b]
            out.divisionSizeStart = pivotDivSizes[b]
            out.divisionParityStart = DivisionParity.fromCode(pivotDivParities[b])
            out.divisionSizeEnd = out.divisionSizeStart
            out.divisionParityEnd = out.divisionParityStart
            out.yOffset = pivotYOffsets[b]
        }
    }

    private fun sampleStyle(time: Double, out: MutableStageProps, rightLimit: Boolean, exact: Boolean) {
        val n = styleTimes.size
        if (n == 0) return
        val a = EventTimelineSearch.findPrecedingIndex(styleTimes, time, strict = !rightLimit)
        val b = if (a + 1 < n) a + 1 else -1
        if (a >= 0) {
            out.laneColorStart = styleLaneColors[a]
            out.laneColorEnd = styleLaneColors[a]
            out.judgeLineColorStart = JudgeLineColor.fromCode(styleJudgeColors[a])
            out.judgeLineColorEnd = out.judgeLineColorStart
            out.judgeLineStyleStart = JudgeLineStyle.fromCode(styleJudgeStyles[a])
            out.judgeLineStyleEnd = out.judgeLineStyleStart
            out.leftBorderStyleStart = StageBorderStyle.fromCode(styleLeftBorders[a])
            out.leftBorderStyleEnd = out.leftBorderStyleStart
            out.rightBorderStyleStart = StageBorderStyle.fromCode(styleRightBorders[a])
            out.rightBorderStyleEnd = out.rightBorderStyleStart
            out.styleProgress = 0.0
            out.laneAlpha = styleLaneAlphas[a]
            out.judgeLineAlpha = styleJudgeAlphas[a]
            out.divisionLineAlpha = styleDivAlphas[a]
            out.noteAlpha = styleNoteAlphas[a]
            out.fullWidth = if (styleFullWidths[a]) 1.0 else 0.0
            if (b >= 0) {
                val p = Easing.eventProgress(EaseType.fromCode(styleEases[a]), time, styleTimes[a], styleTimes[b], rightLimit, exact)
                out.laneColorEnd = styleLaneColors[b]
                out.judgeLineColorEnd = JudgeLineColor.fromCode(styleJudgeColors[b])
                out.judgeLineStyleEnd = JudgeLineStyle.fromCode(styleJudgeStyles[b])
                out.leftBorderStyleEnd = StageBorderStyle.fromCode(styleLeftBorders[b])
                out.rightBorderStyleEnd = StageBorderStyle.fromCode(styleRightBorders[b])
                out.styleProgress = p
                out.laneAlpha = MathUtils.clamp(MathUtils.lerp(styleLaneAlphas[a], styleLaneAlphas[b], p), 0.0, 1.0)
                out.judgeLineAlpha = MathUtils.clamp(MathUtils.lerp(styleJudgeAlphas[a], styleJudgeAlphas[b], p), 0.0, 1.0)
                out.divisionLineAlpha = MathUtils.clamp(MathUtils.lerp(styleDivAlphas[a], styleDivAlphas[b], p), 0.0, 1.0)
                out.noteAlpha = MathUtils.clamp(MathUtils.lerp(styleNoteAlphas[a], styleNoteAlphas[b], p), 0.0, 1.0)
                val fwA = if (styleFullWidths[a]) 1.0 else 0.0
                val fwB = if (styleFullWidths[b]) 1.0 else 0.0
                out.fullWidth = MathUtils.clamp(MathUtils.lerp(fwA, fwB, p), 0.0, 1.0)
            }
        } else if (b >= 0) {
            out.laneColorStart = styleLaneColors[b]
            out.laneColorEnd = styleLaneColors[b]
            out.judgeLineColorStart = JudgeLineColor.fromCode(styleJudgeColors[b])
            out.judgeLineColorEnd = out.judgeLineColorStart
            out.judgeLineStyleStart = JudgeLineStyle.fromCode(styleJudgeStyles[b])
            out.judgeLineStyleEnd = out.judgeLineStyleStart
            out.leftBorderStyleStart = StageBorderStyle.fromCode(styleLeftBorders[b])
            out.leftBorderStyleEnd = out.leftBorderStyleStart
            out.rightBorderStyleStart = StageBorderStyle.fromCode(styleRightBorders[b])
            out.rightBorderStyleEnd = out.rightBorderStyleStart
            out.laneAlpha = styleLaneAlphas[b]
            out.judgeLineAlpha = styleJudgeAlphas[b]
            out.divisionLineAlpha = styleDivAlphas[b]
            out.noteAlpha = styleNoteAlphas[b]
            out.fullWidth = if (styleFullWidths[b]) 1.0 else 0.0
        }
    }

    private fun sampleTransform(time: Double, out: MutableStageProps, rightLimit: Boolean, exact: Boolean) {
        val n = trTimes.size
        if (n == 0) return
        val a = EventTimelineSearch.findPrecedingIndex(trTimes, time, strict = !rightLimit)
        val b = if (a + 1 < n) a + 1 else -1
        if (a >= 0) {
            out.rotate = trRotates[a]
            out.xLaneTranslate = trXTranslates[a]
            out.yLaneTranslate = trYTranslates[a]
            out.centerWeight = trCenterWeights[a]
            out.elevation = trElevations[a]
            out.rotationCenterStart = StageRotationCenter.fromCode(trRotCenters[a])
            out.rotationCenterEnd = out.rotationCenterStart
            out.rotationCenterProgress = 0.0
            out.rotationCenterXOffset = trRotCenterXOffsets[a]
            out.rotationCenterYOffset = trRotCenterYOffsets[a]
            if (b >= 0) {
                val p = Easing.eventProgress(EaseType.fromCode(trEases[a]), time, trTimes[a], trTimes[b], rightLimit, exact)
                out.rotate = MathUtils.lerp(trRotates[a], trRotates[b], p)
                out.xLaneTranslate = MathUtils.lerp(trXTranslates[a], trXTranslates[b], p)
                out.yLaneTranslate = MathUtils.lerp(trYTranslates[a], trYTranslates[b], p)
                out.centerWeight = MathUtils.lerp(trCenterWeights[a], trCenterWeights[b], p)
                out.elevation = MathUtils.lerp(trElevations[a], trElevations[b], p)
                out.rotationCenterEnd = StageRotationCenter.fromCode(trRotCenters[b])
                out.rotationCenterProgress = p
                out.rotationCenterXOffset = MathUtils.lerp(trRotCenterXOffsets[a], trRotCenterXOffsets[b], p)
                out.rotationCenterYOffset = MathUtils.lerp(trRotCenterYOffsets[a], trRotCenterYOffsets[b], p)
            }
        } else if (b >= 0) {
            out.rotate = trRotates[b]
            out.xLaneTranslate = trXTranslates[b]
            out.yLaneTranslate = trYTranslates[b]
            out.centerWeight = trCenterWeights[b]
            out.elevation = trElevations[b]
            out.rotationCenterStart = StageRotationCenter.fromCode(trRotCenters[b])
            out.rotationCenterEnd = out.rotationCenterStart
            out.rotationCenterXOffset = trRotCenterXOffsets[b]
            out.rotationCenterYOffset = trRotCenterYOffsets[b]
        }
    }
}

/**
 * Holds the level's [CameraTimeline] and all [CompiledDynamicStage] instances,
 * providing Zero-GC frame preparation for the engine and renderer.
 */
class DynamicStageManager private constructor(
    val cameraTimeline: CameraTimeline,
    private val stages: Array<CompiledDynamicStage>,
    private val stageNameToIndex: Map<String, Int>,
    val hasDynamicStages: Boolean,
    val hasStageTransforms: Boolean,
    val skipDefaultStage: Boolean,
) {
    val stageCount: Int get() = stages.size

    private val scratchCamera = CameraState()
    private val scratchLayoutTransform = LayoutTransform()

    fun stageIndexOf(name: String?): Int {
        if (name == null) return NO_STAGE_INDEX
        return stageNameToIndex[name] ?: NO_STAGE_INDEX
    }

    fun stageAt(index: Int): CompiledDynamicStage? =
        if (index in stages.indices) stages[index] else null

    /**
     * Samples the camera at [now], updates [layout] (`DynamicLayout`), and prepares all active stages.
     * 100% Zero-GC.
     */
    fun prepareFrame(now: Double, layout: StageLayout) {
        cameraTimeline.sample(now, layout, scratchCamera, rightLimit = true, exact = false)
        layout.refreshLayout(scratchCamera)
        layout.snapshotCurrentTransform(scratchLayoutTransform)
        for (i in stages.indices) {
            stages[i].prepareFrame(now, layout, scratchLayoutTransform)
        }
    }

    fun screenTransformForStage(stageIndex: Int): StageScreenTransform =
        if (stageIndex in stages.indices) stages[stageIndex].currentScreenTransform else StageScreenTransform.IDENTITY

    companion object {
        const val NO_STAGE_INDEX: Int = -1
        private const val INF_TIME: Double = 1e8

        fun fromLevelData(
            levelData: LevelDataJson,
            bpmTimeline: BpmTimeline,
            defaultPreempt: Double,
            mirror: Boolean = false,
        ): DynamicStageManager {
            var firstCameraRef: String? = null
            val cameraEntitiesAll = ArrayList<LevelDataEntityJson>()
            val cameraByName = HashMap<String, LevelDataEntityJson>()

            val stageEntities = ArrayList<LevelDataEntityJson>()
            val maskByName = HashMap<String, LevelDataEntityJson>()
            val pivotByName = HashMap<String, LevelDataEntityJson>()
            val styleByName = HashMap<String, LevelDataEntityJson>()
            val trByName = HashMap<String, LevelDataEntityJson>()

            val maskByStage = HashMap<String, MutableList<LevelDataEntityJson>>()
            val pivotByStage = HashMap<String, MutableList<LevelDataEntityJson>>()
            val styleByStage = HashMap<String, MutableList<LevelDataEntityJson>>()
            val trByStage = HashMap<String, MutableList<LevelDataEntityJson>>()

            var hasStageTransforms = false
            var hasDynamicStages = false

            for (entity in levelData.entities) {
                when (entity.archetype) {
                    "Initialization" -> {
                        if (firstCameraRef == null) {
                            firstCameraRef = entity.getRef("firstCamera")
                        }
                    }
                    "CameraChange" -> {
                        hasDynamicStages = true
                        cameraEntitiesAll.add(entity)
                        entity.name?.let { cameraByName[it] = entity }
                    }
                    "Stage" -> {
                        hasDynamicStages = true
                        stageEntities.add(entity)
                    }
                    "StageMaskChange" -> {
                        hasDynamicStages = true
                        entity.name?.let { maskByName[it] = entity }
                        entity.getRef("stage")?.let { maskByStage.getOrPut(it) { ArrayList() }.add(entity) }
                    }
                    "StagePivotChange" -> {
                        hasDynamicStages = true
                        entity.name?.let { pivotByName[it] = entity }
                        entity.getRef("stage")?.let { pivotByStage.getOrPut(it) { ArrayList() }.add(entity) }
                    }
                    "StageStyleChange" -> {
                        hasDynamicStages = true
                        entity.name?.let { styleByName[it] = entity }
                        entity.getRef("stage")?.let { styleByStage.getOrPut(it) { ArrayList() }.add(entity) }
                    }
                    "StageTransformChange" -> {
                        hasDynamicStages = true
                        hasStageTransforms = true
                        entity.name?.let { trByName[it] = entity }
                        entity.getRef("stage")?.let { trByStage.getOrPut(it) { ArrayList() }.add(entity) }
                    }
                }
            }

            val orderedCamera = EventTimelineSearch.collectChainOrFallback(
                firstRef = firstCameraRef,
                byName = cameraByName,
                fallbackEntities = cameraEntitiesAll,
            )
            val cameraTimeline = CameraTimeline.fromEntities(orderedCamera, bpmTimeline, mirror)

            val nameToIndex = HashMap<String, Int>(stageEntities.size * 2)
            val compiledStages = Array(stageEntities.size) { idx ->
                val se = stageEntities[idx]
                val stageName = se.name ?: "#stage_$idx"
                nameToIndex[stageName] = idx

                val fromStart = abs(se.getValue("fromStart") ?: 0.0) > 0.0
                val untilEnd = abs(se.getValue("untilEnd") ?: 0.0) > 0.0

                val masks = EventTimelineSearch.collectChainOrFallback(
                    se.getRef("firstMaskChange"),
                    maskByName,
                    maskByStage[stageName].orEmpty(),
                )
                val pivots = EventTimelineSearch.collectChainOrFallback(
                    se.getRef("firstPivotChange"),
                    pivotByName,
                    pivotByStage[stageName].orEmpty(),
                )
                val styles = EventTimelineSearch.collectChainOrFallback(
                    se.getRef("firstStyleChange"),
                    styleByName,
                    styleByStage[stageName].orEmpty(),
                )
                val transforms = EventTimelineSearch.collectChainOrFallback(
                    se.getRef("firstTransformChange"),
                    trByName,
                    trByStage[stageName].orEmpty(),
                )

                val maskTimes = DoubleArray(masks.size)
                val maskLanes = DoubleArray(masks.size)
                val maskSizes = DoubleArray(masks.size)
                val maskNotes = BooleanArray(masks.size)
                val maskEases = IntArray(masks.size)
                for (i in masks.indices) {
                    val m = masks[i]
                    maskTimes[i] = bpmTimeline.beatToTime(m.getValue("#BEAT") ?: 0.0)
                    val l = m.getValue("lane") ?: 0.0
                    maskLanes[i] = if (mirror) -l else l
                    maskSizes[i] = m.getValue("size") ?: 6.0
                    maskNotes[i] = abs(m.getValue("maskNotes") ?: 0.0) > 0.0
                    maskEases[i] = EaseType.fromCode((m.getValue("ease") ?: 0.0).toInt()).code
                }

                val pivotTimes = DoubleArray(pivots.size)
                val pivotLanes = DoubleArray(pivots.size)
                val pivotDivSizes = IntArray(pivots.size)
                val pivotDivParities = IntArray(pivots.size)
                val pivotYOffsets = DoubleArray(pivots.size)
                val pivotEases = IntArray(pivots.size)
                for (i in pivots.indices) {
                    val p = pivots[i]
                    val beat = p.getValue("#BEAT") ?: 0.0
                    pivotTimes[i] = bpmTimeline.beatToTime(beat)
                    val l = p.getValue("lane") ?: 0.0
                    pivotLanes[i] = if (mirror) -l else l
                    pivotDivSizes[i] = (p.getValue("divisionSize") ?: 2.0).toInt()
                    pivotDivParities[i] = DivisionParity.fromCode((p.getValue("divisionParity") ?: 0.0).toInt()).code
                    val absY = p.getValue("yOffset") ?: 0.0
                    val yBeat = p.getValue("yBeatOffset") ?: 0.0
                    val bpm = bpmTimeline.beatToBpm(beat)
                    pivotYOffsets[i] = absY + (if (yBeat != 0.0 && defaultPreempt > 0.0) yBeat * (60.0 / bpm) / defaultPreempt else 0.0)
                    pivotEases[i] = EaseType.fromCode((p.getValue("ease") ?: 0.0).toInt()).code
                }

                val styleTimes = DoubleArray(styles.size)
                val styleLaneColors = IntArray(styles.size)
                val styleJudgeColors = IntArray(styles.size)
                val styleJudgeStyles = IntArray(styles.size)
                val styleLeftBorders = IntArray(styles.size)
                val styleRightBorders = IntArray(styles.size)
                val styleFullWidths = BooleanArray(styles.size)
                val styleLaneAlphas = DoubleArray(styles.size)
                val styleJudgeAlphas = DoubleArray(styles.size)
                val styleDivAlphas = DoubleArray(styles.size)
                val styleNoteAlphas = DoubleArray(styles.size)
                val styleEases = IntArray(styles.size)
                for (i in styles.indices) {
                    val s = styles[i]
                    styleTimes[i] = bpmTimeline.beatToTime(s.getValue("#BEAT") ?: 0.0)
                    styleLaneColors[i] = (s.getValue("laneColor") ?: 0.0).toInt()
                    styleJudgeColors[i] = JudgeLineColor.fromCode((s.getValue("judgeLineColor") ?: 0.0).toInt()).code
                    styleJudgeStyles[i] = JudgeLineStyle.fromCode((s.getValue("judgeLineStyle") ?: 0.0).toInt()).code
                    val lb = StageBorderStyle.fromCode((s.getValue("leftBorderStyle") ?: 0.0).toInt()).code
                    val rb = StageBorderStyle.fromCode((s.getValue("rightBorderStyle") ?: 0.0).toInt()).code
                    styleLeftBorders[i] = if (mirror) rb else lb
                    styleRightBorders[i] = if (mirror) lb else rb
                    styleFullWidths[i] = abs(s.getValue("fullWidth") ?: 0.0) > 0.0
                    val deprecatedAlpha = s.getValue("alpha") ?: 1.0
                    styleLaneAlphas[i] = (s.getValue("laneAlpha") ?: 0.0) * deprecatedAlpha
                    styleJudgeAlphas[i] = (s.getValue("judgeLineAlpha") ?: 0.0) * deprecatedAlpha
                    styleDivAlphas[i] = s.getValue("divisionLineAlpha") ?: 1.0
                    styleNoteAlphas[i] = s.getValue("noteAlpha") ?: 1.0
                    styleEases[i] = EaseType.fromCode((s.getValue("ease") ?: 0.0).toInt()).code
                }

                val trTimes = DoubleArray(transforms.size)
                val trRotates = DoubleArray(transforms.size)
                val trXTranslates = DoubleArray(transforms.size)
                val trYTranslates = DoubleArray(transforms.size)
                val trCenterWeights = DoubleArray(transforms.size)
                val trElevations = DoubleArray(transforms.size)
                val trRotCenters = IntArray(transforms.size)
                val trRotCenterXOffsets = DoubleArray(transforms.size)
                val trRotCenterYOffsets = DoubleArray(transforms.size)
                val trEases = IntArray(transforms.size)
                for (i in transforms.indices) {
                    val tr = transforms[i]
                    trTimes[i] = bpmTimeline.beatToTime(tr.getValue("#BEAT") ?: 0.0)
                    val rotRad = (tr.getValue("rotate") ?: 0.0) * PI / 180.0
                    val xTr = tr.getValue("xLaneTranslate") ?: 0.0
                    val yTr = tr.getValue("yLaneTranslate") ?: 0.0
                    val rcX = tr.getValue("rotationCenterXOffset") ?: 0.0
                    val rcY = tr.getValue("rotationCenterYOffset") ?: 0.0
                    trRotates[i] = if (mirror) -rotRad else rotRad
                    trXTranslates[i] = if (mirror) -xTr else xTr
                    trYTranslates[i] = yTr
                    trCenterWeights[i] = if (StageTransformAnchor.fromCode((tr.getValue("anchor") ?: 0.0).toInt()) == StageTransformAnchor.CENTER) 1.0 else 0.0
                    trElevations[i] = tr.getValue("elevation") ?: 0.0
                    trRotCenters[i] = StageLayout.knownRotationCenter((tr.getValue("rotationCenter") ?: 0.0).toInt()).code
                    trRotCenterXOffsets[i] = if (mirror) -rcX else rcX
                    trRotCenterYOffsets[i] = rcY
                    trEases[i] = EaseType.fromCode((tr.getValue("ease") ?: 0.0).toInt()).code
                }

                val startTime = if (fromStart) {
                    -INF_TIME
                } else {
                    var s = INF_TIME
                    if (maskTimes.isNotEmpty()) s = min(s, maskTimes[0])
                    if (pivotTimes.isNotEmpty()) s = min(s, pivotTimes[0])
                    if (styleTimes.isNotEmpty()) s = min(s, styleTimes[0])
                    if (trTimes.isNotEmpty()) s = min(s, trTimes[0])
                    s
                }
                val endTime = if (untilEnd) {
                    INF_TIME
                } else {
                    var e = -INF_TIME
                    if (maskTimes.isNotEmpty()) e = max(e, maskTimes[maskTimes.lastIndex])
                    if (pivotTimes.isNotEmpty()) e = max(e, pivotTimes[pivotTimes.lastIndex])
                    if (styleTimes.isNotEmpty()) e = max(e, styleTimes[styleTimes.lastIndex])
                    if (trTimes.isNotEmpty()) e = max(e, trTimes[trTimes.lastIndex])
                    e
                }
                val drawStartTime = when {
                    fromStart -> -INF_TIME
                    maskTimes.isNotEmpty() -> maskTimes[0]
                    else -> INF_TIME
                }
                val drawEndTime = when {
                    untilEnd -> INF_TIME
                    maskTimes.isNotEmpty() -> maskTimes[maskTimes.lastIndex]
                    else -> -INF_TIME
                }
                val isStatic = masks.size <= 1 && pivots.size <= 1 && styles.size <= 1 && transforms.size <= 1

                CompiledDynamicStage(
                    stageIndex = idx,
                    name = stageName,
                    fromStart = fromStart,
                    untilEnd = untilEnd,
                    startTime = startTime,
                    endTime = endTime,
                    drawStartTime = drawStartTime,
                    drawEndTime = drawEndTime,
                    isStatic = isStatic,
                    hasStageTransforms = transforms.isNotEmpty(),
                    maskTimes = maskTimes,
                    maskLanes = maskLanes,
                    maskSizes = maskSizes,
                    maskNotes = maskNotes,
                    maskEases = maskEases,
                    pivotTimes = pivotTimes,
                    pivotLanes = pivotLanes,
                    pivotDivSizes = pivotDivSizes,
                    pivotDivParities = pivotDivParities,
                    pivotYOffsets = pivotYOffsets,
                    pivotEases = pivotEases,
                    styleTimes = styleTimes,
                    styleLaneColors = styleLaneColors,
                    styleJudgeColors = styleJudgeColors,
                    styleJudgeStyles = styleJudgeStyles,
                    styleLeftBorders = styleLeftBorders,
                    styleRightBorders = styleRightBorders,
                    styleFullWidths = styleFullWidths,
                    styleLaneAlphas = styleLaneAlphas,
                    styleJudgeAlphas = styleJudgeAlphas,
                    styleDivAlphas = styleDivAlphas,
                    styleNoteAlphas = styleNoteAlphas,
                    styleEases = styleEases,
                    trTimes = trTimes,
                    trRotates = trRotates,
                    trXTranslates = trXTranslates,
                    trYTranslates = trYTranslates,
                    trCenterWeights = trCenterWeights,
                    trElevations = trElevations,
                    trRotCenters = trRotCenters,
                    trRotCenterXOffsets = trRotCenterXOffsets,
                    trRotCenterYOffsets = trRotCenterYOffsets,
                    trEases = trEases,
                )
            }

            return DynamicStageManager(
                cameraTimeline = cameraTimeline,
                stages = compiledStages,
                stageNameToIndex = nameToIndex,
                hasDynamicStages = hasDynamicStages,
                hasStageTransforms = hasStageTransforms,
                skipDefaultStage = stageEntities.isNotEmpty(),
            )
        }
    }
}
