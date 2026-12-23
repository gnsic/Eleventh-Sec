package com.gnsic.eleventhsec.player

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.util.Log
import com.gnsic.eleventhsec.core.audio.Mixer
import com.gnsic.eleventhsec.core.audio.RecoveringSource
import com.gnsic.eleventhsec.core.audio.SourceReader
import com.gnsic.eleventhsec.core.model.Asset
import com.gnsic.eleventhsec.core.model.Project
import com.gnsic.eleventhsec.core.plan.AudioPlanner
import com.gnsic.eleventhsec.core.time.FrameRate
import com.gnsic.eleventhsec.core.time.SAMPLE_RATE
import com.gnsic.eleventhsec.media.AudioFeed

/**
 * Projenin sesini çalar ve o an hoparlörden duyulan konumu bildirir; görüntü bu konumu izler.
 * Projede ses olmasa da sessizlik çalınır, böylece saat hep aynı yoldan gelir. Ses çözücüler
 * duraklatınca açık kalır, yeniden oynatma beklemeden başlar. [onLost]: ses aygıtı kayboldu.
 *
 * [play], [stop], [heard] ve [close] hep aynı iş parçacığından çağrılmalıdır.
 */
class AudioOutput(
    private val context: Context,
    private val rate: FrameRate,
    private val onLost: () -> Unit,
) : AutoCloseable {
    private val thread = HandlerThread("audio-output", Process.THREAD_PRIORITY_AUDIO).apply { start() }
    private val handler = Handler(thread.looper)

    @Volatile
    private var project: Project? = null

    private var session: Session? = null

    // Ses iş parçacığı
    private var mixed: Project? = null
    private var assets: Map<Long, Asset> = emptyMap()
    private val mixer = Mixer(rate) { id ->
        val uri = assets[id]?.let { Uri.parse(it.uri) }
        fun open() = uri?.let { AudioFeed.open(context, it) }?.let(::SourceReader)
        open()?.let { RecoveringSource(it, ::open) }
    }

    /** Çalarken yapılan düzenlemeler de birkaç yüz milisaniye içinde duyulur. */
    fun setProject(project: Project) {
        this.project = project
    }

    fun play(frame: Int) {
        stop()
        session = Session(rate.frameToSample(frame)).also(handler::post)
    }

    fun stop() {
        session?.stop()
        session = null
    }

    /** [play] çağrısından beri duyulan örnek sayısı; ses henüz çıkmadıysa 0. */
    fun heard(nowNs: Long): Long = session?.heard(nowNs) ?: 0

    /** Ses çözücüleri kapatır; sonraki [play] yeniden açar. */
    fun releaseDecoders() {
        handler.post { mixer.close() }
    }

    override fun close() {
        stop()
        handler.post {
            mixer.close()
            thread.quitSafely()
        }
    }

    private fun applyEdits() {
        val latest = project ?: return
        if (latest === mixed) return
        // Yeniden bağlanan dosyanın eski okuyucusu kalmasın.
        if (assets.any { (id, asset) -> latest.assets[id]?.uri != asset.uri }) mixer.close()
        assets = latest.assets
        mixer.setRuns(AudioPlanner.plan(latest))
        mixed = latest
    }

    private inner class Session(private var position: Long) : Runnable {
        private val block = FloatArray(BLOCK * 2)
        private var offset = block.size
        private val stamp = AudioTimestamp()

        @Volatile
        private var stopped = false

        @Volatile
        private var track: AudioTrack? = null

        @Volatile
        private var written = 0L

        /** Ses aygıtı açılamadıysa saat buradan yürür. */
        @Volatile
        private var silentSince = 0L

        override fun run() {
            if (stopped) return
            val open = track
            if (open != null) {
                if (pump(open) < 0) return onLost()
            } else {
                try {
                    track = open()
                } catch (e: Exception) {
                    Log.w("AudioOutput", "ses çıkışı açılamadı", e)
                    silentSince = System.nanoTime()
                    return
                }
            }
            handler.post(this)
        }

        /** Tampon doldurulduktan sonra çalmaya başlar. */
        private fun open(): AudioTrack {
            val format = AudioFormat.Builder()
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                .build()
            val least = AudioTrack.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
            val track = AudioTrack.Builder()
                .setAudioAttributes(ATTRIBUTES)
                .setAudioFormat(format)
                .setBufferSizeInBytes(maxOf(least, SAMPLE_RATE / 5 * BYTES_PER_FRAME))
                .build()
            var filled = 0
            while (!stopped && filled < track.bufferSizeInFrames) {
                val n = pump(track)
                if (n <= 0) break
                filled += n
            }
            track.play()
            return track
        }

        /** Bir sonraki parçayı karıştırıp yazar; yazılan örnek sayısını, hatada eksi değer döndürür. */
        private fun pump(track: AudioTrack): Int {
            if (offset == block.size) {
                applyEdits()
                mixer.mix(position, block, BLOCK)
                position += BLOCK
                offset = 0
            }
            val n = track.write(block, offset, block.size - offset, AudioTrack.WRITE_BLOCKING)
            if (n < 0) return if (stopped) 0 else n
            offset += n
            written += n / 2
            return n / 2
        }

        fun heard(nowNs: Long): Long {
            if (silentSince != 0L) return (nowNs - silentSince) * SAMPLE_RATE / 1_000_000_000
            val track = track ?: return 0
            val position = if (track.getTimestamp(stamp) && stamp.framePosition > 0) {
                stamp.framePosition + (nowNs - stamp.nanoTime) * SAMPLE_RATE / 1_000_000_000
            } else {
                (track.playbackHeadPosition.toLong() and 0xFFFFFFFFL) - TYPICAL_LATENCY
            }
            return position.coerceIn(0, written)
        }

        fun stop() {
            stopped = true
            track?.pause()
            handler.post {
                track?.release()
                track = null
            }
        }
    }

    companion object {
        val ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
            .build()

        private const val BLOCK = 1024
        private const val BYTES_PER_FRAME = 8

        /** Zaman damgası gelene kadar, okunan ile duyulan örnek arasındaki tahmini fark (40 ms). */
        private const val TYPICAL_LATENCY = SAMPLE_RATE / 25
    }
}
