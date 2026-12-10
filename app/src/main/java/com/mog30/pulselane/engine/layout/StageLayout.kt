package com.mog30.pulselane.engine.layout

import com.mog30.pulselane.engine.math.MathUtils
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

enum class StageCoverCompensation(val code: Int) {
    OFF(0),
    FIXED_ONLY(1),
    ALL(2),
}

enum class ZoomVerticalAlign(val code: Int) {
    DEFAULT(0),
    CENTER(1);

    companion object {
        fun fromCode(code: Int): ZoomVerticalAlign = if (code == 1) CENTER else DEFAULT
    }
}

enum class StageTransformAnchor(val code: Int) {
    DEFAULT(0),
    CENTER(1);

    companion object {
        fun fromCode(code: Int): StageTransformAnchor = if (code == 1) CENTER else DEFAULT
    }
}

enum class StageRotationCenter(val code: Int) {
    MASK_CENTER(0),
    STAGE_CENTER(1),
    SCREEN_CENTER(2),
    VANISHING_POINT(3);

    companion object {
        fun fromCode(code: Int): StageRotationCenter = when (code) {
            1 -> STAGE_CENTER
            2 -> SCREEN_CENTER
            3 -> VANISHING_POINT
            else -> MASK_CENTER
        }
    }
}

enum class FlickDirection(val code: Int) {
    UP_OMNI(0),
    UP_LEFT(1),
    UP_RIGHT(2),
    DOWN_OMNI(3),
    DOWN_LEFT(4),
    DOWN_RIGHT(5);

    companion object {
        fun fromCode(code: Int): FlickDirection = entries.getOrElse(code) { UP_OMNI }
    }
}

/**
 * Immutable session configuration for [StageLayout].
 * Screen space uses Sonolus conventions: `screenHeight = 2.0`, `screenWidth = 2.0 * aspectRatio`,
 * `+x` right, `+y` up, origin at screen center.
 */
data class LayoutConfig(
    val aspectRatio: Double = StageLayout.TARGET_ASPECT_RATIO,
    val lockStageAspectRatio: Boolean = true,
    val hasStageTransforms: Boolean = false,
    val dynamicStages: Boolean = false,
    val stageCover: Double = 0.0,
    val hidden: Double = 0.0,
    val stageCoverCompensation: StageCoverCompensation = StageCoverCompensation.OFF,
    val alternativeApproachCurve: Boolean = false,
    val noteMargin: Double = 0.0,
    val noteSpeed: Double = 10.0,
    val apparentElevationRevision: Boolean = true,
) {
    val screenWidth: Double get() = 2.0 * aspectRatio
    val screenHeight: Double get() = 2.0
}

/**
 * Mutable, Zero-GC snapshot of camera transform parameters.
 * Mirrors `LayoutTransform` in `sekai/lib/layout.py`.
 */
class LayoutTransform(
    var t: Double = 0.0,
    var wScale: Double = 0.0,
    var hScale: Double = 0.0,
    var xTranslate: Double = 0.0,
    var rotate: Double = 0.0,
    var stageTilt: Double = 1.0,
    var sizeZoom: Double = 1.0,
) {
    fun setFrom(other: LayoutTransform): LayoutTransform {
        t = other.t
        wScale = other.wScale
        hScale = other.hScale
        xTranslate = other.xTranslate
        rotate = other.rotate
        stageTilt = other.stageTilt
        sizeZoom = other.sizeZoom
        return this
    }
}

/**
 * Mutable, Zero-GC sampled camera state. Mirrors `CameraInfo` in `sekai/lib/layout.py`.
 */
class CameraState(
    var lane: Double = 0.0,
    var size: Double = 6.0,
    var zoom: Double = 1.0,
    var zoomTargetLane: Double = 0.0,
    var zoomTargetX: Double = 0.0,
    var zoomTargetY: Double = 0.0,
    var zoomAnchorX: Double = 0.0,
    var zoomAnchorY: Double = 0.0,
    var rotate: Double = 0.0,
    var stageTilt: Double = 1.0,
) {
    fun setDefault(): CameraState {
        lane = 0.0
        size = 6.0
        zoom = 1.0
        zoomTargetLane = 0.0
        zoomTargetX = 0.0
        zoomTargetY = 0.0
        zoomAnchorX = 0.0
        zoomAnchorY = 0.0
        rotate = 0.0
        stageTilt = 1.0
        return this
    }
}

/**
 * Exact Zero-GC Kotlin port of Next SEKAI `Layout` + `DynamicLayout` (`sekai/lib/layout.py`):
 * - Perspective stage geometry and approach curve (`1.06^-45` & alternative 1/d curve)
 * - Camera zoom, pan, rotate, and continuous `stageTilt` (`0.0..1.0`)
 * - Dynamic stage elevation projection and rotation-center blending
 * - Inverse `touchToLane` mapping and expanded note `MutableHitbox` generation
 */
class StageLayout(val config: LayoutConfig = LayoutConfig()) {

    // Static Layout fields (computed once at level initialization)
    val fieldW: Double
    val fieldH: Double
    val stageCoverAmount: Double
    val hiddenAmount: Double
    val coverDepth: Double
    val cutoffDepth: Double
    val approachStart: Double
    val defaultPreempt: Double
    val flickSpeedThreshold: Double

