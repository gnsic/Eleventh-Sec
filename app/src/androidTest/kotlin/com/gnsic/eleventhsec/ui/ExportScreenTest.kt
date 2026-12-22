package com.gnsic.eleventhsec.ui

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.media.MediaExtractor
import android.net.Uri
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.gnsic.eleventhsec.R
import com.gnsic.eleventhsec.TestMedia
import com.gnsic.eleventhsec.core.edit.insertMedia
import com.gnsic.eleventhsec.core.edit.trimEnd
import com.gnsic.eleventhsec.core.model.Project
import com.gnsic.eleventhsec.core.time.FrameRate
import com.gnsic.eleventhsec.data.Projects
import com.gnsic.eleventhsec.export.ExportSettings
import com.gnsic.eleventhsec.export.ExportState
import com.gnsic.eleventhsec.export.Exports
import com.gnsic.eleventhsec.export.Gallery
import com.gnsic.eleventhsec.media.MediaProbe
import com.gnsic.eleventhsec.ui.editor.EditorActivity
import java.io.FileNotFoundException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Dışa aktarmayı düzenleyiciden başlatır. */
@RunWith(AndroidJUnit4::class)
class ExportScreenTest {
    private val ui = Ui()
    private val resolver = ui.context.contentResolver
    private val notifications = ui.context.getSystemService(NotificationManager::class.java)
    private val name = "Deneme ${System.nanoTime()}"
    private var editor: EditorActivity? = null

    private val state: ExportState? get() = ui.main { Exports.job?.state }

