package com.mog30.pulselane.renderer.gl

import android.view.MotionEvent
import com.mog30.pulselane.engine.judgment.InputAssignmentSolver
import com.mog30.pulselane.engine.judgment.MutableTouch
import com.mog30.pulselane.engine.layout.MutableVec2
import com.mog30.pulselane.engine.layout.StageLayout
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max

/**
 * Thread-safe, Zero-GC touch bridge between Android's UI/input thread ([MotionEvent])
 * and the isolated OpenGL ES render thread ([PulseLaneGLRenderer.onDrawFrame]).
 *
 * Preserves sub-frame `ACTION_MOVE` historical samples so rapid flick gestures between
 * VSync frames retain peak instantaneous speed and direction.
 */
class TouchFrameBridge {
    private val lock = Any()

    private val active = BooleanArray(MAX_SLOTS)
    private val pointerIds = IntArray(MAX_SLOTS)
    private val touchIds = IntArray(MAX_SLOTS)
    private val curX = DoubleArray(MAX_SLOTS)
    private val curY = DoubleArray(MAX_SLOTS)
    private val prevX = DoubleArray(MAX_SLOTS)
    private val prevY = DoubleArray(MAX_SLOTS)
    private val startX = DoubleArray(MAX_SLOTS)
    private val startY = DoubleArray(MAX_SLOTS)
    private val lastTime = DoubleArray(MAX_SLOTS)
    private val startTime = DoubleArray(MAX_SLOTS)
    private val peakSpeed = DoubleArray(MAX_SLOTS)
    private val peakAngle = DoubleArray(MAX_SLOTS)
    private val pendingStarted = BooleanArray(MAX_SLOTS)
    private val pendingEnded = BooleanArray(MAX_SLOTS)
    private var nextTouchId = 1

    // UI-thread-only scratch vector for viewportToScreen conversion
    private val uiScratchVec = MutableVec2()

    fun reset() {
        synchronized(lock) {
            for (i in 0 until MAX_SLOTS) {
                active[i] = false
                pendingStarted[i] = false
                pendingEnded[i] = false
            }
            nextTouchId = 1
        }
    }

    fun onPointerDown(pointerId: Int, screenX: Double, screenY: Double, timeSeconds: Double) {
        synchronized(lock) {
            val slot = findOrAllocateSlot(pointerId) ?: return
            active[slot] = true
            pointerIds[slot] = pointerId
            touchIds[slot] = nextTouchId++
            curX[slot] = screenX
            curY[slot] = screenY
            prevX[slot] = screenX
            prevY[slot] = screenY
            startX[slot] = screenX
            startY[slot] = screenY
            lastTime[slot] = timeSeconds
            startTime[slot] = timeSeconds
            peakSpeed[slot] = 0.0
            peakAngle[slot] = 0.0
            pendingStarted[slot] = true
            pendingEnded[slot] = false
        }
    }

    fun onPointerMove(pointerId: Int, screenX: Double, screenY: Double, timeSeconds: Double) {
        synchronized(lock) {
            val slot = findSlot(pointerId)
            if (slot < 0) return
            val dx = screenX - curX[slot]
            val dy = screenY - curY[slot]
            val dt = max(timeSeconds - lastTime[slot], MIN_SAMPLE_DT)
            val instSpeed = hypot(dx, dy) / dt
            if (instSpeed >= peakSpeed[slot] && (dx != 0.0 || dy != 0.0)) {
                peakSpeed[slot] = instSpeed
                peakAngle[slot] = atan2(dy, dx)
            }
            curX[slot] = screenX
            curY[slot] = screenY
            lastTime[slot] = timeSeconds
        }
    }

    fun onPointerUp(pointerId: Int, screenX: Double, screenY: Double, timeSeconds: Double) {
        synchronized(lock) {
            val slot = findSlot(pointerId)
            if (slot < 0) return
            val dx = screenX - curX[slot]
            val dy = screenY - curY[slot]
            val dt = max(timeSeconds - lastTime[slot], MIN_SAMPLE_DT)
            val instSpeed = hypot(dx, dy) / dt
            if (instSpeed >= peakSpeed[slot] && (dx != 0.0 || dy != 0.0)) {
                peakSpeed[slot] = instSpeed
                peakAngle[slot] = atan2(dy, dx)
            }
            curX[slot] = screenX
            curY[slot] = screenY
            lastTime[slot] = timeSeconds
            pendingEnded[slot] = true
        }
    }

    fun onCancelAll(timeSeconds: Double) {
        synchronized(lock) {
            for (i in 0 until MAX_SLOTS) {
                if (active[i]) {
                    lastTime[i] = timeSeconds
                    pendingEnded[i] = true
                }
            }
        }
    }

