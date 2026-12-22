package com.gnsic.eleventhsec.core.plan

import com.gnsic.eleventhsec.core.image
import com.gnsic.eleventhsec.core.video
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlacementTest {
    private fun corners(p: Placement) = FloatArray(8).also(p::corners)

    /** Birim karenin (u, v) noktasını GL kırpma uzayına taşır. */
    private fun Placement.clip(width: Int, height: Int, u: Float, v: Float): FloatArray {
        val m = FloatArray(9).also { toClipSpace(width, height, it) }
        return floatArrayOf(m[0] * u + m[3] * v + m[6], m[1] * u + m[4] * v + m[7])
    }

    @Test
    fun `ölçek 1 iken medya kareye tam sığar`() {
        assertEquals(Size(1920f, 1080f), video().fitted(1920, 1080))
        assertEquals(Size(1080f, 607.5f), video().fitted(1080, 1920))
        assertEquals(Size(1440f, 1080f), image().fitted(1920, 1080))
    }

    @Test
    fun `boyutu bilinmeyen medya kareyi kaplar`() {
        assertEquals(Size(1920f, 1080f), video().copy(width = 0, height = 0).fitted(1920, 1080))
    }

    @Test
    fun `köşeler sol üstten saat yönünde sıralanır`() {
        assertArrayEquals(floatArrayOf(-40f, 10f, 60f, 10f, 60f, 30f, -40f, 30f), corners(Placement(10f, 20f, 100f, 20f, 0f)), 1e-3f)
    }

    @Test
    fun `artı açı ekranda saat yönünde döndürür`() {
        // Sol üst köşe 90 derece dönünce sağ üste gider.
        val c = corners(Placement(0f, 0f, 100f, 20f, 90f))
        assertArrayEquals(floatArrayOf(10f, -50f), c.copyOfRange(0, 2), 1e-3f)
    }

    @Test
    fun `dokunma testi dönmüş klibi izler`() {
        val p = Placement(100f, 0f, 200f, 20f, 90f)
        assertTrue(p.contains(100f, 90f))
        assertFalse(p.contains(190f, 0f))
        assertTrue(p.contains(115f, 0f, margin = 10f))
    }

    @Test
    fun `dokunma testi dönüş yönünü ayırt eder`() {
        // 30 derece saat yönünde dönmüş ince şerit: sağ ucu aşağıdadır.
        val p = Placement(0f, 0f, 200f, 20f, 30f)
        assertTrue(p.contains(78f, 45f))
        assertFalse(p.contains(78f, -45f))
    }

    @Test
    fun `tam kare klip kırpma uzayını tam kaplar`() {
        val p = Placement(0f, 0f, 1920f, 1080f, 0f)
        assertArrayEquals(floatArrayOf(-1f, -1f), p.clip(1920, 1080, 0f, 0f), 0f)
        assertArrayEquals(floatArrayOf(1f, 1f), p.clip(1920, 1080, 1f, 1f), 0f)
    }

    @Test
    fun `aşağı artı konum GL uzayında eksi yöndür`() {
        val p = Placement(480f, 270f, 960f, 540f, 0f)
        assertArrayEquals(floatArrayOf(0f, -1f), p.clip(1920, 1080, 0f, 0f), 1e-6f)
        assertArrayEquals(floatArrayOf(1f, 0f), p.clip(1920, 1080, 1f, 1f), 1e-6f)
    }

    @Test
    fun `köşeler ile GL matrisi aynı yeri gösterir`() {
        val p = Placement(37f, -81f, 300f, 170f, 33f)
        val c = corners(p)
        val units = listOf(0f to 1f, 1f to 1f, 1f to 0f, 0f to 0f)
        units.forEachIndexed { i, (u, v) ->
            val expected = floatArrayOf(c[i * 2] / 960f, -c[i * 2 + 1] / 540f)
            assertArrayEquals(expected, p.clip(1920, 1080, u, v), 1e-5f)
        }
    }
}
