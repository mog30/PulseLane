package com.mog30.pulselane.core.model.sonolus

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class BackgroundItemJson(
    val name: String = "",
    val version: Int = 2,
    val title: LocalizedText = LocalizedText.EMPTY,
    val subtitle: LocalizedText = LocalizedText.EMPTY,
    val author: LocalizedText = LocalizedText.EMPTY,
    val description: LocalizedText = LocalizedText.EMPTY,
    val tags: List<SonolusTagJson> = emptyList(),
    val thumbnail: SrlJson? = null,
    val data: SrlJson? = null,
    val image: SrlJson? = null,
    val configuration: SrlJson? = null,
)

@Serializable
enum class BackgroundFit {
    @SerialName("width")
    WIDTH,

    @SerialName("height")
    HEIGHT,

    @SerialName("contain")
    CONTAIN,

    @SerialName("cover")
    COVER,
}

@Serializable
data class BackgroundDataJson(
    val aspectRatio: Double = 16.0 / 9.0,
    val fit: BackgroundFit = BackgroundFit.HEIGHT,
    val color: String = "#000000",
)

@Serializable
data class BackgroundConfigurationJson(
    val blur: Double = 0.0,
    val mask: String = "#0000",
)
