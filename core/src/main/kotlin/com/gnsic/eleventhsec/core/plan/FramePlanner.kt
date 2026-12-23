package com.gnsic.eleventhsec.core.plan

import com.gnsic.eleventhsec.core.model.Clip
import com.gnsic.eleventhsec.core.model.Content
import com.gnsic.eleventhsec.core.model.ImageContent
import com.gnsic.eleventhsec.core.model.Layer
import com.gnsic.eleventhsec.core.model.LayerKind
import com.gnsic.eleventhsec.core.model.Project
import com.gnsic.eleventhsec.core.model.Property
import com.gnsic.eleventhsec.core.model.TransitionType
import com.gnsic.eleventhsec.core.model.UNITS_PER_FRAME
import com.gnsic.eleventhsec.core.model.VideoContent
import com.gnsic.eleventhsec.core.model.assetId
import com.gnsic.eleventhsec.core.model.frames

/** Bir katmanın tek karede çizilecek hali. */
sealed interface LayerPlan

data class ClipPlan(
    val clipId: Long,
    val content: Content,
    /** Kaynak konumu, 1/100 proje karesi; görsel ve metinde 0. */
    val source: Long,
    val x: Float,
    val y: Float,
    val scale: Float,
    val rotation: Float,
    val opacity: Float,
    val speedPct: Int = 100,
) : LayerPlan

data class TransitionPlan(
    val from: ClipPlan,
    val to: ClipPlan,
    val type: TransitionType,
    /** 0 ile 1 arasında; uçlar hiç gösterilmez, çünkü geçişin iki yanındaki kareler zaten saf haldir. */
    val progress: Float,
) : LayerPlan

/**
 * (proje, kare) → çizim listesi. Önizleme de dışa aktarma da yalnızca bunu çizer; bu yüzden
 * ekranda görülen kare ile dosyaya yazılan kare aynıdır.
 */
object FramePlanner {

    /** Alttan üste doğru sıralı çizim listesi. */
    fun plan(project: Project, frame: Int): List<LayerPlan> {
        val out = ArrayList<LayerPlan>(project.layers.size)
        for (i in project.layers.indices.reversed()) {
            val layer = project.layers[i]
            if (layer.kind != LayerKind.VISUAL || layer.hidden) continue
            planLayer(project, layer, frame)?.let(out::add)
        }
        return out
    }

    /**
     * [frame] karesinden sonraki [horizon] karede ilk kez görünecek videolar, ilk kareleriyle.
     * Çözücüler kesme anına kadar hazır olsun diye kullanılır.
     */
    fun upcomingVideos(project: Project, frame: Int, horizon: Int): List<ClipPlan> {
        val out = ArrayList<ClipPlan>()
        for (layer in project.layers) {
            if (layer.kind != LayerKind.VISUAL || layer.hidden) continue
            for ((i, clip) in layer.clips.withIndex()) {
                val shownAt = clip.shownAt
                if (shownAt > frame + horizon) break
                if (shownAt <= frame || clip.content !is VideoContent) continue
                if (i > 0 && clip.continuesSource(layer.clips[i - 1])) continue
                out += clipPlan(project, layer, i, shownAt)
                break
            }
        }
        return out
    }

    /** [frame] karesinden sonraki [horizon] karede ilk kez görünecek görseller, ilk kareleriyle. */
    fun upcomingImages(project: Project, frame: Int, horizon: Int): List<ClipPlan> {
        val out = ArrayList<ClipPlan>()
        for (layer in project.layers) {
            if (layer.kind != LayerKind.VISUAL || layer.hidden) continue
            for ((i, clip) in layer.clips.withIndex()) {
                val shownAt = clip.shownAt
                if (shownAt > frame + horizon) break
                if (shownAt > frame && clip.content is ImageContent) out += clipPlan(project, layer, i, shownAt)
            }
        }
        return out
    }

    /** Klibin ilk göründüğü kare: varsa geçişinin başı. */
    private val Clip.shownAt get() = start - (transitionIn?.framesBefore ?: 0)

