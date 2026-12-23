package com.gnsic.eleventhsec.core.edit

import com.gnsic.eleventhsec.core.RandomEdits
import com.gnsic.eleventhsec.core.assertSoundsSame
import com.gnsic.eleventhsec.core.assertValid
import com.gnsic.eleventhsec.core.clips
import com.gnsic.eleventhsec.core.io.ProjectJson
import com.gnsic.eleventhsec.core.model.Project
import com.gnsic.eleventhsec.core.plan.ClipPlan
import com.gnsic.eleventhsec.core.plan.FramePlanner
import com.gnsic.eleventhsec.core.plan.LayerPlan
import com.gnsic.eleventhsec.core.plan.TransitionPlan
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
            val project = edits.project.copy(layers = edits.project.layers.mapIndexed { i, it -> it.copy(muted = i % 3 == 2) })
            for (clip in project.clips) {
                val detached = project.detachAudio(clip.id)?.project ?: continue
                try {
                    detached.assertValid()
                    assertSoundsSame(project, detached)
                } catch (e: Throwable) {
                    throw AssertionError("tohum=$seed klip=${clip.id}: ${e.message}", e)
                }
            }
        }
    }

    @Test
    fun `bolmek hicbir projede goruntuyu ve sesi degistirmez`() {
        for (seed in 0 until 100) {
            val edits = RandomEdits(seed)
            repeat(60) { edits.step() }
            val project = edits.project
            for (clip in project.clips) for (at in listOf(clip.start + 1, (clip.start + clip.end) / 2, clip.end - 1)) {
                val split = project.split(clip.id, at)?.project ?: continue
                try {
                    split.assertValid()
                    for (frame in clip.start - 60..clip.end + 60) assertEquals("$frame", project.seen(frame), split.seen(frame))
                    assertSoundsSame(project, split)
                } catch (e: Throwable) {
                    throw AssertionError("tohum=$seed klip=${clip.id} kare=$at: ${e.message}", e)
                }
            }
        }
    }

    /** Karenin çizim listesi; bölünen klibin yeni kimliği görüntüye girmez. */
    private fun Project.seen(frame: Int): List<LayerPlan> = FramePlanner.plan(this, frame).map { plan ->
        when (plan) {
            is ClipPlan -> plan.copy(clipId = 0)
            is TransitionPlan -> plan.copy(from = plan.from.copy(clipId = 0), to = plan.to.copy(clipId = 0))
        }
    }
}
