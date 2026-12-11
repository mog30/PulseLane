package com.mog30.pulselane.ui.state

import android.content.ContentResolver
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.palette.graphics.Palette
import com.mog30.pulselane.data.db.PulseLaneDatabase
import com.mog30.pulselane.data.db.entity.BackgroundPackEntity
import com.mog30.pulselane.data.db.entity.EffectPackEntity
import com.mog30.pulselane.data.db.entity.LevelEntity
import com.mog30.pulselane.data.db.entity.ParticlePackEntity
import com.mog30.pulselane.data.db.entity.PlayRecordEntity
import com.mog30.pulselane.data.db.entity.SettingsEntity
import com.mog30.pulselane.data.db.entity.SkinPackEntity
import com.mog30.pulselane.data.editor.EditorProjectJson
import com.mog30.pulselane.data.editor.EditorProjectRepository
import com.mog30.pulselane.data.importer.IncomingImportRequest
import com.mog30.pulselane.data.importer.PackImportRepository
import com.mog30.pulselane.data.importer.ScpImportSummary
import com.mog30.pulselane.data.storage.PackStorageManager
import com.mog30.pulselane.engine.judgment.ClearStatus
import com.mog30.pulselane.engine.judgment.ScoreRank
import com.mog30.pulselane.renderer.agsl.PaletteShaderColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

sealed interface AppRoute {
    data object Library : AppRoute
    data class Gameplay(val levelId: String, val autoPlay: Boolean = false) : AppRoute
    data class Result(val summary: PlayResultSummary) : AppRoute
    data object Settings : AppRoute
    data class Editor(val project: EditorProjectJson) : AppRoute
}

enum class LevelSortOrder(val label: String) {
    RECENT("Recent"),
    TITLE("Title"),
    DIFFICULTY_ASC("Lv ↑"),
    DIFFICULTY_DESC("Lv ↓"),
}

data class PlayResultSummary(
    val levelId: String,
    val levelTitle: String,
    val levelArtists: String,
    val coverPath: String?,
    val effectiveRating: Float?,
    val score: Int,
    val accuracy: Double,
    val maxCombo: Int,
    val perfectCount: Int,
    val greatCount: Int,
    val goodCount: Int,
    val missCount: Int,
    val fastCount: Int,
    val lateCount: Int,
    val meanErrorMs: Double,
    val clearStatus: ClearStatus,
    val rank: ScoreRank,
    val isNewBest: Boolean,
    val autoPlay: Boolean,
)

data class PulseLaneUiState(
    val route: AppRoute = AppRoute.Library,
    val levels: List<LevelEntity> = emptyList(),
    val filteredLevels: List<LevelEntity> = emptyList(),
    val selectedLevelId: String? = null,
    val selectedLevelBestRecord: PlayRecordEntity? = null,
    val searchQuery: String = "",
    val sortOrder: LevelSortOrder = LevelSortOrder.RECENT,
    val settings: SettingsEntity = SettingsEntity(),
    val skinPacks: List<SkinPackEntity> = emptyList(),
    val effectPacks: List<EffectPackEntity> = emptyList(),
    val particlePacks: List<ParticlePackEntity> = emptyList(),
    val backgroundPacks: List<BackgroundPackEntity> = emptyList(),
    val activePalette: PaletteShaderColors = PaletteShaderColors.DEFAULT,
    val isImporting: Boolean = false,
    val statusBanner: String? = null,
    val editorCoverPath: String? = null,
    val editorBgmPath: String? = null,
) {
    val selectedLevel: LevelEntity?
        get() = levels.firstOrNull { it.id == selectedLevelId } ?: filteredLevels.firstOrNull()
}

/**
 * Pure-JVM filtering and sorting helper for the Song Library.
 */
object LibraryFilterLogic {
    fun filterAndSort(
        levels: List<LevelEntity>,
        query: String,
        sortOrder: LevelSortOrder,
    ): List<LevelEntity> {
        val trimmed = query.trim().lowercase()
        val filtered = if (trimmed.isEmpty()) {
            levels
        } else {
            levels.filter { level ->
                level.title.lowercase().contains(trimmed) ||
                    level.artists.lowercase().contains(trimmed) ||
                    level.author.lowercase().contains(trimmed) ||
                    level.tagsJson.lowercase().contains(trimmed)
            }
        }
        return when (sortOrder) {
            LevelSortOrder.RECENT -> filtered.sortedByDescending { it.importedAtMillis }
            LevelSortOrder.TITLE -> filtered.sortedBy { it.title.lowercase() }
            LevelSortOrder.DIFFICULTY_ASC -> filtered.sortedBy { it.effectiveRating() ?: Float.MAX_VALUE }
            LevelSortOrder.DIFFICULTY_DESC -> filtered.sortedByDescending { it.effectiveRating() ?: -1f }
        }
    }
}

