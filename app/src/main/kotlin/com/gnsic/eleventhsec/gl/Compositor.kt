package com.gnsic.eleventhsec.gl

import android.content.Context
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.util.Log
import com.gnsic.eleventhsec.R
import com.gnsic.eleventhsec.core.model.TextContent
import com.gnsic.eleventhsec.core.model.TransitionType
import com.gnsic.eleventhsec.core.plan.ClipPlan
import com.gnsic.eleventhsec.core.plan.LayerPlan
import com.gnsic.eleventhsec.core.plan.Size
import com.gnsic.eleventhsec.core.plan.TransitionPlan
import com.gnsic.eleventhsec.core.plan.placement
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.EnumMap

/**
 * Çizim listesini GPU'da birleştirir. Önizleme ve dışa aktarma aynı sınıfı, yalnızca farklı çıktı
 * boyutuyla kullanır. Renkler alfa ile önceden çarpılmıştır. GL iş parçacığı dışında kullanılamaz.
 */
class Compositor(private val context: Context) : AutoCloseable {
    private val corners: Int
    private val flat = QuadProgram(external = false)
    private var video: QuadProgram? = null
    private val transitions = EnumMap<TransitionType, TransitionProgram>(TransitionType::class.java)
    private val transitionSource: Map<String, String> by lazy(LazyThreadSafetyMode.NONE) { readTransitions(context) }

    /** Geçişlerin iki yanı için ara yüzeyler; çizimdeki sıraya göre kullanılır. */
    private val sides = ArrayList<RenderTarget>()
    private val matrix = FloatArray(9)

    init {
        val id = IntArray(1)
        GLES30.glGenBuffers(1, id, 0)
        corners = id[0]
        val data = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer()
        data.put(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)).position(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, corners)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, 32, data, GLES30.GL_STATIC_DRAW)
    }

    /**
     * Alttan üste sıralı [plan] listesini [framebuffer] yüzeyine çizer. [canvasWidth]×[canvasHeight]
     * projenin, [width]×[height] çıktının boyutudur. Resmi bulunamayan klip atlanır.
     */
    fun draw(
        plan: List<LayerPlan>,
        canvasWidth: Int,
        canvasHeight: Int,
        framebuffer: Int,
        width: Int,
        height: Int,
        image: (ClipPlan) -> GlImage?,
    ) {
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, corners)
        GLES30.glEnableVertexAttribArray(Gl.CORNER)
        GLES30.glVertexAttribPointer(Gl.CORNER, 2, GLES30.GL_FLOAT, false, 0, 0)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_DITHER)
        GLES30.glViewport(0, 0, width, height)

        fun quad(clip: ClipPlan) {
            val picture = image(clip) ?: return
            val place = clip.placement(Size(picture.width, picture.height))
            place.toClipSpace(canvasWidth, canvasHeight, matrix)
            val scale = width.toFloat() / canvasWidth
            val program = if (picture.external) video ?: QuadProgram(external = true).also { video = it } else flat
            program.draw(picture, matrix, place.width * scale, place.height * scale, clip.opacity)
        }

        // Ara yüzeyler asıl yüzeyden önce çizilir; mobil GPU'da yüzey değiştirip geri dönmek pahalıdır.
        var used = 0
        for (layer in plan) if (layer is TransitionPlan) {
            for (side in arrayOf(layer.from, layer.to)) {
                begin(side(used++, width, height).framebuffer, 0f)
                quad(side)
            }
        }
        begin(framebuffer, 1f)
        used = 0
        for (layer in plan) when (layer) {
            is ClipPlan -> quad(layer)
            is TransitionPlan -> {
                program(layer.type).draw(sides[used].texture, sides[used + 1].texture, layer.progress, width, height)
                used += 2
            }
        }
        Gl.check("draw")
    }

    /** Geçişin shader'ını önceden derler; oynatma sırasında takılma olmasın. */
    fun prepare(type: TransitionType) {
        program(type)
    }

    /** Tek resmi, kenarlarına tam oturtarak [target] yüzeyine kopyalar. */
    fun copy(picture: GlImage, target: RenderTarget) {
        val whole = ClipPlan(0, COPY, 0, 0f, 0f, 1f, 0f, 1f)
        val fitted = GlImage(
            picture.texture, picture.external, target.width.toFloat(), target.height.toFloat(), picture.texels, picture.sample,
        )
        draw(listOf(whole), target.width, target.height, target.framebuffer, target.width, target.height) { fitted }
    }

    /** [source] yüzeyini saat yönünün tersine çeyrek döndürüp en/boyu değişmiş [framebuffer] yüzeyine çizer. */
    fun copyTurned(source: RenderTarget, framebuffer: Int) {
        val turned = ClipPlan(0, COPY, 0, 0f, 0f, 1f, -90f, 1f)
        val picture = GlImage(
            source.texture, false, source.width.toFloat(), source.height.toFloat(), source.width.toFloat(), Gl.IDENTITY,
        )
        draw(listOf(turned), source.height, source.width, framebuffer, source.height, source.width) { picture }
    }

    private fun begin(framebuffer: Int, alpha: Float) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, framebuffer)
        GLES30.glClearColor(0f, 0f, 0f, alpha)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
    }

    private fun side(index: Int, width: Int, height: Int): RenderTarget {
        if (index < sides.size && (sides[index].width != width || sides[index].height != height)) {
            sides.forEach(RenderTarget::close)
            sides.clear()
        }
        while (sides.size <= index) sides += RenderTarget(width, height)
        return sides[index]
    }

    /** Aygıtın sürücüsü bir efekti derleyemezse düzenleme kullanılabilir kalsın diye çapraz geçişe düşülür. */
    private fun program(type: TransitionType): TransitionProgram = transitions.getOrPut(type) {
        try {
            TransitionProgram(transitionSource, type.name)
        } catch (e: GlException) {
            Log.e("Compositor", "$type derlenemedi", e)
            TransitionProgram(transitionSource, TransitionType.CROSSFADE.name)
        }
    }

    override fun close() {
        sides.forEach(RenderTarget::close)
        sides.clear()
        flat.close()
        video?.close()
        transitions.values.forEach(TransitionProgram::close)
        transitions.clear()
        GLES30.glDeleteBuffers(1, intArrayOf(corners), 0)
    }

    private companion object {
        val COPY = TextContent("")

        fun readTransitions(context: Context): Map<String, String> {
            val text = context.resources.openRawResource(R.raw.transitions).use { it.readBytes().decodeToString() }
            return text.split("//! ").drop(1).associate { part ->
                part.substringBefore('\n').trim() to part.substringAfter('\n')
            }
        }
    }
}

