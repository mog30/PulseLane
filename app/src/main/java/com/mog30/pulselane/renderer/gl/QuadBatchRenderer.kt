package com.mog30.pulselane.renderer.gl

import android.opengl.GLES30
import com.mog30.pulselane.engine.layout.MutableQuad
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer

/**
 * Pure-JVM Zero-GC vertex buffer writer for textured and solid-colored quads.
 * Vertex layout (8 floats = 32 bytes): `[x, y, u, v, r, g, b, a]`.
 * Quad vertex order: `0 = bl`, `1 = br`, `2 = tl`, `3 = tr` -> indices `[0, 1, 2, 2, 1, 3]`.
 *
 * Negative `u` (`-1f`) acts as a Zero-GC sentinel telling the fragment shader to bypass
 * texture sampling and emit pure vertex color, allowing textured sprites and solid fallback
 * quads to share a single draw call batch without state switches.
 */
class QuadVertexWriter(
    val maxQuads: Int = DEFAULT_MAX_QUADS,
) {
    init {
        require(maxQuads in 1..MAX_INDEXABLE_QUADS) {
            "maxQuads ($maxQuads) must be in 1..$MAX_INDEXABLE_QUADS for 16-bit indices"
        }
    }

    val vertexData: FloatArray = FloatArray(maxQuads * VERTS_PER_QUAD * FLOATS_PER_VERTEX)
    val vertexBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(vertexData.size * Float.SIZE_BYTES)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()

    var quadCount: Int = 0
        private set

    fun clear() {
        quadCount = 0
    }

    fun pushQuad(
        quad: MutableQuad,
        u0: Float,
        v0: Float,
        u1: Float,
        v1: Float,
        r: Float = 1f,
        g: Float = 1f,
        b: Float = 1f,
        a: Float = 1f,
    ) {
        pushQuadUv(
            quad = quad,
            uBl = u0, vBl = v1,
            uBr = u1, vBr = v1,
            uTl = u0, vTl = v0,
            uTr = u1, vTr = v0,
            r = r, g = g, b = b, a = a,
        )
    }

    fun pushQuadUv(
        quad: MutableQuad,
        uBl: Float,
        vBl: Float,
        uBr: Float,
        vBr: Float,
        uTl: Float,
        vTl: Float,
        uTr: Float,
        vTr: Float,
        r: Float = 1f,
        g: Float = 1f,
        b: Float = 1f,
        a: Float = 1f,
    ) {
        if (quadCount >= maxQuads) return
        var idx = quadCount * FLOATS_PER_QUAD

        // bl
        vertexData[idx++] = quad.bl.x.toFloat()
        vertexData[idx++] = quad.bl.y.toFloat()
        vertexData[idx++] = uBl
        vertexData[idx++] = vBl
        vertexData[idx++] = r
        vertexData[idx++] = g
        vertexData[idx++] = b
        vertexData[idx++] = a

        // br
        vertexData[idx++] = quad.br.x.toFloat()
        vertexData[idx++] = quad.br.y.toFloat()
        vertexData[idx++] = uBr
        vertexData[idx++] = vBr
        vertexData[idx++] = r
        vertexData[idx++] = g
        vertexData[idx++] = b
        vertexData[idx++] = a

        // tl
        vertexData[idx++] = quad.tl.x.toFloat()
        vertexData[idx++] = quad.tl.y.toFloat()
        vertexData[idx++] = uTl
        vertexData[idx++] = vTl
        vertexData[idx++] = r
        vertexData[idx++] = g
        vertexData[idx++] = b
        vertexData[idx++] = a

        // tr
        vertexData[idx++] = quad.tr.x.toFloat()
        vertexData[idx++] = quad.tr.y.toFloat()
        vertexData[idx++] = uTr
        vertexData[idx++] = vTr
        vertexData[idx++] = r
        vertexData[idx++] = g
        vertexData[idx++] = b
        vertexData[idx] = a

        quadCount++
    }

    fun pushSolidQuad(
        quad: MutableQuad,
        r: Float,
        g: Float,
        b: Float,
        a: Float,
    ) {
        pushQuadUv(
            quad = quad,
            uBl = SOLID_UV_SENTINEL, vBl = SOLID_UV_SENTINEL,
            uBr = SOLID_UV_SENTINEL, vBr = SOLID_UV_SENTINEL,
            uTl = SOLID_UV_SENTINEL, vTl = SOLID_UV_SENTINEL,
            uTr = SOLID_UV_SENTINEL, vTr = SOLID_UV_SENTINEL,
            r = r, g = g, b = b, a = a,
        )
    }

    fun prepareNativeBuffer(): Int {
        if (quadCount == 0) return 0
        val floatCount = quadCount * FLOATS_PER_QUAD
        vertexBuffer.clear()
        vertexBuffer.put(vertexData, 0, floatCount)
        vertexBuffer.flip()
        return quadCount
    }

    companion object {
        const val DEFAULT_MAX_QUADS: Int = 4096
        const val MAX_INDEXABLE_QUADS: Int = 8191
        const val SOLID_UV_SENTINEL: Float = -1f
        const val VERTS_PER_QUAD: Int = 4
        const val INDICES_PER_QUAD: Int = 6
        const val FLOATS_PER_VERTEX: Int = 8
        const val FLOATS_PER_QUAD: Int = VERTS_PER_QUAD * FLOATS_PER_VERTEX
        const val STRIDE_BYTES: Int = FLOATS_PER_VERTEX * Float.SIZE_BYTES
    }
}

/**
 * Zero-GC OpenGL ES 3.0 batched quad renderer using a single dynamic VBO + static EBO + VAO.
 */
