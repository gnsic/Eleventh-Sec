package com.gnsic.eleventhsec.core.edit

import com.gnsic.eleventhsec.core.assertValid
import com.gnsic.eleventhsec.core.clips
import com.gnsic.eleventhsec.core.emptyProject
import com.gnsic.eleventhsec.core.image
import com.gnsic.eleventhsec.core.model.LayerKind
import com.gnsic.eleventhsec.core.model.Property
import com.gnsic.eleventhsec.core.model.TextContent
import com.gnsic.eleventhsec.core.sequence
import com.gnsic.eleventhsec.core.video
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class EditSessionTest {
    private var changes = 0
    private val start = sequence(2)
    private val session = EditSession(start) { changes++ }
    private val first = start.clips[0].id
    private val second = start.clips[1].id

    @Test
    fun `tek adimlik duzenleme geri alinir`() {
        assertTrue(session.edit { it.trimEnd(second, 400) })
        assertEquals(400, session.project.duration)
        assertEquals(1, changes)
        assertFalse("değişmeyen düzenleme adım oluşturmaz", session.edit { it.trimEnd(second, 400) })
        assertEquals(1, changes)
        session.undo()
        assertSame(start, session.project)
        session.redo()
        assertEquals(400, session.project.duration)
    }

    @Test
    fun `surukleme tek adimdir ve hep basindaki projeye uygulanir`() {
        for (x in 1..50) session.drag(this) { it.setProperty(first, Property.X, x * 10f, 0) }
        assertEquals(500f, session.project.findClip(first)!![Property.X].value)
        repeat(3) { session.drag(this) { it.insertText(TextContent("a"), 0, null).project } }
        assertEquals("her adım baştaki projeye uygulanır", 3, session.project.clips.size)
        assertEquals(0f, session.project.findClip(first)!![Property.X].value)
        assertTrue(session.isDragging)
        session.finishDrag()
        assertFalse(session.isDragging)
        session.undo()
        assertSame(start, session.project)
        assertFalse(session.canUndo)
    }

    @Test
    fun `yarim surukleme yeni duzenlemeden once kaydedilir ya da iptal edilir`() {
        session.drag(this) { it.trimEnd(second, 500) }
        session.edit { it.delete(first) }
        session.undo()
        assertEquals(500, session.project.duration)
        session.undo()
        assertSame(start, session.project)

        session.drag(this) { it.trimEnd(second, 450) }
        session.cancelDrag(this)
        assertSame(start, session.project)
        assertFalse(session.canUndo)

        session.drag(this) { it.trimEnd(second, 450) }
        session.undo()
        assertSame("geri al, süren hareketi de geri alır", start, session.project)
    }

    /** Metin yazarken önizlemeye değen parmak iptal edilebilir; yazılan onunla birlikte silinmemeli. */
    @Test
    fun `iptal baskasinin suren isini geri almaz`() {
        val typing = Any()
        session.drag(typing) { it.trimEnd(second, 500) }
        session.cancelDrag(this)
        assertEquals("ötekinin işi sürer", 500, session.project.duration)
        session.cancelDrag(typing)
        assertSame("kendi işi geri alınır", start, session.project)
    }

    @Test
    fun `baska bir hareket baslayinca onceki kaybolmaz`() {
        val typing = Any()
        val slider = Any()
        session.drag(typing) { it.trimEnd(second, 500) }
        session.drag(slider) { it.setProperty(first, Property.X, 5f, 0) }
        session.drag(slider) { it.setProperty(first, Property.X, 9f, 0) }
        assertEquals("ilk hareketin sonucu durur", 500, session.project.duration)
        assertEquals(9f, session.project.findClip(first)!![Property.X].value)
        session.undo()
        assertEquals(500, session.project.duration)
        assertEquals(0f, session.project.findClip(first)!![Property.X].value)
        session.undo()
        assertSame(start, session.project)
    }

    @Test
    fun `baska bir sey secilince suren hareket tamamlanir`() {
        val typing = Any()
        session.select(Selection.OfClip(first))
        session.drag(typing) { it.setProperty(first, Property.X, 5f, 0) }
        session.select(Selection.OfClip(second))
        assertFalse(session.isDragging)
        session.drag(typing) { it.setProperty(second, Property.X, 7f, 0) }
        assertEquals("önceki klibe yapılan durur", 5f, session.project.findClip(first)!![Property.X].value)
    }

    @Test
    fun `olusturulan klip secilir`() {
        session.create { it.split(first, 100) }
        val right = session.project.clips[1].id
        assertEquals(Selection.OfClip(right), session.selection)
        assertFalse("geçersiz bölme", session.create { it.split(first, 0) })
        assertEquals(Selection.OfClip(right), session.selection)
    }

    @Test
    fun `secilen sey yok olunca secim kalkar`() {
        session.select(Selection.OfClip(first))
        session.edit { it.delete(first) }
        assertEquals(Selection.None, session.selection)
        session.undo()
        assertEquals(Selection.None, session.selection)

        val layer = session.project.layers.single().id
        session.select(Selection.OfLayer(layer))
        session.edit { it.removeLayer(layer) }
        assertEquals(Selection.None, session.selection)
        session.undo()

        session.select(Selection.OfCut(second))
        assertEquals(Selection.OfCut(second), session.selection)
        session.edit { it.move(second, layer, 900) }
        assertEquals("klipler artık bitişik değil", Selection.None, session.selection)
    }

    @Test
    fun `secim degisince bildirilir ayni secim bildirilmez`() {
        session.select(Selection.OfClip(first))
        session.select(Selection.OfClip(first))
        assertEquals(1, changes)
        session.select(Selection.OfClip(12345))
        assertEquals("olmayan klip seçilemez", Selection.None, session.selection)
    }

    @Test
    fun `son klibi giden katman kalkar bos acilan katman kalir`() {
        val empty = session.project.addLayer(LayerKind.VISUAL)
        val spare = empty.id
        var p = empty.project.insertMedia(listOf(video("c.mp4")), 0, null)!!.project
        val source = p.layers[0]
        val clip = source.clips.single().id
        assertEquals(3, p.layers.size)

        p = p.move(clip, spare, 0)
        assertEquals("taşınan klibin boş kalan katmanı kalkar", listOf(spare, start.layers[0].id), p.layers.map { it.id })
        assertEquals(1, p.delete(clip).layers.size)
        assertEquals(1, p.rippleDelete(clip).layers.size)
        val moved = p.moveToNewLayer(clip, 2, 0)
        assertEquals(2, moved.layers.size)
        assertEquals(clip, moved.layers[1].clips.single().id)

        assertEquals("elle açılan boş katman durur", 1, emptyProject().addLayer(LayerKind.AUDIO).project.layers.size)
    }

    @Test
    fun `kesme noktalari arasinda gezinilir`() {
        val p = start.insertMedia(listOf(video("x.mp4", 1.0)), 100, null)!!.project
        assertEquals(listOf(0, 100, 130, 300, 600), p.cutPoints())
        assertEquals(100, p.nextCut(0))
        assertEquals(130, p.nextCut(100))
        assertEquals(600, p.nextCut(599))
        assertEquals(600, p.nextCut(600))
        assertEquals(300, p.previousCut(599))
        assertEquals(0, p.previousCut(100))
        assertEquals(0, p.previousCut(0))
    }
}

class RelinkTest {
    private val base = sequence(1)
    private val asset = base.assets.values.single()

    @Test
    fun `yeniden baglanan dosya klipleri korur`() {
        val moved = video("yeni.mp4", 12.0)
        val p = base.relink(asset.id, moved)!!
        assertEquals("content://yeni.mp4", p.assets.getValue(asset.id).uri)
        assertEquals(asset.id, p.assets.getValue(asset.id).id)
        assertEquals(base.layers, p.layers)
    }

    @Test
    fun `kisa dosyada klip kaynagin sonunda biter`() {
        val p = base.relink(asset.id, video("kisa.mp4", 4.0))!!
        p.assertValid()
        assertEquals(120, p.clips.single().duration)
    }

    @Test
    fun `turu farkli ya da klibin basina yetmeyen dosya baglanmaz`() {
        assertEquals(null, base.relink(asset.id, image()))
        val late = base.trimStart(base.clips.single().id, 200)
        assertEquals(null, late.relink(asset.id, video("kisa.mp4", 4.0)))
        assertEquals(null, base.relink(999, video()))
    }
}
