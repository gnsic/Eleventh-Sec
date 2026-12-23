package com.gnsic.eleventhsec.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gnsic.eleventhsec.core.model.Project
import com.gnsic.eleventhsec.core.time.FrameRate
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AutoSaveTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val projects = Projects.of(instrumentation.targetContext)

    private fun onMain(block: () -> Unit): Throwable? {
        var error: Throwable? = null
        instrumentation.runOnMainSync { error = runCatching(block).exceptionOrNull() }
        return error
    }

    /** Ekran kapanırken disk meşgul olabilir: beklemek sınırlı kalmalı, çökmemeli ve kayıt kaybolmamalı. */
    @Test
    fun aBusyDiskOnlyDelaysTheSave() {
        val project = Project("autosave", "Yavaş disk", 320, 180, FrameRate.FPS_30)
        val gate = CountDownLatch(1)
        projects.io.execute { gate.await(30, TimeUnit.SECONDS) }
        try {
            assertNull(onMain {
                val saver = AutoSave(projects) {}
                saver.changed(project)
                saver.flush()
            })
        } finally {
            gate.countDown()
        }
        projects.io.submit {}.get(10, TimeUnit.SECONDS)
        assertEquals(project, projects.store.load(project.id))
        projects.store.delete(project.id)
    }

    /** Kullanıcı yer açıp yeni bir düzenleme yapmadan çıkabilir; yazılamamış son hal yine de kaydedilmeli. */
    @Test
    fun aFailedSaveIsTriedAgain() {
        val old = Project("autosave", "Eski", 320, 180, FrameRate.FPS_30)
        projects.store.save(old)
        val folder = File(instrumentation.targetContext.filesDir, "projects")
        var errors = 0
        lateinit var saver: AutoSave
        try {
            assertTrue(folder.setWritable(false))
            onMain {
                saver = AutoSave(projects) { errors++ }
                saver.changed(old.copy(name = "Yeni"))
                saver.flush()
            }
            instrumentation.waitForIdleSync()
            assertEquals(1, errors)
            assertEquals("Eski", projects.store.load(old.id).name)
        } finally {
            folder.setWritable(true)
        }
        onMain { saver.flush() }
        assertEquals("Yeni", projects.store.load(old.id).name)
        projects.store.delete(old.id)
    }
}
