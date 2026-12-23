package com.gnsic.eleventhsec.media

import android.graphics.Color
import android.graphics.SurfaceTexture
import android.media.MediaCodecInfo.CodecCapabilities
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.Surface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gnsic.eleventhsec.Breakage
import com.gnsic.eleventhsec.TestMedia
import com.gnsic.eleventhsec.core.model.TextContent
import com.gnsic.eleventhsec.core.plan.ClipPlan
import com.gnsic.eleventhsec.core.plan.SourceSampler
import com.gnsic.eleventhsec.core.time.FrameRate
import com.gnsic.eleventhsec.gl.Compositor
import com.gnsic.eleventhsec.gl.Offscreen
import kotlin.math.sin
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Test videosunun karesindeki numarayı okur (bkz. tools/testmedia/make.py); işaret şeritleri tutmuyorsa -1. */
fun Offscreen.frameNumber(row: Int = height / 3): Int {
    fun white(bar: Int) = Color.green(pixel(((bar + 0.5f) * width / 16).toInt(), row)) > 128
    if (!white(0) || white(1) || !white(14) || white(15)) return -1
    return (0 until 12).sumOf { if (white(it + 2)) 1 shl it else 0 }
}

@RunWith(AndroidJUnit4::class)
class VideoDecoderTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val arrivals = HandlerThread("test-arrivals").apply { start() }
    private lateinit var screen: Offscreen
    private lateinit var compositor: Compositor

    @Before
    fun setUp() {
        screen = Offscreen(320, 180)
        compositor = Compositor(context)
    }

    @After
    fun tearDown() {
        compositor.close()
        screen.close()
        arrivals.quitSafely()
    }

    private inner class Player(name: String, realtime: Boolean = false) : AutoCloseable {
        val asset = MediaProbe.probe(context, TestMedia.uri(name))!!
        val decoder = VideoDecoder(context, asset, realtime, Handler(arrivals.looper)) {}

        fun show(targetUs: Long) {
            val request = decoder.request(targetUs)
            assertTrue("$targetUs µs zamanında gelmedi: ${decoder.failure}", decoder.await(request, 20_000))
            val whole = ClipPlan(0, TextContent(""), 0, 0f, 0f, 1f, 0f, 1f)
            compositor.draw(listOf(whole), 320, 180, screen.target.framebuffer, 320, 180) { decoder.image(320f, 180f) }
            screen.read()
        }

        fun numberAt(targetUs: Long): Int {
            show(targetUs)
            return screen.frameNumber()
        }

        override fun close() = decoder.close()
    }

    /** Gerçek kullanımdaki gibi [rate] projesinin karelerinden hedef zaman üretir. */
    private fun target(player: Player, frame: Int, rate: FrameRate): Long =
        SourceSampler.timeUs(frame * 100L, rate) + SourceSampler.toleranceUs(player.asset.frameDurationUs, 100, rate)

    private fun VideoDecoder.hidden(field: String): Any? = javaClass.getDeclaredField(field).apply { isAccessible = true }.get(this)

    private fun waitUntil(seconds: Int, done: () -> Boolean): Boolean {
        val end = SystemClock.uptimeMillis() + seconds * 1000
        while (!done()) {
            if (SystemClock.uptimeMillis() > end) return false
            Thread.sleep(10)
        }
        return true
    }

    @Test
    fun sequentialPlaybackHitsEveryFrame() = Player("n30.mp4").use { player ->
        val numbers = (0 until 100).map { player.numberAt(target(player, it, FrameRate.FPS_30)) }
        assertEquals((0 until 100).toList(), numbers)
    }

    @Test
    fun upcomingSyncFramesAreKnownWhilePlaying() = Player("n30.mp4", realtime = true).use { player ->
        for (frame in 0 until 20) assertEquals(frame, player.numberAt(target(player, frame, FrameRate.FPS_30)))
        assertEquals(1_000_000L, player.decoder.syncAfter(target(player, 20, FrameRate.FPS_30)))
        assertEquals(1_000_000L, player.decoder.syncAfter(1_000_000))
        assertEquals(2_000_000L, player.decoder.syncAfter(1_000_001))
    }

    @Test
    fun randomSeeksAreFrameExact() = Player("n30.mp4").use { player ->
        val random = Random(1)
        repeat(25) {
            val frame = random.nextInt(240)
            assertEquals(frame, player.numberAt(target(player, frame, FrameRate.FPS_30)))
        }
    }

    @Test
    fun steppingBackwardIsFrameExact() = Player("n30.mp4").use { player ->
        for (frame in 65 downTo 50) assertEquals(frame, player.numberAt(target(player, frame, FrameRate.FPS_30)))
    }

    @Test
    fun hevcWithOpenGopIsFrameExact() = Player("n24.mp4").use { player ->
        val random = Random(2)
        // Açık GOP'ta anahtar kareden hemen önceki kareler özellikle hataya açıktır.
        val frames = listOf(23, 24, 22, 47, 48, 49, 95, 72, 71) + List(8) { random.nextInt(120) }
        for (frame in frames) assertEquals(frame, player.numberAt(target(player, frame, FrameRate.FPS_24)))
    }

    @Test
    fun ntscSourceMapsToProjectFrames() = Player("n2997.mp4").use { player ->
        // 29,97 fps kaynağın n. karesi n·1001/30000 saniyede başlar.
        for (frame in listOf(0, 1, 2, 30, 31, 100, 148, 60, 59)) {
            val target = target(player, frame, FrameRate.FPS_30)
            val expected = (target * 30_000 / 1_001 / 1_000_000).toInt()
            assertEquals(expected, player.numberAt(target))
        }
    }

    @Test
    fun highFrameRateSourceIsDecimatedEvenly() = Player("n60.mp4").use { player ->
        val numbers = (0 until 60).map { player.numberAt(target(player, it, FrameRate.FPS_30)) }
        assertEquals((0 until 60).map { it * 2 }, numbers)
    }

    @Test
    fun variableFrameRateUsesRealTimestamps() = Player("vfr.mp4").use { player ->
        val starts = (0 until 150).map { ((it + 0.4 * sin(it * 1.7)) / 30 * 1e6).toLong() }
        for (us in listOf(0L, 45_500L, 47_500L, 62_500L, 64_500L, 1_000_000L, 2_345_678L, 4_000_000L, 500_000L)) {
            // Dosyadaki damgalar formülden en çok 0,5 ms sapar; sınıra yakın olmayan hedefler seçildi.
            val expected = starts.indexOfLast { it <= us }.coerceAtLeast(0)
            assertEquals("$us µs", expected, player.numberAt(us))
        }
    }

    @Test
    fun timesOutsideTheFileHoldTheEdgeFrames() = Player("n30.mp4").use { player ->
        assertEquals(239, player.numberAt(60_000_000))
        assertEquals(0, player.numberAt(-50_000))
        assertEquals(239, player.numberAt(7_999_000))
    }

    @Test
    fun newestRequestWins() = Player("n30.mp4").use { player ->
        for (frame in listOf(200, 10, 150, 90)) player.decoder.request(target(player, frame, FrameRate.FPS_30))
        assertEquals(33, player.numberAt(target(player, 33, FrameRate.FPS_30)))
    }

    /**
     * Oynatırken duraklatınca ekrandaki kare, sıradaki çoktan kuyruğa girmişken yeniden istenir. Kuyruktaki dokuda onun
     * yerini alabilir; o zaman kare baştan çözülmeli, bir daha gelmeyecek kare beklenmemeli.
     */
    @Test
    fun theShownFrameComesBackAfterTheNextOneIsQueued() = Player("n30.mp4").use { player ->
        // İki iş parçacığının yarışıdır; tek deneme hatayı kaçırabilir.
        for (frame in 0 until 60) {
            val shown = target(player, frame, FrameRate.FPS_30)
            assertEquals(frame, player.numberAt(shown))
            val next = player.decoder.request(target(player, frame + 1, FrameRate.FPS_30))
            assertTrue("sıradaki kare gelmedi", waitUntil(20) { next.frame != null && player.decoder.hidden("arrived") as Int > 0 })
            assertEquals("duraklatılan kare", frame, player.numberAt(shown))
        }
    }

    @Test
    fun rotationMetadataIsApplied() = Player("rotated.mp4").use { player ->
        player.show(0)
        // Saat yönünde 90°: sol kenardaki beyaz şerit üste, alttaki kırmızı/mavi bant sola gelir.
        screen.assertPixel(200, 5, Color.WHITE, 30)
        screen.assertPixel(200, 17, Color.BLACK, 30)
        assertTrue(Color.red(screen.pixel(20, 40)) > 200 && Color.blue(screen.pixel(20, 40)) < 60)
        assertTrue(Color.blue(screen.pixel(20, 140)) > 200 && Color.red(screen.pixel(20, 140)) < 60)
    }

    /** Telefonların çözücüleri bazı istekleri reddeder; aynı çözücü sade ayarla açılabiliyorsa o kullanılır. */
    @Test
    fun refusedSettingsAreSkipped() {
        val format = MediaTrack.open(context, TestMedia.uri("n30.mp4"), MediaTrack.VIDEO).use { it.format }
        val refused = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, -1, -1)
        val name = MediaCodecList(MediaCodecList.REGULAR_CODECS).findDecoderForFormat(
            MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, 320, 180),
        )
        val texture = SurfaceTexture(false)
        val surface = Surface(texture)
        try {
            val codec = VideoDecoder.start(listOf("boyle.bir.cozucu.yok", name), listOf(refused, format), surface)
            assertEquals(name, codec.name)
            codec.release()
            assertThrows(Exception::class.java) { VideoDecoder.start(listOf(name), listOf(refused), surface) }
        } finally {
            surface.release()
            texture.release()
        }
    }

    /** Ağır çekim videoyu gerçek hızında çözemeyen donanım, yazılım çözücüden yine de hızlıdır. */
    @Test
    fun highFrameRateDoesNotRuleOutTheHardwareDecoder() {
        val capabilities = CodecCapabilities.createFromProfileLevel(
            MediaFormat.MIMETYPE_VIDEO_AVC, CodecProfileLevel.AVCProfileHigh, CodecProfileLevel.AVCLevel41,
        )
        val slowMotion = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, 1920, 1080)
        slowMotion.setInteger(MediaFormat.KEY_FRAME_RATE, 240)
        assertTrue(VideoDecoder.fits(capabilities, slowMotion))
        assertEquals(240, slowMotion.getInteger(MediaFormat.KEY_FRAME_RATE))
        assertFalse(VideoDecoder.fits(capabilities, MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, 7680, 4320)))
    }

    @Test
    fun plainSettingsLeaveOutWhatDecodersRefuse() {
        val source = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_HEVC, 3840, 2160).apply {
            setInteger(MediaFormat.KEY_FRAME_RATE, 240)
            setInteger(MediaFormat.KEY_ROTATION, 90)
            setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_HLG)
        }
        for (realtime in listOf(true, false)) {
            val (best, plain) = VideoDecoder.formats(source, realtime)
            assertEquals(240, best.getInteger(MediaFormat.KEY_FRAME_RATE))
            assertEquals("düşük öncelik çözmeyi yavaşlatır", realtime, best.containsKey(MediaFormat.KEY_PRIORITY))
            assertFalse(plain.containsKey(MediaFormat.KEY_FRAME_RATE))
            assertFalse(plain.containsKey(MediaFormat.KEY_PRIORITY))
            for (format in listOf(best, plain)) {
                assertEquals("döndürme iki kez uygulanmamalı", 0, format.getInteger(MediaFormat.KEY_ROTATION))
                assertEquals("kare atlanmamalı", 0, format.getInteger("allow-frame-drop"))
            }
        }
    }

    @Test
    fun missingFileFailsWithoutHanging() {
        val asset = MediaProbe.probe(context, TestMedia.uri("n30.mp4"))!!.copy(uri = "file:///yok/yok.mp4")
        VideoDecoder(context, asset, realtime = false, Handler(arrivals.looper)) {}.use { decoder ->
            val start = System.nanoTime()
            assertEquals(false, decoder.await(decoder.request(0), 10_000))
            assertTrue(decoder.failure != null)
            assertTrue(System.nanoTime() - start < 5_000_000_000)
        }
    }

    /** Boştaki çözücünün öldüğü çok sonra fark edilebilir; o ana kadar dokusu GL tarafının altından çekilmemeli. */
    @Test
    fun theTextureOutlivesAFailedDecoder() {
        val player = Player("n30.mp4")
        assertEquals(10, player.numberAt(target(player, 10, FrameRate.FPS_30)))
        val texture = player.decoder.hidden("surfaceTexture") as SurfaceTexture
        Breakage.kill(player.decoder)
        player.decoder.request(target(player, 11, FrameRate.FPS_30))
        assertTrue("bozulmadı", waitUntil(20) { player.decoder.failure != null })
        assertFalse("doku kapatılmadan yok edildi", waitUntil(5) { texture.isReleased })
        player.close()
        assertTrue("doku bırakılmadı", waitUntil(20) { texture.isReleased })
    }
}
