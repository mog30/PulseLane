package com.mog30.pulselane.data.editor

import android.content.ContentResolver
import android.net.Uri
import com.mog30.pulselane.core.model.chart.Chart
import com.mog30.pulselane.core.model.chart.ChartBpm
import com.mog30.pulselane.core.model.chart.ChartColor
import com.mog30.pulselane.core.model.chart.ChartConnectorEase
import com.mog30.pulselane.core.model.chart.ChartConnectorType
import com.mog30.pulselane.core.model.chart.ChartFlickDirection
import com.mog30.pulselane.core.model.chart.ChartGroup
import com.mog30.pulselane.core.model.chart.ChartNote
import com.mog30.pulselane.core.model.chart.ChartNoteType
import com.mog30.pulselane.core.model.chart.ChartTimeScale
import com.mog30.pulselane.core.model.chart.ChartTimeScaleEase
import com.mog30.pulselane.core.model.chart.ChartTimeScaleTransition
import com.mog30.pulselane.core.model.sonolus.LevelDataJson
import com.mog30.pulselane.core.model.sonolus.SonolusJson
import com.mog30.pulselane.data.db.PulseLaneDatabase
import com.mog30.pulselane.data.db.entity.LevelEntity
import com.mog30.pulselane.data.db.entity.LevelSourceFormat
import com.mog30.pulselane.data.parser.chart.ChartToLevelDataSerializer
import com.mog30.pulselane.data.storage.PackCategory
import com.mog30.pulselane.data.storage.PackStorageManager
import com.mog30.pulselane.engine.difficulty.DifficultyCalculator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.security.MessageDigest
import java.util.UUID

@Serializable
data class EditorBpmJson(
    val beat: Double,
    val bpm: Double,
)

@Serializable
data class EditorTimeScaleJson(
    val beat: Double,
    val timeScale: Double,
    val ease: Int = ChartTimeScaleEase.NONE.code,
)

@Serializable
data class EditorNoteJson(
    val beat: Double,
    val left: Double,
    val size: Double,
    val noteType: String = ChartNoteType.DEFAULT.name,
    val isCritical: Boolean = false,
    val flickDirection: String = ChartFlickDirection.NONE.name,
    val connectorType: String = ChartConnectorType.ACTIVE.name,
    val connectorEase: String = ChartConnectorEase.LINEAR.name,
    val isFake: Boolean = false,
    val isAttached: Boolean = false,
) {
    fun toChartNote(): ChartNote = ChartNote(
        groupId = ChartNote.DEFAULT_GROUP_ID,
        beat = beat,
        noteType = runCatching { ChartNoteType.valueOf(noteType) }.getOrDefault(ChartNoteType.DEFAULT),
        isAttached = isAttached,
        left = left,
        size = size,
        isCritical = isCritical,
        flickDirection = runCatching { ChartFlickDirection.valueOf(flickDirection) }.getOrDefault(ChartFlickDirection.NONE),
        connectorType = runCatching { ChartConnectorType.valueOf(connectorType) }.getOrDefault(ChartConnectorType.ACTIVE),
        connectorEase = runCatching { ChartConnectorEase.valueOf(connectorEase) }.getOrDefault(ChartConnectorEase.LINEAR),
        isFake = isFake,
    )

    companion object {
        fun fromChartNote(note: ChartNote): EditorNoteJson = EditorNoteJson(
            beat = note.beat,
            left = note.left,
            size = note.size,
            noteType = note.noteType.name,
            isCritical = note.isCritical,
            flickDirection = note.flickDirection.name,
            connectorType = note.connectorType.name,
            connectorEase = note.connectorEase.name,
            isFake = note.isFake,
            isAttached = note.isAttached,
        )
    }
}

/**
 * Lossless editable level project persisted alongside compiled `level_data.json`.
 */
