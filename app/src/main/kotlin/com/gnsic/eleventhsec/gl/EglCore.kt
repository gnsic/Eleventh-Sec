package com.gnsic.eleventhsec.gl

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.view.Surface

class GlException(message: String) : RuntimeException(message)

/** Tek iş parçacığına ait OpenGL ES 3 bağlamı. [recordable] kodlayıcı yüzeyine çizmek içindir. */
class EglCore(recordable: Boolean = false) : AutoCloseable {
    private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val config: EGLConfig
    private val context: EGLContext

    /** Pencere yokken bağlamı geçerli tutan 1×1 yüzey. */
    private val idle: EGLSurface

    init {
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1), "eglInitialize")
        val wanted = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            if (recordable) EGLExt.EGL_RECORDABLE_ANDROID else EGL14.EGL_NONE, 1,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        check(EGL14.eglChooseConfig(display, wanted, 0, configs, 0, 1, count, 0) && count[0] > 0, "eglChooseConfig")
        config = configs[0]!!
        val attributes = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE)
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, attributes, 0)
        check(context != EGL14.EGL_NO_CONTEXT, "eglCreateContext")
        idle = EGL14.eglCreatePbufferSurface(
            display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0,
        )
        check(idle != EGL14.EGL_NO_SURFACE, "eglCreatePbufferSurface")
    }

    fun window(surface: Surface): EGLSurface {
        val window = EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0)
        check(window != null && window != EGL14.EGL_NO_SURFACE, "eglCreateWindowSurface")
        return window
    }

    /** Bağlamı bu iş parçacığında [surface] ile, verilmezse ekran dışı yüzeyle etkinleştirir. */
    fun makeCurrent(surface: EGLSurface = idle) {
        check(EGL14.eglMakeCurrent(display, surface, surface, context), "eglMakeCurrent")
    }

    /** Pencere artık geçerli değilse false. */
    fun swap(surface: EGLSurface): Boolean = EGL14.eglSwapBuffers(display, surface)

    fun setPresentationTime(surface: EGLSurface, ns: Long) {
        check(EGLExt.eglPresentationTimeANDROID(display, surface, ns), "eglPresentationTimeANDROID")
    }

    fun destroy(surface: EGLSurface) {
        makeCurrent()
        EGL14.eglDestroySurface(display, surface)
    }

    override fun close() {
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, idle)
        EGL14.eglDestroyContext(display, context)
        EGL14.eglReleaseThread()
        EGL14.eglTerminate(display)
    }

    private fun check(ok: Boolean, what: String) {
        if (!ok) throw GlException("$what: 0x${Integer.toHexString(EGL14.eglGetError())}")
    }
}
