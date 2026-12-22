package com.gnsic.eleventhsec.core.time

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameRateTest {
    @Test
    fun `her kare 48 kHz seste tam sayida ornek kaplar`() {
        assertEquals(2000, FrameRate.FPS_24.samplesPerFrame)
        assertEquals(1600, FrameRate.FPS_30.samplesPerFrame)
        assertEquals(800, FrameRate.FPS_60.samplesPerFrame)
    }

    @Test
    fun `kare zaman kare donusumu saatler sonra bile kaymaz`() {
        for (rate in FrameRate.entries) {
            for (frame in listOf(0, 1, 2, 23, 24, 29, 59, 1001, 86_399, 5_184_000)) {
                assertEquals(frame, rate.usToFrame(rate.frameToUs(frame)))
                assertEquals(frame, rate.sampleToFrame(rate.frameToSample(frame)))
                assertEquals(frame - 1, rate.sampleToFrame(rate.frameToSample(frame) - 1))
            }
        }
    }

    @Test
    fun `mikrosaniye degeri en yakin tam sayidir ve hata birikmez`() {
        for (rate in FrameRate.entries) {
            for (frame in 0..200_000 step 7) {
                val exact = frame * 1_000_000.0 / rate.fps
                assertTrue(kotlin.math.abs(rate.frameToUs(frame) - exact) <= 0.5)
            }
        }
    }

    @Test
    fun `mp4 zaman olceginde kareler arasi fark her zaman esittir`() {
        // MediaMuxer görüntü izini 90 kHz ölçekle yazar; µs yuvarlaması bu ölçekte kaybolmalı.
        for (rate in FrameRate.entries) {
            val ticks = (0..10_000).map { (rate.frameToNs(it) / 1000 * 90_000 + 500_000) / 1_000_000 }
            assertEquals(setOf(90_000L / rate.fps), ticks.zipWithNext { a, b -> b - a }.toSet())
        }
    }

    @Test
    fun `zaman kodu saat dakika saniye kare yazar`() {
        assertEquals("00:00:00:00", FrameRate.FPS_30.timecode(0))
        assertEquals("00:00:00:29", FrameRate.FPS_30.timecode(29))
        assertEquals("00:00:01:00", FrameRate.FPS_30.timecode(30))
        assertEquals("01:01:01:23", FrameRate.FPS_24.timecode((3600 + 60 + 1) * 24 + 23))
        assertEquals("00:00:03:12", FrameRate.FPS_60.timecode(192))
    }

    @Test
    fun `fps degerinden bulunur`() {
        assertEquals(FrameRate.FPS_24, FrameRate.of(24))
        assertEquals(FrameRate.FPS_60, FrameRate.of(60))
        assertEquals(null, FrameRate.of(25))
    }
}
