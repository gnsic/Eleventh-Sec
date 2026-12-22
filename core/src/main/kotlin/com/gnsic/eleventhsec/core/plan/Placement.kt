package com.gnsic.eleventhsec.core.plan

import com.gnsic.eleventhsec.core.model.Asset
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

data class Size(val width: Float, val height: Float)

/** Ölçek 1 iken medyanın proje pikseli cinsinden boyutu: oranını koruyarak kareye tam sığar. */
fun Asset.fitted(canvasWidth: Int, canvasHeight: Int): Size {
    if (width <= 0 || height <= 0) return Size(canvasWidth.toFloat(), canvasHeight.toFloat())
    val scale = minOf(canvasWidth.toFloat() / width, canvasHeight.toFloat() / height)
    return Size(width * scale, height * scale)
}

/** Klibin karedeki yeri: kare merkezine göre konum (aşağısı artı), proje pikseli boyut, saat yönünde açı. */
class Placement(val x: Float, val y: Float, val width: Float, val height: Float, rotation: Float) {
    private val cos = cos(Math.toRadians(rotation.toDouble())).toFloat()
    private val sin = sin(Math.toRadians(rotation.toDouble())).toFloat()

    fun contains(px: Float, py: Float, margin: Float = 0f): Boolean {
        val dx = px - x
        val dy = py - y
        return abs(dx * cos + dy * sin) <= width / 2 + margin && abs(dy * cos - dx * sin) <= height / 2 + margin
    }

    /** Sol üstten saat yönünde dört köşe, (x, y) çiftleri. */
    fun corners(out: FloatArray) {
        for (i in 0 until 4) {
            val cx = if (i == 0 || i == 3) -width / 2 else width / 2
            val cy = if (i < 2) -height / 2 else height / 2
            out[i * 2] = x + cx * cos - cy * sin
            out[i * 2 + 1] = y + cx * sin + cy * cos
        }
    }

    /** Sol altı (0, 0), sağ üstü (1, 1) olan birim kareyi GL kırpma uzayına taşıyan, sütun öncelikli 3×3 matris. */
    fun toClipSpace(canvasWidth: Int, canvasHeight: Int, out: FloatArray) {
        val sx = 2f / canvasWidth
        val sy = -2f / canvasHeight
        out[0] = width * cos * sx
        out[1] = width * sin * sy
        out[2] = 0f
        out[3] = height * sin * sx
        out[4] = -height * cos * sy
        out[5] = 0f
        out[6] = x * sx - (out[0] + out[3]) / 2
        out[7] = y * sy - (out[1] + out[4]) / 2
        out[8] = 1f
    }
}

fun ClipPlan.placement(base: Size): Placement = Placement(x, y, base.width * scale, base.height * scale, rotation)
