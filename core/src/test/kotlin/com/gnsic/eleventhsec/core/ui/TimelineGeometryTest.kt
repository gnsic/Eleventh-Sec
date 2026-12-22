package com.gnsic.eleventhsec.core.ui

import com.gnsic.eleventhsec.core.clips
import com.gnsic.eleventhsec.core.edit.Selection
import com.gnsic.eleventhsec.core.edit.insertMedia
import com.gnsic.eleventhsec.core.edit.move
import com.gnsic.eleventhsec.core.emptyProject
import com.gnsic.eleventhsec.core.model.LayerKind
import com.gnsic.eleventhsec.core.sequence
import com.gnsic.eleventhsec.core.sound
import com.gnsic.eleventhsec.core.video
import org.junit.Assert.assertEquals
import org.junit.Test

class TimelineGeometryTest {
    private val metrics = TimelineMetrics(header = 40f, ruler = 20f, row = 50f, gap = 2f, touch = 30f)

    // Kafa x = 40 + (840 - 40) / 2 = 440
    private val geometry = TimelineGeometry(metrics).apply {
        width = 840f
        height = 300f
        pxPerFrame = 2f
        frame = 0
    }
    private val project = sequence(2, seconds = 5.0) // [0, 150) [150, 300)
    private val a = project.clips[0].id
    private val b = project.clips[1].id

    private fun hit(x: Float, y: Float = 45f, selection: Selection = Selection.None) = geometry.hit(project, selection, x, y)

    @Test
    fun `kafa cizelgenin ortasindadir kareler ona gore dizilir`() {
        assertEquals(440f, geometry.playheadX)
        geometry.frame = 100
        assertEquals(440f, geometry.x(100))
        assertEquals(240f, geometry.x(0))
        assertEquals(100, geometry.frameAt(441.9f))
        assertEquals(99, geometry.frameAt(439.9f))
    }

    @Test
    fun `cetvel baslik klip ve bos yer ayirt edilir`() {
        assertEquals(Hit.Ruler, hit(500f, 10f))
        assertEquals(Hit.Header(project.layers[0].id), hit(20f))
        assertEquals(Hit.OnClip(a), hit(500f))
        assertEquals(Hit.OnClip(b), hit(810f))
        geometry.frame = 300
        assertEquals(Hit.Row(project.layers[0].id), hit(500f))
        assertEquals(Hit.None, hit(500f, 200f))
    }

    @Test
    fun `secili klibin uclari disaridan tutulur`() {
        val selected = Selection.OfClip(a)
        assertEquals(Hit.Edge(a, atStart = true), hit(415f, selection = selected))
        assertEquals(Hit.Edge(a, atStart = true), hit(445f, selection = selected))
        assertEquals(Hit.Edge(a, atStart = false), hit(765f, selection = selected))
        assertEquals(Hit.OnClip(a), hit(600f, selection = selected))
        assertEquals("seçili değilken uç yok", Hit.OnClip(a), hit(445f))
    }

    @Test
    fun `cok dar secili klipte orta noktaya gore uc secilir`() {
        geometry.pxPerFrame = 0.02f // klip 3 piksel
        assertEquals(Hit.Edge(a, atStart = true), hit(440f, selection = Selection.OfClip(a)))
        assertEquals(Hit.Edge(a, atStart = false), hit(443f, selection = Selection.OfClip(a)))
        assertEquals("yanından dokununca da seçilir", Hit.OnClip(b), hit(452f))
    }

    @Test
    fun `bitisik kliplerin arasindaki gecis isareti`() {
        assertEquals(Hit.Cut(b), hit(740f))
        assertEquals(Hit.Cut(b), hit(752f))
        assertEquals(Hit.OnClip(b), hit(760f))
        geometry.pxPerFrame = 0.1f
        assertEquals("klipler darken işaret gösterilmez", false, geometry.showsCut(project.layers[0], 1))
        geometry.pxPerFrame = 2f
        val apart = project.move(b, project.layers[0].id, 160)
        assertEquals(false, geometry.showsCut(apart.layers[0], 1))
    }

    @Test
    fun `birakilan yer katman ya da yeni katmandir`() {
        val p = project.insertMedia(listOf(video("c.mp4")), 0, null)!!.project.insertMedia(listOf(sound()), 0, null)!!.project
        assertEquals(listOf(LayerKind.VISUAL, LayerKind.VISUAL, LayerKind.AUDIO), p.layers.map { it.kind })
        fun drop(kind: LayerKind, y: Float) = geometry.drop(p, kind, y)
        assertEquals(Drop.Into(p.layers[0].id), drop(LayerKind.VISUAL, 45f))
        assertEquals(Drop.Into(p.layers[1].id), drop(LayerKind.VISUAL, 90f))
        assertEquals(Drop.NewLayer(0), drop(LayerKind.VISUAL, 10f))
        assertEquals(Drop.NewLayer(2), drop(LayerKind.VISUAL, 140f))
        assertEquals(Drop.Into(p.layers[2].id), drop(LayerKind.AUDIO, 140f))
        assertEquals(Drop.NewLayer(2), drop(LayerKind.AUDIO, 90f))
        assertEquals(Drop.NewLayer(3), drop(LayerKind.AUDIO, 250f))
        assertEquals(Drop.NewLayer(0), geometry.drop(emptyProject(), LayerKind.VISUAL, 100f))
    }

    @Test
    fun `dikey kaydirma sinirlidir`() {
        geometry.scrollY = 500f
        geometry.clampScroll(rows = 3)
        assertEquals("üç katman sığıyor", 0f, geometry.scrollY)
        geometry.scrollY = 500f
        geometry.clampScroll(rows = 10)
        assertEquals(10 * 52f + 50f - 280f, geometry.scrollY)
        assertEquals(20f - geometry.scrollY, geometry.top(0))
        assertEquals(4, geometry.rowAt(geometry.top(4) + 1))
    }
}
