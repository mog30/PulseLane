package com.mog30.pulselane.renderer.agsl

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.Stroke
import com.mog30.pulselane.data.db.entity.UiEffectQuality

/**
 * Pure-JVM policy resolving whether real-time AGSL [RuntimeShader] effects should run
 * for a given [UiEffectQuality] setting and Android API level.
 */
data class EffectShaderPolicy(
    val useAgsl: Boolean,
    val animate: Boolean,
    val intensityScale: Float,
) {
    companion object {
        const val AGSL_MIN_API: Int = 33 // Android 13 (TIRAMISU)

        fun resolve(
            quality: UiEffectQuality,
            sdkInt: Int = Build.VERSION.SDK_INT,
        ): EffectShaderPolicy {
            val agslSupported = sdkInt >= AGSL_MIN_API
            return when (quality) {
                UiEffectQuality.ULTRA -> EffectShaderPolicy(
                    useAgsl = agslSupported,
                    animate = true,
                    intensityScale = 1.0f,
                )
                UiEffectQuality.BALANCED -> EffectShaderPolicy(
                    useAgsl = agslSupported,
                    animate = true,
                    intensityScale = 0.65f,
                )
                UiEffectQuality.BATTERY_SAVER -> EffectShaderPolicy(
                    useAgsl = false,
                    animate = false,
                    intensityScale = 0.35f,
                )
            }
        }
    }
}

/**
 * Pure-JVM palette color triplet (e.g. extracted via AndroidX `Palette` from song cover art)
 * converted into normalized RGB floats for AGSL uniforms and Compose fallback brushes.
 */
data class PaletteShaderColors(
    val primaryR: Float,
    val primaryG: Float,
    val primaryB: Float,
    val secondaryR: Float,
    val secondaryG: Float,
    val secondaryB: Float,
    val accentR: Float,
    val accentG: Float,
    val accentB: Float,
) {
    fun primaryColor(alpha: Float = 1f): Color = Color(primaryR, primaryG, primaryB, alpha)
    fun secondaryColor(alpha: Float = 1f): Color = Color(secondaryR, secondaryG, secondaryB, alpha)
    fun accentColor(alpha: Float = 1f): Color = Color(accentR, accentG, accentB, alpha)

    companion object {
        val DEFAULT = fromArgb(
            primaryArgb = 0xFF39C5BB.toInt(), // Miku Teal
            secondaryArgb = 0xFFFF5E8A.toInt(), // Expressive Pink
            accentArgb = 0xFFFFD54F.toInt(), // Critical Gold
        )

        fun fromArgb(primaryArgb: Int, secondaryArgb: Int, accentArgb: Int): PaletteShaderColors =
            PaletteShaderColors(
                primaryR = ((primaryArgb shr 16) and 0xFF) / 255f,
                primaryG = ((primaryArgb shr 8) and 0xFF) / 255f,
                primaryB = (primaryArgb and 0xFF) / 255f,
                secondaryR = ((secondaryArgb shr 16) and 0xFF) / 255f,
                secondaryG = ((secondaryArgb shr 8) and 0xFF) / 255f,
                secondaryB = (secondaryArgb and 0xFF) / 255f,
                accentR = ((accentArgb shr 16) and 0xFF) / 255f,
                accentG = ((accentArgb shr 8) and 0xFF) / 255f,
                accentB = (accentArgb and 0xFF) / 255f,
            )
    }
}

/**
 * AGSL shader sources for Material Design 3 Expressive+ effects in PulseLane:
 * - [NEURAL_SPARKLE_AGSL]: iridescent neural star-sparkle shimmer + interactive ripple.
 * - [LIQUID_MESH_EDGE_AGSL]: flowing 3-color liquid-plasma edge lighting around rounded bounds.
 */
object ExpressiveShaderSources {

