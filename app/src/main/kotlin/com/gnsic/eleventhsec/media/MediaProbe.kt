package com.gnsic.eleventhsec.media

import android.content.Context
import android.graphics.ImageDecoder
import android.media.MediaFormat
import android.net.Uri
import android.provider.OpenableColumns
import com.gnsic.eleventhsec.core.model.Asset
import com.gnsic.eleventhsec.core.model.AssetKind
import java.io.IOException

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

    private fun timed(context: Context, uri: Uri, blank: Asset): Asset? =
        MediaTrack.open(context, uri, MediaTrack.VIDEO, MediaTrack.AUDIO).use { track ->
            val format = track.format
            if (track.durationUs <= 0) return null
            if (format.getString(MediaFormat.KEY_MIME)!!.startsWith(MediaTrack.AUDIO)) {
                return blank.copy(kind = AssetKind.AUDIO, durationUs = track.durationUs, hasAudio = true)
            }
            val rotation = Math.floorMod(format.int(MediaFormat.KEY_ROTATION), 360)
            val width = format.int(MediaFormat.KEY_WIDTH)
            val height = format.int(MediaFormat.KEY_HEIGHT)
            if (width <= 0 || height <= 0) return null
            blank.copy(
                kind = AssetKind.VIDEO,
                durationUs = track.durationUs,
                width = if (rotation % 180 == 0) width else height,
                height = if (rotation % 180 == 0) height else width,
                rotation = rotation,
                hasAudio = track.fileHas(MediaTrack.AUDIO),
                frameDurationUs = frameDuration(track),
            )
        }

    /** İlk karelerin gerçek zaman damgalarından ortanca aralık; üstbilgideki hız sık sık yuvarlanmıştır. */
    private fun frameDuration(track: MediaTrack): Long {
        val times = ArrayList<Long>(SAMPLES)
        while (times.size < SAMPLES && !track.ended) {
            times += track.timeUs
            track.advance()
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
