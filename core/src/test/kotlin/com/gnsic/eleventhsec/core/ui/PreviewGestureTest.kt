package com.gnsic.eleventhsec.core.ui

import com.gnsic.eleventhsec.core.clips
import com.gnsic.eleventhsec.core.edit.setProperty
import com.gnsic.eleventhsec.core.edit.setTransition
import com.gnsic.eleventhsec.core.edit.toggleKeyframe
import com.gnsic.eleventhsec.core.model.Property
import com.gnsic.eleventhsec.core.model.TextContent
import com.gnsic.eleventhsec.core.model.TransitionType
import com.gnsic.eleventhsec.core.plan.ClipPlan
import com.gnsic.eleventhsec.core.plan.FramePlanner
import com.gnsic.eleventhsec.core.plan.Size
import com.gnsic.eleventhsec.core.sequence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewGestureTest {
    private fun plan(id: Long, x: Float = 0f, y: Float = 0f, scale: Float = 1f, rotation: Float = 0f) =
        ClipPlan(id, TextContent("a"), 0, x, y, scale, rotation, 1f)

    private val box: (ClipPlan) -> Size = { Size(100f, 40f) }

    // --- dokunarak seçme

    @Test
    fun `dokunulan noktada en ustteki klip secilir`() {
        val plan = listOf(plan(1), plan(2, x = 30f), plan(3, x = 500f))
        assertEquals(2L, plan.clipAt(0f, 0f, 10f, box))
        assertEquals(1L, plan.clipAt(-40f, 0f, 10f, box))
        assertEquals(3L, plan.clipAt(500f, 0f, 10f, box))
        assertNull(plan.clipAt(0f, 300f, 10f, box))
    }

    @Test
    fun `az kaciran dokunus yakindakini secer ama tam isabet onceliklidir`() {
        val plan = listOf(plan(1), plan(2, x = 104f))
        assertEquals("iki klibin arası: üstteki", 2L, plan.clipAt(52f, 0f, 10f, box))
        assertEquals("tam isabet, üsttekinin payından önce gelir", 1L, plan.clipAt(48f, 0f, 10f, box))
        assertEquals(2L, plan.clipAt(160f, 0f, 10f, box))
    }

    @Test
    fun `gecis sirasinda gelen klip onde sayilir`() {
        val p = sequence(2, seconds = 1.0).let { it.setTransition(it.clips[1].id, TransitionType.CROSSFADE, 10) }
        val plan = FramePlanner.plan(p, p.clips[1].start)
        assertEquals(p.clips[1].id, plan.clipAt(0f, 0f, 0f, box))
    }

    // --- taşıma, ölçekleme, döndürme

    @Test
    fun `parmak kadar tasinir`() {
        val gesture = TransformGesture(plan(1, x = 100f, y = -50f), snapDistance = 8f)
        gesture.moveBy(20f, 10f)
        gesture.moveBy(5f, -3f)
        assertEquals(125f, gesture.x, 0.001f)
        assertEquals(-43f, gesture.y, 0.001f)
        assertEquals(1f, gesture.scale, 0f)
        assertEquals(0f, gesture.rotation, 0f)
        assertFalse(gesture.centeredX || gesture.centeredY)
    }

    @Test
    fun `ortaya yaklasinca oturur ve uzaklasinca birakir`() {
        val gesture = TransformGesture(plan(1, x = 100f, y = 60f), snapDistance = 8f)
        gesture.moveBy(-94f, 0f)
        assertEquals(0f, gesture.x, 0f)
        assertTrue(gesture.centeredX)
        assertFalse(gesture.centeredY)
        gesture.moveBy(-20f, 0f)
        assertEquals("mıknatıs hareketi yutmaz", -14f, gesture.x, 0.001f)
        assertFalse(gesture.centeredX)
    }

    @Test
    fun `olcek yuzde yuze yakinken oturur ve sinirda kalir`() {
        val gesture = TransformGesture(plan(1, scale = 0.5f), snapDistance = 8f)
        gesture.scaleBy(1.97f)
        assertEquals(1f, gesture.scale, 0f)
        gesture.scaleBy(1.2f)
        assertEquals(0.5f * 1.97f * 1.2f, gesture.scale, 0.001f)
        gesture.scaleBy(1000f)
        assertEquals(Property.SCALE.max, gesture.scale, 0f)
    }

    @Test
    fun `kucuk donme sayilmaz sonra dik acilara oturur`() {
        val gesture = TransformGesture(plan(1), snapDistance = 8f)
        gesture.rotateBy(5f)
        assertEquals("ölçeklerken istemsiz dönme olmaz", 0f, gesture.rotation, 0f)
        gesture.rotateBy(5f)
        gesture.rotateBy(30f)
        assertEquals(30f, gesture.rotation, 0.001f)
        gesture.rotateBy(57f)
        assertEquals(90f, gesture.rotation, 0f)
        gesture.rotateBy(10f)
        assertEquals(97f, gesture.rotation, 0.001f)
    }

    @Test
    fun `egik baslayan klip dokunur dokunmaz oynamaz`() {
        val gesture = TransformGesture(plan(1, x = 3f, scale = 1.01f, rotation = 2f), snapDistance = 8f)
        assertEquals(3f, gesture.x, 0f)
        assertEquals(1.01f, gesture.scale, 0f)
        assertEquals(2f, gesture.rotation, 0f)
        gesture.moveBy(0f, 40f)
        assertEquals("yalnızca dikey hareket yatayı oturtmaz", 3f, gesture.x, 0f)
    }

    @Test
    fun `yalnizca degisen ozellikler yazilir`() {
        val base = sequence(1)
        val id = base.clips.single().id
        val keyed = base.toggleKeyframe(id, Property.X, 0).toggleKeyframe(id, Property.SCALE, 0)
        val start = FramePlanner.plan(keyed, 30).single() as ClipPlan
        val gesture = TransformGesture(start, snapDistance = 8f)
        assertSame(keyed, gesture.applyTo(keyed, 30))
        gesture.moveBy(50f, 0f)
        val moved = gesture.applyTo(keyed, 30).clips.single()
        assertEquals(listOf(0, 30), moved[Property.X].keys.map { it.frame })
        assertEquals(50f, moved[Property.X].at(30), 0.001f)
        assertEquals("ölçeğe dokunulmadı", listOf(0), moved[Property.SCALE].keys.map { it.frame })
        assertFalse(Property.Y in moved.props)
    }

    // --- anahtar kareler arasında gezinme

    @Test
    fun `onceki ve sonraki anahtar kare bulunur`() {
        val base = sequence(2, seconds = 2.0)
        val id = base.clips[1].id
        val start = base.clips[1].start
        val p = base.toggleKeyframe(id, Property.X, start + 10).toggleKeyframe(id, Property.OPACITY, start + 25)
            .setProperty(id, Property.VOLUME, 0.5f, start)
        val clip = p.clips[1]
        val shown = listOf(Property.X, Property.OPACITY)
        assertEquals(start + 10, clip.nextKey(shown, start))
        assertEquals(start + 25, clip.nextKey(shown, start + 10))
        assertNull(clip.nextKey(shown, start + 25))
        assertEquals(start + 10, clip.previousKey(shown, start + 25))
        assertNull(clip.previousKey(shown, start + 10))
        assertNull(clip.nextKey(listOf(Property.VOLUME), start))
    }

    @Test
    fun `klibin disinda kalan anahtar karelere gidilmez`() {
        val base = sequence(1, seconds = 2.0)
        val id = base.clips.single().id
        val p = base.toggleKeyframe(id, Property.X, 5).toggleKeyframe(id, Property.X, 50)
        val cut = p.clips.single().copy(duration = 40)
        assertNull(cut.nextKey(listOf(Property.X), 5))
    }
}
