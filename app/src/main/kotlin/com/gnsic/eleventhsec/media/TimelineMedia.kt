package com.gnsic.eleventhsec.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.LruCache
import com.gnsic.eleventhsec.core.audio.PeakBuilder
import com.gnsic.eleventhsec.core.audio.Peaks
import com.gnsic.eleventhsec.core.model.Asset
import com.gnsic.eleventhsec.core.model.AssetKind
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread
import kotlin.concurrent.withLock

/**
 * Çizelgedeki küçük resimler ve dalga formları. Sorgular beklemez: hazır değilse null döner, arka
 * planda üretilir ve [onReady] ana iş parçacığında çağrılır. En son istenen (ekranda görünen) önce
 * üretilir, sonuç diske önbelleklenir, [paused] iken (oynatma) iş yapılmaz.
 */
class TimelineMedia(private val context: Context, private val thumbHeight: Int, private val onReady: () -> Unit) : AutoCloseable {
    private data class ThumbKey(val asset: Asset, val second: Int)

    private val main = Handler(Looper.getMainLooper())
    private val notify = Runnable { onReady() }
    private val folder = File(context.cacheDir, "timeline")

    private val lock = ReentrantLock()
    private val changed = lock.newCondition()

    // Kilit altında
    private val thumbQueue = LinkedHashSet<ThumbKey>()
    private val waveQueue = LinkedHashSet<Asset>()
    private val failed = HashSet<Any>()
    private var closed = false

    // Ana iş parçacığı; yalnızca onReady öncesinde main.post ile doldurulur
    private val thumbs = object : LruCache<ThumbKey, Bitmap>(THUMB_BYTES) {
        override fun sizeOf(key: ThumbKey, value: Bitmap) = value.allocationByteCount
    }
    private val waves = HashMap<Asset, Peaks>()

    var paused = false
        set(value) = lock.withLock {
            field = value
            changed.signalAll()
        }

    init {
        worker("timeline-thumbs", thumbQueue, ::makeThumb)
        worker("timeline-waves", waveQueue, ::makeWave)
    }

    /**
     * Ekranda aynı anda en çok [count] küçük resim görünebiliyor; hepsi bellekte durabilmeli. Yoksa biri
     * üretilirken görünen bir başkası atılır ve iş, uygulama boştayken de bitmez.
     */
    fun reserve(count: Int) = thumbs.resize(maxOf(THUMB_BYTES, count * thumbHeight * thumbHeight * WIDEST_BYTES))

    /** Videonun [second] saniyesine en yakın kare; görselde [second] 0 olmalı. */
    fun thumbnail(asset: Asset, second: Int): Bitmap? {
        val key = ThumbKey(asset, second)
        return thumbs.get(key) ?: null.also { enqueue(thumbQueue, key) }
    }

    /** Dosyanın sesi; uzun dosyalarda çözüldükçe uzar. */
    fun wave(asset: Asset): Peaks? = waves[asset] ?: null.also { enqueue(waveQueue, asset) }

    /** Yeniden bağlanan dosyalar tekrar denensin. */
    fun retry() = lock.withLock { failed.clear() }

    private fun <T : Any> enqueue(queue: LinkedHashSet<T>, item: T): Unit = lock.withLock {
        if (closed || item in failed) return
        // Sona alınır: en son istenen ilk üretilir.
        queue.remove(item)
        queue.add(item)
        if (queue.size > MAX_QUEUE) queue.remove(queue.first())
        changed.signalAll()
    }

    private fun <T : Any> worker(name: String, queue: LinkedHashSet<T>, make: (T) -> Unit) = thread(name = name) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        while (true) {
            val item = lock.withLock {
                while (!closed && (paused || queue.isEmpty())) changed.await()
                if (closed) return@thread
                queue.last().also(queue::remove)
            }
            try {
                make(item)
            } catch (_: Exception) {
                lock.withLock { failed.add(item) }
            }
        }
    }

    private fun publish(store: () -> Unit) {
        main.post(store)
        main.removeCallbacks(notify)
        main.post(notify)
    }

    private fun makeThumb(key: ThumbKey) {
        val cached = File(folder, "${key.asset.fingerprint()}/${key.second}.jpg")
        val bitmap = BitmapFactory.decodeFile(cached.path) ?: extract(key).also { store(it, cached) }
        publish { thumbs.put(key, bitmap) }
    }

    /** Yer yoksa küçük resim yalnızca bellekte kalır; yarım dosya bırakılmaz. */
    private fun store(bitmap: Bitmap, file: File) {
        file.parentFile!!.mkdirs()
        val written = try {
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 80, it) }
        } catch (_: IOException) {
            false
        }
        if (!written) file.delete()
    }

    private fun extract(key: ThumbKey): Bitmap {
        val uri = Uri.parse(key.asset.uri)
        if (key.asset.kind == AssetKind.IMAGE) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                val height = minOf(thumbHeight, info.size.height)
                decoder.setTargetSize(maxOf(info.size.width * height / info.size.height, 1), height)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            // En yakın anahtar kare: tek kare çözülür, uzun videoda da hızlıdır.
            return retriever.getScaledFrameAtTime(
                key.second * 1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, thumbHeight * 4, thumbHeight,
            ) ?: throw IOException("küçük resim yok: ${key.asset.name}")
        } finally {
            retriever.release()
        }
    }

    private fun makeWave(asset: Asset) {
        val cached = File(folder, "${asset.fingerprint()}/wave")
        if (cached.exists()) {
            val peaks = Peaks(cached.readBytes())
            return publish { waves[asset] = peaks }
        }
        val builder = PeakBuilder()
        val feed = AudioFeed.open(context, Uri.parse(asset.uri)) ?: throw IOException("ses yok: ${asset.name}")
        feed.use {
            var shownAt = System.nanoTime()
            while (true) {
                builder.add(feed.next() ?: break)
                lock.withLock {
                    while (paused && !closed) changed.await()
                    if (closed) return
                }
                if (System.nanoTime() - shownAt > SHOW_EVERY_NS) {
                    val soFar = Peaks(builder.toByteArray())
                    publish { waves[asset] = soFar }
                    shownAt = System.nanoTime()
                }
            }
        }
        val bytes = builder.toByteArray()
        val peaks = Peaks(bytes)
        publish { waves[asset] = peaks }
        cached.parentFile!!.mkdirs()
        // Yarım dosya kalmasın diye önce geçici ada yazılır.
        val temp = File(cached.path + ".tmp")
        temp.writeBytes(bytes)
        temp.renameTo(cached)
    }

    private fun Asset.fingerprint(): String =
        MessageDigest.getInstance("SHA-256").digest("$uri|$durationUs|$width×$height|$thumbHeight".toByteArray())
            .take(12).joinToString("") { "%02x".format(it) }

    override fun close() = lock.withLock {
        closed = true
        changed.signalAll()
    }

    private companion object {
        const val THUMB_BYTES = 24 shl 20

        /** Piksel başına 4 bayt; en geniş küçük resmin eni boyunun 2,5 katı sayılır. */
        const val WIDEST_BYTES = 10
        const val MAX_QUEUE = 200
        const val SHOW_EVERY_NS = 500_000_000L
    }
}
