package com.mog30.pulselane.renderer.gl

import com.mog30.pulselane.engine.layout.FlickDirection
import com.mog30.pulselane.engine.layout.MutableQuad
import com.mog30.pulselane.engine.layout.MutableVec2
import com.mog30.pulselane.engine.layout.StageLayout
import com.mog30.pulselane.engine.layout.StageScreenTransform
import com.mog30.pulselane.engine.world.GameWorld
import com.mog30.pulselane.engine.world.NoteEntity
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * Pure-JVM Zero-GC geometry emitter for the stage lanes, judgment line, SimLines, and all 36 note kinds.
 *
 * Uses exact Next SEKAI sprite names from `sekai/lib/skin.py` with graceful fallback to
 * legacy PJSK skin names, Sonolus standard `#...` names, and clean vector colors when no skin atlas is loaded.
 */
class StageAndNoteRenderer(
    private val uvTable: SpriteAtlasUvTable? = null,
) {
    // Stage & UI sprites
    private val stageBgSpriteId: Int = findSprite("Sekai Stage", "Sekai Lane Background", "#STAGE_MIDDLE")
    private val laneDividerSpriteId: Int = findSprite("Sekai Lane Divider")
    private val stageBorderSpriteId: Int = findSprite("Sekai Stage Border", "#STAGE_LEFT_BORDER")
    private val judgeLineSpriteId: Int = findSprite("Sekai Judgment Background", "#JUDGMENT_LINE")
    private val simLineId: Int = findSprite("#SIMULTANEOUS_CONNECTION_NEUTRAL", "Sekai Simultaneous Line")

    // 3-slice note bodies (exact `sekai/lib/skin.py` priority)
    private val normalNoteLeftId: Int = findSprite("Sekai Normal Note Left", "Sekai Note Cyan Left", "#NOTE_HEAD_CYAN")
    private val normalNoteMidId: Int = findSprite("Sekai Normal Note Middle", "Sekai Note Cyan Middle", "#NOTE_HEAD_CYAN")
    private val normalNoteRightId: Int = findSprite("Sekai Normal Note Right", "Sekai Note Cyan Right", "#NOTE_HEAD_CYAN")

    private val critNoteLeftId: Int = findSprite("Sekai Critical Note Left", "Sekai Note Yellow Left", "#NOTE_HEAD_YELLOW")
    private val critNoteMidId: Int = findSprite("Sekai Critical Note Middle", "Sekai Note Yellow Middle", "#NOTE_HEAD_YELLOW")
    private val critNoteRightId: Int = findSprite("Sekai Critical Note Right", "Sekai Note Yellow Right", "#NOTE_HEAD_YELLOW")

    private val flickNoteLeftId: Int = findSprite("Sekai Flick Note Left", "Sekai Note Red Left", "#NOTE_HEAD_RED")
    private val flickNoteMidId: Int = findSprite("Sekai Flick Note Middle", "Sekai Note Red Middle", "#NOTE_HEAD_RED")
    private val flickNoteRightId: Int = findSprite("Sekai Flick Note Right", "Sekai Note Red Right", "#NOTE_HEAD_RED")

    private val slideNoteLeftId: Int = findSprite("Sekai Slide Note Left", "Sekai Note Green Left", "#NOTE_HEAD_GREEN")
    private val slideNoteMidId: Int = findSprite("Sekai Slide Note Middle", "Sekai Note Green Middle", "#NOTE_HEAD_GREEN")
    private val slideNoteRightId: Int = findSprite("Sekai Slide Note Right", "Sekai Note Green Right", "#NOTE_HEAD_GREEN")

    private val traceNoteLeftId: Int = findSprite("Sekai Normal Trace Note Left", "Sekai Slide Note Left", "Sekai Note Green Left")
    private val traceNoteMidId: Int = findSprite("Sekai Normal Trace Note Middle", "Sekai Slide Note Middle", "Sekai Note Green Middle")
    private val traceNoteRightId: Int = findSprite("Sekai Normal Trace Note Right", "Sekai Slide Note Right", "Sekai Note Green Right")

    private val critTraceNoteLeftId: Int = findSprite("Sekai Critical Trace Note Left", "Sekai Critical Note Left", "Sekai Note Yellow Left")
    private val critTraceNoteMidId: Int = findSprite("Sekai Critical Trace Note Middle", "Sekai Critical Note Middle", "Sekai Note Yellow Middle")
    private val critTraceNoteRightId: Int = findSprite("Sekai Critical Trace Note Right", "Sekai Critical Note Right", "Sekai Note Yellow Right")

    private val damageNoteLeftId: Int = findSprite("Sekai Damage Note Left")
    private val damageNoteMidId: Int = findSprite("Sekai Damage Note Middle")
    private val damageNoteRightId: Int = findSprite("Sekai Damage Note Right")

    // Tick / trace diamond sprites
    private val tickNormalId: Int = findSprite("Sekai Normal Slide Diamond", "Sekai Diamond Green", "#NOTE_TICK_GREEN")
    private val tickCritId: Int = findSprite("Sekai Critical Slide Diamond", "Sekai Diamond Yellow", "#NOTE_TICK_YELLOW")
    private val traceDiamondNormalId: Int = findSprite("Sekai Normal Trace Diamond", "Sekai Diamond Green", "#NOTE_TICK_GREEN")
    private val traceDiamondCritId: Int = findSprite("Sekai Critical Trace Diamond", "Sekai Diamond Yellow", "#NOTE_TICK_YELLOW")

    // Flick arrow sprites (widths 1..6 indexed 0..5)
    private val flickArrowRedUp = IntArray(6) { i ->
        findSprite("Sekai Flick Arrow Up ${i + 1}", "Sekai Flick Arrow Red Up ${i + 1}", "#DIRECTIONAL_MARKER_RED")
    }
    private val flickArrowRedUpLeft = IntArray(6) { i ->
        findSprite("Sekai Flick Arrow Up Left ${i + 1}", "Sekai Flick Arrow Red Up Left ${i + 1}", "#DIRECTIONAL_MARKER_RED")
    }
    private val flickArrowYellowUp = IntArray(6) { i ->
        findSprite("Sekai Critical Flick Arrow Up ${i + 1}", "Sekai Flick Arrow Yellow Up ${i + 1}", "#DIRECTIONAL_MARKER_YELLOW")
    }
    private val flickArrowYellowUpLeft = IntArray(6) { i ->
        findSprite("Sekai Critical Flick Arrow Up Left ${i + 1}", "Sekai Flick Arrow Yellow Up Left ${i + 1}", "#DIRECTIONAL_MARKER_YELLOW")
    }

    // Preallocated scratch quads & vectors (strict Zero-GC)
    private val scratchQuadA = MutableQuad()
    private val scratchQuadB = MutableQuad()
    private val scratchQuadC = MutableQuad()
    private val scratchVecA = MutableVec2()
    private val scratchVecB = MutableVec2()

    private fun findSprite(vararg names: String): Int {
        val table = uvTable ?: return SpriteAtlasUvTable.NO_SPRITE
        for (i in names.indices) {
            val id = table.spriteIdOf(names[i])
            if (id != SpriteAtlasUvTable.NO_SPRITE) return id
        }
        return SpriteAtlasUvTable.NO_SPRITE
    }

    fun emitStage(world: GameWorld, writer: QuadVertexWriter) {
        val layout = world.layout
        val stageManager = world.stageManager

        if (!stageManager.skipDefaultStage) {
            emitDefaultStaticStage(layout, writer)
            return
        }

        val now = world.currentTime
        for (i in 0 until stageManager.stageCount) {
            val stage = stageManager.stageAt(i) ?: continue
            if (now < stage.drawStartTime || now > stage.drawEndTime) continue
            val props = stage.currentProps
            if (props.laneAlpha <= 0.0 && props.judgeLineAlpha <= 0.0) continue

            val tr = stage.currentScreenTransform
            if (props.laneAlpha > 0.0) {
                layout.layoutStageLaneByEdges(
                    l = props.lane - props.width,
                    r = props.lane + props.width,
                    yOffset = props.yOffset,
                    out = scratchQuadA,
                )
                if (!tr.isIdentity()) tr.transformQuadInPlace(scratchQuadA)
                writer.pushSolidQuad(scratchQuadA, 0.06f, 0.07f, 0.12f, (props.laneAlpha * 0.78).toFloat())
            }
            if (props.judgeLineAlpha > 0.0) {
                val nh = layout.noteH * 0.55
                layout.perspectiveRect(
                    l = props.lane - props.width,
                    r = props.lane + props.width,
                    topY = 1.0 - nh,
                    bottomY = 1.0 + nh,
                    travel = layout.approach(1.0 - props.yOffset),
                    out = scratchQuadA,
                )
                if (!tr.isIdentity()) tr.transformQuadInPlace(scratchQuadA)
                emitSpriteOrSolid(
                    writer = writer,
                    spriteId = judgeLineSpriteId,
                    quad = scratchQuadA,
                    r = 0.85f,
                    g = 0.92f,
                    b = 1.0f,
                    a = props.judgeLineAlpha.toFloat(),
                )
            }
        }
    }

    private fun emitDefaultStaticStage(layout: StageLayout, writer: QuadVertexWriter) {
        // Stage background
        layout.layoutStageLaneByEdges(-6.0, 6.0, 0.0, scratchQuadA)
        emitSpriteOrSolid(
            writer = writer,
            spriteId = stageBgSpriteId,
            quad = scratchQuadA,
            r = 0.05f,
            g = 0.06f,
            b = 0.11f,
            a = 0.82f,
        )

        // Lane dividers (-4, -2, 0, +2, +4)
        val dividerHalfW = 0.035
        var lane = -4
        while (lane <= 4) {
            layout.perspectiveRect(
                l = lane - dividerHalfW,
                r = lane + dividerHalfW,
                topY = layout.stageLaneT,
                bottomY = layout.stageLaneB,
                travel = 1.0,
                out = scratchQuadA,
            )
            emitSpriteOrSolid(writer, laneDividerSpriteId, scratchQuadA, 0.75f, 0.82f, 0.98f, 0.28f)
            lane += 2
        }

        // Left & right outer stage borders (-6, +6) without allocating an IntArray
        val borderHalfW = 0.06
        layout.perspectiveRect(-6.0 - borderHalfW, -6.0 + borderHalfW, layout.stageLaneT, layout.stageLaneB, 1.0, scratchQuadA)
        emitSpriteOrSolid(writer, stageBorderSpriteId, scratchQuadA, 0.85f, 0.92f, 1.0f, 0.65f)
        layout.perspectiveRect(6.0 - borderHalfW, 6.0 + borderHalfW, layout.stageLaneT, layout.stageLaneB, 1.0, scratchQuadA)
        emitSpriteOrSolid(writer, stageBorderSpriteId, scratchQuadA, 0.85f, 0.92f, 1.0f, 0.65f)

        // Judgment line
        val nh = layout.noteH * 0.55
        layout.perspectiveRect(l = -6.0, r = 6.0, topY = 1.0 - nh, bottomY = 1.0 + nh, travel = 1.0, out = scratchQuadA)
        emitSpriteOrSolid(
            writer = writer,
            spriteId = judgeLineSpriteId,
            quad = scratchQuadA,
            r = 0.90f,
            g = 0.96f,
            b = 1.0f,
            a = 0.92f,
        )
    }

    fun emitSimLines(world: GameWorld, writer: QuadVertexWriter) {
        val layout = world.layout
        val stageManager = world.stageManager
        for (i in 0 until world.simLines.size) {
            val sim = world.simLines[i]
            if (!sim.visible) continue
            val left = world.notes[sim.leftNoteIndex]
            val right = world.notes[sim.rightNoteIndex]
            val leftTravel = layout.approach(left.visualProgress)
            val rightTravel = layout.approach(right.visualProgress)
            val leftTr = stageManager.screenTransformForStage(left.stageIndex)
            val rightTr = stageManager.screenTransformForStage(right.stageIndex)
            layout.layoutSimLine(
                leftLane = left.lane,
                leftTravel = leftTravel,
                rightLane = right.lane,
                rightTravel = rightTravel,
                leftTransform = leftTr,
                rightTransform = rightTr,
                out = scratchQuadA,
            )
            emitSpriteOrSolid(
                writer = writer,
                spriteId = simLineId,
                quad = scratchQuadA,
                r = 0.95f,
                g = 0.97f,
                b = 1.0f,
                a = 0.85f,
            )
        }
    }

    fun emitNotes(world: GameWorld, writer: QuadVertexWriter) {
        val layout = world.layout
        val stageManager = world.stageManager
        val now = world.currentTime
        val flickAnim = ((now * 2.0) - floor(now * 2.0)).coerceIn(0.0, 1.0)

        // Back-to-front draw order with zero IntProgression allocation
        var i = world.notes.size - 1
        while (i >= 0) {
            val note = world.notes[i]
            i--
            if (!note.visible) continue
            val stageTr = stageManager.screenTransformForStage(note.stageIndex)
            val noteAlpha = stageManager.stageAt(note.stageIndex)?.currentProps?.noteAlpha?.toFloat() ?: 1f
            if (noteAlpha <= 0f) continue

            val travel = layout.approach(note.visualProgress)
            if (note.kind.isTick) {
                emitTickNote(note, travel, layout, stageTr, noteAlpha, writer)
            } else {
                emitBodyNote(note, travel, layout, stageTr, noteAlpha, writer)
                if (note.kind.hasTraceInput || note.kind.hasTraceFlickInput) {
                    emitTraceDiamond(note, travel, layout, stageTr, noteAlpha, writer)
                }
                if (note.kind.hasFlickInput || note.kind.hasTraceFlickInput) {
                    emitFlickArrow(note, travel, flickAnim, layout, stageTr, noteAlpha, writer)
                }
            }
        }
    }

    private fun emitTickNote(
        note: NoteEntity,
        travel: Double,
        layout: StageLayout,
        stageTr: StageScreenTransform,
        alpha: Float,
        writer: QuadVertexWriter,
    ) {
        layout.layoutTick(note.lane, travel, scratchQuadA)
        if (!stageTr.isIdentity()) stageTr.transformQuadInPlace(scratchQuadA)
        val isCrit = note.kind.isCritical
        val spriteId = if (isCrit) tickCritId else tickNormalId
        emitSpriteOrSolid(
            writer = writer,
            spriteId = spriteId,
            quad = scratchQuadA,
            r = if (isCrit) 1.0f else 0.35f,
            g = if (isCrit) 0.88f else 0.95f,
            b = if (isCrit) 0.25f else 0.55f,
            a = alpha,
        )
    }

    private fun emitTraceDiamond(
        note: NoteEntity,
        travel: Double,
        layout: StageLayout,
        stageTr: StageScreenTransform,
        alpha: Float,
        writer: QuadVertexWriter,
    ) {
        layout.layoutTick(note.lane, travel, scratchQuadA)
        if (!stageTr.isIdentity()) stageTr.transformQuadInPlace(scratchQuadA)
        val isCrit = note.kind.isCritical
        val spriteId = if (isCrit) traceDiamondCritId else traceDiamondNormalId
        emitSpriteOrSolid(
            writer = writer,
            spriteId = spriteId,
            quad = scratchQuadA,
            r = if (isCrit) 1.0f else 0.55f,
            g = if (isCrit) 0.92f else 1.0f,
            b = if (isCrit) 0.40f else 0.72f,
            a = alpha,
        )
    }

    private fun emitBodyNote(
        note: NoteEntity,
        travel: Double,
        layout: StageLayout,
        stageTr: StageScreenTransform,
        alpha: Float,
        writer: QuadVertexWriter,
    ) {
        val isSlim = note.kind.hasTraceInput || note.kind.hasTraceFlickInput
        if (isSlim) {
            layout.layoutSlimNoteBodySlices(note.lane, note.size, travel, scratchQuadA, scratchQuadB, scratchQuadC)
        } else {
            layout.layoutRegularNoteBodySlices(note.lane, note.size, travel, scratchQuadA, scratchQuadB, scratchQuadC)
        }
        if (!stageTr.isIdentity()) {
            stageTr.transformQuadInPlace(scratchQuadA)
            stageTr.transformQuadInPlace(scratchQuadB)
            stageTr.transformQuadInPlace(scratchQuadC)
        }

        val r: Float
        val g: Float
        val b: Float
        val leftId: Int
        val midId: Int
        val rightId: Int

        when {
            note.kind.isDamage -> {
                r = 0.78f; g = 0.16f; b = 0.25f
                leftId = damageNoteLeftId; midId = damageNoteMidId; rightId = damageNoteRightId
            }
            note.kind.isCritical && isSlim -> {
                r = 1.0f; g = 0.88f; b = 0.30f
                leftId = critTraceNoteLeftId; midId = critTraceNoteMidId; rightId = critTraceNoteRightId
            }
            note.kind.isCritical -> {
                r = 1.0f; g = 0.86f; b = 0.24f
                leftId = critNoteLeftId; midId = critNoteMidId; rightId = critNoteRightId
            }
            note.kind.hasFlickInput || note.kind.hasTraceFlickInput -> {
                r = 1.0f; g = 0.32f; b = 0.45f
                leftId = flickNoteLeftId; midId = flickNoteMidId; rightId = flickNoteRightId
            }
            isSlim -> {
                r = 0.32f; g = 0.94f; b = 0.60f
                leftId = traceNoteLeftId; midId = traceNoteMidId; rightId = traceNoteRightId
            }
            note.kind.isHead || note.kind.isTail || note.kind.hasReleaseInput -> {
                r = 0.28f; g = 0.92f; b = 0.52f
                leftId = slideNoteLeftId; midId = slideNoteMidId; rightId = slideNoteRightId
            }
            else -> {
                r = 0.24f; g = 0.88f; b = 1.0f
                leftId = normalNoteLeftId; midId = normalNoteMidId; rightId = normalNoteRightId
            }
        }

        emitSpriteOrSolid(writer, leftId, scratchQuadA, r, g, b, alpha)
        emitSpriteOrSolid(writer, midId, scratchQuadB, r, g, b, alpha)
        emitSpriteOrSolid(writer, rightId, scratchQuadC, r, g, b, alpha)
    }

    private fun emitFlickArrow(
        note: NoteEntity,
        travel: Double,
        animationProgress: Double,
        layout: StageLayout,
        stageTr: StageScreenTransform,
        alpha: Float,
        writer: QuadVertexWriter,
    ) {
        val isDown = note.direction == FlickDirection.DOWN_OMNI ||
            note.direction == FlickDirection.DOWN_LEFT ||
            note.direction == FlickDirection.DOWN_RIGHT
        val reverse = note.direction == FlickDirection.UP_RIGHT || note.direction == FlickDirection.DOWN_RIGHT
        val animTopXOffset = when (note.direction) {
            FlickDirection.UP_LEFT, FlickDirection.DOWN_RIGHT -> -1.0
            FlickDirection.UP_RIGHT, FlickDirection.DOWN_LEFT -> 1.0
            else -> 0.0
        }

        val w = note.size.coerceIn(0.0, 3.0) * 0.5
        layout.transformedVecAt(note.lane - w, travel, scratchVecA)
        layout.transformedVecAt(note.lane + w, travel, scratchVecB)

        // Exact Next SEKAI `layout_flick_arrow`: base_bl -> base_br, up = orthogonal(base_br - base_bl)
        val dx = scratchVecB.x - scratchVecA.x
        val dy = scratchVecB.y - scratchVecA.y
        val upX = -dy
        val upY = dx

        val offsetScale = if (!isDown) animationProgress else 1.0 - animationProgress
        val wf = layout.tiltWidthFactor(travel)
        val rawOffX = animTopXOffset * layout.wScale * offsetScale * wf
        val rawOffY = 2.0 * layout.wScale * offsetScale * wf
        val rot = -layout.rotate
        val cs = cos(rot)
        val sn = sin(rot)
        val offX = rawOffX * cs - rawOffY * sn
        val offY = rawOffX * sn + rawOffY * cs

        val blX = scratchVecA.x + offX
        val blY = scratchVecA.y + offY
        val brX = scratchVecB.x + offX
        val brY = scratchVecB.y + offY
        val tlX = blX + upX
        val tlY = blY + upY
        val trX = brX + upX
        val trY = brY + upY

        if (reverse) {
            scratchQuadA.set(brX, brY, blX, blY, trX, trY, tlX, tlY)
        } else {
            scratchQuadA.set(blX, blY, brX, brY, tlX, tlY, trX, trY)
        }

        if (!stageTr.isIdentity()) stageTr.transformQuadInPlace(scratchQuadA)

        val sizeBucket = ((note.size * 2.0).toInt() - 1).coerceIn(0, 5)
        val isDiagonal = note.direction != FlickDirection.UP_OMNI && note.direction != FlickDirection.DOWN_OMNI
        val isCrit = note.kind.isCritical
        val spriteId = when {
            isCrit && isDiagonal -> flickArrowYellowUpLeft[sizeBucket]
            isCrit -> flickArrowYellowUp[sizeBucket]
            isDiagonal -> flickArrowRedUpLeft[sizeBucket]
            else -> flickArrowRedUp[sizeBucket]
        }

        emitSpriteOrSolid(
            writer = writer,
            spriteId = spriteId,
            quad = scratchQuadA,
            r = 1.0f,
            g = if (isCrit) 0.92f else 0.35f,
            b = if (isCrit) 0.30f else 0.48f,
            a = alpha,
        )
    }

    private fun emitSpriteOrSolid(
        writer: QuadVertexWriter,
        spriteId: Int,
        quad: MutableQuad,
        r: Float,
        g: Float,
        b: Float,
        a: Float,
    ) {
        val table = uvTable
        if (table != null && spriteId != SpriteAtlasUvTable.NO_SPRITE) {
            writer.pushQuad(
                quad = quad,
                u0 = table.u0(spriteId),
                v0 = table.v0(spriteId),
                u1 = table.u1(spriteId),
                v1 = table.v1(spriteId),
                r = 1f,
                g = 1f,
                b = 1f,
                a = a,
            )
        } else {
            writer.pushSolidQuad(quad, r, g, b, a)
        }
    }
}
