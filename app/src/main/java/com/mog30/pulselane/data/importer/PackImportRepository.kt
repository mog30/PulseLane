package com.mog30.pulselane.data.importer

import android.content.ContentResolver
import android.net.Uri
import com.mog30.pulselane.core.model.sonolus.SonolusJson
import com.mog30.pulselane.data.db.PulseLaneDatabase
import com.mog30.pulselane.data.db.entity.BackgroundPackEntity
import com.mog30.pulselane.data.db.entity.EffectPackEntity
import com.mog30.pulselane.data.db.entity.LevelEntity
import com.mog30.pulselane.data.db.entity.LevelSourceFormat
import com.mog30.pulselane.data.db.entity.ParticlePackEntity
import com.mog30.pulselane.data.db.entity.SkinPackEntity
import com.mog30.pulselane.data.parser.scp.ScpUnpackResult
import com.mog30.pulselane.data.parser.scp.ScpUnpacker
import com.mog30.pulselane.data.storage.PackStorageManager
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import java.io.File
import java.io.InputStream

data class ScpImportSummary(
    val importedLevels: Int,
    val importedSkins: Int,
    val importedEffects: Int,
    val importedParticles: Int,
    val importedBackgrounds: Int,
    val warnings: List<String>,
) {
    val totalImported: Int
        get() = importedLevels + importedSkins + importedEffects + importedParticles + importedBackgrounds
}

class PackImportRepository(
    private val database: PulseLaneDatabase,
    private val storageManager: PackStorageManager,
    private val scpUnpacker: ScpUnpacker = ScpUnpacker(storageManager),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun importScpFromUri(
        contentResolver: ContentResolver,
        uri: Uri,
        preferredLocale: String = "en",
    ): ScpImportSummary = withContext(ioDispatcher) {
        val stream = contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Unable to open input stream for URI: $uri")
        stream.use { importScpStream(it, preferredLocale) }
    }

    suspend fun importScpFile(
        file: File,
        preferredLocale: String = "en",
    ): ScpImportSummary = withContext(ioDispatcher) {
        val unpacked = scpUnpacker.unpack(file)
        persistUnpacked(unpacked, preferredLocale)
    }

    suspend fun importScpStream(
        inputStream: InputStream,
        preferredLocale: String = "en",
    ): ScpImportSummary = withContext(ioDispatcher) {
        val unpacked = scpUnpacker.unpack(inputStream)
        persistUnpacked(unpacked, preferredLocale)
    }

    private suspend fun persistUnpacked(
        unpacked: ScpUnpackResult,
        preferredLocale: String,
    ): ScpImportSummary {
        val now = clock()
        val levelDao = database.levelDao()
        val skinDao = database.skinPackDao()
        val effectDao = database.effectPackDao()
        val particleDao = database.particlePackDao()
        val backgroundDao = database.backgroundPackDao()

        for (level in unpacked.levels) {
            val tagTitles = level.item.tags
                .map { it.title.resolve(preferredLocale) }
                .filter { it.isNotBlank() }
            val tagsJson = SonolusJson.instance.encodeToString(
                ListSerializer(String.serializer()),
                tagTitles,
            )
            val entity = LevelEntity(
                id = level.packId,
                name = level.item.name,
                title = level.item.title.resolve(preferredLocale).ifBlank { level.item.name },
                artists = level.item.artists.resolve(preferredLocale),
                author = level.item.author.resolve(preferredLocale),
                description = level.item.description.resolve(preferredLocale),
                tagsJson = tagsJson,
                authorRating = level.item.rating,
                calculatedRating = null,
                useAutoRating = level.item.rating == null,
                bgmOffsetMs = level.data.bgmOffset * 1000.0,
                sourceFormat = LevelSourceFormat.SCP,
                dataPath = level.dataPath,
                bgmPath = level.bgmPath,
                coverPath = level.coverPath,
                previewPath = level.previewPath,
                defaultSkinName = level.item.useSkin.resolveItemName(),
                defaultEffectName = level.item.useEffect.resolveItemName(),
                defaultParticleName = level.item.useParticle.resolveItemName(),
                defaultBackgroundName = level.item.useBackground.resolveItemName(),
                contentHash = level.contentHash,
                importedAtMillis = now,
                updatedAtMillis = now,
            )
            levelDao.upsert(entity)
        }

        for (skin in unpacked.skins) {
            skinDao.upsert(
                SkinPackEntity(
                    id = skin.packId,
                    name = skin.item.name,
                    title = skin.item.title.resolve(preferredLocale).ifBlank { skin.item.name },
                    subtitle = skin.item.subtitle.resolve(preferredLocale),
                    author = skin.item.author.resolve(preferredLocale),
                    description = skin.item.description.resolve(preferredLocale),
                    dataPath = skin.dataPath,
                    texturePath = skin.texturePath,
                    thumbnailPath = skin.thumbnailPath,
                    contentHash = skin.contentHash,
                    importedAtMillis = now,
                ),
            )
        }

        for (effect in unpacked.effects) {
            effectDao.upsert(
                EffectPackEntity(
                    id = effect.packId,
                    name = effect.item.name,
                    title = effect.item.title.resolve(preferredLocale).ifBlank { effect.item.name },
                    subtitle = effect.item.subtitle.resolve(preferredLocale),
                    author = effect.item.author.resolve(preferredLocale),
                    description = effect.item.description.resolve(preferredLocale),
                    dataPath = effect.dataPath,
                    audioDirPath = effect.audioDirPath,
                    thumbnailPath = effect.thumbnailPath,
                    contentHash = effect.contentHash,
                    importedAtMillis = now,
                ),
            )
        }

        for (particle in unpacked.particles) {
            particleDao.upsert(
                ParticlePackEntity(
                    id = particle.packId,
                    name = particle.item.name,
                    title = particle.item.title.resolve(preferredLocale).ifBlank { particle.item.name },
                    subtitle = particle.item.subtitle.resolve(preferredLocale),
                    author = particle.item.author.resolve(preferredLocale),
                    description = particle.item.description.resolve(preferredLocale),
                    dataPath = particle.dataPath,
                    texturePath = particle.texturePath,
                    thumbnailPath = particle.thumbnailPath,
                    contentHash = particle.contentHash,
                    importedAtMillis = now,
                ),
            )
        }

        for (background in unpacked.backgrounds) {
            backgroundDao.upsert(
                BackgroundPackEntity(
                    id = background.packId,
                    name = background.item.name,
                    title = background.item.title.resolve(preferredLocale).ifBlank { background.item.name },
                    subtitle = background.item.subtitle.resolve(preferredLocale),
                    author = background.item.author.resolve(preferredLocale),
                    description = background.item.description.resolve(preferredLocale),
                    dataPath = background.dataPath,
                    imagePath = background.imagePath,
                    configurationPath = background.configurationPath,
                    thumbnailPath = background.thumbnailPath,
                    contentHash = background.contentHash,
                    importedAtMillis = now,
                ),
            )
        }

        return ScpImportSummary(
            importedLevels = unpacked.levels.size,
            importedSkins = unpacked.skins.size,
            importedEffects = unpacked.effects.size,
            importedParticles = unpacked.particles.size,
            importedBackgrounds = unpacked.backgrounds.size,
            warnings = unpacked.warnings,
        )
    }
}
