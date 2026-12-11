package com.mog30.pulselane.ui.editor

import com.mog30.pulselane.core.model.chart.ChartConnectorEase
import com.mog30.pulselane.core.model.chart.ChartConnectorType
import com.mog30.pulselane.core.model.chart.ChartFlickDirection
import com.mog30.pulselane.core.model.chart.ChartNoteType
import com.mog30.pulselane.core.model.chart.ChartTimeScaleEase
import com.mog30.pulselane.data.editor.EditorBpmJson
import com.mog30.pulselane.data.editor.EditorNoteJson
import com.mog30.pulselane.data.editor.EditorProjectJson
import com.mog30.pulselane.data.editor.EditorTimeScaleJson
import com.mog30.pulselane.engine.difficulty.DifficultyBreakdown
import com.mog30.pulselane.engine.difficulty.DifficultyCalculator
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

enum class EditorTool(val label: String) {
    TAP("Tap"),
    CRITICAL_TAP("Crit"),
    FLICK("Flick"),
    CRITICAL_FLICK("C.Flick"),
    TRACE("Trace"),
    SLIDE("Slide"),
    DAMAGE("Damage"),
    ERASER("Erase"),
}

enum class BeatDivision(val stepsPerBeat: Int, val label: String) {
    DIV_1(1, "1/1"),
    DIV_2(2, "1/2"),
    DIV_4(4, "1/4"),
    DIV_8(8, "1/8"),
    DIV_12(12, "1/12"),
    DIV_16(16, "1/16"),
}

data class EditorState(
    val project: EditorProjectJson = EditorProjectJson(),
    val selectedTool: EditorTool = EditorTool.TAP,
    val selectedFlickDirection: ChartFlickDirection = ChartFlickDirection.UP,
    val selectedConnectorEase: ChartConnectorEase = ChartConnectorEase.LINEAR,
    val noteWidth: Int = 2,
    val beatDivision: BeatDivision = BeatDivision.DIV_4,
    val scrollBeat: Double = 0.0,
    val zoomPxPerBeat: Float = 92f,
    val activeSlideIndex: Int? = null,
    val isDirty: Boolean = false,
    val undoStack: List<EditorProjectJson> = emptyList(),
    val redoStack: List<EditorProjectJson> = emptyList(),
    val difficulty: DifficultyBreakdown = DifficultyCalculator.calculate(project.toChart()),
) {
    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()
}

/**
 * Pure-JVM state reducer for the PulseLane in-game level editor.
 * Guarantees deterministic beat snapping, undo/redo history, slide chain management,
 * and immediate live [DifficultyCalculator] updates on every edit.
 */
object EditorReducer {

    private const val MAX_HISTORY = 40
    private const val BEAT_HIT_EPSILON = 0.08

    fun snapBeat(rawBeat: Double, division: BeatDivision): Double {
        val clamped = max(0.0, rawBeat)
        val steps = division.stepsPerBeat.toDouble()
        return round(clamped * steps) / steps
    }

    fun clampLeftLane(rawLeft: Int, width: Int): Int {
        val safeW = width.coerceIn(1, 12)
        return rawLeft.coerceIn(-6, 6 - safeW)
    }

    fun placeOrEraseAt(state: EditorState, rawBeat: Double, rawLane: Int): EditorState {
        val beat = snapBeat(rawBeat, state.beatDivision)
        val clampedLeft = clampLeftLane(rawLane, state.noteWidth)
        return if (state.selectedTool == EditorTool.ERASER) {
            eraseAt(state, beat, rawLane.toDouble() + 0.5)
        } else if (state.selectedTool == EditorTool.SLIDE) {
            addSlideNode(state, beat, clampedLeft.toDouble())
        } else {
            val newNote = when (state.selectedTool) {
                EditorTool.TAP -> EditorNoteJson(beat = beat, left = clampedLeft.toDouble(), size = state.noteWidth.toDouble())
                EditorTool.CRITICAL_TAP -> EditorNoteJson(
                    beat = beat,
                    left = clampedLeft.toDouble(),
                    size = state.noteWidth.toDouble(),
                    isCritical = true,
                )
                EditorTool.FLICK -> EditorNoteJson(
                    beat = beat,
                    left = clampedLeft.toDouble(),
                    size = state.noteWidth.toDouble(),
                    flickDirection = state.selectedFlickDirection.name,
                )
                EditorTool.CRITICAL_FLICK -> EditorNoteJson(
                    beat = beat,
                    left = clampedLeft.toDouble(),
                    size = state.noteWidth.toDouble(),
                    isCritical = true,
                    flickDirection = state.selectedFlickDirection.name,
                )
                EditorTool.TRACE -> EditorNoteJson(
                    beat = beat,
                    left = clampedLeft.toDouble(),
                    size = state.noteWidth.toDouble(),
                    noteType = ChartNoteType.TRACE.name,
                )
                EditorTool.DAMAGE -> EditorNoteJson(
                    beat = beat,
                    left = clampedLeft.toDouble(),
                    size = state.noteWidth.toDouble(),
                    noteType = ChartNoteType.DAMAGE.name,
                )
                else -> return state
            }
            val nextSlides = state.project.slides.toMutableList()
            nextSlides.add(listOf(newNote))
            commitProject(state.copy(activeSlideIndex = null), state.project.copy(slides = nextSlides))
        }
    }

