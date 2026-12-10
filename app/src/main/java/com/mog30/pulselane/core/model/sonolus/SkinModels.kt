package com.mog30.pulselane.core.model.sonolus

import kotlinx.serialization.Serializable

@Serializable
data class SkinItemJson(
    val name: String = "",
    val version: Int = 4,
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
data class SkinDataJson(
    val width: Int,
    val height: Int,
    val interpolation: Boolean = true,
    val sprites: List<SkinSpriteJson> = emptyList(),
)

@Serializable
data class SkinSpriteJson(
    val name: String,
    val x: Double,
    val y: Double,
    val w: Double,
    val h: Double,
    val transform: Transform2DJson = Transform2DJson.IDENTITY,
)
