package com.gnsic.eleventhsec.core.ui

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Sürgü konumu (0..1) ile tam sayı değer arasındaki dönüşüm. [logarithmic] ölçekte bir değerin
 * yarısı ile iki katı eşit uzaklıktadır. Sürgü [detent] değerine yaklaşınca tam ona oturur.
 */
class SliderScale(val min: Float, val max: Float, private val logarithmic: Boolean = false, private val detent: Float? = null) {

    fun value(position: Float): Float {
        if (detent != null && abs(position - position(detent)) < DETENT_WIDTH) return detent
        val raw = if (logarithmic) min * (max / min).pow(position) else min + (max - min) * position
        return raw.roundToInt().toFloat()
    }

    fun position(value: Float): Float {
        if (max <= min) return 0f
        val v = value.coerceIn(min, max)
        return if (logarithmic) ln(v / min) / ln(max / min) else (v - min) / (max - min)
    }

    private companion object {
        const val DETENT_WIDTH = 0.015f
    }
}
