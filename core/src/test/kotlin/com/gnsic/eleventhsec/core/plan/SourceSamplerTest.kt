package com.gnsic.eleventhsec.core.plan

import com.gnsic.eleventhsec.core.time.FrameRate
import com.gnsic.eleventhsec.core.time.FrameRate.FPS_24
import com.gnsic.eleventhsec.core.time.FrameRate.FPS_30
import com.gnsic.eleventhsec.core.time.FrameRate.FPS_60
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.floor
import kotlin.math.roundToLong
import kotlin.random.Random

class SourceSamplerTest {
    /** Gerçek dosyalardaki gibi yuvarlanmış zaman damgaları: µs, 90 kHz (MP4/TS) ya da ms (WebM). */
    private fun pts(fps: Double, count: Int, tick: Double) =
        LongArray(count) { (floor(it / fps * 1e6 / tick + 0.5) * tick).roundToLong() }

    private val ticks = listOf(1.0, 1e6 / 90_000, 1000.0)

    private fun picks(fps: Double, rate: FrameRate, frames: Int, speed: Int = 100, tick: Double = 1.0): List<Int> {
        val pts = pts(fps, (frames * fps / rate.fps * speed / 100).toInt() + 50, tick)
        val tolerance = SourceSampler.toleranceUs((1e6 / fps).roundToLong(), speed, rate)
        return List(frames) { SourceSampler.pick(pts, pts.size, SourceSampler.timeUs(it.toLong() * speed, rate) + tolerance) }
    }

    @Test
    fun `ayni kare hizinda her kaynak karesi tam bir kez gosterilir`() {
        for (rate in FrameRate.entries) for (tick in ticks) {
            assertEquals("$rate $tick", List(20_000) { it }, picks(rate.fps.toDouble(), rate, 20_000, tick = tick))
        }
    }

    @Test
    fun `tam katlarda secim titremez`() {
        for (tick in ticks) {
            assertEquals(List(20_000) { it * 2 }, picks(60.0, FPS_30, 20_000, tick = tick))
            assertEquals(List(20_000) { it / 2 }, picks(30.0, FPS_60, 20_000, tick = tick))
            assertEquals(List(20_000) { it * 4 }, picks(120.0, FPS_30, 20_000, tick = tick))
            assertEquals(List(5_000) { it * 5 }, picks(120.0, FPS_24, 5_000, tick = tick))
            assertEquals(List(5_000) { it * 8 }, picks(240.0, FPS_30, 5_000, tick = 1.0))
        }
    }

    @Test
    fun `ntsc kaynakta kare atlanmaz yalnizca 1001 karede bir tekrar olur`() {
        for ((fps, rate) in listOf(30_000 / 1001.0 to FPS_30, 24_000 / 1001.0 to FPS_24, 60_000 / 1001.0 to FPS_60)) {
            val steps = picks(fps, rate, 20_000).zipWithNext { a, b -> b - a }
            assertEquals(setOf(0, 1), steps.toSet())
            assertTrue("tekrar sayısı: ${steps.count { it == 0 }}", steps.count { it == 0 } in 19..20)
        }
    }

    @Test
    fun `farkli hizlarda sira bozulmaz ve kare atlanmaz`() {
        for ((fps, rate) in listOf(24.0 to FPS_60, 25.0 to FPS_30, 24.0 to FPS_30, 50.0 to FPS_60, 23.976 to FPS_30)) {
            val p = picks(fps, rate, 5_000)
            assertEquals("ilk kare", 0, p.first())
            assertTrue("$fps→$rate", p.zipWithNext { a, b -> b - a }.all { it in 0..1 })
            assertEquals("süre korunur", 5_000 * fps / rate.fps, p.last().toDouble(), 1.5)
        }
    }

    @Test
    fun `degisken hizli telefon videosunda titreme kare atlatmaz`() {
        val random = Random(7)
        val pts = LongArray(5_000) { maxOf(0, it * 33_333L + random.nextLong(-7_000, 7_001)) }.sortedArray()
        val tolerance = SourceSampler.toleranceUs(33_333, 100, FPS_30)
        val picks = List(5_000) { SourceSampler.pick(pts, pts.size, SourceSampler.timeUs(it * 100L, FPS_30) + tolerance) }
        assertEquals(List(5_000) { it }, picks)
    }

    @Test
    fun `hizlandirilmis ve yavaslatilmis klip dogru kareyi secer`() {
        assertEquals(List(3_000) { it * 2 }, picks(30.0, FPS_30, 3_000, speed = 200))
        assertEquals(List(3_000) { it / 2 }, picks(30.0, FPS_30, 3_000, speed = 50))
        assertEquals(List(3_000) { it / 4 }, picks(30.0, FPS_30, 3_000, speed = 25))
        val odd = picks(30.0, FPS_30, 3_000, speed = 133).zipWithNext { a, b -> b - a }
        assertEquals(setOf(1, 2), odd.toSet())
    }

    @Test
    fun `ilk kareden once ilk kare sondan sonra son kare tutulur`() {
        val pts = longArrayOf(50_000, 83_333, 116_667)
        assertEquals(0, SourceSampler.pick(pts, pts.size, 0))
        assertEquals(2, SourceSampler.pick(pts, pts.size, 9_000_000))
    }
}
