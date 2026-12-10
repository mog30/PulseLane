package com.mog30.pulselane.data.parser.scp

import com.mog30.pulselane.core.model.sonolus.BackgroundConfigurationJson
import com.mog30.pulselane.core.model.sonolus.BackgroundDataJson
import com.mog30.pulselane.core.model.sonolus.BackgroundItemJson
import com.mog30.pulselane.core.model.sonolus.EffectDataJson
import com.mog30.pulselane.core.model.sonolus.EffectItemJson
import com.mog30.pulselane.core.model.sonolus.LevelDataJson
import com.mog30.pulselane.core.model.sonolus.LevelItemJson
import com.mog30.pulselane.core.model.sonolus.ParticleDataJson
import com.mog30.pulselane.core.model.sonolus.ParticleItemJson
import com.mog30.pulselane.core.model.sonolus.SkinDataJson
import com.mog30.pulselane.core.model.sonolus.SkinItemJson
import com.mog30.pulselane.core.model.sonolus.SonolusJson
import com.mog30.pulselane.core.model.sonolus.SrlJson
import com.mog30.pulselane.data.parser.extended.ExtendedSekaiConverter
import com.mog30.pulselane.data.storage.PackCategory
import com.mog30.pulselane.data.storage.PackStorageManager
import com.mog30.pulselane.data.storage.StoredFileInfo
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

data class UnpackedLevel(
    val packId: String,
    val item: LevelItemJson,
    val data: LevelDataJson,
    val dataPath: String,
    val bgmPath: String,
    val coverPath: String?,
    val previewPath: String?,
    val contentHash: String,
)

data class UnpackedSkin(
    val packId: String,
    val item: SkinItemJson,
    val data: SkinDataJson,
    val dataPath: String,
    val texturePath: String,
    val thumbnailPath: String?,
    val contentHash: String,
)

data class UnpackedEffect(
    val packId: String,
    val item: EffectItemJson,
    val data: EffectDataJson,
    val dataPath: String,
    val audioDirPath: String,
    val thumbnailPath: String?,
    val extractedClips: List<String>,
    val contentHash: String,
)

data class UnpackedParticle(
    val packId: String,
    val item: ParticleItemJson,
    val data: ParticleDataJson,
    val dataPath: String,
    val texturePath: String,
    val thumbnailPath: String?,
    val contentHash: String,
)

data class UnpackedBackground(
    val packId: String,
    val item: BackgroundItemJson,
    val data: BackgroundDataJson,
    val configuration: BackgroundConfigurationJson?,
    val dataPath: String,
    val imagePath: String,
    val configurationPath: String?,
    val thumbnailPath: String?,
    val contentHash: String,
)

data class ScpUnpackResult(
    val levels: List<UnpackedLevel> = emptyList(),
    val skins: List<UnpackedSkin> = emptyList(),
    val effects: List<UnpackedEffect> = emptyList(),
    val particles: List<UnpackedParticle> = emptyList(),
    val backgrounds: List<UnpackedBackground> = emptyList(),
    val warnings: List<String> = emptyList(),
) {
    val totalImportedCount: Int
        get() = levels.size + skins.size + effects.size + particles.size + backgrounds.size
}

/**
 * Unpacks Sonolus Collection Packages (.scp, ZIP format) directly into [PackStorageManager].
 *
 * Supports both:
 * 1. Folder layout (`levels/<name>/item.json`, `data[.json]`, `bgm[.mp3]`, `skins/<name>/...`, etc.)
 * 2. Static repository layout (`sonolus/levels/<name>` + `sonolus/repository/<hash>` via SRL references)
 *
 * Automatically decompresses GZIP-encoded Sonolus JSON descriptors and unpacks `audio.zip` for effects.
 */
