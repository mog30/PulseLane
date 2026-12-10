package com.mog30.pulselane.engine.judgment

import com.mog30.pulselane.engine.layout.FlickDirection
import com.mog30.pulselane.engine.math.MathUtils
import kotlin.math.PI
import kotlin.math.abs

enum class Judgment(val code: Int) {
    NONE(0),
    PERFECT(1),
    GREAT(2),
    GOOD(3),
    MISS(4);

    val keepsCombo: Boolean
        get() = this == PERFECT || this == GREAT
}

enum class ScoreMode(val code: Int) {
    WEIGHTED_COMBO(0),
    UNWEIGHTED_COMBO(1),
    WEIGHTED_FLAT(2),
    UNWEIGHTED_FLAT(3),
}

/**
 * Asymmetric timing window in seconds, exact port of `SekaiWindow` in `sekai/lib/buckets.py`.
 */
data class SekaiWindow(
    val perfectStart: Double,
    val perfectEnd: Double,
    val greatStart: Double,
    val greatEnd: Double,
    val goodStart: Double,
    val goodEnd: Double,
    val badStart: Double,
    val badEnd: Double,
) {
    fun judge(actualTime: Double, targetTime: Double): Judgment {
        val diff = actualTime - targetTime
        return when {
            diff in perfectStart..perfectEnd -> Judgment.PERFECT
            diff in greatStart..greatEnd -> Judgment.GREAT
            diff in goodStart..goodEnd -> Judgment.GOOD
            else -> Judgment.MISS
        }
    }

    /**
     * Exact port of `judge_wrong_way` in `sekai/play/note.py`:
     * downgrades `PERFECT` to `GREAT` when a directional flick is swiped the wrong way.
     */
    fun judgeWrongWay(actualTime: Double, targetTime: Double): Judgment {
        val base = judge(actualTime, targetTime)
        return if (base == Judgment.PERFECT) Judgment.GREAT else base
    }

    fun clampGoodError(error: Double): Double = MathUtils.clamp(error, goodStart, goodEnd)

    fun inPerfect(diff: Double): Boolean = diff in perfectStart..perfectEnd

    fun inGood(diff: Double): Boolean = diff in goodStart..goodEnd

    companion object {
        const val WINDOW_SCALE_MS: Double = 1000.0
        const val SLIDE_END_LOCKOUT_DURATION: Double = 0.25
        const val START_LENIENCY_BEATS: Double = 0.5

        private fun frames(
            perfectEarly: Double,
            perfectLate: Double,
            greatEarly: Double = perfectEarly,
            greatLate: Double = perfectLate,
            goodEarly: Double = greatEarly,
            goodLate: Double = greatLate,
            badEarly: Double = goodEarly,
            badLate: Double = goodLate,
        ): SekaiWindow = SekaiWindow(
            perfectStart = -perfectEarly / 60.0,
            perfectEnd = perfectLate / 60.0,
            greatStart = -greatEarly / 60.0,
            greatEnd = greatLate / 60.0,
            goodStart = -goodEarly / 60.0,
            goodEnd = goodLate / 60.0,
            badStart = -badEarly / 60.0,
            badEnd = badLate / 60.0,
        )

        val TAP_NORMAL = frames(2.5, 2.5, 5.0, 5.0, 6.5, 6.5, 7.5, 7.5)
        val TAP_CRITICAL = frames(3.3, 3.3, 4.5, 4.5, 6.5, 6.5, 7.5, 7.5)

        val FLICK_NORMAL = frames(2.5, 2.5, 6.5, 7.5, 7.0, 8.0, 7.5, 8.5)
        val FLICK_CRITICAL = frames(3.5, 3.5, 6.5, 7.5, 7.0, 8.0, 7.5, 8.5)

        val TRACE_NORMAL = frames(5.0, 5.0)
        val TRACE_CRITICAL = frames(5.0, 5.0)

        val TRACE_FLICK_NORMAL = frames(6.5, 7.5)
        val TRACE_FLICK_CRITICAL = frames(6.5, 7.5)

        val SLIDE_END_NORMAL = frames(3.5, 4.0, 6.5, 8.0, 7.5, 8.5)
        val SLIDE_END_CRITICAL = frames(3.5, 4.0, 6.5, 8.0, 7.5, 8.5)

        val SLIDE_END_TRACE_NORMAL = frames(6.5, 8.0)
        val SLIDE_END_TRACE_CRITICAL = frames(6.5, 8.0)

        val SLIDE_END_FLICK_NORMAL = frames(3.5, 4.0, 6.5, 8.0, 7.5, 8.5)
        val SLIDE_END_FLICK_CRITICAL = frames(3.5, 4.0, 6.5, 8.0, 7.5, 8.5)

        val SLIDE_TICK = frames(5.0, 5.0)
        val EMPTY = frames(0.0, 0.0)
    }
}

