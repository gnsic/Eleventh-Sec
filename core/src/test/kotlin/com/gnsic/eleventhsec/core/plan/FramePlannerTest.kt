package com.gnsic.eleventhsec.core.plan

import com.gnsic.eleventhsec.core.RandomEdits
import com.gnsic.eleventhsec.core.clips
import com.gnsic.eleventhsec.core.edit.insertMedia
import com.gnsic.eleventhsec.core.edit.rippleDelete
import com.gnsic.eleventhsec.core.edit.setFade
import com.gnsic.eleventhsec.core.edit.setProperty
import com.gnsic.eleventhsec.core.edit.setSpeed
import com.gnsic.eleventhsec.core.edit.setTransition
import com.gnsic.eleventhsec.core.edit.split
import com.gnsic.eleventhsec.core.edit.trimEnd
import com.gnsic.eleventhsec.core.edit.trimStart
import com.gnsic.eleventhsec.core.edit.updateLayer
import com.gnsic.eleventhsec.core.emptyProject
import com.gnsic.eleventhsec.core.image
import com.gnsic.eleventhsec.core.model.Clip
import com.gnsic.eleventhsec.core.model.Project
import com.gnsic.eleventhsec.core.model.Property
import com.gnsic.eleventhsec.core.model.TransitionType
import com.gnsic.eleventhsec.core.sequence
import com.gnsic.eleventhsec.core.sound
import com.gnsic.eleventhsec.core.video
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class FramePlannerTest {
    private fun single(p: Project, frame: Int) = FramePlanner.plan(p, frame).single() as ClipPlan

    @Test
    fun `bos projede cizilecek bir sey yoktur`() {
        assertTrue(FramePlanner.plan(emptyProject(), 0).isEmpty())
    }

    @Test
    fun `klip ilk karesinde baslar son karesinden sonra gorunmez`() {
        val p = sequence(1, seconds = 1.0).let { it.trimStart(it.clips.single().id, 10) }
        assertTrue(FramePlanner.plan(p, 9).isEmpty())
        assertEquals(1_000L, single(p, 10).source)
        assertEquals(2_900L, single(p, 29).source)
        assertTrue(FramePlanner.plan(p, 30).isEmpty())
    }

    @Test
    fun `katmanlar alttan uste siralanir gizli katman ve ses cizilmez`() {
        val p = emptyProject().insertMedia(listOf(video()), 0, null)!!.project
            .insertMedia(listOf(image()), 0, null)!!.project
            .insertMedia(listOf(sound()), 0, null)!!.project
        val bottom = p.layers[1].clips.single().id
        val top = p.layers[0].clips.single().id
        assertEquals(listOf(bottom, top), FramePlanner.plan(p, 5).map { (it as ClipPlan).clipId })
        val hidden = p.updateLayer(p.layers[0].id) { it.copy(hidden = true) }
        assertEquals(listOf(bottom), FramePlanner.plan(hidden, 5).map { (it as ClipPlan).clipId })
    }

    @Test
    fun `tam saydam klip cozulmeye deger bulunmaz`() {
        val p = sequence(1)
        assertTrue(FramePlanner.plan(p.setProperty(p.clips.single().id, Property.OPACITY, 0f, 0), 5).isEmpty())
    }

    @Test
    fun `solma her karede esit adimla ilerler`() {
        val p = sequence(1, seconds = 1.0)
        val f = p.setFade(p.clips.single().id, 4, 4)
        assertEquals(listOf(0.2f, 0.4f, 0.6f, 0.8f, 1f), (0..4).map { single(f, it).opacity })
        assertEquals(listOf(1f, 0.8f, 0.6f, 0.4f, 0.2f), (25..29).map { single(f, it).opacity })
    }

    @Test
    fun `gecis kesmede ortalanir iki klibi birlikte ilerletir`() {
        val base = sequence(2, seconds = 4.0)
        val (a, b) = base.layers.single().clips
        // Her iki klipte de kırpılmış pay var: a 60. karede kesiliyor, b kaynağın 30. karesinden başlıyor.
        val p = base.trimEnd(a.id, 60).let { it.trimStart(b.id, 150) }
        val joined = p.copy(layers = p.layers.map { l -> l.copy(clips = l.clips.map { if (it.id == b.id) it.copy(start = 60) else it }) })
        val t = joined.setTransition(b.id, TransitionType.CROSSFADE, 4)
        assertTrue(FramePlanner.plan(t, 57).single() is ClipPlan)
        val plans = (58..61).map { FramePlanner.plan(t, it).single() as TransitionPlan }
        assertEquals(listOf(0.2f, 0.4f, 0.6f, 0.8f), plans.map { it.progress })
        assertEquals("a payını kullanır", listOf(5_800L, 5_900L, 6_000L, 6_100L), plans.map { it.from.source })
        assertEquals("b payını kullanır", listOf(2_800L, 2_900L, 3_000L, 3_100L), plans.map { it.to.source })
        assertTrue(FramePlanner.plan(t, 62).single() is ClipPlan)
    }

    @Test
    fun `pay yoksa kenardaki kare tutulur`() {
        val p = sequence(2, seconds = 1.0)
        val b = p.layers.single().clips[1]
        val t = p.setTransition(b.id, TransitionType.CROSSFADE, 6)
        val plans = (27..32).map { FramePlanner.plan(t, it).single() as TransitionPlan }
        assertEquals("a'nın son karesi: 29", listOf(27L, 28L, 29L, 29L, 29L, 29L), plans.map { it.from.source / 100 })
        assertEquals("b'nin ilk karesi: 0", listOf(0L, 0L, 0L, 0L, 1L, 2L), plans.map { it.to.source / 100 })
    }

    @Test
    fun `gecis olan ucta solma uygulanmaz`() {
        val p = sequence(2, seconds = 1.0)
        val (a, b) = p.layers.single().clips
        val t = p.setFade(a.id, 0, 10).setFade(b.id, 10, 0).setTransition(b.id, TransitionType.CROSSFADE, 4)
        assertEquals(1f, single(t, 25).opacity)
        assertEquals(1f, (FramePlanner.plan(t, 30).single() as TransitionPlan).to.opacity)
    }

    @Test
    fun `gecis yuzunden uygulanmayan solma bolununce ortaya cikmaz`() {
        val base = sequence(3, seconds = 2.0)
        val (_, b, c) = base.layers.single().clips
        val p = base.setFade(b.id, 40, 40)
            .setTransition(b.id, TransitionType.CROSSFADE, 4)
            .setTransition(c.id, TransitionType.CROSSFADE, 4)
        for (at in listOf(b.start + 12, b.start + 30, b.end - 12)) {
            val (after, right) = p.split(b.id, at)!!
            for (frame in 0 until p.duration) {
                assertEquals("bölme=$at kare=$frame", FramePlanner.plan(p, frame), FramePlanner.plan(after, frame).map { it.renamed(right, b.id) })
            }
        }
    }

    @Test
    fun `kesmek hicbir kareyi degistirmez`() {
        // Rastgele projelerde rastgele bir klip bölünür; çizim planı kare kare aynı kalmalı.
        var checked = 0
        var withTransition = 0
        var withSpeed = 0
        for (seed in 0 until 250) {
            val edits = RandomEdits(seed)
            repeat(60) { edits.step() }
            val before = edits.project
            val random = Random(seed)
            val clip = before.clips.filter { it.duration > 1 }.randomOrNull(random) ?: continue
            val at = random.nextInt(clip.start + 1, clip.end)
            if (insideTransition(before, clip, at)) continue // geçişin içinden bölmek geçişi bilerek kısaltır
            val (after, rightId) = before.split(clip.id, at)!!
            for (frame in 0 until before.duration) {
                assertEquals("tohum=$seed kare=$frame", FramePlanner.plan(before, frame), FramePlanner.plan(after, frame).map { it.renamed(rightId, clip.id) })
            }
            checked++
            if (before.clips.any { it.transitionIn != null }) withTransition++
            if (clip.speedPct != 100) withSpeed++
        }
        assertTrue("yeterince örnek: $checked/$withTransition/$withSpeed", checked > 150 && withTransition > 40 && withSpeed > 20)
    }

    private fun insideTransition(p: Project, clip: Clip, at: Int): Boolean {
        val next = p.layerOf(clip.id)!!.clips.firstOrNull { it.start == clip.end }
        val head = clip.transitionIn?.duration ?: 0
        val tail = next?.transitionIn?.duration ?: 0
        // İki ucunda geçiş olan klip bölününce her parçada tek geçiş kalır; süre sınırı yalnızca gevşer.
        return at - clip.start < head || clip.end - at < tail
    }

    private fun LayerPlan.renamed(from: Long, to: Long): LayerPlan = when (this) {
        is ClipPlan -> if (clipId == from) copy(clipId = to) else this
        is TransitionPlan -> copy(from = this.from.renamed(from, to) as ClipPlan, to = this.to.renamed(from, to) as ClipPlan)
    }

    @Test
    fun `plan klibin hizini tasir`() {
        val p = sequence(1)
        assertEquals(100, single(p, 0).speedPct)
        assertEquals(250, single(p.setSpeed(p.clips.single().id, 250), 0).speedPct)
    }

    @Test
    fun `yaklasan video ilk karesiyle birlikte onceden bildirilir`() {
        val p = sequence(2, seconds = 4.0).let { it.trimStart(it.clips[1].id, 150) }
        assertTrue(FramePlanner.upcomingVideos(p, 100, 49).isEmpty())
        val next = FramePlanner.upcomingVideos(p, 100, 50).single()
        assertEquals(p.clips[1].id, next.clipId)
        assertEquals(3_000L, next.source)
        assertTrue("başlamış klip yaklaşan sayılmaz", FramePlanner.upcomingVideos(p, 150, 50).isEmpty())
    }

    @Test
    fun `ayni kaynagi surduren parca yaklasan sayilmaz`() {
        val p = sequence(1)
        val cut = p.split(p.clips.single().id, 100)!!.project
        assertTrue(FramePlanner.upcomingVideos(cut, 90, 30).isEmpty())
        // Arası kesilip birleştirilmiş klipte ise kaynak atlar.
        val jump = cut.split(cut.clips[1].id, 120)!!.project.let { it.rippleDelete(it.clips[1].id) }
        assertEquals(12_000L, FramePlanner.upcomingVideos(jump, 90, 30).single().source)
    }

    @Test
    fun `gecisli klip gecisin basladigi karede yaklasir`() {
        val base = sequence(2, seconds = 4.0)
        val p = base.setTransition(base.clips[1].id, TransitionType.CROSSFADE, 20)
        assertTrue(FramePlanner.upcomingVideos(p, 90, 19).isEmpty())
        assertEquals(p.clips[1].id, FramePlanner.upcomingVideos(p, 90, 20).single().clipId)
    }

    @Test
    fun `gizli katman ve goruntusuz klipler onceden hazirlanmaz`() {
        val p = emptyProject().insertMedia(listOf(video("a"), image("b"), video("c")), 0, null)!!.project
        val c = p.clips[2]
        assertEquals("görselin ardındaki video", c.id, FramePlanner.upcomingVideos(p, 299, 200).single().clipId)
        val hidden = p.updateLayer(p.layers.single().id) { it.copy(hidden = true) }
        assertTrue(FramePlanner.upcomingVideos(hidden, 299, 200).isEmpty())
    }

    @Test
    fun `yaklasan butun gorseller onceden bildirilir`() {
        val p = emptyProject().insertMedia(listOf(video("a"), image("b"), image("c"), video("d")), 0, null)!!.project
        val (_, b, c) = p.clips
        val near = b.start - 10
        assertTrue(FramePlanner.upcomingImages(p, near, 9).isEmpty())
        assertEquals(listOf(b.id), FramePlanner.upcomingImages(p, near, 10).map { it.clipId })
        assertEquals("kısa fotoğraflar art arda", listOf(b.id, c.id), FramePlanner.upcomingImages(p, near, 10 + b.duration).map { it.clipId })
        assertEquals("başlamış görsel yaklaşan sayılmaz", listOf(c.id), FramePlanner.upcomingImages(p, b.start, b.duration).map { it.clipId })
        val hidden = p.updateLayer(p.layers.single().id) { it.copy(hidden = true) }
        assertTrue(FramePlanner.upcomingImages(hidden, near, 1000).isEmpty())
    }

    /** Her saniye başında anahtar kare. */
    private val everySecond = { _: Long, us: Long -> (us + 999_999) / 1_000_000 * 1_000_000 }

    @Test
    fun `anahtar kareye denk gelen ilk kare her hizda dogru bulunur`() {
        for (speed in listOf(25, 50, 75, 100, 133, 200, 400)) {
            val base = sequence(1, seconds = 60.0)
            val p = base.setSpeed(base.clips.single().id, speed)
            for (from in listOf(1, 10, 29, 31, 100)) {
                val frame = FramePlanner.nextSyncFrame(p, from, everySecond)!!
                fun second(f: Int) = p.targetUs(single(p, f)) / 1_000_000
                assertTrue("%$speed $from → $frame", frame >= from)
                assertTrue("%$speed $from → $frame", frame == from || second(frame) == second(frame - 1) + 1)
                assertTrue("%$speed $from → $frame", (from until frame - 1).all { second(it) == second(from) })
            }
        }
    }

    @Test
    fun `anahtar kareden once klip biterse sonraki klibin basi verilir`() {
        val p = sequence(2, seconds = 1.5)
        assertEquals(30, FramePlanner.nextSyncFrame(p, 5, everySecond))
        assertEquals(45, FramePlanner.nextSyncFrame(p, 31, everySecond))
    }

    @Test
    fun `birden cok videoda hepsinin gectigi kare verilir bilinmeyen atlanir`() {
        val p = sequence(1, seconds = 10.0).insertMedia(listOf(video("b.mp4")), 10, null)!!.project
        assertEquals(40, FramePlanner.nextSyncFrame(p, 15, everySecond))
        val known = p.assets.keys.min()
        assertEquals(30, FramePlanner.nextSyncFrame(p, 15) { id, us -> if (id == known) everySecond(id, us) else null })
        assertEquals(null, FramePlanner.nextSyncFrame(p, 15) { _, _ -> null })
        assertEquals(null, FramePlanner.nextSyncFrame(emptyProject(), 15, everySecond))
    }
}
