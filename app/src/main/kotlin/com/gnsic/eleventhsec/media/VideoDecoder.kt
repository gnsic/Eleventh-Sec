package com.gnsic.eleventhsec.media

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo.CodecCapabilities
import android.media.MediaCodecList
import android.media.MediaFormat
import android.net.Uri
import android.opengl.Matrix
import android.os.Build
import android.os.Handler
import android.os.Process
import android.view.Surface
import com.gnsic.eleventhsec.core.model.Asset
import com.gnsic.eleventhsec.gl.Gl
import com.gnsic.eleventhsec.gl.GlImage
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread
import kotlin.concurrent.withLock

/** Dosyanın kendisi okunamıyor; başka çözücü denemek işe yaramaz. */
class UnreadableVideo(cause: Exception) : IOException(cause.message, cause)

/**
 * Tek videoyu kendi iş parçacığında, kareye tam konumlanarak çözer.
 *
 * [request] beklemeden döner; hedef anda ekranda olması gereken karenin gerçek zaman damgası dosyadan
 * bulunur ve yalnızca o kare dokuya verilir. [latch] ve [image] GL iş parçacığında çağrılır.
 * [onChange] kare gelince ya da hata olunca herhangi bir iş parçacığında çağrılır.
 */
class VideoDecoder(
    private val context: Context,
    val asset: Asset,
    private val realtime: Boolean,
    arrivals: Handler,
    /** Donanım çözücüsü bozulduysa: önce diğerleri denenir. */
    private val preferSoftware: Boolean = false,
    private val onChange: () -> Unit,
) : AutoCloseable {

    /** Dosyadaki bir kare: [pts] anından [end] anına kadar ekranda kalır. */
    class Frame(val pts: Long, val end: Long) {
        operator fun contains(us: Long): Boolean = us in pts until end
    }

    class Request internal constructor(val targetUs: Long, internal val history: Int) {
        /** Hedef anda ekranda olan kare; çözücü bulana kadar null. */
        @Volatile
        var frame: Frame? = null
            internal set
    }

    private val lock = ReentrantLock()
    private val changed = lock.newCondition()

    // Kilit altında
    private var request: Request? = null
    private var closed = false
    private val released = ArrayDeque<Frame>()
    private var arrived = 0
    private var latched: Frame? = null

    @Volatile
    var failure: Exception? = null
        private set

    /** Gösterilmeyenler de içinde, çözülen kare sayısı. */
    @Volatile
    var progress = 0L
        private set

    @Volatile
    private var syncs = LongArray(0)

    // GL iş parçacığı
    private val surfaceTexture = SurfaceTexture(false)
    private var texture = 0
    private val surfaceMatrix = FloatArray(16)
    private val sample = FloatArray(16)

    // Çözücü iş parçacığı
    private val surface = Surface(surfaceTexture)
    private lateinit var times: FrameTimes
    private lateinit var track: MediaTrack
    private lateinit var codec: MediaCodec
    private val info = MediaCodec.BufferInfo()
    private var decoded = NONE
    private var fed = NONE
    private var inputEnded = false
    private var outputEnded = false

    init {
        surfaceTexture.setOnFrameAvailableListener({
            lock.withLock {
                arrived++
                changed.signalAll()
            }
            onChange()
        }, arrivals)
        thread(name = "video-${asset.id}") { run() }
    }

    // --- GL iş parçacığı ----------------------------------------------------

    /**
     * [targetUs] anındaki kareyi ister; önceki istek bitmediyse yerini alır. [history] kadar önceki kare
     * de sırayla dokudan geçirilir (geriye adım önbelleği için).
     */
    fun request(targetUs: Long, history: Int = 0): Request {
        val r = Request(targetUs, history)
        lock.withLock {
            request = r
            changed.signalAll()
        }
        return r
    }

    /** Gelen kareleri sırayla dokuya alır; [r] karesi dokudaysa true. Beklemez. */
    fun latch(r: Request, onLatched: (Frame) -> Unit = {}): Boolean {
        while (true) {
            lock.withLock {
                if (isLatched(r)) return true
                if (arrived == 0) return false
                arrived--
            }
            if (texture == 0) {
                texture = Gl.externalTexture()
                surfaceTexture.attachToGLContext(texture)
            }
            surfaceTexture.updateTexImage()
            val pts = track.fromCodec(surfaceTexture.timestamp / 1000)
            val frame = lock.withLock {
                var next = released.removeFirstOrNull()
                while (next != null && next.pts != pts) next = released.removeFirstOrNull()
                (next ?: Frame(pts, pts + 1)).also { latched = it }
            }
            onLatched(frame)
        }
    }

    private fun isLatched(r: Request): Boolean = r.frame.let { it != null && it.pts == latched?.pts }

    /** [r] dokuya gelene kadar en çok [timeoutMs] bekler. */
    fun await(r: Request, timeoutMs: Long, onLatched: (Frame) -> Unit = {}): Boolean {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        while (!latch(r, onLatched)) {
            lock.withLock {
                while (arrived == 0 && !isLatched(r)) {
                    val left = deadline - System.nanoTime()
                    if (failure != null || closed || left <= 0) return false
                    changed.await(left, TimeUnit.NANOSECONDS)
                }
            }
        }
        return true
    }

    /** [us] anında ya da sonrasında bilinen ilk anahtar kare. Yalnızca gerçek zamanlı kullanımda ileriye bakılır. */
    fun syncAfter(us: Long): Long? = syncs.firstOrNull { it >= us }

    /** Dokudaki kare, [width]×[height] proje pikseli boyutunda; hiç kare gelmediyse null. */
    fun image(width: Float, height: Float): GlImage? {
        if (texture == 0) return null
        surfaceTexture.getTransformMatrix(surfaceMatrix)
        Matrix.multiplyMM(sample, 0, surfaceMatrix, 0, ROTATIONS[asset.rotation / 90 % 4], 0)
        return GlImage(texture, true, width, height, asset.width.toFloat(), sample)
    }

    /** GL iş parçacığında çağrılır; çözücü arka planda kapanır. */
    override fun close() {
        if (texture != 0) {
            surfaceTexture.detachFromGLContext()
            texture = 0
        }
        lock.withLock {
            closed = true
            changed.signalAll()
        }
    }

    // --- çözücü iş parçacığı ------------------------------------------------

    private fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_VIDEO)
        try {
            open()
            while (true) {
                serve(nextRequest() ?: break)
                if (realtime && times.lookAhead(LOOK_AHEAD_US)) syncs = times.syncs()
            }
        } catch (e: Exception) {
            lock.withLock {
                failure = e
                changed.signalAll()
            }
            onChange()
        } finally {
            if (::codec.isInitialized) codec.release()
            if (::track.isInitialized) track.close()
            if (::times.isInitialized) times.close()
            // Hata sonrasında da GL tarafı dokuyu kullanıyor olabilir; o bırakmadan yok edilemez.
            lock.withLock { while (!closed) changed.await() }
            surface.release()
            surfaceTexture.release()
        }
    }

    private fun nextRequest(): Request? = lock.withLock {
        while (!closed && request.let { it == null || it.frame != null }) changed.await()
        if (closed) null else request
    }

    private fun open() {
        val uri = Uri.parse(asset.uri)
        try {
            times = FrameTimes(MediaTrack.open(context, uri, MediaTrack.VIDEO))
            track = MediaTrack.open(context, uri, MediaTrack.VIDEO)
        } catch (e: IOException) {
            throw UnreadableVideo(e)
        } catch (e: SecurityException) {
            throw UnreadableVideo(e)
        }
        val names = decoders(track.format) // Dolby Vision'da biçimi uyumlu katmana çevirebilir.
        codec = start(names, formats(track.format, realtime), surface)
    }

    private fun serve(r: Request) {
        val index = times.find(r.targetUs)
        if (times.isEmpty) throw UnreadableVideo(IOException("video izinde kare yok"))
        var wanted = times.time(index)
        var first = times.time(maxOf(index - r.history, 0))
        if (first == wanted && isLastReleased(wanted)) return resolve(r, wanted)
        if (!reachable(first)) seek(first)
        while (isCurrent(r)) {
            feed()
            val out = codec.dequeueOutputBuffer(info, 5_000)
            if (out < 0) continue
            progress++
            val pts = track.fromCodec(info.presentationTimeUs)
            outputEnded = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
            if (outputEnded && info.size == 0) {
                codec.releaseOutputBuffer(out, false)
                // Beklenen kare hiç çıkmadı (bozuk dosya): çözülebilen son kareyi göster.
                if (decoded == NONE || wanted == decoded) throw IOException("kare çözülemedi: $wanted µs")
                wanted = decoded
                first = decoded
                seek(wanted)
                continue
            }
            decoded = pts
            if (pts < first && !outputEnded) {
                codec.releaseOutputBuffer(out, false)
                continue
            }
            lock.withLock { released += Frame(pts, times.next(pts)) }
            codec.releaseOutputBuffer(out, info.presentationTimeUs * 1000)
            if (pts >= wanted || outputEnded) return resolve(r, pts)
        }
    }

    private fun isCurrent(r: Request) = lock.withLock { request === r && !closed }

    /**
     * Dokuya en son verilen kare. Daha öncekiler dokuda görünse bile sayılmaz: GL tarafı, sıradaki kareyi alıp onların
     * yerine koyuyor olabilir.
     */
    private fun isLastReleased(pts: Long) = lock.withLock { (released.lastOrNull() ?: latched)?.pts == pts }

    private fun resolve(r: Request, pts: Long) {
        lock.withLock {
            r.frame = Frame(pts, times.next(pts))
            changed.signalAll()
        }
        onChange()
    }

    /** Baştan aramadan, çözmeye devam ederek varılabilir mi? */
    private fun reachable(time: Long): Boolean {
        if (decoded == NONE || outputEnded || time <= decoded) return false
        val sync = times.sync(time)
        return sync <= fed || sync - fed < NEAR_US
    }

    private fun seek(time: Long) {
        if (fed != NONE || inputEnded) codec.flush()
        track.seek(time)
        decoded = NONE
        fed = NONE
        inputEnded = false
        outputEnded = false
    }

    private fun feed() {
        while (!inputEnded) {
            val index = codec.dequeueInputBuffer(0)
            if (index < 0) return
            val size = track.read(codec.getInputBuffer(index)!!)
            if (size < 0) {
                codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                inputEnded = true
            } else {
                val time = track.timeUs
                codec.queueInputBuffer(index, 0, size, track.toCodec(time), 0)
                fed = maxOf(fed, time)
                track.advance()
            }
        }
    }

    /**
     * Kullanılabilecek çözücüler: önce donanım, sonra yazılım; [preferSoftware] ile tersi. Android 10
     * emülatörü yazılım çözücüsünü ne donanım ne yazılım diye tanıtır, bu yüzden yalnızca donanıma bakılır.
     */
    private fun decoders(format: MediaFormat): List<String> {
        val mime = format.getString(MediaFormat.KEY_MIME)!!
        val found = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { codec ->
            !codec.isEncoder && !codec.isAlias && codec.supportedTypes.any { it.equals(mime, ignoreCase = true) } &&
                !codec.getCapabilitiesForType(mime).isFeatureRequired(CodecCapabilities.FEATURE_SecurePlayback)
        }
        if (found.isEmpty() && mime == MediaFormat.MIMETYPE_VIDEO_DOLBY_VISION) {
            // Dolby Vision çözücüsü olmayan aygıtta uyumlu HEVC katmanı oynatılır.
            format.setString(MediaFormat.KEY_MIME, MediaFormat.MIMETYPE_VIDEO_HEVC)
            format.removeKey(MediaFormat.KEY_PROFILE)
            format.removeKey(MediaFormat.KEY_LEVEL)
            return decoders(format)
        }
        return found.sortedWith(
            compareBy(
                { preferSoftware && it.isHardwareAccelerated },
                { !fits(it.getCapabilitiesForType(mime), format) },
                { !it.isHardwareAccelerated },
            ),
        ).map { it.name }
    }

    companion object {
        private const val NONE = Long.MIN_VALUE

        /** Bu kadar yakındaki anahtar kareye arama yapmak yerine çözerek gidilir. */
        private const val NEAR_US = 400_000L

        /** Oynatma yetişmezse atlanacak anahtar kareler bu kadar önden aranır. */
        private const val LOOK_AHEAD_US = 2_000_000L

        /** Boyutu ve profili çözebilir mi? Kare hızına bakılmaz: 240 fps videoda yavaş kalan donanım da yazılımdan hızlıdır. */
        internal fun fits(capabilities: CodecCapabilities, format: MediaFormat): Boolean =
            capabilities.isFormatSupported(MediaFormat(format).apply { removeKey(MediaFormat.KEY_FRAME_RATE) })

        /** Denenecek ayarlar, en iyiden en uyumluya. Bazı telefonlar yüksek kare hızını ya da renk dönüşümünü reddeder. */
        internal fun formats(source: MediaFormat, realtime: Boolean): List<MediaFormat> {
            val plain = MediaFormat(source).apply {
                // Döndürmeyi kendimiz uygularız; çözücülerin davranışı aygıttan aygıta değişir.
                setInteger(MediaFormat.KEY_ROTATION, 0)
                // Her kare tüketilene kadar beklesin; Android 10+ aksi halde kare atlayabilir.
                setInteger("allow-frame-drop", 0)
                removeKey(MediaFormat.KEY_FRAME_RATE)
            }
            val best = MediaFormat(source).apply {
                setInteger(MediaFormat.KEY_ROTATION, 0)
                setInteger("allow-frame-drop", 0)
                // Dışa aktarmada öncelik verilmez: "gerçek zamanlı değil" demek birçok telefonda çözmeyi yavaşlatır.
                if (realtime) setInteger(MediaFormat.KEY_PRIORITY, 0)
                if (Build.VERSION.SDK_INT >= 31 && isHdr) {
                    setInteger(MediaFormat.KEY_COLOR_TRANSFER_REQUEST, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
                }
            }
            return listOf(best, plain)
        }

        /** [names] içinden [formats] ayarlarından biriyle başlayabilen ilk çözücü. */
        internal fun start(names: List<String>, formats: List<MediaFormat>, surface: Surface): MediaCodec {
            var error: Exception? = null
            for (name in names) for (format in formats) {
                var codec: MediaCodec? = null
                try {
                    codec = MediaCodec.createByCodecName(name)
                    codec.configure(format, surface, null, 0)
                    codec.start()
                    return codec
                } catch (e: Exception) {
                    codec?.release()
                    error = e
                }
            }
            throw error ?: IOException("bu video biçimi için çözücü yok")
        }

        private val MediaFormat.isHdr: Boolean
            get() = int(MediaFormat.KEY_COLOR_TRANSFER) in
                setOf(MediaFormat.COLOR_TRANSFER_HLG, MediaFormat.COLOR_TRANSFER_ST2084)

        /** Görünen konumu, 0/90/180/270 derece saat yönünde döndürülmüş karenin ham konumuna çevirir. */
        private val ROTATIONS = arrayOf(
            floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f),
            floatArrayOf(0f, 1f, 0f, 0f, -1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 1f, 0f, 0f, 1f),
            floatArrayOf(-1f, 0f, 0f, 0f, 0f, -1f, 0f, 0f, 0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f),
            floatArrayOf(0f, -1f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 1f),
        )
    }
}
