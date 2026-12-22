package com.gnsic.eleventhsec.export

import android.media.MediaCodecInfo
import android.media.MediaCodecInfo.CodecCapabilities
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaCodecList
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
            VideoEncoderChoice.find(codec, width, height, null) != null
    }
}

/** Kullanılacak video kodlayıcı. [rotated]: kare yan yatırılıp dosyaya "90° döndür" işareti konur. */
internal class VideoEncoderChoice private constructor(
    val name: String,
    val rotated: Boolean,
    private val codec: ExportCodec,
    private val capabilities: CodecCapabilities,
) {
    fun format(width: Int, height: Int, rate: FrameRate, bitrate: Int): MediaFormat {
        val video = capabilities.videoCapabilities
        val format = if (rotated) MediaFormat.createVideoFormat(codec.mime, height, width)
        else MediaFormat.createVideoFormat(codec.mime, width, height)
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT, CodecCapabilities.COLOR_FormatSurface)
        format.setInteger(MediaFormat.KEY_BIT_RATE, video.bitrateRange.clamp(bitrate))
        format.setInteger(MediaFormat.KEY_FRAME_RATE, rate.fps)
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        format.setInteger(MediaFormat.KEY_PRIORITY, 1)
        format.setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
        format.setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
        format.setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
        if (codec == ExportCodec.H264 && capabilities.profileLevels.any { it.profile == CodecProfileLevel.AVCProfileHigh }) {
            format.setInteger(MediaFormat.KEY_PROFILE, CodecProfileLevel.AVCProfileHigh)
        }
        return format
    }

    companion object {
        /** Önce donanım (gerekirse yan yatırarak), sonra yazılım. [rotate] verilirse yönü zorlar. */
        fun find(codec: ExportCodec, width: Int, height: Int, rotate: Boolean?): VideoEncoderChoice? {
            val encoders = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { info ->
                info.isEncoder && !info.isAlias && info.supportedTypes.any { it.equals(codec.mime, ignoreCase = true) }
            }
            for (group in encoders.partition { it.isHardwareAccelerated }.toList()) {
                for (rotated in listOf(false, true)) {
                    if (rotate != null && rotate != rotated) continue
                    val w = if (rotated) height else width
                    val h = if (rotated) width else height
                    group.firstOrNull { it.accepts(codec.mime, w, h) }?.let {
                        return VideoEncoderChoice(it.name, rotated, codec, it.getCapabilitiesForType(codec.mime))
                    }
                }
            }
            return null
        }

        private fun MediaCodecInfo.accepts(mime: String, width: Int, height: Int): Boolean {
            val capabilities = getCapabilitiesForType(mime)
            return CodecCapabilities.COLOR_FormatSurface in capabilities.colorFormats &&
                capabilities.videoCapabilities.isSizeSupported(width, height)
        }
    }
}
