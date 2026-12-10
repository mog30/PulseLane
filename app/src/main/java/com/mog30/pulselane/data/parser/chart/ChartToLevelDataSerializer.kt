package com.mog30.pulselane.data.parser.chart

import com.mog30.pulselane.core.model.chart.Chart
import com.mog30.pulselane.core.model.chart.ChartColor
import com.mog30.pulselane.core.model.chart.ChartConnectorType
import com.mog30.pulselane.core.model.chart.ChartFlickDirection
import com.mog30.pulselane.core.model.chart.ChartGroup
import com.mog30.pulselane.core.model.chart.ChartNote
import com.mog30.pulselane.core.model.chart.ChartNoteType
import com.mog30.pulselane.core.model.sonolus.EntityDataEntryJson
import com.mog30.pulselane.core.model.sonolus.LevelDataEntityJson
import com.mog30.pulselane.core.model.sonolus.LevelDataJson
import kotlin.math.ceil
import kotlin.math.roundToLong

/**
 * Compiles editable [Chart] IR into Next SEKAI [LevelDataJson], generating transient
 * `TransientHiddenTickNote`, `TransientHiddenDamageTickNote`, `Connector`, and `SimLine` entities.
 *
 * Mirrors `Sources/sonolus-next-sekai-editor/src/levelData/entities/serialize/slide.ts`.
 */
object ChartToLevelDataSerializer {

    private const val ENGINE_REVISION = 2.0
    private const val BEAT_TO_TICKS = 480L
    private const val TICKS_PER_HIDDEN = BEAT_TO_TICKS / 2L

    private class MutableEntity(
        var name: String? = null,
        var archetype: String = "",
        val data: MutableList<EntityDataEntryJson> = mutableListOf(),
    ) {
        fun toImmutable(): LevelDataEntityJson = LevelDataEntityJson(
            name = name,
            archetype = archetype,
            data = data.toList(),
        )
    }

    private data class SlideNoteInfo(
        val note: ChartNote,
        val entity: MutableEntity,
        val segmentHead: ChartNote,
        val segmentTail: ChartNote,
        val activeHead: ChartNote?,
        val activeTail: ChartNote?,
        val damageHead: ChartNote?,
        val damageTail: ChartNote?,
        val attachHead: ChartNote,
        val attachTail: ChartNote,
    )