    private fun addSlideNode(state: EditorState, beat: Double, left: Double): EditorState {
        val node = EditorNoteJson(
            beat = beat,
            left = left,
            size = state.noteWidth.toDouble(),
            connectorType = ChartConnectorType.ACTIVE.name,
            connectorEase = state.selectedConnectorEase.name,
        )
        val slides = state.project.slides.toMutableList()
        val activeIdx = state.activeSlideIndex
        return if (activeIdx != null && activeIdx in slides.indices) {
            val updatedChain = (slides[activeIdx] + node).sortedBy { it.beat }
            slides[activeIdx] = updatedChain
            commitProject(state, state.project.copy(slides = slides))
        } else {
            slides.add(listOf(node))
            val newIdx = slides.lastIndex
            commitProject(state.copy(activeSlideIndex = newIdx), state.project.copy(slides = slides))
        }
    }

    private fun eraseAt(state: EditorState, beat: Double, hitLaneX: Double): EditorState {
        val tolerance = max(BEAT_HIT_EPSILON, 0.5 / state.beatDivision.stepsPerBeat)
        val nextSlides = ArrayList<List<EditorNoteJson>>(state.project.slides.size)
        var removedAny = false

        for (chain in state.project.slides) {
            val remaining = chain.filterNot { note ->
                val hit = abs(note.beat - beat) <= tolerance &&
                    hitLaneX >= note.left - 0.1 &&
                    hitLaneX <= note.left + note.size + 0.1
                if (hit) removedAny = true
                hit
            }
            if (remaining.isNotEmpty()) {
                nextSlides.add(remaining)
            }
        }
        if (!removedAny) return state
        return commitProject(state.copy(activeSlideIndex = null), state.project.copy(slides = nextSlides))
    }

    fun finishSlide(state: EditorState): EditorState =
        state.copy(activeSlideIndex = null)

    fun upsertBpm(state: EditorState, rawBeat: Double, bpm: Double): EditorState {
        if (!bpm.isFinite() || bpm <= 1.0 || bpm > 1000.0) return state
        val beat = snapBeat(rawBeat, state.beatDivision)
        val filtered = state.project.bpms.filterNot { abs(it.beat - beat) < 1e-6 }
        val nextBpms = (filtered + EditorBpmJson(beat = beat, bpm = bpm)).sortedBy { it.beat }
        return commitProject(state, state.project.copy(bpms = nextBpms))
    }

    fun removeBpm(state: EditorState, beat: Double): EditorState {
        if (state.project.bpms.size <= 1) return state
        val nextBpms = state.project.bpms.filterNot { abs(it.beat - beat) < 1e-6 }
        if (nextBpms.isEmpty()) return state
        return commitProject(state, state.project.copy(bpms = nextBpms))
    }

    fun upsertTimeScale(
        state: EditorState,
        rawBeat: Double,
        timeScale: Double,
        ease: ChartTimeScaleEase = ChartTimeScaleEase.NONE,
    ): EditorState {
        if (!timeScale.isFinite()) return state
        val beat = snapBeat(rawBeat, state.beatDivision)
        val filtered = state.project.timeScales.filterNot { abs(it.beat - beat) < 1e-6 }
        val nextTs = (filtered + EditorTimeScaleJson(beat = beat, timeScale = timeScale, ease = ease.code))
            .sortedBy { it.beat }
        return commitProject(state, state.project.copy(timeScales = nextTs))
    }

    fun removeTimeScale(state: EditorState, beat: Double): EditorState {
        val nextTs = state.project.timeScales.filterNot { abs(it.beat - beat) < 1e-6 }
        return commitProject(state, state.project.copy(timeScales = nextTs))
    }

    fun updateMetadata(
        state: EditorState,
        title: String = state.project.title,
        artists: String = state.project.artists,
        author: String = state.project.author,
        description: String = state.project.description,
        tags: List<String> = state.project.tags,
        authorRating: Int? = state.project.authorRating,
        useAutoRating: Boolean = state.project.useAutoRating,
        bgmOffsetMs: Double = state.project.bgmOffsetMs,
        coverPath: String? = state.project.coverPath,
        bgmPath: String = state.project.bgmPath,
    ): EditorState {
        val updated = state.project.copy(
            title = title,
            artists = artists,
            author = author,
            description = description,
            tags = tags,
            authorRating = authorRating,
            useAutoRating = useAutoRating,
            bgmOffsetMs = bgmOffsetMs,
            coverPath = coverPath,
            bgmPath = bgmPath,
        )
        return commitProject(state, updated)
    }

    fun undo(state: EditorState): EditorState {
        if (state.undoStack.isEmpty()) return state
        val prev = state.undoStack.last()
        val newUndo = state.undoStack.dropLast(1)
        val newRedo = (state.redoStack + state.project).takeLast(MAX_HISTORY)
        return state.copy(
            project = prev,
            activeSlideIndex = null,
            isDirty = true,
            undoStack = newUndo,
            redoStack = newRedo,
            difficulty = DifficultyCalculator.calculate(prev.toChart()),
        )
    }

    fun redo(state: EditorState): EditorState {
        if (state.redoStack.isEmpty()) return state
        val next = state.redoStack.last()
        val newRedo = state.redoStack.dropLast(1)
        val newUndo = (state.undoStack + state.project).takeLast(MAX_HISTORY)
        return state.copy(
            project = next,
            activeSlideIndex = null,
            isDirty = true,
            undoStack = newUndo,
            redoStack = newRedo,
            difficulty = DifficultyCalculator.calculate(next.toChart()),
        )
    }

    private fun commitProject(state: EditorState, nextProject: EditorProjectJson): EditorState {
        val newUndo = (state.undoStack + state.project).takeLast(MAX_HISTORY)
        return state.copy(
            project = nextProject,
            isDirty = true,
            undoStack = newUndo,
            redoStack = emptyList(),
            difficulty = DifficultyCalculator.calculate(nextProject.toChart()),
        )
    }
}
