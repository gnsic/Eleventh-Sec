package com.gnsic.eleventhsec

import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File

/** tools/testmedia/make.py ile üretilen dosyaları uygulamanın önbelleğine açar. */
object TestMedia {
    fun file(name: String): File {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val out = File(instrumentation.targetContext.cacheDir, "testmedia/$name")
        if (!out.exists()) {
            out.parentFile!!.mkdirs()
            instrumentation.context.assets.open(name).use { input -> out.outputStream().use(input::copyTo) }
        }
        return out
    }

    fun uri(name: String): Uri = Uri.fromFile(file(name))
}
