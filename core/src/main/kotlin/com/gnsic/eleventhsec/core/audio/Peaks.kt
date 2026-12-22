package com.gnsic.eleventhsec.core.audio

/** [PeakBuilder] tepeleri üzerinde hızlı aralık sorgusu; uzaklaştırılmış uzun sesler de anında çizilir. */
class Peaks(data: ByteArray) {
    /** Her düzey bir öncekinin [FAN]'lı tepelerini tutar. */
    private val levels = generateSequence(data) { lower ->
        if (lower.size <= FAN) null
        else ByteArray((lower.size + FAN - 1) / FAN) { i ->
            (i * FAN until minOf((i + 1) * FAN, lower.size)).maxOf { lower[it].toInt() and 255 }.toByte()
        }
    }.toList()

    val size: Int get() = levels[0].size

    /** [from] dahil, [to] hariç aralıktaki en yüksek tepe, 0..255. */
    fun max(from: Int, to: Int): Int {
        var a = maxOf(from, 0)
        var b = minOf(to, size)
        var best = 0
        var level = 0
        while (a < b) {
            val data = levels[level]
            // Üst düzeyin tam kutularına denk gelmeyen uçlar bu düzeyde okunur.
            val last = level == levels.size - 1
            while (a < b && (last || a % FAN != 0)) best = maxOf(best, data[a++].toInt() and 255)
            while (a < b && b % FAN != 0 && b < data.size) best = maxOf(best, data[--b].toInt() and 255)
            if (a >= b) break
            a /= FAN
            b = (b + FAN - 1) / FAN
            level++
        }
        return best
    }

    private companion object {
        const val FAN = 8
    }
}