@Serializable
data class EditorProjectJson(
    val id: String = "edit_${UUID.randomUUID().toString().replace("-", "").take(12)}",
    val title: String = "Untitled Chart",
    val artists: String = "",
    val author: String = "",
    val description: String = "",
    val tags: List<String> = emptyList(),
    val authorRating: Int? = null,
    val useAutoRating: Boolean = true,
    val bgmOffsetMs: Double = 0.0,
    val initialLife: Int = 1000,
    val coverPath: String? = null,
    val bgmPath: String = "",
    val bpms: List<EditorBpmJson> = listOf(EditorBpmJson(beat = 0.0, bpm = 120.0)),
    val timeScales: List<EditorTimeScaleJson> = emptyList(),
    val slides: List<List<EditorNoteJson>> = emptyList(),
) {
    fun toChart(): Chart = Chart(
        bgmOffset = bgmOffsetMs / 1000.0,
        initialLife = initialLife,
        bpms = bpms.ifEmpty { listOf(EditorBpmJson(0.0, 120.0)) }
            .sortedBy { it.beat }
            .map { ChartBpm(beat = it.beat, bpm = it.bpm) },
        groups = listOf(ChartGroup(id = ChartNote.DEFAULT_GROUP_ID)),
        timeScales = timeScales.sortedBy { it.beat }.map { ts ->
            ChartTimeScale(
                groupId = ChartNote.DEFAULT_GROUP_ID,
                beat = ts.beat,
                timeScale = ts.timeScale,
                ease = ChartTimeScaleEase.entries.firstOrNull { it.code == ts.ease } ?: ChartTimeScaleEase.NONE,
                transition = ChartTimeScaleTransition.TIMESCALE,
            )
        },
        slides = slides.filter { it.isNotEmpty() }.map { chain ->
            chain.sortedBy { it.beat }.map { it.toChartNote() }
        },
    )
}

/**
 * Exports an editable [Chart] IR into standard USC v2 JSON format compatible with
 * `sonolus-next-sekai-editor` and [com.mog30.pulselane.data.parser.usc.UscParser].
 */
object ChartToUscExporter {

    fun exportToUscV2Json(chart: Chart): String {
        val objects: JsonArray = buildJsonArray {
            val bpms = chart.bpms.ifEmpty { listOf(ChartBpm(0.0, 120.0)) }.sortedBy { it.beat }
            for (bpm in bpms) {
                add(
                    buildJsonObject {
                        put("type", "bpm")
                        put("beat", bpm.beat)
                        put("bpm", bpm.bpm)
                    },
                )
            }

            if (chart.timeScales.isNotEmpty()) {
                add(
                    buildJsonObject {
                        put("type", "timeScaleGroup")
                        put(
                            "changes",
                            buildJsonArray {
                                for (ts in chart.timeScales.sortedBy { it.beat }) {
                                    add(
                                        buildJsonObject {
                                            put("beat", ts.beat)
                                            put("timeScale", ts.timeScale)
                                        },
                                    )
                                }
                            },
                        )
                    },
                )
            }

            for (rawSlide in chart.slides) {
                if (rawSlide.isEmpty()) continue
                val slide = rawSlide.sortedBy { it.beat }
                if (slide.size == 1) {
                    val n = slide[0]
                    if (n.noteType == ChartNoteType.DAMAGE) {
                        add(
                            buildJsonObject {
                                put("type", "damage")
                                put("beat", n.beat)
                                put("lane", n.centerLane)
                                put("size", n.halfSize)
                                put("timeScaleGroup", 0)
                            },
                        )
                    } else {
                        add(
                            buildJsonObject {
                                put("type", "single")
                                put("beat", n.beat)
                                put("lane", n.centerLane)
                                put("size", n.halfSize)
                                put("critical", n.isCritical)
                                put("trace", n.noteType == ChartNoteType.TRACE)
                                put("timeScaleGroup", 0)
                                val dir = uscDirectionString(n.flickDirection)
                                if (dir != null) put("direction", dir)
                            },
                        )
                    }
                } else {
                    val isGuide = slide.first().connectorType == ChartConnectorType.GUIDE
                    if (isGuide) {
                        add(
                            buildJsonObject {
                                put("type", "guide")
                                put("color", uscColorString(slide.first().connectorColor))
                                put("fade", "out")
                                put(
                                    "midpoints",
                                    buildJsonArray {
                                        for (n in slide) {
                                            add(
                                                buildJsonObject {
                                                    put("beat", n.beat)
                                                    put("lane", n.centerLane)
                                                    put("size", n.halfSize)
                                                    put("ease", uscEaseString(n.connectorEase))
                                                    put("timeScaleGroup", 0)
                                                },
                                            )
                                        }
                                    },
                                )
                            },
                        )
                    } else {
                        add(
                            buildJsonObject {
                                put("type", "slide")
                                put("critical", slide.first().isCritical)
                                put(
                                    "connections",
                                    buildJsonArray {
                                        for (i in slide.indices) {
                                            val n = slide[i]
                                            val connType = when (i) {
                                                0 -> "start"
                                                slide.lastIndex -> "end"
                                                else -> if (n.isAttached) "attach" else "tick"
                                            }
                                            add(
                                                buildJsonObject {
                                                    put("type", connType)
                                                    put("beat", n.beat)
                                                    put("lane", n.centerLane)
                                                    put("size", n.halfSize)
                                                    put("timeScaleGroup", 0)
                                                    if (connType == "start") {
                                                        put("critical", n.isCritical)
                                                        put("ease", uscEaseString(n.connectorEase))
                                                        put("judgeType", if (n.noteType == ChartNoteType.TRACE) "trace" else "normal")
                                                    } else if (connType == "tick") {
                                                        put("critical", n.isCritical)
                                                        put("ease", uscEaseString(n.connectorEase))
                                                    } else if (connType == "end") {
                                                        put("critical", n.isCritical)
                                                        put("judgeType", if (n.noteType == ChartNoteType.TRACE) "trace" else "normal")
                                                        val dir = uscDirectionString(n.flickDirection)
                                                        if (dir != null) put("direction", dir)
                                                    }
                                                },
                                            )
                                        }
                                    },
                                )
                            },
                        )
                    }
                }
            }
        }

        val root: JsonObject = buildJsonObject {
            put("version", 2)
            put(
                "usc",
                buildJsonObject {
                    put("offset", chart.bgmOffset)
                    put("objects", objects)
                },
            )
        }
        return SonolusJson.instance.encodeToString(JsonObject.serializer(), root)
    }

