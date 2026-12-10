package com.mog30.pulselane.core.model.sonolus

import kotlinx.serialization.Serializable

@Serializable
data class ParticleItemJson(
    val name: String = "",
    val version: Int = 3,
    val title: LocalizedText = LocalizedText.EMPTY,
    val subtitle: LocalizedText = LocalizedText.EMPTY,
    val author: LocalizedText = LocalizedText.EMPTY,
    val description: LocalizedText = LocalizedText.EMPTY,
    val tags: List<SonolusTagJson> = emptyList(),
    val thumbnail: SrlJson? = null,
    val data: SrlJson? = null,
    val texture: SrlJson? = null,
)

@Serializable
data class ParticleDataJson(
    val width: Int,
    val height: Int,
    val interpolation: Boolean = true,
    val sprites: List<ParticleSpriteRectJson> = emptyList(),
    val effects: List<ParticleEffectJson> = emptyList(),
)

@Serializable
data class ParticleSpriteRectJson(
    val x: Double,
    val y: Double,
    val w: Double,
    val h: Double,
)

@Serializable
data class ParticleEffectJson(
    val name: String,
    val transform: Transform2DJson = Transform2DJson.IDENTITY,
    val groups: List<ParticleGroupJson> = emptyList(),
)

@Serializable
data class ParticleGroupJson(
    val count: Int = 1,
    val particles: List<ParticleDefinitionJson> = emptyList(),
)

@Serializable
data class ParticleDefinitionJson(
    val sprite: Int,
    val color: String = "#fff",
    val start: Double = 0.0,
    val duration: Double = 1.0,
    val x: ParticlePropertyJson = ParticlePropertyJson(),
    val y: ParticlePropertyJson = ParticlePropertyJson(),
    val w: ParticlePropertyJson = ParticlePropertyJson(),
    val h: ParticlePropertyJson = ParticlePropertyJson(),
    val r: ParticlePropertyJson = ParticlePropertyJson(),
    val a: ParticlePropertyJson = ParticlePropertyJson(),
)

@Serializable
data class ParticlePropertyJson(
    val from: Map<String, Double> = emptyMap(),
    val to: Map<String, Double> = emptyMap(),
    val ease: String? = null,
)
