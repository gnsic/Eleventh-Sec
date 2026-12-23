package com.gnsic.eleventhsec.export

import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gnsic.eleventhsec.TestMedia
import com.gnsic.eleventhsec.TestOutput
import com.gnsic.eleventhsec.core.audio.SourceReader
import com.gnsic.eleventhsec.core.edit.insertMedia
import com.gnsic.eleventhsec.core.edit.insertText
import com.gnsic.eleventhsec.core.edit.rippleDelete
import com.gnsic.eleventhsec.core.edit.setProperty
import com.gnsic.eleventhsec.core.edit.setSpeed
import com.gnsic.eleventhsec.core.edit.setTransition
import com.gnsic.eleventhsec.core.edit.split
import com.gnsic.eleventhsec.core.edit.trimEnd
import com.gnsic.eleventhsec.core.edit.updateLayer
import com.gnsic.eleventhsec.core.model.Clip
import com.gnsic.eleventhsec.core.model.Project
import com.gnsic.eleventhsec.core.model.Property
import com.gnsic.eleventhsec.core.model.TextContent
import com.gnsic.eleventhsec.core.model.TransitionType
import com.gnsic.eleventhsec.core.model.assetId
import com.gnsic.eleventhsec.core.time.FrameRate
import com.gnsic.eleventhsec.gl.Compositor
import com.gnsic.eleventhsec.gl.Offscreen
import com.gnsic.eleventhsec.media.AudioFeed
import com.gnsic.eleventhsec.media.MediaProbe
import com.gnsic.eleventhsec.media.VideoFrames
import com.gnsic.eleventhsec.media.frameNumber
import com.gnsic.eleventhsec.render.FrameRenderer
import com.gnsic.eleventhsec.core.plan.ClipPlan
import com.gnsic.eleventhsec.core.plan.FramePlanner
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.concurrent.thread
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExporterTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun project(vararg names: String, rate: FrameRate = FrameRate.FPS_30, width: Int = 320, height: Int = 180): Project =
        Project("p", "Test", width, height, rate)
            .insertMedia(names.map { MediaProbe.probe(context, TestMedia.uri(it))!! }, 0, null)!!.project

    private val Project.all: List<Clip> get() = layers.flatMap { it.clips }

    private fun export(project: Project, name: String, settings: ExportSettings = ExportSettings(), rotate: Boolean? = null): File {
        val out = TestOutput.file(name)
        out.delete()
        ParcelFileDescriptor.open(out, ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE).use { fd ->
            val result = Exporter(context, project, settings, fd.fileDescriptor, rotate).run {}
            assertEquals("atlanan kare", 0, result.missingFrames)
        }
        return out
    }

    /** Video karelerinin zamanları, dosyanın kendi birimiyle (1/90000 sn). */
    private fun ticks(file: File): List<Long> {
        val extractor = MediaExtractor().apply { setDataSource(file.path) }
        val track = (0 until extractor.trackCount).first {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("video/")
        }
        extractor.selectTrack(track)
        val out = ArrayList<Long>()
        while (extractor.sampleTime >= 0) {
            out += (extractor.sampleTime * 90_000 + 500_000) / 1_000_000
            extractor.advance()
        }
        extractor.release()
        return out.sorted()
    }

    /** Dışa aktarılan dosyanın her karesindeki numara; [row] okunacak satırdır. */
    private fun numbers(file: File, rate: FrameRate, count: Int, vararg rows: Int = intArrayOf(60)): List<List<Int>> {
        val asset = MediaProbe.probe(context, Uri.fromFile(file))!!
        val back = Project("b", "Geri", asset.width, asset.height, rate).insertMedia(listOf(asset), 0, null)!!.project
        assertEquals("dosya süresi", count, back.duration)
        Offscreen(asset.width, asset.height).use { screen ->
            val compositor = Compositor(context)
            val frames = VideoFrames(context, compositor, realtime = false, cacheBytes = 0)
            val out = (0 until count).map { frame ->
                val plan = FramePlanner.plan(back, frame)
                val shot = frames.request(back, plan, 1f)
                assertTrue(frames.await(shot, 20_000))
                compositor.draw(plan, back.width, back.height, screen.target.framebuffer, screen.width, screen.height) { clip: ClipPlan ->
                    frames.image(shot, clip)
                }
                screen.read()
                rows.map { screen.frameNumber(it) }
            }
            frames.close()
            compositor.close()
            return out
        }
    }

    @Test
    fun everyExportedFrameIsTheEditedFrame() {
        // n30: 0..39 → atlayan kesme → 100..129 → geçiş → n60 iki kat hızlı; altta yazı.
        val base = project("n30.mp4", "n60.mp4")
        var p = base.split(base.all[0].id, 40)!!.project
        p = p.split(p.all[1].id, 100)!!.project
        p = p.rippleDelete(p.all[1].id)
        p = p.split(p.all[1].id, 70)!!.project
        p = p.rippleDelete(p.all[2].id)
        p = p.setSpeed(p.all[2].id, 200)
        p = p.trimEnd(p.all[2].id, 100)
        p = p.setTransition(p.all[2].id, TransitionType.WIPE_DOWN, 10)
        val text = p.insertText(TextContent("KARE"), 0, null)
        p = text.project.setProperty(text.id, Property.Y, 70f, 0)
        assertEquals(100, p.duration)

        val file = export(p, "edited.mp4")
        assertEquals((0 until 100).map { it * 3000L }, ticks(file))

        val shown = numbers(file, FrameRate.FPS_30, 100, 4, 120)
        for (frame in 0 until 100) {
            val first = if (frame < 40) frame else frame + 60
            // 60 fps kaynak 2 kat hızda: proje karesi başına dört kaynak karesi.
            val second = (frame - 70).coerceAtLeast(0) * 4
            val expected = when {
                frame < 65 -> listOf(first, first)
                frame >= 75 -> listOf(second, second)
                // Yukarıdan aşağı silme: üstte yeni, altta eski klip.
                frame == 70 -> listOf(second, first)
                else -> continue
            }
            assertEquals("kare $frame", expected, shown[frame])
        }
    }

    /** Öbür testler hızlı bitsin diye küçüktür; asıl kullanılan boyutlar da uçtan uca denenir. */
    @Test
    fun fullSizeProjectsKeepEveryFrame() {
        for ((width, height) in listOf(1920 to 1080, 1080 to 1920)) {
            val p = project("n60.mp4", rate = FrameRate.FPS_60, width = width, height = height).let { it.trimEnd(it.all[0].id, 20) }
            val file = export(p, "full${width}x$height.mp4")
            assertEquals("$width×$height", (0 until 20).map { it * 1500L }, ticks(file))
            assertEquals("$width×$height", (0 until 20).map { listOf(it) }, numbers(file, FrameRate.FPS_60, 20, height / 2))
        }
    }

    @Test
    fun fourKVideoKeepsEveryFrame() {
        val file = export(project("n4k.mp4", width = 1920, height = 1080), "from4k.mp4")
        assertEquals((0 until 20).map { it * 3000L }, ticks(file))
        assertEquals((0 until 20).map { listOf(it) }, numbers(file, FrameRate.FPS_30, 20, 540))
    }

    /** Emülatörlerin kodlayıcısı 4K yazamıyor; kodlayıcıya gidecek kare burada ekran dışı yüzeyden okunur. */
    @Test
    fun fourKProjectsAreDrawnAtFullSize() {
        val p = project("n4k.mp4", width = 3840, height = 2160)
        Offscreen(3840, 2160).use { screen ->
            FrameRenderer(context, 3840, 2160, realtime = false).use { renderer ->
                for (frame in listOf(0, 7, 19)) {
                    val prepared = renderer.prepare(p, frame, 1f)
                    assertTrue("kare $frame gelmedi", renderer.await(prepared, 60_000))
                    renderer.draw(prepared, screen.target.framebuffer, 3840, 2160)
                    screen.read()
                    assertEquals(frame, screen.frameNumber(1080))
                    // Köşeler kaynağın köşeleri. Emülatör videoyu BT.601 ile renklendirdiği için kırmızı 234 çıkar.
                    screen.assertPixel(4, 4, Color.WHITE, 24)
                    screen.assertPixel(3835, 4, Color.BLACK, 24)
                    screen.assertPixel(4, 2155, Color.RED, 24)
                    screen.assertPixel(3835, 2155, Color.BLUE, 24)
                }
            }
        }
    }

    @Test
    fun audioStaysAlignedWithTheFrames() {
        // Baştan 10 kare atılınca 1. saniyedeki ses 20. karede başlamalı.
        val base = project("n30.mp4")
        var p = base.split(base.all[0].id, 10)!!.project
        p = p.rippleDelete(p.all[0].id)
        p = p.trimEnd(p.all[0].id, 60)
        val file = export(p, "sound.mp4")
        SourceReader(AudioFeed.open(context, Uri.fromFile(file))!!).use { reader ->
            val out = FloatArray(96_000 * 2)
            reader.read(0, out, 96_000)
            val onsets = (1 until 96_000).filter { i ->
                abs(out[i * 2]) > 0.1f && (maxOf(0, i - 2_000) until i).all { abs(out[it * 2]) <= 0.1f }
            }
            assertEquals("iki bip: $onsets", 2, onsets.size)
            assertEquals(20 * 1600.0, onsets[0].toDouble(), 96.0)
            assertEquals(50 * 1600.0, onsets[1].toDouble(), 96.0)
        }
    }

    @Test
    fun allFrameRatesHaveConstantSpacing() {
        for (rate in FrameRate.entries) {
            val p = project("n30.mp4", rate = rate).let { it.trimEnd(it.all[0].id, 40) }
            val file = export(p, "rate${rate.fps}.mp4")
            assertEquals("$rate", (0 until 40).map { it * 90_000L / rate.fps }, ticks(file))
        }
    }

    @Test
    fun portraitCanBeStoredRotated() {
        // Dikey boyutu desteklemeyen kodlayıcılar için: yatay kaydedilir, dosya "döndür" işareti taşır.
        val p = project("n30.mp4", width = 180, height = 320).let { it.trimEnd(it.all[0].id, 5) }
            .let { it.setProperty(it.all[0].id, Property.SCALE, 320f / 101.25f, 0) }
        for (rotate in listOf(false, true)) {
            val file = export(p, "portrait$rotate.mp4", rotate = rotate)
            val asset = MediaProbe.probe(context, Uri.fromFile(file))!!
            assertEquals(180 to 320, asset.width to asset.height)
            assertEquals(if (rotate) 90 else 0, asset.rotation)
        }
    }

    @Test
    fun hevcExportWorksWhenSupported() {
        if (!ExportSettings.isSupported(ExportCodec.HEVC, 320, 180)) return
        val p = project("n30.mp4").let { it.trimEnd(it.all[0].id, 12) }
        val file = export(p, "hevc.mp4", ExportSettings(codec = ExportCodec.HEVC))
        assertEquals((0 until 12).map { listOf(it) }, numbers(file, FrameRate.FPS_30, 12))
    }

    @Test
    fun cancelStopsQuickly() {
        val p = project("n30.mp4")
        val out = TestOutput.file("cancel.mp4")
        ParcelFileDescriptor.open(out, ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE).use { fd ->
            val exporter = Exporter(context, p, ExportSettings(), fd.fileDescriptor)
            try {
                exporter.run { if (it > 0.05f) exporter.cancel() }
                fail("iptal edilmedi")
            } catch (_: ExportCancelled) {
            }
        }
    }

    /** Kare işlerken kapatılan kodlayıcı, Android 15'in kodek kitaplığında bütün uygulamayı çökertebilir. */
    @Test
    fun cancellingAtAnyMomentIsSafe() {
        val p = project("n30.mp4")
        val out = TestOutput.file("cancel.mp4")
        for (round in 1..16) ParcelFileDescriptor.open(out, ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE).use { fd ->
            val exporter = Exporter(context, p, ExportSettings(), fd.fileDescriptor)
            assertThrows(ExportCancelled::class.java) { exporter.run { if (it * p.duration >= round) exporter.cancel() } }
        }
    }

    /**
     * Yazıcı, ses izi gelene kadar görüntüyü bekletir; çizim bu sırada kodlayıcıyı doldurup sıra bekler. Ses o
     * anda hata verirse çizim sonsuza dek beklememeli. Öndeki sesler, hatayı kodlayıcı dolana kadar geciktirir.
     */
    @Test
    fun aLateSoundFailureDoesNotHang() {
        assumeTrue("bu cihaz AC-3 çözüyor", AudioFeed.open(context, TestMedia.uri("beeps_ac3.mp4")) == null)
        val video = project("n30.mp4").let { p -> p.updateLayer(p.layers.single().id) { it.copy(muted = true) } }
        val sound = MediaProbe.probe(context, TestMedia.uri("beeps.mp3"))!!
        val bad = MediaProbe.probe(context, TestMedia.uri("beeps_ac3.mp4"))!!
        var p = video
        repeat(16) { p = p.insertMedia(listOf(sound), 10, null)!!.project }
        p = p.insertMedia(listOf(bad), 10, null)!!.project
        val badId = p.assets.values.single { it.name == bad.name }.id
        p = p.copy(layers = p.layers.sortedBy { layer -> layer.clips.any { it.assetId == badId } })
        assertEquals(18, p.layers.size)

        var error: ExportException? = null
        val work = thread { error = failure(p) }
        work.join(60_000)
        assertFalse("dışa aktarma takıldı", work.isAlive)
        assertEquals(ExportFailure.SOUND_UNSUPPORTED, error?.reason)
    }

    private fun failure(name: String, flags: Int, leastSpace: Long? = null, largestFile: Long? = null): ExportException {
        val p = project("n30.mp4").let { it.trimEnd(it.all[0].id, 10) }
        val out = TestOutput.file(name).also(File::delete)
        val fd = Os.open(out.path, OsConstants.O_RDWR or OsConstants.O_CREAT or flags, 384)
        try {
            Exporter(
                context, p, ExportSettings(), fd,
                leastSpace = leastSpace ?: Exporter.LEAST_SPACE, largestFile = largestFile ?: Exporter.LARGEST_FILE,
            ).run {}
        } catch (e: ExportException) {
            return e
        } finally {
            Os.close(fd)
        }
        throw AssertionError("başarılı sayıldı")
    }

    /** Sona eklenerek açılan dosyada yazıcının başa dönüp düzelttikleri yerine oturmaz; hata da bildirmez. */
    @Test
    fun aBrokenFileIsNeverCalledFinished() {
        assertEquals(ExportFailure.OTHER, failure("broken.mp4", OsConstants.O_APPEND).reason)
    }

    @Test
    fun exportStopsBeforeTheDiskIsFull() {
        assertEquals(ExportFailure.NO_SPACE, failure("full.mp4", 0, leastSpace = Long.MAX_VALUE).reason)
    }

    @Test
    fun exportStopsAtTheLargestFileTheWriterCanHandle() {
        assertEquals(ExportFailure.TOO_LARGE, failure("large.mp4", 0, largestFile = 10_000).reason)
    }

    private fun failure(project: Project): ExportException {
        val out = TestOutput.file("failure.mp4")
        ParcelFileDescriptor.open(out, ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE).use { fd ->
            return assertThrows(ExportException::class.java) { Exporter(context, project, ExportSettings(), fd.fileDescriptor).run {} }
        }
    }

    @Test
    fun missingMediaIsReportedByName() {
        val base = project("n30.mp4")
        val error = failure(base.copy(assets = base.assets.mapValues { it.value.copy(uri = "file:///yok.mp4") }))
        assertEquals(ExportFailure.MEDIA_UNAVAILABLE to "n30.mp4", error.reason to error.detail)
    }

    /** Yarısı eksik indirilmiş fotoğrafın başlığı okunur ama kendisi açılmaz; videoya siyah olarak girmemeli. */
    @Test
    fun damagedImageIsReportedByName() {
        val whole = ByteArrayOutputStream()
        val picture = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        picture.compress(Bitmap.CompressFormat.JPEG, 90, whole)
        val file = File(context.cacheDir, "yarim.jpg")
        file.writeBytes(whole.toByteArray().let { it.copyOf(it.size / 2) })
        try {
            val image = MediaProbe.probe(context, Uri.fromFile(file))!!
            val error = failure(Project("p", "Test", 320, 180, FrameRate.FPS_30).insertMedia(listOf(image), 0, null)!!.project)
            assertEquals(ExportFailure.MEDIA_UNAVAILABLE to "yarim.jpg", error.reason to error.detail)
        } finally {
            file.delete()
        }
    }

    /** Sesi çözülemeyen dosya sessizce sessiz kalmamalı; sesi kapatılınca dışa aktarılabilmeli. */
    @Test
    fun soundThatCannotBeDecodedIsReportedByName() {
        assumeTrue("bu cihaz AC-3 çözüyor", AudioFeed.open(context, TestMedia.uri("beeps_ac3.mp4")) == null)
        val p = project("beeps_ac3.mp4")
        val error = failure(p)
        assertEquals(ExportFailure.SOUND_UNSUPPORTED to "beeps_ac3.mp4", error.reason to error.detail)
        export(p.updateLayer(p.layers.single().id) { it.copy(muted = true) }, "ac3_muted.mp4")
    }
}