    fun serialize(chart: Chart): LevelDataJson {
        var nextId = 0
        fun allocName(): String = (nextId++).toString(16)
        fun ensureName(entity: MutableEntity): String = entity.name ?: allocName().also { entity.name = it }

        val entities = mutableListOf<MutableEntity>()

        // 1. Initialization
        val initData = mutableListOf(
            EntityDataEntryJson("revision", value = ENGINE_REVISION),
            EntityDataEntryJson("initialLife", value = chart.initialLife.toDouble()),
        )
        entities.add(MutableEntity(archetype = "Initialization", data = initData))

        // 2. BPM changes
        val sortedBpms = if (chart.bpms.isEmpty()) {
            listOf(com.mog30.pulselane.core.model.chart.ChartBpm(beat = 0.0, bpm = 120.0))
        } else {
            chart.bpms.sortedBy { it.beat }
        }
        for (bpm in sortedBpms) {
            entities.add(
                MutableEntity(
                    archetype = "#BPM_CHANGE",
                    data = mutableListOf(
                        EntityDataEntryJson("#BEAT", value = bpm.beat),
                        EntityDataEntryJson("#BPM", value = bpm.bpm),
                    ),
                ),
            )
        }

        // 3. TimeScale groups & changes
        val effectiveGroups = chart.groups.ifEmpty {
            listOf(ChartGroup(id = ChartNote.DEFAULT_GROUP_ID))
        }
        val groupEntities = linkedMapOf<String, MutableEntity>()
        for (group in effectiveGroups) {
            val data = mutableListOf<EntityDataEntryJson>()
            if (group.forceNoteSpeed != null && group.forceNoteSpeed > 0.0) {
                data.add(EntityDataEntryJson("forceNoteSpeed", value = group.forceNoteSpeed))
            }
            if (!group.editorName.isNullOrBlank()) {
                data.add(EntityDataEntryJson("editorName", ref = group.editorName))
            }
            val groupEntity = MutableEntity(archetype = "#TIMESCALE_GROUP", data = data)
            entities.add(groupEntity)
            groupEntities[group.id] = groupEntity
        }
        val fallbackGroupEntity = groupEntities.values.first()

        val timeScalesByGroup = chart.timeScales.groupBy { it.groupId }
        for ((groupId, changes) in timeScalesByGroup) {
            val groupEntity = groupEntities[groupId] ?: fallbackGroupEntity
            val groupRef = ensureName(groupEntity)
            var prevChangeEntity: MutableEntity? = null
            for (ts in changes.sortedBy { it.beat }) {
                val tsEntity = MutableEntity(
                    archetype = "#TIMESCALE_CHANGE",
                    data = mutableListOf(
                        EntityDataEntryJson("#TIMESCALE_GROUP", ref = groupRef),
                        EntityDataEntryJson("#BEAT", value = ts.beat),
                        EntityDataEntryJson("#TIMESCALE", value = ts.timeScale),
                        EntityDataEntryJson("#TIMESCALE_SKIP", value = ts.skip),
                        EntityDataEntryJson("#TIMESCALE_EASE", value = ts.ease.code.toDouble()),
                        EntityDataEntryJson("transitionStyle", value = ts.transition.code.toDouble()),
                        EntityDataEntryJson("hideNotes", value = if (ts.hideNotes) 1.0 else 0.0),
                    ),
                )
                if (prevChangeEntity != null) {
                    prevChangeEntity.data.add(EntityDataEntryJson("next", ref = ensureName(tsEntity)))
                } else {
                    groupEntity.data.add(EntityDataEntryJson("first", ref = ensureName(tsEntity)))
                }
                prevChangeEntity = tsEntity
                entities.add(tsEntity)
            }
        }

        // 4. Slides, Notes, Transient Hidden Ticks, and Connectors
        val allowSimLines = linkedMapOf<Long, MutableList<Pair<ChartNote, MutableEntity>>>()

        for (rawSlide in chart.slides) {
            if (rawSlide.isEmpty()) continue
            val slide = rawSlide.sortedBy { it.beat }

            val noteEntityList = ArrayList<MutableEntity>(slide.size)
            val noteToEntity = IdentityHashMap<ChartNote, MutableEntity>()

            var prevEntity: MutableEntity? = null
            for (i in slide.indices) {
                val note = slide[i]
                val groupEntity = groupEntities[note.groupId] ?: fallbackGroupEntity
                val isAttached = i != 0 && i != slide.lastIndex && note.isAttached

                val data = mutableListOf(
                    EntityDataEntryJson("#TIMESCALE_GROUP", ref = ensureName(groupEntity)),
                    EntityDataEntryJson("#BEAT", value = note.beat),
                    EntityDataEntryJson("lane", value = note.centerLane),
                    EntityDataEntryJson("size", value = note.halfSize),
                    EntityDataEntryJson("direction", value = note.flickDirection.code.toDouble()),
                    EntityDataEntryJson("isAttached", value = if (isAttached) 1.0 else 0.0),
                    EntityDataEntryJson("isSeparator", value = if (note.isConnectorSeparator) 1.0 else 0.0),
                    EntityDataEntryJson("connectorEase", value = note.connectorEase.code.toDouble()),
                    EntityDataEntryJson("segmentKind", value = encodeSegmentKind(note).toDouble()),
                    EntityDataEntryJson("segmentAlpha", value = note.connectorGuideAlpha),
                    EntityDataEntryJson("segmentLayer", value = note.connectorLayer.code.toDouble()),
                    EntityDataEntryJson("effectKind", value = note.sfx.code.toDouble()),
                    EntityDataEntryJson(
                        "segmentThroughJudgeLine",
                        value = if (note.connectorIsPassThrough) 1.0 else 0.0,
                    ),
                    EntityDataEntryJson(
                        "segmentPresentation",
                        value = note.connectorPresentation.code.toDouble(),
                    ),
                    EntityDataEntryJson("style", value = note.noteColor.code.toDouble()),
                )
                if (note.elevation != 0.0) {
                    data.add(EntityDataEntryJson("elevation", value = note.elevation))
                }

                val entity = MutableEntity(archetype = "", data = data)
                entities.add(entity)
                noteEntityList.add(entity)
                noteToEntity[note] = entity

                if (prevEntity != null) {
                    prevEntity.data.add(EntityDataEntryJson("next", ref = ensureName(entity)))
                }
                prevEntity = entity
            }

            val infos = computeSlideInfos(slide, noteEntityList)
            var prevAnchorHead: SlideNoteInfo? = null
            val disallowHiddenTicks = mutableSetOf<Long>()

            for (i in infos.indices) {
                val info = infos[i]
                val entity = info.entity
                val note = info.note
                val isFirst = i == 0
                val isLast = i == infos.lastIndex
                val isInActive = info.activeHead != null && info.activeHead !== info.activeTail
                val isActiveHead = info.activeHead === note
                val isActiveTail = info.activeTail === note
                val isFlick = note.flickDirection != ChartFlickDirection.NONE

                entity.archetype = resolveNoteArchetype(
                    note = note,
                    isInActive = isInActive,
                    isActiveHead = isActiveHead,
                    isActiveTail = isActiveTail,
                    isFlick = isFlick,
                )

                val tick = (note.beat * BEAT_TO_TICKS).roundToLong()

                val participatesInSimLine = note.noteType == ChartNoteType.TRACE ||
                    (note.noteType == ChartNoteType.DEFAULT && (!isInActive || isActiveHead || isActiveTail)) ||
                    note.noteType == ChartNoteType.FORCE_NON_TICK

                if (participatesInSimLine) {
                    allowSimLines.getOrPut(tick) { mutableListOf() }.add(note to entity)
                }

                if (!isFirst && !isLast && note.isAttached) {
                    val attachHeadEntity = noteToEntity.getValue(info.attachHead)
                    val attachTailEntity = noteToEntity.getValue(info.attachTail)
                    entity.data.add(EntityDataEntryJson("attachHead", ref = ensureName(attachHeadEntity)))
                    entity.data.add(EntityDataEntryJson("attachTail", ref = ensureName(attachTailEntity)))
                }

                if (isInActive && isActiveHead) {
                    disallowHiddenTicks.add(tick)
                }

                if (info.activeHead != null && isInActive && isActiveTail) {
                    val activeHeadEntity = noteToEntity.getValue(info.activeHead)
                    entity.data.add(EntityDataEntryJson("activeHead", ref = ensureName(activeHeadEntity)))
                }

                if (isFirst || isLast || !note.isAttached || note.isConnectorSeparator) {
                    val headInfo = prevAnchorHead
                    if (headInfo != null) {
                        val segHead = headInfo.segmentHead
                        val segTail = headInfo.segmentTail
                        val segType = segHead.connectorType
                        val isFakeSeg = segHead.connectorIsFake

                        if (segType != ChartConnectorType.GUIDE && !isFakeSeg) {
                            fun addHiddenTick(hiddenTick: Long) {
                                val hiddenEntity = MutableEntity(
                                    archetype = if (segType == ChartConnectorType.ACTIVE) {
                                        "TransientHiddenTickNote"
                                    } else {
                                        "TransientHiddenDamageTickNote"
                                    },
                                    data = mutableListOf(
                                        EntityDataEntryJson("#BEAT", value = hiddenTick.toDouble() / BEAT_TO_TICKS),
                                        EntityDataEntryJson("isAttached", value = 1.0),
                                        EntityDataEntryJson("attachHead", ref = ensureName(headInfo.entity)),
                                        EntityDataEntryJson("attachTail", ref = ensureName(entity)),
                                    ),
                                )
                                if (segType == ChartConnectorType.DAMAGE) {
                                    val dmgHead = headInfo.damageHead
                                    if (dmgHead != null) {
                                        hiddenEntity.data.add(
                                            EntityDataEntryJson(
                                                "activeHead",
                                                ref = ensureName(noteToEntity.getValue(dmgHead)),
                                            ),
                                        )
                                    }
                                }
                                entities.add(hiddenEntity)
                            }

                            val headTick = (headInfo.note.beat * BEAT_TO_TICKS).roundToLong()
                            var t = ceil(headTick.toDouble() / TICKS_PER_HIDDEN).toLong() * TICKS_PER_HIDDEN
                            while (t < tick) {
                                val skip = when (segType) {
                                    ChartConnectorType.ACTIVE -> t in disallowHiddenTicks
                                    ChartConnectorType.DAMAGE ->
                                        headInfo.damageHead === headInfo.note && headTick == t
                                    ChartConnectorType.GUIDE -> true
                                }
                                if (!skip) {
                                    addHiddenTick(t)
                                }
                                t += TICKS_PER_HIDDEN
                            }

                            if (segType == ChartConnectorType.DAMAGE && headInfo.damageTail === note) {
                                addHiddenTick(tick)
                            }
                        }

                        val connectorData = mutableListOf(
                            EntityDataEntryJson("head", ref = ensureName(headInfo.entity)),
                            EntityDataEntryJson("tail", ref = ensureName(entity)),
                            EntityDataEntryJson("segmentHead", ref = ensureName(noteToEntity.getValue(segHead))),
                            EntityDataEntryJson("segmentTail", ref = ensureName(noteToEntity.getValue(segTail))),
                        )
                        when (segType) {
                            ChartConnectorType.ACTIVE -> {
                                val aHead = headInfo.activeHead
                                val aTail = headInfo.activeTail
                                if (aHead != null) {
                                    connectorData.add(
                                        EntityDataEntryJson("activeHead", ref = ensureName(noteToEntity.getValue(aHead))),
                                    )
                                }
                                if (aTail != null) {
                                    connectorData.add(
                                        EntityDataEntryJson("activeTail", ref = ensureName(noteToEntity.getValue(aTail))),
                                    )
                                }
                            }
                            ChartConnectorType.DAMAGE -> {
                                val dHead = headInfo.damageHead
                                val dTail = headInfo.damageTail
                                if (dHead != null) {
                                    connectorData.add(
                                        EntityDataEntryJson("activeHead", ref = ensureName(noteToEntity.getValue(dHead))),
                                    )
                                }
                                if (dTail != null) {
                                    connectorData.add(
                                        EntityDataEntryJson("activeTail", ref = ensureName(noteToEntity.getValue(dTail))),
                                    )
                                }
                            }
                            ChartConnectorType.GUIDE -> Unit
                        }
                        entities.add(MutableEntity(archetype = "Connector", data = connectorData))
                    }
                    prevAnchorHead = info
                }
            }
        }

        // 5. SimLines
        for (notesAtTick in allowSimLines.values) {
            if (notesAtTick.size < 2) continue
            val sorted = notesAtTick.sortedBy { it.first.centerLane }
            for (i in 0 until sorted.lastIndex) {
                val leftEntity = sorted[i].second
                val rightEntity = sorted[i + 1].second
                entities.add(
                    MutableEntity(
                        archetype = "SimLine",
                        data = mutableListOf(
                            EntityDataEntryJson("left", ref = ensureName(leftEntity)),
                            EntityDataEntryJson("right", ref = ensureName(rightEntity)),
                        ),
                    ),
                )
            }
        }

        return LevelDataJson(
            bgmOffset = chart.bgmOffset,
            entities = entities.map { it.toImmutable() },
        )
    }

