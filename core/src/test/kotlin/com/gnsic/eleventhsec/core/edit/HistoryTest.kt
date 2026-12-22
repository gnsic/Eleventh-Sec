package com.gnsic.eleventhsec.core.edit

import com.gnsic.eleventhsec.core.emptyProject
import com.gnsic.eleventhsec.core.model.LayerKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryTest {
    @Test
    fun `geri al ve yinele ayni durumlari dondurur`() {
        val p0 = emptyProject()
        val p1 = p0.addLayer(LayerKind.VISUAL).project
        val p2 = p1.addLayer(LayerKind.AUDIO).project
        val h = History(p0)
        assertFalse(h.canUndo)
        h.commit(p1)
        h.commit(p2)
        assertSame(p1, h.undo())
        assertSame(p0, h.undo())
        assertSame(p0, h.undo())
        assertSame(p1, h.redo())
        assertTrue(h.canRedo)
        h.commit(p0.addLayer(LayerKind.AUDIO).project)
        assertFalse("yeni düzenleme yinelemeyi siler", h.canRedo)
    }

    @Test
    fun `degisiklik yoksa adim eklenmez ve sinir asilmaz`() {
        val h = History(emptyProject(), limit = 3)
        h.commit(h.current)
        assertFalse(h.canUndo)
        repeat(10) { h.commit(h.current.addLayer(LayerKind.VISUAL).project) }
        repeat(20) { h.undo() }
        assertEquals(7, h.current.layers.size)
    }
}
