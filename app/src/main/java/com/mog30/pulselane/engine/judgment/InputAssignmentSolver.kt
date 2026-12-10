package com.mog30.pulselane.engine.judgment

import com.mog30.pulselane.engine.layout.MutableHitbox
import com.mog30.pulselane.engine.layout.MutableQuad
import com.mog30.pulselane.engine.math.MathUtils
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Preallocated touch snapshot in Sonolus screen coordinates (`x` in `[-aspect, +aspect]`, `y` in `[-1, +1]`).
 */
class MutableTouch(
    var id: Int = 0,
    var x: Double = 0.0,
    var y: Double = 0.0,
    var prevX: Double = 0.0,
    var prevY: Double = 0.0,
    var startX: Double = 0.0,
    var startY: Double = 0.0,
    var deltaX: Double = 0.0,
    var deltaY: Double = 0.0,
    var time: Double = 0.0,
    var startTime: Double = 0.0,
    var speed: Double = 0.0,
    var angle: Double = 0.0,
    var started: Boolean = false,
    var ended: Boolean = false,
) {
    fun setFrom(other: MutableTouch) {
        id = other.id
        x = other.x
        y = other.y
        prevX = other.prevX
        prevY = other.prevY
        startX = other.startX
        startY = other.startY
        deltaX = other.deltaX
        deltaY = other.deltaY
        time = other.time
        startTime = other.startTime
        speed = other.speed
        angle = other.angle
        started = other.started
        ended = other.ended
    }

    fun setMotion(
        id: Int,
        x: Double,
        y: Double,
        prevX: Double,
        prevY: Double,
        startX: Double,
        startY: Double,
        time: Double,
        startTime: Double,
        dt: Double,
        started: Boolean,
        ended: Boolean,
    ) {
        this.id = id
        this.x = x
        this.y = y
        this.prevX = prevX
        this.prevY = prevY
        this.startX = startX
        this.startY = startY
        this.deltaX = x - prevX
        this.deltaY = y - prevY
        this.time = time
        this.startTime = startTime
        val safeDt = max(dt, 1e-4)
        this.speed = hypot(deltaX, deltaY) / safeDt
        this.angle = if (deltaX == 0.0 && deltaY == 0.0) 0.0 else atan2(deltaY, deltaX)
        this.started = started
        this.ended = ended
    }
}

/**
 * Preallocated candidate descriptor passed into [InputAssignmentSolver] for tap/release conflict resolution.
 */
class InputNoteCandidate(
    var noteId: Int = -1,
    var kind: NoteKind = NoteKind.NORM_TAP,
    var targetTime: Double = 0.0,
    var windowStart: Double = 0.0,
    var windowEnd: Double = 0.0,
    val hitbox: MutableHitbox = MutableHitbox(),
    var capturedTouchId: Int = NO_TOUCH_ID,
    var capturedTouchTime: Double = 0.0,
    var activeConnectorBounds: MutableQuad? = null,
) {
    fun reset() {
        noteId = -1
        kind = NoteKind.NORM_TAP
        targetTime = 0.0
        windowStart = 0.0
        windowEnd = 0.0
        capturedTouchId = NO_TOUCH_ID
        capturedTouchTime = 0.0
        activeConnectorBounds = null
    }

    companion object {
        const val NO_TOUCH_ID: Int = 0
    }
}

/**
 * Zero-GC multi-touch conflict resolution solver.
 *
 * Exact port of `Sources/sonolus-next-sekai-engine/sekai/play/input_manager.py`:
 * - Edge-touch vertical clamping (`edgeTouchCorrection && lockAspect`)
 * - Disallowed empty lane hits (`disallowEmpty`)
 * - Post-tap slide-end release lockout (`SLIDE_END_LOCKOUT_DURATION = 0.25s`) with active-connector bypass
 * - Iterative stable matching between up to 16 simultaneous touches and overlapping tap/release candidates
 */
