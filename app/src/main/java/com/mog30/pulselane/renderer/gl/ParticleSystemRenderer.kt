package com.mog30.pulselane.renderer.gl

import com.mog30.pulselane.core.model.sonolus.ParticleDataJson
import com.mog30.pulselane.core.model.sonolus.ParticleDefinitionJson
import com.mog30.pulselane.core.model.sonolus.ParticleEffectJson
import com.mog30.pulselane.engine.judgment.Judgment
import com.mog30.pulselane.engine.layout.MutableQuad
import com.mog30.pulselane.engine.layout.MutableVec2
import com.mog30.pulselane.engine.layout.StageLayout
import com.mog30.pulselane.engine.math.EaseType
import com.mog30.pulselane.engine.math.Easing
import com.mog30.pulselane.engine.math.MathUtils
import com.mog30.pulselane.engine.world.GameEventBuffer
import com.mog30.pulselane.engine.world.GameEventType
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Compiled, Zero-GC particle effect definition parsed from Sonolus `ParticleDataJson`.
 */
class CompiledParticleEffect(
    val name: String,
    val spriteIds: IntArray,
    val starts: FloatArray,
    val durations: FloatArray,
    val colorsR: FloatArray,
    val colorsG: FloatArray,
    val colorsB: FloatArray,
    val fromX: FloatArray,
    val toX: FloatArray,
    val fromY: FloatArray,
    val toY: FloatArray,
    val fromW: FloatArray,
    val toW: FloatArray,
    val fromH: FloatArray,
    val toH: FloatArray,
    val fromR: FloatArray,
    val toR: FloatArray,
    val fromA: FloatArray,
    val toA: FloatArray,
    val easeCodes: IntArray,
) {
    val count: Int get() = spriteIds.size

    companion object {
        fun compile(effect: ParticleEffectJson): CompiledParticleEffect {
            var total = 0
            for (g in effect.groups) {
                total += g.count.coerceAtLeast(1) * g.particles.size
            }
            val spriteIds = IntArray(total)
            val starts = FloatArray(total)
            val durations = FloatArray(total)
            val cR = FloatArray(total)
            val cG = FloatArray(total)
            val cB = FloatArray(total)
            val fX = FloatArray(total); val tX = FloatArray(total)
            val fY = FloatArray(total); val tY = FloatArray(total)
            val fW = FloatArray(total); val tW = FloatArray(total)
            val fH = FloatArray(total); val tH = FloatArray(total)
            val fR = FloatArray(total); val tR = FloatArray(total)
            val fA = FloatArray(total); val tA = FloatArray(total)
            val eases = IntArray(total)

            var out = 0
            for (g in effect.groups) {
                val repeats = g.count.coerceAtLeast(1)
                for (rep in 0 until repeats) {
                    val spread = if (repeats > 1) (rep.toDouble() / repeats) * 2.0 * PI else 0.0
                    for (p in g.particles) {
                        spriteIds[out] = p.sprite
                        starts[out] = p.start.toFloat()
                        durations[out] = p.duration.coerceAtLeast(0.05).toFloat()
                        parseHexColor(p.color, out, cR, cG, cB)
                        fX[out] = evalProp(p.x.from, spread, 0.0).toFloat()
                        tX[out] = evalProp(p.x.to, spread, fX[out].toDouble()).toFloat()
                        fY[out] = evalProp(p.y.from, spread, 0.0).toFloat()
                        tY[out] = evalProp(p.y.to, spread, fY[out].toDouble()).toFloat()
                        fW[out] = evalProp(p.w.from, spread, 0.25).toFloat()
                        tW[out] = evalProp(p.w.to, spread, fW[out].toDouble()).toFloat()
                        fH[out] = evalProp(p.h.from, spread, 0.25).toFloat()
                        tH[out] = evalProp(p.h.to, spread, fH[out].toDouble()).toFloat()
                        fR[out] = evalProp(p.r.from, spread, 0.0).toFloat()
                        tR[out] = evalProp(p.r.to, spread, fR[out].toDouble()).toFloat()
                        fA[out] = evalProp(p.a.from, spread, 1.0).toFloat()
                        tA[out] = evalProp(p.a.to, spread, 0.0).toFloat()
                        eases[out] = parseEaseName(p.a.ease ?: p.x.ease).code
                        out++
                    }
                }
            }
            return CompiledParticleEffect(
                name = effect.name,
                spriteIds = spriteIds,
                starts = starts,
                durations = durations,
                colorsR = cR, colorsG = cG, colorsB = cB,
                fromX = fX, toX = tX, fromY = fY, toY = tY,
                fromW = fW, toW = tW, fromH = fH, toH = tH,
                fromR = fR, toR = tR, fromA = fA, toA = tA,
                easeCodes = eases,
            )
        }

        private fun evalProp(terms: Map<String, Double>, angle: Double, defaultValue: Double): Double {
            if (terms.isEmpty()) return defaultValue
            var sum = 0.0
            for ((k, coeff) in terms) {
                sum += when (k) {
                    "c" -> coeff
                    "r1", "r2", "r3", "r4" -> coeff * 0.5
                    "sinr1", "sinr2" -> coeff * sin(angle)
                    "cosr1", "cosr2" -> coeff * cos(angle)
                    else -> coeff * 0.5
                }
            }
            return sum
        }

        private fun parseEaseName(name: String?): EaseType = when (name) {
            "inSine" -> EaseType.IN_SINE
            "outSine" -> EaseType.OUT_SINE
            "inOutSine" -> EaseType.IN_OUT_SINE
            "inQuad" -> EaseType.IN_QUAD
            "outQuad" -> EaseType.OUT_QUAD
            "inOutQuad" -> EaseType.IN_OUT_QUAD
            "inCubic" -> EaseType.IN_CUBIC
            "outCubic" -> EaseType.OUT_CUBIC
            "inOutCubic" -> EaseType.IN_OUT_CUBIC
            "inExpo" -> EaseType.IN_EXPO
            "outExpo" -> EaseType.OUT_EXPO
            else -> EaseType.OUT_QUAD
        }

        private fun parseHexColor(hex: String, idx: Int, outR: FloatArray, outG: FloatArray, outB: FloatArray) {
            val clean = hex.trim().removePrefix("#")
            val rgb = when (clean.length) {
                3 -> {
                    val r = clean[0].digitToIntOrNull(16) ?: 15
                    val g = clean[1].digitToIntOrNull(16) ?: 15
                    val b = clean[2].digitToIntOrNull(16) ?: 15
                    Triple(r / 15f, g / 15f, b / 15f)
                }
                6, 8 -> {
                    val v = clean.take(6).toIntOrNull(16) ?: 0xFFFFFF
                    Triple(((v shr 16) and 0xFF) / 255f, ((v shr 8) and 0xFF) / 255f, (v and 0xFF) / 255f)
                }
                else -> Triple(1f, 1f, 1f)
            }
            outR[idx] = rgb.first
            outG[idx] = rgb.second
            outB[idx] = rgb.third
        }
    }
}