    // DynamicLayout per-frame state (mutated in-place by refreshLayout)
    var t: Double = 0.0
        private set
    var wScale: Double = 0.0
        private set
    var hScale: Double = 0.0
        private set
    var xTranslate: Double = 0.0
        private set
    var rotate: Double = 0.0
        private set
    var stageTilt: Double = 1.0
        private set
    var sizeZoom: Double = 1.0
        private set
    var noteH: Double = NOTE_H
        private set
    var scaledNoteH: Double = 0.0
        private set
    var progressStart: Double = 0.0
        private set
    var progressCutoff: Double = 1.0
        private set
    var widthOffset: Double = 0.0
        private set
    var safeLaneT: Double = 0.0
        private set
    var laneT: Double = LANE_T
        private set
    var laneB: Double = LANE_B
        private set
    var stageLaneT: Double = LANE_T
        private set
    var stageLaneB: Double = LANE_B
        private set

    // Single-threaded scratch buffers for Zero-GC helper computations
    private val scratchBaseTransform = LayoutTransform()
    private val scratchZoomedTransform = LayoutTransform()
    private val scratchVecA = MutableVec2()
    private val scratchVecB = MutableVec2()
    private val scratchVecC = MutableVec2()
    private val scratchVecD = MutableVec2()
    private val scratchCamera = CameraState()

    init {
        val lockAspect = config.lockStageAspectRatio || config.hasStageTransforms
        if (lockAspect) {
            if (config.aspectRatio > TARGET_ASPECT_RATIO) {
                fieldW = config.screenHeight * TARGET_ASPECT_RATIO
                fieldH = config.screenHeight
            } else {
                fieldW = config.screenWidth
                fieldH = config.screenWidth / TARGET_ASPECT_RATIO
            }
        } else {
            fieldW = config.screenWidth
            fieldH = config.screenHeight
        }

        stageCoverAmount = if (config.hasStageTransforms) 0.0 else MathUtils.clamp(config.stageCover, 0.0, 1.0)
        hiddenAmount = if (config.hasStageTransforms) 0.0 else MathUtils.clamp(config.hidden, 0.0, 1.0)

        coverDepth = if (stageCoverAmount > 0.0) {
            MathUtils.lerp(APPROACH_SCALE, 1.0, stageCoverAmount)
        } else {
            APPROACH_SCALE
        }
        cutoffDepth = if (hiddenAmount > 0.0) {
            MathUtils.lerp(1.0, APPROACH_SCALE, hiddenAmount)
        } else {
            DEFAULT_APPROACH_CUTOFF
        }

        approachStart = if (stageCoverAmount > 0.0 && config.stageCoverCompensation != StageCoverCompensation.OFF) {
            val targetTravel = MathUtils.lerp(APPROACH_SCALE, 1.0, stageCoverAmount)
            val candidate = inverseApproachCurveBase(targetTravel)
            MathUtils.clamp(candidate, 0.0, 0.99)
        } else {
            0.0
        }

        defaultPreempt = MathUtils.preemptTime(
            noteSpeed = config.noteSpeed,
            approachStart = approachStart,
            compensateFixedCover = config.stageCoverCompensation == StageCoverCompensation.FIXED_ONLY,
        )

        scratchCamera.setDefault()
        refreshLayout(scratchCamera)
        flickSpeedThreshold = 2.0 * wScale
    }

    // -------------------------------------------------------------------------
    // Viewport / NDC coordinate conversions
    // -------------------------------------------------------------------------

    fun viewportToScreen(px: Double, py: Double, viewportW: Double, viewportH: Double, out: MutableVec2): MutableVec2 {
        val sx = (px / viewportW - 0.5) * config.screenWidth
        val sy = (0.5 - py / viewportH) * config.screenHeight
        return out.set(sx, sy)
    }

    fun screenToViewport(sx: Double, sy: Double, viewportW: Double, viewportH: Double, out: MutableVec2): MutableVec2 {
        val px = (sx / config.screenWidth + 0.5) * viewportW
        val py = (0.5 - sy / config.screenHeight) * viewportH
        return out.set(px, py)
    }

    fun screenToNdc(sx: Double, sy: Double, out: MutableVec2): MutableVec2 =
        out.set(sx / config.aspectRatio, sy)

    // -------------------------------------------------------------------------
    // Approach curves & tilt factors
    // -------------------------------------------------------------------------

    fun approachCurveBase(x: Double): Double {
        if (config.alternativeApproachCurve) {
            val d0 = 1.0 / APPROACH_SCALE
            val d1 = 2.5
            val v1 = (d0 - d1) / (d1 * d1)
            val d = if (x < 1.0) 1.0 / MathUtils.lerp(d0, d1, x) else 1.0 / d1 + v1 * (x - 1.0)
            return MathUtils.remap(1.0 / d0, 1.0 / d1, APPROACH_SCALE, 1.0, d)
        }
        return APPROACH_SCALE.pow(1.0 - x)
    }

    fun inverseApproachCurveBase(approachValue: Double): Double {
        if (config.alternativeApproachCurve) {
            val d0 = 1.0 / APPROACH_SCALE
            val d1 = 2.5
            val v1 = (d0 - d1) / (d1 * d1)
            val d = MathUtils.remap(APPROACH_SCALE, 1.0, 1.0 / d0, 1.0 / d1, approachValue)
            return if (d <= 1.0 / d1) {
                (1.0 / d - d0) / (d1 - d0)
            } else {
                1.0 + (d - 1.0 / d1) / v1
            }
        }
        return 1.0 - ln(max(approachValue, 1e-12)) / LN_APPROACH_SCALE
    }