class InputAssignmentSolver {

    val processedTouches: Array<MutableTouch> = Array(MAX_TOUCHES) { MutableTouch() }
    var touchCount: Int = 0
        private set

    // Disallowed empty touches (active touch IDs that already claimed a note)
    private val disallowedEmptyIds = IntArray(MAX_TOUCHES)
    private var disallowedEmptyCount = 0
    private val scratchEmptyIds = IntArray(MAX_TOUCHES)

    // Disallowed release touches: touchId -> locked until target_time <= untilTime
    private val disallowedReleaseIds = IntArray(MAX_TOUCHES)
    private val disallowedReleaseUntil = DoubleArray(MAX_TOUCHES)
    private var disallowedReleaseCount = 0
    private val scratchReleaseIds = IntArray(MAX_TOUCHES)
    private val scratchReleaseUntil = DoubleArray(MAX_TOUCHES)

    // Preallocated solver scratch buffers
    private val inputAssigned = BooleanArray(INPUT_SLOTS)
    private val scores = DoubleArray(INPUT_SLOTS)
    private val preferred = IntArray(INPUT_SLOTS)
    private var sortedOrder = IntArray(64)

    fun reset() {
        touchCount = 0
        disallowedEmptyCount = 0
        disallowedReleaseCount = 0
    }

    /**
     * Copies raw touches into [processedTouches], applies optional edge touch correction,
     * and prunes touch state maps for fingers that are no longer active. Zero allocations.
     */
    fun beginFrame(
        rawTouches: Array<MutableTouch>,
        rawTouchCount: Int,
        fieldH: Double,
        applyEdgeCorrection: Boolean,
    ) {
        val count = min(rawTouchCount, MAX_TOUCHES)
        touchCount = count
        val fieldBottom = -fieldH * 0.5
        val fieldTop = fieldH * 0.5

        for (i in 0 until count) {
            val dst = processedTouches[i]
            val src = rawTouches[i]
            dst.setFrom(src)
            if (applyEdgeCorrection) {
                dst.y = MathUtils.clamp(src.y, fieldBottom, fieldTop)
                dst.startY = MathUtils.clamp(src.startY, fieldBottom, fieldTop)
                dst.deltaY = dst.y - MathUtils.clamp(src.prevY, fieldBottom, fieldTop)
            }
        }

        // Retain disallowedEmpty only for touches still present this frame
        val prevEmptyCount = disallowedEmptyCount
        for (i in 0 until prevEmptyCount) {
            scratchEmptyIds[i] = disallowedEmptyIds[i]
        }
        disallowedEmptyCount = 0
        for (i in 0 until prevEmptyCount) {
            val id = scratchEmptyIds[i]
            if (hasTouchId(id)) {
                disallowEmpty(id)
            }
        }

        // Retain disallowedRelease only for touches still present this frame
        val prevRelCount = disallowedReleaseCount
        for (i in 0 until prevRelCount) {
            scratchReleaseIds[i] = disallowedReleaseIds[i]
            scratchReleaseUntil[i] = disallowedReleaseUntil[i]
        }
        disallowedReleaseCount = 0
        for (i in 0 until prevRelCount) {
            val id = scratchReleaseIds[i]
            if (hasTouchId(id)) {
                disallowRelease(id, scratchReleaseUntil[i])
            }
        }
    }

    fun findTouchById(touchId: Int): MutableTouch? {
        for (i in 0 until touchCount) {
            val t = processedTouches[i]
            if (t.id == touchId) return t
        }
        return null
    }

    private fun hasTouchId(touchId: Int): Boolean {
        for (i in 0 until touchCount) {
            if (processedTouches[i].id == touchId) return true
        }
        return false
    }

    fun disallowEmpty(touchId: Int) {
        for (i in 0 until disallowedEmptyCount) {
            if (disallowedEmptyIds[i] == touchId) return
        }
        if (disallowedEmptyCount < MAX_TOUCHES) {
            disallowedEmptyIds[disallowedEmptyCount++] = touchId
        }
    }

