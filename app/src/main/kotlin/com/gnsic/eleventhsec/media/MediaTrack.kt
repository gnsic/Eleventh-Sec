package com.gnsic.eleventhsec.media

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.system.Os
import com.gnsic.eleventhsec.core.io.firstSampleUs
import java.io.IOException
import java.nio.ByteBuffer

/**
 * Dosyanın tek izi; örnekler dosyadaki sırayla okunur. Zamanlar sunum zamanıdır: 0, dosyanın oynamaya başladığı an.
 * Kırpılmış videoların ve AAC sesin başında, yalnızca sonrakileri çözmek için duran örnekler eksi zamanlıdır.
 *
 * [MediaExtractor] bunu sürümden sürüme farklı verir; farkları burası kapatır:
 * - Android 10 görüntüde düzenleme listesini uygulamaz; başlangıç dosyadan okunur.
 * - Seste kodlayıcının başa eklediği pay ayrıca bildirilir; Android 11'den beri MP4 damgalarından da düşülmüştür.
 * - Eksi zamana arama yapılamaz; en baştan okumak için iz yeniden seçilir.
 */
internal class MediaTrack private constructor(
    private val extractor: MediaExtractor,
    private val index: Int,
    val format: MediaFormat,
    mp4Start: Long?,
) : AutoCloseable {
    /** Dosyadaki damgaya eklenince sunum zamanını verir. */
    private val shift: Long

    /** Baştaki gizli örneklerin süresi: ilk örnek bu kadar eksiden başlar. */
    private val leadIn: Long
    private val stampedNegative: Boolean

    /** İzin gösterildiği ya da duyulduğu son an. */
    val durationUs: Long

    init {
        extractor.selectTrack(index)
        val stamp = if (ended) 0 else extractor.sampleTime
        val start = if (Build.VERSION.SDK_INT < 30 && mp4Start != null) mp4Start else stamp
        val delay = if (start < 0) 0 else format.int(ENCODER_DELAY) * 1_000_000L / format.int(MediaFormat.KEY_SAMPLE_RATE, 1)
        val first = start - delay
        shift = first - stamp
        leadIn = maxOf(-first, 0)
        stampedNegative = stamp < 0
        // Dosyada yazan süre gizli örnekleri de sayar. MP4'te ilk örnekten başlar, diğerlerinde 0'dan.
        durationUs = maxOf(format.long(MediaFormat.KEY_DURATION) + if (mp4Start != null) first else -leadIn, 0)
        // Payı zamanlar içeriyor; kodek ayrıca kesmesin.
        for (key in listOf(ENCODER_DELAY, ENCODER_PADDING)) if (format.containsKey(key)) format.setInteger(key, 0)
    }

    /** Okunacak örnek kalmadı. Eksi zaman bu anlama gelmez. */
    val ended: Boolean get() = extractor.sampleTrackIndex < 0

    /** Sıradaki örneğin zamanı. */
    val timeUs: Long get() = extractor.sampleTime + shift

    val isSync: Boolean get() = extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0

    /** Sıradaki örneği [into] içine yazar ve boyunu döndürür; bittiyse eksi. */
    fun read(into: ByteBuffer): Int = extractor.readSampleData(into, 0)

    fun advance(): Boolean = extractor.advance()

    /**
     * [us] anının çözülmeye başlanabileceği örneğe gider: ondan önceki anahtar kare, yoksa ilk örnek.
     *
     * Açık GOP'ta (HEVC telefon videoları) anahtar kareden önce gösterilen bazı kareler dosyada ondan
     * sonra durur ve önceki gruba bağlıdır. Android böyle bir hedefte sonraki anahtar kareyi verebilir;
     * anahtar kare hedeften ilerideyse bir öncekine kadar geri gidilir.
     */
    fun seek(us: Long) {
        var at = us
        var step = 100_000L
        jump(at)
        while (at > -leadIn && (ended || timeUs > us)) {
            at -= step
            step *= 2
            jump(at)
        }
    }

    private fun jump(us: Long) {
        val stamp = us - shift
        if (stamp < 0 && stampedNegative) {
            extractor.unselectTrack(index)
            extractor.selectTrack(index)
        } else {
            extractor.seekTo(maxOf(stamp, 0), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        }
    }

    /** Kodeğe verilecek damga; birçok kodek eksi zamanda şaşırdığı için ilk örnek 0 sayılır. */
    fun toCodec(us: Long): Long = us + leadIn

    fun fromCodec(us: Long): Long = us - leadIn

    /** Aynı dosyada [prefix] türünde bir iz de var mı? */
    fun fileHas(prefix: String): Boolean = find(extractor, prefix) >= 0

    override fun close() = extractor.release()

    companion object {
        const val VIDEO = "video/"
        const val AUDIO = "audio/"

        private const val ENCODER_DELAY = "encoder-delay"
        private const val ENCODER_PADDING = "encoder-padding"

        /** Dosyada [prefixes] türlerinden bulunan ilk iz; hiçbiri yoksa [IOException] fırlatır. */
        fun open(context: Context, uri: Uri, vararg prefixes: String): MediaTrack {
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(context, uri, null)
                val index = prefixes.map { find(extractor, it) }.firstOrNull { it >= 0 } ?: throw IOException("iz yok: ${prefixes.toList()}")
                val format = extractor.getTrackFormat(index)
                return MediaTrack(extractor, index, format, mp4Start(context, uri, format.int(MediaFormat.KEY_TRACK_ID)))
            } catch (e: Exception) {
                extractor.release()
                throw e
            }
        }

        private fun find(extractor: MediaExtractor, prefix: String): Int = (0 until extractor.trackCount).firstOrNull { i ->
            extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME).orEmpty().startsWith(prefix)
        } ?: -1

        /** Dosya ikinci kez açılamıyorsa ya da başlangıç yazmıyorsa null; iz yine kullanılır. */
        private fun mp4Start(context: Context, uri: Uri, trackId: Int): Long? = try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { file ->
                firstSampleUs(file.statSize, trackId) { position, into -> Os.pread(file.fileDescriptor, into, 0, into.size, position) }
            }
        } catch (_: Exception) {
            null
        }
    }
}

internal fun MediaFormat.int(key: String, default: Int = 0): Int = if (containsKey(key)) getInteger(key) else default
internal fun MediaFormat.long(key: String, default: Long = 0): Long = if (containsKey(key)) getLong(key) else default
