package com.gnsic.eleventhsec.media

import android.content.Context
import android.graphics.ImageDecoder
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.OpenableColumns
import com.gnsic.eleventhsec.core.model.Asset
import com.gnsic.eleventhsec.core.model.AssetKind
import java.io.IOException

/** Dosyadaki ilk [prefix] ("video/" ya da "audio/") izinin sırası, yoksa -1. */
internal fun MediaExtractor.findTrack(prefix: String): Int =
    (0 until trackCount).firstOrNull { getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith(prefix) } ?: -1

/** [uri] dosyasını açar ve [prefix] izini seçer; iz yoksa [IOException] fırlatır. */
internal fun openTrack(context: Context, uri: Uri, prefix: String): Pair<MediaExtractor, MediaFormat> {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(context, uri, null)
        val track = extractor.findTrack(prefix)
        if (track < 0) throw IOException("$prefix izi yok")
        extractor.selectTrack(track)
        return extractor to extractor.getTrackFormat(track)
    } catch (e: Exception) {
        extractor.release()
        throw e
    }
}

internal fun MediaFormat.int(key: String, default: Int = 0): Int = if (containsKey(key)) getInteger(key) else default
internal fun MediaFormat.long(key: String, default: Long = 0): Long = if (containsKey(key)) getLong(key) else default

/** Seçilen dosyanın türünü, boyutunu, süresini ve kare süresini okur. */
object MediaProbe {
    /** Desteklenmeyen ya da okunamayan dosyada null. Dosya okuduğu için arka planda çağrılmalı. */
    fun probe(context: Context, uri: Uri): Asset? {
        val blank = Asset(id = 0, uri = uri.toString(), name = displayName(context, uri), kind = AssetKind.VIDEO)
        val type = context.contentResolver.getType(uri).orEmpty()
        val probes = listOf(::timed, ::image)
        for (probe in if (type.startsWith("image/")) probes.reversed() else probes) {
            try {
                probe(context, uri, blank)?.let { return it }
            } catch (_: IOException) {
            } catch (_: SecurityException) {
            } catch (_: IllegalArgumentException) {
            } catch (_: IllegalStateException) {
            }
        }
        return null
    }

    private fun timed(context: Context, uri: Uri, blank: Asset): Asset? {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            val audio = extractor.findTrack("audio/")
            val video = extractor.findTrack("video/")
            if (video < 0) {
                if (audio < 0) return null
                val duration = extractor.getTrackFormat(audio).long(MediaFormat.KEY_DURATION)
                return blank.copy(kind = AssetKind.AUDIO, durationUs = duration, hasAudio = true).takeIf { duration > 0 }
            }
            val format = extractor.getTrackFormat(video)
            val rotation = Math.floorMod(format.int(MediaFormat.KEY_ROTATION), 360)
            val width = format.int(MediaFormat.KEY_WIDTH)
            val height = format.int(MediaFormat.KEY_HEIGHT)
            val duration = format.long(MediaFormat.KEY_DURATION)
            if (width <= 0 || height <= 0 || duration <= 0) return null
            extractor.selectTrack(video)
            return blank.copy(
                kind = AssetKind.VIDEO,
                durationUs = duration,
                width = if (rotation % 180 == 0) width else height,
                height = if (rotation % 180 == 0) height else width,
                rotation = rotation,
                hasAudio = audio >= 0,
                frameDurationUs = frameDuration(extractor),
            )
        } finally {
            extractor.release()
        }
    }

    /** İlk karelerin gerçek zaman damgalarından ortanca aralık; üstbilgideki hız sık sık yuvarlanmıştır. */
    private fun frameDuration(extractor: MediaExtractor): Long {
        val times = ArrayList<Long>(SAMPLES)
        while (times.size < SAMPLES && extractor.sampleTime >= 0) {
            times += extractor.sampleTime
            if (!extractor.advance()) break
        }
        val gaps = times.sorted().zipWithNext { a, b -> b - a }.filter { it > 0 }.sorted()
        return if (gaps.isEmpty()) 0 else gaps[gaps.size / 2]
    }

    private fun image(context: Context, uri: Uri, blank: Asset): Asset? {
        var asset: Asset? = null
        try {
            ImageDecoder.decodeDrawable(ImageDecoder.createSource(context.contentResolver, uri)) { _, info, _ ->
                asset = blank.copy(kind = AssetKind.IMAGE, width = info.size.width, height = info.size.height)
                // Yalnızca başlık gerekiyordu; pikselleri çözmeden çık.
                throw HeaderOnly
            }
        } catch (_: HeaderOnly) {
        }
        return asset
    }

    private object HeaderOnly : RuntimeException() {
        private fun readResolve(): Any = HeaderOnly
        override fun fillInStackTrace(): Throwable = this
    }

    private fun displayName(context: Context, uri: Uri): String {
        if (uri.scheme == "content") {
            try {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0)?.let { name -> return name }
                }
            } catch (_: RuntimeException) {
                // Ad yalnızca gösterim içindir; sağlayıcı vermiyorsa adresin sonu kullanılır.
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/').orEmpty()
    }

    private const val SAMPLES = 32
}
