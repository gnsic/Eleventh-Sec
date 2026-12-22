package com.gnsic.eleventhsec.media

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.gnsic.eleventhsec.core.audio.PcmChunk
import com.gnsic.eleventhsec.core.audio.PcmFeed
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Dosyanın ilk ses izini sırayla 16 bit PCM'e çözer. Tek iş parçacığından kullanılır. */
class AudioFeed private constructor(private val extractor: MediaExtractor, format: MediaFormat) : PcmFeed {
    private val codec: MediaCodec
    private val info = MediaCodec.BufferInfo()
    private var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
    private var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
    private var encoding = AudioFormat.ENCODING_PCM_16BIT
    private var inputEnded = false
    private var outputEnded = false
    private var fed = false

    /** AAC kodlayıcının akışın başına eklediği sessiz örnekler. */
    private val delay = format.int(ENCODER_DELAY)

    init {
        // Android bu payı akışın başından keser ama zaman damgalarını düzeltmez; ses ~21 ms geç kalır.
        // Kesmeyi kapatıp payı örnek numarasından kendimiz düşeriz; arama sonrası da aynı kalır.
        format.setInteger(ENCODER_DELAY, 0)
        format.setInteger(ENCODER_PADDING, 0)
        val mime = format.getString(MediaFormat.KEY_MIME)!!
        codec = MediaCodec.createDecoderByType(mime)
        try {
            codec.configure(format, null, null, 0)
            codec.start()
        } catch (e: Exception) {
            codec.release()
            throw e
        }
    }

    override fun seek(us: Long) {
        if (fed) codec.flush()
        extractor.seekTo(maxOf(us - PREROLL_US, 0), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        fed = false
        inputEnded = false
        outputEnded = false
    }

    override fun next(): PcmChunk? {
        while (!outputEnded) {
            feed()
            val index = codec.dequeueOutputBuffer(info, 5_000)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) readFormat(codec.outputFormat)
            if (index < 0) continue
            outputEnded = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
            val chunk = if (info.size > 0) chunk(codec.getOutputBuffer(index)!!) else null
            codec.releaseOutputBuffer(index, false)
            if (chunk != null && chunk.frames > 0) return chunk
        }
        return null
    }

    private fun feed() {
        while (!inputEnded) {
            val index = codec.dequeueInputBuffer(0)
            if (index < 0) return
            val size = extractor.readSampleData(codec.getInputBuffer(index)!!, 0)
            fed = true
            if (size < 0) {
                codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                inputEnded = true
            } else {
                codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                extractor.advance()
            }
        }
    }

    private fun readFormat(format: MediaFormat) {
        rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        encoding = format.int(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
    }

    private fun chunk(buffer: ByteBuffer): PcmChunk {
        buffer.order(ByteOrder.nativeOrder()).position(info.offset).limit(info.offset + info.size)
        val data = when (encoding) {
            AudioFormat.ENCODING_PCM_FLOAT -> buffer.asFloatBuffer().let { floats ->
                ShortArray(floats.remaining()) { (floats.get().coerceIn(-1f, 1f) * 32767).toInt().toShort() }
            }
            else -> buffer.asShortBuffer().let { shorts -> ShortArray(shorts.remaining()).also(shorts::get) }
        }
        val start = Math.floorDiv(info.presentationTimeUs * rate + 500_000, 1_000_000L)
        return PcmChunk(start - delay, data, data.size / channels, rate, channels)
    }

    override fun close() {
        codec.release()
        extractor.release()
    }

    companion object {
        /** Aramadan sonra kodek belleğinin (MDCT örtüşmesi, SBR) dolması için geriden başlanan pay. */
        private const val PREROLL_US = 80_000L

        private const val ENCODER_DELAY = "encoder-delay"
        private const val ENCODER_PADDING = "encoder-padding"

        /** Ses izi yoksa ya da çözülemiyorsa null. */
        fun open(context: Context, uri: Uri): AudioFeed? {
            val (extractor, format) = try {
                openTrack(context, uri, "audio/")
            } catch (_: IOException) {
                return null
            } catch (_: SecurityException) {
                return null
            }
            return try {
                AudioFeed(extractor, format)
            } catch (_: Exception) {
                extractor.release()
                null
            }
        }
    }
}