    /**
     * [from] ve sonrasında, görünen videoların önceki kareleri çözmeden gösterilebileceği ilk kare:
     * kaynağın anahtar karesi ya da klibin bittiği yer. [syncAfter], medyada verilen anda (µs) ya da
     * sonrasında bilinen ilk anahtar kareyi döndürür. Hiçbiri bilinmiyorsa null.
     */
    fun nextSyncFrame(project: Project, from: Int, syncAfter: (assetId: Long, us: Long) -> Long?): Int? {
        var latest: Int? = null
        for (layer in project.layers) {
            if (layer.kind != LayerKind.VISUAL || layer.hidden) continue
            val index = layer.indexAt(from)
            val clip = layer.clips.getOrNull(index) ?: continue
            if (clip.content !is VideoContent) continue
            fun target(frame: Int) = project.targetUs(clipPlan(project, layer, index, frame))
            val sync = syncAfter(clip.assetId!!, target(from)) ?: continue
            var frame = from
            while (frame < clip.end && target(frame) < sync) frame++
            latest = maxOf(latest ?: 0, frame)
        }
        return latest
    }

    private fun planLayer(project: Project, layer: Layer, frame: Int): LayerPlan? {
        val index = layer.indexAt(frame)
        if (index < 0) return null
        val clip = layer.clips[index]

        clip.transitionIn?.let { t ->
            if (frame < clip.start + t.framesAfter) return transition(project, layer, index, frame)
        }
        layer.clips.getOrNull(index + 1)?.transitionIn?.let { t ->
            if (frame >= clip.end - t.framesBefore) return transition(project, layer, index + 1, frame)
        }
        return clipPlan(project, layer, index, frame).takeIf { it.opacity > 0f }
    }

    /** [index] klibi ile solundaki arasındaki geçiş. */
    private fun transition(project: Project, layer: Layer, index: Int, frame: Int): TransitionPlan {
        val clip = layer.clips[index]
        val t = clip.transitionIn!!
        return TransitionPlan(
            from = clipPlan(project, layer, index - 1, frame),
            to = clipPlan(project, layer, index, frame),
            type = t.type,
            progress = (frame - (clip.start - t.framesBefore) + 1f) / (t.duration + 1f),
        )
    }

    private fun clipPlan(project: Project, layer: Layer, index: Int, frame: Int): ClipPlan {
        val clip = layer.clips[index]
        val local = frame - clip.start
        var opacity = clip[Property.OPACITY].at(local)
        if (clip.transitionIn == null) opacity *= clip.fadeIn.factor(local)
        if (layer.clips.getOrNull(index + 1)?.transitionIn == null) opacity *= clip.fadeOut.factor(clip.duration - 1 - local)
        return ClipPlan(
            clipId = clip.id,
            content = clip.content,
            source = project.heldSource(clip, local),
            x = clip[Property.X].at(local),
            y = clip[Property.Y].at(local),
            scale = clip[Property.SCALE].at(local),
            rotation = clip[Property.ROTATION].at(local),
            opacity = opacity,
            speedPct = clip.speedPct,
        )
    }

    /** Kaynağın ötesine geçen geçiş payında kenardaki kare tutulur. */
    private fun Project.heldSource(clip: Clip, local: Int): Long {
        val source = clip.sourceAt(local)
        val asset = (if (clip.content.timed) assets[clip.assetId] else null) ?: return source
        return source.coerceIn(0, asset.frames(frameRate).toLong() * UNITS_PER_FRAME - 1)
    }
}

/** [clip] videosunun kaynağında aranacak an, µs: bu anda ekranda olan kaynak karesi gösterilir. */
fun Project.targetUs(clip: ClipPlan): Long {
    val asset = assets.getValue((clip.content as VideoContent).assetId)
    return SourceSampler.timeUs(clip.source, frameRate) + SourceSampler.toleranceUs(asset.frameDurationUs, clip.speedPct, frameRate)
}

/** Bu klip, [left] klibinin kaynağını kaldığı kareden aynı hızla sürdürüyor mu? */
internal fun Clip.continuesSource(left: Clip): Boolean =
    left.end == start && left.assetId == assetId && left.speedPct == speedPct && left.sourceAt(left.duration) == sourceIn

/** [frame] karesini kaplayan klibin sırası, yoksa -1. */
fun Layer.indexAt(frame: Int): Int {
    var low = 0
    var high = clips.size - 1
    while (low <= high) {
        val mid = (low + high) ushr 1
        val clip = clips[mid]
        when {
            frame < clip.start -> high = mid - 1
            frame >= clip.end -> low = mid + 1
            else -> return mid
        }
    }
    return -1
}

/** Katmanda çizilecek klipler: tek klip ya da geçişin iki yanı. */
val LayerPlan.clips: List<ClipPlan>
    get() = when (this) {
        is ClipPlan -> listOf(this)
        is TransitionPlan -> listOf(from, to)
    }
