package com.mog30.pulselane.renderer.gl

import com.mog30.pulselane.core.model.sonolus.BackgroundConfigurationJson
import com.mog30.pulselane.core.model.sonolus.BackgroundDataJson
import com.mog30.pulselane.core.model.sonolus.BackgroundFit
import com.mog30.pulselane.engine.layout.MutableQuad
import com.mog30.pulselane.engine.layout.StageLayout
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-JVM Zero-GC renderer for Sonolus backgrounds (`BackgroundDataJson` + `BackgroundConfigurationJson`).
 *
 * Computes exact `WIDTH` / `HEIGHT` / `CONTAIN` / `COVER` aspect-ratio quads, applies camera
 * rotation with cover-safe scaling, and emits an optional dim/mask scrim so notes stay legible.
 */
class BackgroundRenderer(
    val data: BackgroundDataJson = BackgroundDataJson(),
    val config: BackgroundConfigurationJson = BackgroundConfigurationJson(),
    val dimAlpha: Float = DEFAULT_DIM_ALPHA,
    val hasTexture: Boolean = false,
) {
    private val bgColorR: Float
    private val bgColorG: Float
    private val bgColorB: Float
    private val bgColorA: Float

    private val maskColorR: Float
    private val maskColorG: Float
    private val maskColorB: Float
    private val maskColorA: Float

    private val scratchQuad = MutableQuad()

    init {
        val bg = parseRgbaHex(data.color, defaultAlpha = 1f)
        bgColorR = bg[0]; bgColorG = bg[1]; bgColorB = bg[2]; bgColorA = bg[3]

        val mask = parseRgbaHex(config.mask, defaultAlpha = 0f)
        maskColorR = mask[0]; maskColorG = mask[1]; maskColorB = mask[2]; maskColorA = mask[3]
    }

    /**
     * Emits the background quad (textured if [hasTexture] else solid [BackgroundDataJson.color])
     * followed by the mask/dim scrim quad into [writer]. Strict Zero-GC.
     */
    fun emitBackground(
        screenAspectRatio: Double,
        layout: StageLayout,
        writer: QuadVertexWriter,
    ) {
        val aspect = max(screenAspectRatio, 0.1)
        computeFittedQuad(aspect, data.aspectRatio, data.fit, scratchQuad)

        // Apply camera rotation with diagonal scale boost when rotated so corners never show black gaps
        val rot = -layout.rotate
        if (rot != 0.0) {
            val diagScale = sqrt(aspect * aspect + 1.0) / min(aspect, 1.0)
            val cs = cos(rot) * diagScale
            val sn = sin(rot) * diagScale
            scratchQuad.bl.rotateInPlace(cs, sn)
            scratchQuad.br.rotateInPlace(cs, sn)
            scratchQuad.tl.rotateInPlace(cs, sn)
            scratchQuad.tr.rotateInPlace(cs, sn)
        }

        if (hasTexture) {
            writer.pushQuad(scratchQuad, 0f, 0f, 1f, 1f, 1f, 1f, 1f, 1f)
        } else {
            writer.pushSolidQuad(scratchQuad, bgColorR, bgColorG, bgColorB, bgColorA)
        }

        // Full-screen mask + dim scrim
        val effectiveDim = dimAlpha.coerceIn(0f, 1f)
        if (maskColorA > 0.001f || effectiveDim > 0.001f) {
            scratchQuad.set(
                blX = -aspect, blY = -1.0,
                brX = aspect, brY = -1.0,
                tlX = -aspect, tlY = 1.0,
                trX = aspect, trY = 1.0,
            )
            if (maskColorA > 0.001f) {
                writer.pushSolidQuad(scratchQuad, maskColorR, maskColorG, maskColorB, maskColorA)
            }
            if (effectiveDim > 0.001f) {
                writer.pushSolidQuad(scratchQuad, 0.02f, 0.03f, 0.06f, effectiveDim)
            }
        }
    }

    companion object {
        const val DEFAULT_DIM_ALPHA: Float = 0.55f

        fun computeFittedQuad(
            screenAspectRatio: Double,
            bgAspectRatio: Double,
            fit: BackgroundFit,
            out: MutableQuad,
        ): MutableQuad {
            val screenA = max(screenAspectRatio, 0.1)
            val bgA = max(bgAspectRatio, 0.1)
            val halfW: Double
            val halfH: Double
            when (fit) {
                BackgroundFit.HEIGHT -> {
                    halfH = 1.0
                    halfW = bgA
                }
                BackgroundFit.WIDTH -> {
                    halfW = screenA
                    halfH = screenA / bgA
                }
                BackgroundFit.CONTAIN -> {
                    if (bgA > screenA) {
                        halfW = screenA
                        halfH = screenA / bgA
                    } else {
                        halfH = 1.0
                        halfW = bgA
                    }
                }
                BackgroundFit.COVER -> {
                    if (bgA > screenA) {
                        halfH = 1.0
                        halfW = bgA
                    } else {
                        halfW = screenA
                        halfH = screenA / bgA
                    }
                }
            }
            return out.set(
                blX = -halfW, blY = -halfH,
                brX = halfW, brY = -halfH,
                tlX = -halfW, tlY = halfH,
                trX = halfW, trY = halfH,
            )
        }

        /**
         * Parses `#rgb`, `#rgba`, `#rrggbb`, or `#rrggbbaa` into normalized `[r, g, b, a]`.
         */
        fun parseRgbaHex(hex: String, defaultAlpha: Float = 1f): FloatArray {
            val clean = hex.trim().removePrefix("#")
            return when (clean.length) {
                3 -> floatArrayOf(
                    (clean[0].digitToIntOrNull(16) ?: 0) / 15f,
                    (clean[1].digitToIntOrNull(16) ?: 0) / 15f,
                    (clean[2].digitToIntOrNull(16) ?: 0) / 15f,
                    defaultAlpha,
                )
                4 -> floatArrayOf(
                    (clean[0].digitToIntOrNull(16) ?: 0) / 15f,
                    (clean[1].digitToIntOrNull(16) ?: 0) / 15f,
                    (clean[2].digitToIntOrNull(16) ?: 0) / 15f,
                    (clean[3].digitToIntOrNull(16) ?: 15) / 15f,
                )
                6 -> {
                    val v = clean.toIntOrNull(16) ?: 0
                    floatArrayOf(
                        ((v shr 16) and 0xFF) / 255f,
                        ((v shr 8) and 0xFF) / 255f,
                        (v and 0xFF) / 255f,
                        defaultAlpha,
                    )
                }
                8 -> {
                    val v = clean.toLongOrNull(16) ?: 0L
                    floatArrayOf(
                        ((v shr 24) and 0xFF) / 255f,
                        ((v shr 16) and 0xFF) / 255f,
                        ((v shr 8) and 0xFF) / 255f,
                        (v and 0xFF) / 255f,
                    )
                }
                else -> floatArrayOf(0f, 0f, 0f, defaultAlpha)
            }
        }
    }
}