    private fun computeSlideInfos(
        slide: List<ChartNote>,
        entities: List<MutableEntity>,
    ): List<SlideNoteInfo> {
        val n = slide.size
        if (n == 1) {
            val single = slide[0]
            return listOf(
                SlideNoteInfo(
                    note = single,
                    entity = entities[0],
                    segmentHead = single,
                    segmentTail = single,
                    activeHead = null,
                    activeTail = null,
                    damageHead = null,
                    damageTail = null,
                    attachHead = single,
                    attachTail = single,
                ),
            )
        }

        // Identify separator indices (first, last, or explicitly marked isConnectorSeparator)
        val separatorIndices = mutableListOf<Int>()
        for (i in 0 until n) {
            if (i == 0 || i == n - 1 || slide[i].isConnectorSeparator) {
                separatorIndices.add(i)
            }
        }

        // Segment head/tail per note (segment spanning [sStart..sEnd])
        val segHeadOf = Array(n) { slide[0] }
        val segTailOf = Array(n) { slide[n - 1] }
        for (s in 0 until separatorIndices.lastIndex) {
            val startIdx = separatorIndices[s]
            val endIdx = separatorIndices[s + 1]
            for (i in startIdx until endIdx) {
                segHeadOf[i] = slide[startIdx]
                segTailOf[i] = slide[endIdx]
            }
            if (s == separatorIndices.lastIndex - 1) {
                segHeadOf[endIdx] = slide[startIdx]
                segTailOf[endIdx] = slide[endIdx]
            }
        }

        // Compute contiguous ACTIVE runs and DAMAGE runs across segments
        val activeHeadOf = arrayOfNulls<ChartNote>(n)
        val activeTailOf = arrayOfNulls<ChartNote>(n)
        val damageHeadOf = arrayOfNulls<ChartNote>(n)
        val damageTailOf = arrayOfNulls<ChartNote>(n)

        var segIdx = 0
        while (segIdx < separatorIndices.lastIndex) {
            val startIdx = separatorIndices[segIdx]
            val type = slide[startIdx].connectorType
            if (type == ChartConnectorType.ACTIVE || type == ChartConnectorType.DAMAGE) {
                var runEndSeg = segIdx
                while (runEndSeg + 1 < separatorIndices.lastIndex &&
                    slide[separatorIndices[runEndSeg + 1]].connectorType == type
                ) {
                    runEndSeg++
                }
                val runEndIdx = separatorIndices[runEndSeg + 1]
                for (i in startIdx..runEndIdx) {
                    if (type == ChartConnectorType.ACTIVE) {
                        activeHeadOf[i] = slide[startIdx]
                        activeTailOf[i] = slide[runEndIdx]
                    } else {
                        damageHeadOf[i] = slide[startIdx]
                        damageTailOf[i] = slide[runEndIdx]
                    }
                }
                segIdx = runEndSeg + 1
            } else {
                segIdx++
            }
        }

        // Non-attached anchor nodes for attachHead / attachTail
        val anchorIndices = mutableListOf<Int>()
        for (i in 0 until n) {
            if (i == 0 || i == n - 1 || !slide[i].isAttached || slide[i].isConnectorSeparator) {
                anchorIndices.add(i)
            }
        }
        val attachHeadOf = Array(n) { slide[0] }
        val attachTailOf = Array(n) { slide[n - 1] }
        for (a in 0 until anchorIndices.lastIndex) {
            val startIdx = anchorIndices[a]
            val endIdx = anchorIndices[a + 1]
            for (i in startIdx..endIdx) {
                attachHeadOf[i] = slide[startIdx]
                attachTailOf[i] = slide[endIdx]
            }
        }

        return List(n) { i ->
            SlideNoteInfo(
                note = slide[i],
                entity = entities[i],
                segmentHead = segHeadOf[i],
                segmentTail = segTailOf[i],
                activeHead = activeHeadOf[i],
                activeTail = activeTailOf[i],
                damageHead = damageHeadOf[i],
                damageTail = damageTailOf[i],
                attachHead = attachHeadOf[i],
                attachTail = attachTailOf[i],
            )
        }
    }