/** Dönmüş, ölçeklenmiş tek resim; kenarları bir piksel içinde yumuşatılır. */
private class QuadProgram(private val external: Boolean) : AutoCloseable {
    private val target = if (external) GLES11Ext.GL_TEXTURE_EXTERNAL_OES else GLES30.GL_TEXTURE_2D
    private val id = Gl.program(
        VERTEX,
        (if (external) "#extension GL_OES_EGL_image_external : require\n#define SAMPLER samplerExternalOES\n"
        else "#define SAMPLER sampler2D\n") + FRAGMENT,
    )
    private val place = GLES30.glGetUniformLocation(id, "uPlace")
    private val size = GLES30.glGetUniformLocation(id, "uSize")
    private val sample = GLES30.glGetUniformLocation(id, "uSample")
    private val opacity = GLES30.glGetUniformLocation(id, "uOpacity")
    private val shrink = GLES30.glGetUniformLocation(id, "uShrink")

    fun draw(picture: GlImage, matrix: FloatArray, pxWidth: Float, pxHeight: Float, alpha: Float) {
        GLES30.glUseProgram(id)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(target, picture.texture)
        GLES30.glUniformMatrix3fv(place, 1, false, matrix, 0)
        GLES30.glUniformMatrix4fv(sample, 1, false, picture.sample, 0)
        GLES30.glUniform2f(size, maxOf(pxWidth, 1f), maxOf(pxHeight, 1f))
        GLES30.glUniform1f(opacity, alpha)
        // OES dokuda mipmap yok; belirgin küçültmede dört örnek alınır.
        GLES30.glUniform1f(shrink, if (external && picture.texels > pxWidth * 1.4f) 1f else 0f)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
    }

    override fun close() = GLES30.glDeleteProgram(id)

    // ESSL 1.00: OES dokunun ESSL 3.00 uzantısı her ES 3 aygıtta bulunmaz.
    private companion object {
        const val VERTEX = """
            attribute vec2 aCorner;
            uniform mat3 uPlace;
            uniform vec2 uSize;
            varying highp vec2 vAt;
            void main() {
                vAt = aCorner + (aCorner * 2.0 - 1.0) / uSize;
                gl_Position = vec4((uPlace * vec3(vAt, 1.0)).xy, 0.0, 1.0);
            }"""

        const val FRAGMENT = """
            precision highp float;
            uniform SAMPLER uImage;
            uniform mat4 uSample;
            uniform highp vec2 uSize;
            uniform float uOpacity;
            uniform float uShrink;
            varying highp vec2 vAt;
            vec4 at(vec2 p) { return texture2D(uImage, (uSample * vec4(clamp(p, 0.0, 1.0), 0.0, 1.0)).xy); }
            void main() {
                vec4 color;
                if (uShrink > 0.5) {
                    vec2 d = 0.25 / uSize;
                    color = 0.25 * (at(vAt + d) + at(vAt - d) + at(vAt + vec2(d.x, -d.y)) + at(vAt + vec2(-d.x, d.y)));
                } else {
                    color = at(vAt);
                }
                vec2 edge = clamp(min(vAt, 1.0 - vAt) * uSize + 0.5, 0.0, 1.0);
                gl_FragColor = color * (uOpacity * edge.x * edge.y);
            }"""
    }
}

private class TransitionProgram(source: Map<String, String>, name: String) : AutoCloseable {
    private val id = Gl.program(VERTEX, source.getValue("COMMON") + source.getValue(name) + source.getValue("MAIN"))
    private val progress = GLES30.glGetUniformLocation(id, "uProgress")
    private val size = GLES30.glGetUniformLocation(id, "uSize")

    init {
        GLES30.glUseProgram(id)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(id, "uFrom"), 0)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(id, "uTo"), 1)
    }

    fun draw(from: Int, to: Int, p: Float, width: Int, height: Int) {
        GLES30.glUseProgram(id)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, to)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, from)
        GLES30.glUniform1f(progress, p)
        GLES30.glUniform2f(size, width.toFloat(), height.toFloat())
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
    }

    override fun close() = GLES30.glDeleteProgram(id)

    private companion object {
        const val VERTEX = """#version 300 es
            in vec2 aCorner;
            out vec2 vUv;
            void main() {
                vUv = aCorner;
                gl_Position = vec4(aCorner * 2.0 - 1.0, 0.0, 1.0);
            }"""
    }
}
