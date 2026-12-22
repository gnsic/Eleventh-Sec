package com.gnsic.eleventhsec.core.plan

import com.gnsic.eleventhsec.core.assertSoundsSame
import com.gnsic.eleventhsec.core.clips
import com.gnsic.eleventhsec.core.edit.detachAudio
import com.gnsic.eleventhsec.core.edit.insertMedia
import com.gnsic.eleventhsec.core.edit.move
import com.gnsic.eleventhsec.core.edit.setFade
import com.gnsic.eleventhsec.core.edit.setProperty
import com.gnsic.eleventhsec.core.edit.setSpeed
import com.gnsic.eleventhsec.core.edit.setTransition
import com.gnsic.eleventhsec.core.edit.split
import com.gnsic.eleventhsec.core.edit.toggleKeyframe
import com.gnsic.eleventhsec.core.edit.trimEnd
import com.gnsic.eleventhsec.core.edit.trimStart
import com.gnsic.eleventhsec.core.edit.updateLayer
import com.gnsic.eleventhsec.core.emptyProject
import com.gnsic.eleventhsec.core.image
import com.gnsic.eleventhsec.core.model.Property
import com.gnsic.eleventhsec.core.model.TransitionType
import com.gnsic.eleventhsec.core.sequence
import com.gnsic.eleventhsec.core.sound
import com.gnsic.eleventhsec.core.video
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class AudioPlannerTest {
    @Test
    fun `sesi olmayan gizlenen ve susturulanlar`() {
        val p = emptyProject().insertMedia(listOf(video(audio = false), image()), 0, null)!!.project
            .insertMedia(listOf(sound()), 0, null)!!.project
        assertEquals(1, AudioPlanner.plan(p).size)
        val layer = p.layers.last().id
        assertTrue(AudioPlanner.plan(p.updateLayer(layer) { it.copy(muted = true) }).isEmpty())
        val v = sequence(1)
        assertEquals("gizli katmanın sesi sürer", 1, AudioPlanner.plan(v.updateLayer(v.layers[0].id) { it.copy(hidden = true) }).size)
        assertEquals("ayrılan ses bir kez çalar", 1, AudioPlanner.plan(v.detachAudio(v.clips.single().id)!!.project).size)
    }

    @Test
    fun `bolunen klip tek parca calinir`() {
        val p = sequence(1).let { it.setSpeed(it.clips.single().id, 150) }
        val id = p.clips.single().id
        val before = AudioPlanner.plan(p).single()
        val after = AudioPlanner.plan(p.split(id, 50)!!.project).single()
        assertEquals(before.startFrame to before.endFrame, after.startFrame to after.endFrame)
        assertEquals(before.sourceAtStart, after.sourceAtStart)
        assertEquals(before.key, after.key)
    }

    @Test
    fun `kaynagi surmeyen bitisik klip ayri okunur`() {
        val p = sequence(2, seconds = 1.0)
        assertEquals(2, AudioPlanner.plan(p).size)
        val (s, right) = sequence(1).let { it.split(it.clips.single().id, 100)!! }
        assertEquals("taşınınca ayrılır", 2, AudioPlanner.plan(s.move(right, s.layers[0].id, 200)).size)
    }

    @Test
    fun `solma sessizlikten baslar sessizlikte biter`() {
        val p = sequence(1, seconds = 1.0).let { it.setFade(it.clips.single().id, 10, 5) }
        val run = AudioPlanner.plan(p).single()
        assertEquals(0f, run.gainStart(0), 0f)
        assertEquals(0.5f, run.gainStart(5), 1e-6f)
        assertEquals(1f, run.gainEnd(9), 1e-6f)
        assertEquals(1f, run.gainStart(25), 1e-6f)
        assertEquals(0f, run.gainEnd(29), 0f)
        for (f in 0 until 29) assertEquals("kareler arası süreklilik", run.gainEnd(f), run.gainStart(f + 1), 1e-6f)
    }

    @Test
    fun `ses duzeyi anahtar kareleri izlenir`() {
        val base = sequence(1, seconds = 1.0)
        val id = base.clips.single().id
        val p = base.toggleKeyframe(id, Property.VOLUME, 0).setProperty(id, Property.VOLUME, 0f, 20)
        val run = AudioPlanner.plan(p).single()
        assertEquals(0.5f, run.gainStart(10), 1e-6f)
        assertEquals(0f, run.gainStart(25), 0f)
    }

    @Test
    fun `gecis boyunca iki ses esit gucle harmanlanir`() {
        val p = sequence(2, seconds = 1.0)
        val b = p.layers.single().clips[1]
        val (x, y) = AudioPlanner.plan(p.setTransition(b.id, TransitionType.BLUR, 10)).sortedBy { it.startFrame }
        assertEquals(0 to 35, x.startFrame to x.endFrame)
        assertEquals(25 to 60, y.startFrame to y.endFrame)
        assertEquals("b kaynağın başından önce başlar (sessizlik)", -500L, y.sourceAtStart)
        assertEquals(1f, x.gainStart(25), 1e-6f)
        assertEquals(sqrt(0.5f), x.gainStart(30), 1e-6f)
        assertEquals(sqrt(0.5f), y.gainStart(30), 1e-6f)
        assertEquals(0f, x.gainEnd(34), 1e-6f)
        assertEquals(0f, y.gainStart(25), 1e-6f)
        for (f in 25 until 35) assertEquals(1f, x.gainStart(f) * x.gainStart(f) + y.gainStart(f) * y.gainStart(f), 1e-5f)
    }

    @Test
    fun `gecisteki sesi ayirmak duyulani degistirmez`() {
        val whole = sequence(2, seconds = 2.0)
        val layer = whole.layers.single().id
        val (a, b) = whole.clips.map { it.id }
        // Kesmenin iki yanında da kaynağın devamı var: geçişte iki ses de klibinin dışına taşar.
        val trimmed = whole.trimEnd(a, 50).trimStart(b, 70).move(b, layer, 50)
        for (p in listOf(whole, trimmed)) {
            // Geçiş olan uçta solma uygulanmaz; ayrılan seste de ortaya çıkmamalı.
            val t = p.setFade(a, 0, 20).setFade(b, 20, 0).setTransition(b, TransitionType.CROSSFADE, 11)
            val first = t.detachAudio(a)!!.project
            assertSoundsSame(t, first)
            assertSoundsSame(t, t.detachAudio(b)!!.project)
            assertSoundsSame(t, first.detachAudio(b)!!.project)
        }
    }

    @Test
    fun `ayrilan ses susturulmus katmana dusmez`() {
        val p = sequence(1).insertMedia(listOf(sound()), 1000, null)!!.project
        val muted = p.updateLayer(p.layers.last().id) { it.copy(muted = true) }
        assertSoundsSame(muted, muted.detachAudio(muted.clips.first().id)!!.project)
    }
}
