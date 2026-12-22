package com.gnsic.eleventhsec.core.edit

import com.gnsic.eleventhsec.core.RandomEdits
import com.gnsic.eleventhsec.core.assertSoundsSame
import com.gnsic.eleventhsec.core.assertValid
import com.gnsic.eleventhsec.core.clips
import com.gnsic.eleventhsec.core.io.ProjectJson
import com.gnsic.eleventhsec.core.model.Project
import org.junit.Assert.assertEquals
import org.junit.Test

class RandomEditsTest {
    @Test
    fun `binlerce rastgele duzenleme hicbir kurali bozmaz`() {
        for (seed in 0 until 300) {
            val edits = RandomEdits(seed)
            repeat(150) { step ->
                try {
                    edits.step().assertValid()
                } catch (e: Throwable) {
                    throw AssertionError("tohum=$seed adım=$step: ${e.message}", e)
                }
            }
            assertEquals(edits.project, ProjectJson.decode(ProjectJson.encode(edits.project)))
        }
    }

    @Test
    fun `geri al her adimi aynen dondurur`() {
        for (seed in 0 until 40) {
            val edits = RandomEdits(seed)
            val history = History(edits.project, limit = 1000)
            val states = mutableListOf<Project>(edits.project)
            repeat(120) {
                val next = edits.step()
                if (next != states.last()) states += next
                history.commit(next)
            }
            for (expected in states.dropLast(1).reversed()) assertEquals(expected, history.undo())
            for (expected in states.drop(1)) assertEquals(expected, history.redo())
        }
    }

    @Test
    fun `sesi ayirmak hicbir projede duyulani degistirmez`() {
        for (seed in 0 until 100) {
            val edits = RandomEdits(seed)
            repeat(60) { edits.step() }
            for (clip in edits.project.clips) {
                val detached = edits.project.detachAudio(clip.id)?.project ?: continue
                try {
                    detached.assertValid()
                    assertSoundsSame(edits.project, detached)
                } catch (e: Throwable) {
                    throw AssertionError("tohum=$seed klip=${clip.id}: ${e.message}", e)
                }
            }
        }
    }
}
