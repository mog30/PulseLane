package com.mog30.pulselane.engine.difficulty

import com.mog30.pulselane.core.model.chart.Chart
import com.mog30.pulselane.core.model.chart.ChartConnectorType
import com.mog30.pulselane.core.model.chart.ChartFlickDirection
import com.mog30.pulselane.core.model.chart.ChartNoteType
import com.mog30.pulselane.core.model.sonolus.LevelDataJson
import com.mog30.pulselane.engine.judgment.NoteKind
import com.mog30.pulselane.engine.layout.FlickDirection
import com.mog30.pulselane.engine.timing.BpmChangePoint
import com.mog30.pulselane.engine.timing.BpmTimeline
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round

/**
 * Detailed auto-difficulty breakdown computed by [DifficultyCalculator] (osu!-style strain model
 * calibrated to Project SEKAI difficulty tiers).
 */
data class DifficultyBreakdown(
    val rating: Double,
    val suggestedLevel: Int,
    val speedRating: Double,
    val chordRating: Double,
    val movementRating: Double,
    val techRating: Double,
    val noteCount: Int,
    val durationSeconds: Double,
    val averageNps: Double,
    val peakNps: Double,
) {
    companion object {
        val EMPTY = DifficultyBreakdown(
            rating = 0.0,
            suggestedLevel = 1,
            speedRating = 0.0,
            chordRating = 0.0,
            movementRating = 0.0,
            techRating = 0.0,
            noteCount = 0,
            durationSeconds = 0.0,
            averageNps = 0.0,
            peakNps = 0.0,
        )
    }
}

/**
 * osu!-style multi-skill decaying strain difficulty calculator for PulseLane charts.
 *
 * Works directly on both editable [Chart] IR (for real-time in-game editor preview)
 * and compiled [LevelDataJson] (for imported `.scp` / `.usc` / `.sus` charts).
 */
object DifficultyCalculator {

    private const val STRAIN_SECTION_SECONDS = 0.400
    private const val STRAIN_WEIGHT_DECAY = 0.90

    private const val DECAY_SPEED = 0.30
    private const val DECAY_CHORD = 0.25
    private const val DECAY_MOVEMENT = 0.22
    private const val DECAY_TECH = 0.20

    private const val CHORD_THRESHOLD_SECONDS = 0.025
    private const val MIN_DELTA_SECONDS = 0.020

    private data class AnalyzedObject(
        val time: Double,
        val lane: Double,
        val size: Double,
        val isFlick: Boolean,
        val isDirectionalFlick: Boolean,
        val isTrace: Boolean,
        val isRelease: Boolean,
        val isCritical: Boolean,
        val isTick: Boolean,
        val isDamage: Boolean,
        val bpm: Double,
    )

    fun calculate(chart: Chart): DifficultyBreakdown {
        val bpmTimeline = BpmTimeline.fromPoints(
            chart.bpms.map { BpmChangePoint(it.beat, it.bpm) },
        )
        val objects = ArrayList<AnalyzedObject>()
        for (rawSlide in chart.slides) {
            if (rawSlide.isEmpty()) continue
            val slide = if (rawSlide.size > 1) rawSlide.sortedBy { it.beat } else rawSlide
            for (i in slide.indices) {
                val note = slide[i]
                if (note.isFake) continue
                if (note.noteType == ChartNoteType.ANCHOR) continue
                val time = bpmTimeline.beatToTime(note.beat)
                val bpm = bpmTimeline.beatToBpm(note.beat)
                val flick = note.flickDirection != ChartFlickDirection.NONE
                val directional = note.flickDirection == ChartFlickDirection.UP_LEFT ||
                    note.flickDirection == ChartFlickDirection.UP_RIGHT ||
                    note.flickDirection == ChartFlickDirection.DOWN_LEFT ||
                    note.flickDirection == ChartFlickDirection.DOWN_RIGHT
                val prevActive = i > 0 && slide[i - 1].connectorType == ChartConnectorType.ACTIVE && !slide[i - 1].connectorIsFake
                val isMiddle = i in 1 until slide.lastIndex
                val isTick = note.noteType == ChartNoteType.FORCE_TICK ||
                    (isMiddle && note.noteType == ChartNoteType.DEFAULT && prevActive)
                val isRelease = i == slide.lastIndex && slide.size > 1 && prevActive &&
                    note.noteType == ChartNoteType.DEFAULT && !flick
                objects.add(
                    AnalyzedObject(
                        time = time,
                        lane = note.centerLane,
                        size = note.halfSize,
                        isFlick = flick,
                        isDirectionalFlick = directional,
                        isTrace = note.noteType == ChartNoteType.TRACE,
                        isRelease = isRelease,
                        isCritical = note.isCritical,
                        isTick = isTick,
                        isDamage = note.noteType == ChartNoteType.DAMAGE,
                        bpm = bpm,
                    ),
                )
            }
        }
        return evaluateObjects(objects)
    }