    private fun uscDirectionString(dir: ChartFlickDirection): String? = when (dir) {
        ChartFlickDirection.NONE -> null
        ChartFlickDirection.UP, ChartFlickDirection.DOWN -> "up"
        ChartFlickDirection.UP_LEFT, ChartFlickDirection.DOWN_LEFT -> "left"
        ChartFlickDirection.UP_RIGHT, ChartFlickDirection.DOWN_RIGHT -> "right"
    }

    private fun uscEaseString(ease: ChartConnectorEase): String = when (ease) {
        ChartConnectorEase.NONE -> "linear"
        ChartConnectorEase.LINEAR -> "linear"
        ChartConnectorEase.IN -> "in"
        ChartConnectorEase.OUT -> "out"
        ChartConnectorEase.IN_OUT -> "inout"
        ChartConnectorEase.OUT_IN -> "outin"
    }

    private fun uscColorString(color: ChartColor): String = when (color) {
        ChartColor.RED -> "red"
        ChartColor.GREEN -> "green"
        ChartColor.BLUE -> "blue"
        ChartColor.YELLOW -> "yellow"
        ChartColor.PURPLE -> "purple"
        ChartColor.CYAN -> "cyan"
        ChartColor.BLACK -> "black"
        else -> "neutral"
    }
}

/**
 * Persists and loads in-game [EditorProjectJson] projects, cover art, and BGM audio
 * into [PackStorageManager] and Room [PulseLaneDatabase].
 */
