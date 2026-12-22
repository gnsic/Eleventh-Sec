package com.gnsic.eleventhsec.core.play

import com.gnsic.eleventhsec.core.time.FrameRate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FramePacerTest {
    /** [at] saniyesinde gösterilen [frame] karesi; ses o an [late] kare ilerideydi. */
    private class Shown(val at: Double, val frame: Int, val late: Int)

    /**
     * 60 Hz ekran ve saniyede [decodeFps] kare çözebilen bir çözücü benzetimi. Çözücü ya kaldığı
     * yerden sürer ya da hedeften önceki en yakın anahtar kareye ([gop] karede bir) atlar.
     */
    private fun simulate(
        rate: FrameRate, decodeFps: Double, gop: Int = 30, syncKnown: Boolean = true, drawMs: Double = 0.0, seconds: Int = 20,
    ): List<Shown> {
        val pacer = FramePacer(rate, 0) { from -> if (syncKnown) (from + gop - 1) / gop * gop else null }
        val out = ArrayList<Shown>()
        var decoded = 0
        var busyUntil = 0.0
        var target = 0
        var readyAt = 0.0
        fun ask(now: Double, frame: Int) {
            target = frame
            val from = maxOf(decoded, frame / gop * gop - 1)
            readyAt = now + (frame - from) / decodeFps
            decoded = frame
        }
        ask(0.0, pacer.next(0))
        for (tick in 0 until seconds * 60) {
            val now = tick / 60.0
            if (now < busyUntil) continue
            val clock = (now * rate.fps + 1e-6).toInt()
            if (now < readyAt) continue
            if (target > clock) continue
            out += Shown(now, target, clock - target)
            pacer.shown(target)
            busyUntil = now + drawMs / 1000
            ask(now, pacer.next(clock))
        }
        return out
    }

    @Test
    fun `yetisen cihazda her kare tam zamaninda ve bir kez gosterilir`() {
        for (rate in FrameRate.entries) {
            val shown = simulate(rate, decodeFps = 240.0)
            assertEquals((1 until 20 * rate.fps).toList(), shown.map { it.frame }.take(20 * rate.fps - 1))
            assertTrue("$rate", shown.all { it.late == 0 })
        }
    }

    @Test
    fun `cozucu yavassa goruntu donmaz ve ses goruntu farki birikmez`() {
        for (rate in listOf(FrameRate.FPS_30, FrameRate.FPS_60)) {
            for (speed in listOf(0.5, 0.66, 0.8, 0.95)) {
                val shown = simulate(rate, rate.fps * speed, gop = rate.fps)
                val gaps = shown.zipWithNext { a, b -> b.at - a.at }
                val what = "$rate hız=$speed: ${shown.size} görüntü, en uzun ara ${gaps.max()}, en büyük gecikme ${shown.maxOf { it.late }}"
                assertTrue(what, shown.size >= 20 * 5)
                assertTrue(what, gaps.max() <= 1.1)
                assertTrue(what, shown.maxOf { it.late } <= rate.fps * 45 / 100)
                assertTrue(what, shown.zipWithNext().all { (a, b) -> b.frame > a.frame })
            }
        }
    }

    @Test
    fun `anahtar kareler bilinmiyorsa da goruntu ilerler`() {
        val shown = simulate(FrameRate.FPS_30, decodeFps = 20.0, syncKnown = false)
        assertTrue("${shown.size}", shown.size >= 20 * 2)
        assertTrue(shown.zipWithNext().all { (a, b) -> b.frame > a.frame })
    }

    @Test
    fun `cizim yavassa kare atlanir ama fark kucuk kalir`() {
        val shown = simulate(FrameRate.FPS_60, decodeFps = 1_000.0, drawMs = 45.0)
        assertTrue("${shown.size}", shown.size >= 20 * 14)
        assertTrue("${shown.maxOf { it.late }}", shown.maxOf { it.late } <= 6)
    }

    @Test
    fun `tek seferlik takilmadan sonra atlayarak toparlar`() {
        // 60 fps görüntüyü 60 Hz ekran ancak kare atlayarak yakalayabilir.
        val pacer = FramePacer(FrameRate.FPS_60, 100) { null }
        var shown = 100
        var clock = 106
        repeat(12) {
            val next = pacer.next(clock)
            clock++
            if (next <= clock) {
                shown = next
                pacer.shown(next)
            }
        }
        assertTrue("ses $clock, görüntü $shown", clock - shown <= 1)
    }
}
