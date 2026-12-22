package com.gnsic.eleventhsec

import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File

/** tools/testmedia/make.py ile üretilen dosyaları uygulamanın önbelleğine açar. */
object TestMedia {
    /** Uygulama verisi kurulumlar arasında kaldığı için her koşuda bir kez yeniden açılır. */
    private val fresh = HashSet<String>()

    fun file(name: String): File {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val out = File(instrumentation.targetContext.cacheDir, "testmedia/$name")
        if (fresh.add(name)) {
            out.parentFile!!.mkdirs()
            instrumentation.context.assets.open(name).use { input -> out.outputStream().use(input::copyTo) }
        }
        return out
    }

    fun uri(name: String): Uri = Uri.fromFile(file(name))
}
