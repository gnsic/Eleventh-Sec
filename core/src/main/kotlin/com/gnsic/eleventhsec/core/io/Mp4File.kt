package com.gnsic.eleventhsec.core.io

import java.nio.ByteBuffer

/**
 * MP4 dosyası sonuna kadar yazılmış mı? En üstteki kutular gezilir: dizin (`moov`) yerinde olmalı ve son
 * kutu tam dosyanın sonunda bitmeli. [read] verilen konumdan en çok dizi boyu kadar bayt okur.
 *
 * Android 10'un yazıcısı dolu diskte hiçbir hata bildirmeden yarım dosya bıraktığı için gereklidir.
 */
fun isWholeMp4(size: Long, read: (position: Long, into: ByteArray) -> Unit): Boolean {
    var position = 0L
    var indexed = false
    val header = ByteArray(HEADER + Long.SIZE_BYTES)
    while (position < size) {
        if (size - position < HEADER) return false
        read(position, header)
        val bytes = ByteBuffer.wrap(header)
        val length = when (val short = bytes.getInt(0).toLong() and 0xFFFFFFFFL) {
            0L -> size - position // dosyanın sonuna kadar
            1L -> bytes.getLong(HEADER)
            else -> short
        }
        if (length !in HEADER..size - position) return false
        if (String(header, 4, 4, Charsets.ISO_8859_1) == "moov") indexed = true
        position += length
    }
    return indexed
}

/** Kutunun boyu ve türü. */
private const val HEADER = 8