    /**
     * Feeds an Android [MotionEvent] directly into the bridge, processing all historical
     * sub-frame samples for `ACTION_MOVE`. Must be called on the UI/input thread.
     */
    fun onMotionEvent(
        event: MotionEvent,
        viewportWidth: Double,
        viewportHeight: Double,
        layout: StageLayout,
        nowSeconds: Double,
    ) {
        if (viewportWidth <= 0.0 || viewportHeight <= 0.0) return
        val latestEventMs = event.eventTime

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val idx = event.actionIndex
                layout.viewportToScreen(event.getX(idx).toDouble(), event.getY(idx).toDouble(), viewportWidth, viewportHeight, uiScratchVec)
                onPointerDown(event.getPointerId(idx), uiScratchVec.x, uiScratchVec.y, nowSeconds)
            }
            MotionEvent.ACTION_MOVE -> {
                val historySize = event.historySize
                val pointerCount = event.pointerCount
                for (h in 0 until historySize) {
                    val sampleTime = nowSeconds - (latestEventMs - event.getHistoricalEventTime(h)) / 1000.0
                    for (p in 0 until pointerCount) {
                        layout.viewportToScreen(
                            event.getHistoricalX(p, h).toDouble(),
                            event.getHistoricalY(p, h).toDouble(),
                            viewportWidth,
                            viewportHeight,
                            uiScratchVec,
                        )
                        onPointerMove(event.getPointerId(p), uiScratchVec.x, uiScratchVec.y, sampleTime)
                    }
                }
                for (p in 0 until pointerCount) {
                    layout.viewportToScreen(event.getX(p).toDouble(), event.getY(p).toDouble(), viewportWidth, viewportHeight, uiScratchVec)
                    onPointerMove(event.getPointerId(p), uiScratchVec.x, uiScratchVec.y, nowSeconds)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val idx = event.actionIndex
                layout.viewportToScreen(event.getX(idx).toDouble(), event.getY(idx).toDouble(), viewportWidth, viewportHeight, uiScratchVec)
                onPointerUp(event.getPointerId(idx), uiScratchVec.x, uiScratchVec.y, nowSeconds)
            }
            MotionEvent.ACTION_CANCEL -> {
                onCancelAll(nowSeconds)
            }
        }
    }

    /**
     * Snapshots all active touches into [outTouches] for the current GL frame, advancing
     * `prevX/prevY`, clearing one-shot `started` flags, and retiring `ended` slots. Zero allocations.
     */
    fun drainFrameTouches(outTouches: Array<MutableTouch>, nowSeconds: Double, frameDt: Double): Int {
        synchronized(lock) {
            var count = 0
            val maxOut = outTouches.size
            val safeDt = max(frameDt, MIN_SAMPLE_DT)
            for (i in 0 until MAX_SLOTS) {
                if (!active[i] || count >= maxOut) continue
                val dst = outTouches[count++]
                val dx = curX[i] - prevX[i]
                val dy = curY[i] - prevY[i]
                val frameSpeed = hypot(dx, dy) / safeDt
                val finalSpeed = max(frameSpeed, peakSpeed[i])
                val finalAngle = when {
                    peakSpeed[i] > frameSpeed -> peakAngle[i]
                    dx != 0.0 || dy != 0.0 -> atan2(dy, dx)
                    else -> peakAngle[i]
                }

                dst.id = touchIds[i]
                dst.x = curX[i]
                dst.y = curY[i]
                dst.prevX = prevX[i]
                dst.prevY = prevY[i]
                dst.startX = startX[i]
                dst.startY = startY[i]
                dst.deltaX = dx
                dst.deltaY = dy
                dst.time = if (pendingStarted[i] || pendingEnded[i]) lastTime[i] else nowSeconds
                dst.startTime = startTime[i]
                dst.speed = finalSpeed
                dst.angle = finalAngle
                dst.started = pendingStarted[i]
                dst.ended = pendingEnded[i]

                // Advance per-frame state
                prevX[i] = curX[i]
                prevY[i] = curY[i]
                peakSpeed[i] = 0.0
                pendingStarted[i] = false
                if (pendingEnded[i]) {
                    active[i] = false
                    pendingEnded[i] = false
                }
            }
            return count
        }
    }

    private fun findSlot(pointerId: Int): Int {
        for (i in 0 until MAX_SLOTS) {
            if (active[i] && pointerIds[i] == pointerId) return i
        }
        return -1
    }

    private fun findOrAllocateSlot(pointerId: Int): Int {
        val existing = findSlot(pointerId)
        if (existing >= 0) return existing
        for (i in 0 until MAX_SLOTS) {
            if (!active[i]) return i
        }
        return -1
    }

    companion object {
        const val MAX_SLOTS: Int = InputAssignmentSolver.MAX_TOUCHES
        private const val MIN_SAMPLE_DT: Double = 1e-4
    }
}
