package com.gnsic.eleventhsec.core.plan

import com.gnsic.eleventhsec.core.model.AudioContent
import com.gnsic.eleventhsec.core.model.Clip
import com.gnsic.eleventhsec.core.model.Fade
import com.gnsic.eleventhsec.core.model.Layer
import com.gnsic.eleventhsec.core.model.Project
import com.gnsic.eleventhsec.core.model.Property
import com.gnsic.eleventhsec.core.model.Transition
import com.gnsic.eleventhsec.core.model.assetId
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Çalma ya da dışa aktarma sırasında aynı okuyucunun sürdürülebileceğini gösteren kimlik. */
data class AudioKey(val layerId: Long, val assetId: Long, val speedPct: Int, val sourceAtFrameZero: Long)

/**
 * Kaynağı kesintisiz ilerleyen ses parçası. Bölünmüş ama yeri değişmemiş klipler tek parça okunur;
 * böylece kesme noktasında ne ek arama ne de ses farkı oluşur.
 */
class AudioRun internal constructor(
    val key: AudioKey,
    val startFrame: Int,
    val endFrame: Int,
    private val parts: List<Part>,
) {
    val assetId: Long get() = key.assetId
    val speedPct: Int get() = key.speedPct

    /** [startFrame] anındaki kaynak konumu, 1/100 kare; geçiş payı kaynağın başını aşarsa eksi olabilir. */
    val sourceAtStart: Long get() = key.sourceAtFrameZero + startFrame.toLong() * speedPct

    /** [frame] karesinin başındaki ve sonundaki kazanç; kare içinde doğrusal ilerler. */
    fun gainStart(frame: Int): Float = partAt(frame).gain(frame)
    fun gainEnd(frame: Int): Float = partAt(frame).gain(frame + 1)

    private fun partAt(frame: Int): Part = parts.lastOrNull { it.clip.start <= frame } ?: parts.first()

    internal class Part(val clip: Clip, private val head: Transition?, private val tail: Transition?) {
        fun gain(boundary: Int): Float {
            val local = boundary - clip.start
            var gain = clip[Property.VOLUME].at(local)
            gain *= if (head == null) clip.fadeIn.ramp(local)
            else sin(head.progress(boundary, clip.start) * QUARTER_TURN)
            gain *= if (tail == null) clip.fadeOut.ramp(clip.duration - local)
            else cos(tail.progress(boundary, clip.end) * QUARTER_TURN)
            return gain
        }

        private fun Fade.ramp(distance: Int): Float =
            if (length == 0) 1f else ((distance + hidden).toFloat() / length).coerceIn(0f, 1f)

        private fun Transition.progress(boundary: Int, cut: Int): Float =
            ((boundary - (cut - framesBefore)).toFloat() / duration).coerceIn(0f, 1f)
    }

    private companion object {
        const val QUARTER_TURN = (PI / 2).toFloat()
    }
}

/** Projedeki duyulabilir ses parçalarını çıkarır. */
object AudioPlanner {

    fun plan(project: Project): List<AudioRun> = project.layers.filterNot { it.muted }.flatMap { runs(project, it) }

    private fun runs(project: Project, layer: Layer): List<AudioRun> {
        val runs = ArrayList<AudioRun>()
        var parts = ArrayList<AudioRun.Part>()

        fun flush(next: Clip?) {
            if (parts.isEmpty()) return
            val first = parts.first().clip
            val last = parts.last().clip
            val head = first.transitionIn?.framesBefore ?: 0
            val tail = next?.transitionIn?.framesAfter ?: 0
            runs += AudioRun(
                key = AudioKey(layer.id, first.assetId!!, first.speedPct, first.sourceIn - first.start.toLong() * first.speedPct),
                startFrame = first.start - head,
                endFrame = last.end + tail,
                parts = parts,
            )
            parts = ArrayList()
        }

        for ((i, clip) in layer.clips.withIndex()) {
            val previous = parts.lastOrNull()?.clip
            if (previous != null && !(clip.audible(project) && clip.continues(previous))) flush(clip)
            if (clip.audible(project)) {
                parts += AudioRun.Part(clip, clip.transitionIn, layer.clips.getOrNull(i + 1)?.transitionIn)
            }
        }
        flush(null)
        return runs
    }

    private fun Clip.audible(project: Project): Boolean {
        val asset = (if (content.timed) project.assets[assetId] else null) ?: return false
        val volume = this[Property.VOLUME]
        val silent = volume.keys.isEmpty() && volume.value <= 0f
        return (content is AudioContent || asset.hasAudio) && !silent
    }

    private fun Clip.continues(left: Clip): Boolean =
        transitionIn == null && left.end == start && left.assetId == assetId &&
            left.speedPct == speedPct && left.sourceAt(left.duration) == sourceIn
}
