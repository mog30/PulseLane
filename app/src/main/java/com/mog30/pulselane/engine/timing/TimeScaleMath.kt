package com.mog30.pulselane.engine.timing

import com.mog30.pulselane.engine.math.EaseFamily
import com.mog30.pulselane.engine.math.EaseMode
import com.mog30.pulselane.engine.math.EaseType
import com.mog30.pulselane.engine.math.Easing
import com.mog30.pulselane.engine.math.MathUtils
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.truncate

/**
 * Scaled time split into whole seconds and a signed fraction, preserving precision
 * when taking small differences at large magnitudes.
 *
 * Exact port of `TimePosition` in `sekai/lib/timescale_math.py`.
 */
data class TimePosition(
    val whole: Double,
    val fraction: Double,
) {
    fun add(value: Double): TimePosition {
        val w = truncate(value)
        val remainder = fraction + (value - w)
        val carry = truncate(remainder)
        return TimePosition(whole + w + carry, remainder - carry)
    }

    fun difference(other: TimePosition): Double =
        (whole - other.whole) + (fraction - other.fraction)

    fun toDouble(): Double = whole + fraction

    companion object {
        val ZERO = TimePosition(0.0, 0.0)

        fun of(value: Double): TimePosition {
            val w = truncate(value)
            return TimePosition(w, value - w)
        }
    }
}

/**
 * Mutable, Zero-GC counterpart to [TimePosition] for hot-path engine updates.
 */
class MutableTimePosition(
    var whole: Double = 0.0,
    var fraction: Double = 0.0,
) {
    fun set(value: Double) {
        val w = truncate(value)
        whole = w
        fraction = value - w
    }

    fun set(whole: Double, fraction: Double) {
        this.whole = whole
        this.fraction = fraction
    }

    fun setFrom(other: MutableTimePosition) {
        this.whole = other.whole
        this.fraction = other.fraction
    }

    fun addInPlace(value: Double) {
        val w = truncate(value)
        val remainder = fraction + (value - w)
        val carry = truncate(remainder)
        whole = whole + w + carry
        fraction = remainder - carry
    }

    fun difference(otherWhole: Double, otherFraction: Double): Double =
        (whole - otherWhole) + (fraction - otherFraction)

    fun difference(other: MutableTimePosition): Double =
        (whole - other.whole) + (fraction - other.fraction)

    fun toImmutable(): TimePosition = TimePosition(whole, fraction)
}

/**
 * Analytical & Simpson quadrature math for eased time-scale speed curves.
 *
 * Exact Zero-GC port of `Sources/sonolus-next-sekai-engine/sekai/lib/timescale_math.py`.
 */
object TimeScaleMath {

    private const val SIMPSON_W0 = 1.0 / 6.0
    private const val SIMPSON_W1 = 4.0 / 6.0
    private const val SIMPSON_W2 = 1.0 / 6.0

    const val QUADRATURE_WIDTH: Double = 1.0 / 64.0 // 2^-6
    private const val EXP_NEG_10: Double = 1.0 / 1024.0 // 2^-10
    private val TEN_LN_2: Double = 10.0 * ln(2.0)

    private fun circQuadratureError(width: Double): Double {
        val gap = sqrt(width - width * width * 0.25) - sqrt(2.0 * width - width * width) * 0.5
        return width * gap * (2.0 / 3.0)
    }

    private val CIRC_QUADRATURE_ERROR: Double = circQuadratureError(QUADRATURE_WIDTH)
    private val CIRC_COMBINED_QUADRATURE_ERROR: Double = circQuadratureError(2.0 * QUADRATURE_WIDTH) * 0.5

    private val INTEGRAL_TOTALS: DoubleArray = doubleArrayOf(
        1.0 / 3.0, // QUAD
        1.0 - 2.0 / PI, // SINE
        1.0 / 4.0, // CUBIC
        1.0 / 5.0, // QUART
        1.0 / 6.0, // QUINT
        (1.0 - EXP_NEG_10) / TEN_LN_2, // EXPO
        1.0 - PI / 4.0, // CIRC
        0.0, // BACK
        0.0, // ELASTIC
        0.0, // STEP
    )

    private val INTEGRATION_ERROR_COEFFICIENTS: DoubleArray = DoubleArray(EaseType.entries.size) { code ->
        computeIntegrationErrorCoefficient(EaseType.fromCode(code))
    }

