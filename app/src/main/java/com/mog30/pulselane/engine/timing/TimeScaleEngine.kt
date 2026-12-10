package com.mog30.pulselane.engine.timing

import com.mog30.pulselane.core.model.sonolus.LevelDataEntityJson
import com.mog30.pulselane.core.model.sonolus.LevelDataJson
import com.mog30.pulselane.engine.math.EaseType
import com.mog30.pulselane.engine.math.MathUtils
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.truncate

enum class TransitionStyle(val code: Int) {
    TIMESCALE(0),
    SCROLL(1);

    companion object {
        fun fromCode(code: Int): TransitionStyle? = when (code) {
            0 -> TIMESCALE
            1 -> SCROLL
            else -> null
        }
    }
}

enum class TimelineError(val code: Int) {
    NONE(0),
    REFERENCE(1),
    OWNERSHIP(2),
    CYCLE(3),
    ORDER(4),
    VALUE(5),
}

data class TimeScaleEventSpec(
    val beat: Double,
    val timeScale: Double,
    val skip: Double = 0.0,
    val ease: EaseType = EaseType.NONE,
    val transitionStyle: TransitionStyle = TransitionStyle.TIMESCALE,
    val hideNotes: Boolean = false,
)

data class TimeScaleGroupSpec(
    val name: String,
    val forceNoteSpeed: Double = 0.0,
    val events: List<TimeScaleEventSpec> = emptyList(),
)

/**
 * Preallocated target position for a note or connector endpoint in a [CompiledTimeScaleGroup].
 * `eventIndex == NO_EVENT (-1)` indicates a target time before the first marker.
 */
class MutableTargetPosition(
    var eventIndex: Int = CompiledTimeScaleGroup.NO_EVENT,
    var coordWhole: Double = 0.0,
    var coordFraction: Double = 0.0,
) {
    fun set(eventIndex: Int, whole: Double, fraction: Double) {
        this.eventIndex = eventIndex
        this.coordWhole = whole
        this.coordFraction = fraction
    }

    fun differenceFrom(other: MutableTimePosition): Double =
        (coordWhole - other.whole) + (coordFraction - other.fraction)
}

/**
 * Preallocated per-entity cache of boundary distance within the active run.
 * Mirrors `TrajectoryCache` in `sekai/lib/timescale.py`.
 */
class TrajectoryCache(
    var runRef: Int = UNINITIALIZED_RUN,
    var boundaryDistance: Double = 0.0,
    var targetSide: Int = 0, // -1 earlier run, 0 same run, 1 later run
) {
    fun reset() {
        runRef = UNINITIALIZED_RUN
        boundaryDistance = 0.0
        targetSide = 0
    }

    companion object {
        const val UNINITIALIZED_RUN: Int = Int.MIN_VALUE
    }
}

/**
 * Compiled, flat-array, Zero-GC time-scale group.
 *
 * Exact port of `Sources/sonolus-next-sekai-engine/sekai/lib/timescale.py` supporting:
 * - Constant and eased `TIMESCALE` speed curves (with midpoint splitting and precision-preserving `TimePosition`)
 * - `SCROLL` mode transitions and near-zero speed clamping (`±1e-4`)
 * - Mixed `TIMESCALE` / `SCROLL` runs with Fenwick block jump summaries for O(log R) boundary traversal
 * - Beat-scaled `skip` (`convertedSkip = skip * 60 / bpm`)
 * - `hideNotes` visibility intervals
 * - `forceNoteSpeed` per-group preempt override
 */
