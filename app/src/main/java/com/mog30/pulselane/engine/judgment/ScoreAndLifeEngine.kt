package com.mog30.pulselane.engine.judgment

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class ClearStatus {
    FAILED,
    CLEAR,
    FULL_COMBO,
    ALL_PERFECT,
}

enum class ScoreRank {
    D,
    C,
    B,
    A,
    S,
    S_PLUS,
}

/**
 * Zero-GC live scoring, combo, accuracy, timing offset, and life (HP) engine.
 * Exact port of `init_score` and `init_life` in `Sources/sonolus-next-sekai-engine/sekai/lib/note.py`.
 */
class ScoreAndLifeEngine(
    val scoreMode: ScoreMode = ScoreMode.WEIGHTED_COMBO,
    val initialLife: Int = DEFAULT_INITIAL_LIFE,
    val maxLife: Int = initialLife,
    val totalScoredNotes: Int = 0,
    val maxRawScore: Double = 0.0,
) {
    var life: Int = initialLife
        private set
    var combo: Int = 0
        private set
    var maxCombo: Int = 0
        private set

    var perfectCount: Int = 0
        private set
    var greatCount: Int = 0
        private set
    var goodCount: Int = 0
        private set
    var missCount: Int = 0
        private set

    var fastCount: Int = 0
        private set
    var lateCount: Int = 0
        private set

    var rawScore: Double = 0.0
        private set
    var accuracyWeightedSum: Double = 0.0
        private set
    var signedErrorSumSeconds: Double = 0.0
        private set
    var timedJudgedCount: Int = 0
        private set

    val totalJudged: Int
        get() = perfectCount + greatCount + goodCount + missCount

    val isDead: Boolean
        get() = life <= 0

    /**
     * Normalized 0..1,000,000 score (All Perfect == 1,000,000 when `maxRawScore > 0`).
     */
    val normalizedScore: Int
        get() = if (maxRawScore > 0.0) {
            ((rawScore / maxRawScore) * NORMALIZED_MAX_SCORE).roundToInt().coerceIn(0, NORMALIZED_MAX_SCORE)
        } else {
            0
        }

    /**
     * Accuracy in `[0.0, 1.0]` (`PERFECT = 1.0`, `GREAT = 0.7`, `GOOD = 0.5`, `MISS = 0.0`).
     */
    val accuracy: Double
        get() = if (totalJudged == 0) 1.0 else accuracyWeightedSum / totalJudged.toDouble()

    /**
     * Mean signed hit timing offset in milliseconds (`< 0` = fast, `> 0` = late).
     */
    val meanErrorMs: Double
        get() = if (timedJudgedCount == 0) 0.0 else (signedErrorSumSeconds / timedJudgedCount.toDouble()) * 1000.0

    val clearStatus: ClearStatus
        get() = when {
            life <= 0 -> ClearStatus.FAILED
            missCount == 0 && goodCount == 0 && greatCount == 0 && totalJudged > 0 -> ClearStatus.ALL_PERFECT
            missCount == 0 && goodCount == 0 && totalJudged > 0 -> ClearStatus.FULL_COMBO
            else -> ClearStatus.CLEAR
        }

    val rank: ScoreRank
        get() {
            val s = normalizedScore
            return when {
                s >= 990_000 -> ScoreRank.S_PLUS
                s >= 950_000 -> ScoreRank.S
                s >= 900_000 -> ScoreRank.A
                s >= 800_000 -> ScoreRank.B
                s >= 700_000 -> ScoreRank.C
                else -> ScoreRank.D
            }
        }

    fun reset() {
        life = initialLife
        combo = 0
        maxCombo = 0
        perfectCount = 0
        greatCount = 0
        goodCount = 0
        missCount = 0
        fastCount = 0
        lateCount = 0
        rawScore = 0.0
        accuracyWeightedSum = 0.0
        signedErrorSumSeconds = 0.0
        timedJudgedCount = 0
    }

    /**
     * Records a judgment for a scored note. Zero heap allocations.
     *
     * @param errorSeconds Signed timing delta (`actualTime - targetTime`), or `0.0` for ticks/damage.
     * @param trackTimingOffset Set false for instant ticks/damage notes whose offset is always 0.
     */
    fun recordJudgment(
        kind: NoteKind,
        judgment: Judgment,
        errorSeconds: Double = 0.0,
        trackTimingOffset: Boolean = true,
    ) {
        if (kind.isAnchor || judgment == Judgment.NONE) return

        // Update combo before score calculation so combo multiplier matches Sonolus consecutive great steps
        if (judgment.keepsCombo) {
            combo++
            if (combo > maxCombo) maxCombo = combo
        } else {
            combo = 0
        }

        val weight = noteWeight(kind, scoreMode)
        val notePoints = computePoints(weight, judgment, combo, scoreMode)
        rawScore += notePoints

        when (judgment) {
            Judgment.PERFECT -> {
                perfectCount++
                accuracyWeightedSum += 1.0
            }
            Judgment.GREAT -> {
                greatCount++
                accuracyWeightedSum += 0.7
            }
            Judgment.GOOD -> {
                goodCount++
                accuracyWeightedSum += 0.5
            }
            Judgment.MISS -> {
                missCount++
                life = max(0, min(maxLife, life + kind.missLifeDelta))
            }
            Judgment.NONE -> Unit
        }

        if (trackTimingOffset && judgment != Judgment.MISS) {
            signedErrorSumSeconds += errorSeconds
            timedJudgedCount++
            if (judgment != Judgment.PERFECT) {
                if (errorSeconds < 0.0) fastCount++ else if (errorSeconds > 0.0) lateCount++
            }
        }
    }

    companion object {
        const val DEFAULT_INITIAL_LIFE = 1000
        const val NORMALIZED_MAX_SCORE = 1_000_000

        fun noteWeight(kind: NoteKind, scoreMode: ScoreMode): Double = when (scoreMode) {
            ScoreMode.WEIGHTED_COMBO, ScoreMode.WEIGHTED_FLAT -> kind.weightedScoreMultiplier.toDouble()
            ScoreMode.UNWEIGHTED_COMBO, ScoreMode.UNWEIGHTED_FLAT -> 10.0
        }

        fun comboMultiplier(combo: Int): Double {
            val cappedSteps = min(combo, 1000) / 100
            return 1.0 + cappedSteps * 0.1
        }

        fun computePoints(weight: Double, judgment: Judgment, combo: Int, scoreMode: ScoreMode): Double {
            if (judgment == Judgment.MISS || judgment == Judgment.NONE) return 0.0
            return when (scoreMode) {
                ScoreMode.WEIGHTED_COMBO, ScoreMode.UNWEIGHTED_COMBO -> {
                    val baseMult = when (judgment) {
                        Judgment.PERFECT -> 1.0
                        Judgment.GREAT -> 0.7
                        Judgment.GOOD -> 0.5
                        else -> 0.0
                    }
                    weight * baseMult * comboMultiplier(combo)
                }
                ScoreMode.WEIGHTED_FLAT, ScoreMode.UNWEIGHTED_FLAT -> {
                    val baseMult = when (judgment) {
                        Judgment.PERFECT -> 3.0
                        Judgment.GREAT -> 2.0
                        Judgment.GOOD -> 1.0
                        else -> 0.0
                    }
                    weight * baseMult
                }
            }
        }

        /**
         * Computes the theoretical All Perfect raw score for a sorted sequence of scored [NoteKind]s,
         * enabling exact 1,000,000 score normalization.
         */
        fun computeMaxRawScore(scoredNoteKinds: List<NoteKind>, scoreMode: ScoreMode): Double {
            var total = 0.0
            var simCombo = 0
            for (kind in scoredNoteKinds) {
                if (kind.isAnchor) continue
                simCombo++
                val w = noteWeight(kind, scoreMode)
                total += computePoints(w, Judgment.PERFECT, simCombo, scoreMode)
            }
            return total
        }

        fun create(
            scoredNoteKinds: List<NoteKind>,
            scoreMode: ScoreMode = ScoreMode.WEIGHTED_COMBO,
            initialLife: Int = DEFAULT_INITIAL_LIFE,
        ): ScoreAndLifeEngine {
            val count = scoredNoteKinds.count { !it.isAnchor }
            val maxRaw = computeMaxRawScore(scoredNoteKinds, scoreMode)
            return ScoreAndLifeEngine(
                scoreMode = scoreMode,
                initialLife = initialLife,
                maxLife = initialLife,
                totalScoredNotes = count,
                maxRawScore = maxRaw,
            )
        }
    }
}
