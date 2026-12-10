package com.mog30.pulselane.engine.world

import com.mog30.pulselane.core.model.chart.Chart
import com.mog30.pulselane.core.model.sonolus.LevelDataEntityJson
import com.mog30.pulselane.core.model.sonolus.LevelDataJson
import com.mog30.pulselane.data.parser.chart.ChartToLevelDataSerializer
import com.mog30.pulselane.engine.difficulty.DifficultyBreakdown
import com.mog30.pulselane.engine.difficulty.DifficultyCalculator
import com.mog30.pulselane.engine.judgment.FlickMath
import com.mog30.pulselane.engine.judgment.InputAssignmentSolver
import com.mog30.pulselane.engine.judgment.InputNoteCandidate
import com.mog30.pulselane.engine.judgment.Judgment
import com.mog30.pulselane.engine.judgment.MutableTouch
import com.mog30.pulselane.engine.judgment.NoteKind
import com.mog30.pulselane.engine.judgment.ScoreAndLifeEngine
import com.mog30.pulselane.engine.judgment.ScoreMode
import com.mog30.pulselane.engine.judgment.SekaiWindow
import com.mog30.pulselane.engine.layout.DynamicStageManager
import com.mog30.pulselane.engine.layout.FlickDirection
import com.mog30.pulselane.engine.layout.LayoutConfig
import com.mog30.pulselane.engine.layout.LayoutTransform
import com.mog30.pulselane.engine.layout.MutableHitbox
import com.mog30.pulselane.engine.layout.StageLayout
import com.mog30.pulselane.engine.layout.StageScreenTransform
import com.mog30.pulselane.engine.math.EaseType
import com.mog30.pulselane.engine.math.Easing
import com.mog30.pulselane.engine.math.MathUtils
import com.mog30.pulselane.engine.timing.BpmTimeline
import com.mog30.pulselane.engine.timing.TimeScaleEngine
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

data class GameWorldConfig(
    val layoutConfig: LayoutConfig = LayoutConfig(),
    val scoreMode: ScoreMode = ScoreMode.WEIGHTED_COMBO,
    val audioOffsetSeconds: Double = 0.0,
    val inputOffsetSeconds: Double = 0.0,
    val mirror: Boolean = false,
    val disableTimescale: Boolean = false,
    val disableFakeNotes: Boolean = false,
    val edgeTouchCorrection: Boolean = true,
    val autoPlay: Boolean = false,
)

/**
 * Complete, pure-Kotlin, Zero-GC gameplay simulation engine for PulseLane.
 *
 * Orchestrates [BpmTimeline], [TimeScaleEngine], [DynamicStageManager], [StageLayout],
 * [InputAssignmentSolver], and [ScoreAndLifeEngine] over preallocated entity pools.
 * Designed to be stepped directly from the GL / game loop thread with zero per-frame allocations.
 */