class CompiledTimeScaleGroup private constructor(
    val groupIndex: Int,
    val name: String,
    val forceNoteSpeed: Double,
    val effectivePreempt: Double,
    val valid: Boolean,
    val errorCode: TimelineError,
    val hasScroll: Boolean,
    val eventCount: Int,
    private val beats: DoubleArray,
    private val eventStarts: DoubleArray,
    private val eventEnds: DoubleArray,
    private val timeScales: DoubleArray,
    private val convertedSkips: DoubleArray,
    private val easeCodes: IntArray,
    private val transitionStyles: IntArray,
    private val hideNotesFlags: BooleanArray,
    private val posWhole: DoubleArray,
    private val posFrac: DoubleArray,
    private val scrollSkipBase: DoubleArray,
    private val scrollSkipWhole: DoubleArray,
    private val scrollSkipFrac: DoubleArray,
    private val runFirst: IntArray,
    private val runEnd: IntArray,
    private val jumpEnd: IntArray,
    private val jumpRatio: DoubleArray,
    private val jumpForward: DoubleArray,
    private val jumpBackward: DoubleArray,
    private val noteVisibilityStart: DoubleArray,
    private val previousNoteVisibilityEnd: DoubleArray,
    val noteVisibilityEnd: Double,
) {
    // Per-frame prepared state (mutated in-place by prepareFrame, zero allocations).
    var timeValid: Boolean = false
        private set
    var lastUpdated: Double = Double.NaN
        private set
    var currentEvent: Int = NO_EVENT
        private set
    var currentRun: Int = BEFORE_FIRST_RUN
        private set
    var currentSpeed: Double = 1.0
        private set
    var currentConstant: Boolean = true
        private set
    var currentHideNotes: Boolean = false
        private set
    var currentEventStart: Double = Double.NEGATIVE_INFINITY
        private set
    var currentEventEnd: Double = Double.POSITIVE_INFINITY
        private set
    var currentV0: Double = 1.0
        private set
    var currentV1: Double = 1.0
        private set
    var currentEase: EaseType = EaseType.NONE
        private set
    var currentStyle: TransitionStyle = TransitionStyle.TIMESCALE
        private set
    val currentCoordinate: MutableTimePosition = MutableTimePosition()
    var futureGain: Double = 1.0
        private set
    var futureOffset: Double = 0.0
        private set
    var pastGain: Double = 1.0
        private set
    var pastOffset: Double = 0.0
        private set

    // Single-threaded scratch buffers to guarantee Zero-GC on all hot-path methods.
    private val scratchPosA = MutableTimePosition()
    private val scratchPosB = MutableTimePosition()
    private val scratchTarget = MutableTargetPosition()

    fun eventStartAt(index: Int): Double = eventStarts[index]
    fun eventEndAt(index: Int): Double = eventEnds[index]
    fun timeScaleAt(index: Int): Double = timeScales[index]
    fun convertedSkipAt(index: Int): Double = convertedSkips[index]

    /**
     * Binary search for the active marker index at [now].
     * Returns [NO_EVENT] (`-1`) if [now] precedes the first marker (or there are no markers).
     * When multiple markers share the exact same start time, returns the last such marker.
     */
    fun locateTime(now: Double): Int {
        val count = eventCount
        if (count == 0 || now < eventStarts[0]) return NO_EVENT
        if (now >= eventStarts[count - 1]) return count - 1
        var lo = 0
        var hi = count - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (eventStarts[mid] <= now) {
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return hi
    }

    fun eventSpeed(eventIndex: Int, now: Double): Double {
        if (eventIndex < 0) return 1.0
        val next = eventIndex + 1
        if (next >= eventCount) return timeScales[eventIndex]
        return TimeScaleMath.speedAt(
            v0 = timeScales[eventIndex],
            v1 = timeScales[next],
            ease = EaseType.fromCode(easeCodes[eventIndex]),
            start = eventStarts[eventIndex],
            end = eventEnds[eventIndex],
            t = now,
        )
    }

    private fun integral(eventIndex: Int, left: Double, right: Double, compact: Boolean = false): Double {
        if (eventIndex < 0) return right - left
        val next = eventIndex + 1
        if (next >= eventCount) return timeScales[eventIndex] * (right - left)
        val ease = EaseType.fromCode(easeCodes[eventIndex])
        return if (compact) {
            TimeScaleMath.integrateEasedTimes(
                v0 = timeScales[eventIndex],
                v1 = timeScales[next],
                ease = ease,
                start = eventStarts[eventIndex],
                end = eventEnds[eventIndex],
                left = left,
                right = right,
            )
        } else {
            TimeScaleMath.integrateTimes(
                v0 = timeScales[eventIndex],
                v1 = timeScales[next],
                ease = ease,
                start = eventStarts[eventIndex],
                end = eventEnds[eventIndex],
                left = left,
                right = right,
            )
        }
    }

    fun computeCoordinate(eventIndex: Int, now: Double, out: MutableTimePosition) {
        if (eventIndex < 0) {
            out.set(now)
            return
        }
        val next = eventIndex + 1
        if (next < eventCount && (now - eventStarts[eventIndex]) > (eventEnds[eventIndex] - now)) {
            out.set(posWhole[next], posFrac[next])
            out.addInPlace(-convertedSkips[next])
            out.addInPlace(-integral(eventIndex, now, eventEnds[eventIndex], compact = true))
        } else {
            out.set(posWhole[eventIndex], posFrac[eventIndex])
            out.addInPlace(integral(eventIndex, eventStarts[eventIndex], now, compact = true))
        }
    }

    fun locateTarget(hitTime: Double, out: MutableTargetPosition) {
        val ref = locateTime(hitTime)
        computeCoordinate(ref, hitTime, scratchPosA)
        out.set(ref, scratchPosA.whole, scratchPosA.fraction)
    }

    private fun runOf(eventIndex: Int): Int =
        if (eventIndex < 0) BEFORE_FIRST_RUN else runFirst[eventIndex]

    private fun scrollWidth(ref: Int, now: Double, endRef: Int, end: Double): Double {
        var leftBase = 0.0
        var leftWhole = 0.0
        var leftFrac = 0.0
        if (ref >= 0) {
            leftBase = scrollSkipBase[ref]
            leftWhole = scrollSkipWhole[ref]
            leftFrac = scrollSkipFrac[ref]
        }
        var rightBase = 0.0
        var rightWhole = 0.0
        var rightFrac = 0.0
        if (endRef >= 0) {
            rightBase = scrollSkipBase[endRef]
            rightWhole = scrollSkipWhole[endRef]
            rightFrac = scrollSkipFrac[endRef]
        }
        val difference = ((rightBase - leftBase) + (rightWhole - leftWhole)) + (rightFrac - leftFrac)
        return end - now + difference
    }

    private fun timescaleDistance(
        ref: Int,
        now: Double,
        target: MutableTargetPosition,
        hitTime: Double,
    ): Double {
        if (ref == target.eventIndex) {
            return integral(ref, now, hitTime, compact = false)
        }
        computeCoordinate(ref, now, scratchPosA)
        return target.differenceFrom(scratchPosA)
    }

    private fun mixedRunDistance(
        ref: Int,
        now: Double,
        target: MutableTargetPosition,
        hitTime: Double,
        distanceLimit: Double,
    ): Double {
        val reverse = now > hitTime || (now == hitTime && ref > target.eventIndex)
        var leftRef = if (reverse) target.eventIndex else ref
        var left = if (reverse) hitTime else now
        val rightRef = if (reverse) ref else target.eventIndex
        val right = if (reverse) now else hitTime
        val targetRun = runOf(rightRef)

        var totalRatio = 1.0
        var totalForward = 0.0
        var totalBackward = 0.0

        while (runOf(leftRef) != targetRun) {
            val activeRun = runOf(leftRef)
            var boundary = if (activeRun < 0) 0 else runEnd[activeRun]
            var partRatio = 1.0
            var partForward = 0.0
            var partBackward = 0.0
            var indexed = false

            if (leftRef >= 0 && leftRef == activeRun && left == eventStarts[leftRef]) {
                val jEnd = jumpEnd[leftRef]
                if (jEnd >= 0 && jEnd <= targetRun) {
                    partRatio = jumpRatio[leftRef]
                    partForward = jumpForward[leftRef]
                    partBackward = jumpBackward[leftRef]
                    boundary = jEnd
                    indexed = true
                }
            }

            if (!indexed) {
                val endTime = eventStarts[boundary]
                if (leftRef >= 0 && transitionStyles[leftRef] == TransitionStyle.SCROLL.code) {
                    val leftSpeed = clampScrollSpeed(eventSpeed(leftRef, left))
                    val rightSpeed = clampScrollSpeed(eventSpeed(boundary, endTime))
                    val width = scrollWidth(leftRef, left, boundary, endTime)
                    partRatio = leftSpeed / rightSpeed
                    partForward = leftSpeed * width
                    partBackward = rightSpeed * width
                } else {
                    computeCoordinate(leftRef, left, scratchPosA)
                    computeCoordinate(boundary, endTime, scratchPosB)
                    val dist = scratchPosB.difference(scratchPosA)
                    partRatio = 1.0
                    partForward = dist
                    partBackward = dist
                }
            }

            totalForward += totalRatio * partForward
            totalBackward = partBackward + totalBackward / partRatio
            totalRatio *= partRatio

            leftRef = boundary
            left = eventStarts[boundary]
        }

        // Final piece inside targetRun
        val finalRatio: Double
        val finalForward: Double
        val finalBackward: Double
        if (leftRef >= 0 && transitionStyles[leftRef] == TransitionStyle.SCROLL.code) {
            val leftSpeed = clampScrollSpeed(eventSpeed(leftRef, left))
            val rightSpeed = clampScrollSpeed(eventSpeed(rightRef, right))
            val width = scrollWidth(leftRef, left, rightRef, right)
            finalRatio = leftSpeed / rightSpeed
            finalForward = leftSpeed * width
            finalBackward = rightSpeed * width
        } else {
            computeCoordinate(leftRef, left, scratchPosA)
            computeCoordinate(rightRef, right, scratchPosB)
            val dist = scratchPosB.difference(scratchPosA)
            finalRatio = 1.0
            finalForward = dist
            finalBackward = dist
        }
        totalForward += totalRatio * finalForward
        totalBackward = finalBackward + totalBackward / finalRatio

        val value = if (reverse) -totalBackward else totalForward
        return max(-distanceLimit, min(distanceLimit, value))
    }

    fun distanceToTarget(
        ref: Int,
        now: Double,
        target: MutableTargetPosition,
        hitTime: Double,
        distanceLimit: Double = DISTANCE_LIMIT,
    ): Double {
        if (!valid) return clampDistance(hitTime - now, distanceLimit)
        if (hasScroll && runOf(ref) != runOf(target.eventIndex)) {
            return mixedRunDistance(ref, now, target, hitTime, distanceLimit)
        }
        val value = if (ref >= 0 && transitionStyles[ref] == TransitionStyle.SCROLL.code) {
            clampScrollSpeed(eventSpeed(ref, now)) * scrollWidth(ref, now, target.eventIndex, hitTime)
        } else {
            timescaleDistance(ref, now, target, hitTime)
        }
        return clampDistance(value, distanceLimit)
    }

    fun distanceBetween(
        now: Double,
        hitTime: Double,
        distanceLimit: Double = DISTANCE_LIMIT,
    ): Double {
        if (!valid) return clampDistance(hitTime - now, distanceLimit)
        val ref = locateTime(now)
        locateTarget(hitTime, scratchTarget)
        return distanceToTarget(ref, now, scratchTarget, hitTime, distanceLimit)
    }

    /**
     * Normalized approach progress (`0.0` at spawn preempt, `1.0` at hit time).
     */
    fun progress(now: Double, hitTime: Double): Double =
        1.0 - distanceBetween(now, hitTime) / effectivePreempt

    /**
     * Updates cached per-frame group state for [now] with zero allocations.
     */
    fun prepareFrame(now: Double) {
        if (!valid) return
        if (timeValid && lastUpdated == now) return

        val ref = locateTime(now)
        currentEvent = ref
        currentRun = runOf(ref)
        lastUpdated = now
        timeValid = true
        currentSpeed = eventSpeed(ref, now)
        currentEventStart = Double.NEGATIVE_INFINITY
        currentEventEnd = Double.POSITIVE_INFINITY
        currentV0 = 1.0
        currentV1 = 1.0
        currentEase = EaseType.NONE
        currentStyle = TransitionStyle.TIMESCALE
        currentHideNotes = false

        var future = if (eventCount > 0) 0 else NO_EVENT
        if (ref >= 0) {
            currentEventStart = eventStarts[ref]
            currentV0 = timeScales[ref]
            currentV1 = currentV0
            currentEase = EaseType.fromCode(easeCodes[ref])
            currentStyle = if (transitionStyles[ref] == TransitionStyle.SCROLL.code) {
                TransitionStyle.SCROLL
            } else {
                TransitionStyle.TIMESCALE
            }
            currentHideNotes = hideNotesFlags[ref]
            val next = ref + 1
            if (next < eventCount) {
                currentEventEnd = eventEnds[ref]
                currentV1 = timeScales[next]
            } else {
                currentEase = EaseType.NONE
            }
            future = runEnd[currentRun]
        } else if (future >= 0) {
            currentEventEnd = eventStarts[future]
        }

        val isScroll = currentStyle == TransitionStyle.SCROLL
        if (isScroll) {
            currentSpeed = clampScrollSpeed(currentSpeed)
        } else {
            computeCoordinate(ref, now, currentCoordinate)
        }
        currentConstant = currentEase.isInStep || currentV0 == currentV1

        futureGain = 1.0
        futureOffset = 0.0
        pastGain = 1.0
        pastOffset = 0.0

        if (future >= 0) {
            val endStart = eventStarts[future]
            if (isScroll) {
                futureGain = currentSpeed / clampScrollSpeed(timeScales[future])
                futureOffset = currentSpeed * scrollWidth(ref, now, future, endStart)
            } else {
                futureGain = 1.0
                futureOffset = (posWhole[future] - currentCoordinate.whole) + (posFrac[future] - currentCoordinate.fraction)
            }
        }
        if (currentRun >= 0) {
            val startOfRun = eventStarts[currentRun]
            if (isScroll) {
                pastGain = currentSpeed / clampScrollSpeed(timeScales[currentRun])
                pastOffset = currentSpeed * scrollWidth(ref, now, currentRun, startOfRun)
            } else {
                pastGain = 1.0
                pastOffset =
                    (posWhole[currentRun] - currentCoordinate.whole) + (posFrac[currentRun] - currentCoordinate.fraction)
            }
        }
    }

    /**
     * Refreshes [cache] if the active run changed since the last frame.
     * Requires [prepareFrame] to have been called for [now].
     */
    fun prepareTrajectory(
        hitTime: Double,
        target: MutableTargetPosition,
        cache: TrajectoryCache,
        now: Double,
    ) {
        if (!valid) return
        if (!timeValid || lastUpdated != now) {
            prepareFrame(now)
        }
        if (cache.runRef == currentRun) return

        cache.runRef = currentRun
        cache.boundaryDistance = 0.0
        cache.targetSide = 0

        val targetRun = runOf(target.eventIndex)
        if (targetRun != currentRun) {
            val past = targetRun < 0 || (currentRun >= 0 && targetRun < currentRun)
            cache.targetSide = if (past) -1 else 1
            val anchor = if (past) {
                currentRun
            } else {
                if (currentRun < 0) 0 else runEnd[currentRun]
            }
            cache.boundaryDistance = distanceToTarget(
                ref = anchor,
                now = eventStarts[anchor],
                target = target,
                hitTime = hitTime,
            )
        }
    }

    /**
     * Evaluates signed scaled time distance `D(now, hitTime)` using the prepared frame and [cache].
     * 100% Zero-GC and O(1).
     */
    fun evaluateTrajectory(
        hitTime: Double,
        target: MutableTargetPosition,
        cache: TrajectoryCache,
        now: Double,
    ): Double {
        if (!valid) return hitTime - now
        if (!timeValid || lastUpdated != now) {
            prepareFrame(now)
        }
        if (cache.runRef != currentRun) {
            prepareTrajectory(hitTime, target, cache, now)
        }
        if (cache.targetSide == 0) {
            if (target.eventIndex == currentEvent) {
                if (currentStyle == TransitionStyle.SCROLL || currentConstant) {
                    return currentSpeed * (hitTime - now)
                }
                return TimeScaleMath.integrateTimes(
                    v0 = currentV0,
                    v1 = currentV1,
                    ease = currentEase,
                    start = currentEventStart,
                    end = currentEventEnd,
                    left = now,
                    right = hitTime,
                )
            }
            if (currentStyle == TransitionStyle.SCROLL) {
                return currentSpeed * scrollWidth(currentEvent, now, target.eventIndex, hitTime)
            }
            return target.differenceFrom(currentCoordinate)
        }
        return if (cache.targetSide < 0) {
            pastGain * cache.boundaryDistance + pastOffset
        } else {
            futureGain * cache.boundaryDistance + futureOffset
        }
    }

    fun evaluateProgress(
        hitTime: Double,
        target: MutableTargetPosition,
        cache: TrajectoryCache,
        now: Double,
    ): Double = 1.0 - evaluateTrajectory(hitTime, target, cache, now) / effectivePreempt

    /**
     * First time `>= start` when timescale hiding permits notes, or `+Infinity` if permanently hidden.
     */
    fun visibilityStart(start: Double): Double {
        if (!valid || start == Double.POSITIVE_INFINITY) return start
        if (start >= MIN_START_TIME && start >= noteVisibilityEnd) return Double.POSITIVE_INFINITY
        val ref = locateTime(start)
        return if (ref >= 0) max(start, noteVisibilityStart[ref]) else start
    }

    /**
     * Last unhidden interval end strictly before [end], or `-Infinity`.
     */
    fun visibilityEndBefore(end: Double): Double {
        if (!valid || end == Double.NEGATIVE_INFINITY) return end
        val ref = locateTime(end)
        if (ref < 0) return end
        if (eventStarts[ref] < end && !hideNotesFlags[ref]) return end
        return previousNoteVisibilityEnd[ref]
    }

    companion object {
        const val NO_EVENT: Int = -1
        const val BEFORE_FIRST_RUN: Int = -1
        const val MIN_START_TIME: Double = -2.0
        const val DISTANCE_LIMIT: Double = 1e20
        const val SCROLL_SKIP_BLOCK: Double = 64.0

        fun clampScrollSpeed(value: Double): Double =
            if (value < 0.0) min(value, -1e-4) else max(value, 1e-4)

        fun clampDistance(value: Double, limit: Double = DISTANCE_LIMIT): Double =
            max(-limit, min(limit, value))

        fun invalidGroup(
            groupIndex: Int,
            name: String,
            forceNoteSpeed: Double,
            effectivePreempt: Double,
            errorCode: TimelineError,
        ): CompiledTimeScaleGroup = CompiledTimeScaleGroup(
            groupIndex = groupIndex,
            name = name,
            forceNoteSpeed = forceNoteSpeed,
            effectivePreempt = effectivePreempt,
            valid = false,
            errorCode = errorCode,
            hasScroll = false,
            eventCount = 0,
            beats = DoubleArray(0),
            eventStarts = DoubleArray(0),
            eventEnds = DoubleArray(0),
            timeScales = DoubleArray(0),
            convertedSkips = DoubleArray(0),
            easeCodes = IntArray(0),
            transitionStyles = IntArray(0),
            hideNotesFlags = BooleanArray(0),
            posWhole = DoubleArray(0),
            posFrac = DoubleArray(0),
            scrollSkipBase = DoubleArray(0),
            scrollSkipWhole = DoubleArray(0),
            scrollSkipFrac = DoubleArray(0),
            runFirst = IntArray(0),
            runEnd = IntArray(0),
            jumpEnd = IntArray(0),
            jumpRatio = DoubleArray(0),
            jumpForward = DoubleArray(0),
            jumpBackward = DoubleArray(0),
            noteVisibilityStart = DoubleArray(0),
            previousNoteVisibilityEnd = DoubleArray(0),
            noteVisibilityEnd = Double.POSITIVE_INFINITY,
        )

        fun compile(
            groupIndex: Int,
            spec: TimeScaleGroupSpec,
            bpmTimeline: BpmTimeline,
            defaultPreempt: Double,
            approachStart: Double = 0.0,
            compensateFixedCover: Boolean = false,
        ): CompiledTimeScaleGroup {
            val effectivePreempt = if (spec.forceNoteSpeed > 0.0) {
                MathUtils.preemptTime(spec.forceNoteSpeed, approachStart, compensateFixedCover)
            } else {
                defaultPreempt
            }

            val n = spec.events.size
            val beats = DoubleArray(n)
            val eventStarts = DoubleArray(n)
            val eventEnds = DoubleArray(n)
            val timeScales = DoubleArray(n)
            val convertedSkips = DoubleArray(n)
            val easeCodes = IntArray(n)
            val transitionStyles = IntArray(n)
            val hideNotesFlags = BooleanArray(n)
            val posWhole = DoubleArray(n)
            val posFrac = DoubleArray(n)
            val scrollSkipBase = DoubleArray(n)
            val scrollSkipWhole = DoubleArray(n)
            val scrollSkipFrac = DoubleArray(n)
            val runFirst = IntArray(n)
            val runEnd = IntArray(n) { NO_EVENT }
            val prevRun = IntArray(n) { NO_EVENT }
            val jumpEnd = IntArray(n) { NO_EVENT }
            val jumpWidth = IntArray(n)
            val jumpRatio = DoubleArray(n) { 1.0 }
            val jumpForward = DoubleArray(n)
            val jumpBackward = DoubleArray(n)
            val noteVisibilityStart = DoubleArray(n)
            val previousNoteVisibilityEnd = DoubleArray(n)

            var previousTime = Double.NEGATIVE_INFINITY
            var hidden = false
            var noteVisibilityEnd = Double.NEGATIVE_INFINITY
            var hasScroll = false

            // Pass 1: validate, convert beats -> times, convert skips, build visibility end.
            for (i in 0 until n) {
                val ev = spec.events[i]
                if (
                    !ev.beat.isFinite() ||
                    !ev.timeScale.isFinite() ||
                    !ev.skip.isFinite() ||
                    ev.ease.overshoot() != 0.0
                ) {
                    return invalidGroup(groupIndex, spec.name, spec.forceNoteSpeed, effectivePreempt, TimelineError.VALUE)
                }

                val convertedTime = bpmTimeline.beatToTime(ev.beat)
                if (!convertedTime.isFinite()) {
                    return invalidGroup(groupIndex, spec.name, spec.forceNoteSpeed, effectivePreempt, TimelineError.VALUE)
                }
                if (convertedTime < previousTime) {
                    return invalidGroup(groupIndex, spec.name, spec.forceNoteSpeed, effectivePreempt, TimelineError.ORDER)
                }

                if (!hidden && convertedTime > previousTime) {
                    noteVisibilityEnd = convertedTime
                }
                previousNoteVisibilityEnd[i] = noteVisibilityEnd
                hidden = ev.hideNotes

                var convertedSkip = 0.0
                if (ev.skip != 0.0) {
                    val bpm = bpmTimeline.beatToBpm(ev.beat)
                    if (!bpm.isFinite() || bpm <= 0.0) {
                        return invalidGroup(groupIndex, spec.name, spec.forceNoteSpeed, effectivePreempt, TimelineError.VALUE)
                    }
                    convertedSkip = ev.skip * (60.0 / bpm)
                }

                beats[i] = ev.beat
                eventStarts[i] = convertedTime
                eventEnds[i] = convertedTime
                if (i > 0) {
                    eventEnds[i - 1] = convertedTime
                }
                timeScales[i] = ev.timeScale
                convertedSkips[i] = convertedSkip
                easeCodes[i] = ev.ease.code
                transitionStyles[i] = ev.transitionStyle.code
                hideNotesFlags[i] = ev.hideNotes
                if (ev.transitionStyle == TransitionStyle.SCROLL) {
                    hasScroll = true
                }
                previousTime = convertedTime
            }

            if (!hidden) {
                noteVisibilityEnd = Double.POSITIVE_INFINITY
            } else if (noteVisibilityEnd <= MIN_START_TIME) {
                noteVisibilityEnd = Double.NEGATIVE_INFINITY
            }

            // Pass 2: backward visibility start pass.
            var visStart = Double.POSITIVE_INFINITY
            for (i in n - 1 downTo 0) {
                if (!hideNotesFlags[i] && (i + 1 >= n || eventEnds[i] > eventStarts[i])) {
                    visStart = eventStarts[i]
                }
                noteVisibilityStart[i] = visStart
            }

            // Pass 3: accumulate scaled positions, scroll skips, and contiguous runs.
            var activeRun = NO_EVENT
            var previousRun = BEFORE_FIRST_RUN
            var runCount = 0

            for (i in 0 until n) {
                if (hasScroll) {
                    var base = 0.0
                    var prevSkip = TimePosition.ZERO
                    if (i > 0) {
                        base = scrollSkipBase[i - 1]
                        prevSkip = TimePosition(scrollSkipWhole[i - 1], scrollSkipFrac[i - 1])
                    }
                    val skip = convertedSkips[i] / clampScrollSpeed(timeScales[i])
                    val wholeBlock = truncate(skip / SCROLL_SKIP_BLOCK) * SCROLL_SKIP_BLOCK
                    val prefix = prevSkip.add(skip - wholeBlock)
                    val carry = truncate(prefix.whole / SCROLL_SKIP_BLOCK) * SCROLL_SKIP_BLOCK
                    scrollSkipBase[i] = base + wholeBlock + carry
                    scrollSkipWhole[i] = prefix.whole - carry
                    scrollSkipFrac[i] = prefix.fraction
                }

                val pos = if (i == 0) {
                    TimePosition.of(eventStarts[0]).add(convertedSkips[0])
                } else {
                    val prev = TimePosition(posWhole[i - 1], posFrac[i - 1])
                    val prevIntegral = TimeScaleMath.integrateEasedTimes(
                        v0 = timeScales[i - 1],
                        v1 = timeScales[i],
                        ease = EaseType.fromCode(easeCodes[i - 1]),
                        start = eventStarts[i - 1],
                        end = eventEnds[i - 1],
                        left = eventStarts[i - 1],
                        right = eventEnds[i - 1],
                    )
                    prev.add(prevIntegral).add(convertedSkips[i])
                }
                posWhole[i] = pos.whole
                posFrac[i] = pos.fraction

                if (activeRun == NO_EVENT || transitionStyles[i] != transitionStyles[activeRun]) {
                    if (activeRun >= 0) {
                        runEnd[activeRun] = i
                        previousRun = activeRun
                    }
                    activeRun = i
                    runCount++
                    runEnd[i] = NO_EVENT
                }
                runFirst[i] = activeRun
                prevRun[i] = previousRun
            }

            val group = CompiledTimeScaleGroup(
                groupIndex = groupIndex,
                name = spec.name,
                forceNoteSpeed = spec.forceNoteSpeed,
                effectivePreempt = effectivePreempt,
                valid = true,
                errorCode = TimelineError.NONE,
                hasScroll = hasScroll,
                eventCount = n,
                beats = beats,
                eventStarts = eventStarts,
                eventEnds = eventEnds,
                timeScales = timeScales,
                convertedSkips = convertedSkips,
                easeCodes = easeCodes,
                transitionStyles = transitionStyles,
                hideNotesFlags = hideNotesFlags,
                posWhole = posWhole,
                posFrac = posFrac,
                scrollSkipBase = scrollSkipBase,
                scrollSkipWhole = scrollSkipWhole,
                scrollSkipFrac = scrollSkipFrac,
                runFirst = runFirst,
                runEnd = runEnd,
                jumpEnd = jumpEnd,
                jumpRatio = jumpRatio,
                jumpForward = jumpForward,
                jumpBackward = jumpBackward,
                noteVisibilityStart = noteVisibilityStart,
                previousNoteVisibilityEnd = previousNoteVisibilityEnd,
                noteVisibilityEnd = noteVisibilityEnd,
            )

            // Pass 4: Fenwick jump index for mixed TIMESCALE/SCROLL runs.
            if (hasScroll && activeRun >= 0) {
                var run = activeRun
                var ordinal = runCount
                while (run >= 0) {
                    var width = 1
                    var divisor = ordinal
                    while (divisor % 2 == 0) {
                        width *= 2
                        divisor /= 2
                    }
                    val endIdx = runEnd[run]
                    jumpEnd[run] = endIdx
                    jumpWidth[run] = 0
                    jumpRatio[run] = 1.0
                    jumpForward[run] = 0.0
                    jumpBackward[run] = 0.0

                    if (endIdx >= 0) {
                        val startT = eventStarts[run]
                        val endT = eventStarts[endIdx]
                        var rRatio: Double
                        var rForward: Double
                        var rBackward: Double
                        if (transitionStyles[run] == TransitionStyle.SCROLL.code) {
                            val leftSpeed = clampScrollSpeed(group.eventSpeed(run, startT))
                            val rightSpeed = clampScrollSpeed(group.eventSpeed(endIdx, endT))
                            val w = group.scrollWidth(run, startT, endIdx, endT)
                            rRatio = leftSpeed / rightSpeed
                            rForward = leftSpeed * w
                            rBackward = rightSpeed * w
                        } else {
                            val dist = (posWhole[endIdx] - posWhole[run]) + (posFrac[endIdx] - posFrac[run])
                            rRatio = 1.0
                            rForward = dist
                            rBackward = dist
                        }

                        var curWidth = 1
                        var curEnd = endIdx
                        while (curWidth < width && jumpEnd[curEnd] >= 0) {
                            val nextRatio = jumpRatio[curEnd]
                            val nextForward = jumpForward[curEnd]
                            val nextBackward = jumpBackward[curEnd]
                            rForward += rRatio * nextForward
                            rBackward = nextBackward + rBackward / nextRatio
                            rRatio *= nextRatio
                            curWidth += jumpWidth[curEnd]
                            curEnd = jumpEnd[curEnd]
                        }

                        jumpRatio[run] = rRatio
                        jumpForward[run] = rForward
                        jumpBackward[run] = rBackward
                        jumpWidth[run] = curWidth
                        jumpEnd[run] = curEnd
                    }

                    run = prevRun[run]
                    ordinal--
                }
            }

            return group
        }
    }
}

/**
 * Container of all compiled [CompiledTimeScaleGroup]s in a level.
 *
 * Hot-path methods accept integer `groupIndex` (`-1` for default identity group)
 * and perform zero heap allocations.
 */
class TimeScaleEngine private constructor(
    private val groups: Array<CompiledTimeScaleGroup>,
    private val groupNameToIndex: Map<String, Int>,
    val defaultPreempt: Double,
    val disableTimescale: Boolean,
) {
    val groupCount: Int
        get() = groups.size

    fun groupIndexOf(name: String?): Int {
        if (name == null) return DEFAULT_GROUP_INDEX
        return groupNameToIndex[name] ?: DEFAULT_GROUP_INDEX
    }

    fun groupAt(groupIndex: Int): CompiledTimeScaleGroup? =
        if (groupIndex in groups.indices) groups[groupIndex] else null

    fun effectivePreempt(groupIndex: Int): Double =
        if (groupIndex in groups.indices) groups[groupIndex].effectivePreempt else defaultPreempt

    fun isNotesHidden(groupIndex: Int): Boolean {
        if (disableTimescale || groupIndex !in groups.indices) return false
        return groups[groupIndex].currentHideNotes
    }

    fun prepareAll(now: Double) {
        if (disableTimescale) return
        for (i in groups.indices) {
            groups[i].prepareFrame(now)
        }
    }

    fun prepareGroup(groupIndex: Int, now: Double) {
        if (disableTimescale || groupIndex !in groups.indices) return
        groups[groupIndex].prepareFrame(now)
    }

    fun locateTarget(groupIndex: Int, hitTime: Double, out: MutableTargetPosition) {
        if (disableTimescale || groupIndex !in groups.indices) {
            val w = truncate(hitTime)
            out.set(CompiledTimeScaleGroup.NO_EVENT, w, hitTime - w)
            return
        }
        groups[groupIndex].locateTarget(hitTime, out)
    }

    fun prepareTrajectory(
        groupIndex: Int,
        hitTime: Double,
        target: MutableTargetPosition,
        cache: TrajectoryCache,
        now: Double,
    ) {
        if (disableTimescale || groupIndex !in groups.indices) return
        groups[groupIndex].prepareTrajectory(hitTime, target, cache, now)
    }

    fun evaluateTrajectory(
        groupIndex: Int,
        hitTime: Double,
        target: MutableTargetPosition,
        cache: TrajectoryCache,
        now: Double,
    ): Double {
        if (disableTimescale || groupIndex !in groups.indices) {
            return hitTime - now
        }
        return groups[groupIndex].evaluateTrajectory(hitTime, target, cache, now)
    }

    fun evaluateProgress(
        groupIndex: Int,
        hitTime: Double,
        target: MutableTargetPosition,
        cache: TrajectoryCache,
        now: Double,
    ): Double {
        val preempt = effectivePreempt(groupIndex)
        return 1.0 - evaluateTrajectory(groupIndex, hitTime, target, cache, now) / preempt
    }

    fun distanceBetween(
        groupIndex: Int,
        now: Double,
        hitTime: Double,
        distanceLimit: Double = CompiledTimeScaleGroup.DISTANCE_LIMIT,
    ): Double {
        if (disableTimescale || groupIndex !in groups.indices) {
            return CompiledTimeScaleGroup.clampDistance(hitTime - now, distanceLimit)
        }
        return groups[groupIndex].distanceBetween(now, hitTime, distanceLimit)
    }

    fun progress(groupIndex: Int, now: Double, hitTime: Double): Double {
        val preempt = effectivePreempt(groupIndex)
        return 1.0 - distanceBetween(groupIndex, now, hitTime) / preempt
    }

    companion object {
        const val DEFAULT_GROUP_INDEX: Int = -1
        const val ARCHETYPE_TIMESCALE_GROUP = "#TIMESCALE_GROUP"
        const val ARCHETYPE_TIMESCALE_CHANGE = "#TIMESCALE_CHANGE"

        const val KEY_FIRST = "first"
        const val KEY_NEXT = "next"
        const val KEY_FORCE_NOTE_SPEED = "forceNoteSpeed"
        const val KEY_BEAT = "#BEAT"
        const val KEY_TIMESCALE = "#TIMESCALE"
        const val KEY_TIMESCALE_SKIP = "#TIMESCALE_SKIP"
        const val KEY_TIMESCALE_GROUP = "#TIMESCALE_GROUP"
        const val KEY_TIMESCALE_EASE = "#TIMESCALE_EASE"
        const val KEY_TRANSITION_STYLE = "transitionStyle"
        const val KEY_HIDE_NOTES = "hideNotes"

        fun fromSpecs(
            specs: List<TimeScaleGroupSpec>,
            bpmTimeline: BpmTimeline,
            userNoteSpeed: Double,
            approachStart: Double = 0.0,
            compensateFixedCover: Boolean = false,
            disableTimescale: Boolean = false,
        ): TimeScaleEngine {
            val defaultPreempt = MathUtils.preemptTime(userNoteSpeed, approachStart, compensateFixedCover)
            val nameToIndex = HashMap<String, Int>(specs.size * 2)
            val compiled = Array(specs.size) { idx ->
                val spec = specs[idx]
                nameToIndex[spec.name] = idx
                CompiledTimeScaleGroup.compile(
                    groupIndex = idx,
                    spec = spec,
                    bpmTimeline = bpmTimeline,
                    defaultPreempt = defaultPreempt,
                    approachStart = approachStart,
                    compensateFixedCover = compensateFixedCover,
                )
            }
            return TimeScaleEngine(
                groups = compiled,
                groupNameToIndex = nameToIndex,
                defaultPreempt = defaultPreempt,
                disableTimescale = disableTimescale,
            )
        }

        fun fromLevelData(
            levelData: LevelDataJson,
            bpmTimeline: BpmTimeline,
            userNoteSpeed: Double,
            approachStart: Double = 0.0,
            compensateFixedCover: Boolean = false,
            disableTimescale: Boolean = false,
        ): TimeScaleEngine {
            val defaultPreempt = MathUtils.preemptTime(userNoteSpeed, approachStart, compensateFixedCover)

            val groupEntities = ArrayList<LevelDataEntityJson>()
            val changesByName = HashMap<String, LevelDataEntityJson>()
            val changesByGroupRef = HashMap<String, MutableList<LevelDataEntityJson>>()

            for (entity in levelData.entities) {
                when (entity.archetype) {
                    ARCHETYPE_TIMESCALE_GROUP -> groupEntities.add(entity)
                    ARCHETYPE_TIMESCALE_CHANGE -> {
                        val name = entity.name
                        if (!name.isNullOrEmpty()) {
                            changesByName[name] = entity
                        }
                        val groupRef = entity.getRef(KEY_TIMESCALE_GROUP)
                        if (!groupRef.isNullOrEmpty()) {
                            changesByGroupRef.getOrPut(groupRef) { ArrayList() }.add(entity)
                        }
                    }
                }
            }

            val nameToIndex = HashMap<String, Int>(groupEntities.size * 2)
            val compiledList = ArrayList<CompiledTimeScaleGroup>(groupEntities.size)
            val claimedByGroup = HashMap<String, Int>()

            for (idx in groupEntities.indices) {
                val groupEntity = groupEntities[idx]
                val groupName = groupEntity.name ?: "#group_$idx"
                nameToIndex[groupName] = idx
                val forceNoteSpeed = groupEntity.getValue(KEY_FORCE_NOTE_SPEED) ?: 0.0
                val effectivePreempt = if (forceNoteSpeed > 0.0) {
                    MathUtils.preemptTime(forceNoteSpeed, approachStart, compensateFixedCover)
                } else {
                    defaultPreempt
                }

                val firstRef = groupEntity.getRef(KEY_FIRST)
                if (firstRef != null) {
                    val events = ArrayList<TimeScaleEventSpec>()
                    val visited = HashSet<String>()
                    var ref: String? = firstRef
                    var error: TimelineError? = null

                    while (ref != null) {
                        val change = changesByName[ref]
                        if (change == null) {
                            error = TimelineError.REFERENCE
                            break
                        }
                        if (!visited.add(ref)) {
                            error = TimelineError.CYCLE
                            break
                        }
                        val prevOwner = claimedByGroup.putIfAbsent(ref, idx)
                        if (prevOwner != null && prevOwner != idx) {
                            error = TimelineError.OWNERSHIP
                            break
                        }
                        val declaredGroup = change.getRef(KEY_TIMESCALE_GROUP)
                        if (declaredGroup != null && declaredGroup != groupName) {
                            error = TimelineError.OWNERSHIP
                            break
                        }
                        val parsed = parseEventSpec(change)
                        if (parsed == null) {
                            error = TimelineError.VALUE
                            break
                        }
                        events.add(parsed)
                        ref = change.getRef(KEY_NEXT)
                    }

                    if (error != null) {
                        compiledList.add(
                            CompiledTimeScaleGroup.invalidGroup(
                                groupIndex = idx,
                                name = groupName,
                                forceNoteSpeed = forceNoteSpeed,
                                effectivePreempt = effectivePreempt,
                                errorCode = error,
                            ),
                        )
                    } else {
                        compiledList.add(
                            CompiledTimeScaleGroup.compile(
                                groupIndex = idx,
                                spec = TimeScaleGroupSpec(groupName, forceNoteSpeed, events),
                                bpmTimeline = bpmTimeline,
                                defaultPreempt = defaultPreempt,
                                approachStart = approachStart,
                                compensateFixedCover = compensateFixedCover,
                            ),
                        )
                    }
                } else {
                    // Fallback for charts that attach #TIMESCALE_GROUP without first/next links.
                    val fallbackEntities = changesByGroupRef[groupName].orEmpty()
                        .sortedBy { it.getValue(KEY_BEAT) ?: 0.0 }
                    val events = ArrayList<TimeScaleEventSpec>(fallbackEntities.size)
                    var invalid = false
                    for (change in fallbackEntities) {
                        val parsed = parseEventSpec(change)
                        if (parsed == null) {
                            invalid = true
                            break
                        }
                        events.add(parsed)
                    }
                    if (invalid) {
                        compiledList.add(
                            CompiledTimeScaleGroup.invalidGroup(
                                groupIndex = idx,
                                name = groupName,
                                forceNoteSpeed = forceNoteSpeed,
                                effectivePreempt = effectivePreempt,
                                errorCode = TimelineError.VALUE,
                            ),
                        )
                    } else {
                        compiledList.add(
                            CompiledTimeScaleGroup.compile(
                                groupIndex = idx,
                                spec = TimeScaleGroupSpec(groupName, forceNoteSpeed, events),
                                bpmTimeline = bpmTimeline,
                                defaultPreempt = defaultPreempt,
                                approachStart = approachStart,
                                compensateFixedCover = compensateFixedCover,
                            ),
                        )
                    }
                }
            }

            return TimeScaleEngine(
                groups = compiledList.toTypedArray(),
                groupNameToIndex = nameToIndex,
                defaultPreempt = defaultPreempt,
                disableTimescale = disableTimescale,
            )
        }

        private fun parseEventSpec(entity: LevelDataEntityJson): TimeScaleEventSpec? {
            val beat = entity.getValue(KEY_BEAT) ?: 0.0
            val timeScale = entity.getValue(KEY_TIMESCALE) ?: 1.0
            val skip = entity.getValue(KEY_TIMESCALE_SKIP) ?: 0.0
            val rawEase = entity.getValue(KEY_TIMESCALE_EASE) ?: 0.0
            val rawTransition = entity.getValue(KEY_TRANSITION_STYLE) ?: 0.0
            val rawHide = entity.getValue(KEY_HIDE_NOTES) ?: 0.0

            if (!rawEase.isFinite() || rawEase != truncate(rawEase)) return null
            val easeInt = rawEase.toInt()
            if (easeInt !in 0..EaseType.OUT_IN_STEP.code) return null
            val ease = EaseType.fromCode(easeInt)
            if (ease.overshoot() != 0.0) return null

            if (!rawTransition.isFinite() || rawTransition != truncate(rawTransition)) return null
            val transitionStyle = TransitionStyle.fromCode(rawTransition.toInt()) ?: return null

            return TimeScaleEventSpec(
                beat = beat,
                timeScale = timeScale,
                skip = skip,
                ease = ease,
                transitionStyle = transitionStyle,
                hideNotes = abs(rawHide) > 0.0,
            )
        }
    }
}