    fun calculate(levelData: LevelDataJson): DifficultyBreakdown {
        val bpmTimeline = BpmTimeline.fromLevelData(levelData)
        val objects = ArrayList<AnalyzedObject>()
        for (entity in levelData.entities) {
            val parsed = NoteKind.parseArchetype(entity.archetype) ?: continue
            val (kind, isFake) = parsed
            if (isFake) continue
            if (kind.isAnchor || kind == NoteKind.HIDE_TICK || kind == NoteKind.HIDE_DAMAGE_TICK) continue

            val beat = entity.getValue("#BEAT") ?: continue
            val lane = entity.getValue("lane") ?: 0.0
            val size = entity.getValue("size") ?: 1.0
            val dirCode = (entity.getValue("direction") ?: 0.0).toInt()
            val direction = FlickDirection.fromCode(dirCode)

            val isFlick = kind.hasFlickInput || kind.hasTraceFlickInput
            val isDirectional = isFlick &&
                direction != FlickDirection.UP_OMNI &&
                direction != FlickDirection.DOWN_OMNI

            objects.add(
                AnalyzedObject(
                    time = bpmTimeline.beatToTime(beat),
                    lane = lane,
                    size = size,
                    isFlick = isFlick,
                    isDirectionalFlick = isDirectional,
                    isTrace = kind.hasTraceInput || kind.hasTraceFlickInput,
                    isRelease = kind.hasReleaseInput,
                    isCritical = kind.isCritical,
                    isTick = kind.isTick,
                    isDamage = kind.isDamage,
                    bpm = bpmTimeline.beatToBpm(beat),
                ),
            )
        }
        return evaluateObjects(objects)
    }

