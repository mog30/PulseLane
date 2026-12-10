package com.mog30.pulselane.data.storage

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PackStorageManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun writesAndOverwritesFilesAtomicallyWithExpectedSha256() {
        val manager = PackStorageManager(tempFolder.root)
        val initialBytes = """{"bgmOffset":0.0,"entities":[]}""".toByteArray()

        val first = manager.writeBytesAtomically(
            category = PackCategory.LEVELS,
            packId = "level-001",
            relativeFileName = "data.json",
            bytes = initialBytes,
        )

        assertEquals("packs/levels/level-001/data.json", first.relativePath)
        assertEquals(initialBytes.size.toLong(), first.sizeBytes)
        assertEquals(PackStorageManager.computeSha256(initialBytes), first.sha256)

        val resolved = manager.resolveRelativePath(first.relativePath)
        assertTrue(resolved.isFile)
        assertArrayEquals(initialBytes, resolved.readBytes())
        assertEquals(first.sha256, PackStorageManager.computeSha256(resolved))

        val updatedBytes = """{"bgmOffset":0.15,"entities":[]}""".toByteArray()
        val second = manager.writeBytesAtomically(
            category = PackCategory.LEVELS,
            packId = "level-001",
            relativeFileName = "data.json",
            bytes = updatedBytes,
        )

        assertEquals(first.relativePath, second.relativePath)
        assertArrayEquals(updatedBytes, resolved.readBytes())
        assertEquals(PackStorageManager.computeSha256(updatedBytes), second.sha256)
    }

    @Test
    fun supportsNestedFilesSizeCalculationAndDeletion() {
        val manager = PackStorageManager(tempFolder.root)
        val clipA = ByteArray(128) { 0x11 }
        val clipB = ByteArray(256) { 0x22 }

        val storedA = manager.writeBytesAtomically(
            category = PackCategory.EFFECTS,
            packId = "sfx_8bit",
            relativeFileName = "audio/perfect.mp3",
            bytes = clipA,
        )
        val storedB = manager.writeBytesAtomically(
            category = PackCategory.EFFECTS,
            packId = "sfx_8bit",
            relativeFileName = "audio/great.mp3",
            bytes = clipB,
        )

        assertEquals("packs/effects/sfx_8bit/audio/perfect.mp3", storedA.relativePath)
        assertEquals("packs/effects/sfx_8bit/audio/great.mp3", storedB.relativePath)
        assertTrue(manager.packExists(PackCategory.EFFECTS, "sfx_8bit"))
        assertEquals(384L, manager.calculatePackSizeBytes(PackCategory.EFFECTS, "sfx_8bit"))

        assertTrue(manager.deletePack(PackCategory.EFFECTS, "sfx_8bit"))
        assertFalse(manager.packExists(PackCategory.EFFECTS, "sfx_8bit"))
        assertEquals(0L, manager.calculatePackSizeBytes(PackCategory.EFFECTS, "sfx_8bit"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsTraversalInPackId() {
        val manager = PackStorageManager(tempFolder.root)
        manager.resolvePackDir(PackCategory.SKINS, "../escape")
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsTraversalInRelativeFileName() {
        val manager = PackStorageManager(tempFolder.root)
        manager.writeBytesAtomically(
            category = PackCategory.SKINS,
            packId = "pixel",
            relativeFileName = "nested/../../evil.png",
            bytes = byteArrayOf(1, 2, 3),
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsTraversalInResolveRelativePath() {
        val manager = PackStorageManager(tempFolder.root)
        manager.resolveRelativePath("packs/levels/../../outside.txt")
    }
}
