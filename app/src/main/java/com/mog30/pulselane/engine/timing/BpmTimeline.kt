package com.mog30.pulselane.engine.timing

import com.mog30.pulselane.core.model.sonolus.LevelDataJson

data class BpmChangePoint(
    val beat: Double,
    val bpm: Double,
)

/**
 * Immutable, Zero-GC BPM timeline providing exact O(log N) bidirectional conversion
 * between chart beats and seconds, plus BPM lookup at any beat.
 */
class BpmTimeline private constructor(
    private val beats: DoubleArray,
    private val bpms: DoubleArray,
    private val times: DoubleArray,
) {
    val size: Int
        get() = beats.size

    fun beatAt(index: Int): Double = beats[index]
    fun bpmAt(index: Int): Double = bpms[index]
    fun timeAt(index: Int): Double = times[index]

    fun beatToTime(beat: Double): Double {
        val idx = findIndexByBeat(beat)
        return times[idx] + (beat - beats[idx]) * (60.0 / bpms[idx])
    }

    fun timeToBeat(time: Double): Double {
        val idx = findIndexByTime(time)
        return beats[idx] + (time - times[idx]) * (bpms[idx] / 60.0)
    }

    fun beatToBpm(beat: Double): Double = bpms[findIndexByBeat(beat)]

    fun timeToBpm(time: Double): Double = bpms[findIndexByTime(time)]

    private fun findIndexByBeat(beat: Double): Int {
        var lo = 0
        var hi = beats.size - 1
        if (beat <= beats[0]) return 0
        if (beat >= beats[hi]) return hi
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (beats[mid] <= beat) {
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return if (hi < 0) 0 else hi
    }

    private fun findIndexByTime(time: Double): Int {
        var lo = 0
        var hi = times.size - 1
        if (time <= times[0]) return 0
        if (time >= times[hi]) return hi
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (times[mid] <= time) {
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return if (hi < 0) 0 else hi
    }

    companion object {
        const val DEFAULT_BPM = 120.0
        const val ARCHETYPE_BPM_CHANGE = "#BPM_CHANGE"
        const val KEY_BEAT = "#BEAT"
        const val KEY_BPM = "#BPM"

        val DEFAULT: BpmTimeline = fromPoints(listOf(BpmChangePoint(0.0, DEFAULT_BPM)))

        fun fromLevelData(levelData: LevelDataJson): BpmTimeline {
            val points = ArrayList<BpmChangePoint>()
            for (entity in levelData.entities) {
                if (entity.archetype == ARCHETYPE_BPM_CHANGE) {
                    val beat = entity.getValue(KEY_BEAT) ?: continue
                    val bpm = entity.getValue(KEY_BPM) ?: continue
                    if (beat.isFinite() && bpm.isFinite() && bpm > 0.0) {
                        points.add(BpmChangePoint(beat = beat, bpm = bpm))
                    }
                }
            }
            return fromPoints(points)
        }

        fun fromPoints(rawPoints: List<BpmChangePoint>): BpmTimeline {
            val valid = rawPoints.filter { it.beat.isFinite() && it.bpm.isFinite() && it.bpm > 0.0 }
            if (valid.isEmpty()) {
                return BpmTimeline(
                    beats = doubleArrayOf(0.0),
                    bpms = doubleArrayOf(DEFAULT_BPM),
                    times = doubleArrayOf(0.0),
                )
            }

            // Preserve last BPM declared at identical beat using stable sort + overwrite.
            val sorted = valid.sortedBy { it.beat }
            val mergedBeats = DoubleArray(sorted.size)
            val mergedBpms = DoubleArray(sorted.size)
            var count = 0
            for (pt in sorted) {
                if (count > 0 && mergedBeats[count - 1] == pt.beat) {
                    mergedBpms[count - 1] = pt.bpm
                } else {
                    mergedBeats[count] = pt.beat
                    mergedBpms[count] = pt.bpm
                    count++
                }
            }

            val beats = if (count == mergedBeats.size) mergedBeats else mergedBeats.copyOf(count)
            val bpms = if (count == mergedBpms.size) mergedBpms else mergedBpms.copyOf(count)
            val times = DoubleArray(count)

            times[0] = beats[0] * (60.0 / bpms[0])
            for (i in 1 until count) {
                times[i] = times[i - 1] + (beats[i] - beats[i - 1]) * (60.0 / bpms[i - 1])
            }

            // Guarantee beat 0.0 maps to exactly time 0.0 even if multiple negative-beat BPM changes exist.
            if (beats[0] < 0.0 && count > 1) {
                val probe = BpmTimeline(beats, bpms, times)
                val zeroOffset = probe.beatToTime(0.0)
                if (zeroOffset != 0.0) {
                    for (i in 0 until count) {
                        times[i] -= zeroOffset
                    }
                }
            }

            return BpmTimeline(beats, bpms, times)
        }
    }
}
