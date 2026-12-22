package com.gnsic.eleventhsec.export

import android.media.MediaFormat
import com.gnsic.eleventhsec.core.model.Project
import com.gnsic.eleventhsec.core.time.FrameRate
import kotlin.math.pow

enum class ExportCodec(val mime: String) {
    H264(MediaFormat.MIMETYPE_VIDEO_AVC),
    HEVC(MediaFormat.MIMETYPE_VIDEO_HEVC),
}

/** [bits]: 30 fps H.264'te piksel başına bit. */
enum class ExportQuality(private val bits: Double) {
    LOW(0.10),
    MEDIUM(0.20),
    HIGH(0.40);

    /** Saniyedeki bit. Yüksek kare hızında komşu kareler daha çok benzediği için artış orantılı değildir. */
    fun bitrate(width: Int, height: Int, rate: FrameRate, codec: ExportCodec): Int {
        val base = bits * width * height * 30 * (rate.fps / 30.0).pow(0.7)
        return (if (codec == ExportCodec.HEVC) base * 0.6 else base).coerceIn(600_000.0, 160_000_000.0).toInt()
    }
}

data class ExportSettings(val codec: ExportCodec = ExportCodec.H264, val quality: ExportQuality = ExportQuality.MEDIUM) {
    /** Çıkacak dosyanın yaklaşık boyutu, bayt. */
    fun estimate(project: Project): Long {
        val video = quality.bitrate(project.width, project.height, project.frameRate, codec)
        return (video.toLong() + AUDIO_BITRATE) / 8 * project.duration / project.frameRate.fps
    }

    companion object {
        const val AUDIO_BITRATE = 192_000

        fun isSupported(codec: ExportCodec, width: Int, height: Int): Boolean =
            EncoderPlan.isSupported(codec, width, height)
    }
}