    fun widthFactorAtTilt(depth: Double, tilt: Double): Double =
        tilt * depth + (1.0 - tilt) * STAGE_WIDTH_MID

    fun tiltWidthFactor(depth: Double): Double =
        stageTilt * depth + widthOffset

    fun tiltDepth(lineY: Double, travel: Double): Double =
        travel + (lineY - 1.0) * MathUtils.lerp(1.0, travel, stageTilt)

    private fun approachSliceStart(tilt: Double, spawnDepth: Double): Double {
        val wJudge = widthFactorAtTilt(1.0, tilt)
        val sliceSpawn = 1.0 - tilt * (1.0 - spawnDepth) / wJudge
        return inverseApproachCurveBase(sliceSpawn)
    }

    private fun approachSliceSpawn(tilt: Double, spawnDepth: Double): Double {
        val wJudge = widthFactorAtTilt(1.0, tilt)
        return 1.0 - tilt * (1.0 - spawnDepth) / wJudge
    }

    private fun approachSlice(progress: Double, tilt: Double, spawnDepth: Double): Double {
        val sliceSpawn = approachSliceSpawn(tilt, spawnDepth)
        val start = inverseApproachCurveBase(sliceSpawn)
        val travel = approachCurveBase(MathUtils.lerp(start, 1.0, progress))
        return MathUtils.remap(sliceSpawn, 1.0, spawnDepth, 1.0, travel)
    }

    private fun inverseApproachSlice(travel: Double, tilt: Double, spawnDepth: Double): Double {
        val sliceSpawn = approachSliceSpawn(tilt, spawnDepth)
        val start = inverseApproachCurveBase(sliceSpawn)
        val raw = MathUtils.remap(spawnDepth, 1.0, sliceSpawn, 1.0, travel)
        return MathUtils.unlerp(start, 1.0, inverseApproachCurveBase(raw))
    }

    fun approachAtTilt(progress: Double, tilt: Double): Double {
        if (tilt >= 1.0) {
            return approachCurveBase(MathUtils.lerp(approachStart, 1.0, progress))
        }
        val spawnDepth = approachCurveBase(approachStart)
        if (tilt <= 0.0) {
            return MathUtils.lerp(spawnDepth, 1.0, progress)
        }
        if (tilt < APPROACH_TILT_LERP_MIN) {
            val linear = MathUtils.lerp(spawnDepth, 1.0, progress)
            val sliceAtFloor = approachSlice(progress, APPROACH_TILT_LERP_MIN, spawnDepth)
            return MathUtils.lerp(linear, sliceAtFloor, tilt / APPROACH_TILT_LERP_MIN)
        }
        return approachSlice(progress, tilt, spawnDepth)
    }

    fun approach(progress: Double): Double = approachAtTilt(progress, stageTilt)

    fun inverseApproachUntilted(approachValue: Double): Double =
        MathUtils.unlerp(approachStart, 1.0, inverseApproachCurveBase(approachValue))

    fun inverseApproachAtTilt(approachValue: Double, tilt: Double): Double {
        if (tilt >= 1.0) {
            return inverseApproachUntilted(approachValue)
        }
        val spawnDepth = approachCurveBase(approachStart)
        if (tilt < APPROACH_TILT_LERP_MIN) {
            var lo = -8.0
            var hi = 8.0
            for (i in 0 until 24) {
                val mid = (lo + hi) * 0.5
                if (approachAtTilt(mid, tilt) < approachValue) {
                    lo = mid
                } else {
                    hi = mid
                }
            }
            return (lo + hi) * 0.5
        }
        return inverseApproachSlice(approachValue, tilt, spawnDepth)
    }

    fun inverseApproachTilt(approachValue: Double): Double =
        inverseApproachAtTilt(approachValue, stageTilt)

    // -------------------------------------------------------------------------
    // Camera transform & DynamicLayout refresh
    // -------------------------------------------------------------------------

    fun cameraZoomTargetAt(
        lane: Double,
        size: Double,
        targetLane: Double,
        targetY: Double,
        tilt: Double,
        out: MutableVec2,
    ): MutableVec2 {
        val clampedSize = max(CAMERA_MIN_SIZE, size)
        val sz = 6.0 / clampedSize
        val w = fieldW * FIELD_W_FACTOR * sz
        val tTop = fieldH * FIELD_T_FACTOR
        val b = fieldH * FIELD_B_FACTOR
        val clampedTilt = MathUtils.clamp(tilt, 0.0, 1.0)
        val travel = approachAtTilt(1.0 - targetY, clampedTilt)
        val totalLane = lane + targetLane
        return out.set(
            totalLane * widthFactorAtTilt(travel, clampedTilt) * w - lane * w,
            travel * (b - tTop) + tTop,
        )
    }

    fun cameraZoomAnchor(align: ZoomVerticalAlign, out: MutableVec2): MutableVec2 {
        val anchorY = if (align == ZoomVerticalAlign.CENTER) 0.0 else fieldH * FIELD_B_FACTOR
        return out.set(0.0, anchorY)
    }

    fun computeBaseTransform(camera: CameraState, out: LayoutTransform): LayoutTransform {
        val clampedSize = max(CAMERA_MIN_SIZE, camera.size)
        val sz = 6.0 / clampedSize
        val top = fieldH * FIELD_T_FACTOR
        val w = fieldW * FIELD_W_FACTOR * sz
        out.t = top
        out.wScale = w
        out.hScale = fieldH * FIELD_B_FACTOR - top
        out.xTranslate = -camera.lane * w
        out.rotate = 0.0
        out.stageTilt = MathUtils.clamp(camera.stageTilt, 0.0, 1.0)
        out.sizeZoom = sz
        return out
    }

