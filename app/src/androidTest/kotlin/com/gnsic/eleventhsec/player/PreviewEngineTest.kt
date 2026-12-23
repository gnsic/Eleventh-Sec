package com.gnsic.eleventhsec.player

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.media.ImageReader
import android.net.Uri
import android.opengl.GLES30
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gnsic.eleventhsec.Breakage
import com.gnsic.eleventhsec.TestMedia
import com.gnsic.eleventhsec.core.edit.insertMedia
import com.gnsic.eleventhsec.core.edit.insertText
import com.gnsic.eleventhsec.core.edit.rippleDelete
import com.gnsic.eleventhsec.core.edit.split
import com.gnsic.eleventhsec.core.edit.trimEnd
import com.gnsic.eleventhsec.core.edit.updateLayer
import com.gnsic.eleventhsec.core.model.Clip
import com.gnsic.eleventhsec.core.model.Project
import com.gnsic.eleventhsec.core.model.TextContent
import com.gnsic.eleventhsec.core.time.FrameRate
import com.gnsic.eleventhsec.media.AudioFeed
import com.gnsic.eleventhsec.media.MediaProbe
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PreviewEngineTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val positions = CopyOnWriteArrayList<Int>()
    private val playing = CopyOnWriteArrayList<Boolean>()
    private lateinit var screen: Screen
    private var engine: PreviewEngine? = null

    /** Önizleme yüzeyi yerine geçer; ekrana gönderilen her karenin üzerindeki numarayı okur. */
    private class Screen : AutoCloseable {
        private val thread = HandlerThread("screen").apply { start() }
        private val reader = ImageReader.newInstance(320, 180, PixelFormat.RGBA_8888, 3)
        val shown = CopyOnWriteArrayList<Int>()
        val surface get() = reader.surface

        init {
            reader.setOnImageAvailableListener({
                val image = it.acquireNextImage() ?: return@setOnImageAvailableListener
                val plane = image.planes[0]
                fun white(bar: Int) = plane.buffer.get(60 * plane.rowStride + (bar * 20 + 10) * plane.pixelStride).toInt() and 255 > 128
                val valid = white(0) && !white(1) && white(14) && !white(15)
                shown += if (valid) (0 until 12).sumOf { bit -> if (white(bit + 2)) 1 shl bit else 0 } else -1
                image.close()
            }, Handler(thread.looper))
        }

        /** Okuyucu kareleri okuyan iş parçacığında kapanır; dışarıdan kapatmak, okunan kareyi altından çekerdi. */
        override fun close() {
            Handler(thread.looper).post(reader::close)
            thread.quitSafely()
            thread.join()
        }
    }

    @Before
    fun setUp() {
        screen = Screen()
    }

    @After
    fun tearDown() {
        main { engine?.close() }
        screen.close()
    }

    private fun <T> main(block: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(block) }
        return result!!.getOrThrow()
    }

    private fun project(): Project = Project("p", "Test", 320, 180, FrameRate.FPS_30)
        .insertMedia(listOf(MediaProbe.probe(context, TestMedia.uri("n30.mp4"))!!), 0, null)!!.project

    private val Project.all: List<Clip> get() = layers.flatMap { it.clips }

    private fun open(project: Project): PreviewEngine = main {
        PreviewEngine(context, project, object : PreviewEngine.Listener {
            override fun onPosition(frame: Int) {
                positions += frame
            }

            override fun onPlayingChanged(playing: Boolean) {
                this@PreviewEngineTest.playing += playing
            }

            override fun onUnplayable(assets: Set<Long>) = Unit
        }).also {
            engine = it
            it.setSurface(screen.surface, 320, 180)
        }
    }

    private fun waitFor(what: String, seconds: Int = 20, condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + seconds * 1000
        while (!condition()) {
            assertTrue("$what olmadı; gösterilen=${screen.shown.takeLast(12)} konum=${positions.takeLast(12)}", SystemClock.uptimeMillis() < end)
            Thread.sleep(10)
        }
    }

    private fun waitShown(number: Int) = waitFor("kare $number") { screen.shown.lastOrNull() == number }

    private fun assertIncreasing(what: String, values: List<Int>) =
        assertTrue("$what: $values", values.zipWithNext().all { (a, b) -> b > a })

    @Test
    fun seekShowsTheExactFrame() {
        val engine = open(project())
        waitShown(0)
        for (frame in listOf(100, 101, 99, 98, 37, 239, 240)) {
            main { engine.seek(frame) }
            waitShown(minOf(frame, 239))
        }
    }

    @Test
    fun onlyTheLatestSeekMatters() {
        val engine = open(project())
        waitShown(0)
        main { for (frame in 1..200) engine.seek(frame) }
        waitShown(200)
        assertTrue("${screen.shown}", screen.shown.size < 10)
    }

    @Test
    fun nothingIsDrawnWhileIdle() {
        val engine = open(project())
        main { engine.seek(50) }
        waitShown(50)
        Thread.sleep(300)
        val count = screen.shown.size
        Thread.sleep(700)
        assertEquals(count, screen.shown.size)
    }

    @Test
    fun playbackRunsInRealTimeAndPausesOnTheShownFrame() {
        val engine = open(project().let { p -> p.updateLayer(p.layers.single().id) { it.copy(muted = true) } })
        waitShown(0)
        main { engine.play() }
        waitFor("oynatma") { positions.isNotEmpty() }
        val from = positions.last()
        val started = SystemClock.uptimeMillis()
        Thread.sleep(3_000)
        val advanced = positions.last() - from
        val expected = (SystemClock.uptimeMillis() - started) * 30 / 1000
        main { engine.pause() }
        val at = main { engine.position }
        waitShown(at)
        // Yavaş emülatörde ses kesilebilir ve saat onu bekler; ama hiçbir zaman gerçek zamandan hızlı akmaz.
        assertTrue("hız: $advanced kare, gerçek zaman $expected", advanced in expected / 3..expected + 6)
        assertIncreasing("konum", positions)
        assertIncreasing("gösterilen", screen.shown.dropLast(1))
        assertEquals(listOf(true, false), playing)
        println("gösterilen ${screen.shown.size} / $advanced, kayıp ${engine.stats.dropped}, çizim ${engine.stats.drawMs} ms: ${screen.shown}")
    }

    @Test
    fun playbackStopsAtTheEndAndRestarts() {
        val base = project()
        val engine = open(base.trimEnd(base.all.single().id, 20))
        waitShown(0)
        main { engine.play() }
        waitFor("bitiş") { playing == listOf(true, false) }
        assertEquals(20, main { engine.position })
        waitShown(19)
        positions.clear()
        main { engine.play() }
        waitFor("yeniden başlama") { positions.isNotEmpty() }
        assertTrue("$positions", positions.first() < 10)
    }

    @Test
    fun jumpCutPlaysOnlyTheRemainingFrames() {
        val base = project()
        val a = base.split(base.all.single().id, 15)!!.project
        val b = a.split(a.all[1].id, 120)!!.project
        val cut = b.rippleDelete(b.all[1].id)
        val engine = open(cut.trimEnd(cut.all[1].id, 45))
        waitShown(0)
        main { engine.play() }
        waitFor("bitiş") { playing == listOf(true, false) }
        waitShown(149)
        assertTrue("${screen.shown}", screen.shown.all { it in 0..14 || it in 120..149 })
        assertIncreasing("gösterilen", screen.shown.distinct())
    }

    /** Kesmeden sonra, hazırlanmış çözücü sürdürülmeli; aynı video için ikincisi açılmamalı. */
    @Test
    fun passingACutOpensNoExtraDecoder() {
        val p = Project("p", "Test", 320, 180, FrameRate.FPS_30).insertMedia(
            listOf("n30.mp4", "n60.mp4").map { MediaProbe.probe(context, TestMedia.uri(it))!!.copy(durationUs = 1_500_000) }, 0, null,
        )!!.project
        val engine = open(p)
        waitShown(0)
        var most = 0
        main { engine.play() }
        waitFor("bitiş", 60) {
            most = maxOf(most, engine.stats.decoders)
            playing == listOf(true, false)
        }
        assertEquals("aynı anda açık çözücü", 2, most)
    }

    /** Büyük fotoğrafın çözülmesi birkaç kare sürer; sırası gelmeden önce yüklenmiş olmalı. */
    @Test
    fun photosAreReadyWhenTheirTurnComes() {
        val file = File(context.cacheDir, "foto.png")
        val number = 500
        val photo = Bitmap.createBitmap(4000, 2250, Bitmap.Config.ARGB_8888)
        val white = Paint().apply { color = Color.WHITE }
        val canvas = Canvas(photo).apply { drawColor(Color.BLACK) }
        for (bar in listOf(0, 14) + (0 until 12).filter { number shr it and 1 == 1 }.map { it + 2 }) {
            canvas.drawRect(bar * 250f, 0f, (bar + 1) * 250f, 2250f, white)
        }
        file.outputStream().use { photo.compress(Bitmap.CompressFormat.PNG, 100, it) }
        photo.recycle()
        try {
            val media = listOf(
                MediaProbe.probe(context, TestMedia.uri("n30.mp4"))!!.copy(durationUs = 1_500_000),
                MediaProbe.probe(context, Uri.fromFile(file))!!,
            )
            val p = Project("p", "Test", 320, 180, FrameRate.FPS_30).insertMedia(media, 0, null)!!.project
            val engine = open(p.trimEnd(p.all[1].id, 75))
            waitShown(0)
            main { engine.play() }
            waitFor("bitiş", 60) { playing == listOf(true, false) }
            waitShown(number)
            assertTrue("fotoğrafın yeri boş kaldı: ${screen.shown}", -1 !in screen.shown)
        } finally {
            file.delete()
        }
    }

    @Test
    fun editsAreShownImmediately() {
        val base = project()
        val engine = open(base)
        main { engine.seek(10) }
        waitShown(10)
        val split = base.split(base.all.single().id, 5)!!.project
        main { engine.update(split.rippleDelete(split.all[0].id)) }
        waitShown(15)
    }

    /** [block] sürerken hiçbir iş parçacığı çökmemeli. */
    private fun withoutCrashes(block: () -> Unit) {
        val crashes = CopyOnWriteArrayList<Throwable>()
        val handler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> crashes += e }
        try {
            block()
            assertEquals(emptyList<Throwable>(), crashes)
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(handler)
        }
    }

    /** [rounds] kez açar, [use] sonrasında kapatır. */
    private fun openAndClose(project: Project, rounds: Int, use: (PreviewEngine) -> Unit) = withoutCrashes {
        repeat(rounds) {
            val engine = open(project)
            use(engine)
            this.engine = null
            main { engine.close() }
            waitFor("çizimin durması") { Thread.getAllStackTraces().keys.none { it.name == "preview" } }
        }
    }

    /** Ekran kartı sürücüsünün bildirdiği hata en çok bir kareye mal olmalı; uygulama kapanmamalı. */
    @Test
    fun graphicsErrorsCostOneFrameAtMost() = withoutCrashes {
        // Videonun dokusu yenilenirken Android bekleyen hatayı siler; metin çizilirken hata çizime denk gelir.
        val engine = open(Project("p", "Test", 320, 180, FrameRate.FPS_30).insertText(TextContent("A"), 0, null).project)
        waitShown(-1)
        val drawing = Handler((Thread.getAllStackTraces().keys.first { it.name == "preview" } as HandlerThread).looper)
        fun fail() = drawing.post { GLES30.glEnable(-1) }
        fun waitForMore(frames: Int) {
            val before = screen.shown.size
            waitFor("hatadan sonra çizim") { screen.shown.size >= before + frames }
        }
        fail()
        main { engine.seek(10) }
        val drawn = CountDownLatch(1)
        drawing.post(drawn::countDown)
        drawn.await(5, TimeUnit.SECONDS)
        main { engine.seek(20) }
        waitForMore(1)
        main { engine.play() }
        waitFor("oynatma") { positions.lastOrNull().let { it != null && it > 21 } }
        fail()
        waitForMore(5)
        main { engine.pause() }
    }

    /** Android'in kodek servisi çalarken çökebilir; uygulama kapanmamalı, oynatma ve ses sürmeli. */
    @Test
    fun playbackSurvivesADeadAudioDecoder() = withoutCrashes {
        val engine = open(project())
        waitShown(0)
        main { engine.play() }
        waitFor("oynatma") { positions.lastOrNull().let { it != null && it > 5 } }
        val sound = Handler((Thread.getAllStackTraces().keys.first { it.name == "audio-output" } as HandlerThread).looper)
        fun feeds(use: (List<AudioFeed>) -> Unit) {
            val done = CountDownLatch(1)
            sound.post {
                use(Breakage.audioFeeds(engine))
                done.countDown()
            }
            assertTrue(done.await(20, TimeUnit.SECONDS))
        }
        lateinit var dead: AudioFeed
        feeds {
            dead = it.single()
            Breakage.kill(dead)
        }
        val from = positions.last()
        waitFor("bozulduktan sonra oynatma", 60) { positions.last() > from + 45 }
        feeds { assertTrue("ses yeniden açılmadı", it.single() !== dead) }
        main { engine.pause() }
    }

    /** Ekran, görseller yüklenirken kapatılabilir; yükleyici çizimin altından çekilmemeli. */
    @Test
    fun closingWhileImagesLoadIsSafe() {
        val image = MediaProbe.probe(context, TestMedia.uri("quad.png"))!!
        openAndClose(Project("p", "Test", 320, 180, FrameRate.FPS_30).insertMedia(listOf(image), 0, null)!!.project, 5) {}
    }

    @Test
    fun closingWhilePlayingIsSafe() = openAndClose(project(), 15) { engine ->
        positions.clear()
        main { engine.play() }
        waitFor("oynatma") { positions.lastOrNull().let { it != null && it > 2 } }
    }

    /** Ekran kapanırken sistem yüzeyi motordan sonra yok edebilir; kapanmış motor ana iş parçacığını bekletmemeli. */
    @Test
    fun losingTheSurfaceAfterClosingDoesNotBlock() {
        val engine = open(project())
        this.engine = null
        main { engine.close() }
        waitFor("çizimin durması") { Thread.getAllStackTraces().keys.none { it.name == "preview" } }
        val started = SystemClock.uptimeMillis()
        main { engine.setSurface(null) }
        val took = SystemClock.uptimeMillis() - started
        assertTrue("$took ms bekledi", took < 1_000)
    }

    /** Dosya geçici olarak açılamamış olabilir (çıkarılan kart, meşgul çözücü); uygulamaya dönünce yeniden denenmeli. */
    @Test
    fun filesThatFailedAreTriedAgainAfterReturning() {
        val file = File(context.cacheDir, "sonradan.mp4").apply { delete() }
        val lost = project().let { p -> p.copy(assets = p.assets.mapValues { it.value.copy(uri = "file://${file.path}") }) }
        try {
            val engine = open(lost)
            waitShown(-1)
            TestMedia.file("n30.mp4").copyTo(file)
            main { engine.suspend() }
            main { engine.seek(50) }
            waitShown(50)
        } finally {
            file.delete()
        }
    }

    @Test
    fun surfaceCanDisappearAndReturn() {
        val engine = open(project())
        main { engine.seek(70) }
        waitShown(70)
        main { engine.setSurface(null) }
        main { engine.suspend() }
        val other = Screen()
        main {
            engine.seek(80)
            engine.setSurface(other.surface, 320, 180)
        }
        waitFor("yeni yüzey") { other.shown.lastOrNull() == 80 }
        main { engine.setSurface(null) }
        other.close()
        assertEquals(70, screen.shown.last())
    }
}