    private fun evaluateObjects(rawObjects: List<AnalyzedObject>): DifficultyBreakdown {
        if (rawObjects.isEmpty()) return DifficultyBreakdown.EMPTY
        val sorted = rawObjects.sortedWith(compareBy<AnalyzedObject> { it.time }.thenBy { it.lane })
        val n = sorted.size
        val firstTime = sorted[0].time
        val lastTime = sorted[n - 1].time
        val duration = max(0.0, lastTime - firstTime)
        val avgNps = if (duration > 0.0) n / duration else n.toDouble()
        val peakNps = computePeakNps(sorted)

        if (n == 1) {
            return DifficultyBreakdown(
                rating = 1.0,
                suggestedLevel = 1,
                speedRating = 1.0,
                chordRating = 0.0,
                movementRating = 0.0,
                techRating = 0.0,
                noteCount = 1,
                durationSeconds = 0.0,
                averageNps = avgNps,
                peakNps = peakNps,
            )
        }

        // Group into chord clusters (notes within CHORD_THRESHOLD_SECONDS)
        val sectionCount = max(1, ceil((duration + STRAIN_SECTION_SECONDS) / STRAIN_SECTION_SECONDS).toInt())
        val speedPeaks = DoubleArray(sectionCount)
        val chordPeaks = DoubleArray(sectionCount)
        val movePeaks = DoubleArray(sectionCount)
        val techPeaks = DoubleArray(sectionCount)

        var speedStrain = 0.0
        var chordStrain = 0.0
        var moveStrain = 0.0
        var techStrain = 0.0

        var prevClusterTime = firstTime
        var prevCenterLane = sorted[0].lane
        var prevLeftEdge = sorted[0].lane - sorted[0].size
        var prevRightEdge = sorted[0].lane + sorted[0].size
        var prevBpm = sorted[0].bpm

        var idx = 0
        while (idx < n) {
            val clusterStart = idx
            val clusterTime = sorted[idx].time
            while (idx + 1 < n && sorted[idx + 1].time - clusterTime <= CHORD_THRESHOLD_SECONDS) {
                idx++
            }
            val clusterSize = idx - clusterStart + 1

            val dtRaw = clusterTime - prevClusterTime
            val dt = max(dtRaw, MIN_DELTA_SECONDS)

            // Decay strains across elapsed time
            if (clusterStart > 0 && dtRaw > 0.0) {
                speedStrain *= DECAY_SPEED.pow(dtRaw)
                chordStrain *= DECAY_CHORD.pow(dtRaw)
                moveStrain *= DECAY_MOVEMENT.pow(dtRaw)
                techStrain *= DECAY_TECH.pow(dtRaw)
            }

            // Compute cluster spatial bounds & note characteristics
            var minEdge = Double.POSITIVE_INFINITY
            var maxEdge = Double.NEGATIVE_INFINITY
            var laneSum = 0.0
            var activeHits = 0.0
            var techContribution = 0.0
            var clusterBpm = sorted[clusterStart].bpm

            for (k in clusterStart..idx) {
                val obj = sorted[k]
                val l = obj.lane - obj.size
                val r = obj.lane + obj.size
                if (l < minEdge) minEdge = l
                if (r > maxEdge) maxEdge = r
                laneSum += obj.lane
                clusterBpm = obj.bpm

                val noteWeight = when {
                    obj.isTick -> 0.25
                    obj.isTrace -> 0.55
                    obj.isRelease -> 0.65
                    obj.isDamage -> 0.70
                    else -> 1.0
                }
                activeHits += noteWeight

                if (obj.isFlick) {
                    techContribution += if (obj.isDirectionalFlick) 1.35 else 0.90
                }
                if (obj.isRelease) {
                    techContribution += 0.45
                }
                if (obj.isDamage) {
                    techContribution += 1.15
                }
                if (obj.isCritical) {
                    techContribution += 0.10
                }
            }

            val centerLane = laneSum / clusterSize.toDouble()
            val span = max(0.0, maxEdge - minEdge)

            if (clusterStart > 0) {
                // 1. Speed & jack strain
                val overlapsPrev = minEdge < prevRightEdge && maxEdge > prevLeftEdge
                val jackBonus = if (overlapsPrev && dt < 0.22) 1.0 + 0.45 * (1.0 - dt / 0.22) else 1.0
                val rateFactor = (1.0 / dt).pow(0.88)
                speedStrain += activeHits * rateFactor * jackBonus * 0.42

                // 2. Chord & multi-finger strain (3+ finger patterns scale super-linearly)
                val multiFinger = when {
                    clusterSize <= 1 -> 0.15
                    clusterSize == 2 -> 1.10
                    clusterSize == 3 -> 2.40
                    else -> 2.40 + (clusterSize - 3) * 1.45
                }
                val spanFactor = 1.0 + min(span, 12.0) / 10.0
                chordStrain += multiFinger * spanFactor * (1.0 / max(dt, 0.06)).pow(0.45) * 0.55

                // 3. Lateral movement / jump velocity strain
                val travel = abs(centerLane - prevCenterLane)
                val velocity = travel / max(dt, 0.04)
                moveStrain += velocity.pow(0.72) * (1.0 + 0.12 * (clusterSize - 1)) * 0.36

                // 4. Tech strain (flicks, directional flicks, releases, damage, BPM shifts)
                val bpmRatio = if (prevBpm > 0.0 && clusterBpm > 0.0) {
                    max(clusterBpm / prevBpm, prevBpm / clusterBpm) - 1.0
                } else {
                    0.0
                }
                val bpmShiftBonus = min(bpmRatio, 1.5) * 1.2
                techStrain += (techContribution * (1.0 / max(dt, 0.07)).pow(0.50) + bpmShiftBonus) * 0.48
            } else {
                speedStrain += activeHits * 0.3
                techStrain += techContribution * 0.3
            }

            val sectionIdx = ((clusterTime - firstTime) / STRAIN_SECTION_SECONDS).toInt().coerceIn(0, sectionCount - 1)
            if (speedStrain > speedPeaks[sectionIdx]) speedPeaks[sectionIdx] = speedStrain
            if (chordStrain > chordPeaks[sectionIdx]) chordPeaks[sectionIdx] = chordStrain
            if (moveStrain > movePeaks[sectionIdx]) movePeaks[sectionIdx] = moveStrain
            if (techStrain > techPeaks[sectionIdx]) techPeaks[sectionIdx] = techStrain

            prevClusterTime = clusterTime
            prevCenterLane = centerLane
            prevLeftEdge = minEdge
            prevRightEdge = maxEdge
            prevBpm = clusterBpm

            idx++
        }

        val speedSkill = aggregateStrainPeaks(speedPeaks)
        val chordSkill = aggregateStrainPeaks(chordPeaks)
        val moveSkill = aggregateStrainPeaks(movePeaks)
        val techSkill = aggregateStrainPeaks(techPeaks)

        // Sub-ratings scaled into PJSK-like range
        val speedRating = round2(scaleSkill(speedSkill, 1.35))
        val chordRating = round2(scaleSkill(chordSkill, 1.15))
        val moveRating = round2(scaleSkill(moveSkill, 1.10))
        val techRating = round2(scaleSkill(techSkill, 1.05))

        // Minkowski p-norm combination + osu!-style length bonus
        val p = 1.5
        val combinedSkill = (
            (speedSkill * 1.15).pow(p) +
                (chordSkill * 0.90).pow(p) +
                (moveSkill * 0.85).pow(p) +
                (techSkill * 0.80).pow(p)
            ).pow(1.0 / p)
        val lengthBonus = 1.0 + 0.08 * ln(1.0 + n / 400.0)
        val finalRating = round2(max(1.0, scaleSkill(combinedSkill * lengthBonus, 1.18)))

        return DifficultyBreakdown(
            rating = finalRating,
            suggestedLevel = round(finalRating).toInt().coerceAtLeast(1),
            speedRating = speedRating,
            chordRating = chordRating,
            movementRating = moveRating,
            techRating = techRating,
            noteCount = n,
            durationSeconds = round2(duration),
            averageNps = round2(avgNps),
            peakNps = round2(peakNps),
        )
    }

    private fun aggregateStrainPeaks(peaks: DoubleArray): Double {
        peaks.sortDescending()
        var weightedSum = 0.0
        var weight = 1.0
        for (peak in peaks) {
            if (peak <= 0.0) break
            weightedSum += peak * weight
            weight *= STRAIN_WEIGHT_DECAY
        }
        return weightedSum
    }

    private fun scaleSkill(rawStrain: Double, multiplier: Double): Double {
        if (rawStrain <= 0.0) return 0.0
        return multiplier * rawStrain.pow(0.56) * 2.15
    }

    private fun computePeakNps(sorted: List<AnalyzedObject>): Double {
        var left = 0
        var maxCount = 0
        for (right in sorted.indices) {
            val endT = sorted[right].time
            while (left <= right && endT - sorted[left].time > 1.0) {
                left++
            }
            val count = right - left + 1
            if (count > maxCount) maxCount = count
        }
        return maxCount.toDouble()
    }

    private fun round2(value: Double): Double = round(value * 100.0) / 100.0
}
