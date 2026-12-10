package com.mog30.pulselane.engine.math

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

enum class EaseFamily(val code: Int) {
    QUAD(0),
    SINE(1),
    CUBIC(2),
    QUART(3),
    QUINT(4),
    EXPO(5),
    CIRC(6),
    BACK(7),
    ELASTIC(8),
    STEP(9),
}

enum class EaseMode(val code: Int) {
    IN(0),
    OUT(1),
    IN_OUT(2),
    OUT_IN(3),
}

/**
 * All 42 Next SEKAI easing types (`0..41`), exact port of `sekai/lib/ease.py`.
 */
enum class EaseType(val code: Int) {
    NONE(0),
    LINEAR(1),
    IN_QUAD(2),
    OUT_QUAD(3),
    IN_OUT_QUAD(4),
    OUT_IN_QUAD(5),
    IN_SINE(6),
    OUT_SINE(7),
    IN_OUT_SINE(8),
    OUT_IN_SINE(9),
    IN_CUBIC(10),
    OUT_CUBIC(11),
    IN_OUT_CUBIC(12),
    OUT_IN_CUBIC(13),
    IN_QUART(14),
    OUT_QUART(15),
    IN_OUT_QUART(16),
    OUT_IN_QUART(17),
    IN_QUINT(18),
    OUT_QUINT(19),
    IN_OUT_QUINT(20),
    OUT_IN_QUINT(21),
    IN_EXPO(22),
    OUT_EXPO(23),
    IN_OUT_EXPO(24),
    OUT_IN_EXPO(25),
    IN_CIRC(26),
    OUT_CIRC(27),
    IN_OUT_CIRC(28),
    OUT_IN_CIRC(29),
    IN_BACK(30),
    OUT_BACK(31),
    IN_OUT_BACK(32),
    OUT_IN_BACK(33),
    IN_ELASTIC(34),
    OUT_ELASTIC(35),
    IN_OUT_ELASTIC(36),
    OUT_IN_ELASTIC(37),
    IN_STEP(38),
    OUT_STEP(39),
    IN_OUT_STEP(40),
    OUT_IN_STEP(41);

    val family: EaseFamily
        get() = EaseFamily.entries[(code - IN_QUAD.code) / 4]

    val mode: EaseMode
        get() = EaseMode.entries[(code - IN_QUAD.code) % 4]

    val isCurved: Boolean
        get() = code in IN_QUAD.code..OUT_IN_ELASTIC.code

    val isStep: Boolean
        get() = this == NONE || code >= IN_STEP.code

    val isInStep: Boolean
        get() = this == NONE || this == IN_STEP

    fun overshoot(): Double = when {
        code in IN_ELASTIC.code..OUT_IN_ELASTIC.code -> 0.374
        code in IN_BACK.code..OUT_IN_BACK.code -> 0.101
        else -> 0.0
    }

    fun complement(): EaseType {
        if (this == NONE) return OUT_STEP
        if (code >= IN_QUAD.code) {
            return when (mode) {
                EaseMode.IN -> fromCode(code + 1)
                EaseMode.OUT -> fromCode(code - 1)
                else -> this
            }
        }
        return this
    }

    companion object {
        private val BY_CODE: Array<EaseType> = entries.toTypedArray()

        fun fromCode(code: Int): EaseType =
            if (code in BY_CODE.indices) BY_CODE[code] else NONE
    }
}

object Easing {

    private const val BACK_C1 = 1.70158
    private const val BACK_C2 = BACK_C1 * 1.525
    private const val BACK_C3 = BACK_C1 + 1.0
    private const val ELASTIC_C4 = (2.0 * PI) / 3.0
    private const val ELASTIC_C5 = (2.0 * PI) / 4.5
    private const val STEP_TOLERANCE_EPS = 1.0 / (1L shl 21) // 2^-21

    fun inOutStepJumpTime(tA: Double, tB: Double): Double = (tA + tB) * 0.5

