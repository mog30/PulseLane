package com.mog30.pulselane.core.model.sonolus

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

object SonolusJson {
    val instance: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }
}

@Serializable
data class SrlJson(
    val hash: String? = null,
    val url: String? = null,
)

@Serializable(with = LocalizedTextSerializer::class)
data class LocalizedText(
    val values: Map<String, String> = emptyMap(),
) {
    fun resolve(preferredLocale: String = "en"): String {
        if (values.isEmpty()) return ""
        val normalized = preferredLocale.lowercase()
        values[normalized]?.takeIf { it.isNotBlank() }?.let { return it }
        val langOnly = normalized.substringBefore('-').substringBefore('_')
        values[langOnly]?.takeIf { it.isNotBlank() }?.let { return it }
        values["en"]?.takeIf { it.isNotBlank() }?.let { return it }
        values["ja"]?.takeIf { it.isNotBlank() }?.let { return it }
        return values.values.firstOrNull { it.isNotBlank() } ?: ""
    }

    companion object {
        val EMPTY = LocalizedText(emptyMap())
        fun of(text: String, locale: String = "en"): LocalizedText =
            if (text.isEmpty()) EMPTY else LocalizedText(mapOf(locale to text))
    }
}

object LocalizedTextSerializer : KSerializer<LocalizedText> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("LocalizedText")

    override fun deserialize(decoder: Decoder): LocalizedText {
        val jsonDecoder = decoder as? JsonDecoder
            ?: return LocalizedText.of(decoder.decodeString())
        return when (val element = jsonDecoder.decodeJsonElement()) {
            is JsonPrimitive -> LocalizedText.of(element.contentOrNull.orEmpty())
            is JsonObject -> {
                val map = buildMap {
                    for ((key, value) in element) {
                        val str = (value as? JsonPrimitive)?.contentOrNull
                        if (str != null) {
                            put(key.lowercase(), str)
                        }
                    }
                }
                LocalizedText(map)
            }
            else -> LocalizedText.EMPTY
        }
    }

    override fun serialize(encoder: Encoder, value: LocalizedText) {
        val jsonEncoder = encoder as? JsonEncoder
        if (jsonEncoder == null) {
            encoder.encodeString(value.resolve())
            return
        }
        val obj = buildJsonObject {
            for ((k, v) in value.values) {
                put(k, v)
            }
        }
        jsonEncoder.encodeJsonElement(obj)
    }
}

@Serializable(with = SonolusTagSerializer::class)
data class SonolusTagJson(
    val title: LocalizedText = LocalizedText.EMPTY,
    val icon: String? = null,
)

object SonolusTagSerializer : KSerializer<SonolusTagJson> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("SonolusTagJson")

    override fun deserialize(decoder: Decoder): SonolusTagJson {
        val jsonDecoder = decoder as? JsonDecoder
            ?: return SonolusTagJson(title = LocalizedText.of(decoder.decodeString()))
        return when (val element = jsonDecoder.decodeJsonElement()) {
            is JsonPrimitive -> SonolusTagJson(title = LocalizedText.of(element.contentOrNull.orEmpty()))
            is JsonObject -> {
                val titleElement = element["title"]
                val title = if (titleElement != null) {
                    jsonDecoder.json.decodeFromJsonElement(LocalizedTextSerializer, titleElement)
                } else {
                    LocalizedText.EMPTY
                }
                val icon = element["icon"]?.jsonPrimitive?.contentOrNull
                SonolusTagJson(title = title, icon = icon)
            }
            else -> SonolusTagJson()
        }
    }

    override fun serialize(encoder: Encoder, value: SonolusTagJson) {
        val jsonEncoder = encoder as? JsonEncoder
        if (jsonEncoder == null) {
            encoder.encodeString(value.title.resolve())
            return
        }
        val obj = buildJsonObject {
            put("title", jsonEncoder.json.encodeToJsonElement(LocalizedTextSerializer, value.title))
            if (value.icon != null) {
                put("icon", value.icon)
            }
        }
        jsonEncoder.encodeJsonElement(obj)
    }
}

@Serializable
data class UseItemRefJson(
    val useDefault: Boolean = true,
    val item: JsonElement? = null,
) {
    fun resolveItemName(): String? {
        if (useDefault) return null
        val element = item ?: return null
        return when (element) {
            is JsonPrimitive -> element.contentOrNull?.takeIf { it.isNotBlank() }
            is JsonObject -> element["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            else -> null
        }
    }
}

@Serializable
data class Transform2DJson(
    val x1: Map<String, Double> = emptyMap(),
    val y1: Map<String, Double> = emptyMap(),
    val x2: Map<String, Double> = emptyMap(),
    val y2: Map<String, Double> = emptyMap(),
    val x3: Map<String, Double> = emptyMap(),
    val y3: Map<String, Double> = emptyMap(),
    val x4: Map<String, Double> = emptyMap(),
    val y4: Map<String, Double> = emptyMap(),
) {
    companion object {
        val IDENTITY = Transform2DJson(
            x1 = mapOf("x1" to 1.0),
            y1 = mapOf("y1" to 1.0),
            x2 = mapOf("x2" to 1.0),
            y2 = mapOf("y2" to 1.0),
            x3 = mapOf("x3" to 1.0),
            y3 = mapOf("y3" to 1.0),
            x4 = mapOf("x4" to 1.0),
            y4 = mapOf("y4" to 1.0),
        )
    }
}