    fun computeZoomedTransform(
        base: LayoutTransform,
        zoom: Double,
        targetX: Double,
        targetY: Double,
        anchorX: Double,
        anchorY: Double,
        rotate: Double,
        out: LayoutTransform,
    ): LayoutTransform {
        val clampedZoom = max(CAMERA_MIN_ZOOM, zoom)
        out.t = clampedZoom * (base.t - targetY) + anchorY
        out.wScale = clampedZoom * base.wScale
        out.hScale = clampedZoom * base.hScale
        out.xTranslate = clampedZoom * (base.xTranslate - targetX) + anchorX
        out.rotate = rotate
        out.stageTilt = base.stageTilt
        out.sizeZoom = base.sizeZoom
        return out
    }

    fun computeLayoutTransform(camera: CameraState, out: LayoutTransform): LayoutTransform {
        computeBaseTransform(camera, scratchBaseTransform)
        return computeZoomedTransform(
            base = scratchBaseTransform,
            zoom = camera.zoom,
            targetX = camera.zoomTargetX,
            targetY = camera.zoomTargetY,
            anchorX = camera.zoomAnchorX,
            anchorY = camera.zoomAnchorY,
            rotate = camera.rotate,
            out = out,
        )
    }

    fun snapshotCurrentTransform(out: LayoutTransform): LayoutTransform {
        out.t = t
        out.wScale = wScale
        out.hScale = hScale
        out.xTranslate = xTranslate
        out.rotate = rotate
        out.stageTilt = stageTilt
        out.sizeZoom = sizeZoom
        return out
    }

    /**
     * Updates dynamic per-frame layout parameters from [camera] with zero allocations.
     */
    fun refreshLayout(camera: CameraState) {
        computeBaseTransform(camera, scratchBaseTransform)
        t = scratchBaseTransform.t
        wScale = scratchBaseTransform.wScale
        hScale = scratchBaseTransform.hScale
        xTranslate = scratchBaseTransform.xTranslate
        rotate = scratchBaseTransform.rotate
        stageTilt = scratchBaseTransform.stageTilt
        sizeZoom = scratchBaseTransform.sizeZoom

        widthOffset = (1.0 - stageTilt) * STAGE_WIDTH_MID
        safeLaneT = (1e-4 - widthOffset) / max(stageTilt, 1e-6)
        val vanishTilt = max(stageTilt, STAGE_TILT_VANISH_MIN)
        val vanishExt = (1.0 - vanishTilt) * STAGE_WIDTH_MID / vanishTilt
        laneT = LANE_T - vanishExt
        laneB = LANE_B + vanishExt
        if (config.dynamicStages) {
            stageLaneT = LANE_T - vanishExt * 0.9
            stageLaneB = LANE_B + vanishExt + 3.0
        } else {
            stageLaneT = LANE_T - vanishExt
            stageLaneB = LANE_B + vanishExt
        }

        val baseNoteH = NOTE_H * (0.6 * sizeZoom + 0.4)
        val flatNoteH = STAGE_WIDTH_MID * wScale / (2.0 * abs(hScale))
        noteH = MathUtils.lerp(flatNoteH, baseNoteH, stageTilt)

        computeZoomedTransform(
            base = scratchBaseTransform,
            zoom = camera.zoom,
            targetX = camera.zoomTargetX,
            targetY = camera.zoomTargetY,
            anchorX = camera.zoomAnchorX,
            anchorY = camera.zoomAnchorY,
            rotate = camera.rotate,
            out = scratchZoomedTransform,
        )
        t = scratchZoomedTransform.t
        wScale = scratchZoomedTransform.wScale
        hScale = scratchZoomedTransform.hScale
        xTranslate = scratchZoomedTransform.xTranslate
        rotate = scratchZoomedTransform.rotate

        scaledNoteH = noteH * hScale
        progressStart = if (stageCoverAmount > 0.0) {
            inverseApproachTilt(coverDepth)
        } else {
            inverseApproachTilt(coverDepth - vanishExt)
        }
        progressCutoff = inverseApproachTilt(cutoffDepth)
    }

    // -------------------------------------------------------------------------
    // Perspective & Note / Connector / Stage Quad Projections (Zero-GC)
    // -------------------------------------------------------------------------

    fun transformVec(x: Double, y: Double, out: MutableVec2): MutableVec2 =
        out.set(x * wScale + xTranslate, y * hScale + t).rotateInPlace(-rotate)

    fun transformedVecAt(lane: Double, travel: Double = 1.0, out: MutableVec2): MutableVec2 =
        transformVec(lane * tiltWidthFactor(travel), travel, out)

    fun perspectiveVec(x: Double, y: Double, travel: Double = 1.0, out: MutableVec2): MutableVec2 {
        val depth = y * travel
        return transformVec(x * tiltWidthFactor(depth), depth, out)
    }

    fun perspectiveRect(
        l: Double,
        r: Double,
        topY: Double,
        bottomY: Double,
        travel: Double = 1.0,
        out: MutableQuad,
    ): MutableQuad {
        val depthB = tiltDepth(bottomY, travel)
        val depthT = tiltDepth(topY, travel)
        val wb = tiltWidthFactor(depthB)
        val wt = tiltWidthFactor(depthT)
        transformVec(l * wb, depthB, out.bl)
        transformVec(r * wb, depthB, out.br)
        transformVec(l * wt, depthT, out.tl)
        transformVec(r * wt, depthT, out.tr)
        return out
    }