    fun inOutStepProgress(
        t: Double,
        tA: Double,
        tB: Double,
        rightLimit: Boolean,
        exact: Boolean = false,
    ): Double {
        val jumpTime = inOutStepJumpTime(tA, tB)
        val tolerance = if (exact) {
            0.0
        } else {
            min(max(1.0, abs(jumpTime)) * STEP_TOLERANCE_EPS, (tB - tA) / 8.0)
        }
        return if (rightLimit) {
            if (t >= jumpTime - tolerance) 1.0 else 0.0
        } else {
            if (t > jumpTime + tolerance) 1.0 else 0.0
        }
    }

    fun eventProgress(
        easeType: EaseType,
        t: Double,
        tA: Double,
        tB: Double,
        rightLimit: Boolean,
        exact: Boolean = false,
    ): Double {
        if (easeType == EaseType.IN_OUT_STEP) {
            return inOutStepProgress(t, tA, tB, rightLimit, exact)
        }
        return evaluate(easeType, (t - tA) / (tB - tA))
    }

    fun evaluate(easeType: EaseType, rawX: Double): Double {
        if (easeType.isStep) {
            if (rawX < 0.0) return 0.0
            if (rawX > 1.0) return 1.0
            return when (easeType) {
                EaseType.OUT_STEP -> 1.0
                EaseType.IN_OUT_STEP -> if (rawX < 0.5) 0.0 else 1.0
                EaseType.OUT_IN_STEP -> 0.5
                else -> 0.0
            }
        }
        val x = MathUtils.clamp(rawX, 0.0, 1.0)
        return when (easeType) {
            EaseType.LINEAR -> x

            EaseType.IN_QUAD -> x * x
            EaseType.OUT_QUAD -> 1.0 - (1.0 - x) * (1.0 - x)
            EaseType.IN_OUT_QUAD -> inOut(x, ::inQuad, ::outQuad)
            EaseType.OUT_IN_QUAD -> outIn(x, ::outQuad, ::inQuad)

            EaseType.IN_SINE -> inSine(x)
            EaseType.OUT_SINE -> outSine(x)
            EaseType.IN_OUT_SINE -> -(cos(PI * x) - 1.0) * 0.5
            EaseType.OUT_IN_SINE -> outIn(x, ::outSine, ::inSine)

            EaseType.IN_CUBIC -> inCubic(x)
            EaseType.OUT_CUBIC -> outCubic(x)
            EaseType.IN_OUT_CUBIC -> inOut(x, ::inCubic, ::outCubic)
            EaseType.OUT_IN_CUBIC -> outIn(x, ::outCubic, ::inCubic)

            EaseType.IN_QUART -> inQuart(x)
            EaseType.OUT_QUART -> outQuart(x)
            EaseType.IN_OUT_QUART -> inOut(x, ::inQuart, ::outQuart)
            EaseType.OUT_IN_QUART -> outIn(x, ::outQuart, ::inQuart)

            EaseType.IN_QUINT -> inQuint(x)
            EaseType.OUT_QUINT -> outQuint(x)
            EaseType.IN_OUT_QUINT -> inOut(x, ::inQuint, ::outQuint)
            EaseType.OUT_IN_QUINT -> outIn(x, ::outQuint, ::inQuint)

            EaseType.IN_EXPO -> inExpo(x)
            EaseType.OUT_EXPO -> outExpo(x)
            EaseType.IN_OUT_EXPO -> inOut(x, ::inExpo, ::outExpo)
            EaseType.OUT_IN_EXPO -> outIn(x, ::outExpo, ::inExpo)

            EaseType.IN_CIRC -> inCirc(x)
            EaseType.OUT_CIRC -> outCirc(x)
            EaseType.IN_OUT_CIRC -> inOut(x, ::inCirc, ::outCirc)
            EaseType.OUT_IN_CIRC -> outIn(x, ::outCirc, ::inCirc)

            EaseType.IN_BACK -> inBack(x)
            EaseType.OUT_BACK -> outBack(x)
            EaseType.IN_OUT_BACK -> inOutBack(x)
            EaseType.OUT_IN_BACK -> outIn(x, ::outBack, ::inBack)

            EaseType.IN_ELASTIC -> inElastic(x)
            EaseType.OUT_ELASTIC -> outElastic(x)
            EaseType.IN_OUT_ELASTIC -> inOutElastic(x)
            EaseType.OUT_IN_ELASTIC -> outIn(x, ::outElastic, ::inElastic)

            else -> 0.0
        }
    }