    @Before
    fun setUp() {
        val store = Projects.of(ui.context).store
        for (entry in store.list()) store.delete(entry.id)
        if (Build.VERSION.SDK_INT >= 33) {
            ui.instrumentation.uiAutomation.grantRuntimePermission(ui.context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    @After
    fun tearDown() {
        ui.main { Exports.job?.cancel() }
        ui.waitUntil("dışa aktarma durmadı") { Exports.job?.state !is ExportState.Running }
        (state as? ExportState.Done)?.let { resolver.delete(it.uri, null, null) }
        notifications.cancelAll()
        ui.close(editor)
    }

    /** [frames] karelik küçük bir proje. */
    private fun project(frames: Int, media: String = "n30.mp4"): Project {
        val asset = MediaProbe.probe(ui.context, TestMedia.uri(media))!!
        val p = Project("ui", name, 320, 180, FrameRate.FPS_30).insertMedia(listOf(asset), 0, null)!!.project
        val clip = p.layers.single().clips.single()
        return if (frames < clip.duration) p.trimEnd(clip.id, frames)
        else p.copy(layers = p.layers.map { l -> l.copy(clips = l.clips.map { it.copy(duration = frames) }) })
    }

    private fun open(project: Project) {
        editor = ui.open(project)
        ui.waitFor(ui.string(R.string.export))
    }

    private fun start() {
        ui.tap(R.string.export)
        ui.waitFor(ui.string(R.string.quality_low))
        ui.tap(R.string.quality_low)
        ui.tap(R.string.export)
    }

    private fun waitForResult(): ExportState {
        ui.waitUntil("dışa aktarma bitmedi", 60_000) { Exports.job != null && Exports.job!!.state !is ExportState.Running }
        return state!!
    }

    private fun frames(uri: Uri): Int {
        val extractor = MediaExtractor().apply { setDataSource(ui.context, uri, null) }
        extractor.selectTrack((0 until extractor.trackCount).first { extractor.getTrackFormat(it).getString("mime")!!.startsWith("video/") })
        var count = 0
        while (extractor.sampleTime >= 0) {
            count++
            extractor.advance()
        }
        extractor.release()
        return count
    }

    private fun titles() = notifications.activeNotifications.map { it.notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString() }

    @Test
    fun finishedVideoIsInTheGallery() {
        open(project(45))
        ui.tap(R.string.export)
        ui.waitFor(ui.string(R.string.quality_low))
        ui.shot("60-disa-aktar")
        ui.tap(R.string.quality_low)
        ui.tap(R.string.export)
        val done = waitForResult() as ExportState.Done
        ui.waitFor(ui.string(R.string.exported))
        ui.shot("62-disa-aktarildi")
        assertEquals("$name.mp4", done.name)
        assertEquals(0, done.missingFrames)
        assertEquals(45, frames(done.uri))
        assertEquals(done.bytes, resolver.openFileDescriptor(done.uri, "r")!!.use { it.statSize })
        assertNull(Gallery(ui.context).unfinished)
        assertTrue("pencere açıkken bildirim gereksiz", ui.string(R.string.exported) !in titles())
        ui.tap(R.string.close_panel)
        assertFalse(ui.isShown(ui.string(R.string.exported)))
    }

    @Test
    fun cancelledExportLeavesNothingBehind() {
        open(project(30_000, "quad.png"))
        start()
        ui.waitUntil("ilerlemedi", 60_000) { (Exports.job?.state as? ExportState.Running)?.let { it.fraction > 0 } == true }
        ui.shot("61-ilerleme")
        val file = Gallery(ui.context).unfinished!!
        ui.tap(ui.context.getString(android.R.string.cancel))
        // Önceki iş durmadan yenisi istenebilir; sırasını bekler.
        ui.main { Exports.start(ui.context, project(10), ExportSettings()) }
        val done = waitForResult() as ExportState.Done
        assertEquals(10, frames(done.uri))
        try {
            resolver.openFileDescriptor(file, "r")!!.close()
            throw AssertionError("yarım dosya duruyor")
        } catch (_: FileNotFoundException) {
        }
    }

    @Test
    fun hiddenExportAnnouncesItsResult() {
        open(project(150, "quad.png"))
        start()
        ui.tap(R.string.export_hide)
        assertTrue(waitForResult() is ExportState.Done)
        ui.waitUntil("bildirim gelmedi") { ui.string(R.string.exported) in titles() }
        assertFalse("pencere kendiliğinden açılmaz", ui.isShown(ui.string(R.string.exported)))
    }

    @Test
    fun exportIsCancelledFromItsNotification() {
        open(project(30_000, "quad.png"))
        start()
        ui.tap(R.string.export_hide)
        ui.waitUntil("ilerlemedi", 60_000) { (Exports.job?.state as? ExportState.Running)?.let { it.fraction > 0.001f } == true }
        val progress = notifications.activeNotifications.single { it.isOngoing }.notification
        assertEquals(ui.string(R.string.exporting), progress.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        ui.shotOfNotifications("64-bildirim")
        val action = progress.actions.single()
        assertEquals(ui.context.getString(android.R.string.cancel), action.title.toString())
        action.actionIntent.send()
        assertEquals(ExportState.Cancelled, waitForResult())
        ui.waitUntil("bildirim kalkmadı") { titles().isEmpty() }
        assertNull(Gallery(ui.context).unfinished)
    }

    /** Android 10'un yazıcısı 4 GB'ta durur; uzun süren bir iş bunu sonunda öğrenmemeli. */
    @Test
    fun tooLargeVideoCannotBeStarted() {
        open(project(14 * 60 * 60, "quad.png").copy(width = 1920, height = 1080, frameRate = FrameRate.FPS_60))
        ui.tap(R.string.export)
        ui.waitFor(ui.string(R.string.quality_high))
        ui.tap(R.string.quality_high)
        ui.shot("65-cok-buyuk")
        assertEquals(Build.VERSION.SDK_INT >= 30, ui.isEnabled(ui.string(R.string.export)))
        ui.tap(R.string.quality_low)
        assertTrue(ui.isEnabled(ui.string(R.string.export)))
        ui.tap(ui.context.getString(android.R.string.cancel))
    }

    @Test
    fun unreadableMediaIsNamedBeforeStarting() {
        val before = ui.main { Exports.job }
        val whole = project(45)
        open(whole.copy(assets = whole.assets.mapValues { it.value.copy(uri = "file:///yok.mp4") }))
        ui.waitUntil("kayıp dosya fark edilmedi") { editor!!.missing.isNotEmpty() }
        ui.tap(R.string.export)
        ui.waitFor(ui.string(R.string.export_error_media, "n30.mp4"))
        ui.shot("63-kayip-medya")
        assertSame("iş başlamamalı", before, ui.main { Exports.job })
    }
}
