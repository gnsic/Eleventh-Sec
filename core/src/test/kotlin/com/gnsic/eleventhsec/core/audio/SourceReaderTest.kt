package com.gnsic.eleventhsec.core.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

class SourceReaderTest {
    @Test
    fun `48 kHz kaynak bit duzeyinde aynen gecer`() {
        val random = Random(1)
        val samples = ShortArray(20_000) { random.nextInt(-32768, 32768).toShort() }
        val feed = object : PcmFeed {
            var done = false
            override fun seek(us: Long) { done = false }
            override fun next() = if (done) null else PcmChunk(0, samples, 10_000, 48_000, 2).also { done = true }
            override fun close() = Unit
        }
        val out = SourceReader(feed).readAll(0, 10_000)
        assertArrayEquals(FloatArray(20_000) { samples[it] / 32768f }, out, 0f)
    }

    @Test
    fun `her ornekleme hizinda ton yerinde ve saf kalir`() {
        for (rate in listOf(8_000, 11_025, 16_000, 22_050, 24_000, 32_000, 44_100, 48_000, 88_200, 96_000)) {
            val reader = SourceReader(FakeFeed(rate, 2, rate * 4L, signal = sine(1_000.0)))
            val out = reader.readAll(48_000, 48_000).left()
            var worst = 0.0
            for (i in out.indices) worst = maxOf(worst, abs(out[i] - 0.5 * sin(2 * PI * 1_000 * (48_000 + i) / 48_000.0)))
            assertTrue("$rate Hz hata=$worst", worst < 0.001)
        }
    }

    @Test
    fun `ornekleme hizi duserken tizler katlanmaz`() {
        val out = SourceReader(FakeFeed(96_000, 1, 96_000L * 2, signal = sine(30_000.0))).readAll(24_000, 24_000).left()
        assertTrue("artık=${out.rms()}", out.rms() < 0.001)
    }

    @Test
    fun `parca parca ve atlayarak okumak ayni ornekleri verir`() {
        for (rate in listOf(44_100, 48_000, 96_000)) {
            fun reader() = SourceReader(FakeFeed(rate, 2, rate * 10L, signal = sine(777.0)))
            val whole = reader().readAll(100_000, 60_000)
            val pieces = reader()
            val random = Random(5)
            var at = 0
            while (at < 60_000) {
                val n = minOf(random.nextInt(1, 3_000), 60_000 - at)
                val part = pieces.readAll(100_000L + at, n)
                assertArrayEquals("$rate @$at", whole.copyOfRange(at * 2, (at + n) * 2), part, 0f)
                at += n
            }
            val jumpy = reader()
            for (start in listOf(50_000, 3_000, 58_000, 0, 20_000)) {
                assertArrayEquals(whole.copyOfRange(start * 2, start * 2 + 2_000), jumpy.readAll(100_000L + start, 1_000), 0f)
            }
        }
    }

    @Test
    fun `sirali okumada yeniden arama yapilmaz`() {
        val feed = FakeFeed(44_100, 2, 44_100L * 30, signal = sine(440.0))
        val reader = SourceReader(feed)
        for (i in 0 until 1_000) reader.readAll(i * 960L, 960)
        assertEquals(1, feed.seeks)
    }

    @Test
    fun `kaynagin disi sessizliktir`() {
        val reader = SourceReader(FakeFeed(44_100, 2, 44_100, signal = { _, _ -> 0.5 }))
        assertEquals(0.0, reader.readAll(-5_000, 4_900).rms(), 0.0)
        assertEquals(0.0, reader.readAll(48_100, 5_000).rms(), 0.0)
        assertEquals(0.5, reader.readAll(20_000, 100)[7].toDouble(), 1e-3)
    }

    @Test
    fun `tek kanal iki yana dagilir cok kanal ikiye iner`() {
        val mono = SourceReader(FakeFeed(48_000, 1, 48_000, signal = { _, _ -> 0.25 })).readAll(1_000, 10)
        assertEquals(mono[4], mono[5], 0f)
        assertEquals(0.25, mono[4].toDouble(), 1e-3)
        // 5.1: yalnızca merkez kanal dolu; iki yana eşit gitmeli, taşmamalı.
        val center = SourceReader(FakeFeed(48_000, 6, 48_000, signal = { _, c -> if (c == 2) 1.0 else 0.0 })).readAll(1_000, 10)
        assertEquals(center[4], center[5], 0f)
        assertTrue(center[4] in 0.2f..0.5f)
        val full = SourceReader(FakeFeed(48_000, 6, 48_000, signal = { _, _ -> 1.0 })).readAll(1_000, 10)
        assertTrue("taşma yok: ${full[4]}", full[4] <= 1.0001f)
    }

    @Test
    fun `akis sifirdan sonra baslarsa oncesi sessizdir`() {
        val feed = object : PcmFeed {
            var at = 480L
            override fun seek(us: Long) { at = 480 }
            override fun next(): PcmChunk? = if (at >= 4_800) null else PcmChunk(at, ShortArray(960) { 16_384 }, 480, 48_000, 2).also { at += 480 }
            override fun close() = Unit
        }
        val out = SourceReader(feed).readAll(0, 1_000).left()
        assertEquals(0f, out[479], 0f)
        assertEquals(0.5f, out[480], 0f)
    }
}
