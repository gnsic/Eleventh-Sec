package com.gnsic.eleventhsec.core.io

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Assert.assertEquals
import org.junit.Test

/** Android 10'un yazıcısı dolu diskte hata vermeden yarım dosya bırakır; bunu dosyanın kendisinden anlamalıyız. */
class Mp4FileTest {
    private fun file(write: DataOutputStream.() -> Unit): ByteArray =
        ByteArrayOutputStream().also { DataOutputStream(it).write() }.toByteArray()

    private fun DataOutputStream.box(type: String, content: Int, declared: Int = content + 8) {
        writeInt(declared)
        writeBytes(type)
        write(ByteArray(content))
    }

    private fun isWhole(bytes: ByteArray) = isWholeMp4(bytes.size.toLong()) { position, into ->
        bytes.copyInto(into, 0, position.toInt(), minOf(position.toInt() + into.size, bytes.size))
    }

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
}
