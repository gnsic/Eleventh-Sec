package com.gnsic.eleventhsec.core.audio

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class PeaksTest {
    @Test
    fun `her aralikta en yuksek tepe`() {
        val random = Random(3)
        val data = ByteArray(5_000) { random.nextInt(256).toByte() }
        val peaks = Peaks(data)
        repeat(2_000) {
            val from = random.nextInt(-50, 5_100)
            val to = from + random.nextInt(1, 5_000)
            val expected = (maxOf(from, 0) until minOf(to, 5_000)).maxOfOrNull { data[it].toInt() and 255 } ?: 0
            assertEquals("$from..$to", expected, peaks.max(from, to))
        }
        assertEquals(0, Peaks(ByteArray(0)).max(0, 10))
        assertEquals(0, peaks.max(10, 10))
    }

    @Test
    fun `kodlayici gecikmesi yuzunden eksi baslayan parca`() {
        val builder = PeakBuilder()
        // 48 kHz'de tepe başına 400 örnek; ilk 800 örnek sıfırdan önce.
        val data = ShortArray(1_600) { if (it < 800) 32767 else 16384 }
        builder.add(PcmChunk(-800, data, 1_600, 48_000, 1))
        assertEquals(listOf(127, 127), builder.toByteArray().map { it.toInt() and 255 })
    }
}
