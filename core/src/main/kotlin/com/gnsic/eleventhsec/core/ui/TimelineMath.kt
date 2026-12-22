package com.gnsic.eleventhsec.core.ui

import com.gnsic.eleventhsec.core.time.FrameRate
import kotlin.math.roundToInt

/**
 * Sabit oynatma kafasının altından kayan çizelgenin konumu. Parmak hareketi kesirli birikir ama
 * dışarıya yalnızca tam kare verilir; kafa iki kare arasında hiç duramaz.
 */
class FrameScroller(maxFrame: Int, frame: Int) {
    var pxPerFrame: Float = 1f

    var maxFrame: Int = maxFrame
        set(value) {
            field = value
            position = position.coerceIn(0.0, value.toDouble())
        }

    private var position: Double = frame.toDouble()

    val frame: Int get() = position.roundToInt()

    /** İleri yönde [dx] piksel kaydırır ve yeni kareyi döndürür. */
    fun scrollBy(dx: Float): Int {
        position = (position + dx.toDouble() / pxPerFrame).coerceIn(0.0, maxFrame.toDouble())
        return frame
    }

    fun moveTo(frame: Int) {
        position = frame.coerceIn(0, maxFrame).toDouble()
    }
}

/** Cetveldeki etiket ve ara çizgi sıklığı, tam kare cinsinden. */
data class RulerScale(val labelEvery: Int, val tickEvery: Int) {
    companion object {
        fun steps(rate: FrameRate): List<Int> {
            val fps = rate.fps
            val seconds = listOf(1, 2, 5, 10, 15, 30, 60, 120, 300, 600, 1800, 3600)
            return listOf(1, 2, 5, 10, fps / 2) + seconds.map { it * fps }
        }

        fun pick(pxPerFrame: Float, rate: FrameRate, minLabelPx: Float, minTickPx: Float): RulerScale {
            val steps = steps(rate)
            val label = steps.firstOrNull { it * pxPerFrame >= minLabelPx } ?: steps.last()
            val tick = steps.firstOrNull { label % it == 0 && it * pxPerFrame >= minTickPx } ?: label
            return RulerScale(label, tick)
        }
    }
}
