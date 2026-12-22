package com.gnsic.eleventhsec.gl

import android.graphics.Bitmap
import android.graphics.Color
import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import org.junit.Assert.assertTrue

/**
 * Testler için ekran dışı GL yüzeyi. Piksel (0, 0) sol üsttür. [newContext] false ise o an etkin
 * olan bağlamı kullanır.
 */
class Offscreen(val width: Int, val height: Int, newContext: Boolean = true) : AutoCloseable {
    private val egl = if (newContext) EglCore().also { it.makeCurrent() } else null
    val target = RenderTarget(width, height)
    private val pixels: ByteBuffer = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())

    fun read(): Offscreen = apply {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, target.framebuffer)
        pixels.clear()
        GLES30.glReadPixels(0, 0, width, height, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
    }

    fun pixel(x: Int, y: Int): Int {
        val i = ((height - 1 - y) * width + x) * 4
        fun b(k: Int) = pixels.get(i + k).toInt() and 255
        return Color.argb(b(3), b(0), b(1), b(2))
    }

    fun pixels(): IntArray = IntArray(width * height) { pixel(it % width, it / width) }

    fun bitmap(): Bitmap = Bitmap.createBitmap(pixels(), width, height, Bitmap.Config.ARGB_8888)

    fun assertPixel(x: Int, y: Int, expected: Int, tolerance: Int = 2) {
        val actual = pixel(x, y)
        assertTrue("($x, $y): beklenen ${hex(expected)}, çıkan ${hex(actual)}", distance(actual, expected) <= tolerance)
    }

    override fun close() {
        target.close()
        egl?.close()
    }

    companion object {
        fun hex(color: Int) = "#%08X".format(color)

        fun distance(a: Int, b: Int): Int = maxOf(
            abs(Color.red(a) - Color.red(b)),
            abs(Color.green(a) - Color.green(b)),
            abs(Color.blue(a) - Color.blue(b)),
        )
    }
}
