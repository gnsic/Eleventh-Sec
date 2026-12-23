package com.gnsic.eleventhsec.export

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.opengl.EGLSurface
import android.os.Build
import android.system.Os
import com.gnsic.eleventhsec.core.audio.Mixer
import com.gnsic.eleventhsec.core.audio.SourceReader
import com.gnsic.eleventhsec.core.io.isWholeMp4
import com.gnsic.eleventhsec.core.model.Asset
import com.gnsic.eleventhsec.core.model.AssetKind
import com.gnsic.eleventhsec.core.model.Project
import com.gnsic.eleventhsec.core.plan.AudioPlanner
import com.gnsic.eleventhsec.core.plan.AudioRun
import com.gnsic.eleventhsec.core.time.SAMPLE_RATE
import com.gnsic.eleventhsec.core.time.StallWatch
import com.gnsic.eleventhsec.gl.EglCore
import com.gnsic.eleventhsec.gl.RenderTarget
import com.gnsic.eleventhsec.media.AudioFeed
import com.gnsic.eleventhsec.media.MediaProbe
import com.gnsic.eleventhsec.render.FrameRenderer
import java.io.FileDescriptor
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.math.roundToInt

enum class ExportFailure { EMPTY_PROJECT, NO_ENCODER, MEDIA_UNAVAILABLE, SOUND_UNSUPPORTED, NO_SPACE, TOO_LARGE, TIME_LIMIT, OTHER }

class ExportException(val reason: ExportFailure, val detail: String = "", cause: Throwable? = null) :
    Exception("$reason $detail", cause)

class ExportCancelled : Exception()

/** [missingFrames]: kodlayıcının dosyaya yazmadığı kare sayısı; normalde 0. */
class ExportResult(val frames: Int, val missingFrames: Int)

/**
 * Projeyi MP4 dosyasına yazar. Kareler [FrameRenderer] ile önizlemedekiyle aynı yoldan çizilir; her
 * karenin zamanı kare numarasından hesaplanır. Tek kullanımlıktır, [run] arka planda çağrılmalıdır.
 */
