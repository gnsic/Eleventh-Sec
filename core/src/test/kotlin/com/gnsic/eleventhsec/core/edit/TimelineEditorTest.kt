package com.gnsic.eleventhsec.core.edit

import com.gnsic.eleventhsec.core.assertSoundsSame
import com.gnsic.eleventhsec.core.assertValid
import com.gnsic.eleventhsec.core.clips
import com.gnsic.eleventhsec.core.emptyProject
import com.gnsic.eleventhsec.core.image
import com.gnsic.eleventhsec.core.model.AudioContent
import com.gnsic.eleventhsec.core.model.Easing
import com.gnsic.eleventhsec.core.model.Fade
import com.gnsic.eleventhsec.core.model.LayerKind
import com.gnsic.eleventhsec.core.model.Project
import com.gnsic.eleventhsec.core.model.Property
import com.gnsic.eleventhsec.core.model.TextContent
import com.gnsic.eleventhsec.core.model.TextStyle
import com.gnsic.eleventhsec.core.model.TransitionType
import com.gnsic.eleventhsec.core.sequence
import com.gnsic.eleventhsec.core.sound
import com.gnsic.eleventhsec.core.time.FrameRate
import com.gnsic.eleventhsec.core.video
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineEditorTest {
    // --- ekleme -------------------------------------------------------------

    @Test
    fun `yeni proje tamamen bostur`() {
        val p = emptyProject()
        assertTrue(p.layers.isEmpty())
        assertEquals(0, p.duration)
    }

    @Test
    fun `her medya kendi katmanina gelir ve ses altta kalir`() {
        val p = emptyProject()
            .insertMedia(listOf(video()), 0, null)!!.project
            .insertMedia(listOf(sound()), 0, null)!!.project
            .insertMedia(listOf(image()), 0, null)!!.project
            .insertText(TextContent("Merhaba", TextStyle()), 0, null).project
        p.assertValid()
        assertEquals(4, p.layers.size)
        assertEquals(listOf(LayerKind.VISUAL, LayerKind.VISUAL, LayerKind.VISUAL, LayerKind.AUDIO), p.layers.map { it.kind })
        assertTrue("son eklenen en üstte", p.layers.first().clips.single().content is TextContent)
        assertTrue(p.layers.last().clips.single().content is AudioContent)
    }

    @Test
    fun `sinirsiz katman eklenebilir`() {
        var p = emptyProject()
        repeat(250) { p = p.addLayer(if (it % 2 == 0) LayerKind.VISUAL else LayerKind.AUDIO).project }
        p.assertValid()
        assertEquals(250, p.layers.size)
    }

    @Test
    fun `video suresi en yakin tam kareye oturur`() {
        // 10,01 sn (300 kare @29,97) 30 fps projede 300 karedir.
        val p = emptyProject().insertMedia(listOf(video(seconds = 10.01)), 0, null)!!.project
        assertEquals(300, p.clips.single().duration)
        val p24 = emptyProject(FrameRate.FPS_24).insertMedia(listOf(video(seconds = 10.01)), 0, null)!!.project
        assertEquals(240, p24.clips.single().duration)
    }

    @Test
    fun `ses suresi kuyruk kesilmesin diye yukari yuvarlanir`() {
        val p = emptyProject().insertMedia(listOf(sound(seconds = 1.001)), 0, null)!!.project
        assertEquals(31, p.clips.single().duration)
    }

    @Test
    fun `secili katmanda yer varsa oraya yoksa yeni katmana eklenir`() {
        val a = emptyProject().insertMedia(listOf(video(seconds = 2.0)), 0, null)!!
        val layer = a.project.layers.single().id
        val after = a.project.insertMedia(listOf(video("b.mp4", 1.0)), 60, layer)!!.project
        assertEquals("yer var: aynı katman", 1, after.layers.size)
        val overlapping = a.project.insertMedia(listOf(video("b.mp4", 1.0)), 30, layer)!!.project
        assertEquals("yer yok: yeni katman", 2, overlapping.layers.size)
        val audio = a.project.insertMedia(listOf(sound()), 60, layer)!!.project
        assertEquals("tür uymuyor: yeni katman", 2, audio.layers.size)
    }

    @Test
    fun `istenen katmanda yer yoksa sonuna kilitliyse kafanin yerine eklenir`() {
        val p = sequence(2)
        val layer = p.layers.single()
        fun Project.added(at: Int) = insertMediaInto(listOf(image()), at, layer.id)!!.let { (q, id) -> q.layerOf(id)!!.id to q.findClip(id)!!.start }
        assertEquals("dolu", layer.id to 600, p.added(100))
        assertEquals("boş", layer.id to 700, p.added(700))
        val (into, start) = p.updateLayer(layer.id) { it.copy(locked = true) }.added(100)
        assertTrue(into != layer.id)
        assertEquals("kilitli", 100, start)
    }

    @Test
    fun `coklu secim art arda dizilir`() {
        val p = sequence(3, seconds = 2.0)
        p.assertValid()
        assertEquals(listOf(0, 60, 120), p.layers.single().clips.map { it.start })
    }

    @Test
    fun `karisik secimde gorsel ve sesler ayri katmanlara ayrilir`() {
        val p = emptyProject().insertMedia(listOf(video(seconds = 1.0), sound(seconds = 1.0), image()), 10, null)!!.project
        p.assertValid()
        assertEquals(2, p.layers.size)
        assertEquals(listOf(10, 40), p.layers[0].clips.map { it.start })
        assertEquals(listOf(10), p.layers[1].clips.map { it.start })
    }

    @Test
    fun `ayni dosya ikinci kez kaydedilmez`() {
        val p = emptyProject().insertMedia(listOf(video(), video()), 0, null)!!.project
        assertEquals(1, p.assets.size)
        assertEquals(2, p.clips.size)
    }

    // --- bölme ve kırpma ----------------------------------------------------

    @Test
    fun `bolme iki bitisik klip birakir ve kaynak kaldigi yerden surer`() {
        val p = sequence(1)
        val id = p.clips.single().id
        val (split, rightId) = p.split(id, 100)!!
        split.assertValid()
        val (left, right) = split.layers.single().clips
        assertEquals(0 to 100, left.start to left.end)
        assertEquals(100 to 300, right.start to right.end)
        assertEquals(rightId, right.id)
        assertEquals(100 * 100L, right.sourceIn)
    }

    @Test
    fun `klip ucunda bolme yapilmaz`() {
        val p = sequence(1)
        val id = p.clips.single().id
        assertNull(p.split(id, 0))
        assertNull(p.split(id, 300))
        assertNotNull(p.split(id, 1))
        assertNotNull(p.split(id, 299))
    }

    @Test
    fun `gecisin icinden bolunmez disinda bolmek gecise dokunmaz`() {
        val p = sequence(2, seconds = 4.0)
        val (a, b) = p.clips
        val t = p.setTransition(b.id, TransitionType.CROSSFADE, 41)
        // Kesme 120. karede: geçişin 20 karesi solda, 21 karesi sağda oynar.
        for (at in 101 until 120) assertNull("$at", t.split(a.id, at))
        for (at in 121 until 141) assertNull("$at", t.split(b.id, at))
        for ((clip, at) in listOf(a to 100, b to 141)) {
            val split = t.split(clip.id, at)!!.project
            split.assertValid()
            assertEquals(listOf(41), split.clips.mapNotNull { it.transitionIn?.duration })
        }
    }

    @Test
    fun `hizli klipte bolme yuvarlama yapmaz`() {
        val base = sequence(1)
        val id = base.clips.single().id
        val fast = base.setSpeed(id, 133)
        val (split, rightId) = fast.split(id, 7)!!
        assertEquals(7 * 133L, split.findClip(rightId)!!.sourceIn)
        split.assertValid()
    }

    @Test
    fun `bastan kirpma ucu ilerletir ve geri acilabilir`() {
        val p = sequence(1)
        val id = p.clips.single().id
        val trimmed = p.trimStart(id, 40)
        assertEquals(40, trimmed.findClip(id)!!.start)
        assertEquals(300, trimmed.findClip(id)!!.end)
        assertEquals(4000L, trimmed.findClip(id)!!.sourceIn)
        val restored = trimmed.trimStart(id, -50)
        assertEquals(0, restored.findClip(id)!!.start)
        assertEquals(0L, restored.findClip(id)!!.sourceIn)
    }

    @Test
    fun `kirpma kaynaga komsuya ve en az bir kareye sinirlanir`() {
        val p = sequence(2, seconds = 2.0)
        val (a, b) = p.layers.single().clips
        assertEquals("kaynak bitti", 60, p.trimEnd(a.id, 500).findClip(a.id)!!.end)
        assertEquals("en az 1 kare", 1, p.trimEnd(a.id, -5).findClip(a.id)!!.duration)
        assertEquals("en az 1 kare", 1, p.trimStart(a.id, 900).findClip(a.id)!!.duration)
        val gap = p.trimStart(b.id, 90).trimEnd(a.id, 30)
        assertEquals("kaynak başı", 60, gap.trimStart(b.id, 0).findClip(b.id)!!.start)
        val still = emptyProject().insertMedia(listOf(image("1"), image("2")), 0, null)!!.project
        val (x, y) = still.layers.single().clips
        assertEquals("komşu klip", y.start, still.trimEnd(x.id, 9999).findClip(x.id)!!.end)
    }

    @Test
    fun `gorsel ve metin istenildigi kadar uzatilabilir`() {
        val p = emptyProject().insertMedia(listOf(image()), 0, null)!!.project
        val id = p.clips.single().id
        assertEquals(90, p.clips.single().duration)
        assertEquals(100_000, p.trimEnd(id, 100_000).findClip(id)!!.duration)
    }

    // --- taşıma ve silme ----------------------------------------------------

    @Test
    fun `tasima cakismada en yakin bosluga oturur`() {
        val p = sequence(3, seconds = 1.0)
        val (a, b, c) = p.layers.single().clips
        val gap = p.delete(b.id)
        assertEquals("yer boşsa tam istenen kare", 61, gap.move(c.id, gap.layers.single().id, 61).findClip(c.id)!!.start)
        assertEquals("a ile çakışır, boşluğa itilir", 30, gap.move(c.id, gap.layers.single().id, 5).findClip(c.id)!!.start)
        assertEquals(0, gap.findClip(a.id)!!.start)
    }

    @Test
    fun `klip baska katmana ve yeni katmana tasinabilir`() {
        val p = sequence(2, seconds = 1.0).addLayer(LayerKind.VISUAL).project
        val clip = p.clips.first()
        val target = p.layers.first().id
        val moved = p.move(clip.id, target, 12)
        moved.assertValid()
        assertEquals(12, moved.layer(target)!!.clips.single().start)
        val fresh = moved.moveToNewLayer(clip.id, 0, 7)
        fresh.assertValid()
        assertEquals("boşalan katman kalkar", 2, fresh.layers.size)
        assertEquals(7, fresh.layers[0].clips.single().start)
    }

    @Test
    fun `ses klibi goruntu katmanina tasinamaz`() {
        val p = emptyProject().insertMedia(listOf(video(), sound()), 0, null)!!.project
        val audio = p.layers.last().clips.single()
        assertSame(p, p.move(audio.id, p.layers.first().id, 0))
    }

    @Test
    fun `silme bosluk birakir boslugu kapatarak silme sonrakileri kaydirir`() {
        val p = sequence(3, seconds = 1.0)
        val b = p.layers.single().clips[1]
        assertEquals(listOf(0, 60), p.delete(b.id).clips.map { it.start })
        assertEquals(listOf(0, 30), p.rippleDelete(b.id).clips.map { it.start })
    }

    @Test
    fun `kullanilmayan medya kaydi duser`() {
        val p = sequence(2)
        val first = p.clips.first()
        assertEquals(1, p.delete(first.id).assets.size)
    }

    @Test
    fun `cogaltma hemen ardina yer yoksa ust katmana kopyalar`() {
        val p = sequence(2, seconds = 1.0)
        val (a, b) = p.layers.single().clips
        val afterLast = p.duplicate(b.id)!!
        assertEquals(60, afterLast.project.findClip(afterLast.id)!!.start)
        assertEquals(1, afterLast.project.layers.size)
        val noRoom = p.duplicate(a.id)!!
        noRoom.project.assertValid()
        assertEquals(2, noRoom.project.layers.size)
        assertEquals(0, noRoom.project.layers.first().clips.single().start)
    }

    /** Yoksa susturulan ses yeniden duyulur, gizlenen görüntü yeniden görünürdü. */
    @Test
    fun `yeni katmana giden klip sessiz ve gizli kalir`() {
        val p = sequence(2, seconds = 1.0)
        val source = p.layers.single().id
        val clip = p.clips.first().id
        for ((hidden, muted) in listOf(true to false, false to true, true to true, false to false)) {
            val set = p.updateLayer(source) { it.copy(hidden = hidden, muted = muted) }
            val (copied, copy) = set.duplicate(clip)!!
            val moved = set.moveToNewLayer(clip, 0, 0)
            for ((what, layer) in listOf("çoğaltılan" to copied.layerOf(copy)!!, "taşınan" to moved.layerOf(clip)!!)) {
                assertTrue("$what yeni katmanda", layer.id != source)
                assertEquals("$what: gizli, sessiz", hidden to muted, layer.hidden to layer.muted)
            }
        }
    }

    // --- hız ----------------------------------------------------------------

    @Test
    fun `hizlandirma tam kare sureye oturur ve bosluk birakir`() {
        val p = sequence(2, seconds = 1.0)
        val (a, b) = p.layers.single().clips
        val fast = p.setSpeed(a.id, 400)
        fast.assertValid()
        assertEquals(8, fast.findClip(a.id)!!.duration)
        assertEquals("sonraki klip yerinde kalır", 30, fast.findClip(b.id)!!.start)
    }

    @Test
    fun `yavaslatma yalnizca ayni katmandaki sonrakileri iter`() {
        val p = sequence(3, seconds = 1.0).insertMedia(listOf(sound(seconds = 1.0)), 30, null)!!.project
        val (a, b, c) = p.layers.first().clips
        val slow = p.setSpeed(a.id, 50)
        slow.assertValid()
        assertEquals(60, slow.findClip(a.id)!!.duration)
        assertEquals(60, slow.findClip(b.id)!!.start)
        assertEquals(90, slow.findClip(c.id)!!.start)
        assertEquals("diğer katman etkilenmez", 30, slow.layers.last().clips.single().start)
    }

    @Test
    fun `hiz degistirip geri donmek kare kaybettirmez`() {
        val p = sequence(1, seconds = 1.0)
        val id = p.clips.single().id
        val trimmed = p.trimEnd(id, 10)
        for (pct in listOf(25, 33, 75, 150, 300, 400)) {
            val back = trimmed.setSpeed(id, pct).setSpeed(id, 100)
            assertEquals("%$pct", 10, back.findClip(id)!!.duration)
        }
    }

    @Test
    fun `hiz sinirlanir ve gorsele uygulanmaz`() {
        val p = sequence(1)
        val id = p.clips.single().id
        assertEquals(400, p.setSpeed(id, 9000).findClip(id)!!.speedPct)
        assertEquals(25, p.setSpeed(id, 1).findClip(id)!!.speedPct)
        val still = emptyProject().insertMedia(listOf(image()), 0, null)!!.project
        assertSame(still, still.setSpeed(still.clips.single().id, 200))
    }

    // --- anahtar kare, solma, geçiş ------------------------------------------

    @Test
    fun `anahtar kare varken deger kafanin karesine yazilir`() {
        val p = sequence(1)
        val id = p.clips.single().id
        val keyed = p.toggleKeyframe(id, Property.X, 30).setProperty(id, Property.X, 100f, 60)
        val anim = keyed.findClip(id)!![Property.X]
        assertEquals(listOf(30, 60), anim.keys.map { it.frame })
        assertEquals(50f, anim.at(45), 1e-3f)
        val plain = p.setProperty(id, Property.X, 25f, 60)
        assertTrue(plain.findClip(id)!![Property.X].keys.isEmpty())
        assertEquals(25f, plain.findClip(id)!![Property.X].at(0), 0f)
    }

    @Test
    fun `son anahtar kare silinince deger korunur`() {
        val p = sequence(1)
        val id = p.clips.single().id
        val one = p.toggleKeyframe(id, Property.SCALE, 10).setProperty(id, Property.SCALE, 2f, 10)
        val none = one.toggleKeyframe(id, Property.SCALE, 10)
        assertTrue(none.findClip(id)!![Property.SCALE].keys.isEmpty())
        assertEquals(2f, none.findClip(id)!![Property.SCALE].at(0), 0f)
    }

    @Test
    fun `bastan kirpma animasyonu zaman cizelgesinde yerinde tutar`() {
        val p = sequence(1)
        val id = p.clips.single().id
        val keyed = p.toggleKeyframe(id, Property.X, 50).setProperty(id, Property.X, 80f, 90)
        val trimmed = keyed.trimStart(id, 60)
        for (f in 60 until 300) {
            assertEquals(keyed.findClip(id)!![Property.X].at(f), trimmed.findClip(id)!![Property.X].at(f - 60), 1e-4f)
        }
    }

    @Test
    fun `egri turu degistirilebilir`() {
        val p = sequence(1)
        val id = p.clips.single().id
        val hold = p.toggleKeyframe(id, Property.X, 0).setProperty(id, Property.X, 10f, 10)
            .setEasing(id, Property.X, 0, Easing.HOLD)
        assertEquals(0f, hold.findClip(id)!![Property.X].at(9), 0f)
        assertEquals(10f, hold.findClip(id)!![Property.X].at(10), 0f)
    }

    @Test
    fun `gecis yalnizca bitisik kliplere eklenir ve kisa klibe sigdirilir`() {
        val p = sequence(3, seconds = 1.0)
        val (a, b, c) = p.layers.single().clips
        val t = p.setTransition(b.id, TransitionType.CROSSFADE, 20).setTransition(c.id, TransitionType.WIPE_LEFT, 500)
        t.assertValid()
        assertEquals(20, t.findClip(b.id)!!.transitionIn!!.duration)
        assertTrue(t.findClip(c.id)!!.transitionIn!!.duration in 1..31)
        assertSame("ilk klibin solunda klip yok", p, p.setTransition(a.id, TransitionType.CROSSFADE, 10))
        assertNull(t.setTransition(b.id, null, 0).findClip(b.id)!!.transitionIn)
    }

    @Test
    fun `klipler ayrilinca gecis duser`() {
        val p = sequence(2, seconds = 1.0)
        val (a, b) = p.layers.single().clips
        val t = p.setTransition(b.id, TransitionType.CROSSFADE, 10)
        assertNull(t.trimEnd(a.id, 20).findClip(b.id)!!.transitionIn)
        assertNull(t.move(b.id, t.layers.single().id, 100).findClip(b.id)!!.transitionIn)
        assertNull(t.delete(a.id).findClip(b.id)!!.transitionIn)
    }

    @Test
    fun `solma suresi klipten uzun olamaz`() {
        val p = sequence(1, seconds = 1.0)
        val id = p.clips.single().id
        val f = p.setFade(id, fadeIn = 100, fadeOut = 12).findClip(id)!!
        assertEquals(Fade(30), f.fadeIn)
        assertEquals(Fade(12), f.fadeOut)
    }

    @Test
    fun `bolunmus solmanin gorunen uzunlugu bilinir ve bastan yazilabilir`() {
        val p = sequence(1).let { it.setFade(it.clips.single().id, 30, null) }
        val (split, id) = p.split(p.clips.single().id, 10)!!
        val right = split.findClip(id)!!
        assertEquals(Fade(30, hidden = 10), right.fadeIn)
        assertEquals(20, right.fadeIn.visible)
        assertEquals("yalnızca öteki uç", right.fadeIn, split.setFade(id, null, 15).findClip(id)!!.fadeIn)
        assertEquals(Fade(20), split.setFade(id, 20, null).findClip(id)!!.fadeIn)
        assertEquals(Fade(30), split.setFade(id, 30, null).findClip(id)!!.fadeIn)
        assertEquals("solma bölmenin solunda bitti", 0, Fade(30, hidden = 40).visible)
    }

    // --- ses ayırma, katmanlar -----------------------------------------------

    @Test
    fun `sesi ayirma ayni aralikta ses klibi olusturur videoyu susturur`() {
        val p = sequence(1).trimStart(sequence(1).clips.single().id, 33)
        val id = p.clips.single().id
        val (d, audioId) = p.detachAudio(id)!!
        d.assertValid()
        val v = d.findClip(id)!!
        val a = d.findClip(audioId)!!
        assertEquals(listOf(v.start, v.duration, v.sourceIn, v.speedPct), listOf(a.start, a.duration, a.sourceIn, a.speedPct))
        assertEquals(0f, v[Property.VOLUME].at(0), 0f)
        assertEquals(1f, a[Property.VOLUME].at(0), 0f)
        val silent = emptyProject().insertMedia(listOf(video(audio = false)), 0, null)!!.project
        assertNull(silent.detachAudio(silent.clips.single().id))
    }

    @Test
    fun `sesi zaten kapali klipten ses ayrilmaz`() {
        val p = sequence(1)
        val id = p.clips.single().id
        assertNull(p.detachAudio(id)!!.project.detachAudio(id))
        assertNull(p.setProperty(id, Property.VOLUME, 0f, 0).detachAudio(id))
        val keyed = p.setProperty(id, Property.VOLUME, 0f, 0).toggleKeyframe(id, Property.VOLUME, 0)
        assertNotNull("sonradan açılabilen ses", keyed.setProperty(id, Property.VOLUME, 1f, 50).detachAudio(id))
    }

    @Test
    fun `susturulmus katmandan ayrilan ses duyulmaz`() {
        val p = sequence(1).insertMedia(listOf(sound()), 5000, null)!!.project
        val video = p.layers.first()
        val muted = p.updateLayer(video.id) { it.copy(muted = true) }
        val (d, id) = muted.detachAudio(video.clips.single().id)!!
        d.assertValid()
        assertSoundsSame(muted, d)
        assertTrue(d.layerOf(id)!!.muted)
    }

    @Test
    fun `kilitli katman degismez`() {
        val p = sequence(2)
        val layer = p.layers.single()
        val locked = p.updateLayer(layer.id) { it.copy(locked = true) }
        val id = layer.clips.first().id
        assertNull(locked.split(id, 100))
        assertSame(locked, locked.trimStart(id, 10))
        assertSame(locked, locked.delete(id))
        assertSame(locked, locked.setSpeed(id, 200))
        assertEquals("kilitli katmana ekleme yapılmaz", 2, locked.insertMedia(listOf(video()), 5000, layer.id)!!.project.layers.size)
    }

    @Test
    fun `katman sirasi kendi turu icinde degisir`() {
        val p = emptyProject().addLayer(LayerKind.VISUAL).project.addLayer(LayerKind.VISUAL).project
            .addLayer(LayerKind.AUDIO).project
        val (top, middle, audio) = p.layers
        assertEquals(listOf(middle.id, top.id, audio.id), p.moveLayer(top.id, 1).layers.map { it.id })
        assertEquals("ses katmanının altına inemez", listOf(middle.id, top.id, audio.id), p.moveLayer(top.id, 2).layers.map { it.id })
        assertEquals(listOf(top.id, audio.id), p.removeLayer(middle.id).layers.map { it.id })
    }
}
