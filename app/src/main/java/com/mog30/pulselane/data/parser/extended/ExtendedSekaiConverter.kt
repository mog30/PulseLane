package com.mog30.pulselane.data.parser.extended

import com.mog30.pulselane.core.model.sonolus.EntityDataEntryJson
import com.mog30.pulselane.core.model.sonolus.LevelDataEntityJson
import com.mog30.pulselane.core.model.sonolus.LevelDataJson
import kotlin.math.roundToInt

/**
 * Converts legacy `chcy-pjsekai-extended` [LevelDataJson] charts into Next SEKAI [LevelDataJson].
 * Mirrors `Sources/sonolus-next-sekai-engine/sekai/lib/converter.py`.
 */
object ExtendedSekaiConverter {

    private val NOTE_TYPE_MAPPING: Map<String, String> = mapOf(
        "NormalTapNote" to "NormalTapNote",
        "CriticalTapNote" to "CriticalTapNote",
        "NormalFlickNote" to "NormalFlickNote",
        "CriticalFlickNote" to "CriticalFlickNote",
        "NormalSlideStartNote" to "NormalHeadTapNote",
        "CriticalSlideStartNote" to "CriticalHeadTapNote",
        "NormalSlideEndNote" to "NormalTailReleaseNote",
        "CriticalSlideEndNote" to "CriticalTailReleaseNote",
        "NormalSlideEndFlickNote" to "NormalTailFlickNote",
        "CriticalSlideEndFlickNote" to "CriticalTailFlickNote",
        "IgnoredSlideTickNote" to "TransientHiddenTickNote",
        "NormalSlideTickNote" to "NormalTickNote",
        "CriticalSlideTickNote" to "CriticalTickNote",
        "HiddenSlideTickNote" to "AnchorNote",
        "NormalAttachedSlideTickNote" to "NormalTickNote",
        "CriticalAttachedSlideTickNote" to "CriticalTickNote",
        "NormalTraceNote" to "NormalTraceNote",
        "CriticalTraceNote" to "CriticalTraceNote",
        "DamageNote" to "DamageNote",
        "NormalTraceFlickNote" to "NormalTraceFlickNote",
        "CriticalTraceFlickNote" to "CriticalTraceFlickNote",
        "NonDirectionalTraceFlickNote" to "NormalTraceFlickNote",
        "HiddenSlideStartNote" to "AnchorNote",
        "NormalTraceSlideStartNote" to "NormalHeadTraceNote",
        "CriticalTraceSlideStartNote" to "CriticalHeadTraceNote",
        "NormalTraceSlideEndNote" to "NormalTailTraceNote",
        "CriticalTraceSlideEndNote" to "CriticalTailTraceNote",
    )

    private val ACTIVE_CONNECTOR_KIND_MAPPING: Map<String, Int> = mapOf(
        "NormalSlideConnector" to 1,
        "CriticalSlideConnector" to 2,
    )

    private val EXTENDED_MARKER_ARCHETYPES: Set<String> = setOf(
        "TimeScaleGroup",
        "NormalSlideStartNote",
        "CriticalSlideStartNote",
        "NormalSlideConnector",
        "CriticalSlideConnector",
        "Guide",
    )

    private class MutableEntity(
        var name: String? = null,
        val archetype: String,
        val beat: Double = -1.0,
        val data: MutableList<EntityDataEntryJson> = mutableListOf(),
    ) {
        fun setOrReplaceValue(key: String, value: Double) {
            val idx = data.indexOfFirst { it.name == key }
            val entry = EntityDataEntryJson(key, value = value)
            if (idx >= 0) data[idx] = entry else data.add(entry)
        }

        fun setOrReplaceRef(key: String, ref: String) {
            val idx = data.indexOfFirst { it.name == key }
            val entry = EntityDataEntryJson(key, ref = ref)
            if (idx >= 0) data[idx] = entry else data.add(entry)
        }

        fun toImmutable(): LevelDataEntityJson = LevelDataEntityJson(
            name = name,
            archetype = archetype,
            data = data.toList(),
        )
    }

    fun isExtendedSekai(data: LevelDataJson): Boolean =
        data.entities.any { it.archetype in EXTENDED_MARKER_ARCHETYPES }

