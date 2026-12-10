package com.mog30.pulselane.core.model.sonolus

import kotlinx.serialization.Serializable

@Serializable
data class EffectItemJson(
    val name: String = "",
    val version: Int = 5,
    val title: LocalizedText = LocalizedText.EMPTY,
    val subtitle: LocalizedText = LocalizedText.EMPTY,
    val author: LocalizedText = LocalizedText.EMPTY,
    val description: LocalizedText = LocalizedText.EMPTY,
    val tags: List<SonolusTagJson> = emptyList(),
    val thumbnail: SrlJson? = null,
    val data: SrlJson? = null,
    val audio: SrlJson? = null,
)

@Serializable
data class EffectDataJson(
    val clips: List<EffectClipJson> = emptyList(),
)

@Serializable
data class EffectClipJson(
    val name: String,
    val filename: String,
)
