package com.mog30.pulselane.ui.editor

import com.mog30.pulselane.core.model.chart.ChartConnectorEase
import com.mog30.pulselane.core.model.chart.ChartFlickDirection
import com.mog30.pulselane.core.model.chart.ChartNoteType
import com.mog30.pulselane.core.model.sonolus.SonolusJson
import com.mog30.pulselane.data.editor.ChartToUscExporter
import com.mog30.pulselane.data.editor.EditorProjectJson
import com.mog30.pulselane.data.parser.chart.ChartToLevelDataSerializer
import com.mog30.pulselane.data.parser.usc.UscToChartConverter
import com.mog30.pulselane.engine.world.GameWorld
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorProjectAndReducerTest {

    @Test
    fun beatSnappingAndLaneClampingStayInBounds() {
        assertEquals(0.0, EditorReducer.snapBeat(-2.5, BeatDivision.DIV_4), 1e-6)
        assertEquals(1.25, EditorReducer.snapBeat(1.22, BeatDivision.DIV_4), 1e-6)
        assertEquals(2.5, EditorReducer.snapBeat(2.49, BeatDivision.DIV_2), 1e-6)
        assertEquals(1.0 / 3.0, EditorReducer.snapBeat(0.34, BeatDivision.DIV_12), 0.05)

        assertEquals(-6, EditorReducer.clampLeftLane(-10, 2))
        assertEquals(4, EditorReducer.clampLeftLane(5, 2))
        assertEquals(0, EditorReducer.clampLeftLane(3, 6))
        assertEquals(-6, EditorReducer.clampLeftLane(0, 12))
    }

    @Test
    fun placeNotesChainSlideEraseAndUndoRedo() {
        var state = EditorState(
            project = EditorProjectJson(id = "test_proj", title = "My Custom Song"),
            selectedTool = EditorTool.TAP,
            noteWidth = 2,
            beatDivision = BeatDivision.DIV_4,
        )

        // Place Tap at beat 1.0, lane -2
        state = EditorReducer.placeOrEraseAt(state, rawBeat = 1.02, rawLane = -2)
        assertEquals(1, state.project.slides.size)
        assertEquals(1.0, state.project.slides[0][0].beat, 1e-6)
        assertEquals(-2.0, state.project.slides[0][0].left, 1e-6)
        assertTrue(state.isDirty)
        assertTrue(state.canUndo)

        // Place Critical Flick at beat 2.0
        state = state.copy(
            selectedTool = EditorTool.CRITICAL_FLICK,
            selectedFlickDirection = ChartFlickDirection.UP_RIGHT,
        )
        state = EditorReducer.placeOrEraseAt(state, rawBeat = 2.0, rawLane = 1)
        assertEquals(2, state.project.slides.size)
        val flickNote = state.project.slides[1][0]
        assertTrue(flickNote.isCritical)
        assertEquals(ChartFlickDirection.UP_RIGHT.name, flickNote.flickDirection)

        // Chain a 3-node curved slide
        state = state.copy(
            selectedTool = EditorTool.SLIDE,
            selectedConnectorEase = ChartConnectorEase.IN_OUT,
            noteWidth = 3,
        )
        state = EditorReducer.placeOrEraseAt(state, rawBeat = 3.0, rawLane = -4)
        assertNotNull(state.activeSlideIndex)
        state = EditorReducer.placeOrEraseAt(state, rawBeat = 4.0, rawLane = 0)
        state = EditorReducer.placeOrEraseAt(state, rawBeat = 5.0, rawLane = 2)
        assertEquals(3, state.project.slides.size)
        assertEquals(3, state.project.slides[2].size)
        state = EditorReducer.finishSlide(state)
        assertNull(state.activeSlideIndex)

        // Live osu!-style difficulty should be positive with notes present
        assertTrue(state.difficulty.noteCount >= 4)
        assertTrue(state.difficulty.rating > 0.0)

        // Erase the first tap note
        state = state.copy(selectedTool = EditorTool.ERASER)
        state = EditorReducer.placeOrEraseAt(state, rawBeat = 1.0, rawLane = -2)
        assertEquals(2, state.project.slides.size)

        // Undo restores the erased tap note
        state = EditorReducer.undo(state)
        assertEquals(3, state.project.slides.size)
        assertTrue(state.canRedo)

        // Redo re-applies the erase
        state = EditorReducer.redo(state)
        assertEquals(2, state.project.slides.size)
        assertFalse(state.canRedo)
    }

    @Test
    fun metadataBpmAndTimeScaleUpdatesWorkAndPreserveMinOneBpm() {
        var state = EditorState(project = EditorProjectJson(id = "meta_test"))

        state = EditorReducer.updateMetadata(
            state = state,
            title = "Neon Horizon",
            artists = "Synth Artist",
            author = "Mikhail",
            description = "Custom chart made in PulseLane editor",
            tags = listOf("electronic", "custom", "hard"),
            authorRating = 29,
            useAutoRating = false,
            bgmOffsetMs = -15.5,
            coverPath = "packs/levels/meta_test/cover.img",
            bgmPath = "packs/levels/meta_test/bgm.ogg",
        )
        assertEquals("Neon Horizon", state.project.title)
        assertEquals("Synth Artist", state.project.artists)
        assertEquals("Mikhail", state.project.author)
        assertEquals(29, state.project.authorRating)
        assertFalse(state.project.useAutoRating)
        assertEquals(-15.5, state.project.bgmOffsetMs, 1e-6)
        assertEquals(3, state.project.tags.size)

        // Upsert & remove BPM
        state = EditorReducer.upsertBpm(state, rawBeat = 16.0, bpm = 175.0)
        assertEquals(2, state.project.bpms.size)
        state = EditorReducer.removeBpm(state, beat = 16.0)
        assertEquals(1, state.project.bpms.size)
        // Cannot delete the last remaining BPM
        state = EditorReducer.removeBpm(state, beat = 0.0)
        assertEquals(1, state.project.bpms.size)

        // Upsert & remove TimeScale
        state = EditorReducer.upsertTimeScale(state, rawBeat = 8.0, timeScale = 1.5)
        assertEquals(1, state.project.timeScales.size)
        state = EditorReducer.removeTimeScale(state, beat = 8.0)
        assertTrue(state.project.timeScales.isEmpty())
    }

    @Test
    fun editorProjectJsonAndUscV2ExportRoundTripAndLoadIntoGameWorld() {
        var state = EditorState(
            project = EditorProjectJson(
                id = "roundtrip_1",
                title = "RoundTrip Anthem",
                artists = "UnitTest",
                author = "Tester",
                bgmOffsetMs = 25.0,
            ),
            beatDivision = BeatDivision.DIV_4,
            noteWidth = 2,
        )
        state = EditorReducer.upsertBpm(state, 0.0, 140.0)
        state = EditorReducer.upsertBpm(state, 8.0, 160.0)
        state = EditorReducer.upsertTimeScale(state, 4.0, 1.25)

        // Normal Tap
        state = state.copy(selectedTool = EditorTool.TAP)
        state = EditorReducer.placeOrEraseAt(state, 1.0, -4)

        // Trace
        state = state.copy(selectedTool = EditorTool.TRACE)
        state = EditorReducer.placeOrEraseAt(state, 2.0, -1)

        // Flick Left
        state = state.copy(selectedTool = EditorTool.FLICK, selectedFlickDirection = ChartFlickDirection.UP_LEFT)
        state = EditorReducer.placeOrEraseAt(state, 3.0, 2)

        // Damage
        state = state.copy(selectedTool = EditorTool.DAMAGE)
        state = EditorReducer.placeOrEraseAt(state, 4.0, 0)

        // 3-node Slide with OUT ease
        state = state.copy(selectedTool = EditorTool.SLIDE, selectedConnectorEase = ChartConnectorEase.OUT)
        state = EditorReducer.placeOrEraseAt(state, 5.0, -3)
        state = EditorReducer.placeOrEraseAt(state, 6.0, 0)
        state = EditorReducer.placeOrEraseAt(state, 7.0, 3)
        state = EditorReducer.finishSlide(state)

        // 1. JSON lossless persistence round-trip
        val encoded = SonolusJson.instance.encodeToString(EditorProjectJson.serializer(), state.project)
        val decoded = SonolusJson.instance.decodeFromString(EditorProjectJson.serializer(), encoded)
        assertEquals(state.project, decoded)

        // 2. USC v2 export -> UscToChartConverter round-trip
        val originalChart = decoded.toChart()
        val uscJson = ChartToUscExporter.exportToUscV2Json(originalChart)
        val parsedBack = UscToChartConverter.convert(uscJson)

        assertEquals(2, parsedBack.bpms.size)
        assertEquals(140.0, parsedBack.bpms[0].bpm, 1e-6)
        assertEquals(160.0, parsedBack.bpms[1].bpm, 1e-6)
        assertEquals(1, parsedBack.timeScales.size)
        assertEquals(1.25, parsedBack.timeScales[0].timeScale, 1e-6)
        assertEquals(5, parsedBack.slides.size)

        val damageNotes = parsedBack.slides.flatten().filter { it.noteType == ChartNoteType.DAMAGE }
        assertEquals(1, damageNotes.size)
        val traceNotes = parsedBack.slides.flatten().filter { it.noteType == ChartNoteType.TRACE }
        assertEquals(1, traceNotes.size)
        val flickNotes = parsedBack.slides.flatten().filter { it.flickDirection == ChartFlickDirection.UP_LEFT }
        assertEquals(1, flickNotes.size)
        val multiNodeSlides = parsedBack.slides.filter { it.size == 3 }
        assertEquals(1, multiNodeSlides.size)
        assertEquals(ChartConnectorEase.OUT, multiNodeSlides[0][0].connectorEase)

        // 3. Compile to LevelDataJson and load directly into GameWorld (Test Play pipeline)
        val levelData = ChartToLevelDataSerializer.serialize(originalChart)
        val world = GameWorld.fromLevelData(levelData)
        assertTrue(world.notes.isNotEmpty())
        assertTrue(world.connectors.isNotEmpty())
    }
}