/**
 * All 35 Next SEKAI note kinds (`sekai/lib/note.py`) with exact judgment windows,
 * score weights, life deltas, leniency, and archetype mappings.
 */
enum class NoteKind {
    NORM_TAP,
    CRIT_TAP,

    NORM_FLICK,
    CRIT_FLICK,

    NORM_TRACE,
    CRIT_TRACE,

    NORM_TRACE_FLICK,
    CRIT_TRACE_FLICK,

    NORM_RELEASE,
    CRIT_RELEASE,

    NORM_HEAD_TAP,
    CRIT_HEAD_TAP,

    NORM_HEAD_FLICK,
    CRIT_HEAD_FLICK,

    NORM_HEAD_TRACE,
    CRIT_HEAD_TRACE,

    NORM_HEAD_TRACE_FLICK,
    CRIT_HEAD_TRACE_FLICK,

    NORM_HEAD_RELEASE,
    CRIT_HEAD_RELEASE,

    NORM_TAIL_TAP,
    CRIT_TAIL_TAP,

    NORM_TAIL_FLICK,
    CRIT_TAIL_FLICK,

    NORM_TAIL_TRACE,
    CRIT_TAIL_TRACE,

    NORM_TAIL_TRACE_FLICK,
    CRIT_TAIL_TRACE_FLICK,

    NORM_TAIL_RELEASE,
    CRIT_TAIL_RELEASE,

    NORM_TICK,
    CRIT_TICK,
    HIDE_TICK,

    DAMAGE,
    HIDE_DAMAGE_TICK,

    ANCHOR;

    val isHead: Boolean
        get() = when (this) {
            NORM_HEAD_TAP, CRIT_HEAD_TAP,
            NORM_HEAD_FLICK, CRIT_HEAD_FLICK,
            NORM_HEAD_TRACE, CRIT_HEAD_TRACE,
            NORM_HEAD_TRACE_FLICK, CRIT_HEAD_TRACE_FLICK,
            NORM_HEAD_RELEASE, CRIT_HEAD_RELEASE -> true
            else -> false
        }

    val isTail: Boolean
        get() = when (this) {
            NORM_TAIL_TAP, CRIT_TAIL_TAP,
            NORM_TAIL_FLICK, CRIT_TAIL_FLICK,
            NORM_TAIL_TRACE, CRIT_TAIL_TRACE,
            NORM_TAIL_TRACE_FLICK, CRIT_TAIL_TRACE_FLICK,
            NORM_TAIL_RELEASE, CRIT_TAIL_RELEASE -> true
            else -> false
        }

    val isCritical: Boolean
        get() = when (this) {
            CRIT_TAP, CRIT_FLICK, CRIT_TRACE, CRIT_TRACE_FLICK, CRIT_RELEASE,
            CRIT_HEAD_TAP, CRIT_HEAD_FLICK, CRIT_HEAD_TRACE, CRIT_HEAD_TRACE_FLICK, CRIT_HEAD_RELEASE,
            CRIT_TAIL_TAP, CRIT_TAIL_FLICK, CRIT_TAIL_TRACE, CRIT_TAIL_TRACE_FLICK, CRIT_TAIL_RELEASE,
            CRIT_TICK -> true
            else -> false
        }

    val isTick: Boolean
        get() = this == NORM_TICK || this == CRIT_TICK || this == HIDE_TICK

    val isDamage: Boolean
        get() = this == DAMAGE || this == HIDE_DAMAGE_TICK

    val isAnchor: Boolean
        get() = this == ANCHOR

    val hasTapInput: Boolean
        get() = when (this) {
            NORM_TAP, CRIT_TAP,
            NORM_FLICK, CRIT_FLICK,
            NORM_HEAD_TAP, CRIT_HEAD_TAP,
            NORM_HEAD_FLICK, CRIT_HEAD_FLICK,
            NORM_TAIL_TAP, CRIT_TAIL_TAP -> true
            else -> false
        }

    val hasReleaseInput: Boolean
        get() = when (this) {
            NORM_RELEASE, CRIT_RELEASE,
            NORM_HEAD_RELEASE, CRIT_HEAD_RELEASE,
            NORM_TAIL_RELEASE, CRIT_TAIL_RELEASE -> true
            else -> false
        }

    val hasFlickInput: Boolean
        get() = when (this) {
            NORM_FLICK, CRIT_FLICK, NORM_HEAD_FLICK, CRIT_HEAD_FLICK -> true
            else -> false
        }

