package com.gnsic.eleventhsec.core

import com.gnsic.eleventhsec.core.edit.insertMedia
import com.gnsic.eleventhsec.core.model.Asset
import com.gnsic.eleventhsec.core.model.AssetKind
import com.gnsic.eleventhsec.core.model.Clip
import com.gnsic.eleventhsec.core.model.LayerKind
import com.gnsic.eleventhsec.core.model.Project
import com.gnsic.eleventhsec.core.model.UNITS_PER_FRAME
import com.gnsic.eleventhsec.core.model.assetId
import com.gnsic.eleventhsec.core.model.frames
import com.gnsic.eleventhsec.core.model.maxDuration
import com.gnsic.eleventhsec.core.plan.AudioPlanner
import com.gnsic.eleventhsec.core.time.FrameRate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

fun emptyProject(rate: FrameRate = FrameRate.FPS_30) =
    Project(id = "p", name = "Test", width = 1920, height = 1080, frameRate = rate)

fun video(name: String = "a.mp4", seconds: Double = 10.0, audio: Boolean = true) = Asset(
    id = 0, uri = "content://$name", name = name, kind = AssetKind.VIDEO,
    durationUs = (seconds * 1e6).toLong(), width = 1920, height = 1080, hasAudio = audio, frameDurationUs = 33_333,
)

fun image(name: String = "a.png") = Asset(
    id = 0, uri = "content://$name", name = name, kind = AssetKind.IMAGE, width = 800, height = 600,
)

fun sound(name: String = "a.m4a", seconds: Double = 10.0) = Asset(
    id = 0, uri = "content://$name", name = name, kind = AssetKind.AUDIO,
    durationUs = (seconds * 1e6).toLong(), hasAudio = true,
)

/** Tek katmana art arda [count] video klibi dizer. */
fun sequence(count: Int, rate: FrameRate = FrameRate.FPS_30, seconds: Double = 10.0): Project =
    emptyProject(rate).insertMedia(List(count) { video("v$it.mp4", seconds) }, at = 0, layerId = null)!!.project

val Project.clips: List<Clip> get() = layers.flatMap { it.clips }

/**
 * Duyulan ses, kare kare: "çizelge karesi, dosya, dosyadaki konum, hız" → karenin başındaki ve sonundaki kazanç.
 * Dosyanın dışına düşen kareler sessizdir, sayılmaz.
 */
private fun Project.heard(): Map<String, Pair<Float, Float>> {
    val heard = sortedMapOf<String, Pair<Float, Float>>()
    for (run in AudioPlanner.plan(this)) {
        val end = assets.getValue(run.assetId).frames(frameRate).toLong() * UNITS_PER_FRAME
        for (frame in run.startFrame until run.endFrame) {
            val source = run.sourceAtStart + (frame - run.startFrame).toLong() * run.speedPct
            if (source !in 0 until end) continue
            // Aynı sesin aynı yeri iki katmanda birden çalıyorsa kazançlar toplanır.
            heard.merge("%06d: %d @%d %%%d".format(frame, run.assetId, source, run.speedPct), run.gainStart(frame) to run.gainEnd(frame)) { a, b ->
                a.first + b.first to a.second + b.second
            }
        }
    }
    return heard
}

fun assertSoundsSame(expected: Project, actual: Project) {
    val before = expected.heard()
    val after = actual.heard()
    assertEquals("duyulan kareler", before.keys.joinToString("\n"), after.keys.joinToString("\n"))
    for ((at, gain) in before) {
        assertEquals("$at başındaki kazanç", gain.first, after.getValue(at).first, 1e-4f)
        assertEquals("$at sonundaki kazanç", gain.second, after.getValue(at).second, 1e-4f)
    }
}

/** Her düzenlemeden sonra doğru kalması gereken kurallar. */
fun Project.assertValid() {
    val ids = layers.map { it.id } + clips.map { it.id }
    assertEquals("kimlikler benzersiz", ids.size, ids.toSet().size)
    assertTrue("nextId kullanılmamış", ids.all { it < nextId })
    assertEquals("ses katmanları altta", layers.sortedBy { it.kind }, layers)
    for (layer in layers) {
        for ((i, clip) in layer.clips.withIndex()) {
            assertTrue("başlangıç ≥ 0: $clip", clip.start >= 0)
            assertTrue("süre ≥ 1: $clip", clip.duration >= 1)
            assertEquals("katman türü: $clip", layer.kind, clip.content.layerKind)
            assertTrue("kaynak başı ≥ 0: $clip", clip.sourceIn >= 0)
            assertTrue("kaynağın dışına taşma yok: $clip", clip.duration <= maxDuration(clip))
            clip.assetId?.let { assertTrue("medya kayıtlı: $clip", it in assets) }
            for (anim in clip.props.values) {
                assertEquals(anim.keys.sortedBy { it.frame }.distinctBy { it.frame }, anim.keys)
            }
            val previous = layer.clips.getOrNull(i - 1)
            if (previous != null) assertTrue("çakışma yok: $previous / $clip", previous.end <= clip.start)
            clip.transitionIn?.let { t ->
                assertEquals("geçiş yalnızca bitişik kliplerde", previous?.end, clip.start)
                assertEquals(LayerKind.VISUAL, layer.kind)
                assertTrue("geçiş süresi ≥ 1", t.duration >= 1)
                assertTrue("geçiş sol klibe sığar", t.framesBefore <= previous!!.duration)
                val nextBefore = layer.clips.getOrNull(i + 1)?.transitionIn?.framesBefore ?: 0
                assertTrue("geçişler klip içinde çakışmaz", t.framesAfter + nextBefore <= clip.duration)
            }
        }
    }
}
