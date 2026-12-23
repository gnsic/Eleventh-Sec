package com.gnsic.eleventhsec.core.time

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StallWatchTest {
    @Test
    fun `ilerleme yoksa sure dolunca takilmis sayilir`() {
        val watch = StallWatch(limitNs = 100)
        assertFalse(watch.isStalled(progress = 7, nowNs = 1_000))
        assertFalse(watch.isStalled(progress = 7, nowNs = 1_100))
        assertTrue(watch.isStalled(progress = 7, nowNs = 1_101))
    }

    @Test
    fun `ilerledikce sure bastan baslar`() {
        val watch = StallWatch(limitNs = 100)
        for (i in 0L..50L) assertFalse("adım $i", watch.isStalled(progress = i, nowNs = i * 90))
        assertFalse(watch.isStalled(progress = 50, nowNs = 50 * 90 + 100))
        assertTrue(watch.isStalled(progress = 50, nowNs = 50 * 90 + 101))
    }

    /** Bozulan çözücü kapanınca sayaç küçülebilir; yenisi işe koyulmuştur. */
    @Test
    fun `sayacin kuculmesi de ilerlemedir`() {
        val watch = StallWatch(limitNs = 100)
        assertFalse(watch.isStalled(progress = 9, nowNs = 0))
        assertFalse(watch.isStalled(progress = 0, nowNs = 90))
        assertFalse(watch.isStalled(progress = 0, nowNs = 190))
        assertTrue(watch.isStalled(progress = 0, nowNs = 191))
    }
}
