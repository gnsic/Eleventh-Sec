package com.gnsic.eleventhsec.media

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaFormat
import android.net.Uri
import com.gnsic.eleventhsec.core.audio.PcmChunk
import com.gnsic.eleventhsec.core.audio.PcmFeed
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Dosyanın ilk ses izini sırayla 16 bit PCM'e çözer. Tek iş parçacığından kullanılır. */
class AudioFeed private constructor(private val track: MediaTrack) : PcmFeed {
    private val codec: MediaCodec
    private val info = MediaCodec.BufferInfo()
    private var rate = track.format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
    private var channels = track.format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
    private var encoding = AudioFormat.ENCODING_PCM_16BIT
    private var inputEnded = false
    private var outputEnded = false
    private var fed = false

    init {
        codec = MediaCodec.createDecoderByType(track.format.getString(MediaFormat.KEY_MIME)!!)
        try {
            codec.configure(track.format, null, null, 0)
            codec.start()
        } catch (e: Exception) {
            codec.release()
            throw e
        }
    }

    override fun seek(us: Long) {
        if (fed) codec.flush()
        track.seek(us - PREROLL_US)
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
            val size = track.read(codec.getInputBuffer(index)!!)
            fed = true
            if (size < 0) {
                codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                inputEnded = true
            } else {
                codec.queueInputBuffer(index, 0, size, track.toCodec(track.timeUs), 0)
                track.advance()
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
        val start = Math.floorDiv(track.fromCodec(info.presentationTimeUs) * rate + 500_000, 1_000_000L)
        return PcmChunk(start, data, data.size / channels, rate, channels)
    }

    override fun close() {
        codec.release()
        track.close()
    }

    companion object {
        /** Aramadan sonra kodek belleğinin (MDCT örtüşmesi, SBR) dolması için geriden başlanan pay. */
        private const val PREROLL_US = 80_000L

        /** Ses izi yoksa ya da çözülemiyorsa null. */
        fun open(context: Context, uri: Uri): AudioFeed? {
            val track = try {
                MediaTrack.open(context, uri, MediaTrack.AUDIO)
            } catch (_: IOException) {
                return null
            } catch (_: SecurityException) {
                return null
            }
            return try {
                AudioFeed(track)
            } catch (_: Exception) {
                track.close()
                null
            }
        }
    }
}