/**
 * Extracts and caches [PaletteShaderColors] from a song's cover image via AndroidX Palette.
 */
class CoverPaletteCache(
    private val resolveFile: (String) -> File = { File(it) },
) {
    private val cache = ConcurrentHashMap<String, PaletteShaderColors>()

    suspend fun getOrExtract(coverPath: String?): PaletteShaderColors {
        if (coverPath.isNullOrBlank()) return PaletteShaderColors.DEFAULT
        cache[coverPath]?.let { return it }

        val extracted = withContext(Dispatchers.IO) {
            val file = runCatching { resolveFile(coverPath) }.getOrElse { File(coverPath) }
            if (!file.isFile) return@withContext PaletteShaderColors.DEFAULT
            val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
            val bmp = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return@withContext PaletteShaderColors.DEFAULT
            try {
                val palette = Palette.from(bmp).maximumColorCount(12).generate()
                val primary = palette.getVibrantColor(
                    palette.getLightVibrantColor(0xFF39C5BB.toInt()),
                )
                val secondary = palette.getDarkVibrantColor(
                    palette.getMutedColor(0xFFFF5E8A.toInt()),
                )
                val accent = palette.getLightVibrantColor(
                    palette.getDominantColor(0xFFFFD54F.toInt()),
                )
                PaletteShaderColors.fromArgb(primary, secondary, accent)
            } catch (_: Throwable) {
                PaletteShaderColors.DEFAULT
            } finally {
                bmp.recycle()
            }
        }
        cache[coverPath] = extracted
        return extracted
    }
}

/**
 * Central coroutine-backed application controller bridging Room DB, [PackImportRepository],
 * [CoverPaletteCache], and Jetpack Compose screens.
 */
