package com.mog30.pulselane.data.parser.usc

import com.mog30.pulselane.core.model.sonolus.SonolusJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class UscDocument(
    val version: Int,
    val offset: Double,
    val objects: List<UscObject>,
)

sealed interface UscObject

data class UscBpmChange(
    val beat: Double,
    val bpm: Double,
) : UscObject

data class UscTimeScaleChange(
    val beat: Double,
    val timeScale: Double,
) : UscObject

data class UscTimeScaleGroup(
    val changes: List<UscTimeScaleChange>,
) : UscObject

data class UscSingleNote(
    val beat: Double,
    val timeScaleGroup: Int = 0,
    val lane: Double,
    val size: Double,
    val critical: Boolean,
    val trace: Boolean,
    val direction: String? = null,
) : UscObject

data class UscDamageNote(
    val beat: Double,
    val timeScaleGroup: Int = 0,
    val lane: Double,
    val size: Double,
) : UscObject

sealed interface UscSlideConnection {
    val beat: Double
    val timeScaleGroup: Int?
}

data class UscSlideStartConnection(
    override val beat: Double,
    override val timeScaleGroup: Int? = 0,
    val lane: Double,
    val size: Double,
    val critical: Boolean,
    val ease: String = "linear",
    val judgeType: String = "normal",
) : UscSlideConnection

data class UscSlideTickConnection(
    override val beat: Double,
    override val timeScaleGroup: Int? = 0,
    val lane: Double,
    val size: Double,
    val critical: Boolean? = null,
    val trace: Boolean = false,
    val ease: String = "linear",
) : UscSlideConnection

data class UscSlideAttachConnection(
    override val beat: Double,
    override val timeScaleGroup: Int? = null,
    val critical: Boolean? = null,
) : UscSlideConnection

data class UscSlideIgnoreConnection(
    override val beat: Double,
    override val timeScaleGroup: Int? = 0,
    val lane: Double,
    val size: Double,
    val ease: String = "linear",
) : UscSlideConnection

data class UscSlideEndConnection(
    override val beat: Double,
    override val timeScaleGroup: Int? = 0,
    val lane: Double,
    val size: Double,
    val critical: Boolean,
    val direction: String? = null,
    val judgeType: String = "normal",
) : UscSlideConnection

data class UscSlideNote(
    val active: Boolean = true,
    val critical: Boolean,
    val connections: List<UscSlideConnection>,
) : UscObject

data class UscGuideMidpoint(
    val beat: Double,
    val timeScaleGroup: Int = 0,
    val lane: Double,
    val size: Double,
    val ease: String = "linear",
)

data class UscGuideNote(
    val color: String = "green",
    val fade: String = "out",
    val midpoints: List<UscGuideMidpoint>,
) : UscObject

/**
 * Parses both USC v2 (`{ "version": 2, "usc": { "offset": ..., "objects": [...] } }`)
 * and legacy USC v1 (`{ "offset": ..., "objects": [...] }`) formats.
 */
object UscParser {

    fun parse(jsonText: String): UscDocument {
        val root = SonolusJson.instance.parseToJsonElement(jsonText).jsonObject
        val isV2 = root["version"]?.jsonPrimitive?.intOrNull == 2 && root["usc"] is JsonObject
        val body = if (isV2) root.getValue("usc").jsonObject else root
        val version = if (isV2) 2 else 1

        val offset = body["offset"]?.jsonPrimitive?.doubleOrNull ?: 0.0
        val objectsArray = body["objects"]?.jsonArray ?: JsonArray(emptyList())
        val objects = objectsArray.mapNotNull { parseObject(it.jsonObject) }

        return UscDocument(
            version = version,
            offset = offset,
            objects = objects,
        )
    }