    const val NEURAL_SPARKLE_AGSL: String = """
uniform float2 uResolution;
uniform float uTime;
uniform float uIntensity;
uniform float2 uTouchPos;
uniform float3 uPrimaryColor;
uniform float3 uSecondaryColor;

float hash21(float2 p) {
    p = fract(p * float2(123.34, 456.21));
    p += dot(p, p + 45.32);
    return fract(p.x * p.y);
}

float starLayer(float2 uv, float scale, float speed) {
    float2 gv = fract(uv * scale) - 0.5;
    float2 id = floor(uv * scale);
    float rnd = hash21(id);
    float phase = uTime * speed + rnd * 6.2831;
    float twinkle = 0.5 + 0.5 * sin(phase);
    float2 offset = float2(sin(rnd * 12.3 + uTime * 0.4), cos(rnd * 27.1 + uTime * 0.3)) * 0.25;
    float2 d = abs(gv - offset);
    float star = max(0.0, 1.0 - (d.x * 5.0 + d.y * 5.0)) * 0.35
               + exp(-length(d) * 18.0) * 0.85;
    return star * twinkle * step(0.68, rnd);
}

half4 main(float2 fragCoord) {
    float2 res = max(uResolution, float2(1.0));
    float2 uv = fragCoord / res;
    float aspect = res.x / res.y;
    float2 p = float2((uv.x - 0.5) * aspect, uv.y - 0.5);

    float s1 = starLayer(p + float2(uTime * 0.02, -uTime * 0.015), 9.0, 2.4);
    float s2 = starLayer(p - float2(uTime * 0.012, uTime * 0.022), 16.0, 3.6);
    float sparkle = clamp(s1 + s2 * 0.8, 0.0, 1.0);

    // Subtle organic wave aurora tint
    float wave = 0.5 + 0.5 * sin(uv.x * 4.5 + uTime * 0.8 + cos(uv.y * 3.5 - uTime * 0.6));
    float3 baseTint = mix(uPrimaryColor, uSecondaryColor, wave);

    // Interactive touch highlight halo
    float2 touchUv = uTouchPos / res;
    float touchDist = length((uv - touchUv) * float2(aspect, 1.0));
    float touchGlow = exp(-touchDist * 7.0) * 0.35;

    float alpha = clamp((sparkle * 0.65 + wave * 0.08 + touchGlow) * uIntensity, 0.0, 0.92);
    float3 rgb = mix(baseTint, float3(1.0, 0.98, 1.0), sparkle * 0.72);
    return half4(rgb * alpha, alpha);
}
"""