    val hasTraceInput: Boolean
        get() = when (this) {
            NORM_TRACE, CRIT_TRACE,
            NORM_HEAD_TRACE, CRIT_HEAD_TRACE,
            NORM_TAIL_TRACE, CRIT_TAIL_TRACE -> true
            else -> false
        }

    val hasTraceFlickInput: Boolean
        get() = when (this) {
            NORM_TRACE_FLICK, CRIT_TRACE_FLICK,
            NORM_HEAD_TRACE_FLICK, CRIT_HEAD_TRACE_FLICK,
            NORM_TAIL_FLICK, CRIT_TAIL_FLICK,
            NORM_TAIL_TRACE_FLICK, CRIT_TAIL_TRACE_FLICK -> true
            else -> false
        }

    val leniency: Double
        get() = if (isDamage) 0.0 else 1.0

    val weightedScoreMultiplier: Int
        get() = when (this) {
            NORM_TAP, NORM_HEAD_TAP, NORM_TAIL_TAP -> 10
            CRIT_TAP, CRIT_HEAD_TAP, CRIT_TAIL_TAP -> 20
            NORM_FLICK, NORM_HEAD_FLICK, NORM_TAIL_FLICK -> 10
            CRIT_FLICK, CRIT_HEAD_FLICK, CRIT_TAIL_FLICK -> 30
            NORM_TRACE, NORM_HEAD_TRACE, NORM_TAIL_TRACE -> 1
            CRIT_TRACE, CRIT_HEAD_TRACE, CRIT_TAIL_TRACE -> 2
            NORM_TRACE_FLICK, NORM_HEAD_TRACE_FLICK, NORM_TAIL_TRACE_FLICK -> 10
            CRIT_TRACE_FLICK, CRIT_HEAD_TRACE_FLICK, CRIT_TAIL_TRACE_FLICK -> 30
            NORM_RELEASE, NORM_HEAD_RELEASE, NORM_TAIL_RELEASE -> 10
            CRIT_RELEASE, CRIT_HEAD_RELEASE, CRIT_TAIL_RELEASE -> 20
            NORM_TICK, CRIT_TICK, HIDE_TICK, DAMAGE, HIDE_DAMAGE_TICK, ANCHOR -> 1
        }

    val missLifeDelta: Int
        get() = when {
            isAnchor -> 0
            isTick || isDamage -> -40
            else -> -80
        }

    val window: SekaiWindow
        get() = when (this) {
            NORM_TAP, NORM_HEAD_TAP, NORM_TAIL_TAP -> SekaiWindow.TAP_NORMAL
            CRIT_TAP, CRIT_HEAD_TAP, CRIT_TAIL_TAP -> SekaiWindow.TAP_CRITICAL
            NORM_FLICK, NORM_HEAD_FLICK -> SekaiWindow.FLICK_NORMAL
            CRIT_FLICK, CRIT_HEAD_FLICK -> SekaiWindow.FLICK_CRITICAL
            NORM_TAIL_FLICK -> SekaiWindow.SLIDE_END_FLICK_NORMAL
            CRIT_TAIL_FLICK -> SekaiWindow.SLIDE_END_FLICK_CRITICAL
            NORM_TRACE, NORM_HEAD_TRACE -> SekaiWindow.TRACE_NORMAL
            CRIT_TRACE, CRIT_HEAD_TRACE -> SekaiWindow.TRACE_CRITICAL
            NORM_TRACE_FLICK, NORM_HEAD_TRACE_FLICK, NORM_TAIL_TRACE_FLICK -> SekaiWindow.TRACE_FLICK_NORMAL
            CRIT_TRACE_FLICK, CRIT_HEAD_TRACE_FLICK, CRIT_TAIL_TRACE_FLICK -> SekaiWindow.TRACE_FLICK_CRITICAL
            NORM_RELEASE, NORM_HEAD_RELEASE, NORM_TAIL_RELEASE -> SekaiWindow.SLIDE_END_NORMAL
            CRIT_RELEASE, CRIT_HEAD_RELEASE, CRIT_TAIL_RELEASE -> SekaiWindow.SLIDE_END_CRITICAL
            NORM_TAIL_TRACE -> SekaiWindow.SLIDE_END_TRACE_NORMAL
            CRIT_TAIL_TRACE -> SekaiWindow.SLIDE_END_TRACE_CRITICAL
            NORM_TICK, CRIT_TICK, HIDE_TICK -> SekaiWindow.SLIDE_TICK
            ANCHOR, DAMAGE, HIDE_DAMAGE_TICK -> SekaiWindow.EMPTY
        }