    fun layoutSekaiStage(out: MutableQuad): MutableQuad {
        val w = (2048.0 / 1420.0) * 6.0
        val h = 1176.0 / 850.0
        transformVec(-w, LANE_T + h, out.bl)
        transformVec(w, LANE_T + h, out.br)
        transformVec(-w, LANE_T, out.tl)
        transformVec(w, LANE_T, out.tr)
        return out
    }

    fun layoutLaneArea(l: Double, r: Double, out: MutableQuad): MutableQuad =
        perspectiveRect(l, r, LANE_T, LANE_B, 1.0, out)

    fun layoutStageLaneByEdges(l: Double, r: Double, yOffset: Double = 0.0, out: MutableQuad): MutableQuad =
        perspectiveRect(l, r, stageLaneT, stageLaneB, approach(1.0 - yOffset), out)

    fun layoutNoteBodyByEdges(l: Double, r: Double, h: Double, travel: Double, out: MutableQuad): MutableQuad =
        perspectiveRect(l, r, 1.0 - h, 1.0 + h, travel, out)

    fun layoutRegularNoteBodySlices(
        lane: Double,
        size: Double,
        travel: Double,
        outLeft: MutableQuad,
        outMid: MutableQuad,
        outRight: MutableQuad,
    ) {
        layoutNoteBodySlicesByEdges(
            rawL = lane - size + config.noteMargin,
            rawR = lane + size - config.noteMargin,
            h = noteH,
            edgeW = NOTE_EDGE_W,
            travel = travel,
            outLeft = outLeft,
            outMid = outMid,
            outRight = outRight,
        )
    }

    fun layoutSlimNoteBodySlices(
        lane: Double,
        size: Double,
        travel: Double,
        outLeft: MutableQuad,
        outMid: MutableQuad,
        outRight: MutableQuad,
    ) {
        layoutNoteBodySlicesByEdges(
            rawL = lane - size + config.noteMargin,
            rawR = lane + size - config.noteMargin,
            h = noteH,
            edgeW = NOTE_SLIM_EDGE_W,
            travel = travel,
            outLeft = outLeft,
            outMid = outMid,
            outRight = outRight,
        )
    }

    fun layoutNoteBodySlicesByEdges(
        rawL: Double,
        rawR: Double,
        h: Double,
        edgeW: Double,
        travel: Double,
        outLeft: MutableQuad,
        outMid: MutableQuad,
        outRight: MutableQuad,
    ) {
        val m = (rawL + rawR) * 0.5
        val l = if (rawR < rawL) m else rawL
        val r = if (rawR < rawL) m else rawR
        val ml = min(l + edgeW, m)
        val mr = max(r - edgeW, m)
        layoutNoteBodyByEdges(l, ml, h, travel, outLeft)
        layoutNoteBodyByEdges(ml, mr, h, travel, outMid)
        layoutNoteBodyByEdges(mr, r, h, travel, outRight)
    }

    fun layoutTick(lane: Double, travel: Double, out: MutableQuad): MutableQuad {
        transformedVecAt(lane, travel, scratchVecA)
        val h = -scaledNoteH * tiltWidthFactor(travel)
        val rot = -rotate
        val cs = cos(rot)
        val sn = sin(rot)
        val dxX = h * cs
        val dxY = h * sn
        val dyX = -h * sn
        val dyY = h * cs
        val cx = scratchVecA.x
        val cy = scratchVecA.y
        return out.set(
            blX = cx - dxX - dyX,
            blY = cy - dxY - dyY,
            brX = cx + dxX - dyX,
            brY = cy + dxY - dyY,
            tlX = cx - dxX + dyX,
            tlY = cy - dxY + dyY,
            trX = cx + dxX + dyX,
            trY = cy + dxY + dyY,
        )
    }

    fun layoutSlideConnectorSegment(
        startLane: Double,
        startSize: Double,
        startTravel: Double,
        endLane: Double,
        endSize: Double,
        endTravel: Double,
        startTransform: StageScreenTransform = StageScreenTransform.IDENTITY,
        endTransform: StageScreenTransform = StageScreenTransform.IDENTITY,
        out: MutableQuad,
    ): MutableQuad {
        val sLane: Double
        val sSize: Double
        val sTravel: Double
        val sTr: StageScreenTransform
        val eLane: Double
        val eSize: Double
        val eTravel: Double
        val eTr: StageScreenTransform
        if (startTravel >= endTravel) {
            sLane = startLane; sSize = startSize; sTravel = startTravel; sTr = startTransform
            eLane = endLane; eSize = endSize; eTravel = endTravel; eTr = endTransform
        } else {
            sLane = endLane; sSize = endSize; sTravel = endTravel; sTr = endTransform
            eLane = startLane; eSize = startSize; eTravel = startTravel; eTr = startTransform
        }
        transformedVecAt(sLane - sSize, sTravel, out.bl)
        transformedVecAt(sLane + sSize, sTravel, out.br)
        transformedVecAt(eLane - eSize, eTravel, out.tl)
        transformedVecAt(eLane + eSize, eTravel, out.tr)
        if (!sTr.isIdentity()) {
            sTr.applyInPlace(out.bl)
            sTr.applyInPlace(out.br)
        }
        if (!eTr.isIdentity()) {
            eTr.applyInPlace(out.tl)
            eTr.applyInPlace(out.tr)
        }
        return out
    }