    fun isAllowedEmpty(touchId: Int): Boolean {
        for (i in 0 until disallowedEmptyCount) {
            if (disallowedEmptyIds[i] == touchId) return false
        }
        return true
    }

    fun disallowRelease(touchId: Int, untilTime: Double) {
        for (i in 0 until disallowedReleaseCount) {
            if (disallowedReleaseIds[i] == touchId) {
                disallowedReleaseUntil[i] = max(disallowedReleaseUntil[i], untilTime)
                return
            }
        }
        if (disallowedReleaseCount < MAX_TOUCHES) {
            disallowedReleaseIds[disallowedReleaseCount] = touchId
            disallowedReleaseUntil[disallowedReleaseCount] = untilTime
            disallowedReleaseCount++
        }
    }

    fun isAllowedRelease(touchId: Int, targetTime: Double): Boolean {
        for (i in 0 until disallowedReleaseCount) {
            if (disallowedReleaseIds[i] == touchId) {
                return disallowedReleaseUntil[i] <= targetTime
            }
        }
        return true
    }

    /**
     * Resolves competing tap candidates (`started == true` touches) using iterative stable matching.
     * Mutates `capturedTouchId` and `capturedTouchTime` on matched candidates. Zero allocations.
     */
    fun preassignTaps(
        now: Double,
        wScale: Double,
        candidates: Array<InputNoteCandidate>,
        candidateCount: Int,
    ) {
        if (candidateCount <= 0 || touchCount <= 0) return
        prepareSortedOrder(candidates, candidateCount)

        val slotLimit = min(touchCount, INPUT_SLOTS)
        for (i in 0 until INPUT_SLOTS) {
            inputAssigned[i] = i >= slotLimit || !processedTouches[i].started
        }

        for (round in 0 until INPUT_SLOTS) {
            for (i in 0 until INPUT_SLOTS) {
                scores[i] = 0.0
                preferred[i] = -1
            }

            for (i in 0 until slotLimit) {
                if (inputAssigned[i]) continue
                val touch = processedTouches[i]
                for (pos in 0 until candidateCount) {
                    val cIdx = sortedOrder[pos]
                    val note = candidates[cIdx]
                    if (note.capturedTouchId != InputNoteCandidate.NO_TOUCH_ID) continue
                    if (!note.hitbox.containsPoint(touch.x, touch.y)) continue
                    if (touch.time < note.windowStart || touch.time > note.windowEnd) continue
                    val score =
                        note.hitbox.closenessScore(touch.x, touch.y) / wScale +
                            (now - note.targetTime) / INPUT_SCORE_TIME_SCALE
                    if (preferred[i] == -1 || score > scores[i]) {
                        scores[i] = score
                        preferred[i] = cIdx
                    }
                }
            }

            var anyAssigned = false
            for (i in 0 until slotLimit) {
                val cIdx = preferred[i]
                if (cIdx < 0) continue
                var isBest = true
                for (j in 0 until slotLimit) {
                    if (j == i || preferred[j] != cIdx) continue
                    if (scores[j] > scores[i] || (scores[j] == scores[i] && j < i)) {
                        isBest = false
                        break
                    }
                }
                if (!isBest) continue
                val note = candidates[cIdx]
                val touch = processedTouches[i]
                disallowEmpty(touch.id)
                if (!note.kind.isHead) {
                    disallowRelease(touch.id, note.targetTime + SekaiWindow.SLIDE_END_LOCKOUT_DURATION)
                }
                note.capturedTouchId = touch.id
                note.capturedTouchTime = min(touch.time, touch.startTime)
                inputAssigned[i] = true
                anyAssigned = true
            }

            if (!anyAssigned) break
        }
    }

