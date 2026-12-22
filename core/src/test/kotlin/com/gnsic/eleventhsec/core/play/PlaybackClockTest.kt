package com.gnsic.eleventhsec.core.play

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class PlaybackClockTest {
    private val ms = 1_000_000L

    @Test
    fun `olcum gelmeden sifirda bekler`() {
        val clock = PlaybackClock()
        assertEquals(0L, clock.at(5_000 * ms))
        clock.update(5_000 * ms, 0)
        assertEquals("ses henüz başlamadı", 0L, clock.at(5_100 * ms))
    }

    @Test
    fun `olcumler arasinda gercek zamanla ilerler`() {
        val clock = PlaybackClock()
        clock.update(1_000 * ms, 480)
        assertEquals(480L, clock.at(1_000 * ms))
        assertEquals(480L + 4_800, clock.at(1_100 * ms))
    }

    @Test
    fun `titrek olcumlerde geri gitmez ve kayma birikmez`() {
        val clock = PlaybackClock()
        val random = Random(4)
        var last = 0L
        for (t in 1..20_000 step 8) {
            // Gerçek konum 48 örnek/ms; ölçüm ±5 ms titrer.
            if (t % 104 == 1) clock.update(t * ms, t * 48L + random.nextInt(-240, 241))
            val now = clock.at(t * ms)
            assertTrue("$t ms: $last → $now", now >= last)
            if (t > 1_000) assertTrue("$t ms sapma=${now - t * 48L}", abs(now - t * 48L) < 300)
            last = now
        }
    }

    @Test
    fun `kucuk duzeltmeler kare ritmini bozmaz`() {
        // 60 Hz ekranda 30 fps: her kare tam iki tazeleme görünmeli.
        val clock = PlaybackClock()
        val random = Random(9)
        val shown = ArrayList<Long>()
        for (i in 0 until 600) {
            val t = i * 16_666_667L
            if (i % 6 == 0) clock.update(t, t * 48 / ms + 400 + random.nextInt(-48, 49))
            shown += clock.at(t) / 1_600
        }
        val runs = shown.drop(60).groupingBy { it }.eachCount().values.drop(1).dropLast(1)
        assertTrue("tekrarlar: $runs", runs.count { it != 2 } <= 1)
    }

    @Test
    fun `buyuk ileri sicramada hemen yetisir`() {
        val clock = PlaybackClock()
        clock.update(0, 0)
        clock.update(100 * ms, 4_800)
        clock.update(200 * ms, 48_000)
        assertEquals(48_000L, clock.at(200 * ms))
    }

    @Test
    fun `ses takilirsa bekler sonra birlikte devam eder`() {
        val clock = PlaybackClock()
        clock.update(1_000 * ms, 48_000)
        // Ses 200 ms durmuş: saat geri gitmez, ses yetişene kadar bekler.
        clock.update(1_200 * ms, 48_000)
        val held = clock.at(1_200 * ms)
        assertTrue(held in 48_000..57_600)
        assertEquals(maxOf(held, 48_000L + 4_800), clock.at(1_300 * ms))
        assertEquals(48_000L + 19_200, clock.at(1_600 * ms))
    }
}
