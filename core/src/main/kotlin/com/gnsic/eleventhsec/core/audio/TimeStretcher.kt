package com.gnsic.eleventhsec.core.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * Perdeyi değiştirmeden hızlandırma ve yavaşlatma (WSOLA). Her blok kaynaktaki asıl konumundan en çok
 * [SEARCH] örnek sapar ve sapma bir sonraki bloğa taşınmaz; ses görüntüden zamanla kaymaz.
 */
class TimeStretcher(private val source: PcmSource, private val speedPct: Int, private val origin: Long) {
    private val block = FloatArray(HOP * 2)
    private val tail = FloatArray(HOP * 2)
    private val area = FloatArray((HOP + SEARCH * 2) * 2)
    private var blockIndex = Long.MIN_VALUE

    /** Önceki bloğun kaynakta kaldığı yer. */
    private var natural = 0L

    /** Çıktının [index] örneğinden başlayan [count] stereo örneği yazar. */
    fun read(index: Long, out: FloatArray, count: Int) {
        var done = 0
        while (done < count) {
            val wanted = Math.floorDiv(index + done, HOP.toLong())
            if (wanted != blockIndex) produce(wanted)
            val from = (index + done - wanted * HOP).toInt()
            val n = minOf(count - done, HOP - from)
            block.copyInto(out, done * 2, from * 2, (from + n) * 2)
            done += n
        }
    }

    private fun produce(index: Long) {
        if (index != blockIndex + 1) {
            val begin = ideal(index)
            source.read(begin, block, HOP)
            natural = begin + HOP
        } else {
            // Parçanın penceresi blok sonunda tepe yapar; o an tam yerinde olmalı. Klibin öncesi çalınmaz.
            val nominal = maxOf(ideal(index + 1) - HOP, origin + SEARCH)
            source.read(natural, tail, HOP)
            source.read(nominal - SEARCH, area, HOP + SEARCH * 2)
            val shift = bestShift()
            for (i in 0 until HOP) {
                val w = FADE[i]
                val a = (shift + i) * 2
                block[i * 2] = tail[i * 2] * (1 - w) + area[a] * w
                block[i * 2 + 1] = tail[i * 2 + 1] * (1 - w) + area[a + 1] * w
            }
            natural = nominal - SEARCH + shift + HOP
        }
        blockIndex = index
    }

    /** [block] numaralı çıktı bloğunun başında duyulması gereken kaynak örneği. */
    private fun ideal(block: Long): Long = origin + Math.floorDiv(block * HOP * speedPct, 100L)

    /** Önceki bloğun doğal devamına en çok benzeyen başlangıç; önce kaba, sonra örnek örnek aranır. */
    private fun bestShift(): Int {
        var best = SEARCH
        var bestScore = similarity(SEARCH)
        for (shift in 0..SEARCH * 2 step COARSE) {
            val score = similarity(shift)
            if (score > bestScore) {
                bestScore = score
                best = shift
            }
        }
        val middle = best
        for (shift in maxOf(0, middle - COARSE + 1)..minOf(SEARCH * 2, middle + COARSE - 1)) {
            val score = similarity(shift)
            if (score > bestScore) {
                bestScore = score
                best = shift
            }
        }
        return best
    }

    private fun similarity(shift: Int): Float {
        var cross = 0f
        var energy = 1e-9f
        var i = 0
        while (i < HOP) {
            val a = tail[i * 2] + tail[i * 2 + 1]
            val b = area[(shift + i) * 2] + area[(shift + i) * 2 + 1]
            cross += a * b
            energy += b * b
            i += DECIMATE
        }
        // Eşit benzerlikte asıl konuma yakın olan kazansın; ses görüntüden en az sapmayla ilerler.
        val distance = abs(shift - SEARCH).toFloat() / SEARCH
        return cross / sqrt(energy) * (1 - DISTANCE_PENALTY * distance)
    }

    private companion object {
        /** 20 ms. */
        const val HOP = 960

        /** ±13 ms: 75 Hz'e kadar bir tam dalga boyu taranır. */
        const val SEARCH = 640
        const val COARSE = 8
        const val DECIMATE = 4
        const val DISTANCE_PENALTY = 0.2f
        val FADE = FloatArray(HOP) { (0.5 - 0.5 * cos(PI * (it + 0.5) / HOP)).toFloat() }
    }
}
