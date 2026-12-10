package com.mog30.pulselane.engine.world

import com.mog30.pulselane.engine.judgment.InputNoteCandidate
import com.mog30.pulselane.engine.judgment.Judgment
import com.mog30.pulselane.engine.judgment.NoteKind
import com.mog30.pulselane.engine.layout.FlickDirection
import com.mog30.pulselane.engine.layout.MutableHitbox
import com.mog30.pulselane.engine.layout.MutableQuad
import com.mog30.pulselane.engine.math.EaseType
import com.mog30.pulselane.engine.timing.MutableTargetPosition
import com.mog30.pulselane.engine.timing.TrajectoryCache

/**
 * Connector classification mirroring `ConnectorKind` in `sekai/lib/connector.py`.
 */
enum class ConnectorKind(val code: Int) {
    NONE(0),
    ACTIVE_NORMAL(1),
    ACTIVE_CRITICAL(2),
    GUIDE_NEUTRAL(3),
    GUIDE_RED(4),
    GUIDE_GREEN(5),
    GUIDE_BLUE(6),
    GUIDE_YELLOW(7),
    GUIDE_PURPLE(8),
    GUIDE_CYAN(9),
    GUIDE_BLACK(10),
    DAMAGE(11),
    FAKE_ACTIVE_NORMAL(12),
    FAKE_ACTIVE_CRITICAL(13),
    FAKE_DAMAGE(14);

    val isActive: Boolean
        get() = this == ACTIVE_NORMAL || this == ACTIVE_CRITICAL

    val isAnyActive: Boolean
        get() = isActive || this == FAKE_ACTIVE_NORMAL || this == FAKE_ACTIVE_CRITICAL

    val isCritical: Boolean
        get() = this == ACTIVE_CRITICAL || this == FAKE_ACTIVE_CRITICAL

    val isGuide: Boolean
        get() = code in GUIDE_NEUTRAL.code..GUIDE_BLACK.code

    val isDamage: Boolean
        get() = this == DAMAGE || this == FAKE_DAMAGE

    val isFake: Boolean
        get() = this == FAKE_ACTIVE_NORMAL || this == FAKE_ACTIVE_CRITICAL || this == FAKE_DAMAGE

    companion object {
        fun fromCode(code: Int): ConnectorKind = entries.getOrElse(code) { NONE }
    }
}

enum class ConnectorVisualState(val code: Int) {
    WAITING(0),
    INACTIVE(1),
    ACTIVE(2),
}

/**
 * Preallocated note entity owned by [GameWorld]. Mutated in-place every frame with zero allocations.
 */
class NoteEntity(
    val id: Int,
    val kind: NoteKind,
    val isFake: Boolean,
    val beat: Double,
    val targetTime: Double,
    val lane: Double,
    val size: Double,
    val elevation: Double,
    val direction: FlickDirection,
    val timeScaleGroupIndex: Int,
    val stageIndex: Int,
    val connectorEase: EaseType,
    val connectorKind: ConnectorKind,
    val isAttached: Boolean,
    val attachHeadIndex: Int,
    val attachTailIndex: Int,
    val activeHeadIndex: Int,
    val activeTailIndex: Int,
    val prevNoteIndex: Int,
    val nextNoteIndex: Int,
    val windowStart: Double,
    val windowEnd: Double,
) {
    val isScored: Boolean = !isFake && !kind.isAnchor

    // Preallocated timing & layout caches
    val targetPosition: MutableTargetPosition = MutableTargetPosition()
    val trajectoryCache: TrajectoryCache = TrajectoryCache()
    val hitbox: MutableHitbox = MutableHitbox()
    val inputCandidate: InputNoteCandidate = InputNoteCandidate()
    val activeConnectorBounds: MutableQuad = MutableQuad()

    // Mutable runtime simulation state
    var judged: Boolean = false
    var despawned: Boolean = false
    var judgment: Judgment = Judgment.NONE
    var accuracyError: Double = 0.0
    var visualProgress: Double = -10.0
    var visible: Boolean = false
    var capturedTouchId: Int = InputNoteCandidate.NO_TOUCH_ID
    var capturedTouchTime: Double = 0.0
    var bestTouchTime: Double = DEFAULT_BEST_TOUCH_TIME
    var bestTouchMatchesDirection: Boolean = false
    var hasActiveHold: Boolean = false
    var activeHoldBoundsValid: Boolean = false

    fun resetRuntime() {
        judged = false
        despawned = false
        judgment = Judgment.NONE
        accuracyError = 0.0
        visualProgress = -10.0
        visible = false
        capturedTouchId = InputNoteCandidate.NO_TOUCH_ID
        capturedTouchTime = 0.0
        bestTouchTime = DEFAULT_BEST_TOUCH_TIME
        bestTouchMatchesDirection = false
        hasActiveHold = false
        activeHoldBoundsValid = false
        trajectoryCache.reset()
        inputCandidate.reset()
    }

    companion object {
        const val NO_INDEX: Int = -1
        const val DEFAULT_BEST_TOUCH_TIME: Double = -1e8
    }
}