class PulseLaneAppController(
    val database: PulseLaneDatabase,
    val storageManager: PackStorageManager,
    val importRepository: PackImportRepository,
    val editorRepository: EditorProjectRepository = EditorProjectRepository(database, storageManager),
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val paletteCache = CoverPaletteCache { path ->
        if (path.startsWith("/")) File(path) else storageManager.resolveRelativePath(path)
    }

    private val _uiState = MutableStateFlow(PulseLaneUiState())
    val uiState: StateFlow<PulseLaneUiState> = _uiState.asStateFlow()

    init {
        observeDatabase()
    }

    private fun observeDatabase() {
        scope.launch {
            combine(
                database.levelDao().observeAllLevels(),
                database.settingsDao().observeSettings(),
                database.skinPackDao().observeAll(),
                database.effectPackDao().observeAll(),
                database.particlePackDao().observeAll(),
            ) { levels, settings, skins, effects, particles ->
                DatabaseSnapshot(levels, settings ?: SettingsEntity(), skins, effects, particles)
            }.combine(database.backgroundPackDao().observeAll()) { snap, backgrounds ->
                snap to backgrounds
            }.collectLatest { (snap, backgrounds) ->
                _uiState.update { current ->
                    val filtered = LibraryFilterLogic.filterAndSort(snap.levels, current.searchQuery, current.sortOrder)
                    val validSelectedId = current.selectedLevelId
                        ?.takeIf { id -> snap.levels.any { it.id == id } }
                        ?: filtered.firstOrNull()?.id
                    current.copy(
                        levels = snap.levels,
                        filteredLevels = filtered,
                        selectedLevelId = validSelectedId,
                        settings = snap.settings,
                        skinPacks = snap.skins,
                        effectPacks = snap.effects,
                        particlePacks = snap.particles,
                        backgroundPacks = backgrounds,
                    )
                }
                refreshSelectedLevelDetails()
            }
        }
    }

    private fun refreshSelectedLevelDetails() {
        val selected = _uiState.value.selectedLevel
        scope.launch {
            val best = if (selected != null) {
                withContext(Dispatchers.IO) {
                    database.playRecordDao().getBestRecordForLevel(selected.id)
                }
            } else {
                null
            }
            val palette = paletteCache.getOrExtract(selected?.coverPath)
            _uiState.update { current ->
                if (current.selectedLevel?.id == selected?.id) {
                    current.copy(selectedLevelBestRecord = best, activePalette = palette)
                } else {
                    current
                }
            }
        }
    }

    fun selectLevel(levelId: String) {
        _uiState.update { it.copy(selectedLevelId = levelId) }
        refreshSelectedLevelDetails()
    }

    fun setSearchQuery(query: String) {
        _uiState.update { current ->
            val filtered = LibraryFilterLogic.filterAndSort(current.levels, query, current.sortOrder)
            current.copy(searchQuery = query, filteredLevels = filtered)
        }
    }

    fun setSortOrder(order: LevelSortOrder) {
        _uiState.update { current ->
            val filtered = LibraryFilterLogic.filterAndSort(current.levels, current.searchQuery, order)
            current.copy(sortOrder = order, filteredLevels = filtered)
        }
    }

    fun toggleRatingMode(level: LevelEntity) {
        scope.launch(Dispatchers.IO) {
            database.levelDao().updateRatings(
                id = level.id,
                authorRating = level.authorRating,
                calculatedRating = level.calculatedRating,
                useAutoRating = !level.useAutoRating,
                updatedAtMillis = System.currentTimeMillis(),
            )
        }
    }

    fun deleteLevel(levelId: String) {
        scope.launch(Dispatchers.IO) {
            database.levelDao().deleteById(levelId)
            database.playRecordDao().deleteForLevel(levelId)
            storageManager.deletePack(com.mog30.pulselane.data.storage.PackCategory.LEVELS, levelId)
        }
    }

    fun importRequest(contentResolver: ContentResolver, request: IncomingImportRequest) {
        scope.launch {
            _uiState.update { it.copy(isImporting = true, statusBanner = "Importing ${request.displayName ?: "pack"}...") }
            val result = runCatching {
                importRepository.importIncomingRequest(contentResolver, request)
            }
            result.fold(
                onSuccess = { summary ->
                    _uiState.update {
                        it.copy(
                            isImporting = false,
                            statusBanner = formatImportSummary(summary),
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isImporting = false,
                            statusBanner = "Import failed: ${err.message ?: err.javaClass.simpleName}",
                        )
                    }
                },
            )
        }
    }

    fun dismissBanner() {
        _uiState.update { it.copy(statusBanner = null) }
    }

    fun updateSettings(transform: (SettingsEntity) -> SettingsEntity) {
        val next = transform(_uiState.value.settings)
        _uiState.update { it.copy(settings = next) }
        scope.launch(Dispatchers.IO) {
            database.settingsDao().upsert(next)
        }
    }

    fun openGameplay(levelId: String, autoPlay: Boolean = false) {
        _uiState.update { it.copy(route = AppRoute.Gameplay(levelId, autoPlay)) }
    }

    fun openSettings() {
        _uiState.update { it.copy(route = AppRoute.Settings) }
    }

    fun openEditor(levelId: String? = null) {
        if (levelId == null) {
            val fresh = EditorProjectJson()
            _uiState.update {
                it.copy(
                    route = AppRoute.Editor(fresh),
                    editorCoverPath = null,
                    editorBgmPath = null,
                )
            }
            return
        }
        val level = _uiState.value.levels.firstOrNull { it.id == levelId } ?: return
        scope.launch {
            val loaded = editorRepository.loadProject(level)
            _uiState.update {
                it.copy(
                    route = AppRoute.Editor(loaded),
                    editorCoverPath = loaded.coverPath,
                    editorBgmPath = loaded.bgmPath.ifBlank { null },
                )
            }
        }
    }

    fun importEditorCover(contentResolver: ContentResolver, projectId: String, uri: Uri) {
        scope.launch {
            runCatching {
                editorRepository.copyCoverFromUri(projectId, uri, contentResolver)
            }.fold(
                onSuccess = { path ->
                    _uiState.update { it.copy(editorCoverPath = path, statusBanner = "Cover attached") }
                },
                onFailure = { err ->
                    _uiState.update { it.copy(statusBanner = "Cover load failed: ${err.message ?: err.javaClass.simpleName}") }
                },
            )
        }
    }

    fun importEditorBgm(contentResolver: ContentResolver, projectId: String, uri: Uri, displayName: String?) {
        scope.launch {
            runCatching {
                editorRepository.copyBgmFromUri(projectId, uri, displayName, contentResolver)
            }.fold(
                onSuccess = { path ->
                    _uiState.update { it.copy(editorBgmPath = path, statusBanner = "BGM attached") }
                },
                onFailure = { err ->
                    _uiState.update { it.copy(statusBanner = "BGM load failed: ${err.message ?: err.javaClass.simpleName}") }
                },
            )
        }
    }

    suspend fun saveEditorProject(project: EditorProjectJson): Result<LevelEntity> =
        runCatching {
            val saved = editorRepository.saveProject(project)
            _uiState.update { it.copy(selectedLevelId = saved.id) }
            saved
        }

    fun saveEditorProjectAndTestPlay(project: EditorProjectJson) {
        scope.launch {
            saveEditorProject(project).fold(
                onSuccess = { saved ->
                    _uiState.update {
                        it.copy(
                            selectedLevelId = saved.id,
                            route = AppRoute.Gameplay(saved.id, autoPlay = false),
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(statusBanner = "Test play save failed: ${err.message ?: err.javaClass.simpleName}")
                    }
                },
            )
        }
    }

    fun exportEditorProjectToUsc(contentResolver: ContentResolver, project: EditorProjectJson, uri: Uri) {
        scope.launch {
            runCatching {
                editorRepository.exportUscToUri(project, uri, contentResolver)
            }.fold(
                onSuccess = {
                    _uiState.update { it.copy(statusBanner = "Exported ${project.title}.usc") }
                },
                onFailure = { err ->
                    _uiState.update { it.copy(statusBanner = "Export failed: ${err.message ?: err.javaClass.simpleName}") }
                },
            )
        }
    }

    fun navigateToLibrary() {
        _uiState.update { it.copy(route = AppRoute.Library) }
        refreshSelectedLevelDetails()
    }

    fun resolveStorageFile(path: String?): File? {
        if (path.isNullOrBlank()) return null
        return runCatching {
            if (path.startsWith("/")) File(path) else storageManager.resolveRelativePath(path)
        }.getOrNull()
    }

    fun recordPlayResultAndShow(summary: PlayResultSummary) {
        scope.launch {
            var isNewBest = false
            val currentSettings = _uiState.value.settings
            if (!summary.autoPlay) {
                isNewBest = withContext(Dispatchers.IO) {
                    val prevBest = database.playRecordDao().getBestRecordForLevel(summary.levelId)
                    val record = PlayRecordEntity(
                        levelId = summary.levelId,
                        score = summary.score,
                        accuracy = summary.accuracy.toFloat(),
                        maxCombo = summary.maxCombo,
                        perfectCount = summary.perfectCount,
                        greatCount = summary.greatCount,
                        goodCount = summary.goodCount,
                        badCount = 0,
                        missCount = summary.missCount,
                        earlyCount = summary.fastCount,
                        lateCount = summary.lateCount,
                        isFullCombo = summary.clearStatus == ClearStatus.FULL_COMBO ||
                            summary.clearStatus == ClearStatus.ALL_PERFECT,
                        isAllPerfect = summary.clearStatus == ClearStatus.ALL_PERFECT,
                        noteSpeed = currentSettings.noteSpeed,
                        mirrorEnabled = currentSettings.mirrorEnabled,
                        playedAtMillis = System.currentTimeMillis(),
                    )
                    database.playRecordDao().insert(record)
                    prevBest == null || summary.score > prevBest.score
                }
            }
            _uiState.update {
                it.copy(route = AppRoute.Result(summary.copy(isNewBest = isNewBest)))
            }
        }
    }

    fun dispose() {
        scope.cancel()
    }

    private fun formatImportSummary(summary: ScpImportSummary): String {
        val parts = ArrayList<String>()
        if (summary.importedLevels > 0) parts.add("${summary.importedLevels} level(s)")
        if (summary.importedSkins > 0) parts.add("${summary.importedSkins} skin(s)")
        if (summary.importedEffects > 0) parts.add("${summary.importedEffects} effect(s)")
        if (summary.importedParticles > 0) parts.add("${summary.importedParticles} particle(s)")
        if (summary.importedBackgrounds > 0) parts.add("${summary.importedBackgrounds} bg(s)")
        val base = if (parts.isEmpty()) "No items imported" else "Imported: ${parts.joinToString(", ")}"
        return if (summary.warnings.isNotEmpty()) "$base (${summary.warnings.first()})" else base
    }

    private data class DatabaseSnapshot(
        val levels: List<LevelEntity>,
        val settings: SettingsEntity,
        val skins: List<SkinPackEntity>,
        val effects: List<EffectPackEntity>,
        val particles: List<ParticlePackEntity>,
    )

    companion object {
        fun create(context: Context): PulseLaneAppController {
            val db = PulseLaneDatabase.create(context)
            val storage = PackStorageManager(context.filesDir)
            val importer = PackImportRepository(db, storage)
            return PulseLaneAppController(db, storage, importer)
        }
    }
}