class GameWorld private constructor(
    val config: GameWorldConfig,
    val bpmOffsetSeconds: Double,
    val bpmTimeline: BpmTimeline,
    val timeScaleEngine: TimeScaleEngine,
    val stageManager: DynamicStageManager,
    val layout: StageLayout,
    val scoreAndLife: ScoreAndLifeEngine,
    val difficulty: DifficultyBreakdown,
    val notes: Array<NoteEntity>,
    val connectors: Array<ConnectorEntity>,
    val simLines: Array<SimLineEntity>,
    val levelDuration: Double,
) {
    val inputSolver: InputAssignmentSolver = InputAssignmentSolver()
    val events: GameEventBuffer = GameEventBuffer()

    var currentTime: Double = 0.0
        private set
    var isFinished: Boolean = false
        private set

    // Preallocated scratch buffers for Zero-GC frame updates
    private val tapCandidates: Array<InputNoteCandidate> =
        Array(max(notes.size, 1)) { InputNoteCandidate() }
    private val releaseCandidates: Array<InputNoteCandidate> =
        Array(max(notes.size, 1)) { InputNoteCandidate() }
    private val tapCandidateNoteIndices = IntArray(max(notes.size, 1))
    private val releaseCandidateNoteIndices = IntArray(max(notes.size, 1))
    private val scratchCameraTransform = LayoutTransform()
    private val scratchHitbox = MutableHitbox()

    fun reset() {
        currentTime = 0.0
        isFinished = false
        events.clear()
        inputSolver.reset()
        scoreAndLife.reset()
        for (i in notes.indices) {
            notes[i].resetRuntime()
        }
        for (i in connectors.indices) {
            connectors[i].resetRuntime()
        }
        for (i in simLines.indices) {
            simLines[i].resetRuntime()
        }
    }

    /**
     * Advances the gameplay simulation to [now] (seconds since chart beat 0) with frame delta [dt]
     * and the current frame's touches in Sonolus screen coordinates.
     *
     * Guaranteed Zero-GC (no heap allocations).
     */
    fun step(
        now: Double,
        dt: Double,
        rawTouches: Array<MutableTouch> = EMPTY_TOUCHES,
        rawTouchCount: Int = 0,
    ) {
        currentTime = now
        val adjustedNow = now - config.inputOffsetSeconds
        events.clear()

        // 1. Update camera, dynamic stages, and time-scale groups
        stageManager.prepareFrame(now, layout)
        layout.snapshotCurrentTransform(scratchCameraTransform)
        timeScaleEngine.prepareAll(now)

        // 2. Preprocess touches & retain active touch lockout maps
        val applyEdgeCorrection = config.edgeTouchCorrection &&
            (layout.config.lockStageAspectRatio || layout.config.hasStageTransforms)
        inputSolver.beginFrame(rawTouches, rawTouchCount, layout.fieldH, applyEdgeCorrection)

        // 3. Reset per-frame slide active-hold flags
        for (i in notes.indices) {
            val note = notes[i]
            note.hasActiveHold = false
            note.activeHoldBoundsValid = false
        }

        // 4. Update connectors (visual progress + active slide input bounds & hold detection)
        updateConnectors(now, adjustedNow)

        // 5. Update note progress, hitboxes, visibility, and collect tap/release candidates
        var tapCount = 0
        var releaseCount = 0
        val progressStart = layout.progressStart
        val progressCutoff = layout.progressCutoff

        for (i in notes.indices) {
            val note = notes[i]
            if (note.despawned) {
                note.visible = false
                continue
            }

            // Fake or anchor notes despawn past their target time
            if (!note.isScored) {
                if (now >= note.targetTime) {
                    note.despawned = true
                    note.visible = false
                    continue
                }
                if (config.disableFakeNotes && note.isFake) {
                    note.visible = false
                    continue
                }
            }

            // Evaluate scaled visual progress
            val hiddenByGroup = timeScaleEngine.isNotesHidden(note.timeScaleGroupIndex)
            val progress = timeScaleEngine.evaluateProgress(
                groupIndex = note.timeScaleGroupIndex,
                hitTime = note.targetTime,
                target = note.targetPosition,
                cache = note.trajectoryCache,
                now = now,
            )
            note.visualProgress = progress
            note.visible = !hiddenByGroup &&
                !(note.kind.isHead && now > note.targetTime) &&
                progress >= progressStart &&
                progress <= progressCutoff &&
                !note.kind.isAnchor &&
                note.kind != NoteKind.HIDE_TICK &&
                note.kind != NoteKind.HIDE_DAMAGE_TICK

            if (!note.isScored || note.judged) continue

            // AutoPlay fast path
            if (config.autoPlay) {
                if (adjustedNow >= note.targetTime) {
                    completePerfect(note, trackTimingOffset = !note.kind.isTick && !note.kind.isDamage)
                }
                continue
            }

            // Update hitbox whenever note is inside its active input window
            val inInputWindow = now >= note.windowStart && now <= note.windowEnd
            if (inInputWindow) {
                val stageTr = stageManager.screenTransformForStage(note.stageIndex)
                val yOff = stageManager.stageAt(note.stageIndex)?.currentProps?.yOffset ?: 0.0
                layout.computeHitbox(
                    transform = scratchCameraTransform,
                    lane = note.lane,
                    size = note.size,
                    leniency = note.kind.leniency,
                    yOffset = yOff,
                    stageTransform = stageTr,
                    out = note.hitbox,
                )

                if (note.kind.hasTapInput && note.capturedTouchId == InputNoteCandidate.NO_TOUCH_ID) {
                    val cand = tapCandidates[tapCount]
                    cand.noteId = note.id
                    cand.kind = note.kind
                    cand.targetTime = note.targetTime
                    cand.windowStart = note.windowStart
                    cand.windowEnd = note.windowEnd
                    cand.hitbox.targetL.setFrom(note.hitbox.targetL)
                    cand.hitbox.targetR.setFrom(note.hitbox.targetR)
                    cand.hitbox.bounds.setFrom(note.hitbox.bounds)
                    cand.capturedTouchId = InputNoteCandidate.NO_TOUCH_ID
                    cand.capturedTouchTime = 0.0
                    cand.activeConnectorBounds = null
                    tapCandidateNoteIndices[tapCount] = i
                    tapCount++
                } else if (note.kind.hasReleaseInput && note.capturedTouchId == InputNoteCandidate.NO_TOUCH_ID) {
                    val cand = releaseCandidates[releaseCount]
                    cand.noteId = note.id
                    cand.kind = note.kind
                    cand.targetTime = note.targetTime
                    cand.windowStart = note.windowStart
                    cand.windowEnd = note.windowEnd
                    cand.hitbox.targetL.setFrom(note.hitbox.targetL)
                    cand.hitbox.targetR.setFrom(note.hitbox.targetR)
                    cand.hitbox.bounds.setFrom(note.hitbox.bounds)
                    cand.capturedTouchId = InputNoteCandidate.NO_TOUCH_ID
                    cand.capturedTouchTime = 0.0
                    val activeHead = if (note.activeHeadIndex != NoteEntity.NO_INDEX) notes[note.activeHeadIndex] else null
                    cand.activeConnectorBounds = if (activeHead != null && activeHead.activeHoldBoundsValid) {
                        activeHead.activeConnectorBounds
                    } else {
                        null
                    }
                    releaseCandidateNoteIndices[releaseCount] = i
                    releaseCount++
                }
            }
        }

        // 6. Run Zero-GC multi-touch conflict resolution & per-note input handlers
        if (!config.autoPlay) {
            if (tapCount > 0) {
                inputSolver.preassignTaps(now, layout.wScale, tapCandidates, tapCount)
                for (k in 0 until tapCount) {
                    val cand = tapCandidates[k]
                    if (cand.capturedTouchId != InputNoteCandidate.NO_TOUCH_ID) {
                        val note = notes[tapCandidateNoteIndices[k]]
                        note.capturedTouchId = cand.capturedTouchId
                        note.capturedTouchTime = cand.capturedTouchTime
                    }
                }
            }
            if (releaseCount > 0) {
                inputSolver.preassignReleases(now, layout.wScale, releaseCandidates, releaseCount)
                for (k in 0 until releaseCount) {
                    val cand = releaseCandidates[k]
                    if (cand.capturedTouchId != InputNoteCandidate.NO_TOUCH_ID) {
                        val note = notes[releaseCandidateNoteIndices[k]]
                        note.capturedTouchId = cand.capturedTouchId
                        note.capturedTouchTime = cand.capturedTouchTime
                    }
                }
            }

            // Evaluate input for every active scored note
            for (i in notes.indices) {
                val note = notes[i]
                if (!note.isScored || note.judged || note.despawned) continue

                if (now >= note.windowStart && now <= note.windowEnd) {
                    val kind = note.kind
                    when {
                        kind.hasFlickInput -> handleFlickInput(note, adjustedNow)
                        kind.hasTapInput -> handleTapInput(note)
                        kind.hasReleaseInput -> handleReleaseInput(note)
                        kind.hasTraceFlickInput -> handleTraceFlickInput(note, adjustedNow, dt, now)
                        kind.hasTraceInput -> handleTraceInput(note, adjustedNow, dt, now)
                        kind.isTick -> handleTickInput(note, adjustedNow)
                        kind.isDamage -> handleDamageInput(note, adjustedNow)
                    }
                }

                // Late miss / expiration check
                if (!note.judged && now > note.windowEnd) {
                    handleExpiredNote(note)
                }
            }

            // Emit EMPTY_LANE_HIT for unconsumed new touches within the 12-lane stage area
            for (tIdx in 0 until inputSolver.touchCount) {
                val touch = inputSolver.processedTouches[tIdx]
                if (!touch.started || !inputSolver.isAllowedEmpty(touch.id)) continue
                val lane = layout.touchToLane(touch.x, touch.y, StageScreenTransform.IDENTITY)
                if (lane >= -6.0 && lane <= 6.0) {
                    val snappedLane = kotlin.math.floor(lane) + 0.5
                    events.emit(
                        type = GameEventType.EMPTY_LANE_HIT,
                        lane = snappedLane.coerceIn(-5.5, 5.5),
                        size = 0.5,
                        eventTime = now,
                        combo = scoreAndLife.combo,
                    )
                }
            }
        }

        // 7. Update simultaneous note lines
        for (i in simLines.indices) {
            val sim = simLines[i]
            val left = notes[sim.leftNoteIndex]
            val right = notes[sim.rightNoteIndex]
            sim.visible = !left.despawned && !right.despawned &&
                left.visible && right.visible &&
                now <= sim.targetTime
        }

        // 8. Check level completion
        if (!isFinished && now >= levelDuration + FINISH_GRACE_SECONDS && scoreAndLife.totalJudged >= scoreAndLife.totalScoredNotes) {
            isFinished = true
            events.emit(type = GameEventType.LEVEL_COMPLETE, eventTime = now, combo = scoreAndLife.combo)
        }
    }

    private fun updateConnectors(now: Double, adjustedNow: Double) {
        val progressStart = layout.progressStart
        val progressCutoff = layout.progressCutoff

        for (i in connectors.indices) {
            val c = connectors[i]
            val head = notes[c.headIndex]
            val tail = notes[c.tailIndex]

            val hp = timeScaleEngine.evaluateProgress(
                head.timeScaleGroupIndex,
                head.targetTime,
                head.targetPosition,
                c.headTrajectory,
                now,
            )
            val tp = timeScaleEngine.evaluateProgress(
                tail.timeScaleGroupIndex,
                tail.targetTime,
                tail.targetPosition,
                c.tailTrajectory,
                now,
            )
            c.headProgress = hp
            c.tailProgress = tp

            val headHidden = timeScaleEngine.isNotesHidden(head.timeScaleGroupIndex)
            val tailHidden = timeScaleEngine.isNotesHidden(tail.timeScaleGroupIndex)
            c.visible = !headHidden && !tailHidden &&
                now <= c.endTime &&
                max(hp, tp) >= progressStart &&
                min(hp, tp) <= progressCutoff

            if (!c.kind.isActive) {
                continue
            }

            val prevState = c.visualState
            if (adjustedNow < c.startTime) {
                c.visualState = ConnectorVisualState.WAITING
                continue
            }
            if (adjustedNow > c.endTime) {
                if (prevState == ConnectorVisualState.ACTIVE) {
                    events.emit(
                        type = GameEventType.SLIDE_HOLD_END,
                        noteId = c.activeHeadIndex,
                        isCritical = c.kind.isCritical,
                        lane = c.activeLane,
                        size = c.activeSize,
                        eventTime = now,
                        combo = scoreAndLife.combo,
                    )
                }
                c.visualState = ConnectorVisualState.INACTIVE
                continue
            }

            // Compute active interpolated slide position & input bounds
            val frac = MathUtils.safeUnlerpClamped(head.targetTime, tail.targetTime, adjustedNow, 0.0)
            val easedFrac = Easing.evaluate(c.ease, frac)
            val curLane = MathUtils.lerp(head.lane, tail.lane, easedFrac)
            val curSize = max(0.0, MathUtils.lerp(head.size, tail.size, easedFrac))
            c.activeLane = curLane
            c.activeSize = curSize

            val stageTr = stageManager.screenTransformForStage(head.stageIndex)
            val yOff = stageManager.stageAt(head.stageIndex)?.currentProps?.yOffset ?: 0.0
            layout.computeHitbox(
                transform = scratchCameraTransform,
                lane = curLane,
                size = curSize,
                leniency = CONNECTOR_LENIENCY,
                yOffset = yOff,
                stageTransform = stageTr,
                out = scratchHitbox,
            )
            c.inputBounds.setFrom(scratchHitbox.bounds)

            var held = config.autoPlay
            if (!held) {
                for (tIdx in 0 until inputSolver.touchCount) {
                    val touch = inputSolver.processedTouches[tIdx]
                    if (!touch.ended && c.inputBounds.containsPoint(touch.x, touch.y)) {
                        inputSolver.disallowEmpty(touch.id)
                        held = true
                    }
                }
            }

            if (c.activeHeadIndex != NoteEntity.NO_INDEX) {
                val activeHead = notes[c.activeHeadIndex]
                activeHead.activeConnectorBounds.setFrom(c.inputBounds)
                activeHead.activeHoldBoundsValid = true
                if (held) {
                    activeHead.hasActiveHold = true
                }
            }

            val nextState = if (held) ConnectorVisualState.ACTIVE else ConnectorVisualState.INACTIVE
            c.visualState = nextState
            if (prevState != ConnectorVisualState.ACTIVE && nextState == ConnectorVisualState.ACTIVE) {
                events.emit(
                    type = GameEventType.SLIDE_HOLD_START,
                    noteId = c.activeHeadIndex,
                    isCritical = c.kind.isCritical,
                    lane = curLane,
                    size = curSize,
                    eventTime = now,
                    combo = scoreAndLife.combo,
                )
            } else if (prevState == ConnectorVisualState.ACTIVE && nextState != ConnectorVisualState.ACTIVE) {
                events.emit(
                    type = GameEventType.SLIDE_HOLD_END,
                    noteId = c.activeHeadIndex,
                    isCritical = c.kind.isCritical,
                    lane = curLane,
                    size = curSize,
                    eventTime = now,
                    combo = scoreAndLife.combo,
                )
            }
        }
    }

    private fun handleTapInput(note: NoteEntity) {
        if (note.capturedTouchId == InputNoteCandidate.NO_TOUCH_ID) return
        judge(note, note.capturedTouchTime)
    }

    private fun handleReleaseInput(note: NoteEntity) {
        if (note.capturedTouchId == InputNoteCandidate.NO_TOUCH_ID) return
        judge(note, note.capturedTouchTime)
    }

    private fun handleFlickInput(note: NoteEntity, adjustedNow: Double) {
        if (note.capturedTouchId == InputNoteCandidate.NO_TOUCH_ID) return
        val stageRotate = stageManager.stageAt(note.stageIndex)?.currentProps?.rotate ?: 0.0
        val threshold = layout.flickSpeedThreshold

        // Pass 1: look for flick matching exact required direction
        for (i in 0 until inputSolver.touchCount) {
            val touch = inputSolver.processedTouches[i]
            if (!isTouchEligibleForFlick(note, touch, threshold)) continue
            if (!FlickMath.directionMatches(note.direction, touch.angle, layout.rotate, stageRotate)) continue
            inputSolver.disallowEmpty(touch.id)
            judge(note, touch.time - config.inputOffsetSeconds)
            return
        }
        // Pass 2: accept wrong-way flick with GREAT downgrade
        for (i in 0 until inputSolver.touchCount) {
            val touch = inputSolver.processedTouches[i]
            if (!isTouchEligibleForFlick(note, touch, threshold)) continue
            inputSolver.disallowEmpty(touch.id)
            judgeWrongWay(note, touch.time - config.inputOffsetSeconds)
            return
        }
        // Keep adjustedNow referenced for future timing diagnostics
        if (adjustedNow < -1e9) return
    }

    private fun handleTraceInput(note: NoteEntity, adjustedNow: Double, dt: Double, now: Double) {
        if (shouldDoDelayedTrigger(note, adjustedNow, dt, now)) {
            judge(note, note.bestTouchTime)
            return
        }
        var hasTouch = false
        for (i in 0 until inputSolver.touchCount) {
            val touch = inputSolver.processedTouches[i]
            if (note.hitbox.containsPoint(touch.x, touch.y)) {
                inputSolver.disallowEmpty(touch.id)
                hasTouch = true
            }
        }
        if (!hasTouch) return
        if (adjustedNow >= note.targetTime) {
            if (adjustedNow - dt <= note.targetTime) {
                completePerfect(note, trackTimingOffset = true)
            } else {
                judge(note, adjustedNow)
            }
        } else {
            note.bestTouchTime = adjustedNow
            note.bestTouchMatchesDirection = true
        }
    }

    private fun handleTraceFlickInput(note: NoteEntity, adjustedNow: Double, dt: Double, now: Double) {
        if (shouldDoDelayedTrigger(note, adjustedNow, dt, now)) {
            if (note.bestTouchMatchesDirection) {
                judge(note, note.bestTouchTime)
            } else {
                judgeWrongWay(note, note.bestTouchTime)
            }
            return
        }
        val stageRotate = stageManager.stageAt(note.stageIndex)?.currentProps?.rotate ?: 0.0
        val threshold = layout.flickSpeedThreshold
        var hasFlick = false
        var hasCorrectDir = false

        for (i in 0 until inputSolver.touchCount) {
            val touch = inputSolver.processedTouches[i]
            val inside = note.hitbox.containsPoint(touch.x, touch.y)
            if (inside) {
                inputSolver.disallowEmpty(touch.id)
            }
            if (touch.time >= note.windowStart && touch.speed >= threshold &&
                (inside || note.hitbox.containsPoint(touch.prevX, touch.prevY))
            ) {
                hasFlick = true
                if (FlickMath.directionMatches(note.direction, touch.angle, layout.rotate, stageRotate)) {
                    hasCorrectDir = true
                }
            }
        }
        if (!hasFlick) return

        val perfectEnd = note.kind.window.perfectEnd
        if (adjustedNow >= note.targetTime) {
            if (hasCorrectDir) {
                if (adjustedNow - dt <= note.targetTime) {
                    completePerfect(note, trackTimingOffset = true)
                } else {
                    judge(note, adjustedNow)
                }
                return
            } else if (adjustedNow > note.targetTime + perfectEnd) {
                judgeWrongWay(note, adjustedNow)
                return
            }
        }

        var currentAbsError = abs(note.bestTouchTime - note.targetTime)
        if (!note.bestTouchMatchesDirection) {
            currentAbsError = max(currentAbsError, perfectEnd)
        }
        var incomingAbsError = abs(adjustedNow - note.targetTime)
        if (!hasCorrectDir) {
            incomingAbsError = max(incomingAbsError, perfectEnd)
        }
        if (incomingAbsError < currentAbsError) {
            note.bestTouchTime = adjustedNow
            note.bestTouchMatchesDirection = hasCorrectDir
        }
    }

    private fun handleTickInput(note: NoteEntity, adjustedNow: Double) {
        var hasTouch = false
        for (i in 0 until inputSolver.touchCount) {
            val touch = inputSolver.processedTouches[i]
            if (note.hitbox.containsPoint(touch.x, touch.y)) {
                inputSolver.disallowEmpty(touch.id)
                hasTouch = true
            }
        }
        if (hasTouch) {
            if (adjustedNow >= note.targetTime) {
                completePerfect(note, trackTimingOffset = false)
            } else {
                note.bestTouchTime = note.targetTime
                note.bestTouchMatchesDirection = true
            }
        } else if (adjustedNow >= note.targetTime && note.bestTouchTime != NoteEntity.DEFAULT_BEST_TOUCH_TIME) {
            completePerfect(note, trackTimingOffset = false)
        }
    }

    private fun handleDamageInput(note: NoteEntity, adjustedNow: Double) {
        val activeNow = if (note.kind == NoteKind.DAMAGE) {
            adjustedNow >= note.targetTime - DAMAGE_ACTIVE_HALF_WINDOW &&
                adjustedNow <= note.targetTime + DAMAGE_ACTIVE_HALF_WINDOW
        } else {
            true
        }
        if (!activeNow) return
        for (i in 0 until inputSolver.touchCount) {
            val touch = inputSolver.processedTouches[i]
            if (note.hitbox.containsPoint(touch.x, touch.y)) {
                inputSolver.disallowEmpty(touch.id)
                failDamage(note)
                return
            }
        }
    }

    private fun handleExpiredNote(note: NoteEntity) {
        if (note.kind.isDamage) {
            completeDamage(note)
            return
        }
        if (note.bestTouchTime != NoteEntity.DEFAULT_BEST_TOUCH_TIME) {
            if (note.kind.isTick) {
                completePerfect(note, trackTimingOffset = false)
            } else if (note.bestTouchMatchesDirection) {
                judge(note, note.bestTouchTime)
            } else {
                judgeWrongWay(note, note.bestTouchTime)
            }
            return
        }
        failLate(note)
    }

    private fun shouldDoDelayedTrigger(note: NoteEntity, adjustedNow: Double, dt: Double, now: Double): Boolean {
        if (adjustedNow - dt <= note.targetTime && now < note.windowEnd) return false
        if (note.bestTouchTime == NoteEntity.DEFAULT_BEST_TOUCH_TIME) return false
        val perfectEnd = note.kind.window.perfectEnd
        if (!note.bestTouchMatchesDirection && adjustedNow < note.targetTime + perfectEnd) return false
        if (adjustedNow < note.targetTime + (note.targetTime - note.bestTouchTime)) {
            if (adjustedNow < note.targetTime + perfectEnd) return false
            for (i in 0 until inputSolver.touchCount) {
                val touch = inputSolver.processedTouches[i]
                if (!touch.ended && note.hitbox.containsPoint(touch.x, touch.y)) return false
            }
        }
        return true
    }

    private fun isTouchEligibleForFlick(note: NoteEntity, touch: MutableTouch, threshold: Double): Boolean =
        touch.startTime >= note.capturedTouchTime &&
            touch.speed >= threshold &&
            (note.hitbox.containsPoint(touch.x, touch.y) || note.hitbox.containsPoint(touch.prevX, touch.prevY))

    private fun judge(note: NoteEntity, actualTime: Double) {
        val window = note.kind.window
        val judgment = window.judge(actualTime, note.targetTime)
        val error = window.clampGoodError(actualTime - note.targetTime)
        finalizeJudgment(note, judgment, error, trackTimingOffset = true)
    }

    private fun judgeWrongWay(note: NoteEntity, actualTime: Double) {
        val window = note.kind.window
        val judgment = window.judgeWrongWay(actualTime, note.targetTime)
        val rawError = window.clampGoodError(actualTime - note.targetTime)
        val error = if (window.inPerfect(rawError)) window.perfectEnd else rawError
        finalizeJudgment(note, judgment, error, trackTimingOffset = true)
    }

    private fun completePerfect(note: NoteEntity, trackTimingOffset: Boolean) {
        finalizeJudgment(note, Judgment.PERFECT, 0.0, trackTimingOffset = trackTimingOffset)
    }

    private fun completeDamage(note: NoteEntity) {
        finalizeJudgment(note, Judgment.PERFECT, 0.0, trackTimingOffset = false)
    }

    private fun failDamage(note: NoteEntity) {
        finalizeJudgment(note, Judgment.MISS, 0.0, trackTimingOffset = false)
    }

    private fun failLate(note: NoteEntity) {
        val err = if (note.kind.isTick) 0.125 else note.kind.window.goodEnd
        finalizeJudgment(note, Judgment.MISS, err, trackTimingOffset = false)
    }

    private fun finalizeJudgment(
        note: NoteEntity,
        judgment: Judgment,
        errorSeconds: Double,
        trackTimingOffset: Boolean,
    ) {
        note.judged = true
        note.despawned = true
        note.visible = false
        note.judgment = judgment
        note.accuracyError = errorSeconds
        scoreAndLife.recordJudgment(note.kind, judgment, errorSeconds, trackTimingOffset)
        events.emit(
            type = GameEventType.NOTE_JUDGED,
            noteId = note.id,
            kind = note.kind,
            judgment = judgment,
            isCritical = note.kind.isCritical,
            lane = note.lane,
            size = note.size,
            direction = note.direction,
            errorSeconds = errorSeconds,
            eventTime = currentTime,
            combo = scoreAndLife.combo,
        )
    }

    companion object {
        private const val CONNECTOR_LENIENCY = 1.0
        private const val DAMAGE_ACTIVE_HALF_WINDOW = 1.0 / 60.0
        private const val FINISH_GRACE_SECONDS = 0.5
        private val EMPTY_TOUCHES: Array<MutableTouch> = emptyArray()

        fun fromChart(
            chart: Chart,
            config: GameWorldConfig = GameWorldConfig(),
        ): GameWorld {
            val levelData = ChartToLevelDataSerializer.serialize(chart)
            return fromLevelData(levelData, config)
        }

        fun fromLevelData(
            levelData: LevelDataJson,
            config: GameWorldConfig = GameWorldConfig(),
        ): GameWorld {
            val bpmTimeline = BpmTimeline.fromLevelData(levelData)

            var initialLife = ScoreAndLifeEngine.DEFAULT_INITIAL_LIFE
            var revision = 2
            for (entity in levelData.entities) {
                if (entity.archetype == "Initialization") {
                    initialLife = (entity.getValue("initialLife") ?: initialLife.toDouble()).toInt().coerceAtLeast(1)
                    revision = (entity.getValue("revision") ?: 2.0).toInt()
                    break
                }
            }

            // Build preliminary layout & dynamic stage manager so dynamicStages / hasStageTransforms match chart
            val prelimPreempt = MathUtils.preemptTime(config.layoutConfig.noteSpeed)
            val stageManager = DynamicStageManager.fromLevelData(
                levelData = levelData,
                bpmTimeline = bpmTimeline,
                defaultPreempt = prelimPreempt,
                mirror = config.mirror,
            )

            val effectiveLayoutConfig = config.layoutConfig.copy(
                dynamicStages = config.layoutConfig.dynamicStages || stageManager.hasDynamicStages,
                hasStageTransforms = config.layoutConfig.hasStageTransforms || stageManager.hasStageTransforms,
                apparentElevationRevision = revision >= 2,
            )
            val layout = StageLayout(effectiveLayoutConfig)

            val timeScaleEngine = TimeScaleEngine.fromLevelData(
                levelData = levelData,
                bpmTimeline = bpmTimeline,
                userNoteSpeed = effectiveLayoutConfig.noteSpeed,
                approachStart = layout.approachStart,
                compensateFixedCover = effectiveLayoutConfig.stageCoverCompensation ==
                    com.mog30.pulselane.engine.layout.StageCoverCompensation.FIXED_ONLY,
                disableTimescale = config.disableTimescale,
            )

            // Collect raw note entities & index them by entity name
            class RawNote(
                val entity: LevelDataEntityJson,
                val kind: NoteKind,
                val isFake: Boolean,
                val beat: Double,
                val targetTime: Double,
                var lane: Double,
                var size: Double,
                val elevation: Double,
                val direction: FlickDirection,
                val groupIndex: Int,
                val stageIndex: Int,
                val connectorEase: EaseType,
                val connectorKind: ConnectorKind,
                val isAttached: Boolean,
                val attachHeadRef: String?,
                val attachTailRef: String?,
                val activeHeadRef: String?,
                val activeTailRef: String?,
                val prevRef: String?,
                val nextRef: String?,
            )

            val rawNotes = ArrayList<RawNote>()
            val rawNoteByName = HashMap<String, RawNote>()
            val rawConnectors = ArrayList<LevelDataEntityJson>()
            val rawSimLines = ArrayList<LevelDataEntityJson>()

            for (entity in levelData.entities) {
                when (entity.archetype) {
                    "Connector" -> rawConnectors.add(entity)
                    "SimLine" -> rawSimLines.add(entity)
                    else -> {
                        val parsed = NoteKind.parseArchetype(entity.archetype) ?: continue
                        val (kind, isFake) = parsed
                        val beat = entity.getValue("#BEAT") ?: 0.0
                        val targetTime = bpmTimeline.beatToTime(beat)
                        val rawLane = entity.getValue("lane") ?: 0.0
                        val lane = if (config.mirror) -rawLane else rawLane
                        val size = max(0.0, entity.getValue("size") ?: 1.0)
                        val elevation = entity.getValue("elevation") ?: 0.0
                        val rawDir = FlickDirection.fromCode((entity.getValue("direction") ?: 0.0).toInt())
                        val direction = if (config.mirror) FlickMath.mirrorDirection(rawDir) else rawDir
                        val groupIdx = timeScaleEngine.groupIndexOf(entity.getRef("#TIMESCALE_GROUP"))
                        val stageIdx = stageManager.stageIndexOf(entity.getRef("stage"))
                        val connEase = EaseType.fromCode((entity.getValue("connectorEase") ?: 1.0).toInt())
                        val connKind = ConnectorKind.fromCode((entity.getValue("segmentKind") ?: 0.0).toInt())
                        val attachHeadRef = entity.getRef("attachHead")
                        val attachTailRef = entity.getRef("attachTail")
                        val isAttached = abs(entity.getValue("isAttached") ?: 0.0) > 0.0 ||
                            (attachHeadRef != null && attachTailRef != null)

                        val rn = RawNote(
                            entity = entity,
                            kind = kind,
                            isFake = isFake,
                            beat = beat,
                            targetTime = targetTime,
                            lane = lane,
                            size = size,
                            elevation = elevation,
                            direction = direction,
                            groupIndex = groupIdx,
                            stageIndex = stageIdx,
                            connectorEase = connEase,
                            connectorKind = connKind,
                            isAttached = isAttached,
                            attachHeadRef = attachHeadRef,
                            attachTailRef = attachTailRef,
                            activeHeadRef = entity.getRef("activeHead"),
                            activeTailRef = entity.getRef("activeTail"),
                            prevRef = entity.getRef("prev"),
                            nextRef = entity.getRef("next"),
                        )
                        rawNotes.add(rn)
                        entity.name?.let { rawNoteByName[it] = rn }
                    }
                }
            }

            // Resolve attached note interpolated lane & size from attachHead..attachTail
            for (rn in rawNotes) {
                if (rn.isAttached && rn.attachHeadRef != null && rn.attachTailRef != null) {
                    val head = rawNoteByName[rn.attachHeadRef]
                    val tail = rawNoteByName[rn.attachTailRef]
                    if (head != null && tail != null) {
                        val frac = MathUtils.safeUnlerpClamped(head.targetTime, tail.targetTime, rn.targetTime, 0.0)
                        val easedFrac = Easing.evaluate(head.connectorEase, frac)
                        rn.lane = MathUtils.lerp(head.lane, tail.lane, easedFrac)
                        rn.size = max(0.0, MathUtils.lerp(head.size, tail.size, easedFrac))
                    }
                }
            }

            // Sort notes stably by targetTime ascending and build name -> final index map
            rawNotes.sortBy { it.targetTime }
            val nameToNoteIdx = HashMap<String, Int>(rawNotes.size * 2)
            for (i in rawNotes.indices) {
                rawNotes[i].entity.name?.let { nameToNoteIdx[it] = i }
            }

            var maxTime = 0.0
            val scoredKinds = ArrayList<NoteKind>(rawNotes.size)
            val notes = Array(rawNotes.size) { i ->
                val rn = rawNotes[i]
                if (rn.targetTime > maxTime) maxTime = rn.targetTime
                val window = rn.kind.window
                val winStart: Double
                val winEnd: Double
                if (rn.kind == NoteKind.HIDE_DAMAGE_TICK) {
                    val startBeat = (ceil(rn.beat * 2.0 - 1e-6) - 1.0) / 2.0
                    winStart = bpmTimeline.beatToTime(startBeat) + config.inputOffsetSeconds
                    winEnd = rn.targetTime + config.inputOffsetSeconds
                } else if (rn.kind == NoteKind.DAMAGE) {
                    winStart = rn.targetTime - DAMAGE_ACTIVE_HALF_WINDOW + config.inputOffsetSeconds
                    winEnd = rn.targetTime + DAMAGE_ACTIVE_HALF_WINDOW + config.inputOffsetSeconds
                } else {
                    winStart = rn.targetTime + window.goodStart + config.inputOffsetSeconds
                    winEnd = rn.targetTime + window.goodEnd + config.inputOffsetSeconds
                }

                val entity = NoteEntity(
                    id = i,
                    kind = rn.kind,
                    isFake = rn.isFake,
                    beat = rn.beat,
                    targetTime = rn.targetTime,
                    lane = rn.lane,
                    size = rn.size,
                    elevation = rn.elevation,
                    direction = rn.direction,
                    timeScaleGroupIndex = rn.groupIndex,
                    stageIndex = rn.stageIndex,
                    connectorEase = rn.connectorEase,
                    connectorKind = rn.connectorKind,
                    isAttached = rn.isAttached,
                    attachHeadIndex = rn.attachHeadRef?.let { nameToNoteIdx[it] } ?: NoteEntity.NO_INDEX,
                    attachTailIndex = rn.attachTailRef?.let { nameToNoteIdx[it] } ?: NoteEntity.NO_INDEX,
                    activeHeadIndex = rn.activeHeadRef?.let { nameToNoteIdx[it] } ?: NoteEntity.NO_INDEX,
                    activeTailIndex = rn.activeTailRef?.let { nameToNoteIdx[it] } ?: NoteEntity.NO_INDEX,
                    prevNoteIndex = rn.prevRef?.let { nameToNoteIdx[it] } ?: NoteEntity.NO_INDEX,
                    nextNoteIndex = rn.nextRef?.let { nameToNoteIdx[it] } ?: NoteEntity.NO_INDEX,
                    windowStart = winStart,
                    windowEnd = winEnd,
                )
                timeScaleEngine.locateTarget(rn.groupIndex, rn.targetTime, entity.targetPosition)
                if (entity.isScored) {
                    scoredKinds.add(entity.kind)
                }
                entity
            }

            // Build connectors
            val connectorList = ArrayList<ConnectorEntity>(rawConnectors.size)
            for (ce in rawConnectors) {
                val hIdx = ce.getRef("head")?.let { nameToNoteIdx[it] } ?: continue
                val tIdx = ce.getRef("tail")?.let { nameToNoteIdx[it] } ?: continue
                val shIdx = ce.getRef("segmentHead")?.let { nameToNoteIdx[it] } ?: hIdx
                val stIdx = ce.getRef("segmentTail")?.let { nameToNoteIdx[it] } ?: tIdx
                val ahIdx = ce.getRef("activeHead")?.let { nameToNoteIdx[it] } ?: NoteEntity.NO_INDEX
                val atIdx = ce.getRef("activeTail")?.let { nameToNoteIdx[it] } ?: NoteEntity.NO_INDEX
                val head = notes[hIdx]
                val tail = notes[tIdx]
                val segHead = notes[shIdx]
                val startT = min(head.targetTime, tail.targetTime)
                val endT = max(head.targetTime, tail.targetTime)
                if (endT > maxTime) maxTime = endT

                val resolvedKind = if (segHead.connectorKind != ConnectorKind.NONE) {
                    segHead.connectorKind
                } else if (ahIdx != NoteEntity.NO_INDEX) {
                    if (notes[ahIdx].kind.isCritical) ConnectorKind.ACTIVE_CRITICAL else ConnectorKind.ACTIVE_NORMAL
                } else {
                    ConnectorKind.GUIDE_NEUTRAL
                }

                connectorList.add(
                    ConnectorEntity(
                        id = connectorList.size,
                        headIndex = hIdx,
                        tailIndex = tIdx,
                        segmentHeadIndex = shIdx,
                        segmentTailIndex = stIdx,
                        activeHeadIndex = ahIdx,
                        activeTailIndex = atIdx,
                        kind = resolvedKind,
                        ease = head.connectorEase,
                        startTime = startT,
                        endTime = endT,
                    ),
                )
            }

            // Build SimLines
            val simLineList = ArrayList<SimLineEntity>(rawSimLines.size)
            for (se in rawSimLines) {
                val lIdx = se.getRef("left")?.let { nameToNoteIdx[it] } ?: continue
                val rIdx = se.getRef("right")?.let { nameToNoteIdx[it] } ?: continue
                simLineList.add(
                    SimLineEntity(
                        id = simLineList.size,
                        leftNoteIndex = lIdx,
                        rightNoteIndex = rIdx,
                        targetTime = notes[lIdx].targetTime,
                    ),
                )
            }

            val scoreAndLife = ScoreAndLifeEngine.create(
                scoredNoteKinds = scoredKinds,
                scoreMode = config.scoreMode,
                initialLife = initialLife,
            )
            val difficulty = DifficultyCalculator.calculate(levelData)

            return GameWorld(
                config = config,
                bpmOffsetSeconds = levelData.bgmOffset,
                bpmTimeline = bpmTimeline,
                timeScaleEngine = timeScaleEngine,
                stageManager = stageManager,
                layout = layout,
                scoreAndLife = scoreAndLife,
                difficulty = difficulty,
                notes = notes,
                connectors = connectorList.toTypedArray(),
                simLines = simLineList.toTypedArray(),
                levelDuration = maxTime,
            )
        }
    }
}
