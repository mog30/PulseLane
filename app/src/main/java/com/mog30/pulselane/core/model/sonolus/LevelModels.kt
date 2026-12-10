package com.mog30.pulselane.core.model.sonolus

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

@Serializable
data class LevelItemJson(
    val name: String = "",
    val version: Int = 1,
    val rating: Int? = null,
    val title: LocalizedText = LocalizedText.EMPTY,
    val artists: LocalizedText = LocalizedText.EMPTY,
    val author: LocalizedText = LocalizedText.EMPTY,
    val description: LocalizedText = LocalizedText.EMPTY,
    val tags: List<SonolusTagJson> = emptyList(),
    val engine: JsonElement? = null,
    val useSkin: UseItemRefJson = UseItemRefJson(),
    val useBackground: UseItemRefJson = UseItemRefJson(),
    val useEffect: UseItemRefJson = UseItemRefJson(),
    val useParticle: UseItemRefJson = UseItemRefJson(),
    val cover: SrlJson? = null,
    val bgm: SrlJson? = null,
    val preview: SrlJson? = null,
    val data: SrlJson? = null,
) {
    fun resolveEngineName(): String? = when (val element = engine) {
        is JsonPrimitive -> element.contentOrNull?.takeIf { it.isNotBlank() }
        is JsonObject -> element["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        else -> null
    }
}

@Serializable
data class LevelDataJson(
    val bgmOffset: Double = 0.0,
    val entities: List<LevelDataEntityJson> = emptyList(),
)

@Serializable
data class LevelDataEntityJson(
    val name: String? = null,
    val archetype: String,
    val data: List<EntityDataEntryJson> = emptyList(),
) {
    fun getValue(key: String): Double? = data.firstOrNull { it.name == key }?.value
    fun getRef(key: String): String? = data.firstOrNull { it.name == key }?.ref
}

@Serializable
data class EntityDataEntryJson(
    val name: String,
    val value: Double? = null,
    val ref: String? = null,
)
