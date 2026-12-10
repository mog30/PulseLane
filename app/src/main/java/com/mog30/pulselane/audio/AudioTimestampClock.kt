package com.mog30.pulselane.audio

import com.mog30.pulselane.renderer.gl.PlaybackClock
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * High-precision, drift-compensated [PlaybackClock] anchored to hardware `AudioTrack.getTimestamp()`.
 *
 * Bridges the lead-in phase (`songTime < 0`) seamlessly into active BGM playback (`songTime >= 0`),
 * applies `bgmOffsetSeconds` and user calibration `audioOffsetSeconds`, and filters hardware
 * timestamp jitter with an exponential PLL while preventing backward time jumps.
 */
class AudioTimestampClock(
    private val nanoTimeProvider: () -> Long = System::nanoTime,
    val bgmOffsetSeconds: Double = 0.0,
    audioOffsetSeconds: Double = 0.0,
    val playbackRate: Double = 1.0,
) : PlaybackClock {

    private val lock = Any()

    @Volatile
    var audioOffsetSeconds: Double = audioOffsetSeconds

    @Volatile
    private var paused: Boolean = true

    private var baseAnchorSongTime: Double = 0.0
    private var baseAnchorNano: Long = 0L
    private var pausedSongTime: Double = 0.0
    private var lastReturnedSongTime: Double = Double.NEGATIVE_INFINITY
    private var hasHardwareAnchor: Boolean = false

    fun reset(startSongTimeSeconds: Double = -DEFAULT_LEAD_IN_SECONDS) {
        synchronized(lock) {
            val now = nanoTimeProvider()
            baseAnchorSongTime = startSongTimeSeconds
            baseAnchorNano = now
            pausedSongTime = startSongTimeSeconds
            lastReturnedSongTime = startSongTimeSeconds
            hasHardwareAnchor = false
            paused = true
        }
    }

    fun start(startSongTimeSeconds: Double = -DEFAULT_LEAD_IN_SECONDS) {
        synchronized(lock) {
            val now = nanoTimeProvider()
            baseAnchorSongTime = startSongTimeSeconds
            baseAnchorNano = now
            pausedSongTime = startSongTimeSeconds
            lastReturnedSongTime = startSongTimeSeconds
            hasHardwareAnchor = false
            paused = false
        }
    }

    fun pause() {
        synchronized(lock) {
            if (paused) return
            pausedSongTime = computeRawSongTimeLocked(nanoTimeProvider())
            lastReturnedSongTime = pausedSongTime
            paused = true
        }
    }

    fun resume() {
        synchronized(lock) {
            if (!paused) return
            val now = nanoTimeProvider()
            baseAnchorSongTime = pausedSongTime
            baseAnchorNano = now
            hasHardwareAnchor = false
            paused = false
        }
    }

    fun seekTo(songTimeSeconds: Double) {
        synchronized(lock) {
            val now = nanoTimeProvider()
            baseAnchorSongTime = songTimeSeconds
            baseAnchorNano = now
            pausedSongTime = songTimeSeconds
            lastReturnedSongTime = songTimeSeconds
            hasHardwareAnchor = false
        }
    }

    /**
     * Incorporates a hardware `AudioTimestamp` reading (`framePosition` presented at `timestampNano`).
     *
     * @param audioStreamSeconds Hardware playback position in seconds (`framePosition / sampleRate`).
     * @param timestampNano Monotonic `System.nanoTime()` at which that audio frame hit the DAC.
     */
    fun updateHardwareTimestamp(audioStreamSeconds: Double, timestampNano: Long) {
        if (!audioStreamSeconds.isFinite() || audioStreamSeconds < 0.0) return
        synchronized(lock) {
            if (paused) return
            val nowNano = nanoTimeProvider()
            val measuredSongTime =
                audioStreamSeconds - bgmOffsetSeconds - audioOffsetSeconds +
                    ((nowNano - timestampNano) / 1_000_000_000.0) * playbackRate

            if (!hasHardwareAnchor) {
                baseAnchorSongTime = measuredSongTime
                baseAnchorNano = nowNano
                hasHardwareAnchor = true
                return
            }

            val predictedSongTime = computeRawSongTimeLocked(nowNano)
            val drift = measuredSongTime - predictedSongTime
            val corrected = if (abs(drift) > HARD_SYNC_THRESHOLD_SECONDS) {
                measuredSongTime
            } else {
                predictedSongTime + drift * PLL_SMOOTHING_ALPHA
            }
            baseAnchorSongTime = corrected
            baseAnchorNano = nowNano
        }
    }

    override fun currentSongTimeSeconds(): Double {
        synchronized(lock) {
            if (paused) return pausedSongTime
            val raw = computeRawSongTimeLocked(nanoTimeProvider())
            // Keep monotonic forward progress across small PLL adjustments (allow large backward only on seek/reset)
            val clamped = if (lastReturnedSongTime.isFinite() && raw < lastReturnedSongTime) {
                lastReturnedSongTime
            } else {
                raw
            }
            lastReturnedSongTime = clamped
            return clamped
        }
    }

    override fun isPaused(): Boolean = paused

    /**
     * Current target position in the raw BGM audio file (seconds >= 0 means BGM should be audible).
     */
    fun currentBgmTrackPositionSeconds(): Double =
        currentSongTimeSeconds() + bgmOffsetSeconds + audioOffsetSeconds

    private fun computeRawSongTimeLocked(nowNano: Long): Double {
        val elapsedSeconds = ((nowNano - baseAnchorNano) / 1_000_000_000.0) * playbackRate
        return baseAnchorSongTime + elapsedSeconds
    }

    companion object {
        const val DEFAULT_LEAD_IN_SECONDS: Double = 1.5
        private const val PLL_SMOOTHING_ALPHA: Double = 0.12
        private const val HARD_SYNC_THRESHOLD_SECONDS: Double = 0.045
    }
}

