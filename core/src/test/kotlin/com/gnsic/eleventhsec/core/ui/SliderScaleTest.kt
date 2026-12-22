package com.gnsic.eleventhsec.core.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class SliderScaleTest {
    @Test
    fun `dogrusal olcek tam sayi verir`() {
        val scale = SliderScale(-180f, 180f)
        assertEquals(-180f, scale.value(0f), 0f)
        assertEquals(0f, scale.value(0.5f), 0f)
        assertEquals(180f, scale.value(1f), 0f)
        assertEquals(37f, scale.value(scale.position(37f)), 0f)
        assertEquals(0.75f, scale.position(90f), 0.0001f)
    }

    @Test
    fun `logaritmik olcekte yarisi ile iki kati esit uzakliktadir`() {
        val scale = SliderScale(10f, 1000f, logarithmic = true)
        assertEquals(0.5f, scale.position(100f), 0.0001f)
        assertEquals(1f, scale.position(50f) + scale.position(200f), 0.0001f)
        assertEquals(10f, scale.value(0f), 0f)
        assertEquals(1000f, scale.value(1f), 0f)
        for (v in listOf(11f, 64f, 100f, 333f, 999f)) assertEquals(v, scale.value(scale.position(v)), 0f)
    }

    @Test
    fun `asil degere yaklasinca oturur`() {
        val scale = SliderScale(25f, 400f, logarithmic = true, detent = 100f)
        assertEquals(100f, scale.value(0.505f), 0f)
        assertEquals(100f, scale.value(0.49f), 0f)
        assertEquals("oturma alanı dardır", 111f, scale.value(scale.position(111f)), 0f)
        assertEquals(90f, scale.value(scale.position(90f)), 0f)
    }

    @Test
    fun `araligin disindaki deger ucta gosterilir`() {
        val scale = SliderScale(0f, 100f)
        assertEquals(1f, scale.position(250f), 0f)
        assertEquals(0f, scale.position(-5f), 0f)
        assertEquals("boş aralık bölme hatası vermez", 0f, SliderScale(0f, 0f).position(0f), 0f)
    }
}