    fun layoutSimLine(
        leftLane: Double,
        leftTravel: Double,
        rightLane: Double,
        rightTravel: Double,
        leftTransform: StageScreenTransform = StageScreenTransform.IDENTITY,
        rightTransform: StageScreenTransform = StageScreenTransform.IDENTITY,
        out: MutableQuad,
    ): MutableQuad {
        val lScale = max(0.0, leftTransform.determinant())
        val rScale = max(0.0, rightTransform.determinant())
        val mlTravel: Double
        val mrTravel: Double
        val mlScale: Double
        val mrScale: Double
        if (leftLane <= rightLane) {
            transformedVecAt(leftLane, leftTravel, scratchVecA)
            leftTransform.applyInPlace(scratchVecA)
            transformedVecAt(rightLane, rightTravel, scratchVecB)
            rightTransform.applyInPlace(scratchVecB)
            mlTravel = leftTravel; mrTravel = rightTravel
            mlScale = lScale; mrScale = rScale
        } else {
            transformedVecAt(rightLane, rightTravel, scratchVecA)
            rightTransform.applyInPlace(scratchVecA)
            transformedVecAt(leftLane, leftTravel, scratchVecB)
            leftTransform.applyInPlace(scratchVecB)
            mlTravel = rightTravel; mrTravel = leftTravel
            mlScale = rScale; mrScale = lScale
        }
        scratchVecC.set(scratchVecB.x - scratchVecA.x, scratchVecB.y - scratchVecA.y)
            .orthogonalInPlace()
            .normalizeOrZeroInPlace()
        val mlH = scaledNoteH * tiltWidthFactor(mlTravel) * mlScale
        val mrH = scaledNoteH * tiltWidthFactor(mrTravel) * mrScale
        return out.set(
            blX = scratchVecA.x + scratchVecC.x * mlH,
            blY = scratchVecA.y + scratchVecC.y * mlH,
            brX = scratchVecB.x + scratchVecC.x * mrH,
            brY = scratchVecB.y + scratchVecC.y * mrH,
            tlX = scratchVecA.x - scratchVecC.x * mlH,
            tlY = scratchVecA.y - scratchVecC.y * mlH,
            trX = scratchVecB.x - scratchVecC.x * mrH,
            trY = scratchVecB.y - scratchVecC.y * mrH,
        )
    }

    /**
     * Maps a screen-space touch point back into logical lane coordinate space,
     * undoing dynamic stage transform, camera rotation, zoom, and perspective tilt.
     */
    fun touchToLane(
        screenX: Double,
        screenY: Double,
        stageTransform: StageScreenTransform = StageScreenTransform.IDENTITY,
    ): Double {
        stageTransform.applyInverse(screenX, screenY, scratchVecA)
        scratchVecA.rotateInPlace(rotate)
        val yRaw = (scratchVecA.y - t) / hScale
        val xRaw = (scratchVecA.x - xTranslate) / wScale
        var width = tiltWidthFactor(yRaw)
        if (width > -1e-6 && width < 1e-6) {
            width = if (width >= 0.0) 1e-6 else -1e-6
        }
        return xRaw / width
    }

    // -------------------------------------------------------------------------
    // Dynamic Stage Elevation, Rotation, Blending & Hitboxes
    // -------------------------------------------------------------------------

    fun computeElevationProjection(
        camera: LayoutTransform,
        elevation: Double,
        out: StageScreenTransform,
    ): StageScreenTransform {
        val tilt = camera.stageTilt
        val tiltFactor = if (config.apparentElevationRevision) 1.0 else tilt
        var amount = elevation * camera.wScale * tiltFactor
        if (tilt > 0.0) {
            amount = min(amount, -camera.hScale / tilt)
        }
        val scaleDelta = amount * tilt / camera.hScale
        val shift = amount * ((1.0 - tilt) * STAGE_WIDTH_MID - tilt * camera.t / camera.hScale)
        val cs = cos(camera.rotate)
        val sn = sin(camera.rotate)
        val resolvedElevation = if (tiltFactor > 0.0) amount / camera.wScale / tiltFactor else 0.0
        return out.set(
            a00 = 1.0 + scaleDelta * sn * sn,
            a01 = scaleDelta * sn * cs,
            a02 = shift * sn,
            a10 = scaleDelta * sn * cs,
            a11 = 1.0 + scaleDelta * cs * cs,
            a12 = shift * cs,
            elevation = resolvedElevation,
        )
    }

    private fun rotationCenterFixedPoint(
        camera: LayoutTransform,
        travel: Double,
        centerLift: Double,
        anchorWeight: Double,
        center: StageRotationCenter,
        out: MutableVec2,
    ): MutableVec2 {
        var y = travel * camera.hScale + camera.t
        if (center == StageRotationCenter.SCREEN_CENTER) {
            y -= (1.0 - anchorWeight) * centerLift
        } else if (center == StageRotationCenter.VANISHING_POINT) {
            val vanishTilt = max(camera.stageTilt, STAGE_TILT_VANISH_MIN)
            y = -(1.0 - vanishTilt) * STAGE_WIDTH_MID / vanishTilt * camera.hScale + camera.t
        }
        return out.set(camera.xTranslate, y).rotateInPlace(-camera.rotate)
    }

