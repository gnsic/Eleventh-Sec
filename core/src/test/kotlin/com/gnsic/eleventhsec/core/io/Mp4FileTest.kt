package com.gnsic.eleventhsec.core.io

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Assert.assertEquals
import org.junit.Test

/** Android 10'un eksiklerini dosyanın kendisinden tamamlarız: dolu diskte kalan yarım dosya, yok sayılan düzenleme listesi. */
class Mp4FileTest {
    private fun file(write: DataOutputStream.() -> Unit): ByteArray =
        ByteArrayOutputStream().also { DataOutputStream(it).write() }.toByteArray()

    private fun DataOutputStream.box(type: String, content: Int, declared: Int = content + 8) {
        writeInt(declared)
        writeBytes(type)
        write(ByteArray(content))
    }

    private fun reading(bytes: ByteArray) = { position: Long, into: ByteArray ->
        bytes.copyInto(into, 0, position.toInt(), minOf(position.toInt() + into.size, bytes.size))
        Unit
    }

    private fun isWhole(bytes: ByteArray) = isWholeMp4(bytes.size.toLong(), reading(bytes))

    @Test
    fun wholeFileHasItsIndexAndEndsWithABox() {
        assertEquals(true, isWhole(file { box("ftyp", 16); box("mdat", 1000); box("moov", 200) }))
        assertEquals("dizin başta da olabilir", true, isWhole(file { box("ftyp", 16); box("moov", 200); box("free", 0); box("mdat", 1000) }))
    }

    @Test
    fun hugeMediaUsesA64BitLength() {
        val bytes = file {
            box("ftyp", 16)
            writeInt(1)
            writeBytes("mdat")
            writeLong(16 + 500L)
            write(ByteArray(500))
            box("moov", 200)
        }
        assertEquals(true, isWhole(bytes))
    }

    @Test
    fun cutFileIsNotWhole() {
        val whole = file { box("ftyp", 16); box("mdat", 1000); box("moov", 200) }
        // Disk tam bir kutunun sonunda dolsa bile dizin eksiktir; dizinin içinde dolsa kutu taşar.
        for (size in 0 until whole.size) assertEquals("$size bayt", false, isWhole(whole.copyOf(size)))
    }

    @Test
    fun mediaWhoseLengthWasNeverWrittenIsNotWhole() {
        assertEquals(false, isWhole(file { box("ftyp", 16); box("mdat", 1000, declared = 0) }))
        assertEquals(false, isWhole(file { box("ftyp", 16); box("mdat", 1000, declared = 4); box("moov", 200) }))
    }

    // --- düzenleme listesi

    private fun DataOutputStream.box(type: String, write: DataOutputStream.() -> Unit) {
        val content = file(write)
        writeInt(content.size + 8)
        writeBytes(type)
        write(content)
    }

    /** Oluşturma ve değişiklik zamanından sonra [value] gelir: `mvhd` ve `mdhd` için saniyedeki tik, `tkhd` için iz numarası. */
    private fun DataOutputStream.header(type: String, value: Int, long: Boolean) = box(type) {
        writeInt(if (long) 1 shl 24 else 0)
        repeat(2) { if (long) writeLong(7) else writeInt(7) }
        writeInt(value)
        write(ByteArray(60))
    }

    private fun DataOutputStream.track(id: Int, ticks: Int, edits: List<Pair<Long, Long>>?, firstOffset: Int?, long: Boolean) = box("trak") {
        header("tkhd", id, long)
        if (edits != null) box("edts") {
            box("elst") {
                writeInt(if (long) 1 shl 24 else 0)
                writeInt(edits.size)
                for ((duration, from) in edits) {
                    if (long) writeLong(duration) else writeInt(duration.toInt())
                    if (long) writeLong(from) else writeInt(from.toInt())
                    writeInt(1 shl 16)
                }
            }
        }
        box("mdia") {
            header("mdhd", ticks, long)
            box("minf") {
                box("vmhd", 12)
                box("stbl") {
                    box("stsd", 40)
                    if (firstOffset != null) box("ctts") {
                        writeInt(0)
                        writeInt(2)
                        for (value in listOf(1, firstOffset, 5, 99)) writeInt(value)
                    }
                }
            }
        }
    }

    /** 1. iz görüntü (15360 tik, ilk kare 2 kare gecikmeli), 2. iz 48 kHz ses. */
    private fun movie(
        video: List<Pair<Long, Long>>?, audio: List<Pair<Long, Long>>? = null, long: Boolean = false, fragmented: Boolean = false,
    ) = file {
        box("ftyp", 16)
        box("mdat", 1000)
        box("moov") {
            header("mvhd", 1000, long)
            track(1, 15_360, video, 1024, long)
            track(2, 48_000, audio, null, long)
            if (fragmented) box("mvex", 32)
        }
    }

    private fun first(bytes: ByteArray, track: Int = 1) = firstSampleUs(bytes.size.toLong(), track, reading(bytes))

    @Test
    fun trimmedTracksStartBeforeZero() {
        for (long in listOf(false, true)) {
            val bytes = movie(video = listOf(3100L to 8704L), audio = listOf(3001L to 27_968L), long = long)
            assertEquals("yarım saniyelik gizli baş", -500_000L, first(bytes, 1))
            assertEquals(-582_666L, first(bytes, 2))
        }
    }

    @Test
    fun orderDelayAloneIsNotATrim() = assertEquals(0L, first(movie(listOf(3000L to 1024L))))

    @Test
    fun trackCanStartLate() {
        assertEquals(100_000L, first(movie(listOf(100L to -1L, 3000L to 1024L))))
        assertEquals("yalnızca boşluk yazılmış", 100_000L + 66_666, first(movie(listOf(100L to -1L))))
    }

    @Test
    fun withoutAnEditListOnlyTheOrderDelayRemains() {
        assertEquals(66_666L, first(movie(null), 1))
        assertEquals(0L, first(movie(null), 2))
    }

    @Test
    fun filesThatCannotBeUnderstoodAreLeftToAndroid() {
        assertEquals("iz yok", null, first(movie(listOf(3000L to 1024L)), track = 3))
        assertEquals("parçalı dosyada ilk örneğin yeri dizinde yazmaz", null, first(movie(listOf(3000L to 0L), fragmented = true)))
        // Android'in sonraki sürümleri de ikiden uzun listeyi uygulamaz.
        assertEquals(null, first(movie(listOf(100L to -1L, 1000L to 0L, 1000L to 90_000L))))
        assertEquals("MP4 değil", null, first(ByteArray(5000) { it.toByte() }))
    }

    @Test
    fun brokenIndexNeverThrows() {
        val whole = movie(listOf(100L to -1L, 3000L to 1024L), listOf(3001L to 27_968L), long = true)
        for (size in whole.indices) first(whole.copyOf(size))
        for (i in whole.indices) for (value in listOf(0, 0x7F, 0xFF)) first(whole.copyOf().also { it[i] = value.toByte() })
    }
}
