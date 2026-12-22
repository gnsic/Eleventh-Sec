package com.gnsic.eleventhsec.core.edit

import com.gnsic.eleventhsec.core.sequence
import org.junit.Assert.assertEquals
import org.junit.Test

class SnapperTest {
    @Test
    fun `tasinan klibin iki ucu da miknatislanir`() {
        val s = Snapper(intArrayOf(0, 100, 250))
        assertEquals("başı 100'e", 100, s.snapSpan(start = 97, duration = 40, threshold = 5))
        assertEquals("sonu 250'ye", 210, s.snapSpan(start = 212, duration = 40, threshold = 5))
        assertEquals("uzaksa olduğu yerde", 150, s.snapSpan(start = 150, duration = 40, threshold = 5))
        assertEquals("yakın olan kazanır", 60, s.snapSpan(start = 61, duration = 40, threshold = 50))
    }

    @Test
    fun `tek nokta miknatislanir`() {
        val s = Snapper(intArrayOf(0, 100))
        assertEquals(100, s.snap(104, 5))
        assertEquals(106, s.snap(106, 5))
    }

    @Test
    fun `aday noktalar diger kliplerin uclari ve kafadir`() {
        val p = sequence(3, seconds = 1.0)
        val b = p.layers.single().clips[1]
        assertEquals(listOf(0, 17, 30, 60, 90), Snapper.forProject(p, exclude = b.id, playhead = 17).points.toList())
    }
}