class ScpUnpacker(
    private val storageManager: PackStorageManager,
    private val tempDir: File? = null,
) {
    fun unpack(inputStream: InputStream): ScpUnpackResult {
        val tempFile = File.createTempFile("pulselane-scp-", ".zip", tempDir)
        try {
            tempFile.outputStream().buffered().use { output ->
                inputStream.copyTo(output, bufferSize = 16 * 1024)
            }
            return unpack(tempFile)
        } finally {
            tempFile.delete()
        }
    }

    fun unpack(scpFile: File): ScpUnpackResult {
        ZipFile(scpFile).use { zip ->
            val index = ArchiveIndex.build(zip)
            val warnings = mutableListOf<String>()
            warnings.addAll(index.warnings)

            val levels = mutableListOf<UnpackedLevel>()
            val skins = mutableListOf<UnpackedSkin>()
            val effects = mutableListOf<UnpackedEffect>()
            val particles = mutableListOf<UnpackedParticle>()
            val backgrounds = mutableListOf<UnpackedBackground>()

            for ((itemKey, itemBucket) in index.itemsByCategory(PackCategory.LEVELS)) {
                runCatching {
                    unpackLevel(zip, index, itemKey, itemBucket, warnings)
                }.onSuccess { level ->
                    if (level != null) levels.add(level)
                }.onFailure { err ->
                    warnings.add("Skipped level '$itemKey': ${err.message}")
                }
            }

            for ((itemKey, itemBucket) in index.itemsByCategory(PackCategory.SKINS)) {
                runCatching {
                    unpackSkin(zip, index, itemKey, itemBucket, warnings)
                }.onSuccess { skin ->
                    if (skin != null) skins.add(skin)
                }.onFailure { err ->
                    warnings.add("Skipped skin '$itemKey': ${err.message}")
                }
            }

            for ((itemKey, itemBucket) in index.itemsByCategory(PackCategory.EFFECTS)) {
                runCatching {
                    unpackEffect(zip, index, itemKey, itemBucket, warnings)
                }.onSuccess { effect ->
                    if (effect != null) effects.add(effect)
                }.onFailure { err ->
                    warnings.add("Skipped effect '$itemKey': ${err.message}")
                }
            }

            for ((itemKey, itemBucket) in index.itemsByCategory(PackCategory.PARTICLES)) {
                runCatching {
                    unpackParticle(zip, index, itemKey, itemBucket, warnings)
                }.onSuccess { particle ->
                    if (particle != null) particles.add(particle)
                }.onFailure { err ->
                    warnings.add("Skipped particle '$itemKey': ${err.message}")
                }
            }

            for ((itemKey, itemBucket) in index.itemsByCategory(PackCategory.BACKGROUNDS)) {
                runCatching {
                    unpackBackground(zip, index, itemKey, itemBucket, warnings)
                }.onSuccess { background ->
                    if (background != null) backgrounds.add(background)
                }.onFailure { err ->
                    warnings.add("Skipped background '$itemKey': ${err.message}")
                }
            }

            return ScpUnpackResult(
                levels = levels,
                skins = skins,
                effects = effects,
                particles = particles,
                backgrounds = backgrounds,
                warnings = warnings,
            )
        }
    }

    private fun unpackLevel(
        zip: ZipFile,
        index: ArchiveIndex,
        itemKey: String,
        bucket: ItemBucket,
        warnings: MutableList<String>,
    ): UnpackedLevel? {
        val rawItem = bucket.itemEntry?.let { decodeItemOrEnvelope(zip, it, LevelItemJson.serializer()) }
            ?: LevelItemJson(name = itemKey)
        val item = if (rawItem.name.isBlank()) rawItem.copy(name = itemKey) else rawItem
        val packId = PackStorageManager.sanitizeSegment(item.name)

        val dataEntry = index.resolveResource(bucket, "data", item.data)
            ?: run {
                warnings.add("Level '${item.name}' missing chart data")
                return null
            }
        val bgmEntry = index.resolveResource(bucket, "bgm", item.bgm)
            ?: run {
                warnings.add("Level '${item.name}' missing BGM audio")
                return null
            }

        val rawDataText = zip.getInputStream(dataEntry).use { GzipOrPlainJsonReader.readText(it) }
        val parsedLevelData = SonolusJson.instance.decodeFromString(LevelDataJson.serializer(), rawDataText)
        val (levelData, dataBytes) = if (ExtendedSekaiConverter.isExtendedSekai(parsedLevelData)) {
            val converted = ExtendedSekaiConverter.convert(parsedLevelData)
            converted to SonolusJson.instance.encodeToString(LevelDataJson.serializer(), converted)
                .toByteArray(StandardCharsets.UTF_8)
        } else {
            parsedLevelData to rawDataText.toByteArray(StandardCharsets.UTF_8)
        }
        val storedData = storageManager.writeBytesAtomically(
            category = PackCategory.LEVELS,
            packId = packId,
            relativeFileName = "data.json",
            bytes = dataBytes,
        )

        val storedBgm = writeBinaryEntry(
            zip = zip,
            entry = bgmEntry,
            category = PackCategory.LEVELS,
            packId = packId,
            baseName = "bgm",
            defaultExtension = "mp3",
        )
        val storedCover = index.resolveResource(bucket, "cover", item.cover)?.let { entry ->
            writeBinaryEntry(zip, entry, PackCategory.LEVELS, packId, "cover", "png")
        }
        val storedPreview = index.resolveResource(bucket, "preview", item.preview)?.let { entry ->
            writeBinaryEntry(zip, entry, PackCategory.LEVELS, packId, "preview", "mp3")
        }

        val contentHash = combineHashes(
            listOfNotNull(storedData, storedBgm, storedCover, storedPreview),
        )

        return UnpackedLevel(
            packId = packId,
            item = item,
            data = levelData,
            dataPath = storedData.relativePath,
            bgmPath = storedBgm.relativePath,
            coverPath = storedCover?.relativePath,
            previewPath = storedPreview?.relativePath,
            contentHash = contentHash,
        )
    }

    private fun unpackSkin(
        zip: ZipFile,
        index: ArchiveIndex,
        itemKey: String,
        bucket: ItemBucket,
        warnings: MutableList<String>,
    ): UnpackedSkin? {
        val rawItem = bucket.itemEntry?.let { decodeItemOrEnvelope(zip, it, SkinItemJson.serializer()) }
            ?: SkinItemJson(name = itemKey)
        val item = if (rawItem.name.isBlank()) rawItem.copy(name = itemKey) else rawItem
        val packId = PackStorageManager.sanitizeSegment(item.name)

        val dataEntry = index.resolveResource(bucket, "data", item.data)
            ?: run {
                warnings.add("Skin '${item.name}' missing data")
                return null
            }
        val textureEntry = index.resolveResource(bucket, "texture", item.texture)
            ?: run {
                warnings.add("Skin '${item.name}' missing texture")
                return null
            }

        val dataText = zip.getInputStream(dataEntry).use { GzipOrPlainJsonReader.readText(it) }
        val skinData = SonolusJson.instance.decodeFromString(SkinDataJson.serializer(), dataText)
        val storedData = storageManager.writeBytesAtomically(
            category = PackCategory.SKINS,
            packId = packId,
            relativeFileName = "data.json",
            bytes = dataText.toByteArray(StandardCharsets.UTF_8),
        )
        val storedTexture = writeBinaryEntry(zip, textureEntry, PackCategory.SKINS, packId, "texture", "png")
        val storedThumbnail = index.resolveResource(bucket, "thumbnail", item.thumbnail)?.let { entry ->
            writeBinaryEntry(zip, entry, PackCategory.SKINS, packId, "thumbnail", "png")
        }

        val contentHash = combineHashes(listOfNotNull(storedData, storedTexture, storedThumbnail))
        return UnpackedSkin(
            packId = packId,
            item = item,
            data = skinData,
            dataPath = storedData.relativePath,
            texturePath = storedTexture.relativePath,
            thumbnailPath = storedThumbnail?.relativePath,
            contentHash = contentHash,
        )
    }

    private fun unpackEffect(
        zip: ZipFile,
        index: ArchiveIndex,
        itemKey: String,
        bucket: ItemBucket,
        warnings: MutableList<String>,
    ): UnpackedEffect? {
        val rawItem = bucket.itemEntry?.let { decodeItemOrEnvelope(zip, it, EffectItemJson.serializer()) }
            ?: EffectItemJson(name = itemKey)
        val item = if (rawItem.name.isBlank()) rawItem.copy(name = itemKey) else rawItem
        val packId = PackStorageManager.sanitizeSegment(item.name)

        val dataEntry = index.resolveResource(bucket, "data", item.data)
            ?: run {
                warnings.add("Effect '${item.name}' missing data")
                return null
            }
        val audioEntry = index.resolveResource(bucket, "audio", item.audio)
            ?: run {
                warnings.add("Effect '${item.name}' missing audio archive")
                return null
            }

        val dataText = zip.getInputStream(dataEntry).use { GzipOrPlainJsonReader.readText(it) }
        val effectData = SonolusJson.instance.decodeFromString(EffectDataJson.serializer(), dataText)
        val storedData = storageManager.writeBytesAtomically(
            category = PackCategory.EFFECTS,
            packId = packId,
            relativeFileName = "data.json",
            bytes = dataText.toByteArray(StandardCharsets.UTF_8),
        )

        val extractedInfos = mutableListOf<StoredFileInfo>()
        val extractedClips = mutableListOf<String>()
        zip.getInputStream(audioEntry).use { rawAudioStream ->
            ZipInputStream(rawAudioStream.buffered()).use { audioZip ->
                while (true) {
                    val clipEntry = audioZip.nextEntry ?: break
                    if (clipEntry.isDirectory) {
                        audioZip.closeEntry()
                        continue
                    }
                    val safeClipName = runCatching {
                        PackStorageManager.normalizeRelativePath(clipEntry.name)
                    }.getOrNull()
                    if (safeClipName == null) {
                        warnings.add("Blocked unsafe clip entry '${clipEntry.name}' in effect '${item.name}'")
                        audioZip.closeEntry()
                        continue
                    }
                    val stored = storageManager.writeStreamAtomically(
                        category = PackCategory.EFFECTS,
                        packId = packId,
                        relativeFileName = "audio/$safeClipName",
                        input = NonClosingInputStream(audioZip),
                    )
                    extractedInfos.add(stored)
                    extractedClips.add(safeClipName)
                    audioZip.closeEntry()
                }
            }
        }

        val storedThumbnail = index.resolveResource(bucket, "thumbnail", item.thumbnail)?.let { entry ->
            writeBinaryEntry(zip, entry, PackCategory.EFFECTS, packId, "thumbnail", "png")
        }

        val audioDir = File(storageManager.resolvePackDir(PackCategory.EFFECTS, packId), "audio")
        if (!audioDir.exists()) {
            audioDir.mkdirs()
        }
        val audioDirRelative = storageManager.toRootRelativePath(audioDir)

        val contentHash = combineHashes(
            buildList {
                add(storedData)
                addAll(extractedInfos)
                if (storedThumbnail != null) add(storedThumbnail)
            },
        )

        return UnpackedEffect(
            packId = packId,
            item = item,
            data = effectData,
            dataPath = storedData.relativePath,
            audioDirPath = audioDirRelative,
            thumbnailPath = storedThumbnail?.relativePath,
            extractedClips = extractedClips.sorted(),
            contentHash = contentHash,
        )
    }

    private fun unpackParticle(
        zip: ZipFile,
        index: ArchiveIndex,
        itemKey: String,
        bucket: ItemBucket,
        warnings: MutableList<String>,
    ): UnpackedParticle? {
        val rawItem = bucket.itemEntry?.let { decodeItemOrEnvelope(zip, it, ParticleItemJson.serializer()) }
            ?: ParticleItemJson(name = itemKey)
        val item = if (rawItem.name.isBlank()) rawItem.copy(name = itemKey) else rawItem
        val packId = PackStorageManager.sanitizeSegment(item.name)

        val dataEntry = index.resolveResource(bucket, "data", item.data)
            ?: run {
                warnings.add("Particle '${item.name}' missing data")
                return null
            }
        val textureEntry = index.resolveResource(bucket, "texture", item.texture)
            ?: run {
                warnings.add("Particle '${item.name}' missing texture")
                return null
            }

        val dataText = zip.getInputStream(dataEntry).use { GzipOrPlainJsonReader.readText(it) }
        val particleData = SonolusJson.instance.decodeFromString(ParticleDataJson.serializer(), dataText)
        val storedData = storageManager.writeBytesAtomically(
            category = PackCategory.PARTICLES,
            packId = packId,
            relativeFileName = "data.json",
            bytes = dataText.toByteArray(StandardCharsets.UTF_8),
        )
        val storedTexture = writeBinaryEntry(zip, textureEntry, PackCategory.PARTICLES, packId, "texture", "png")
        val storedThumbnail = index.resolveResource(bucket, "thumbnail", item.thumbnail)?.let { entry ->
            writeBinaryEntry(zip, entry, PackCategory.PARTICLES, packId, "thumbnail", "png")
        }

        val contentHash = combineHashes(listOfNotNull(storedData, storedTexture, storedThumbnail))
        return UnpackedParticle(
            packId = packId,
            item = item,
            data = particleData,
            dataPath = storedData.relativePath,
            texturePath = storedTexture.relativePath,
            thumbnailPath = storedThumbnail?.relativePath,
            contentHash = contentHash,
        )
    }

    private fun unpackBackground(
        zip: ZipFile,
        index: ArchiveIndex,
        itemKey: String,
        bucket: ItemBucket,
        warnings: MutableList<String>,
    ): UnpackedBackground? {
        val rawItem = bucket.itemEntry?.let { decodeItemOrEnvelope(zip, it, BackgroundItemJson.serializer()) }
            ?: BackgroundItemJson(name = itemKey)
        val item = if (rawItem.name.isBlank()) rawItem.copy(name = itemKey) else rawItem
        val packId = PackStorageManager.sanitizeSegment(item.name)

        val dataEntry = index.resolveResource(bucket, "data", item.data)
            ?: run {
                warnings.add("Background '${item.name}' missing data")
                return null
            }
        val imageEntry = index.resolveResource(bucket, "image", item.image)
            ?: run {
                warnings.add("Background '${item.name}' missing image")
                return null
            }

        val dataText = zip.getInputStream(dataEntry).use { GzipOrPlainJsonReader.readText(it) }
        val backgroundData = SonolusJson.instance.decodeFromString(BackgroundDataJson.serializer(), dataText)
        val storedData = storageManager.writeBytesAtomically(
            category = PackCategory.BACKGROUNDS,
            packId = packId,
            relativeFileName = "data.json",
            bytes = dataText.toByteArray(StandardCharsets.UTF_8),
        )
        val storedImage = writeBinaryEntry(zip, imageEntry, PackCategory.BACKGROUNDS, packId, "image", "png")

        var parsedConfig: BackgroundConfigurationJson? = null
        val storedConfig = index.resolveResource(bucket, "configuration", item.configuration)?.let { entry ->
            val cfgText = zip.getInputStream(entry).use { GzipOrPlainJsonReader.readText(it) }
            parsedConfig = SonolusJson.instance.decodeFromString(
                BackgroundConfigurationJson.serializer(),
                cfgText,
            )
            storageManager.writeBytesAtomically(
                category = PackCategory.BACKGROUNDS,
                packId = packId,
                relativeFileName = "configuration.json",
                bytes = cfgText.toByteArray(StandardCharsets.UTF_8),
            )
        }
        val storedThumbnail = index.resolveResource(bucket, "thumbnail", item.thumbnail)?.let { entry ->
            writeBinaryEntry(zip, entry, PackCategory.BACKGROUNDS, packId, "thumbnail", "png")
        }

        val contentHash = combineHashes(
            listOfNotNull(storedData, storedImage, storedConfig, storedThumbnail),
        )
        return UnpackedBackground(
            packId = packId,
            item = item,
            data = backgroundData,
            configuration = parsedConfig,
            dataPath = storedData.relativePath,
            imagePath = storedImage.relativePath,
            configurationPath = storedConfig?.relativePath,
            thumbnailPath = storedThumbnail?.relativePath,
            contentHash = contentHash,
        )
    }

    private fun <T> decodeItemOrEnvelope(
        zip: ZipFile,
        entry: ZipEntry,
        serializer: KSerializer<T>,
    ): T {
        val text = zip.getInputStream(entry).use { GzipOrPlainJsonReader.readText(it) }
        val element = SonolusJson.instance.parseToJsonElement(text)
        val targetElement = if (element is JsonObject && element.containsKey("item")) {
            element["item"]!!.jsonObject
        } else {
            element
        }
        return SonolusJson.instance.decodeFromJsonElement(serializer, targetElement)
    }

    private fun writeBinaryEntry(
        zip: ZipFile,
        entry: ZipEntry,
        category: PackCategory,
        packId: String,
        baseName: String,
        defaultExtension: String,
    ): StoredFileInfo {
        val extension = extractSafeExtension(entry.name) ?: defaultExtension
        return zip.getInputStream(entry).use { stream ->
            storageManager.writeStreamAtomically(
                category = category,
                packId = packId,
                relativeFileName = "$baseName.$extension",
                input = stream,
            )
        }
    }

    private fun extractSafeExtension(entryName: String): String? {
        val fileName = entryName.substringAfterLast('/')
        val dot = fileName.lastIndexOf('.')
        if (dot <= 0 || dot == fileName.lastIndex) return null
        val ext = fileName.substring(dot + 1).lowercase()
        return ext.takeIf { it.length in 1..6 && it.all(Char::isLetterOrDigit) && it != "srl" }
    }

    private fun combineHashes(files: List<StoredFileInfo>): String {
        val canonical = files
            .sortedBy { it.relativePath }
            .joinToString("\n") { "${it.relativePath}:${it.sha256}" }
        return PackStorageManager.computeSha256(canonical.toByteArray(StandardCharsets.UTF_8))
    }

    private class NonClosingInputStream(private val delegate: InputStream) : InputStream() {
        override fun read(): Int = delegate.read()
        override fun read(b: ByteArray, off: Int, len: Int): Int = delegate.read(b, off, len)
        override fun close() = Unit
    }

    private data class ItemBucket(
        var itemEntry: ZipEntry? = null,
        val filesByBaseName: MutableMap<String, ZipEntry> = linkedMapOf(),
    )

    private class ArchiveIndex(
        private val categories: Map<PackCategory, Map<String, ItemBucket>>,
        private val repositoryByHash: Map<String, ZipEntry>,
        private val entriesByNormalizedPath: Map<String, ZipEntry>,
        val warnings: List<String>,
    ) {
        fun itemsByCategory(category: PackCategory): Map<String, ItemBucket> =
            categories[category].orEmpty()

        fun resolveResource(
            bucket: ItemBucket,
            fieldName: String,
            srl: SrlJson?,
        ): ZipEntry? {
            bucket.filesByBaseName[fieldName.lowercase()]?.let { return it }

            srl?.hash?.lowercase()?.takeIf { it.isNotBlank() }?.let { hash ->
                repositoryByHash[hash]?.let { return it }
            }

            srl?.url?.let { rawUrl ->
                val cleanUrl = rawUrl
                    .replace('\\', '/')
                    .trimStart('/')
                    .removePrefix("sonolus/")
                entriesByNormalizedPath[cleanUrl]?.let { return it }
                entriesByNormalizedPath["sonolus/$cleanUrl"]?.let { return it }
                val tail = cleanUrl.substringAfterLast('/')
                if (tail.isNotBlank()) {
                    repositoryByHash[tail.lowercase()]?.let { return it }
                }
            }
            return null
        }

        companion object {
            private val CATEGORY_BY_DIR = PackCategory.entries.associateBy { it.dirName }
            private val IGNORED_TOP_LEVEL_FILES = setOf("info", "info.json", "list", "list.json", "item.json")

            fun build(zip: ZipFile): ArchiveIndex {
                val categories = PackCategory.entries.associateWith { linkedMapOf<String, ItemBucket>() }
                val repositoryByHash = linkedMapOf<String, ZipEntry>()
                val entriesByPath = linkedMapOf<String, ZipEntry>()
                val warnings = mutableListOf<String>()

                val enumeration = zip.entries()
                while (enumeration.hasMoreElements()) {
                    val entry = enumeration.nextElement()
                    if (entry.isDirectory) continue

                    val normalized = runCatching {
                        PackStorageManager.normalizeRelativePath(entry.name)
                    }.getOrNull()
                    if (normalized == null) {
                        warnings.add("Skipped unsafe ZIP entry: '${entry.name}'")
                        continue
                    }

                    entriesByPath[normalized] = entry
                    val stripped = normalized.removePrefix("sonolus/")
                    entriesByPath.putIfAbsent(stripped, entry)

                    val parts = stripped.split('/')
                    if (parts.size < 2) continue

                    if (parts[0] == "repository") {
                        val hash = parts.last().substringBefore('.').lowercase()
                        if (hash.isNotBlank()) {
                            repositoryByHash[hash] = entry
                        }
                        continue
                    }

                    val category = CATEGORY_BY_DIR[parts[0]] ?: continue

                    if (parts.size == 2) {
                        val itemFile = parts[1]
                        if (itemFile.lowercase() in IGNORED_TOP_LEVEL_FILES) continue
                        val itemKey = itemFile.substringBeforeLast('.')
                        val bucket = categories.getValue(category).getOrPut(itemKey) { ItemBucket() }
                        bucket.itemEntry = entry
                    } else {
                        val itemKey = parts[1]
                        val fileName = parts.drop(2).joinToString("/")
                        val bucket = categories.getValue(category).getOrPut(itemKey) { ItemBucket() }
                        val lowerFileName = fileName.lowercase()
                        if (lowerFileName == "item.json" || lowerFileName == "item") {
                            bucket.itemEntry = entry
                        } else if (!fileName.contains('/')) {
                            val base = lowerFileName.substringBeforeLast('.')
                            bucket.filesByBaseName[base] = entry
                        }
                    }
                }

                return ArchiveIndex(
                    categories = categories,
                    repositoryByHash = repositoryByHash,
                    entriesByNormalizedPath = entriesByPath,
                    warnings = warnings,
                )
            }
        }
    }
}
