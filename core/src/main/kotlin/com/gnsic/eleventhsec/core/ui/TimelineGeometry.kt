package com.gnsic.eleventhsec.core.ui

import com.gnsic.eleventhsec.core.edit.Selection
import com.gnsic.eleventhsec.core.model.Clip
import com.gnsic.eleventhsec.core.model.Layer
import com.gnsic.eleventhsec.core.model.LayerKind
import com.gnsic.eleventhsec.core.model.Project
import kotlin.math.abs
import kotlin.math.floor

/** Zaman çizelgesinde dokunulan şey. */
sealed interface Hit {
    data object None : Hit
    data object Ruler : Hit
    data class Header(val layerId: Long) : Hit
    data class OnClip(val clipId: Long) : Hit

    /** Seçili klibin kırpma tutamacı. */
    data class Edge(val clipId: Long, val atStart: Boolean) : Hit

    /** [clipId] ile solundaki klip arasındaki geçiş işareti. */
    data class Cut(val clipId: Long) : Hit

    /** Katmanda boş yer. */
    data class Row(val layerId: Long) : Hit
}

/** Sürüklenen klibin bırakılacağı yer. */
sealed interface Drop {
    data class Into(val layerId: Long) : Drop
    data class NewLayer(val index: Int) : Drop
}

/** Piksel ölçüleri. [touch]: parmakla rahat tutulan en küçük genişlik. */
class TimelineMetrics(val header: Float, val ruler: Float, val row: Float, val gap: Float, val touch: Float)

/** Kare ↔ piksel dönüşümü ve dokunma isabeti. Kafa sabittir, çizelge altından kayar. */
class TimelineGeometry(val metrics: TimelineMetrics) {
    var width = 0f
    var height = 0f
    var scrollY = 0f

    /** Kafanın durduğu kare. */
    var frame = 0
    var pxPerFrame = 1f

    val playheadX: Float get() = metrics.header + (width - metrics.header) / 2

    private val pitch get() = metrics.row + metrics.gap

    fun x(frame: Int): Float = playheadX + (frame - this.frame) * pxPerFrame

    fun frameAt(x: Float): Int = frame + floor((x - playheadX) / pxPerFrame).toInt()

    fun top(row: Int): Float = metrics.ruler + row * pitch - scrollY

    fun rowAt(y: Float): Int = floor((y - metrics.ruler + scrollY) / pitch).toInt()

    /** Son katmanın altında bir satırlık boşluk bırakacak kadar kaydırılabilir. */
    fun clampScroll(rows: Int) {
        val content = rows * pitch + metrics.row
        scrollY = scrollY.coerceIn(0f, maxOf(content - (height - metrics.ruler), 0f))
    }

    /** [index] klibinin solunda geçiş işareti gösterilecek kadar yer var mı? */
    fun showsCut(layer: Layer, index: Int): Boolean {
        val clip = layer.clips[index]
        val left = layer.clips.getOrNull(index - 1) ?: return false
        return layer.kind == LayerKind.VISUAL && left.end == clip.start &&
            minOf(left.duration, clip.duration) * pxPerFrame >= metrics.touch
    }

    fun hit(project: Project, selection: Selection, x: Float, y: Float): Hit {
        if (y < metrics.ruler) return Hit.Ruler
        val layer = project.layers.getOrNull(rowAt(y)) ?: return Hit.None
        if (x < metrics.header) return Hit.Header(layer.id)
        if (selection is Selection.OfClip) {
            layer.clips.firstOrNull { it.id == selection.id }?.let { edge(it, x) }?.let { return it }
        }
        for (i in layer.clips.indices) {
            if (showsCut(layer, i) && abs(x - x(layer.clips[i].start)) <= metrics.touch / 2) return Hit.Cut(layer.clips[i].id)
        }
        val near = layer.clips.minByOrNull { distance(it, x) }
        return if (near != null && distance(near, x) <= metrics.touch / 3) Hit.OnClip(near.id) else Hit.Row(layer.id)
    }

    private fun edge(clip: Clip, x: Float): Hit? {
        val left = x(clip.start)
        val right = x(clip.end)
        val inner = minOf(metrics.touch, right - left) / 3
        return when (x) {
            in left - metrics.touch..left + inner -> Hit.Edge(clip.id, atStart = true)
            in right - inner..right + metrics.touch -> Hit.Edge(clip.id, atStart = false)
            else -> null
        }
    }

    /** Dokunulan noktanın klibe piksel uzaklığı; üzerindeyse 0. */
    private fun distance(clip: Clip, x: Float): Float =
        if (x < x(clip.start)) x(clip.start) - x else if (x >= x(clip.end)) x - x(clip.end) + 0.01f else 0f

    /** [kind] türünde bir klip [y] yüksekliğinde bırakılırsa gideceği yer; kendi grubunun dışı yeni katmandır. */
    fun drop(project: Project, kind: LayerKind, y: Float): Drop {
        val first = project.layers.indexOfFirst { it.kind >= kind }.let { if (it < 0) project.layers.size else it }
        val count = project.layers.count { it.kind == kind }
        val row = rowAt(y)
        return when {
            row < first -> Drop.NewLayer(first)
            row >= first + count -> Drop.NewLayer(first + count)
            else -> Drop.Into(project.layers[row].id)
        }
    }
}
