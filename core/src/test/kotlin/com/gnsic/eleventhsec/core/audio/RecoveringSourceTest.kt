package com.gnsic.eleventhsec.core.audio

import com.gnsic.eleventhsec.core.time.SAMPLE_RATE
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class RecoveringSourceTest {
    private var opened = 0
    private var closed = 0

    /** [failures] kez okumada bozulan kaynaklar verir, sonrakiler sağlamdır. */
    private fun source(failures: Int, reopens: (Int) -> Boolean = { true }): PcmSource {
        val signal = sine(330.0)
        fun open(): PcmSource? {
            if (opened > 0 && !reopens(opened)) return null.also { opened++ }
            val broken = opened++ < failures
            val reader = SourceReader(FakeFeed(48_000, 2, 48_000L * 60, signal = signal))
            return object : PcmSource {
                override fun read(index: Long, out: FloatArray, count: Int) {
                    if (broken && index >= 10_000) {
                        out.fill(9f)
                        throw IllegalStateException("kodek öldü")
                    }
                    reader.read(index, out, count)
                }

                override fun close() {
                    closed++
                }
            }
        }
        return RecoveringSource(open()!!, ::open)
    }

    private val sound = SourceReader(FakeFeed(48_000, 2, 48_000L * 60, signal = sine(330.0)))

    @Test
    fun `bozulan kaynak kaldigi yerden surer`() {
        val source = source(failures = 1)
        for (at in 0L until 40_000 step 1_000) assertArrayEquals("@$at", sound.readAll(at, 1_000), source.readAll(at, 1_000), 1e-3f)
        assertEquals(2, opened)
        assertEquals("ölen kapatıldı", 1, closed)
        source.close()
        assertEquals(2, closed)
    }

    @Test
    fun `yeniden acilamayan kaynak susar ve sonra yine denenir`() {
        val source = source(failures = 1, reopens = { it > 1 })
        assertArrayEquals(FloatArray(2_000), source.readAll(10_000, 1_000), 0f)
        assertArrayEquals("hemen denenmez", FloatArray(2_000), source.readAll(11_000, 1_000), 0f)
        assertEquals(2, opened)
        val later = 10_000L + SAMPLE_RATE
        assertArrayEquals(sound.readAll(later, 1_000), source.readAll(later, 1_000), 1e-3f)
    }

    @Test
    fun `hep bozulan kaynak sonunda birakilir`() {
        val source = source(failures = Int.MAX_VALUE)
        for (second in 1L..30) assertArrayEquals(FloatArray(2_000), source.readAll(second * SAMPLE_RATE, 1_000), 0f)
        assertEquals("ilki ve üç yeni deneme", 4, opened)
        assertEquals(4, closed)
    }
}
