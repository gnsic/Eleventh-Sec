package com.gnsic.eleventhsec.core.ui

import com.gnsic.eleventhsec.core.time.FrameRate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class TimelineMathTest {
    @Test
    fun `kaydirma her zaman tam karede durur ve kayip vermez`() {
        val random = Random(3)
        for (pxPerFrame in listOf(0.03f, 0.7f, 4f, 13.7f, 120f)) {
            val scroller = FrameScroller(maxFrame = 10_000_000, frame = 5_000_000)
            scroller.pxPerFrame = pxPerFrame
            var total = 0.0
            repeat(2_000) {
                val dx = random.nextFloat() * 40 - 20
                total += dx
                scroller.scrollBy(dx)
                val exact = 5_000_000 + total / pxPerFrame
                assertTrue("en yakın kare: $exact / ${scroller.frame}", kotlin.math.abs(exact - scroller.frame) <= 0.51)
            }
        }
    }

    @Test
    fun `kaydirma sinirlarda birikmez`() {
        val s = FrameScroller(maxFrame = 100, frame = 0)
        s.pxPerFrame = 10f
        s.scrollBy(-5_000f)
        assertEquals(0, s.frame)
        s.scrollBy(10f)
        assertEquals("sınırda biriken pay geri dönüşü geciktirmez", 1, s.frame)
        s.scrollBy(1e9f)
        assertEquals(100, s.frame)
    }

    @Test
    fun `kafayi elle tasimak artigi sifirlar`() {
        val s = FrameScroller(maxFrame = 100, frame = 0)
        s.pxPerFrame = 10f
        s.scrollBy(4f)
        s.moveTo(40)
        s.scrollBy(4f)
        assertEquals(40, s.frame)
    }

    @Test
    fun `cetvel adimlari tam karedir ve etiketler sigar`() {
        for (rate in FrameRate.entries) {
            var px = 0.005f
            while (px < 200f) {
                val scale = RulerScale.pick(px, rate, minLabelPx = 80f, minTickPx = 6f)
                assertTrue(scale.labelEvery * px >= 80f || scale.labelEvery == RulerScale.steps(rate).last())
                assertEquals("etiket adımı ara çizgiye tam bölünür", 0, scale.labelEvery % scale.tickEvery)
                assertTrue(scale.tickEvery * px >= 6f || scale.tickEvery == scale.labelEvery)
                px *= 1.13f
            }
        }
        assertEquals("çok yakında her kare çizilir", 1, RulerScale.pick(60f, FrameRate.FPS_30, 80f, 6f).tickEvery)
    }
}