/**
 * Preallocated slide/guide/damage connector segment between two [NoteEntity] endpoints.
 */
class ConnectorEntity(
    val id: Int,
    val headIndex: Int,
    val tailIndex: Int,
    val segmentHeadIndex: Int,
    val segmentTailIndex: Int,
    val activeHeadIndex: Int,
    val activeTailIndex: Int,
    val kind: ConnectorKind,
    val ease: EaseType,
    val startTime: Double,
    val endTime: Double,
) {
    val headTrajectory: TrajectoryCache = TrajectoryCache()
    val tailTrajectory: TrajectoryCache = TrajectoryCache()
    val inputBounds: MutableQuad = MutableQuad()

    var visualState: ConnectorVisualState = ConnectorVisualState.WAITING
    var visible: Boolean = false
    var headProgress: Double = -10.0
    var tailProgress: Double = -10.0
    var activeLane: Double = 0.0
    var activeSize: Double = 0.0

    fun resetRuntime() {
        headTrajectory.reset()
        tailTrajectory.reset()
        visualState = ConnectorVisualState.WAITING
        visible = false
        headProgress = -10.0
        tailProgress = -10.0
        activeLane = 0.0
        activeSize = 0.0
    }
}

/**
 * Preallocated simultaneous-note line connecting two notes at the same beat.
 */
class SimLineEntity(
    val id: Int,
    val leftNoteIndex: Int,
    val rightNoteIndex: Int,
    val targetTime: Double,
) {
    var visible: Boolean = false

    fun resetRuntime() {
        visible = false
    }
}

enum class GameEventType(val code: Int) {
    NONE(0),
    NOTE_JUDGED(1),
    SLIDE_HOLD_START(2),
    SLIDE_HOLD_END(3),
    EMPTY_LANE_HIT(4),
    LEVEL_COMPLETE(5),
}

/**
 * Preallocated event payload emitted by [GameWorld.step] for the Renderer (particles/effects)
 * and Audio Engine (low-latency SFX) to consume with zero heap allocations.
 */
class MutableGameEvent(
    var type: GameEventType = GameEventType.NONE,
    var noteId: Int = -1,
    var kind: NoteKind = NoteKind.NORM_TAP,
    var judgment: Judgment = Judgment.NONE,
    var isCritical: Boolean = false,
    var lane: Double = 0.0,
    var size: Double = 1.0,
    var direction: FlickDirection = FlickDirection.UP_OMNI,
    var errorSeconds: Double = 0.0,
    var eventTime: Double = 0.0,
    var combo: Int = 0,
) {
    fun set(
        type: GameEventType,
        noteId: Int,
        kind: NoteKind,
        judgment: Judgment,
        isCritical: Boolean,
        lane: Double,
        size: Double,
        direction: FlickDirection,
        errorSeconds: Double,
        eventTime: Double,
        combo: Int,
    ) {
        this.type = type
        this.noteId = noteId
        this.kind = kind
        this.judgment = judgment
        this.isCritical = isCritical
        this.lane = lane
        this.size = size
        this.direction = direction
        this.errorSeconds = errorSeconds
        this.eventTime = eventTime
        this.combo = combo
    }
}

/**
 * Fixed-capacity Zero-GC per-frame event buffer.
 */
class GameEventBuffer(val capacity: Int = DEFAULT_CAPACITY) {
    private val items: Array<MutableGameEvent> = Array(capacity) { MutableGameEvent() }
    var count: Int = 0
        private set

    fun clear() {
        count = 0
    }

    fun get(index: Int): MutableGameEvent = items[index]

    fun emit(
        type: GameEventType,
        noteId: Int = -1,
        kind: NoteKind = NoteKind.NORM_TAP,
        judgment: Judgment = Judgment.NONE,
        isCritical: Boolean = false,
        lane: Double = 0.0,
        size: Double = 1.0,
        direction: FlickDirection = FlickDirection.UP_OMNI,
        errorSeconds: Double = 0.0,
        eventTime: Double = 0.0,
        combo: Int = 0,
    ) {
        if (count >= capacity) return
        items[count++].set(
            type = type,
            noteId = noteId,
            kind = kind,
            judgment = judgment,
            isCritical = isCritical,
            lane = lane,
            size = size,
            direction = direction,
            errorSeconds = errorSeconds,
            eventTime = eventTime,
            combo = combo,
        )
    }

    companion object {
        const val DEFAULT_CAPACITY = 256
    }
}
