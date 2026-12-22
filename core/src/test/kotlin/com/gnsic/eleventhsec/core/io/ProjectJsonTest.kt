package com.gnsic.eleventhsec.core.io

import com.gnsic.eleventhsec.core.edit.insertText
import com.gnsic.eleventhsec.core.edit.setFade
import com.gnsic.eleventhsec.core.edit.setProperty
import com.gnsic.eleventhsec.core.edit.setSpeed
import com.gnsic.eleventhsec.core.edit.setTransition
import com.gnsic.eleventhsec.core.edit.toggleKeyframe
import com.gnsic.eleventhsec.core.emptyProject
import com.gnsic.eleventhsec.core.model.Property
import com.gnsic.eleventhsec.core.model.TextContent
import com.gnsic.eleventhsec.core.model.TextStyle
import com.gnsic.eleventhsec.core.model.TransitionType
import com.gnsic.eleventhsec.core.sequence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ProjectJsonTest {
    @Test
    fun `kaydedilen proje aynen geri okunur`() {
        val base = sequence(3)
        val (a, b, c) = base.layers.single().clips
        val p = base.setTransition(c.id, TransitionType.GLITCH, 15)
            .setSpeed(a.id, 150)
            .setFade(b.id, 5, 7)
            .toggleKeyframe(b.id, Property.OPACITY, 310).setProperty(b.id, Property.OPACITY, 0.25f, 330)
            .insertText(TextContent("İğne ü ş\n\"tırnak\"", TextStyle(bold = true)), 12, null).project
        assertEquals(p, ProjectJson.decode(ProjectJson.encode(p)))
    }

    @Test
    fun `bilinmeyen alanlar yok sayilir bozuk dosya acik hata verir`() {
        val json = ProjectJson.encode(emptyProject())
        assertEquals(emptyProject(), ProjectJson.decode(json.replaceFirst("{", "{\"gelecek\":1,")))
        assertThrows(ProjectFormatException::class.java) { ProjectJson.decode("{\"yarım\":") }
        assertThrows(ProjectFormatException::class.java) { ProjectJson.decode("") }
    }

    @Test
    fun `daha yeni surumde yazilmis dosya acilmaz`() {
        val json = ProjectJson.encode(emptyProject()).replaceFirst("\"version\":1", "\"version\":999")
        assertThrows(ProjectFormatException::class.java) { ProjectJson.decode(json) }
    }
}
