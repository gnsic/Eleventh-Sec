package com.gnsic.eleventhsec.gl

import android.opengl.GLES11Ext
import android.opengl.GLES30

/** Klibin GPU'daki resmi. */
class GlImage(
    val texture: Int,
    /** Video çözücüden gelen (OES) doku. */
    val external: Boolean,
    /** Ölçek 1 iken proje pikseli boyut. */
    val width: Float,
    val height: Float,
    /** Dokunun yatay çözünürlüğü; küçültme süzgecine karar vermek için. */
    val texels: Float,
    /** Sol altı (0, 0) olan resim konumunu doku konumuna çeviren 4×4 matris. */
    val sample: FloatArray,
)

internal object Gl {
    /** Bitmap'in ilk satırı dokunun altına gelir; resmi yeniden düzeltir. */
    val FLIPPED = floatArrayOf(1f, 0f, 0f, 0f, 0f, -1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 1f)
    val IDENTITY = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)

    fun texture(target: Int = GLES30.GL_TEXTURE_2D, minFilter: Int = GLES30.GL_LINEAR): Int {
        val id = IntArray(1)
        GLES30.glGenTextures(1, id, 0)
        GLES30.glBindTexture(target, id[0])
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_MIN_FILTER, minFilter)
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        return id[0]
    }

    fun externalTexture(): Int = texture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES)

    fun deleteTexture(id: Int) = GLES30.glDeleteTextures(1, intArrayOf(id), 0)

    fun program(vertex: String, fragment: String): Int {
        val program = GLES30.glCreateProgram()
        for ((type, source) in listOf(GLES30.GL_VERTEX_SHADER to vertex, GLES30.GL_FRAGMENT_SHADER to fragment)) {
            val shader = GLES30.glCreateShader(type)
            GLES30.glShaderSource(shader, source)
            GLES30.glCompileShader(shader)
            val status = IntArray(1)
            GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
            if (status[0] == 0) throw GlException("shader: ${GLES30.glGetShaderInfoLog(shader)}")
            GLES30.glAttachShader(program, shader)
            GLES30.glDeleteShader(shader)
        }
        GLES30.glBindAttribLocation(program, CORNER, "aCorner")
        GLES30.glLinkProgram(program)
        val status = IntArray(1)
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) throw GlException("program: ${GLES30.glGetProgramInfoLog(program)}")
        return program
    }

    fun check(where: String) {
        val error = GLES30.glGetError()
        if (error != GLES30.GL_NO_ERROR) throw GlException("$where: 0x${Integer.toHexString(error)}")
    }

    /** Birim karenin köşelerini taşıyan öznitelik. */
    const val CORNER = 0
}

/** Dokuya çizim yüzeyi. */
class RenderTarget(val width: Int, val height: Int) : AutoCloseable {
    val texture = Gl.texture()
    val framebuffer: Int

    init {
        GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, 1, GLES30.GL_RGBA8, width, height)
        val id = IntArray(1)
        GLES30.glGenFramebuffers(1, id, 0)
        framebuffer = id[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, framebuffer)
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, texture, 0,
        )
        val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        if (status != GLES30.GL_FRAMEBUFFER_COMPLETE) throw GlException("framebuffer: 0x${Integer.toHexString(status)}")
    }

    override fun close() {
        GLES30.glDeleteFramebuffers(1, intArrayOf(framebuffer), 0)
        Gl.deleteTexture(texture)
    }
}
