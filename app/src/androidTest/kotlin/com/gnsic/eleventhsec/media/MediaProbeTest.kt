package com.gnsic.eleventhsec.media

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gnsic.eleventhsec.TestMedia
import com.gnsic.eleventhsec.core.model.Asset
import com.gnsic.eleventhsec.core.model.AssetKind
import com.gnsic.eleventhsec.core.model.frames
import com.gnsic.eleventhsec.core.time.FrameRate
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MediaProbeTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun probe(name: String): Asset = MediaProbe.probe(context, TestMedia.uri(name))!!

    @Test
    fun readsVideo() {
        val asset = probe("n30.mp4")
        assertEquals(AssetKind.VIDEO, asset.kind)
        assertEquals("n30.mp4", asset.name)
        assertEquals(320 to 180, asset.width to asset.height)
        assertEquals(0, asset.rotation)
        assertEquals(true, asset.hasAudio)
        assertEquals(33_333.0, asset.frameDurationUs.toDouble(), 1.0)
        assertEquals(240, asset.frames(FrameRate.FPS_30))
    }

    @Test
    fun readsRotatedVideoAsDisplayed() {
        val asset = probe("rotated.mp4")
        assertEquals(180 to 320, asset.width to asset.height)
        assertEquals(90, asset.rotation)
    }

    @Test
    fun readsOtherFrameRates() {
        assertEquals(41_667.0, probe("n24.mp4").frameDurationUs.toDouble(), 1.0)
        assertEquals(33_367.0, probe("n2997.mp4").frameDurationUs.toDouble(), 1.0)
        assertEquals(16_667.0, probe("n60.mp4").frameDurationUs.toDouble(), 1.0)
        assertEquals(false, probe("n24.mp4").hasAudio)
    }

    /** Kırpılmış videonun başındaki gizli kareler süreye katılmaz; katılsaydı klibin sonunda son kare donardı. */
    @Test
    fun readsTrimmedVideo() {
        val asset = probe("trimmed.mp4")
        assertEquals(33_333.0, asset.frameDurationUs.toDouble(), 1.0)
        assertEquals(93, asset.frames(FrameRate.FPS_30))
    }

    /** Görüntü sesten 0,1 sn sonra başlıyorsa o kadar da geç biter; son kareleri kesilmemeli. */
    @Test
    fun readsVideoStartingLate() = assertEquals(63, probe("late.mp4").frames(FrameRate.FPS_30))

    @Test
    fun readsAudio() {
        for (name in listOf("beeps.m4a", "beeps.mp3")) {
            val asset = probe(name)
            assertEquals(name, AssetKind.AUDIO, asset.kind)
            assertEquals(name, true, asset.hasAudio)
        }
        assertEquals("kodlayıcının başa eklediği pay süreye katılmaz", 5_000_000L, probe("beeps.m4a").durationUs)
    }

    @Test
    fun readsImagesUpright() {
        assertEquals(160 to 90, probe("quad.png").let { it.width to it.height })
        val exif = probe("quad_exif6.jpg")
        assertEquals(AssetKind.IMAGE, exif.kind)
        assertEquals(160 to 90, exif.width to exif.height)
    }

    @Test
    fun rejectsUnknownFiles() {
        val file = File(context.cacheDir, "bozuk.mp4").apply { writeBytes(ByteArray(5000) { it.toByte() }) }
        assertNull(MediaProbe.probe(context, android.net.Uri.fromFile(file)))
        assertNull(MediaProbe.probe(context, android.net.Uri.fromFile(File(context.cacheDir, "yok.mp4"))))
    }
}
