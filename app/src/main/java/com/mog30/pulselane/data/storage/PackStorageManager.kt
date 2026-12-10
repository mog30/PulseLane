package com.mog30.pulselane.data.storage

import android.content.Context
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID

enum class PackCategory(val dirName: String) {
    LEVELS("levels"),
    SKINS("skins"),
    EFFECTS("effects"),
    PARTICLES("particles"),
    BACKGROUNDS("backgrounds"),
}

data class StoredFileInfo(
    val relativePath: String,
    val sha256: String,
    val sizeBytes: Long,
)

/**
 * Manages unpacked Sonolus / PulseLane resource packs under [rootDir] (normally `context.filesDir`).
 * All persisted paths returned by this manager are relative to [rootDir] using forward slashes,
 * and every path resolution enforces canonical directory containment against path traversal.
 */
class PackStorageManager(private val rootDir: File) {

    private val packsRootDir: File
        get() = File(rootDir, PACKS_ROOT_DIR_NAME)

    fun resolvePackDir(category: PackCategory, packId: String): File {
        val safeId = sanitizeSegment(packId)
        val dir = File(File(packsRootDir, category.dirName), safeId)
        ensureWithinRoot(dir)
        return dir
    }

    fun resolveRelativePath(relativePath: String): File {
        val normalized = normalizeRelativePath(relativePath)
        val target = File(rootDir, normalized)
        ensureWithinRoot(target)
        return target
    }

    fun writeBytesAtomically(
        category: PackCategory,
        packId: String,
        relativeFileName: String,
        bytes: ByteArray,
    ): StoredFileInfo = writeStreamAtomically(
        category = category,
        packId = packId,
        relativeFileName = relativeFileName,
        input = ByteArrayInputStream(bytes),
    )

    fun writeStreamAtomically(
        category: PackCategory,
        packId: String,
        relativeFileName: String,
        input: InputStream,
    ): StoredFileInfo {
        val packDir = resolvePackDir(category, packId)
        val cleanRelativeName = normalizeRelativePath(relativeFileName)
        val targetFile = File(packDir, cleanRelativeName)
        ensureWithinDirectory(targetFile, packDir)

        val parentDir = targetFile.parentFile
            ?: throw IllegalStateException("Target file has no parent directory: $targetFile")
        if (!parentDir.exists() && !parentDir.mkdirs()) {
            throw IllegalStateException("Failed to create directory: $parentDir")
        }

        val tempFile = File(parentDir, ".${targetFile.name}.${UUID.randomUUID()}.tmp")
        val digest = MessageDigest.getInstance("SHA-256")
        var totalBytes = 0L

        try {
            tempFile.outputStream().buffered().use { output ->
                val buffer = ByteArray(IO_BUFFER_SIZE)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                    output.write(buffer, 0, read)
                    totalBytes += read
                }
                output.flush()
            }
            moveReplacing(tempFile, targetFile)
        } catch (t: Throwable) {
            tempFile.delete()
            throw t
        }

        return StoredFileInfo(
            relativePath = toRootRelativePath(targetFile),
            sha256 = digest.digest().toHexString(),
            sizeBytes = totalBytes,
        )
    }

    fun packExists(category: PackCategory, packId: String): Boolean {
        val dir = resolvePackDir(category, packId)
        return dir.exists() && dir.isDirectory
    }

    fun deletePack(category: PackCategory, packId: String): Boolean {
        val dir = resolvePackDir(category, packId)
        if (!dir.exists()) return false
        return dir.deleteRecursively()
    }

    fun calculatePackSizeBytes(category: PackCategory, packId: String): Long {
        val dir = resolvePackDir(category, packId)
        if (!dir.exists()) return 0L
        return dir.walkTopDown()
            .filter { it.isFile }
            .sumOf { it.length() }
    }

    fun toRootRelativePath(file: File): String {
        val canonicalRoot = rootDir.canonicalFile
        val canonicalTarget = file.canonicalFile
        ensureWithinDirectory(canonicalTarget, canonicalRoot)
        return canonicalTarget.relativeTo(canonicalRoot).path.replace(File.separatorChar, '/')
    }

    private fun ensureWithinRoot(target: File) {
        ensureWithinDirectory(target, rootDir)
    }

    private fun ensureWithinDirectory(target: File, baseDir: File) {
        val canonicalBase = baseDir.canonicalFile
        val canonicalTarget = target.canonicalFile
        val basePath = canonicalBase.path
        val targetPath = canonicalTarget.path
        val isSameOrChild = targetPath == basePath || targetPath.startsWith("$basePath${File.separator}")
        if (!isSameOrChild) {
            throw SecurityException("Path escapes storage root: $targetPath")
        }
    }

    private fun moveReplacing(source: File, destination: File) {
        try {
            Files.move(
                source.toPath(),
                destination.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(
                source.toPath(),
                destination.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
        }
    }

    companion object {
        const val PACKS_ROOT_DIR_NAME = "packs"
        private const val IO_BUFFER_SIZE = 16 * 1024
        private val SAFE_ID_REGEX = Regex("[^A-Za-z0-9._-]")

        fun fromContext(context: Context): PackStorageManager =
            PackStorageManager(context.applicationContext.filesDir)

        fun sanitizeSegment(raw: String): String {
            val trimmed = raw.trim()
            require(trimmed.isNotEmpty()) { "Pack identifier must not be blank" }
            require(trimmed != "." && trimmed != ".." && !trimmed.contains("..")) {
                "Invalid pack identifier: $raw"
            }
            val cleaned = SAFE_ID_REGEX.replace(trimmed, "_")
            require(cleaned.isNotEmpty() && cleaned != "." && cleaned != "..") {
                "Invalid pack identifier after sanitization: $raw"
            }
            return cleaned
        }

        fun normalizeRelativePath(rawPath: String): String {
            val replaced = rawPath.replace('\\', '/').trim().trimStart('/')
            require(replaced.isNotEmpty()) { "Relative path must not be blank" }
            val segments = replaced.split('/').filter { it.isNotEmpty() }
            require(segments.isNotEmpty()) { "Relative path contains no segments: $rawPath" }
            for (segment in segments) {
                require(segment != "." && segment != "..") {
                    "Relative path traversal is not allowed: $rawPath"
                }
            }
            return segments.joinToString("/")
        }

        fun computeSha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()

        fun computeSha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { input ->
                val buffer = ByteArray(IO_BUFFER_SIZE)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().toHexString()
        }

        private fun ByteArray.toHexString(): String {
            val chars = CharArray(size * 2)
            for (i in indices) {
                val v = this[i].toInt() and 0xFF
                chars[i * 2] = HEX_CHARS[v ushr 4]
                chars[i * 2 + 1] = HEX_CHARS[v and 0x0F]
            }
            return String(chars)
        }

        private val HEX_CHARS = "0123456789abcdef".toCharArray()
    }
}