    fun computeStageTransform(
        camera: LayoutTransform,
        stageRotate: Double,
        xLaneTranslate: Double,
        yLaneTranslate: Double,
        maskLane: Double,
        centerWeight: Double = 0.0,
        elevation: Double = 0.0,
        rotationCenter: StageRotationCenter = StageRotationCenter.MASK_CENTER,
        nextRotationCenter: StageRotationCenter = StageRotationCenter.MASK_CENTER,
        rotationCenterProgress: Double = 0.0,
        rotationCenterXOffset: Double = 0.0,
        rotationCenterYOffset: Double = 0.0,
        out: MutableStageTransform,
    ): MutableStageTransform {
        val travel = approachAtTilt(1.0, camera.stageTilt)
        val width = widthFactorAtTilt(travel, camera.stageTilt)
        computeElevationProjection(camera, elevation, out.projection)

        val baseT = fieldH * FIELD_T_FACTOR
        val baseH = fieldH * FIELD_B_FACTOR - baseT
        val centerJudgeY = camera.hScale * (travel + baseT / baseH)

        // Compute rotation center in screen space
        val startMask = rotationCenter == StageRotationCenter.MASK_CENTER
        val endMask = nextRotationCenter == StageRotationCenter.MASK_CENTER
        var maskWeight = 0.0
        scratchVecA.set(0.0, 0.0) // fixed term
        when {
            rotationCenter == nextRotationCenter -> {
                if (startMask) {
                    maskWeight = 1.0
                } else {
                    rotationCenterFixedPoint(camera, travel, centerJudgeY, centerWeight, rotationCenter, scratchVecA)
                }
            }
            startMask -> {
                maskWeight = 1.0 - rotationCenterProgress
                rotationCenterFixedPoint(camera, travel, centerJudgeY, centerWeight, nextRotationCenter, scratchVecA)
                    .scaleInPlace(rotationCenterProgress)
            }
            endMask -> {
                maskWeight = rotationCenterProgress
                rotationCenterFixedPoint(camera, travel, centerJudgeY, centerWeight, rotationCenter, scratchVecA)
                    .scaleInPlace(1.0 - rotationCenterProgress)
            }
            else -> {
                rotationCenterFixedPoint(camera, travel, centerJudgeY, centerWeight, rotationCenter, scratchVecA)
                rotationCenterFixedPoint(camera, travel, centerJudgeY, centerWeight, nextRotationCenter, scratchVecB)
                scratchVecA.set(
                    MathUtils.lerp(scratchVecA.x, scratchVecB.x, rotationCenterProgress),
                    MathUtils.lerp(scratchVecA.y, scratchVecB.y, rotationCenterProgress),
                )
            }
        }
        if (rotationCenterXOffset != 0.0 || rotationCenterYOffset != 0.0) {
            scratchVecB.set(rotationCenterXOffset * camera.wScale, rotationCenterYOffset * camera.wScale)
                .rotateInPlace(-camera.rotate)
            scratchVecA.addInPlace(scratchVecB)
        }

        // Mask point (projected if weighted)
        if (maskWeight != 0.0) {
            scratchVecB.set(
                maskLane * width * camera.wScale + camera.xTranslate,
                travel * camera.hScale + camera.t,
            ).rotateInPlace(-camera.rotate)
            out.projection.applyInPlace(scratchVecB)
            if (maskWeight != 1.0) {
                scratchVecB.scaleInPlace(maskWeight)
            }
            scratchVecA.addInPlace(scratchVecB)
        }
        // scratchVecA now holds `center`

        // Offset vector in scratchVecB
        scratchVecB.set(
            xLaneTranslate * camera.wScale,
            yLaneTranslate * camera.wScale - centerWeight * centerJudgeY,
        ).rotateInPlace(-camera.rotate)

        // Stage rotation pivot in scratchVecC
        val basisDepth = MathUtils.lerp(travel, 0.0, camera.stageTilt)
        scratchVecC.set(camera.xTranslate, basisDepth * camera.hScale + camera.t).rotateInPlace(-camera.rotate)
        out.projection.applyInPlace(scratchVecC)

        val cs = cos(stageRotate)
        val sn = sin(stageRotate)
        val dx = scratchVecA.x - scratchVecC.x
        val dy = scratchVecA.y - scratchVecC.y
        out.sr = stageRotate
        out.px = scratchVecC.x
        out.py = scratchVecC.y
        out.tx = scratchVecB.x + (1.0 - cs) * dx - sn * dy
        out.ty = scratchVecB.y + (1.0 - cs) * dy + sn * dx
        return out
    }

    fun blendStageTransform(
        a: MutableStageTransform,
        b: MutableStageTransform,
        frac: Double,
        out: MutableStageTransform,
    ): MutableStageTransform {
        var projFrac = frac
        if (frac < 0.0 || frac > 1.0) {
            val traceA = a.projection.a00 + a.projection.a11
            val traceB = b.projection.a00 + b.projection.a11
            if (traceA != traceB && MathUtils.lerp(traceA, traceB, frac) < 1.0) {
                projFrac = (1.0 - traceA) / (traceB - traceA)
            }
        }
        out.sr = MathUtils.lerp(a.sr, b.sr, frac)
        out.px = MathUtils.lerp(a.px, b.px, frac)
        out.py = MathUtils.lerp(a.py, b.py, frac)
        out.tx = MathUtils.lerp(a.tx, b.tx, frac)
        out.ty = MathUtils.lerp(a.ty, b.ty, frac)
        out.projection.set(
            a00 = MathUtils.lerp(a.projection.a00, b.projection.a00, projFrac),
            a01 = MathUtils.lerp(a.projection.a01, b.projection.a01, projFrac),
            a02 = MathUtils.lerp(a.projection.a02, b.projection.a02, projFrac),
            a10 = MathUtils.lerp(a.projection.a10, b.projection.a10, projFrac),
            a11 = MathUtils.lerp(a.projection.a11, b.projection.a11, projFrac),
            a12 = MathUtils.lerp(a.projection.a12, b.projection.a12, projFrac),
            elevation = MathUtils.lerp(a.projection.elevation, b.projection.elevation, projFrac),
        )
        return out
    }

