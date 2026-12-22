package com.gnsic.eleventhsec.core.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.PI

class TimeStretcherTest {
    private fun source(signal: (Double, Int) -> Double) = SourceReader(FakeFeed(48_000, 2, 48_000L * 60, signal = signal))

    @Test
    fun `hiz degisince perde degismez`() {
        for (speed in listOf(25, 50, 75, 125, 150, 200, 400)) for (hz in listOf(110.0, 440.0, 1_500.0)) {
            val out = FloatArray(96_000)
            TimeStretcher(source(sine(hz)), speed, origin = 48_000).read(0, out, 48_000)
            val mono = out.left()
            val at = mono.amplitudeAt(hz)
            assertTrue("%$speed $hz Hz genlik=$at", at > 0.45)
            assertTrue("%$speed kaymış perde kalıntısı", mono.amplitudeAt(hz * speed / 100) < 0.05 || speed == 100)
        }
    }

    @Test
    fun `olaylar dogru zamanda duyulur ve kayma birikmez`() {
        // Kaynakta her tam saniyede 30 ms genişliğinde bir vuruş; çıktıda 100/hız saniyede bir duyulmalı.
        val beats: (Double, Int) -> Double = { t, _ ->
            val d = t - Math.rint(t)
            0.9 * exp(-d * d / (2 * 0.03 * 0.03)) * sin(2 * PI * 900 * d)
        }
        for (speed in listOf(25, 50, 133, 200, 300, 400)) {
            val seconds = 12
            val out = FloatArray(48_000 * seconds * 2)
            TimeStretcher(source(beats), speed, origin = 0).read(0, out, 48_000 * seconds)
            val mono = out.left()
            val spacing = 48_000.0 * 100 / speed
            var beat = 1
            while ((beat + 0.5) * spacing < mono.size) {
                val expected = beat * spacing
                var energy = 0.0
                var moment = 0.0
                for (i in (expected - spacing / 2).toInt() until (expected + spacing / 2).toInt()) {
                    val e = (mono[i] * mono[i]).toDouble()
                    energy += e
                    moment += e * i
                }
                assertTrue("%$speed $beat. vuruş duyulmuyor", energy > 20)
                val offMs = (moment / energy - expected) / 48
                // Arama payı kaynakta ±13 ms'dir; yavaşlatmada çıktıya oranla büyür ama birikmemeli.
                assertTrue("%$speed $beat. vuruş $offMs ms kaymış", abs(offMs) < maxOf(15.0, 1_000.0 / speed))
                beat++
            }
        }
    }

    @Test
    fun `parca parca okumak ayni sonucu verir`() {
        val whole = FloatArray(40_000)
        TimeStretcher(source(sine(300.0)), 150, 5_000).read(0, whole, 20_000)
        val stretcher = TimeStretcher(source(sine(300.0)), 150, 5_000)
        var at = 0
        for (n in generateSequence(1) { it * 3 % 1_999 + 1 }) {
            val count = minOf(n, 20_000 - at)
            val part = FloatArray(count * 2)
            stretcher.read(at.toLong(), part, count)
            assertArrayEquals(whole.copyOfRange(at * 2, (at + count) * 2), part, 0f)
            at += count
            if (at == 20_000) break
        }
    }

    @Test
    fun `klibin baslangicindan onceki ses duyulmaz`() {
        // Kaynağın ilk saniyesi yüksek ses, sonrası sessizlik; klip tam birinci saniyeden başlıyor.
        val before: (Double, Int) -> Double = { t, _ -> if (t < 1) 0.9 else 0.0 }
        for (speed in listOf(25, 50, 80, 200)) {
            val out = FloatArray(20_000)
            TimeStretcher(source(before), speed, origin = 48_000).read(0, out, 10_000)
            assertTrue("%$speed sızıntı=${out.rms()}", out.rms() == 0.0)
        }
    }

    @Test
    fun `ortadan baslamak sessizlik ya da patlama uretmez`() {
        val out = FloatArray(20_000)
        TimeStretcher(source(sine(440.0)), 80, 0).read(123_456, out, 10_000)
        val mono = out.left()
        assertTrue(mono.copyOfRange(0, 500).rms() > 0.3)
        assertTrue(mono.maxOf { abs(it) } < 0.6f)
    }
}