    private fun parseObject(obj: JsonObject): UscObject? {
        return when (obj["type"]?.jsonPrimitive?.contentOrNull) {
            "bpm" -> UscBpmChange(
                beat = obj.reqDouble("beat"),
                bpm = obj.reqDouble("bpm"),
            )
            "timeScale" -> UscTimeScaleChange(
                beat = obj.reqDouble("beat"),
                timeScale = obj.reqDouble("timeScale"),
            )
            "timeScaleGroup" -> {
                val changes = obj["changes"]?.jsonArray?.map { elem ->
                    val c = elem.jsonObject
                    UscTimeScaleChange(
                        beat = c.reqDouble("beat"),
                        timeScale = c.reqDouble("timeScale"),
                    )
                }.orEmpty()
                UscTimeScaleGroup(changes = changes)
            }
            "single" -> UscSingleNote(
                beat = obj.reqDouble("beat"),
                timeScaleGroup = obj.optInt("timeScaleGroup") ?: 0,
                lane = obj.reqDouble("lane"),
                size = obj.reqDouble("size"),
                critical = obj.optBool("critical") ?: false,
                trace = obj.optBool("trace") ?: false,
                direction = obj.optString("direction"),
            )
            "damage" -> UscDamageNote(
                beat = obj.reqDouble("beat"),
                timeScaleGroup = obj.optInt("timeScaleGroup") ?: 0,
                lane = obj.reqDouble("lane"),
                size = obj.reqDouble("size"),
            )
            "slide" -> {
                val active = obj.optBool("active") ?: true
                val critical = obj.optBool("critical") ?: false
                val connections = obj["connections"]?.jsonArray?.mapNotNull { elem ->
                    parseSlideConnection(elem.jsonObject)
                }.orEmpty()
                UscSlideNote(
                    active = active,
                    critical = critical,
                    connections = connections,
                )
            }
            "guide" -> {
                val color = obj.optString("color") ?: "green"
                val fade = obj.optString("fade") ?: "out"
                val midpoints = obj["midpoints"]?.jsonArray?.map { elem ->
                    val m = elem.jsonObject
                    UscGuideMidpoint(
                        beat = m.reqDouble("beat"),
                        timeScaleGroup = m.optInt("timeScaleGroup") ?: 0,
                        lane = m.reqDouble("lane"),
                        size = m.reqDouble("size"),
                        ease = m.optString("ease") ?: "linear",
                    )
                }.orEmpty()
                UscGuideNote(color = color, fade = fade, midpoints = midpoints)
            }
            else -> null
        }
    }

    private fun parseSlideConnection(obj: JsonObject): UscSlideConnection? {
        return when (obj["type"]?.jsonPrimitive?.contentOrNull) {
            "start" -> {
                val judgeType = obj.optString("judgeType")
                    ?: if (obj.optBool("trace") == true) "trace" else "normal"
                UscSlideStartConnection(
                    beat = obj.reqDouble("beat"),
                    timeScaleGroup = obj.optInt("timeScaleGroup") ?: 0,
                    lane = obj.reqDouble("lane"),
                    size = obj.reqDouble("size"),
                    critical = obj.optBool("critical") ?: false,
                    ease = obj.optString("ease") ?: "linear",
                    judgeType = judgeType,
                )
            }
            "tick" -> UscSlideTickConnection(
                beat = obj.reqDouble("beat"),
                timeScaleGroup = obj.optInt("timeScaleGroup") ?: 0,
                lane = obj.reqDouble("lane"),
                size = obj.reqDouble("size"),
                critical = obj.optBool("critical"),
                trace = obj.optBool("trace") ?: false,
                ease = obj.optString("ease") ?: "linear",
            )
            "attach" -> UscSlideAttachConnection(
                beat = obj.reqDouble("beat"),
                timeScaleGroup = obj.optInt("timeScaleGroup"),
                critical = obj.optBool("critical"),
            )
            "ignore" -> UscSlideIgnoreConnection(
                beat = obj.reqDouble("beat"),
                timeScaleGroup = obj.optInt("timeScaleGroup") ?: 0,
                lane = obj.reqDouble("lane"),
                size = obj.reqDouble("size"),
                ease = obj.optString("ease") ?: "linear",
            )
            "end" -> {
                val judgeType = obj.optString("judgeType")
                    ?: if (obj.optBool("trace") == true) "trace" else "normal"
                UscSlideEndConnection(
                    beat = obj.reqDouble("beat"),
                    timeScaleGroup = obj.optInt("timeScaleGroup") ?: 0,
                    lane = obj.reqDouble("lane"),
                    size = obj.reqDouble("size"),
                    critical = obj.optBool("critical") ?: false,
                    direction = obj.optString("direction"),
                    judgeType = judgeType,
                )
            }
            else -> null
        }
    }

    private fun JsonObject.reqDouble(key: String): Double =
        getValue(key).jsonPrimitive.double

    private fun JsonObject.optInt(key: String): Int? =
        this[key]?.jsonPrimitive?.intOrNull

    private fun JsonObject.optBool(key: String): Boolean? =
        this[key]?.jsonPrimitive?.booleanOrNull

    private fun JsonObject.optString(key: String): String? =
        this[key]?.jsonPrimitive?.contentOrNull
}