    private fun resolveNoteArchetype(
        note: ChartNote,
        isInActive: Boolean,
        isActiveHead: Boolean,
        isActiveTail: Boolean,
        isFlick: Boolean,
    ): String {
        val sb = StringBuilder()
        if (note.isFake) sb.append("Fake")

        when (note.noteType) {
            ChartNoteType.ANCHOR -> sb.append("Anchor")
            ChartNoteType.DAMAGE -> sb.append("Damage")
            else -> {
                sb.append(if (note.isCritical) "Critical" else "Normal")
                when {
                    note.noteType == ChartNoteType.TRACE -> {
                        if (isInActive) {
                            when {
                                isActiveHead -> sb.append("Head")
                                isActiveTail -> sb.append("Tail")
                            }
                        }
                        sb.append(if (isFlick) "TraceFlick" else "Trace")
                    }
                    note.noteType == ChartNoteType.FORCE_TICK -> sb.append("Tick")
                    !isInActive -> sb.append(if (isFlick) "Flick" else "Tap")
                    isActiveHead -> sb.append(if (isFlick) "HeadFlick" else "HeadTap")
                    isActiveTail -> sb.append(if (isFlick) "TailFlick" else "TailRelease")
                    note.noteType == ChartNoteType.DEFAULT -> sb.append("Tick")
                    else -> sb.append(if (isFlick) "Flick" else "Tap")
                }
            }
        }

        sb.append("Note")
        return sb.toString()
    }