    companion object {
        private val REAL_ARCHETYPE_MAP: Map<String, NoteKind> = mapOf(
            "NormalTapNote" to NORM_TAP,
            "CriticalTapNote" to CRIT_TAP,
            "NormalFlickNote" to NORM_FLICK,
            "CriticalFlickNote" to CRIT_FLICK,
            "NormalTraceNote" to NORM_TRACE,
            "CriticalTraceNote" to CRIT_TRACE,
            "NormalTraceFlickNote" to NORM_TRACE_FLICK,
            "CriticalTraceFlickNote" to CRIT_TRACE_FLICK,
            "NormalReleaseNote" to NORM_RELEASE,
            "CriticalReleaseNote" to CRIT_RELEASE,
            "NormalHeadTapNote" to NORM_HEAD_TAP,
            "CriticalHeadTapNote" to CRIT_HEAD_TAP,
            "NormalHeadFlickNote" to NORM_HEAD_FLICK,
            "CriticalHeadFlickNote" to CRIT_HEAD_FLICK,
            "NormalHeadTraceNote" to NORM_HEAD_TRACE,
            "CriticalHeadTraceNote" to CRIT_HEAD_TRACE,
            "NormalHeadTraceFlickNote" to NORM_HEAD_TRACE_FLICK,
            "CriticalHeadTraceFlickNote" to CRIT_HEAD_TRACE_FLICK,
            "NormalHeadReleaseNote" to NORM_HEAD_RELEASE,
            "CriticalHeadReleaseNote" to CRIT_HEAD_RELEASE,
            "NormalTailTapNote" to NORM_TAIL_TAP,
            "CriticalTailTapNote" to CRIT_TAIL_TAP,
            "NormalTailFlickNote" to NORM_TAIL_FLICK,
            "CriticalTailFlickNote" to CRIT_TAIL_FLICK,
            "NormalTailTraceNote" to NORM_TAIL_TRACE,
            "CriticalTailTraceNote" to CRIT_TAIL_TRACE,
            "NormalTailTraceFlickNote" to NORM_TAIL_TRACE_FLICK,
            "CriticalTailTraceFlickNote" to CRIT_TAIL_TRACE_FLICK,
            "NormalTailReleaseNote" to NORM_TAIL_RELEASE,
            "CriticalTailReleaseNote" to CRIT_TAIL_RELEASE,
            "NormalTickNote" to NORM_TICK,
            "CriticalTickNote" to CRIT_TICK,
            "DamageNote" to DAMAGE,
            "AnchorNote" to ANCHOR,
            "TransientHiddenTickNote" to HIDE_TICK,
            "TransientHiddenDamageTickNote" to HIDE_DAMAGE_TICK,
        )

        fun parseArchetype(archetype: String): Pair<NoteKind, Boolean>? {
            val isFake = archetype.startsWith("Fake")
            val baseName = if (isFake) archetype.removePrefix("Fake") else archetype
            val kind = REAL_ARCHETYPE_MAP[baseName] ?: return null
            return kind to isFake
        }
    }
}

/**
 * Directional flick verification matching `check_direction_matches` in `sekai/play/note.py`.
 */
object FlickMath {
    private const val TWO_PI = 2.0 * PI
    private const val FLICK_ANGLE_LENIENCY = PI * 0.5

    fun directionMatches(
        direction: FlickDirection,
        touchAngleRad: Double,
        cameraRotateRad: Double = 0.0,
        stageRotateRad: Double = 0.0,
    ): Boolean {
        val targetAngle = when (direction) {
            FlickDirection.UP_OMNI, FlickDirection.DOWN_OMNI -> return true
            FlickDirection.UP_LEFT -> PI * 0.5 + 1.0
            FlickDirection.UP_RIGHT -> PI * 0.5 - 1.0
            FlickDirection.DOWN_LEFT -> -PI * 0.5 - 1.0
            FlickDirection.DOWN_RIGHT -> -PI * 0.5 + 1.0
        }
        val raw = (touchAngleRad + cameraRotateRad + stageRotateRad - targetAngle + PI) % TWO_PI
        val wrapped = (if (raw < 0.0) raw + TWO_PI else raw) - PI
        return abs(wrapped) <= FLICK_ANGLE_LENIENCY
    }

    fun mirrorDirection(direction: FlickDirection): FlickDirection = when (direction) {
        FlickDirection.UP_OMNI -> FlickDirection.UP_OMNI
        FlickDirection.DOWN_OMNI -> FlickDirection.DOWN_OMNI
        FlickDirection.UP_LEFT -> FlickDirection.UP_RIGHT
        FlickDirection.UP_RIGHT -> FlickDirection.UP_LEFT
        FlickDirection.DOWN_LEFT -> FlickDirection.DOWN_RIGHT
        FlickDirection.DOWN_RIGHT -> FlickDirection.DOWN_LEFT
    }
}
