package com.gnsic.eleventhsec.core.ui

import com.gnsic.eleventhsec.core.edit.setProperty
import com.gnsic.eleventhsec.core.model.Clip
import com.gnsic.eleventhsec.core.model.Project
import com.gnsic.eleventhsec.core.model.Property
import com.gnsic.eleventhsec.core.plan.ClipPlan
import com.gnsic.eleventhsec.core.plan.LayerPlan
import com.gnsic.eleventhsec.core.plan.Size
import com.gnsic.eleventhsec.core.plan.clips
import com.gnsic.eleventhsec.core.plan.placement
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Kare merkezine göre ([x], [y]) proje pikselindeki en üst klip. Hiçbirinin üstünde değilse
 * [margin] piksel yakınındaki; küçük metinler de parmakla seçilebilsin.
 */
fun List<LayerPlan>.clipAt(x: Float, y: Float, margin: Float, size: (ClipPlan) -> Size): Long? {
    val topFirst = asReversed().flatMap { it.clips.asReversed() }
    fun hit(margin: Float) = topFirst.firstOrNull { it.placement(size(it)).contains(x, y, margin) }?.clipId
    return hit(0f) ?: hit(margin)
}

/**
 * Önizlemede parmakla taşıma, ölçekleme ve döndürme. Hareketler [start] haline eklenir; kare
 * ortasına ([snapDistance] proje pikseli yakınında), %100 ölçeğe ve dik açılara mıknatıslanır.
 */
class TransformGesture(private val start: ClipPlan, private val snapDistance: Float) {
    private var dx = 0f
    private var dy = 0f
    private var factor = 1f
    private var angle = 0f
    private var turning = false

    val x: Float get() = centered(start.x, dx)
    val y: Float get() = centered(start.y, dy)

    val scale: Float
        get() {
            val raw = start.scale * factor
            return if (factor != 1f && abs(raw - 1) <= SNAP_SCALE) 1f else raw.coerceIn(Property.SCALE.min, Property.SCALE.max)
        }

    val rotation: Float
        get() {
            if (!turning) return start.rotation
            val raw = start.rotation + angle
            val right = (raw / 90).roundToInt() * 90f
            return if (abs(raw - right) <= SNAP_DEGREES) right else raw
        }

    /** Klip bu eksende ortaya oturdu; kılavuz çizgisi gösterilir. */
    val centeredX: Boolean get() = dx != 0f && x == 0f
    val centeredY: Boolean get() = dy != 0f && y == 0f

    fun moveBy(dx: Float, dy: Float) {
        this.dx += dx
        this.dy += dy
    }

    fun scaleBy(factor: Float) {
        this.factor *= factor
    }

    /** Ölçeklerken parmaklar biraz döner; belirgin bir dönüşe kadar açı değişmez. */
    fun rotateBy(degrees: Float) {
        angle += degrees
        if (!turning && abs(angle) > DEAD_DEGREES) {
            turning = true
            angle = 0f
        }
    }

    /** Hareketin başındaki [project] üzerinde yalnızca değişen özellikleri [at] karesine yazar. */
    fun applyTo(project: Project, at: Int): Project {
        val changes = listOf(
            Triple(Property.X, start.x, x), Triple(Property.Y, start.y, y),
            Triple(Property.SCALE, start.scale, scale), Triple(Property.ROTATION, start.rotation, rotation),
        )
        return changes.filter { it.second != it.third }
            .fold(project) { p, (property, _, value) -> p.setProperty(start.clipId, property, value, at) }
    }

    private fun centered(from: Float, delta: Float): Float {
        val raw = from + delta
        return if (delta != 0f && abs(raw) <= snapDistance) 0f else raw
    }

    private companion object {
        const val SNAP_SCALE = 0.02f
        const val SNAP_DEGREES = 4f
        const val DEAD_DEGREES = 8f
    }
}

/** Klibin [properties] eğrilerinde [frame] çizelge karesinden sonraki ilk anahtar kare. */
fun Clip.nextKey(properties: Collection<Property>, frame: Int): Int? = keyFrames(properties).filter { it > frame }.minOrNull()

fun Clip.previousKey(properties: Collection<Property>, frame: Int): Int? = keyFrames(properties).filter { it < frame }.maxOrNull()

private fun Clip.keyFrames(properties: Collection<Property>): List<Int> =
    properties.flatMap { this[it].keys }.filter { it.frame in 0 until duration }.map { start + it.frame }
