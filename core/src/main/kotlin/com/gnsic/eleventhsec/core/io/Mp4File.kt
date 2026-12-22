package com.gnsic.eleventhsec.core.io

import java.nio.ByteBuffer

/*
 * MP4 dosyası iç içe kutulardan oluşur: 4 bayt boy, 4 bayt tür, sonra içerik. Buradaki işlevler dosyanın
 * tamamını değil, yalnızca gereken kutuları okur; `read` verilen konumdan en çok dizi boyu kadar bayt okur.
 */

/**
 * MP4 dosyası sonuna kadar yazılmış mı? Dizin (`moov`) yerinde olmalı ve son kutu tam dosyanın sonunda bitmeli.
 *
 * Android 10'un yazıcısı dolu diskte hiçbir hata bildirmeden yarım dosya bıraktığı için gereklidir.
 */
fun isWholeMp4(size: Long, read: (position: Long, into: ByteArray) -> Unit): Boolean {
    val boxes = Boxes(read).between(0, size).toList()
    return boxes.any { it.type == "moov" } && boxes.last().end == size
}

/**
 * [trackId] izinin ilk örneğinin sunum zamanı, µs; dosya MP4 değilse ya da dizini anlaşılmıyorsa null.
 *
 * Kırpılmış dosyalarda eksidir: baştaki örnekler gösterilmez, yalnızca sonrakileri çözmek için durur. Bunu ve geç
 * başlayan izleri düzenleme listesi (`elst`) söyler; Android 10 listeyi görüntüde uygulamaz.
 */
fun firstSampleUs(size: Long, trackId: Int, read: (position: Long, into: ByteArray) -> Unit): Long? = Boxes(read).run {
    val movie = between(0, size).firstOrNull { it.type == "moov" } ?: return null
    // Parçalı dosyada ilk örneğin gösterim gecikmesi dizinde yazmaz.
    if (movie.find("mvex") != null) return null
    val track = movie.children().firstOrNull { it.type == "trak" && it.find("tkhd")?.identity() == trackId } ?: return null
    val ticks = track.find("mdia/mdhd")?.identity() ?: return null
    val movieTicks = movie.find("mvhd")?.identity() ?: return null
    if (ticks <= 0 || movieTicks <= 0) return null
    val offset = track.find("mdia/minf/stbl/ctts")?.let { if (it.int(4) > 0) it.int(12) else 0 } ?: 0
    val list = track.find("edts/elst") ?: return offset * 1_000_000L / ticks
    val count = list.int(4)
    if (count !in 1..2) return null

    // Başta boşluk olabilir (iz geç başlar); asıl girdi, izin hangi anından başlanacağını söyler.
    val wide = list.isWide()
    fun duration(entry: Int) = if (wide) list.long(8 + entry * 20) else list.int(8 + entry * 12).toLong()
    fun from(entry: Int) = if (wide) list.long(16 + entry * 20) else list.int(12 + entry * 12).toLong()
    val late = from(0) == EMPTY
    val start = when {
        !late -> from(0)
        count == 2 -> from(1)
        else -> 0
    }
    (offset - start) * 1_000_000 / ticks + if (late) duration(0) * 1_000_000 / movieTicks else 0
}

/** Kutunun boyu ve türü. */
private const val HEADER = 8

/** `elst` girdisinde "bu sürede gösterilecek bir şey yok". */
private const val EMPTY = -1L

/** İçeriği [from] ile [end] arasında duran kutu. */
private class Box(val type: String, val from: Long, val end: Long)

private class Boxes(private val read: (position: Long, into: ByteArray) -> Unit) {
    /** Art arda duran kutular; bozuk bir boyda durur. */
    fun between(from: Long, end: Long): Sequence<Box> = generateSequence(box(from, end)) { box(it.end, end) }

    private fun box(at: Long, end: Long): Box? {
        if (end - at < HEADER) return null
        val header = bytes(at, HEADER + Long.SIZE_BYTES)
        val short = header.getInt(0).toLong() and 0xFFFFFFFFL
        val length = when (short) {
            0L -> end - at // sonuna kadar
            1L -> header.getLong(HEADER)
            else -> short
        }
        if (length !in HEADER..end - at) return null
        return Box(String(header.array(), 4, 4, Charsets.ISO_8859_1), at + if (short == 1L) HEADER * 2 else HEADER, at + length)
    }

    fun Box.children(): Sequence<Box> = between(from, end)

    fun Box.find(path: String): Box? =
        path.split('/').fold(this as Box?) { box, type -> box?.children()?.firstOrNull { it.type == type } }

    fun Box.int(offset: Int): Int = bytes(from + offset, Int.SIZE_BYTES).getInt(0)

    fun Box.long(offset: Int): Long = bytes(from + offset, Long.SIZE_BYTES).getLong(0)

    /** Zamanlar 64 bit mi yazılmış? */
    fun Box.isWide(): Boolean = int(0) ushr 24 == 1

    /** Oluşturma ve değişiklik zamanından sonraki sayı: `tkhd` için izin numarası, `mvhd` ve `mdhd` için saniyedeki tik. */
    fun Box.identity(): Int = int(if (isWide()) 20 else 12)

    private fun bytes(at: Long, count: Int): ByteBuffer = ByteBuffer.wrap(ByteArray(count).also { read(at, it) })
}