    /**
     * Computes a note's screen-space target segment and expanded touch hitbox quad.
     * Exact Zero-GC port of `compute_hitbox` in `sekai/lib/layout.py`.
     */
    fun computeHitbox(
        transform: LayoutTransform,
        lane: Double,
        size: Double,
        leniency: Double,
        yOffset: Double = 0.0,
        stageTransform: StageScreenTransform = StageScreenTransform.IDENTITY,
        out: MutableHitbox,
    ): MutableHitbox {
        val tilt = transform.stageTilt
        val travel = approachAtTilt(1.0 - yOffset, tilt)
        val wf = widthFactorAtTilt(travel, tilt)
        val lX = (lane - size) * wf * transform.wScale + transform.xTranslate
        val rX = (lane + size) * wf * transform.wScale + transform.xTranslate
        val noteY = travel * transform.hScale + transform.t

        val laneW = transform.wScale
        val verticalLaneW = laneW / transform.sizeZoom
        var verticalHalfLanes = if (config.dynamicStages) 2.5 else 5.0
        if (config.stageCoverCompensation != StageCoverCompensation.OFF && config.dynamicStages) {
            val coverTravel = MathUtils.lerp(APPROACH_SCALE, 1.0, stageCoverAmount)
            verticalHalfLanes *= MathUtils.clamp((1.0 - coverTravel) / (1.0 - APPROACH_SCALE), 0.0, 1.0)
        }
        val verticalExtent = verticalHalfLanes * verticalLaneW
        val rot = -transform.rotate

        out.targetL.set(lX, noteY).rotateInPlace(rot)
        stageTransform.applyInPlace(out.targetL)
        out.targetR.set(rX, noteY).rotateInPlace(rot)
        stageTransform.applyInPlace(out.targetR)

        // Horizontal axis after camera + stage transform (preserved even when elevation collapses stage)
        scratchVecA.set(1.0, 0.0).rotateInPlace(rot)
        val hx = stageTransform.a00 * scratchVecA.x + stageTransform.a01 * scratchVecA.y
        val hy = stageTransform.a10 * scratchVecA.x + stageTransform.a11 * scratchVecA.y
        scratchVecB.set(hx, hy).normalizeOrZeroInPlace() // horizontal unit vector

        // vertical = horizontal.orthogonal() * verticalExtent
        scratchVecC.set(-scratchVecB.y * verticalExtent, scratchVecB.x * verticalExtent)
        // margin = horizontal * (leniency * laneW)
        scratchVecD.set(scratchVecB.x * (leniency * laneW), scratchVecB.y * (leniency * laneW))

        val tlx = out.targetL.x
        val tly = out.targetL.y
        val trx = out.targetR.x
        val tryY = out.targetR.y
        val mx = scratchVecD.x
        val my = scratchVecD.y
        val vx = scratchVecC.x
        val vy = scratchVecC.y

        out.bounds.set(
            blX = tlx - mx - vx,
            blY = tly - my - vy,
            brX = trx + mx - vx,
            brY = tryY + my - vy,
            tlX = tlx - mx + vx,
            tlY = tly - my + vy,
            trX = trx + mx + vx,
            trY = tryY + my + vy,
        )
        return out
    }

    companion object {
        const val LANE_T: Double = 47.0 / 850.0
        const val LANE_B: Double = 1176.0 / 850.0
        const val NOTE_H: Double = 75.0 / 850.0 / 2.0
        const val NOTE_EDGE_W: Double = 0.25
        const val NOTE_SLIM_EDGE_W: Double = 0.125
        const val TARGET_ASPECT_RATIO: Double = 16.0 / 9.0
        const val FIELD_T_FACTOR: Double = 0.5 + 1.15875 * (47.0 / 1176.0)
        const val FIELD_B_FACTOR: Double = 0.5 - 1.15875 * (803.0 / 1176.0)
        const val FIELD_W_FACTOR: Double = (1.15875 * (1420.0 / 1176.0)) / TARGET_ASPECT_RATIO / 12.0
        val APPROACH_SCALE: Double = 1.06.pow(-45.0)
        private val LN_APPROACH_SCALE: Double = ln(APPROACH_SCALE)
        const val DEFAULT_APPROACH_CUTOFF: Double = 5.0
        const val APPROACH_TILT_LERP_MIN: Double = 0.05
        val STAGE_WIDTH_MID: Double = (APPROACH_SCALE + 1.0) * 0.5
        const val CAMERA_MIN_SIZE: Double = 0.01
        const val CAMERA_MIN_ZOOM: Double = 0.01
        const val STAGE_TILT_VANISH_MIN: Double = 0.2

        fun knownRotationCenter(rawCode: Int): StageRotationCenter =
            if (rawCode in 1..3 && rawCode.toDouble() == floor(rawCode.toDouble())) {
                StageRotationCenter.fromCode(rawCode)
            } else {
                StageRotationCenter.MASK_CENTER
            }
    }
}