class EditorProjectRepository(
    private val database: PulseLaneDatabase,
    private val storageManager: PackStorageManager,
) {
    suspend fun loadProject(level: LevelEntity): EditorProjectJson = withContext(Dispatchers.IO) {
        val packDir = storageManager.resolvePackDir(PackCategory.LEVELS, level.id)
        val projectFile = File(packDir, PROJECT_FILE_NAME)
        if (projectFile.isFile) {
            runCatching {
                val raw = projectFile.readText(Charsets.UTF_8)
                SonolusJson.instance.decodeFromString(EditorProjectJson.serializer(), raw).copy(
                    coverPath = level.coverPath,
                    bgmPath = level.bgmPath,
                )
            }.getOrNull()?.let { return@withContext it }
        }
        val tags = runCatching {
            SonolusJson.instance.decodeFromString(ListSerializer(String.serializer()), level.tagsJson)
        }.getOrDefault(emptyList())
        EditorProjectJson(
            id = level.id,
            title = level.title,
            artists = level.artists,
            author = level.author,
            description = level.description,
            tags = tags,
            authorRating = level.authorRating,
            useAutoRating = level.useAutoRating,
            bgmOffsetMs = level.bgmOffsetMs,
            coverPath = level.coverPath,
            bgmPath = level.bgmPath,
        )
    }

    suspend fun copyCoverFromUri(
        projectId: String,
        uri: Uri,
        contentResolver: ContentResolver,
    ): String = withContext(Dispatchers.IO) {
        val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: error("Unable to read cover image from URI")
        val stored = storageManager.writeBytesAtomically(PackCategory.LEVELS, projectId, "cover.img", bytes)
        stored.relativePath
    }

    suspend fun copyBgmFromUri(
        projectId: String,
        uri: Uri,
        displayName: String?,
        contentResolver: ContentResolver,
    ): String = withContext(Dispatchers.IO) {
        val ext = displayName?.substringAfterLast('.', "")?.lowercase()?.takeIf { it in setOf("ogg", "mp3", "wav", "m4a", "flac") }
            ?: "ogg"
        val stream = contentResolver.openInputStream(uri) ?: error("Unable to read audio file from URI")
        val stored = stream.use {
            storageManager.writeStreamAtomically(PackCategory.LEVELS, projectId, "bgm.$ext", it)
        }
        stored.relativePath
    }

    suspend fun saveProject(project: EditorProjectJson): LevelEntity = withContext(Dispatchers.IO) {
        val chart = project.toChart()
        val levelData = ChartToLevelDataSerializer.serialize(chart)
        val difficulty = DifficultyCalculator.calculate(chart)

        val projectJsonText = SonolusJson.instance.encodeToString(EditorProjectJson.serializer(), project)
        val projectBytes = projectJsonText.toByteArray(Charsets.UTF_8)
        storageManager.writeBytesAtomically(PackCategory.LEVELS, project.id, PROJECT_FILE_NAME, projectBytes)

        val levelDataBytes = SonolusJson.instance
            .encodeToString(LevelDataJson.serializer(), levelData)
            .toByteArray(Charsets.UTF_8)
        val storedLevelData = storageManager.writeBytesAtomically(
            PackCategory.LEVELS,
            project.id,
            "level_data.json",
            levelDataBytes,
        )

        val hash = MessageDigest.getInstance("SHA-256").digest(projectBytes).joinToString("") { "%02x".format(it) }
        val tagsJson = SonolusJson.instance.encodeToString(ListSerializer(String.serializer()), project.tags)
        val existing = database.levelDao().getById(project.id)
        val now = System.currentTimeMillis()

        val entity = LevelEntity(
            id = project.id,
            name = project.id,
            title = project.title.ifBlank { "Untitled Chart" },
            artists = project.artists,
            author = project.author,
            description = project.description,
            tagsJson = tagsJson,
            authorRating = project.authorRating,
            calculatedRating = difficulty.rating.toFloat(),
            useAutoRating = project.useAutoRating || project.authorRating == null,
            bgmOffsetMs = project.bgmOffsetMs,
            sourceFormat = LevelSourceFormat.EDITOR_PROJECT,
            dataPath = storedLevelData.relativePath,
            bgmPath = project.bgmPath,
            coverPath = project.coverPath,
            previewPath = existing?.previewPath,
            defaultSkinName = existing?.defaultSkinName,
            defaultEffectName = existing?.defaultEffectName,
            defaultParticleName = existing?.defaultParticleName,
            defaultBackgroundName = existing?.defaultBackgroundName,
            contentHash = hash,
            importedAtMillis = existing?.importedAtMillis ?: now,
            updatedAtMillis = now,
        )
        database.levelDao().upsert(entity)
        entity
    }

    suspend fun exportUscToUri(
        project: EditorProjectJson,
        uri: Uri,
        contentResolver: ContentResolver,
    ) = withContext(Dispatchers.IO) {
        val uscText = ChartToUscExporter.exportToUscV2Json(project.toChart())
        contentResolver.openOutputStream(uri)?.use { out ->
            out.write(uscText.toByteArray(Charsets.UTF_8))
        } ?: error("Unable to open output stream for .usc export")
    }

    companion object {
        const val PROJECT_FILE_NAME = "editor_project.json"
    }
}