    private fun computeIntegrationErrorCoefficient(ease: EaseType): Double {
        if (ease.code <= EaseType.OUT_IN_QUAD.code || ease.isStep) {
            return 0.0
        }
        val family = ease.family
        val combined = ease.mode.code >= EaseMode.IN_OUT.code
        if (family == EaseFamily.CIRC) {
            return if (combined) CIRC_COMBINED_QUADRATURE_ERROR else CIRC_QUADRATURE_ERROR
        }
        val derivative = when (family) {
            EaseFamily.SINE -> (PI * 0.5).pow(4.0)
            EaseFamily.QUART -> 24.0
            EaseFamily.QUINT -> 120.0
            EaseFamily.EXPO -> TEN_LN_2.pow(4.0)
            else -> 0.0
        }
        var error = derivative * QUADRATURE_WIDTH.pow(5.0) / 2880.0 * (if (combined) 16.0 else 1.0)
        if (family == EaseFamily.EXPO) {
            error += QUADRATURE_WIDTH * EXP_NEG_10 / 3.0 * (if (combined) 2.0 else 1.0)
        }
        return error
    }

    fun integrationErrorBound(v0: Double, v1: Double, ease: EaseType, span: Double): Double =
        abs(v1 - v0) * span * INTEGRATION_ERROR_COEFFICIENTS[ease.code]

    fun inIntegral(family: EaseFamily, y: Double): Double = when (family) {
        EaseFamily.QUAD -> (y * y * y) / 3.0
        EaseFamily.SINE -> y - sin(y * PI * 0.5) * (2.0 / PI)
        EaseFamily.CUBIC -> {
            val y2 = y * y
            (y2 * y2) / 4.0
        }
        EaseFamily.QUART -> {
            val y2 = y * y
            (y2 * y2 * y) / 5.0
        }
        EaseFamily.QUINT -> {
            val y2 = y * y
            (y2 * y2 * y2) / 6.0
        }
        EaseFamily.EXPO -> (2.0.pow(10.0 * y - 10.0) - EXP_NEG_10) / TEN_LN_2
        EaseFamily.CIRC -> {
            val clampedY = MathUtils.clamp(y, -1.0, 1.0)
            val rad = sqrt(max(0.0, 1.0 - clampedY * clampedY))
            clampedY - (clampedY * rad + asin(clampedY)) * 0.5
        }
        else -> 0.0
    }

    fun inIntegralTotal(family: EaseFamily): Double = INTEGRAL_TOTALS[family.code]

    fun easeIntegral(ease: EaseType, rawU: Double): Double {
        val extra = max(0.0, rawU - 1.0)
        val u = MathUtils.clamp(rawU, 0.0, 1.0)
        if (ease == EaseType.LINEAR) {
            return u * u * 0.5 + extra
        }
        if (ease == EaseType.NONE) {
            return extra
        }
        val family = ease.family
        val mode = ease.mode
        val base: Double
        val scale: Double
        val y: Double
        when (mode) {
            EaseMode.IN -> {
                base = 0.0
                scale = 1.0
                y = u
            }
            EaseMode.OUT -> {
                base = u - inIntegralTotal(family)
                scale = 1.0
                y = 1.0 - u
            }
            EaseMode.IN_OUT -> {
                if (u <= 0.5) {
                    base = 0.0
                    scale = 0.25
                    y = 2.0 * u
                } else {
                    base = u - 0.5
                    scale = 0.25
                    y = 2.0 - 2.0 * u
                }
            }
            EaseMode.OUT_IN -> {
                if (u <= 0.5) {
                    base = u * 0.5 - inIntegralTotal(family) * 0.25
                    scale = 0.25
                    y = 1.0 - 2.0 * u
                } else {
                    base = 0.25 - inIntegralTotal(family) * 0.25 + (u - 0.5) * 0.5
                    scale = 0.25
                    y = 2.0 * u - 1.0
                }
            }
        }
        return base + scale * inIntegral(family, y) + extra
    }

    fun speedAt(
        v0: Double,
        v1: Double,
        ease: EaseType,
        start: Double,
        end: Double,
        t: Double,
    ): Double {
        if (ease.isInStep || t <= start) return v0
        if (t >= end) return v1
        var a = v0
        var b = v1
        var activeEase = ease
        var u = (t - start) / (end - start)
        if (b < a && u != 0.5) {
            val tmp = a
            a = b
            b = tmp
            activeEase = activeEase.complement()
            u = (end - t) / (end - start)
        }
        return a + (b - a) * Easing.evaluate(activeEase, u)
    }

    private fun quadraticEase(ease: EaseType, u: Double): Double = when (ease) {
        EaseType.LINEAR -> u
        EaseType.IN_QUAD -> u * u
        EaseType.OUT_QUAD -> 1.0 - (1.0 - u) * (1.0 - u)
        EaseType.IN_OUT_QUAD -> Easing.evaluate(EaseType.IN_OUT_QUAD, u)
        else -> Easing.evaluate(EaseType.OUT_IN_QUAD, u)
    }