class Exporter(
    private val context: Context,
    private val project: Project,
    private val settings: ExportSettings,
    private val output: FileDescriptor,
    /** Test için: kareyi yan yatırarak kaydetmeyi zorlar ya da engeller. */
    private val rotate: Boolean? = null,
    /** Diskte bundan az yer kalınca durulur, bayt. */
    private val leastSpace: Long = LEAST_SPACE,
    private val largestFile: Long = LARGEST_FILE,
) {
    private val rate = project.frameRate
    private val frames = project.duration
    private val failure = AtomicReference<Throwable>()

    @Volatile
    private var cancelled = false

    /** Kodlanan son video karesi; ses bunun en çok bir saniye önünden gider. */
    @Volatile
    private var rendered = 0

    /** Kodlayıcıya son karenin verildiği an, [System.nanoTime]; çizim sürüyorsa 0. */
    @Volatile
    private var renderedAt = 0L

    private lateinit var muxer: TrackMuxer

    private val stopped get() = cancelled || failure.get() != null

    fun cancel() {
        cancelled = true
    }

    /** Bitene kadar bekler. [onProgress] 0..1 arası ilerlemeyi bu iş parçacığında bildirir. */
    fun run(onProgress: (Float) -> Unit): ExportResult {
        if (cancelled) throw ExportCancelled()
        if (frames == 0) throw ExportException(ExportFailure.EMPTY_PROJECT)
        project.assets.values.firstOrNull { !isReadable(it) }?.let { throw unavailable(it) }
        return openEncoder().use { export(it, onProgress) }
    }

    private fun openEncoder(): VideoEncoder {
        val width = project.width
        val height = project.height
        val bitrate = settings.quality.bitrate(width, height, rate, settings.codec)
        return VideoEncoder.open(EncoderPlan.all(settings.codec, width, height, rate, bitrate, rotate))
            ?: throw ExportException(ExportFailure.NO_ENCODER, "$width×$height")
    }

    private fun export(encoder: VideoEncoder, onProgress: (Float) -> Unit): ExportResult {
        val runs = AudioPlanner.plan(project)
        muxer = TrackMuxer(output, if (runs.isEmpty()) 1 else 2, if (encoder.rotated) 90 else 0, largestFile) { stopped }
        try {
            val audio = if (runs.isEmpty()) null else worker("export-audio") { encodeAudio(runs) }
            var written = 0
            try {
                written = encodeVideo(encoder, onProgress)
            } catch (e: Throwable) {
                failure.compareAndSet(null, e)
            }
            audio?.join()
            if (cancelled) throw ExportCancelled()
            failure.get()?.let { throw it as? ExportException ?: ExportException(ExportFailure.OTHER, it.message.orEmpty(), it) }
            muxer.finish()
            if (!isWhole()) throw ExportException(ExportFailure.OTHER, "MP4")
            return ExportResult(frames, frames - written)
        } catch (e: IllegalStateException) {
            throw ExportException(ExportFailure.OTHER, e.message.orEmpty(), e)
        } finally {
            muxer.release()
        }
    }

    private fun isReadable(asset: Asset): Boolean = MediaProbe.probe(context, Uri.parse(asset.uri)) != null

    private fun unavailable(asset: Asset) = ExportException(ExportFailure.MEDIA_UNAVAILABLE, asset.name)

    /** Android 10'un yazıcısı diske sığmayan veriyi hata bildirmeden atar; bu yüzden disk dolmadan durulur... */
    private fun checkSpace() {
        val disk = Os.fstatvfs(output)
        if (disk.f_bavail * disk.f_frsize < leastSpace) throw ExportException(ExportFailure.NO_SPACE)
    }

    /** ...ve biten dosyaya güvenmeden önce bakılır. */
    private fun isWhole(): Boolean = isWholeMp4(Os.fstat(output).st_size) { position, into ->
        Os.pread(output, into, 0, into.size, position)
    }

    private fun worker(name: String, work: () -> Unit) = thread(name = name) {
        try {
            work()
        } catch (e: Throwable) {
            failure.compareAndSet(null, e)
        }
    }

    // --- görüntü ------------------------------------------------------------

    private fun encodeVideo(encoder: VideoEncoder, onProgress: (Float) -> Unit): Int {
        var written = 0
        val drain = worker("export-video-drain") { written = drain(encoder.codec) }
        try {
            EglCore(recordable = true).use { egl ->
                val window = egl.window(encoder.input)
                egl.makeCurrent(window)
                render(egl, window, encoder.rotated, onProgress)
                egl.destroy(window)
            }
        } catch (e: Throwable) {
            failure.compareAndSet(null, e)
        }
        try {
            encoder.codec.signalEndOfInputStream()
        } catch (e: IllegalStateException) {
            failure.compareAndSet(null, e)
        }
        renderedAt = System.nanoTime()
        drain.join()
        return written
    }

    private fun render(egl: EglCore, window: EGLSurface, rotated: Boolean, onProgress: (Float) -> Unit) {
        val width = project.width
        val height = project.height
        FrameRenderer(context, width, height, realtime = false).use { renderer ->
            val upright = if (rotated) RenderTarget(width, height) else null
            for (frame in 0 until frames) {
                if (frame % rate.fps == 0) checkSpace()
                renderer.videos.anticipate(project, frame, rate.fps)
                val prepared = renderer.prepare(project, frame, 1f)
                await(renderer, prepared)
                if (stopped) return
                renderer.draw(prepared, upright?.framebuffer ?: 0, width, height)
                renderer.stills.broken.firstOrNull()?.let { throw unavailable(it) }
                if (upright != null) renderer.compositor.copyTurned(upright, 0)
                egl.setPresentationTime(window, rate.frameToNs(frame))
                if (!egl.swap(window)) throw ExportException(ExportFailure.OTHER, "eglSwapBuffers")
                rendered = frame + 1
                onProgress((frame + 1f) / frames)
            }
            upright?.close()
        }
    }

    /**
     * Dışa aktarma kare atlamaz: her video karesi gelene kadar beklenir. Uzun aralıklı anahtar kareler yavaş
     * telefonda tek kareyi dakikalarca geciktirebilir; yalnızca hiçbir şey çözülmüyorsa işlem başarısız olur.
     */
    private fun await(renderer: FrameRenderer, prepared: FrameRenderer.Prepared) {
        val watch = StallWatch(STALL_NS)
        while (!renderer.await(prepared, 200)) {
            if (stopped) return
            if (watch.isStalled(renderer.videos.progress, System.nanoTime())) throw ExportException(ExportFailure.OTHER, "kare ${prepared.frame}")
        }
        renderer.videos.broken.firstOrNull()?.let { throw unavailable(project.assets.getValue(it)) }
    }

    /**
     * Kodlayıcının çıktısını dosyaya taşır; yazılan kare sayısını döndürür. Durdurulunca yazmaz ama akış bitene
     * kadar boşaltır: dolu kodlayıcıya kare vermek sonsuza dek bekler, kare işlerken kapatılan kodlayıcı da
     * Android 15'te uygulamayı çökertebilir.
     */
    private fun drain(codec: MediaCodec): Int {
        val info = MediaCodec.BufferInfo()
        var track = -1
        var written = 0
        while (!stopped || renderedAt == 0L || System.nanoTime() - renderedAt < CLOSE_TIMEOUT_NS) {
            val index = codec.dequeueOutputBuffer(info, 10_000)
            try {
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) track = muxer.addTrack(codec.outputFormat)
                if (index >= 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                    muxer.write(track, codec.getOutputBuffer(index)!!, info)
                    written++
                }
            } catch (e: Exception) {
                failure.compareAndSet(null, e)
            }
            if (index < 0) continue
            codec.releaseOutputBuffer(index, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
        }
        return written
    }

    // --- ses ----------------------------------------------------------------

    private fun encodeAudio(runs: List<AudioRun>) {
        val codec = createAudioEncoder()
        val mixer = Mixer(rate) { id ->
            val asset = project.assets.getValue(id)
            val feed = AudioFeed.open(context, Uri.parse(asset.uri)) ?: throw ExportException(ExportFailure.SOUND_UNSUPPORTED, asset.name)
            SourceReader(feed)
        }
        try {
            mixer.setRuns(runs)
            // Kodlayıcı sesi ENCODER_DELAY örnek geciktirir ve bunu dosyaya yazmaz. İlk paketler atılıp
            // zamanlar paket sırasından hesaplanır; ses kareyle hizalı kalır, sonu da kesilmez.
            val packets = (rate.frameToSample(frames) + PACKET - 1) / PACKET
            val end = packets * PACKET + ENCODER_DELAY
            val skipped = ENCODER_DELAY / PACKET
            val info = MediaCodec.BufferInfo()
            val samples = FloatArray(PACKET * 2)
            var position = 0L
            var packet = 0L
            var track = -1
            while (packet < packets + skipped && !stopped) {
                val ahead = position > rate.frameToSample(rendered) + SAMPLE_RATE
                val input = if (position < end && !ahead) codec.dequeueInputBuffer(0) else -1
                if (input >= 0) {
                    mixer.mix(position, samples, PACKET)
                    codec.getInputBuffer(input)!!.putPcm(samples)
                    val time = position * 1_000_000 / SAMPLE_RATE
                    position += PACKET
                    codec.queueInputBuffer(input, 0, PACKET * 4, time, if (position >= end) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                }
                val index = codec.dequeueOutputBuffer(info, if (input >= 0) 0 else 5_000)
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) track = muxer.addTrack(codec.outputFormat)
                if (index < 0) continue
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                    if (packet >= skipped) {
                        info.presentationTimeUs = (packet - skipped) * PACKET * 1_000_000 / SAMPLE_RATE
                        muxer.write(track, codec.getOutputBuffer(index)!!, info)
                    }
                    packet++
                }
                codec.releaseOutputBuffer(index, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        } finally {
            mixer.close()
            codec.release()
        }
    }

    private fun createAudioEncoder(): MediaCodec {
        val mime = MediaFormat.MIMETYPE_AUDIO_AAC
        val format = MediaFormat.createAudioFormat(mime, SAMPLE_RATE, 2)
        format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        format.setInteger(MediaFormat.KEY_BIT_RATE, ExportSettings.AUDIO_BITRATE)
        format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, PACKET * 4)
        // Yazılım AAC kodlayıcısı bütün telefonlarda aynı davranır; ses için donanımın kazancı yok.
        val name = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull { info ->
            info.isEncoder && info.isSoftwareOnly && info.supportedTypes.any { it.equals(mime, ignoreCase = true) }
        }?.name
        val codec = if (name != null) MediaCodec.createByCodecName(name) else MediaCodec.createEncoderByType(mime)
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        return codec
    }

    private fun ByteBuffer.putPcm(samples: FloatArray) {
        clear()
        for (sample in samples) putShort((sample * 32767f).roundToInt().toShort())
    }

    companion object {
        const val LEAST_SPACE = 32L shl 20

        /** Android 10'un yazıcısı 4 GB'a yaklaşınca durur ve dosya açılmaz; sonraki sürümlerde sınır yok. Bayt. */
        val LARGEST_FILE = if (Build.VERSION.SDK_INT < 30) 4_000_000_000L else Long.MAX_VALUE

        /** Bir AAC paketindeki örnek sayısı. */
        private const val PACKET = 1024

        /** Android'in yazılım AAC-LC kodlayıcısının gecikmesi; API 29 ve 35'te uçtan uca testle ölçülür. */
        private const val ENCODER_DELAY = 2048
        private const val STALL_NS = 20_000_000_000L

        /** Durdurulan kodlayıcının akışı bitirmesi en çok bu kadar beklenir. */
        private const val CLOSE_TIMEOUT_NS = 2_000_000_000L
    }
}