/**
 * Pure-JVM metronome tap calibration helper computing recommended `audioOffsetMs`
 * and player timing jitter from rhythmic calibration taps.
 */
class OffsetCalibrator(
    val beatIntervalSeconds: Double = 0.5, // 120 BPM
) {
    private val rawErrorsMs = DoubleArray(MAX_SAMPLES)
    var sampleCount: Int = 0
        private set

    fun reset() {
        sampleCount = 0
    }

    /**
     * Records a tap at [tapTimeSeconds] relative to the metronome grid (`k * beatIntervalSeconds`)
     * and returns the wrapped signed error in milliseconds (`+` = late, `-` = early).
     */
    fun recordTap(tapTimeSeconds: Double): Double {
        val nearestBeat = floor(tapTimeSeconds / beatIntervalSeconds + 0.5)
        val expectedTime = nearestBeat * beatIntervalSeconds
        val errorMs = (tapTimeSeconds - expectedTime) * 1000.0
        if (abs(errorMs) <= MAX_VALID_ERROR_MS && sampleCount < MAX_SAMPLES) {
            rawErrorsMs[sampleCount++] = errorMs
        }
        return errorMs
    }

    fun computeResult(): CalibrationResult {
        if (sampleCount == 0) {
            return CalibrationResult(recommendedOffsetMs = 0, meanErrorMs = 0.0, jitterStdDevMs = 0.0, validSamples = 0)
        }
        val sorted = rawErrorsMs.copyOf(sampleCount).apply { sort() }
        val median = if (sorted.size % 2 == 1) {
            sorted[sorted.size / 2]
        } else {
            (sorted[sorted.size / 2 - 1] + sorted[sorted.size / 2]) * 0.5
        }

        // Filter outliers farther than 60ms from median when >= 4 samples exist
        var sum = 0.0
        var count = 0
        for (v in sorted) {
            if (sorted.size < 4 || abs(v - median) <= OUTLIER_WINDOW_MS) {
                sum += v
                count++
            }
        }
        val mean = if (count > 0) sum / count else median
        var sqSum = 0.0
        for (v in sorted) {
            if (sorted.size < 4 || abs(v - median) <= OUTLIER_WINDOW_MS) {
                val d = v - mean
                sqSum += d * d
            }
        }
        val stdDev = if (count > 1) sqrt(sqSum / count) else 0.0

        return CalibrationResult(
            recommendedOffsetMs = mean.roundToInt(),
            meanErrorMs = mean,
            jitterStdDevMs = stdDev,
            validSamples = count,
        )
    }

    data class CalibrationResult(
        val recommendedOffsetMs: Int,
        val meanErrorMs: Double,
        val jitterStdDevMs: Double,
        val validSamples: Int,
    )

    companion object {
        private const val MAX_SAMPLES = 64
        private const val MAX_VALID_ERROR_MS = 180.0
        private const val OUTLIER_WINDOW_MS = 60.0
    }
}