    private fun encodeSegmentKind(note: ChartNote): Int {
        val colorCode = note.connectorColor.code
        return when (note.connectorType) {
            ChartConnectorType.ACTIVE -> {
                if (note.connectorIsFake) {
                    if (note.connectorActiveIsCritical) {
                        if (note.connectorColor == ChartColor.DEFAULT) 52 else 70 + colorCode
                    } else {
                        if (note.connectorColor == ChartColor.DEFAULT) 51 else 60 + colorCode
                    }
                } else {
                    if (note.connectorActiveIsCritical) {
                        if (note.connectorColor == ChartColor.DEFAULT) 2 else 20 + colorCode
                    } else {
                        if (note.connectorColor == ChartColor.DEFAULT) 1 else 10 + colorCode
                    }
                }
            }
            ChartConnectorType.DAMAGE -> {
                if (note.connectorIsFake) {
                    if (note.connectorColor == ChartColor.DEFAULT) 53 else 80 + colorCode
                } else {
                    if (note.connectorColor == ChartColor.DEFAULT) 3 else 30 + colorCode
                }
            }
            ChartConnectorType.GUIDE -> {
                val guideOffset = if (note.connectorColor == ChartColor.DEFAULT) ChartColor.GREEN.code else colorCode
                100 + guideOffset
            }
        }
    }

    private class IdentityHashMap<K : Any, V> : java.util.IdentityHashMap<K, V>()
}
