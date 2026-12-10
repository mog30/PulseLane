package com.mog30.pulselane.renderer.agsl

import com.mog30.pulselane.core.model.sonolus.BackgroundConfigurationJson
import com.mog30.pulselane.core.model.sonolus.BackgroundDataJson
import com.mog30.pulselane.core.model.sonolus.BackgroundFit
import com.mog30.pulselane.data.db.entity.UiEffectQuality
import com.mog30.pulselane.engine.layout.MutableQuad
import com.mog30.pulselane.engine.layout.StageLayout
import com.mog30.pulselane.renderer.gl.BackgroundRenderer
import com.mog30.pulselane.renderer.gl.QuadVertexWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundAndShaderPolicyTest {

    @Test
    fun backgroundFitModesComputeExactQuadBounds() {
        val q = MutableQuad()

        // Screen 2.0 (18:9), BG 16:9 (~1.777) -> COVER should fit width (halfW=2.0, halfH=2.0/1.777)
        BackgroundRenderer.computeFittedQuad(2.0, 16.0 / 9.0, BackgroundFit.COVER, q)
        assertEquals(2.0, q.br.x, 1e-9)
        assertEquals(2.0 / (16.0 / 9.0), q.tr.y, 1e-9)

        // CONTAIN should fit height (halfH=1.0, halfW=16/9)
        BackgroundRenderer.computeFittedQuad(2.0, 16.0 / 9.0, BackgroundFit.CONTAIN, q)
        assertEquals(16.0 / 9.0, q.br.x, 1e-9)
        assertEquals(1.0, q.tr.y, 1e-9)

        // WIDTH & HEIGHT explicit
        BackgroundRenderer.computeFittedQuad(1.5, 2.0, BackgroundFit.WIDTH, q)
        assertEquals(1.5, q.br.x, 1e-9)
        assertEquals(0.75, q.tr.y, 1e-9)

        BackgroundRenderer.computeFittedQuad(1.5, 2.0, BackgroundFit.HEIGHT, q)
        assertEquals(2.0, q.br.x, 1e-9)
        assertEquals(1.0, q.tr.y, 1e-9)
    }

    @Test
    fun backgroundRendererParsesHexColorsAndEmitsImageMaskAndDimQuads() {
        val rgba4 = BackgroundRenderer.parseRgbaHex("#f088")
        assertEquals(1f, rgba4[0], 1e-5f)
        assertEquals(0f, rgba4[1], 1e-5f)
        assertEquals(8f / 15f, rgba4[2], 1e-5f)
        assertEquals(8f / 15f, rgba4[3], 1e-5f)

        val rgba8 = BackgroundRenderer.parseRgbaHex("#336699cc")
        assertEquals(0x33 / 255f, rgba8[0], 1e-5f)
        assertEquals(0x66 / 255f, rgba8[1], 1e-5f)
        assertEquals(0x99 / 255f, rgba8[2], 1e-5f)
        assertEquals(0xcc / 255f, rgba8[3], 1e-5f)

        val renderer = BackgroundRenderer(
            data = BackgroundDataJson(aspectRatio = 16.0 / 9.0, fit = BackgroundFit.COVER, color = "#102030"),
            config = BackgroundConfigurationJson(blur = 0.2, mask = "#00000080"),
            dimAlpha = 0.5f,
            hasTexture = true,
        )
        val writer = QuadVertexWriter()
        renderer.emitBackground(16.0 / 9.0, StageLayout(), writer)
        // 1 textured bg + 1 mask + 1 dim = 3 quads
        assertEquals(3, writer.quadCount)
        // First quad is textured (u >= 0), second and third are solid sentinels (u = -1)
        assertEquals(0f, writer.vertexData[2], 0f)
        assertEquals(QuadVertexWriter.SOLID_UV_SENTINEL, writer.vertexData[QuadVertexWriter.FLOATS_PER_QUAD + 2], 0f)
    }

    @Test
    fun effectShaderPolicyEnforcesApi33GateAndBatterySaverFallback() {
        // Android 12 (API 32) never uses AGSL
        val api32Ultra = EffectShaderPolicy.resolve(UiEffectQuality.ULTRA, sdkInt = 32)
        assertFalse(api32Ultra.useAgsl)
        assertTrue(api32Ultra.animate)
        assertEquals(1.0f, api32Ultra.intensityScale, 0f)

        // Android 13 (API 33) enables AGSL for ULTRA and BALANCED
        val api33Ultra = EffectShaderPolicy.resolve(UiEffectQuality.ULTRA, sdkInt = 33)
        assertTrue(api33Ultra.useAgsl)
        assertEquals(1.0f, api33Ultra.intensityScale, 0f)

        val api33Balanced = EffectShaderPolicy.resolve(UiEffectQuality.BALANCED, sdkInt = 33)
        assertTrue(api33Balanced.useAgsl)
        assertEquals(0.65f, api33Balanced.intensityScale, 1e-6f)

        // BATTERY_SAVER disables AGSL and animation even on API 36
        val api36Saver = EffectShaderPolicy.resolve(UiEffectQuality.BATTERY_SAVER, sdkInt = 36)
        assertFalse(api36Saver.useAgsl)
        assertFalse(api36Saver.animate)
    }

    @Test
    fun paletteColorsAndAgslShaderSourcesAreWellFormed() {
        val c = PaletteShaderColors.fromArgb(0xFF39C5BB.toInt(), 0xFFFF5E8A.toInt(), 0xFFFFD54F.toInt())
        assertEquals(0x39 / 255f, c.primaryR, 1e-5f)
        assertEquals(0xC5 / 255f, c.primaryG, 1e-5f)
        assertEquals(0xBB / 255f, c.primaryB, 1e-5f)

        assertTrue(ExpressiveShaderSources.NEURAL_SPARKLE_AGSL.contains("half4 main(float2 fragCoord)"))
        assertTrue(ExpressiveShaderSources.NEURAL_SPARKLE_AGSL.contains("uniform float uTime"))
        assertTrue(ExpressiveShaderSources.LIQUID_MESH_EDGE_AGSL.contains("half4 main(float2 fragCoord)"))
        assertTrue(ExpressiveShaderSources.LIQUID_MESH_EDGE_AGSL.contains("uniform float uPulse"))
    }
}