    fun convertIfNeeded(data: LevelDataJson): LevelDataJson =
        if (isExtendedSekai(data)) convert(data) else data

    fun convert(data: LevelDataJson): LevelDataJson {
        val rawEntities = data.entities
        val indexByName = hashMapOf<String, Int>()
        for ((idx, entity) in rawEntities.withIndex()) {
            entity.name?.let { indexByName[it] = idx }
        }

        fun resolveEntityIndex(entity: LevelDataEntityJson, fieldName: String): Int? {
            val entry = entity.data.firstOrNull { it.name == fieldName } ?: return null
            entry.ref?.let { refName -> return indexByName[refName] }
            entry.value?.let { num ->
                val idx = num.roundToInt()
                if (idx in rawEntities.indices) return idx
            }
            return null
        }

        var nextId = 0
        fun allocName(): String = (nextId++).toString(16)
        fun ensureName(entity: MutableEntity): String = entity.name ?: allocName().also { entity.name = it }

        val output = mutableListOf<MutableEntity>()
        output.add(
            MutableEntity(
                archetype = "Initialization",
                beat = Double.NEGATIVE_INFINITY,
                data = mutableListOf(
                    EntityDataEntryJson("revision", value = 1.0),
                    EntityDataEntryJson("initialLife", value = 1000.0),
                ),
            ),
        )

        // 1. BPM changes
        for (raw in rawEntities) {
            if (raw.archetype != "#BPM_CHANGE") continue
            val beat = raw.getValue("#BEAT") ?: continue
            val bpm = raw.getValue("#BPM") ?: continue
            output.add(
                MutableEntity(
                    archetype = "#BPM_CHANGE",
                    beat = beat,
                    data = mutableListOf(
                        EntityDataEntryJson("#BEAT", value = beat),
                        EntityDataEntryJson("#BPM", value = bpm),
                    ),
                ),
            )
        }

        // 2. TimeScale groups
        val groupByRawIndex = linkedMapOf<Int, MutableEntity>()
        for ((rawIdx, raw) in rawEntities.withIndex()) {
            if (raw.archetype != "TimeScaleGroup") continue
            val group = MutableEntity(archetype = "#TIMESCALE_GROUP")
            val groupRef = ensureName(group)
            groupByRawIndex[rawIdx] = group
            output.add(group)

            val visited = hashSetOf<Int>()
            var changeIdx = resolveEntityIndex(raw, "first")
            var prevChange: MutableEntity? = null
            while (changeIdx != null && visited.add(changeIdx)) {
                val rawChange = rawEntities[changeIdx]
                if (rawChange.archetype != "TimeScaleChange") break
                val beat = rawChange.getValue("#BEAT") ?: 0.0
                val scale = rawChange.getValue("timeScale") ?: 1.0
                val change = MutableEntity(
                    archetype = "#TIMESCALE_CHANGE",
                    beat = beat,
                    data = mutableListOf(
                        EntityDataEntryJson("#BEAT", value = beat),
                        EntityDataEntryJson("#TIMESCALE", value = scale),
                        EntityDataEntryJson("#TIMESCALE_SKIP", value = 0.0),
                        EntityDataEntryJson("#TIMESCALE_GROUP", ref = groupRef),
                        EntityDataEntryJson("#TIMESCALE_EASE", value = 0.0),
                    ),
                )
                if (prevChange != null) {
                    prevChange.setOrReplaceRef("next", ensureName(change))
                } else {
                    group.setOrReplaceRef("first", ensureName(change))
                }
                prevChange = change
                output.add(change)
                changeIdx = resolveEntityIndex(rawChange, "next")
            }
        }

        // 3. Notes
        val noteByRawIndex = linkedMapOf<Int, MutableEntity>()
        for ((rawIdx, raw) in rawEntities.withIndex()) {
            val mappedArchetype = NOTE_TYPE_MAPPING[raw.archetype] ?: continue
            val beat = raw.getValue("#BEAT") ?: 0.0
            val lane = raw.getValue("lane") ?: 0.0
            val size = raw.getValue("size") ?: 0.0
            val rawDir = (raw.getValue("direction") ?: 0.0).roundToInt()
            val mappedDir = mapFlickDirection(rawDir)
            val note = MutableEntity(
                archetype = mappedArchetype,
                beat = beat,
                data = mutableListOf(
                    EntityDataEntryJson("#BEAT", value = beat),
                    EntityDataEntryJson("lane", value = lane),
                    EntityDataEntryJson("size", value = size),
                    EntityDataEntryJson("direction", value = mappedDir.toDouble()),
                    EntityDataEntryJson("segmentKind", value = 1.0),
                    EntityDataEntryJson("connectorEase", value = 1.0),
                    EntityDataEntryJson("segmentAlpha", value = 1.0),
                ),
            )
            noteByRawIndex[rawIdx] = note
            output.add(note)
        }

        // 4. Active Slide Connectors
        data class ConnectorRefs(
            val head: MutableEntity,
            val tail: MutableEntity,
            val activeHead: MutableEntity,
        )
        val connectorByRawIndex = linkedMapOf<Int, ConnectorRefs>()
        val allConnectorPairs = mutableListOf<Pair<MutableEntity, MutableEntity>>()

        for ((rawIdx, raw) in rawEntities.withIndex()) {
            val connectorKind = ACTIVE_CONNECTOR_KIND_MAPPING[raw.archetype] ?: continue
            val headIdx = resolveEntityIndex(raw, "head") ?: continue
            val tailIdx = resolveEntityIndex(raw, "tail") ?: continue
            val startIdx = resolveEntityIndex(raw, "start") ?: headIdx
            val endIdx = resolveEntityIndex(raw, "end") ?: tailIdx

            val head = noteByRawIndex[headIdx] ?: continue
            val tail = noteByRawIndex[tailIdx] ?: continue
            val start = noteByRawIndex[startIdx] ?: head
            val end = noteByRawIndex[endIdx] ?: tail

            val ease = mapEase((raw.getValue("ease") ?: 0.0).roundToInt())
            head.setOrReplaceValue("connectorEase", ease.toDouble())
            head.setOrReplaceValue("segmentKind", connectorKind.toDouble())
            tail.setOrReplaceValue("segmentKind", connectorKind.toDouble())
            start.setOrReplaceValue("segmentKind", connectorKind.toDouble())

            val connector = MutableEntity(
                archetype = "Connector",
                data = mutableListOf(
                    EntityDataEntryJson("head", ref = ensureName(head)),
                    EntityDataEntryJson("tail", ref = ensureName(tail)),
                    EntityDataEntryJson("segmentHead", ref = ensureName(start)),
                    EntityDataEntryJson("segmentTail", ref = ensureName(end)),
                    EntityDataEntryJson("activeHead", ref = ensureName(start)),
                    EntityDataEntryJson("activeTail", ref = ensureName(end)),
                ),
            )
            output.add(connector)
            connectorByRawIndex[rawIdx] = ConnectorRefs(head = head, tail = tail, activeHead = start)
            allConnectorPairs.add(head to tail)
        }

        // 5. Link timescale groups, attachments, and activeHead on notes
        for ((rawIdx, note) in noteByRawIndex) {
            val raw = rawEntities[rawIdx]
            resolveEntityIndex(raw, "timeScaleGroup")?.let { tsIdx ->
                groupByRawIndex[tsIdx]?.let { group ->
                    note.setOrReplaceRef("#TIMESCALE_GROUP", ensureName(group))
                }
            }
            resolveEntityIndex(raw, "attach")?.let { attachIdx ->
                connectorByRawIndex[attachIdx]?.let { conn ->
                    note.setOrReplaceRef("attachHead", ensureName(conn.head))
                    note.setOrReplaceRef("attachTail", ensureName(conn.tail))
                    note.setOrReplaceValue("isAttached", 1.0)
                }
            }
            resolveEntityIndex(raw, "slide")?.let { slideIdx ->
                connectorByRawIndex[slideIdx]?.let { conn ->
                    note.setOrReplaceRef("activeHead", ensureName(conn.activeHead))
                }
            }
        }

        // 6. SimLines
        for (raw in rawEntities) {
            if (raw.archetype != "SimLine") continue
            val aIdx = resolveEntityIndex(raw, "a") ?: continue
            val bIdx = resolveEntityIndex(raw, "b") ?: continue
            val left = noteByRawIndex[aIdx] ?: continue
            val right = noteByRawIndex[bIdx] ?: continue
            output.add(
                MutableEntity(
                    archetype = "SimLine",
                    data = mutableListOf(
                        EntityDataEntryJson("left", ref = ensureName(left)),
                        EntityDataEntryJson("right", ref = ensureName(right)),
                    ),
                ),
            )
        }

        // 7. Guides
        for (raw in rawEntities) {
            if (raw.archetype != "Guide") continue
            val ease = mapEase((raw.getValue("ease") ?: 0.0).roundToInt())
            val (startAlpha, endAlpha) = mapFadeAlphas((raw.getValue("fade") ?: 1.0).roundToInt())
            val kind = mapGuideKind((raw.getValue("color") ?: 0.0).roundToInt())

            fun makeAnchor(
                beatKey: String,
                laneKey: String,
                sizeKey: String,
                tsKey: String,
                alpha: Double,
                anchorEase: Int,
            ): MutableEntity {
                val beat = raw.getValue(beatKey) ?: 0.0
                val lane = raw.getValue(laneKey) ?: 0.0
                val size = raw.getValue(sizeKey) ?: 0.0
                val anchor = MutableEntity(
                    archetype = "AnchorNote",
                    beat = beat,
                    data = mutableListOf(
                        EntityDataEntryJson("#BEAT", value = beat),
                        EntityDataEntryJson("lane", value = lane),
                        EntityDataEntryJson("size", value = size),
                        EntityDataEntryJson("segmentKind", value = kind.toDouble()),
                        EntityDataEntryJson("segmentAlpha", value = alpha),
                        EntityDataEntryJson("connectorEase", value = anchorEase.toDouble()),
                    ),
                )
                resolveEntityIndex(raw, tsKey)?.let { tsIdx ->
                    groupByRawIndex[tsIdx]?.let { group ->
                        anchor.setOrReplaceRef("#TIMESCALE_GROUP", ensureName(group))
                    }
                }
                output.add(anchor)
                return anchor
            }

            val segHead = makeAnchor("startBeat", "startLane", "startSize", "startTimeScaleGroup", startAlpha, 1)
            val segTail = makeAnchor("endBeat", "endLane", "endSize", "endTimeScaleGroup", endAlpha, 1)
            val head = makeAnchor("headBeat", "headLane", "headSize", "headTimeScaleGroup", 1.0, ease)
            val tail = makeAnchor("tailBeat", "tailLane", "tailSize", "tailTimeScaleGroup", 1.0, 1)

            output.add(
                MutableEntity(
                    archetype = "Connector",
                    data = mutableListOf(
                        EntityDataEntryJson("head", ref = ensureName(head)),
                        EntityDataEntryJson("tail", ref = ensureName(tail)),
                        EntityDataEntryJson("segmentHead", ref = ensureName(segHead)),
                        EntityDataEntryJson("segmentTail", ref = ensureName(segTail)),
                    ),
                ),
            )
            allConnectorPairs.add(head to tail)
        }

        // 8. Link `next` refs along slide notes
        for ((head, tail) in allConnectorPairs) {
            head.setOrReplaceRef("next", ensureName(tail))
        }

        val sorted = output.sortedWith(
            compareBy<MutableEntity> { it.archetype != "Initialization" }
                .thenBy { it.beat },
        )

        return LevelDataJson(
            bgmOffset = data.bgmOffset,
            entities = sorted.map { it.toImmutable() },
        )
    }

    private fun mapFlickDirection(raw: Int): Int = when (raw) {
        -1 -> 1 // UP_LEFT
        1 -> 2  // UP_RIGHT
        else -> 0 // UP_OMNI
    }

    private fun mapEase(raw: Int): Int = when (raw) {
        -2 -> 5 // OUT_IN_QUAD
        -1 -> 3 // OUT_QUAD
        1 -> 2  // IN_QUAD
        2 -> 4  // IN_OUT_QUAD
        else -> 1 // LINEAR
    }

    private fun mapFadeAlphas(raw: Int): Pair<Double, Double> = when (raw) {
        0 -> 1.0 to 0.0
        2 -> 0.0 to 1.0
        else -> 1.0 to 1.0
    }

    private fun mapGuideKind(raw: Int): Int = 101 + raw.coerceIn(0, 7)
}