    const val LIQUID_MESH_EDGE_AGSL: String = """
uniform float2 uResolution;
uniform float uTime;
uniform float uCornerRadius;
uniform float uBorderThickness;
uniform float uPulse;
uniform float3 uColorA;
uniform float3 uColorB;
uniform float3 uColorC;

float sdRoundedBox(float2 p, float2 b, float r) {
    float2 q = abs(p) - b + float2(r);
    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
}

half4 main(float2 fragCoord) {
    float2 res = max(uResolution, float2(1.0));
    float2 center = res * 0.5;
    float2 p = fragCoord - center;
    float radius = min(uCornerRadius, min(center.x, center.y));
    float dist = sdRoundedBox(p, center, radius);

    // Signed distance inside the outer boundary (0 at outer edge, negative inward)
    float inset = -dist;
    float thickness = max(uBorderThickness * (1.0 + uPulse * 0.45), 1.0);
    float coreBand = smoothstep(thickness, 0.0, inset) * step(0.0, inset);
    float softBloom = exp(-max(inset, 0.0) / max(thickness * 2.2, 2.0)) * 0.42 * step(0.0, inset);

    float angle = atan(p.y, p.x);
    float flow1 = 0.5 + 0.5 * sin(angle * 2.0 + uTime * 1.9 + sin(angle * 3.0 - uTime * 1.1));
    float flow2 = 0.5 + 0.5 * cos(angle * 3.0 - uTime * 1.5);

    float3 meshColor = mix(uColorA, uColorB, flow1);
    meshColor = mix(meshColor, uColorC, flow2 * 0.55);

    float energy = (coreBand * 0.92 + softBloom) * (0.72 + 0.28 * uPulse);
    float alpha = clamp(energy, 0.0, 1.0);
    return half4(meshColor * alpha, alpha);
}
"""
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun createSparkleShader(): RuntimeShader =
    RuntimeShader(ExpressiveShaderSources.NEURAL_SPARKLE_AGSL)

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun createLiquidMeshShader(): RuntimeShader =
    RuntimeShader(ExpressiveShaderSources.LIQUID_MESH_EDGE_AGSL)

/**
 * Draws the Material Design 3 Expressive+ **Neural Expressive Sparkle** overlay.
 * Uses hardware-accelerated AGSL [RuntimeShader] on Android 13+ (API 33+) and gracefully
 * degrades to a lightweight Compose radial shimmer on API 26–32 or [UiEffectQuality.BATTERY_SAVER].
 */
fun Modifier.neuralExpressiveSparkle(
    timeSeconds: Float,
    quality: UiEffectQuality,
    colors: PaletteShaderColors = PaletteShaderColors.DEFAULT,
    intensity: Float = 0.75f,
    touchPosition: Offset = Offset(-1000f, -1000f),
): Modifier = composed {
    val policy = remember(quality) { EffectShaderPolicy.resolve(quality) }
    val effectiveIntensity = (intensity * policy.intensityScale).coerceIn(0f, 1f)

    if (policy.useAgsl && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val shader = remember { createSparkleShader() }
        drawWithCache {
            shader.setFloatUniform("uResolution", size.width, size.height)
            shader.setFloatUniform("uTime", if (policy.animate) timeSeconds else 0f)
            shader.setFloatUniform("uIntensity", effectiveIntensity)
            shader.setFloatUniform("uTouchPos", touchPosition.x, touchPosition.y)
            shader.setFloatUniform("uPrimaryColor", colors.primaryR, colors.primaryG, colors.primaryB)
            shader.setFloatUniform("uSecondaryColor", colors.secondaryR, colors.secondaryG, colors.secondaryB)
            val brush = ShaderBrush(shader)
            onDrawBehind {
                drawRect(brush = brush)
            }
        }
    } else {
        drawWithCache {
            val fallbackBrush = Brush.radialGradient(
                colors = listOf(
                    colors.primaryColor(0.24f * effectiveIntensity),
                    colors.secondaryColor(0.12f * effectiveIntensity),
                    Color.Transparent,
                ),
                center = Offset(size.width * 0.35f, size.height * 0.25f),
                radius = size.maxDimension.coerceAtLeast(1f) * 0.85f,
            )
            onDrawBehind {
                drawRect(brush = fallbackBrush)
            }
        }
    }
}

/**
 * Draws the **Edge Lighting (Liquid Mesh)** border glow reacting to music beat / combo [pulse].
 * Uses hardware-accelerated AGSL [RuntimeShader] on Android 13+ (API 33+) and falls back to
 * a sweep-gradient rounded stroke on API 26–32 or [UiEffectQuality.BATTERY_SAVER].
 */
fun Modifier.liquidMeshEdgeLighting(
    timeSeconds: Float,
    quality: UiEffectQuality,
    colors: PaletteShaderColors = PaletteShaderColors.DEFAULT,
    cornerRadiusPx: Float = 48f,
    borderThicknessPx: Float = 14f,
    pulse: Float = 0f,
): Modifier = composed {
    val policy = remember(quality) { EffectShaderPolicy.resolve(quality) }
    val clampedPulse = (pulse * policy.intensityScale).coerceIn(0f, 1f)

    if (policy.useAgsl && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val shader = remember { createLiquidMeshShader() }
        drawWithCache {
            shader.setFloatUniform("uResolution", size.width, size.height)
            shader.setFloatUniform("uTime", if (policy.animate) timeSeconds else 0f)
            shader.setFloatUniform("uCornerRadius", cornerRadiusPx)
            shader.setFloatUniform("uBorderThickness", borderThicknessPx * policy.intensityScale)
            shader.setFloatUniform("uPulse", clampedPulse)
            shader.setFloatUniform("uColorA", colors.primaryR, colors.primaryG, colors.primaryB)
            shader.setFloatUniform("uColorB", colors.secondaryR, colors.secondaryG, colors.secondaryB)
            shader.setFloatUniform("uColorC", colors.accentR, colors.accentG, colors.accentB)
            val brush = ShaderBrush(shader)
            onDrawWithContent {
                drawContent()
                drawRect(brush = brush)
            }
        }
    } else {
        drawWithCache {
            val fallbackAlpha = (0.45f + 0.35f * clampedPulse) * policy.intensityScale
            val strokeBrush = Brush.sweepGradient(
                colors = listOf(
                    colors.primaryColor(fallbackAlpha),
                    colors.secondaryColor(fallbackAlpha),
                    colors.accentColor(fallbackAlpha),
                    colors.primaryColor(fallbackAlpha),
                ),
            )
            val stroke = Stroke(width = (borderThicknessPx * 0.45f).coerceAtLeast(2f))
            val radius = CornerRadius(cornerRadiusPx, cornerRadiusPx)
            onDrawWithContent {
                drawContent()
                drawRoundRect(brush = strokeBrush, cornerRadius = radius, style = stroke)
            }
        }
    }
}