class QuadBatchRenderer(
    val maxQuads: Int = QuadVertexWriter.DEFAULT_MAX_QUADS,
) {
    val writer: QuadVertexWriter = QuadVertexWriter(maxQuads)

    private var vaoId: Int = 0
    private var vboId: Int = 0
    private var eboId: Int = 0
    private var shader: GlShaderProgram? = null
    private var uAspectLoc: Int = -1
    private var uTextureLoc: Int = -1
    private var uUseTextureLoc: Int = -1

    fun initGl() {
        val prog = GlShaderProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        shader = prog
        uAspectLoc = prog.getUniformLocation("uAspectRatio")
        uTextureLoc = prog.getUniformLocation("uTexture")
        uUseTextureLoc = prog.getUniformLocation("uUseTexture")

        val vaos = IntArray(1)
        val vbos = IntArray(1)
        val ebos = IntArray(1)
        GLES30.glGenVertexArrays(1, vaos, 0)
        GLES30.glGenBuffers(1, vbos, 0)
        GLES30.glGenBuffers(1, ebos, 0)
        vaoId = vaos[0]
        vboId = vbos[0]
        eboId = ebos[0]

        val indices = ShortArray(maxQuads * QuadVertexWriter.INDICES_PER_QUAD)
        for (q in 0 until maxQuads) {
            val vBase = q * 4
            val iBase = q * 6
            indices[iBase] = vBase.toShort()
            indices[iBase + 1] = (vBase + 1).toShort()
            indices[iBase + 2] = (vBase + 2).toShort()
            indices[iBase + 3] = (vBase + 2).toShort()
            indices[iBase + 4] = (vBase + 1).toShort()
            indices[iBase + 5] = (vBase + 3).toShort()
        }
        val indexBuffer: ShortBuffer = ByteBuffer
            .allocateDirect(indices.size * Short.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
            .asShortBuffer()
            .apply {
                put(indices)
                flip()
            }

        GLES30.glBindVertexArray(vaoId)

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vboId)
        GLES30.glBufferData(
            GLES30.GL_ARRAY_BUFFER,
            maxQuads * QuadVertexWriter.FLOATS_PER_QUAD * Float.SIZE_BYTES,
            null,
            GLES30.GL_DYNAMIC_DRAW,
        )

        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, eboId)
        GLES30.glBufferData(
            GLES30.GL_ELEMENT_ARRAY_BUFFER,
            indices.size * Short.SIZE_BYTES,
            indexBuffer,
            GLES30.GL_STATIC_DRAW,
        )

        // aPos (vec2)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, QuadVertexWriter.STRIDE_BYTES, 0)
        // aUv (vec2)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, QuadVertexWriter.STRIDE_BYTES, 2 * Float.SIZE_BYTES)
        // aColor (vec4)
        GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribPointer(2, 4, GLES30.GL_FLOAT, false, QuadVertexWriter.STRIDE_BYTES, 4 * Float.SIZE_BYTES)

        GLES30.glBindVertexArray(0)
    }

    fun flush(
        aspectRatio: Float,
        atlas: GlTextureAtlas? = null,
        additive: Boolean = false,
    ) {
        val count = writer.prepareNativeBuffer()
        if (count <= 0) return
        val prog = shader ?: return

        prog.use()
        GLES30.glUniform1f(uAspectLoc, aspectRatio)
        if (atlas != null && atlas.textureId != 0) {
            atlas.bind(0)
            GLES30.glUniform1i(uTextureLoc, 0)
            GLES30.glUniform1i(uUseTextureLoc, 1)
        } else {
            GLES30.glUniform1i(uUseTextureLoc, 0)
        }

        if (additive) {
            GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE)
        } else {
            GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        }

        GLES30.glBindVertexArray(vaoId)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vboId)
        GLES30.glBufferSubData(
            GLES30.GL_ARRAY_BUFFER,
            0,
            count * QuadVertexWriter.FLOATS_PER_QUAD * Float.SIZE_BYTES,
            writer.vertexBuffer,
        )
        GLES30.glDrawElements(
            GLES30.GL_TRIANGLES,
            count * QuadVertexWriter.INDICES_PER_QUAD,
            GLES30.GL_UNSIGNED_SHORT,
            0,
        )
        GLES30.glBindVertexArray(0)
        writer.clear()
    }

    fun release() {
        shader?.release()
        shader = null
        if (vaoId != 0) GLES30.glDeleteVertexArrays(1, intArrayOf(vaoId), 0)
        if (vboId != 0) GLES30.glDeleteBuffers(1, intArrayOf(vboId), 0)
        if (eboId != 0) GLES30.glDeleteBuffers(1, intArrayOf(eboId), 0)
        vaoId = 0
        vboId = 0
        eboId = 0
    }

    companion object {
        private const val VERTEX_SHADER = """#version 300 es
layout(location = 0) in vec2 aPos;
layout(location = 1) in vec2 aUv;
layout(location = 2) in vec4 aColor;

uniform float uAspectRatio;

out vec2 vUv;
out vec4 vColor;

void main() {
    gl_Position = vec4(aPos.x / uAspectRatio, aPos.y, 0.0, 1.0);
    vUv = aUv;
    vColor = aColor;
}
"""

        private const val FRAGMENT_SHADER = """#version 300 es
precision mediump float;

in vec2 vUv;
in vec4 vColor;

uniform sampler2D uTexture;
uniform int uUseTexture;

out vec4 fragColor;

void main() {
    vec4 tex = (uUseTexture != 0 && vUv.x >= 0.0) ? texture(uTexture, vUv) : vec4(1.0);
    fragColor = tex * vColor;
    if (fragColor.a <= 0.001) discard;
}
"""
    }
}
