package com.mog30.pulselane.renderer.gl

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.opengl.GLES30
import android.opengl.GLUtils
import com.mog30.pulselane.core.model.sonolus.ParticleDataJson
import com.mog30.pulselane.core.model.sonolus.SkinDataJson
import java.io.File

/**
 * Pure-JVM UV table for sprite atlases (`u0, v0, u1, v1` per sprite ID),
 * enabling Zero-GC sprite lookup during `onDrawFrame`.
 */
class SpriteAtlasUvTable(
    val width: Int,
    val height: Int,
    private val uvCoords: FloatArray,
    private val nameToId: Map<String, Int>,
) {
    val spriteCount: Int
        get() = uvCoords.size / 4

    fun spriteIdOf(name: String): Int = nameToId[name] ?: NO_SPRITE

    fun u0(spriteId: Int): Float = if (spriteId in 0 until spriteCount) uvCoords[spriteId * 4] else 0f
    fun v0(spriteId: Int): Float = if (spriteId in 0 until spriteCount) uvCoords[spriteId * 4 + 1] else 0f
    fun u1(spriteId: Int): Float = if (spriteId in 0 until spriteCount) uvCoords[spriteId * 4 + 2] else 1f
    fun v1(spriteId: Int): Float = if (spriteId in 0 until spriteCount) uvCoords[spriteId * 4 + 3] else 1f

    companion object {
        const val NO_SPRITE: Int = -1

        fun fromSkinData(skin: SkinDataJson): SpriteAtlasUvTable {
            val w = skin.width.coerceAtLeast(1).toFloat()
            val h = skin.height.coerceAtLeast(1).toFloat()
            val uvs = FloatArray(skin.sprites.size * 4)
            val map = HashMap<String, Int>(skin.sprites.size * 2)
            for (i in skin.sprites.indices) {
                val s = skin.sprites[i]
                map[s.name] = i
                val base = i * 4
                uvs[base] = (s.x / w).toFloat()
                uvs[base + 1] = (s.y / h).toFloat()
                uvs[base + 2] = ((s.x + s.w) / w).toFloat()
                uvs[base + 3] = ((s.y + s.h) / h).toFloat()
            }
            return SpriteAtlasUvTable(skin.width, skin.height, uvs, map)
        }

        fun fromParticleData(particle: ParticleDataJson): SpriteAtlasUvTable {
            val w = particle.width.coerceAtLeast(1).toFloat()
            val h = particle.height.coerceAtLeast(1).toFloat()
            val uvs = FloatArray(particle.sprites.size * 4)
            for (i in particle.sprites.indices) {
                val s = particle.sprites[i]
                val base = i * 4
                uvs[base] = (s.x / w).toFloat()
                uvs[base + 1] = (s.y / h).toFloat()
                uvs[base + 2] = ((s.x + s.w) / w).toFloat()
                uvs[base + 3] = ((s.y + s.h) / h).toFloat()
            }
            return SpriteAtlasUvTable(particle.width, particle.height, uvs, emptyMap())
        }
    }
}

/**
 * OpenGL ES 3.0 texture + [SpriteAtlasUvTable] holder.
 */
class GlTextureAtlas(
    val textureId: Int,
    val uvTable: SpriteAtlasUvTable,
) {
    fun bind(unit: Int = 0) {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textureId)
    }

    fun release() {
        if (textureId != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(textureId), 0)
        }
    }

    companion object {
        fun loadFromFile(
            file: File,
            uvTable: SpriteAtlasUvTable,
            interpolation: Boolean = true,
        ): GlTextureAtlas {
            val bitmap = BitmapFactory.decodeFile(file.absolutePath)
                ?: error("Failed to decode texture bitmap: ${file.absolutePath}")
            return try {
                loadFromBitmap(bitmap, uvTable, interpolation)
            } finally {
                bitmap.recycle()
            }
        }

        fun loadFromBitmap(
            bitmap: Bitmap,
            uvTable: SpriteAtlasUvTable,
            interpolation: Boolean = true,
        ): GlTextureAtlas {
            val texIds = IntArray(1)
            GLES30.glGenTextures(1, texIds, 0)
            val texId = texIds[0]
            if (texId == 0) error("glGenTextures failed")

            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
            val filter = if (interpolation) GLES30.GL_LINEAR else GLES30.GL_NEAREST
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, filter)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, filter)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
            GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
            return GlTextureAtlas(texId, uvTable)
        }
    }
}
