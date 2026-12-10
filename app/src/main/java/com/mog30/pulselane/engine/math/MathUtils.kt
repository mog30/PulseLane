package com.mog30.pulselane.engine.math

import kotlin.math.abs
import kotlin.math.pow

object MathUtils {

    fun clamp(value: Double, min: Double, max: Double): Double = when {
        value < min -> min
        value > max -> max
        else -> value
    }

    fun lerp(a: Double, b: Double, t: Double): Double = a + (b - a) * t

    fun unlerp(a: Double, b: Double, x: Double): Double = (x - a) / (b - a)

    fun unlerpClamped(a: Double, b: Double, x: Double): Double =
        clamp(unlerp(a, b, x), 0.0, 1.0)

    fun remap(a: Double, b: Double, c: Double, d: Double, x: Double): Double =
        lerp(c, d, unlerp(a, b, x))

    fun remapClamped(a: Double, b: Double, c: Double, d: Double, x: Double): Double =
        lerp(c, d, unlerpClamped(a, b, x))

    fun safeUnlerp(a: Double, b: Double, x: Double, fallback: Double = 0.5): Double {
        if (abs(a - b) < 1e-6) return fallback
        return unlerp(a, b, x)
    }

    fun safeUnlerpClamped(a: Double, b: Double, x: Double, fallback: Double = 0.5): Double {
        if (abs(a - b) < 1e-6) return fallback
        return unlerpClamped(a, b, x)
    }

    /**
     * Exact Next SEKAI note speed -> preempt time (seconds) curve from `sekai/lib/layout.py`.
     * `speed` is in `[1.0, 12.0]` (e.g. 12.0 -> 0.35s, 1.0 -> 4.0s).
     */
    fun preemptTime(
        noteSpeed: Double,
        approachStart: Double = 0.0,
        compensateFixedCover: Boolean = false,
    ): Double {
        val clampedSpeed = clamp(noteSpeed, 1.0, 12.0)
        val raw = lerp(0.35, 4.0, unlerp(12.0, 1.0, clampedSpeed).pow(1.31))
        return if (compensateFixedCover) raw * (1.0 - approachStart) else raw
    }
}
