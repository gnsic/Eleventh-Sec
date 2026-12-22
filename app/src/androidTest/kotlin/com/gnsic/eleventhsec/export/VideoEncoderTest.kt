package com.gnsic.eleventhsec.export

import android.media.MediaCodecInfo.CodecCapabilities
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaFormat
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.gnsic.eleventhsec.core.time.FrameRate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Telefonların kodlayıcıları emülatördekinden seçicidir; reddedilen ayar dışa aktarmayı durdurmamalı. */
@RunWith(AndroidJUnit4::class)
class VideoEncoderTest {
    private val real = EncoderPlan.all(ExportCodec.H264, 320, 180, FrameRate.FPS_30, 1_000_000, null)
    private val unknown = EncoderPlan("boyle.bir.kodlayici.yok", true, real.first().format)

    /** Kodlayıcı var ama bu ayarı kabul etmiyor. */
    private val refused = EncoderPlan(
        real.first().name, true, MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, 320, 180),
    )

    @Test
    fun profileAlwaysComesWithItsLevel() {
        val capabilities = CodecCapabilities.createFromProfileLevel(
            MediaFormat.MIMETYPE_VIDEO_AVC, CodecProfileLevel.AVCProfileHigh, CodecProfileLevel.AVCLevel51,
        )
        val formats = EncoderPlan.formats(capabilities, ExportCodec.H264, 1920, 1080, FrameRate.FPS_60, 20_000_000)
        assertEquals(CodecProfileLevel.AVCProfileHigh, formats.first().getInteger(MediaFormat.KEY_PROFILE))
        assertTrue("Android 10 seviyesiz profili reddeder", formats.first().containsKey(MediaFormat.KEY_LEVEL))
        assertEquals(CodecProfileLevel.AVCLevel51, formats.first().getInteger(MediaFormat.KEY_LEVEL))
        assertFalse("en uyumlu ayar profil dayatmamalı", formats.last().containsKey(MediaFormat.KEY_PROFILE))
        assertEquals("önce asıl kare hızı denenmeli", listOf(60, 60, 30), formats.map { it.getInteger(MediaFormat.KEY_FRAME_RATE) })
    }

    @Test
    fun refusedPlansAreSkipped() {
        VideoEncoder.open(listOf(unknown, refused) + real)!!.use { encoder ->
            assertEquals("reddedilen planın yönü kullanıldı", false, encoder.rotated)
            assertTrue(encoder.input.isValid)
        }
    }

    @Test
    fun noUsablePlanIsNotACrash() {
        assertNull(VideoEncoder.open(listOf(unknown, refused)))
        assertNull(VideoEncoder.open(emptyList()))
    }
}
