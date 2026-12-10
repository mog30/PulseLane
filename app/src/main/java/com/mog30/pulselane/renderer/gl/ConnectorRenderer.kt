package com.mog30.pulselane.renderer.gl

import com.mog30.pulselane.engine.layout.MutableQuad
import com.mog30.pulselane.engine.layout.StageLayout
import com.mog30.pulselane.engine.layout.StageScreenTransform
import com.mog30.pulselane.engine.math.EaseType
import com.mog30.pulselane.engine.math.Easing
import com.mog30.pulselane.engine.math.MathUtils
import com.mog30.pulselane.engine.world.ConnectorEntity
import com.mog30.pulselane.engine.world.ConnectorKind
import com.mog30.pulselane.engine.world.ConnectorVisualState
import com.mog30.pulselane.engine.world.GameWorld
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Pure-JVM Zero-GC renderer for textured slide, guide, and damage connector ribbons.
 *
 * Adaptively tessellates eased/curved slide segments into smooth perspective strips,
 * clips active held slides cleanly at the judgment line (`progress = 1.0`), and uses exact
 * Next SEKAI skin sprite names (`sekai/lib/skin.py`) with vector-color fallbacks.
 */
class ConnectorRenderer(
    private val uvTable: SpriteAtlasUvTable? = null,
) {
    private val activeNormalIdleId = findSprite(
        "Sekai Normal Active Slide Connection Normal",
        "Sekai Active Slide Connection Green",
        "#NOTE_CONNECTION_GREEN_SEAMLESS",
    )
    private val activeNormalHeldId = findSprite(
        "Sekai Normal Active Slide Connection Active",
        "Sekai Active Slide Connection Green Active",
        "Sekai Normal Active Slide Connection Normal",
    )
    private val activeCritIdleId = findSprite(
        "Sekai Critical Active Slide Connection Normal",
        "Sekai Active Slide Connection Yellow",
        "#NOTE_CONNECTION_YELLOW_SEAMLESS",
    )
    private val activeCritHeldId = findSprite(
        "Sekai Critical Active Slide Connection Active",
        "Sekai Active Slide Connection Yellow Active",
        "Sekai Critical Active Slide Connection Normal",
    )
    private val damageConnId = findSprite("Sekai Damage Slide Connection")
    private val guideIds = IntArray(8) { idx ->
        val colorName = GUIDE_COLOR_NAMES[idx]
        findSprite("Sekai Guide $colorName", "Sekai Guide Neutral")
    }

    // Active slide head sprites (green & critical yellow)
    private val slideHeadLeftId = findSprite("Sekai Slide Note Left", "Sekai Note Green Left", "#NOTE_HEAD_GREEN")
    private val slideHeadMidId = findSprite("Sekai Slide Note Middle", "Sekai Note Green Middle", "#NOTE_HEAD_GREEN")
    private val slideHeadRightId = findSprite("Sekai Slide Note Right", "Sekai Note Green Right", "#NOTE_HEAD_GREEN")
    private val critHeadLeftId = findSprite("Sekai Critical Slide Note Left", "Sekai Critical Note Left", "Sekai Note Yellow Left")
    private val critHeadMidId = findSprite("Sekai Critical Slide Note Middle", "Sekai Critical Note Middle", "Sekai Note Yellow Middle")
    private val critHeadRightId = findSprite("Sekai Critical Slide Note Right", "Sekai Critical Note Right", "Sekai Note Yellow Right")

    // Preallocated scratch quads (strict Zero-GC)
    private val scratchQuadA = MutableQuad()
    private val scratchQuadB = MutableQuad()
    private val scratchQuadC = MutableQuad()

    private fun findSprite(vararg names: String): Int {
        val table = uvTable ?: return SpriteAtlasUvTable.NO_SPRITE
        for (i in names.indices) {
            val id = table.spriteIdOf(names[i])
            if (id != SpriteAtlasUvTable.NO_SPRITE) return id
        }
        return SpriteAtlasUvTable.NO_SPRITE
    }

    fun emitConnectors(world: GameWorld, writer: QuadVertexWriter) {
        val layout = world.layout
        val stageManager = world.stageManager
        val now = world.currentTime
        val pMin = layout.progressStart
        val pMax = layout.progressCutoff

        for (i in 0 until world.connectors.size) {
            val c = world.connectors[i]
            if (!c.visible) continue
            if (c.kind == ConnectorKind.NONE) continue

            val head = world.notes[c.headIndex]
            val tail = world.notes[c.tailIndex]
            val headStageTr = stageManager.screenTransformForStage(head.stageIndex)
            val tailStageTr = stageManager.screenTransformForStage(tail.stageIndex)

            val rawHeadP = c.headProgress
            val rawTailP = c.tailProgress

            // Clip start/end fraction to visible progress range and judge line (for active slides past head)
            val totalSpan = rawTailP - rawHeadP
            val clipMinFrac: Double
            val clipMaxFrac: Double
            if (abs(totalSpan) < 1e-6) {
                clipMinFrac = 0.0
                clipMaxFrac = 1.0
            } else {
                val effectiveHeadBound = if (c.kind.isAnyActive && now >= c.startTime && now <= c.endTime) {
                    min(1.0, pMax)
                } else {
                    pMax
                }
                val fStart = MathUtils.unlerp(rawHeadP, rawTailP, effectiveHeadBound)
                val fEnd = MathUtils.unlerp(rawHeadP, rawTailP, pMin)
                clipMinFrac = MathUtils.clamp(min(fStart, fEnd), 0.0, 1.0)
                clipMaxFrac = MathUtils.clamp(max(fStart, fEnd), 0.0, 1.0)
            }
            if (clipMaxFrac <= clipMinFrac + 1e-5) continue

            val isCurved = c.ease.isCurved && (head.lane != tail.lane || head.size != tail.size)
            val progressDelta = abs(rawTailP - rawHeadP) * (clipMaxFrac - clipMinFrac)
            val segments = if (isCurved) {
                ceil(progressDelta * 18.0).toInt().coerceIn(8, MAX_CURVE_SEGMENTS)
            } else {
                ceil(progressDelta * 6.0).toInt().coerceIn(1, 8)
            }

            val spriteId = resolveConnectorSpriteId(c)
            val alpha = resolveConnectorAlpha(c)
            val r = resolveConnectorRed(c)
            val g = resolveConnectorGreen(c)
            val b = resolveConnectorBlue(c)

            var prevFrac = clipMinFrac
            var prevEased = Easing.evaluate(c.ease, prevFrac)
            var prevLane = MathUtils.lerp(head.lane, tail.lane, prevEased)
            var prevSize = max(CONNECTOR_MIN_SIZE, MathUtils.lerp(head.size, tail.size, prevEased))
            var prevTravel = layout.approach(MathUtils.lerp(rawHeadP, rawTailP, prevFrac))

            for (seg in 1..segments) {
                val nextFrac = MathUtils.lerp(clipMinFrac, clipMaxFrac, seg.toDouble() / segments.toDouble())
                val nextEased = Easing.evaluate(c.ease, nextFrac)
                val nextLane = MathUtils.lerp(head.lane, tail.lane, nextEased)
                val nextSize = max(CONNECTOR_MIN_SIZE, MathUtils.lerp(head.size, tail.size, nextEased))
                val nextTravel = layout.approach(MathUtils.lerp(rawHeadP, rawTailP, nextFrac))

                layout.layoutSlideConnectorSegment(
                    startLane = prevLane,
                    startSize = prevSize,
                    startTravel = prevTravel,
                    endLane = nextLane,
                    endSize = nextSize,
                    endTravel = nextTravel,
                    startTransform = headStageTr,
                    endTransform = tailStageTr,
                    out = scratchQuadA,
                )

                emitRibbonQuad(writer, spriteId, scratchQuadA, prevFrac, nextFrac, r, g, b, alpha)

                prevFrac = nextFrac
                prevLane = nextLane
                prevSize = nextSize
                prevTravel = nextTravel
            }

            // Emit active sliding head note at judgment line while slide is in progress
            if (c.kind.isAnyActive && now >= c.startTime && now <= c.endTime) {
                emitActiveSlideHead(c, layout, headStageTr, writer)
            }
        }
    }

    private fun emitActiveSlideHead(
        c: ConnectorEntity,
        layout: StageLayout,
        stageTr: StageScreenTransform,
        writer: QuadVertexWriter,
    ) {
        layout.layoutRegularNoteBodySlices(
            lane = c.activeLane,
            size = c.activeSize,
            travel = 1.0,
            outLeft = scratchQuadA,
            outMid = scratchQuadB,
            outRight = scratchQuadC,
        )
        if (!stageTr.isIdentity()) {
            stageTr.transformQuadInPlace(scratchQuadA)
            stageTr.transformQuadInPlace(scratchQuadB)
            stageTr.transformQuadInPlace(scratchQuadC)
        }
        val isCrit = c.kind.isCritical
        val lId = if (isCrit) critHeadLeftId else slideHeadLeftId
        val mId = if (isCrit) critHeadMidId else slideHeadMidId
        val rId = if (isCrit) critHeadRightId else slideHeadRightId
        val r = if (isCrit) 1.0f else 0.30f
        val g = if (isCrit) 0.88f else 0.96f
        val b = if (isCrit) 0.28f else 0.56f
        val a = if (c.visualState == ConnectorVisualState.ACTIVE) 1.0f else 0.72f

        emitSpriteOrSolid(writer, lId, scratchQuadA, r, g, b, a)
        emitSpriteOrSolid(writer, mId, scratchQuadB, r, g, b, a)
        emitSpriteOrSolid(writer, rId, scratchQuadC, r, g, b, a)
    }

    private fun emitRibbonQuad(
        writer: QuadVertexWriter,
        spriteId: Int,
        quad: MutableQuad,
        frac0: Double,
        frac1: Double,
        r: Float,
        g: Float,
        b: Float,
        a: Float,
    ) {
        val table = uvTable
        if (table != null && spriteId != SpriteAtlasUvTable.NO_SPRITE) {
            val u0 = table.u0(spriteId)
            val u1 = table.u1(spriteId)
            val vTop = table.v0(spriteId)
            val vBot = table.v1(spriteId)
            val segV0 = vBot + (vTop - vBot) * frac0.toFloat()
            val segV1 = vBot + (vTop - vBot) * frac1.toFloat()
            writer.pushQuadUv(
                quad = quad,
                uBl = u0, vBl = segV0,
                uBr = u1, vBr = segV0,
                uTl = u0, vTl = segV1,
                uTr = u1, vTr = segV1,
                r = 1f, g = 1f, b = 1f, a = a,
            )
        } else {
            writer.pushSolidQuad(quad, r, g, b, a)
        }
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
            writer.pushQuad(quad, table.u0(spriteId), table.v0(spriteId), table.u1(spriteId), table.v1(spriteId), 1f, 1f, 1f, a)
        } else {
            writer.pushSolidQuad(quad, r, g, b, a)
        }
    }

    private fun resolveConnectorSpriteId(c: ConnectorEntity): Int = when {
        c.kind.isDamage -> damageConnId
        c.kind.isGuide -> guideIds[(c.kind.code - ConnectorKind.GUIDE_NEUTRAL.code).coerceIn(0, 7)]
        c.kind.isCritical -> if (c.visualState == ConnectorVisualState.ACTIVE) activeCritHeldId else activeCritIdleId
        else -> if (c.visualState == ConnectorVisualState.ACTIVE) activeNormalHeldId else activeNormalIdleId
    }

    private fun resolveConnectorAlpha(c: ConnectorEntity): Float = when {
        c.kind.isGuide -> 0.42f
        c.kind.isDamage -> 0.72f
        c.visualState == ConnectorVisualState.ACTIVE -> 0.88f
        else -> 0.62f
    }

    private fun resolveConnectorRed(c: ConnectorEntity): Float = when (c.kind) {
        ConnectorKind.ACTIVE_CRITICAL, ConnectorKind.FAKE_ACTIVE_CRITICAL, ConnectorKind.GUIDE_YELLOW -> 1.0f
        ConnectorKind.DAMAGE, ConnectorKind.FAKE_DAMAGE, ConnectorKind.GUIDE_RED -> 0.92f
        ConnectorKind.GUIDE_PURPLE -> 0.72f
        ConnectorKind.GUIDE_NEUTRAL -> 0.85f
        ConnectorKind.GUIDE_BLACK -> 0.16f
        ConnectorKind.GUIDE_BLUE -> 0.30f
        ConnectorKind.GUIDE_CYAN -> 0.26f
        else -> 0.24f
    }

    private fun resolveConnectorGreen(c: ConnectorEntity): Float = when (c.kind) {
        ConnectorKind.ACTIVE_CRITICAL, ConnectorKind.FAKE_ACTIVE_CRITICAL, ConnectorKind.GUIDE_YELLOW -> 0.86f
        ConnectorKind.DAMAGE, ConnectorKind.FAKE_DAMAGE, ConnectorKind.GUIDE_RED -> 0.22f
        ConnectorKind.GUIDE_PURPLE -> 0.38f
        ConnectorKind.GUIDE_NEUTRAL -> 0.88f
        ConnectorKind.GUIDE_BLACK -> 0.16f
        ConnectorKind.GUIDE_BLUE -> 0.56f
        ConnectorKind.GUIDE_CYAN -> 0.88f
        else -> 0.88f
    }

    private fun resolveConnectorBlue(c: ConnectorEntity): Float = when (c.kind) {
        ConnectorKind.ACTIVE_CRITICAL, ConnectorKind.FAKE_ACTIVE_CRITICAL, ConnectorKind.GUIDE_YELLOW -> 0.24f
        ConnectorKind.DAMAGE, ConnectorKind.FAKE_DAMAGE, ConnectorKind.GUIDE_RED -> 0.32f
        ConnectorKind.GUIDE_PURPLE -> 0.96f
        ConnectorKind.GUIDE_NEUTRAL -> 0.92f
        ConnectorKind.GUIDE_BLACK -> 0.20f
        ConnectorKind.GUIDE_BLUE -> 1.0f
        ConnectorKind.GUIDE_CYAN -> 1.0f
        else -> 0.56f
    }

    companion object {
        private const val CONNECTOR_MIN_SIZE = 1e-3
        private const val MAX_CURVE_SEGMENTS = 24
        private val GUIDE_COLOR_NAMES = arrayOf(
            "Neutral", "Red", "Green", "Blue", "Yellow", "Purple", "Cyan", "Black",
        )
    }
}