    private inline fun inOut(x: Double, fIn: (Double) -> Double, fOut: (Double) -> Double): Double =
        if (x < 0.5) fIn(2.0 * x) * 0.5 else 0.5 + fOut(2.0 * x - 1.0) * 0.5

    private inline fun outIn(x: Double, fOut: (Double) -> Double, fIn: (Double) -> Double): Double =
        if (x < 0.5) fOut(2.0 * x) * 0.5 else 0.5 + fIn(2.0 * x - 1.0) * 0.5

    private fun inQuad(x: Double): Double = x * x
    private fun outQuad(x: Double): Double = 1.0 - (1.0 - x) * (1.0 - x)

    private fun inSine(x: Double): Double = 1.0 - cos((x * PI) * 0.5)
    private fun outSine(x: Double): Double = sin((x * PI) * 0.5)

    private fun inCubic(x: Double): Double = x * x * x
    private fun outCubic(x: Double): Double {
        val u = 1.0 - x
        return 1.0 - u * u * u
    }

    private fun inQuart(x: Double): Double {
        val x2 = x * x
        return x2 * x2
    }

    private fun outQuart(x: Double): Double {
        val u = 1.0 - x
        val u2 = u * u
        return 1.0 - u2 * u2
    }

    private fun inQuint(x: Double): Double {
        val x2 = x * x
        return x2 * x2 * x
    }

    private fun outQuint(x: Double): Double {
        val u = 1.0 - x
        val u2 = u * u
        return 1.0 - u2 * u2 * u
    }

    private fun inExpo(x: Double): Double =
        if (x <= 0.0) 0.0 else 2.0.pow(10.0 * x - 10.0)

    private fun outExpo(x: Double): Double =
        if (x >= 1.0) 1.0 else 1.0 - 2.0.pow(-10.0 * x)

    private fun inCirc(x: Double): Double = 1.0 - sqrt(max(0.0, 1.0 - x * x))

    private fun outCirc(x: Double): Double {
        val u = x - 1.0
        return sqrt(max(0.0, 1.0 - u * u))
    }

    private fun inBack(x: Double): Double = BACK_C3 * x * x * x - BACK_C1 * x * x

    private fun outBack(x: Double): Double {
        val u = x - 1.0
        return 1.0 + BACK_C3 * u * u * u + BACK_C1 * u * u
    }

    private fun inOutBack(x: Double): Double = if (x < 0.5) {
        val u = 2.0 * x
        (u * u * ((BACK_C2 + 1.0) * u - BACK_C2)) * 0.5
    } else {
        val u = 2.0 * x - 2.0
        (u * u * ((BACK_C2 + 1.0) * u + BACK_C2) + 2.0) * 0.5
    }

    private fun inElastic(x: Double): Double = when {
        x <= 0.0 -> 0.0
        x >= 1.0 -> 1.0
        else -> -(2.0.pow(10.0 * x - 10.0)) * sin((x * 10.0 - 10.75) * ELASTIC_C4)
    }

    private fun outElastic(x: Double): Double = when {
        x <= 0.0 -> 0.0
        x >= 1.0 -> 1.0
        else -> 2.0.pow(-10.0 * x) * sin((x * 10.0 - 0.75) * ELASTIC_C4) + 1.0
    }

    private fun inOutElastic(x: Double): Double = when {
        x <= 0.0 -> 0.0
        x >= 1.0 -> 1.0
        x < 0.5 -> -(2.0.pow(20.0 * x - 10.0) * sin((20.0 * x - 11.125) * ELASTIC_C5)) * 0.5
        else -> (2.0.pow(-20.0 * x + 10.0) * sin((20.0 * x - 11.125) * ELASTIC_C5)) * 0.5 + 1.0
    }
}
