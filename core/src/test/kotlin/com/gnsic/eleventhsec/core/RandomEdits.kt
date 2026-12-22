package com.gnsic.eleventhsec.core

import com.gnsic.eleventhsec.core.edit.*
import com.gnsic.eleventhsec.core.model.Easing
import com.gnsic.eleventhsec.core.model.LayerKind
import com.gnsic.eleventhsec.core.model.Project
import com.gnsic.eleventhsec.core.model.Property
import com.gnsic.eleventhsec.core.model.TextContent
import com.gnsic.eleventhsec.core.model.TransitionType
import com.gnsic.eleventhsec.core.time.FrameRate
import kotlin.random.Random

/** Gerçek bir kullanıcının yapabileceği rastgele düzenlemeler. */
class RandomEdits(seed: Int) {
    private val random = Random(seed)
    var project: Project = emptyProject(FrameRate.entries[random.nextInt(3)])
        private set

    fun frame(): Int = random.nextInt(-20, project.duration + 60)

    fun step(): Project {
        val p = project
        val clip = p.clips.randomOrNull(random)
        val layer = p.layers.randomOrNull(random)
        if (clip == null || layer == null) {
            project = add(p)
            return project
        }
        val property = Property.entries.random(random)
        project = when (random.nextInt(24)) {
            0, 1 -> if (p.clips.size < 40) add(p) else p.delete(clip.id)
            2, 3, 4 -> p.split(clip.id, random.nextInt(clip.start, clip.end + 1))?.project ?: p
            5, 6 -> p.trimStart(clip.id, clip.start + random.nextInt(-40, 40))
            7, 8 -> p.trimEnd(clip.id, clip.end + random.nextInt(-40, 40))
            9, 10 -> p.move(clip.id, layer.id, frame())
            11 -> p.moveToNewLayer(clip.id, random.nextInt(p.layers.size + 1), frame())
            12 -> p.delete(clip.id)
            13 -> p.rippleDelete(clip.id)
            14 -> p.duplicate(clip.id)?.project ?: p
            15, 16 -> p.setSpeed(clip.id, random.nextInt(10, 500))
            17 -> p.toggleKeyframe(clip.id, property, random.nextInt(clip.start, clip.end))
            18 -> p.setProperty(clip.id, property, random.nextFloat() * 4 - 1, random.nextInt(clip.start, clip.end))
            19 -> p.setFade(clip.id, random.nextInt(30), random.nextInt(30))
            20, 21 -> p.setTransition(clip.id, TransitionType.entries.random(random), random.nextInt(1, 90))
            22 -> p.detachAudio(clip.id)?.project ?: p
            else -> p.moveLayer(layer.id, random.nextInt(p.layers.size))
                .setEasing(clip.id, property, clip.start, Easing.entries.random(random))
        }
        return project
    }

    private fun add(p: Project): Project = when (random.nextInt(5)) {
        0, 1 -> p.insertMedia(List(random.nextInt(1, 4)) { video("v${random.nextInt(4)}", 0.5 + random.nextInt(6)) }, frame(), p.layers.randomOrNull(random)?.id)!!.project
        2 -> p.insertMedia(listOf(sound("s${random.nextInt(2)}", 0.3 + random.nextInt(5))), frame(), null)!!.project
        3 -> p.insertMedia(listOf(image()), frame(), p.layers.randomOrNull(random)?.id)!!.project
        else -> if (random.nextBoolean()) p.insertText(TextContent("metin"), frame(), null).project
        else p.addLayer(LayerKind.entries.random(random)).project
    }
}
