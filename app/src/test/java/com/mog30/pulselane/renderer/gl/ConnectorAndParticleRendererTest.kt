package com.mog30.pulselane.renderer.gl

import com.mog30.pulselane.core.model.chart.Chart
import com.mog30.pulselane.core.model.chart.ChartBpm
import com.mog30.pulselane.core.model.chart.ChartConnectorEase
import com.mog30.pulselane.core.model.chart.ChartConnectorType
import com.mog30.pulselane.core.model.chart.ChartNote
import com.mog30.pulselane.core.model.sonolus.ParticleDataJson
import com.mog30.pulselane.core.model.sonolus.ParticleDefinitionJson
import com.mog30.pulselane.core.model.sonolus.ParticleEffectJson
import com.mog30.pulselane.core.model.sonolus.ParticleGroupJson
import com.mog30.pulselane.core.model.sonolus.ParticlePropertyJson
import com.mog30.pulselane.core.model.sonolus.ParticleSpriteRectJson
import com.mog30.pulselane.engine.judgment.MutableTouch
import com.mog30.pulselane.engine.world.GameWorld
import com.mog30.pulselane.engine.world.GameWorldConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI

class ConnectorAndParticleRendererTest {

    @Test
    fun connectorRendererTessellatesCurvedSlideAndEmitsActiveSlideHead() {
        val chart = Chart(
            bpms = listOf(ChartBpm(beat = 0.0, bpm = 120.0)), // 0.5s/beat
            slides = listOf(
                listOf(
                    ChartNote(
                        groupId = ChartNote.DEFAULT_GROUP_ID,
                        beat = 2.0, // t = 1.0s
                        left = -4.0,
                        size = 2.0,
                        connectorType = ChartConnectorType.ACTIVE,
                        connectorEase = ChartConnectorEase.IN_OUT,
                    ),
                    ChartNote(
                        groupId = ChartNote.DEFAULT_GROUP_ID,
                        beat = 4.0, // t = 2.0s
                        left = 2.0,
                        size = 2.0,
                    ),
                ),
            ),
        )
        val world = GameWorld.fromChart(chart, GameWorldConfig(autoPlay = true))
        val renderer = ConnectorRenderer(uvTable = null)
        val writer = QuadVertexWriter()

        // Mid-slide at t = 1.4s: curved connector emits >= 8 ribbon quads + 3 active slide head slices
        world.step(now = 1.4, dt = 1.0 / 60.0)
        renderer.emitConnectors(world, writer)
        assertTrue("expected curved strips + 3 head slices, got ${writer.quadCount}", writer.quadCount >= 11)
    }

    @Test
    fun particleSystemPlaysSonolusParticleDataAndFallbackBursts() {
        val particleData = ParticleDataJson(
            width = 256,
            height = 256,
            sprites = listOf(ParticleSpriteRectJson(0.0, 0.0, 64.0, 64.0)),
            effects = listOf(
                ParticleEffectJson(
                    name = "#NOTE_CIRCULAR_TAP_CYAN",
                    groups = listOf(
                        ParticleGroupJson(
                            count = 4,
                            particles = listOf(
                                ParticleDefinitionJson(
                                    sprite = 0,
                                    color = "#00e5ff",
                                    start = 0.0,
                                    duration = 1.0,
                                    x = ParticlePropertyJson(from = mapOf("c" to 0.0), to = mapOf("cosr1" to 1.0)),
                                    y = ParticlePropertyJson(from = mapOf("c" to 0.0), to = mapOf("sinr1" to 1.0)),
                                    w = ParticlePropertyJson(from = mapOf("c" to 0.3), to = mapOf("c" to 0.1)),
                                    h = ParticlePropertyJson(from = mapOf("c" to 0.3), to = mapOf("c" to 0.1)),
                                    a = ParticlePropertyJson(from = mapOf("c" to 1.0), to = mapOf("c" to 0.0), ease = "outQuad"),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )
        val uv = SpriteAtlasUvTable.fromParticleData(particleData)
        val system = ParticleSystemRenderer(uvTable = uv, particleData = particleData)

        val chart = Chart(
            bpms = listOf(ChartBpm(beat = 0.0, bpm = 120.0)),
            slides = listOf(listOf(ChartNote(groupId = ChartNote.DEFAULT_GROUP_ID, beat = 2.0, left = -1.0, size = 2.0))),
        )
        val world = GameWorld.fromChart(chart, GameWorldConfig(autoPlay = true))
        world.step(now = 1.0, dt = 1.0 / 60.0)

        system.consumeEvents(world.events, world.layout)
        system.update(0.05f)
        assertEquals(4, system.activeParticleCount)
        assertEquals(1, system.activeSlotEffectCount)

        val writer = QuadVertexWriter()
        system.emitSlotEffects(world.layout, writer)
        system.emitParticles(writer)
        assertEquals(5, writer.quadCount)

        // Advance past lifetime -> all particles & slot flashes expire cleanly
        system.update(1.0f)
        assertEquals(0, system.activeParticleCount)
        assertEquals(0, system.activeSlotEffectCount)
    }

    @Test
    fun touchFrameBridgePreservesSubFrameFlickPeakSpeedAndRetiresEndedPointers() {
        val bridge = TouchFrameBridge()
        val out = Array(8) { MutableTouch() }

        // Pointer 5 presses down, moves rapidly upward in sub-frame sample, then lifts slightly later
        bridge.onPointerDown(pointerId = 5, screenX = 0.0, screenY = -0.5, timeSeconds = 1.000)
        bridge.onPointerMove(pointerId = 5, screenX = 0.0, screenY = -0.3, timeSeconds = 1.005) // 40 units/sec straight UP!
        bridge.onPointerMove(pointerId = 5, screenX = 0.0, screenY = -0.3, timeSeconds = 1.016) // stationary by frame end

        val count1 = bridge.drainFrameTouches(out, nowSeconds = 1.016, frameDt = 1.0 / 60.0)
        assertEquals(1, count1)
        assertTrue(out[0].started)
        assertFalse(out[0].ended)
        assertEquals(40.0, out[0].speed, 1e-3)
        assertEquals(PI * 0.5, out[0].angle, 1e-6)

        // Next frame: pointer lifts
        bridge.onPointerUp(pointerId = 5, screenX = 0.0, screenY = -0.3, timeSeconds = 1.032)
        val count2 = bridge.drainFrameTouches(out, nowSeconds = 1.032, frameDt = 1.0 / 60.0)
        assertEquals(1, count2)
        assertFalse(out[0].started)
        assertTrue(out[0].ended)

        // Frame after lift: slot is retired
        val count3 = bridge.drainFrameTouches(out, nowSeconds = 1.048, frameDt = 1.0 / 60.0)
        assertEquals(0, count3)
    }
}
