package com.gnsic.eleventhsec

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File

/** Testlerin incelenmek üzere bıraktığı dosyalar; `tools/device-tests.py` bunları bilgisayara alır. */
object TestOutput {
    fun file(name: String): File =
        File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "test-output/$name").apply { parentFile!!.mkdirs() }
}
