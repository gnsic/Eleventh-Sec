package com.gnsic.eleventhsec.core.io

import com.gnsic.eleventhsec.core.sequence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ProjectStoreTest {
    @get:Rule
    val temp = TemporaryFolder()
    private val folder by lazy { File(temp.root, "projects") }
    private val store by lazy { ProjectStore(folder) }

    @Test
    fun `kaydedilen proje aynen geri okunur`() {
        assertTrue(store.list().isEmpty())
        val project = sequence(3).copy(id = "a", name = "Tatil")
        store.save(project)
        assertEquals(project, store.load("a"))
        store.save(project.copy(name = "Tatil 2"))
        assertEquals(listOf("Tatil 2"), store.list().map { it.project!!.name })
        assertEquals("geçici dosya kalmaz", listOf("a.json"), folder.list()!!.toList())
    }

    @Test
    fun `liste en son degisenden baslar`() {
        for ((i, id) in listOf("a", "b", "c").withIndex()) {
            store.save(sequence(1).copy(id = id))
            File(folder, "$id.json").setLastModified(1_000_000L * (i + 1))
        }
        assertEquals(listOf("c", "b", "a"), store.list().map { it.id })
    }

    @Test
    fun `bozuk dosya listeyi engellemez ve silinebilir`() {
        store.save(sequence(1).copy(id = "a"))
        File(folder, "b.json").writeText("{ bozuk")
        val broken = store.list().single { it.id == "b" }
        assertNull(broken.project)
        store.delete("b")
        assertEquals(listOf("a"), store.list().map { it.id })
    }

    @Test
    fun `yarida kalan yazma eski projeyi bozmaz`() {
        store.save(sequence(1).copy(id = "a", name = "Eski"))
        File(folder, "a.json.tmp").writeText("{ \"version\":1, \"proj")
        assertEquals("Eski", store.list().single().project!!.name)
    }

    @Test
    fun `kopya bagimsiz projedir`() {
        val original = sequence(2).copy(id = "a", name = "Asıl")
        store.save(original)
        val copy = store.duplicate("a", "Kopya")
        assertNotEquals("a", copy.id)
        assertEquals(original.layers, copy.layers)
        store.delete("a")
        assertEquals("Kopya", store.load(copy.id).name)
    }

    @Test
    fun `kullanilan dosya adresleri toplanir`() {
        store.save(sequence(2).copy(id = "a"))
        store.save(sequence(1).copy(id = "b"))
        assertEquals(setOf("content://v0.mp4", "content://v1.mp4"), store.usedUris())
    }
}
