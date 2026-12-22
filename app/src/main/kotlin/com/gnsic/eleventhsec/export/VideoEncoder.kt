package com.gnsic.eleventhsec.export

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecInfo.CodecCapabilities
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.util.Log
import android.view.Surface
import com.gnsic.eleventhsec.core.time.FrameRate

/** Denenecek kodlayıcı ve ayarları. [rotated]: kare yan yatırılıp dosyaya "90° döndür" işareti konur. */
internal class EncoderPlan(val name: String, val rotated: Boolean, val format: MediaFormat) {
    companion object {
        /** Önce donanım (gerekirse yan yatırarak), sonra yazılım. [rotate] verilirse yönü zorlar. */
        fun all(codec: ExportCodec, width: Int, height: Int, rate: FrameRate, bitrate: Int, rotate: Boolean?): List<EncoderPlan> =
            fitting(codec, width, height, rotate).flatMap { (info, rotated) ->
                val w = if (rotated) height else width
                val h = if (rotated) width else height
                formats(info.getCapabilitiesForType(codec.mime), codec, w, h, rate, bitrate).map { EncoderPlan(info.name, rotated, it) }
            }

        fun isSupported(codec: ExportCodec, width: Int, height: Int): Boolean = fitting(codec, width, height, null).isNotEmpty()

        private fun fitting(codec: ExportCodec, width: Int, height: Int, rotate: Boolean?): List<Pair<MediaCodecInfo, Boolean>> {
            val encoders = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { info ->
                info.isEncoder && !info.isAlias && info.supportedTypes.any { it.equals(codec.mime, ignoreCase = true) }
            }
            return encoders.partition { it.isHardwareAccelerated }.toList().flatMap { group ->
                listOf(false, true).filter { rotate == null || rotate == it }.flatMap { rotated ->
                    group.filter { if (rotated) it.accepts(codec.mime, height, width) else it.accepts(codec.mime, width, height) }
                        .map { it to rotated }
                }
            }
        }

        private fun MediaCodecInfo.accepts(mime: String, width: Int, height: Int): Boolean {
            val capabilities = getCapabilitiesForType(mime)
            return CodecCapabilities.COLOR_FormatSurface in capabilities.colorFormats &&
                capabilities.videoCapabilities.isSizeSupported(width, height)
        }

        /**
         * Denenecek ayarlar, en iyiden en uyumluya. Telefonların bir bölümü kalite ve hız isteklerini, bazıları
         * da yüksek kare hızını reddeder; sonuncusu her H.264/H.265 kodlayıcısının kabul etmesi gereken kadardır.
         */
        fun formats(
            capabilities: CodecCapabilities, codec: ExportCodec, width: Int, height: Int, rate: FrameRate, bitrate: Int,
        ): List<MediaFormat> {
            val plain = MediaFormat.createVideoFormat(codec.mime, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, capabilities.videoCapabilities.bitrateRange.clamp(bitrate))
                setInteger(MediaFormat.KEY_FRAME_RATE, rate.fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
                setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
                setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
            }
            val best = MediaFormat(plain).apply {
                // Gerçek zaman beklentisi yok ama donanım en yüksek hızında çalışsın.
                setInteger(MediaFormat.KEY_PRIORITY, 1)
                setInteger(MediaFormat.KEY_OPERATING_RATE, if (overflowsOnFullSpeed) 1000 else Int.MAX_VALUE)
                if (codec == ExportCodec.H264) {
                    // Android 10, seviyesi verilmeyen profili reddeder. Verilen seviye üst sınırdır.
                    val levels = capabilities.profileLevels.filter { it.profile == CodecProfileLevel.AVCProfileHigh }
                    levels.maxOfOrNull { it.level }?.let { level ->
                        setInteger(MediaFormat.KEY_PROFILE, CodecProfileLevel.AVCProfileHigh)
                        setInteger(MediaFormat.KEY_LEVEL, level)
                    }
                }
            }
            val slow = MediaFormat(plain).apply { setInteger(MediaFormat.KEY_FRAME_RATE, 30) }
            return if (rate.fps > 30) listOf(best, plain, slow) else listOf(best, plain)
        }

        /** Bu yongalarda "en yüksek hız" isteği taşar ve kodlayıcı yavaşlar (Media3'ün aygıt listesi). */
        private val overflowsOnFullSpeed = Build.VERSION.SDK_INT in 31..34 &&
            Build.SOC_MODEL in setOf("SM8550", "SM7450", "SM6450", "SC9863A", "T612", "T606", "T603")
    }
}

/** Çalışan video kodlayıcısı; kareler [input] yüzeyine çizilir. */
internal class VideoEncoder private constructor(val codec: MediaCodec, val input: Surface, val rotated: Boolean) : AutoCloseable {

    override fun close() {
        input.release()
        codec.release()
    }

    companion object {
        /** Açılabilen ilk plan; hiçbiri açılamazsa null. */
        fun open(plans: List<EncoderPlan>): VideoEncoder? = plans.firstNotNullOfOrNull(::start)

        private fun start(plan: EncoderPlan): VideoEncoder? {
            var codec: MediaCodec? = null
            try {
                codec = MediaCodec.createByCodecName(plan.name)
                codec.configure(plan.format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                val input = codec.createInputSurface()
                codec.start()
                return VideoEncoder(codec, input, plan.rotated)
            } catch (e: Exception) {
                // Aygıta göre türlü türlü hata gelir; hepsi "bu ayarla olmuyor" demektir.
                Log.w("VideoEncoder", "${plan.name} reddetti: ${plan.format}", e)
                codec?.release()
                return null
            }
        }
    }
}
