package com.mog30.pulselane.renderer.gl

import com.mog30.pulselane.core.model.chart.Chart
import com.mog30.pulselane.core.model.chart.ChartBpm
import com.mog30.pulselane.core.model.chart.ChartFlickDirection
import com.mog30.pulselane.core.model.chart.ChartNote
import com.mog30.pulselane.core.model.sonolus.SkinDataJson
import com.mog30.pulselane.core.model.sonolus.SkinSpriteJson
import com.mog30.pulselane.engine.layout.MutableQuad
import com.mog30.pulselane.engine.world.GameWorld
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StageAndNoteRendererTest {

    @Test
    fun spriteAtlasUvTableComputesNormalizedBounds() {
        val skin = SkinDataJson(
            width = 1024,
            height = 512,
            sprites = listOf(
                SkinSpriteJson(name = "Sekai Normal Note Left", x = 128.0, y = 64.0, w = 256.0, h = 128.0),
            ),
        )
        val table = SpriteAtlasUvTable.fromSkinData(skin)
        val id = table.spriteIdOf("Sekai Normal Note Left")
        assertEquals(0, id)
        assertEquals(0.125f, table.u0(id), 1e-6f)
        assertEquals(0.125f, table.v0(id), 1e-6f)
        assertEquals(0.375f, table.u1(id), 1e-6f)
        assertEquals(0.375f, table.v1(id), 1e-6f)
        assertEquals(SpriteAtlasUvTable.NO_SPRITE, table.spriteIdOf("Missing"))
    }

    @Test
    fun quadVertexWriterPacksTexturedAndSolidSentinelQuadsSafely() {
        val writer = QuadVertexWriter(maxQuads = 2)
        val q = MutableQuad().set(-1.0, -0.5, 1.0, -0.5, -1.0, 0.5, 1.0, 0.5)
        writer.pushQuad(q, 0.1f, 0.2f, 0.8f, 0.9f, 0.5f, 0.6f, 0.7f, 0.8f)
        writer.pushSolidQuad(q, 0.2f, 0.3f, 0.4f, 0.9f)
        writer.pushSolidQuad(q, 1f, 1f, 1f, 1f) // ignored at capacity

        assertEquals(2, writer.quadCount)
        assertEquals(2, writer.prepareNativeBuffer())
        assertEquals(2 * QuadVertexWriter.FLOATS_PER_QUAD, writer.vertexBuffer.remaining())

        // Quad 0: textured bl (-1, -0.5) with uv (u0=0.1, v1=0.9)
        assertEquals(-1f, writer.vertexData[0], 1e-6f)
        assertEquals(-0.5f, writer.vertexData[1], 1e-6f)
        assertEquals(0.1f, writer.vertexData[2], 1e-6f)
        assertEquals(0.9f, writer.vertexData[3], 1e-6f)

        // Quad 1: solid sentinel uv = -1f
        val q1Offset = QuadVertexWriter.FLOATS_PER_QUAD
        assertEquals(QuadVertexWriter.SOLID_UV_SENTINEL, writer.vertexData[q1Offset + 2], 0f)
        assertEquals(QuadVertexWriter.SOLID_UV_SENTINEL, writer.vertexData[q1Offset + 3], 0f)
    }

    @Test
    fun stageAndNoteRendererEmitsStaticStageSimLinesAndNotes() {
        val chart = Chart(
            bpms = listOf(ChartBpm(beat = 0.0, bpm = 120.0)),
            slides = listOf(
                listOf(ChartNote(groupId = ChartNote.DEFAULT_GROUP_ID, beat = 2.0, left = -4.0, size = 2.0)),
                listOf(
                    ChartNote(
                        groupId = ChartNote.DEFAULT_GROUP_ID,
                        beat = 2.0,
                        left = 2.0,
                        size = 2.0,
                        flickDirection = ChartFlickDirection.UP_LEFT,
                        isCritical = true,
                    ),
                ),
            ),
        )
        val world = GameWorld.fromChart(chart)
        world.step(now = 0.8, dt = 1.0 / 60.0)

        val writer = QuadVertexWriter()
        val renderer = StageAndNoteRenderer(uvTable = null)
        renderer.emitStage(world, writer)
        assertTrue("static stage emits bg + 5 dividers + 2 borders + judgeLine = 9 quads", writer.quadCount == 9)

        renderer.emitSimLines(world, writer)
        assertEquals(10, writer.quadCount)

        renderer.emitNotes(world, writer)
        // 2 notes * 3 body slices + 1 flick arrow = 7 quads
        assertEquals(17, writer.quadCount)
    }
}
