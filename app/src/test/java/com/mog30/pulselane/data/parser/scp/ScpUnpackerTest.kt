package com.mog30.pulselane.data.parser.scp

import com.mog30.pulselane.core.model.sonolus.BackgroundFit
import com.mog30.pulselane.data.storage.PackStorageManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ScpUnpackerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun unpacksFolderLayoutScpWithAllCategoriesGzipAndAudioZip() {
        val storage = PackStorageManager(tempFolder.root)
        val unpacker = ScpUnpacker(storage, tempFolder.root)

        val audioZipBytes = buildZipBytes(
            mapOf(
                "perfect.mp3" to byteArrayOf(0x49, 0x44, 0x33, 0x01),
                "hold.mp3" to byteArrayOf(0x49, 0x44, 0x33, 0x02),
                "../evil.mp3" to byteArrayOf(0x00),
            ),
        )

        val scpBytes = buildZipBytes(
            mapOf(
                "levels/demo-song/item.json" to """
                    {
                      "name": "demo-song",
                      "version": 1,
                      "rating": 29,
                      "title": {"en": "Demo Track"},
                      "artists": {"en": "Pulse Artist"},
                      "author": {"en": "Charter"},
                      "tags": [{"title": {"en": "Master"}}],
                      "useSkin": {"useDefault": false, "item": "pixel-skin"}
                    }
                """.trimIndent().toByteArray(),
                "levels/demo-song/data" to gzip(
                    """{"bgmOffset": 0.12, "entities": [{"archetype": "Initialization", "data": []}]}""",
                ),
                "levels/demo-song/bgm.mp3" to byteArrayOf(0x01, 0x02, 0x03),
                "levels/demo-song/cover.png" to byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47),

                "skins/pixel-skin/item.json" to """{"title":{"en":"Pixel Skin"},"author":{"en":"Burrito"}}""".toByteArray(),
                "skins/pixel-skin/data.json" to """{"width":128,"height":128,"interpolation":false,"sprites":[]}""".toByteArray(),
                "skins/pixel-skin/texture.png" to byteArrayOf(1, 2, 3, 4),

                "effects/8bit/item.json" to """{"title":{"en":"8 Bit"}}""".toByteArray(),
                "effects/8bit/data.json" to """{"clips":[{"name":"#PERFECT","filename":"perfect.mp3"},{"name":"#HOLD","filename":"hold.mp3"}]}""".toByteArray(),
                "effects/8bit/audio.zip" to audioZipBytes,

                "particles/pixel/item.json" to """{"title":{"en":"Pixel Particles"}}""".toByteArray(),
                "particles/pixel/data" to gzip("""{"width":512,"height":512,"interpolation":false,"sprites":[],"effects":[]}"""),
                "particles/pixel/texture.png" to byteArrayOf(5, 6, 7),

                "backgrounds/vanilla/item.json" to """{"title":{"en":"Vanilla"}}""".toByteArray(),
                "backgrounds/vanilla/data.json" to """{"aspectRatio":1.0,"fit":"cover","color":"#112233"}""".toByteArray(),
                "backgrounds/vanilla/configuration.json" to """{"blur":0.1,"mask":"#40000000"}""".toByteArray(),
                "backgrounds/vanilla/image.png" to byteArrayOf(9, 8, 7),

                "../../outside.txt" to "blocked".toByteArray(),
            ),
        )

        val result = unpacker.unpack(ByteArrayInputStream(scpBytes))

        assertEquals(1, result.levels.size)
        assertEquals(1, result.skins.size)
        assertEquals(1, result.effects.size)
        assertEquals(1, result.particles.size)
        assertEquals(1, result.backgrounds.size)
        assertEquals(5, result.totalImportedCount)

        val level = result.levels[0]
        assertEquals("demo-song", level.packId)
        assertEquals(29, level.item.rating)
        assertEquals(0.12, level.data.bgmOffset, 1e-6)
        assertEquals("pixel-skin", level.item.useSkin.resolveItemName())
        assertTrue(storage.resolveRelativePath(level.dataPath).isFile)
        assertTrue(storage.resolveRelativePath(level.bgmPath).isFile)
        assertNotNull(level.coverPath)

        val effect = result.effects[0]
        assertEquals(listOf("hold.mp3", "perfect.mp3"), effect.extractedClips)
        assertTrue(File(storage.resolveRelativePath(effect.audioDirPath), "perfect.mp3").isFile)
        assertTrue(File(storage.resolveRelativePath(effect.audioDirPath), "hold.mp3").isFile)

        val bg = result.backgrounds[0]
        assertEquals(BackgroundFit.COVER, bg.data.fit)
        assertNotNull(bg.configuration)
        assertEquals(0.1, bg.configuration!!.blur, 1e-6)

        // Zip Slip entries were rejected and recorded as warnings
        assertTrue(result.warnings.any { it.contains("outside.txt") })
        assertTrue(result.warnings.any { it.contains("evil.mp3") })
        assertFalse(File(tempFolder.root.parentFile, "outside.txt").exists())
    }

    @Test
    fun unpacksStaticRepositoryLayoutWithSrlHashReferences() {
        val storage = PackStorageManager(tempFolder.root)
        val unpacker = ScpUnpacker(storage, tempFolder.root)

        val dataHash = "1111111111111111111111111111111111111111"
        val bgmHash = "2222222222222222222222222222222222222222"

        val scpBytes = buildZipBytes(
            mapOf(
                "sonolus/levels/repo-level" to """
                    {
                      "item": {
                        "name": "repo-level",
                        "version": 1,
                        "rating": 32,
                        "title": "Repo Track",
                        "data": {"hash": "$dataHash", "url": "/sonolus/repository/$dataHash"},
                        "bgm": {"hash": "$bgmHash", "url": "/sonolus/repository/$bgmHash"}
                      }
                    }
                """.trimIndent().toByteArray(),
                "sonolus/repository/$dataHash" to gzip(
                    """{"bgmOffset": -0.05, "entities": []}""",
                ),
                "sonolus/repository/$bgmHash" to byteArrayOf(0x49, 0x44, 0x33),
            ),
        )

        val result = unpacker.unpack(ByteArrayInputStream(scpBytes))
        assertEquals(1, result.levels.size)
        val level = result.levels[0]
        assertEquals("Repo Track", level.item.title.resolve())
        assertEquals(-0.05, level.data.bgmOffset, 1e-6)
        assertTrue(storage.resolveRelativePath(level.dataPath).isFile)
        assertTrue(storage.resolveRelativePath(level.bgmPath).isFile)
    }

    private fun gzip(text: String): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(text.toByteArray(StandardCharsets.UTF_8)) }
        return out.toByteArray()
    }

    private fun buildZipBytes(entries: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, data) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }
}