/** Bütün izler eklenene kadar yazmayı bekleten, iki iş parçacığından kullanılabilen MP4 yazıcısı. */
private class TrackMuxer(
    output: FileDescriptor,
    private val tracks: Int,
    orientation: Int,
    private val largestFile: Long,
    private val stopped: () -> Boolean,
) {
    private val muxer = MediaMuxer(output, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private val lock = Object()
    private var added = 0
    private var written = 0L

    init {
        muxer.setOrientationHint(orientation)
    }

    fun addTrack(format: MediaFormat): Int = synchronized(lock) {
        val track = muxer.addTrack(format)
        if (++added == tracks) {
            muxer.start()
            lock.notifyAll()
        }
        while (added < tracks && !stopped()) lock.wait(50)
        track
    }

    fun write(track: Int, data: ByteBuffer, info: MediaCodec.BufferInfo): Unit = synchronized(lock) {
        if (stopped()) return
        written += info.size
        if (written > largestFile) throw ExportException(ExportFailure.TOO_LARGE)
        muxer.writeSampleData(track, data, info)
    }

    fun finish() = muxer.stop()

    fun release() {
        try {
            muxer.release()
        } catch (_: IllegalStateException) {
            // Yarım kalan dosya zaten silinecek; yazıcı onu kapatamadığını bildiriyor.
        }
    }
}