    /**
     * Resolves competing release candidates (`ended == true` touches) using iterative stable matching.
     * Enforces `SLIDE_END_LOCKOUT_DURATION` unless no remaining ongoing touch holds `activeConnectorBounds`.
     */
    fun preassignReleases(
        now: Double,
        wScale: Double,
        candidates: Array<InputNoteCandidate>,
        candidateCount: Int,
    ) {
        if (candidateCount <= 0 || touchCount <= 0) return
        prepareSortedOrder(candidates, candidateCount)

        val slotLimit = min(touchCount, INPUT_SLOTS)
        for (i in 0 until INPUT_SLOTS) {
            inputAssigned[i] = i >= slotLimit || !processedTouches[i].ended
        }

        for (round in 0 until INPUT_SLOTS) {
            for (i in 0 until INPUT_SLOTS) {
                scores[i] = 0.0
                preferred[i] = -1
            }

            for (i in 0 until slotLimit) {
                if (inputAssigned[i]) continue
                val touch = processedTouches[i]
                for (pos in 0 until candidateCount) {
                    val cIdx = sortedOrder[pos]
                    val note = candidates[cIdx]
                    if (note.capturedTouchId != InputNoteCandidate.NO_TOUCH_ID) continue
                    if (!note.hitbox.containsPoint(touch.x, touch.y)) continue
                    if (touch.time < note.windowStart || touch.time > note.windowEnd) continue

                    var ignoreLockout = false
                    val headBounds = note.activeConnectorBounds
                    if (headBounds != null) {
                        var ongoing = false
                        for (tIdx in 0 until touchCount) {
                            val other = processedTouches[tIdx]
                            if (!other.ended && headBounds.containsPoint(other.x, other.y)) {
                                ongoing = true
                                break
                            }
                        }
                        ignoreLockout = !ongoing
                    }
                    if (!ignoreLockout && !isAllowedRelease(touch.id, note.targetTime)) continue

                    val score =
                        note.hitbox.closenessScore(touch.x, touch.y) / wScale +
                            (now - note.targetTime) / INPUT_SCORE_TIME_SCALE
                    if (preferred[i] == -1 || score > scores[i]) {
                        scores[i] = score
                        preferred[i] = cIdx
                    }
                }
            }

            var anyAssigned = false
            for (i in 0 until slotLimit) {
                val cIdx = preferred[i]
                if (cIdx < 0) continue
                var isBest = true
                for (j in 0 until slotLimit) {
                    if (j == i || preferred[j] != cIdx) continue
                    if (scores[j] > scores[i] || (scores[j] == scores[i] && j < i)) {
                        isBest = false
                        break
                    }
                }
                if (!isBest) continue
                val note = candidates[cIdx]
                val touch = processedTouches[i]
                disallowEmpty(touch.id)
                note.capturedTouchId = touch.id
                note.capturedTouchTime = touch.time
                inputAssigned[i] = true
                anyAssigned = true
            }

            if (!anyAssigned) break
        }
    }

    private fun prepareSortedOrder(candidates: Array<InputNoteCandidate>, count: Int) {
        if (sortedOrder.size < count) {
            sortedOrder = IntArray(max(count, sortedOrder.size * 2))
        }
        for (i in 0 until count) {
            sortedOrder[i] = i
        }
        // Stable insertion sort by targetTime ascending (zero-allocation, fast for small active pools)
        for (i in 1 until count) {
            val keyIdx = sortedOrder[i]
            val keyTime = candidates[keyIdx].targetTime
            var j = i - 1
            while (j >= 0 && candidates[sortedOrder[j]].targetTime > keyTime) {
                sortedOrder[j + 1] = sortedOrder[j]
                j--
            }
            sortedOrder[j + 1] = keyIdx
        }
    }

    companion object {
        const val MAX_TOUCHES: Int = 32
        const val INPUT_SLOTS: Int = 16
        const val INPUT_SCORE_TIME_SCALE: Double = 0.05
    }
}