/**
 * Zero-GC fixed-pool particle & lane-slot effect renderer supporting both Sonolus [ParticleDataJson]
 * and crisp built-in vector fallback bursts.
 */
class ParticleSystemRenderer(
    private val uvTable: SpriteAtlasUvTable? = null,
    particleData: ParticleDataJson? = null,
    val maxParticles: Int = DEFAULT_MAX_PARTICLES,
    val maxSlotEffects: Int = DEFAULT_MAX_SLOT_EFFECTS,
) {
    // Compiled Sonolus effects by semantic role
    private val tapCircularEffect: CompiledParticleEffect?
    private val critCircularEffect: CompiledParticleEffect?
    private val flickCircularEffect: CompiledParticleEffect?

    // Fixed-pool active particles (SoA primitive arrays for Zero-GC & cache locality)
    private val pActive = BooleanArray(maxParticles)
    private val pSpriteId = IntArray(maxParticles)
    private val pOriginX = FloatArray(maxParticles)
    private val pOriginY = FloatArray(maxParticles)
    private val pFromX = FloatArray(maxParticles); private val pToX = FloatArray(maxParticles)
    private val pFromY = FloatArray(maxParticles); private val pToY = FloatArray(maxParticles)
    private val pFromW = FloatArray(maxParticles); private val pToW = FloatArray(maxParticles)
    private val pFromH = FloatArray(maxParticles); private val pToH = FloatArray(maxParticles)
    private val pFromRot = FloatArray(maxParticles); private val pToRot = FloatArray(maxParticles)
    private val pFromA = FloatArray(maxParticles); private val pToA = FloatArray(maxParticles)
    private val pColorR = FloatArray(maxParticles)
    private val pColorG = FloatArray(maxParticles)
    private val pColorB = FloatArray(maxParticles)
    private val pEaseCode = IntArray(maxParticles)
    private val pAge = FloatArray(maxParticles)
    private val pDelay = FloatArray(maxParticles)
    private val pDuration = FloatArray(maxParticles)
    private var nextParticleCursor = 0

    // Fixed-pool lane slot flashes / tap highlights
    private val sActive = BooleanArray(maxSlotEffects)
    private val sLane = FloatArray(maxSlotEffects)
    private val sSize = FloatArray(maxSlotEffects)
    private val sAge = FloatArray(maxSlotEffects)
    private val sDuration = FloatArray(maxSlotEffects)
    private val sColorR = FloatArray(maxSlotEffects)
    private val sColorG = FloatArray(maxSlotEffects)
    private val sColorB = FloatArray(maxSlotEffects)
    private var nextSlotCursor = 0

    var activeParticleCount: Int = 0
        private set
    var activeSlotEffectCount: Int = 0
        private set

    // Preallocated scratch objects
    private val scratchVec = MutableVec2()
    private val scratchQuad = MutableQuad()

    init {
        val effectsByName = HashMap<String, CompiledParticleEffect>()
        if (particleData != null) {
            for (eff in particleData.effects) {
                effectsByName[eff.name] = CompiledParticleEffect.compile(eff)
            }
        }
        tapCircularEffect = effectsByName["#NOTE_CIRCULAR_TAP_CYAN"]
            ?: effectsByName["Sekai Note Circular Tap Cyan"]
            ?: effectsByName.values.firstOrNull()
        critCircularEffect = effectsByName["#NOTE_CIRCULAR_TAP_YELLOW"]
            ?: effectsByName["Sekai Critical Lane Circular"]
            ?: tapCircularEffect
        flickCircularEffect = effectsByName["#NOTE_CIRCULAR_ALTERNATIVE_RED"]
            ?: effectsByName["Sekai Note Circular Flick Red"]
            ?: tapCircularEffect
    }

    fun reset() {
        for (i in 0 until maxParticles) pActive[i] = false
        for (i in 0 until maxSlotEffects) sActive[i] = false
        nextParticleCursor = 0
        nextSlotCursor = 0
        activeParticleCount = 0
        activeSlotEffectCount = 0
    }

    /**
     * Drains events emitted by [com.mog30.pulselane.engine.world.GameWorld.step] and spawns
     * corresponding hit bursts and lane slot flashes. 100% Zero-GC.
     */
    fun consumeEvents(events: GameEventBuffer, layout: StageLayout) {
        for (i in 0 until events.count) {
            val ev = events.get(i)
            when (ev.type) {
                GameEventType.NOTE_JUDGED -> {
                    if (ev.judgment == Judgment.MISS || ev.judgment == Judgment.NONE) continue
                    layout.transformedVecAt(ev.lane, 1.0, scratchVec)
                    val isCrit = ev.isCritical
                    val isFlick = ev.kind.hasFlickInput || ev.kind.hasTraceFlickInput
                    val r: Float
                    val g: Float
                    val b: Float
                    when {
                        isCrit -> { r = 1.0f; g = 0.88f; b = 0.25f }
                        isFlick -> { r = 1.0f; g = 0.34f; b = 0.50f }
                        ev.kind.isHead || ev.kind.isTail || ev.kind.isTick -> { r = 0.32f; g = 0.96f; b = 0.58f }
                        else -> { r = 0.28f; g = 0.90f; b = 1.0f }
                    }

                    val compiled = when {
                        isCrit -> critCircularEffect
                        isFlick -> flickCircularEffect
                        else -> tapCircularEffect
                    }
                    if (compiled != null && uvTable != null) {
                        spawnCompiledEffect(compiled, scratchVec.x.toFloat(), scratchVec.y.toFloat(), layout.wScale.toFloat() * 1.8f)
                    } else {
                        spawnFallbackBurst(scratchVec.x.toFloat(), scratchVec.y.toFloat(), layout.wScale.toFloat(), r, g, b, isFlick)
                    }
                    spawnSlotEffect(ev.lane.toFloat(), ev.size.toFloat(), 0.22f, r, g, b)
                }
                GameEventType.EMPTY_LANE_HIT -> {
                    spawnSlotEffect(ev.lane.toFloat(), 0.5f, 0.16f, 0.72f, 0.86f, 1.0f)
                }
                else -> Unit
            }
        }
    }

    fun update(dt: Float) {
        val safeDt = dt.coerceAtLeast(0f)
        var pCount = 0
        for (i in 0 until maxParticles) {
            if (!pActive[i]) continue
            pAge[i] += safeDt
            if (pAge[i] >= pDelay[i] + pDuration[i]) {
                pActive[i] = false
            } else {
                pCount++
            }
        }
        activeParticleCount = pCount

        var sCount = 0
        for (i in 0 until maxSlotEffects) {
            if (!sActive[i]) continue
            sAge[i] += safeDt
            if (sAge[i] >= sDuration[i]) {
                sActive[i] = false
            } else {
                sCount++
            }
        }
        activeSlotEffectCount = sCount
    }

    fun emitSlotEffects(layout: StageLayout, writer: QuadVertexWriter) {
        for (i in 0 until maxSlotEffects) {
            if (!sActive[i]) continue
            val t = (sAge[i] / sDuration[i]).coerceIn(0f, 1f)
            val alpha = (1f - t) * (1f - t) * 0.45f
            val lane = sLane[i].toDouble()
            val half = sSize[i].toDouble()
            layout.perspectiveRect(
                l = lane - half,
                r = lane + half,
                topY = layout.laneT,
                bottomY = layout.laneB,
                travel = 1.0,
                out = scratchQuad,
            )
            writer.pushSolidQuad(scratchQuad, sColorR[i], sColorG[i], sColorB[i], alpha)
        }
    }

    fun emitParticles(writer: QuadVertexWriter) {
        val table = uvTable
        for (i in 0 until maxParticles) {
            if (!pActive[i]) continue
            val elapsed = pAge[i] - pDelay[i]
            if (elapsed < 0f) continue
            val u = (elapsed / pDuration[i]).toDouble().coerceIn(0.0, 1.0)
            val e = Easing.evaluate(EaseType.fromCode(pEaseCode[i]), u)

            val cx = pOriginX[i] + MathUtils.lerp(pFromX[i].toDouble(), pToX[i].toDouble(), e)
            val cy = pOriginY[i] + MathUtils.lerp(pFromY[i].toDouble(), pToY[i].toDouble(), e)
            val hw = MathUtils.lerp(pFromW[i].toDouble(), pToW[i].toDouble(), e) * 0.5
            val hh = MathUtils.lerp(pFromH[i].toDouble(), pToH[i].toDouble(), e) * 0.5
            val rot = MathUtils.lerp(pFromRot[i].toDouble(), pToRot[i].toDouble(), e)
            val alpha = MathUtils.lerp(pFromA[i].toDouble(), pToA[i].toDouble(), e).toFloat().coerceIn(0f, 1f)
            if (alpha <= 0.002f || hw <= 0.0 || hh <= 0.0) continue

            val cs = cos(rot)
            val sn = sin(rot)
            val xBl = cx + (-hw * cs - (-hh) * sn)
            val yBl = cy + (-hw * sn + (-hh) * cs)
            val xBr = cx + (hw * cs - (-hh) * sn)
            val yBr = cy + (hw * sn + (-hh) * cs)
            val xTl = cx + (-hw * cs - hh * sn)
            val yTl = cy + (-hw * sn + hh * cs)
            val xTr = cx + (hw * cs - hh * sn)
            val yTr = cy + (hw * sn + hh * cs)

            scratchQuad.set(xBl, yBl, xBr, yBr, xTl, yTl, xTr, yTr)

            val sid = pSpriteId[i]
            if (table != null && sid != SpriteAtlasUvTable.NO_SPRITE && sid < table.spriteCount) {
                writer.pushQuad(
                    quad = scratchQuad,
                    u0 = table.u0(sid),
                    v0 = table.v0(sid),
                    u1 = table.u1(sid),
                    v1 = table.v1(sid),
                    r = pColorR[i],
                    g = pColorG[i],
                    b = pColorB[i],
                    a = alpha,
                )
            } else {
                writer.pushSolidQuad(scratchQuad, pColorR[i], pColorG[i], pColorB[i], alpha)
            }
        }
    }

    private fun spawnCompiledEffect(effect: CompiledParticleEffect, originX: Float, originY: Float, scale: Float) {
        for (k in 0 until effect.count) {
            val slot = allocParticleSlot()
            pActive[slot] = true
            pSpriteId[slot] = effect.spriteIds[k]
            pOriginX[slot] = originX
            pOriginY[slot] = originY
            pFromX[slot] = effect.fromX[k] * scale
            pToX[slot] = effect.toX[k] * scale
            pFromY[slot] = effect.fromY[k] * scale
            pToY[slot] = effect.toY[k] * scale
            pFromW[slot] = effect.fromW[k] * scale
            pToW[slot] = effect.toW[k] * scale
            pFromH[slot] = effect.fromH[k] * scale
            pToH[slot] = effect.toH[k] * scale
            pFromRot[slot] = effect.fromR[k]
            pToRot[slot] = effect.toR[k]
            pFromA[slot] = effect.fromA[k]
            pToA[slot] = effect.toA[k]
            pColorR[slot] = effect.colorsR[k]
            pColorG[slot] = effect.colorsG[k]
            pColorB[slot] = effect.colorsB[k]
            pEaseCode[slot] = effect.easeCodes[k]
            pDelay[slot] = effect.starts[k] * 0.35f
            pDuration[slot] = effect.durations[k] * 0.35f
            pAge[slot] = 0f
        }
    }

    private fun spawnFallbackBurst(
        originX: Float,
        originY: Float,
        wScale: Float,
        r: Float,
        g: Float,
        b: Float,
        isFlick: Boolean,
    ) {
        // Central expanding diamond ring
        val core = allocParticleSlot()
        pActive[core] = true
        pSpriteId[core] = SpriteAtlasUvTable.NO_SPRITE
        pOriginX[core] = originX
        pOriginY[core] = originY
        pFromX[core] = 0f; pToX[core] = 0f
        pFromY[core] = 0f; pToY[core] = if (isFlick) wScale * 1.4f else 0f
        pFromW[core] = wScale * 0.9f; pToW[core] = wScale * 2.4f
        pFromH[core] = wScale * 0.9f; pToH[core] = wScale * 2.4f
        pFromRot[core] = (PI * 0.25).toFloat(); pToRot[core] = (PI * 0.5).toFloat()
        pFromA[core] = 0.85f; pToA[core] = 0f
        pColorR[core] = r; pColorG[core] = g; pColorB[core] = b
        pEaseCode[core] = EaseType.OUT_QUAD.code
        pDelay[core] = 0f
        pDuration[core] = 0.26f
        pAge[core] = 0f

        // 6 radial sparks
        for (k in 0 until 6) {
            val angle = k * (PI / 3.0) + if (isFlick) PI / 6.0 else 0.0
            val dist = wScale * (if (isFlick) 2.2f else 1.7f)
            val s = allocParticleSlot()
            pActive[s] = true
            pSpriteId[s] = SpriteAtlasUvTable.NO_SPRITE
            pOriginX[s] = originX
            pOriginY[s] = originY
            pFromX[s] = 0f; pToX[s] = (cos(angle) * dist).toFloat()
            pFromY[s] = 0f; pToY[s] = (sin(angle) * dist).toFloat()
            pFromW[s] = wScale * 0.32f; pToW[s] = wScale * 0.06f
            pFromH[s] = wScale * 0.32f; pToH[s] = wScale * 0.06f
            pFromRot[s] = angle.toFloat(); pToRot[s] = (angle + 1.2).toFloat()
            pFromA[s] = 0.95f; pToA[s] = 0f
            pColorR[s] = r; pColorG[s] = g; pColorB[s] = b
            pEaseCode[s] = EaseType.OUT_CUBIC.code
            pDelay[s] = 0f
            pDuration[s] = 0.30f
            pAge[s] = 0f
        }
    }

    private fun spawnSlotEffect(lane: Float, size: Float, duration: Float, r: Float, g: Float, b: Float) {
        val idx = nextSlotCursor
        nextSlotCursor = (nextSlotCursor + 1) % maxSlotEffects
        sActive[idx] = true
        sLane[idx] = lane
        sSize[idx] = size
        sAge[idx] = 0f
        sDuration[idx] = duration
        sColorR[idx] = r
        sColorG[idx] = g
        sColorB[idx] = b
    }

    private fun allocParticleSlot(): Int {
        val idx = nextParticleCursor
        nextParticleCursor = (nextParticleCursor + 1) % maxParticles
        return idx
    }

    companion object {
        const val DEFAULT_MAX_PARTICLES = 512
        const val DEFAULT_MAX_SLOT_EFFECTS = 64
    }
}
