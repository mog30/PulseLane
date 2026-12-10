package com.mog30.pulselane.ui.gameplay

import com.mog30.pulselane.core.model.sonolus.BackgroundConfigurationJson
import com.mog30.pulselane.core.model.sonolus.BackgroundDataJson
import com.mog30.pulselane.core.model.sonolus.EffectDataJson
import com.mog30.pulselane.core.model.sonolus.LevelDataJson
import com.mog30.pulselane.core.model.sonolus.ParticleDataJson
import com.mog30.pulselane.core.model.sonolus.SkinDataJson
import com.mog30.pulselane.data.db.entity.BackgroundPackEntity
import com.mog30.pulselane.data.db.entity.EffectPackEntity
import com.mog30.pulselane.data.db.entity.LevelEntity
import com.mog30.pulselane.data.db.entity.ParticlePackEntity
import com.mog30.pulselane.data.db.entity.SettingsEntity
import com.mog30.pulselane.data.db.entity.SkinPackEntity
import com.mog30.pulselane.data.parser.scp.GzipOrPlainJsonReader
import com.mog30.pulselane.data.storage.PackStorageManager
import com.mog30.pulselane.engine.layout.LayoutConfig
import com.mog30.pulselane.engine.world.GameWorld
import com.mog30.pulselane.engine.world.GameWorldConfig
import com.mog30.pulselane.renderer.gl.BackgroundRenderer
import com.mog30.pulselane.renderer.gl.GlPackAssets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class LoadedGameplaySession(
    val level: LevelEntity,
    val world: GameWorld,
    val glAssets: GlPackAssets,
    val bgmFile: File?,
    val effectData: EffectDataJson?,
    val effectAudioDir: File?,
)

/**
 * Loads a playable [GameWorld] and all resolved Sonolus resource packs on [Dispatchers.IO].
 */
object GameplaySessionLoader {

    suspend fun load(
        level: LevelEntity,
        settings: SettingsEntity,
        skinPacks: List<SkinPackEntity>,
        effectPacks: List<EffectPackEntity>,
        particlePacks: List<ParticlePackEntity>,
        backgroundPacks: List<BackgroundPackEntity>,
        storageManager: PackStorageManager,
        autoPlay: Boolean,
    ): LoadedGameplaySession = withContext(Dispatchers.IO) {
        fun resolveFile(path: String?): File? {
            if (path.isNullOrBlank()) return null
            return runCatching {
                if (path.startsWith("/")) File(path) else storageManager.resolveRelativePath(path)
            }.getOrNull()?.takeIf { it.exists() }
        }

        fun <T> decodeJson(file: File, serializer: kotlinx.serialization.KSerializer<T>): T =
            file.inputStream().buffered().use { GzipOrPlainJsonReader.decode(it, serializer) }

        val dataFile = resolveFile(level.dataPath)
            ?: error("Level data file missing: ${level.dataPath}")
        val levelData: LevelDataJson = decodeJson(dataFile, LevelDataJson.serializer())

        val selectedSkin = settings.activeSkinId?.let { id -> skinPacks.firstOrNull { it.id == id } }
            ?: level.defaultSkinName?.let { name -> skinPacks.firstOrNull { it.name == name } }
            ?: skinPacks.firstOrNull()
        val selectedEffect = settings.activeEffectId?.let { id -> effectPacks.firstOrNull { it.id == id } }
            ?: level.defaultEffectName?.let { name -> effectPacks.firstOrNull { it.name == name } }
            ?: effectPacks.firstOrNull()
        val selectedParticle = settings.activeParticleId?.let { id -> particlePacks.firstOrNull { it.id == id } }
            ?: level.defaultParticleName?.let { name -> particlePacks.firstOrNull { it.name == name } }
            ?: particlePacks.firstOrNull()
        val selectedBg = settings.activeBackgroundId?.let { id -> backgroundPacks.firstOrNull { it.id == id } }
            ?: level.defaultBackgroundName?.let { name -> backgroundPacks.firstOrNull { it.name == name } }
            ?: backgroundPacks.firstOrNull()

        val skinData = selectedSkin?.let { pack ->
            resolveFile(pack.dataPath)?.let { f ->
                runCatching { decodeJson(f, SkinDataJson.serializer()) }.getOrNull()
            }
        }
        val skinTex = selectedSkin?.let { resolveFile(it.texturePath) }

        val particleData = selectedParticle?.let { pack ->
            resolveFile(pack.dataPath)?.let { f ->
                runCatching { decodeJson(f, ParticleDataJson.serializer()) }.getOrNull()
            }
        }
        val particleTex = selectedParticle?.let { resolveFile(it.texturePath) }

        val effectData = selectedEffect?.let { pack ->
            resolveFile(pack.dataPath)?.let { f ->
                runCatching { decodeJson(f, EffectDataJson.serializer()) }.getOrNull()
            }
        }
        val effectAudioDir = selectedEffect?.let { resolveFile(it.audioDirPath) }

        val bgData = selectedBg?.let { pack ->
            resolveFile(pack.dataPath)?.let { f ->
                runCatching { decodeJson(f, BackgroundDataJson.serializer()) }.getOrNull()
            }
        } ?: BackgroundDataJson()
        val bgConfig = selectedBg?.configurationPath?.let { path ->
            resolveFile(path)?.let { f ->
                runCatching { decodeJson(f, BackgroundConfigurationJson.serializer()) }.getOrNull()
            }
        } ?: BackgroundConfigurationJson()
        val bgImage = selectedBg?.let { resolveFile(it.imagePath) } ?: resolveFile(level.coverPath)

        val worldConfig = GameWorldConfig(
            layoutConfig = LayoutConfig(
                noteSpeed = settings.noteSpeed.toDouble().coerceIn(1.0, 12.0),
            ),
            audioOffsetSeconds = settings.audioOffsetMs / 1000.0,
            inputOffsetSeconds = settings.visualOffsetMs / 1000.0,
            mirror = settings.mirrorEnabled,
            autoPlay = autoPlay,
        )
        val world = GameWorld.fromLevelData(levelData, worldConfig)

        val glAssets = GlPackAssets(
            skinTextureFile = skinTex,
            skinData = skinData,
            particleTextureFile = particleTex,
            particleData = particleData,
            backgroundImageFile = bgImage,
            backgroundData = bgData,
            backgroundConfig = bgConfig,
            backgroundDimAlpha = BackgroundRenderer.DEFAULT_DIM_ALPHA,
        )

        LoadedGameplaySession(
            level = level,
            world = world,
            glAssets = glAssets,
            bgmFile = resolveFile(level.bgmPath),
            effectData = effectData,
            effectAudioDir = effectAudioDir,
        )
    }
}