    private fun quadraticPiece(
        v0: Double,
        v1: Double,
        ease: EaseType,
        span: Double,
        left: Double,
        right: Double,
        width: Double,
    ): Double {
        var a = v0
        var b = v1
        var activeEase = ease
        var l = left
        var r = right
        if (b < a) {
            val tmp = a
            a = b
            b = tmp
            activeEase = activeEase.complement()
            val newL = span - r
            r = span - l
            l = newL
        }
        val first = l / span
        val middle = first + (width / span) * 0.5
        val last = r / span
        val averageEase =
            (quadraticEase(activeEase, first) + 4.0 * quadraticEase(activeEase, middle) + quadraticEase(activeEase, last)) / 6.0
        return width * (a + (b - a) * averageEase)
    }

    private fun easedPiece(
        v0: Double,
        v1: Double,
        ease: EaseType,
        span: Double,
        left: Double,
        right: Double,
        width: Double,
    ): Double {
        var a = v0
        var b = v1
        var activeEase = ease
        var l = left
        var r = right
        if (b < a) {
            val tmp = a
            a = b
            b = tmp
            activeEase = activeEase.complement()
            val newL = span - r
            r = span - l
            l = newL
        }
        val first = l / span
        val last = r / span
        val average: Double = if (
            activeEase.code <= EaseType.OUT_IN_QUAD.code ||
            activeEase.code in EaseType.IN_CUBIC.code..EaseType.OUT_IN_CUBIC.code ||
            width <= span * QUADRATURE_WIDTH
        ) {
            val half = (last - first) * 0.5
            SIMPSON_W0 * Easing.evaluate(activeEase, first) +
                SIMPSON_W1 * Easing.evaluate(activeEase, first + half) +
                SIMPSON_W2 * Easing.evaluate(activeEase, last)
        } else {
            (easeIntegral(activeEase, last) - easeIntegral(activeEase, first)) * (span / width)
        }
        return width * (a + (b - a) * average)
    }

    fun integrateTimes(
        v0: Double,
        v1: Double,
        ease: EaseType,
        start: Double,
        end: Double,
        left: Double,
        right: Double,
    ): Double {
        if (ease == EaseType.NONE || ease.code !in EaseType.LINEAR.code..EaseType.OUT_IN_QUAD.code) {
            return integrateEasedTimes(v0, v1, ease, start, end, left, right)
        }
        if (start == end || left == right) return 0.0
        var l = left
        var r = right
        var orientation = 1.0
        if (l > r) {
            val tmp = l
            l = r
            r = tmp
            orientation = -1.0
        }
        val span = end - start
        val lo = l - start
        val hi = r - start
        val midpoint = span * 0.5
        if ((ease == EaseType.IN_OUT_QUAD || ease == EaseType.OUT_IN_QUAD) && lo < midpoint && midpoint < hi) {
            val first = quadraticPiece(v0, v1, ease, span, lo, midpoint, midpoint - lo)
            val last = quadraticPiece(v0, v1, ease, span, midpoint, hi, hi - midpoint)
            return orientation * (first + last)
        }
        return orientation * quadraticPiece(v0, v1, ease, span, lo, hi, hi - lo)
    }

    fun integrateEasedTimes(
        v0: Double,
        v1: Double,
        ease: EaseType,
        start: Double,
        end: Double,
        left: Double,
        right: Double,
    ): Double {
        if (start == end || left == right) return 0.0
        var l = left
        var r = right
        var orientation = 1.0
        if (l > r) {
            val tmp = l
            l = r
            r = tmp
            orientation = -1.0
        }
        val width = r - l
        val span = end - start
        val lo = l - start
        val hi = r - start
        val midpoint = span * 0.5
        if (ease.isStep) {
            return when (ease) {
                EaseType.OUT_STEP -> orientation * width * v1
                EaseType.OUT_IN_STEP -> orientation * width * (v0 + v1) * 0.5
                EaseType.IN_OUT_STEP -> {
                    val before = max(0.0, min(hi, midpoint) - lo)
                    orientation * (before * v0 + (width - before) * v1)
                }
                else -> orientation * width * v0
            }
        }
        val split = ease != EaseType.LINEAR && ease.mode.code >= EaseMode.IN_OUT.code && lo < midpoint && midpoint < hi
        if (split) {
            val first = easedPiece(v0, v1, ease, span, lo, midpoint, midpoint - lo)
            val second = easedPiece(v0, v1, ease, span, midpoint, hi, hi - midpoint)
            return orientation * (first + second)
        }
        return orientation * easedPiece(v0, v1, ease, span, lo, hi, hi - lo)
    }
}
