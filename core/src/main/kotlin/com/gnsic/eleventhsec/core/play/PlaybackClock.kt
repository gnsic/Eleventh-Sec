package com.gnsic.eleventhsec.core.play

import com.gnsic.eleventhsec.core.time.SAMPLE_RATE
import kotlin.math.abs

/**
 * Ses donanımının bildirdiği konumu ekran tazelemesine uygun bir saate çevirir. Ölçümler titrer;
 * küçük sapmalar yavaşça kapatılır, büyük sapmada hemen yetişilir. Saat hiçbir zaman geri gitmez.
 */
class PlaybackClock {
    private var anchorNs = 0L
    private var anchor = 0.0
    private var started = false
    val isRunning: Boolean get() = started
    private var last = 0L

    /** [nowNs] anında duyulan örnek [samples]; ses henüz başlamadıysa 0. */
    fun update(nowNs: Long, samples: Long) {
        if (samples <= 0 && !started) return
        val predicted = predict(nowNs)
        val error = samples - predicted
        anchor = if (!started || abs(error) > JUMP) samples.toDouble() else predicted + error * GAIN
        anchorNs = nowNs
        started = true
    }

    /** [ns] anındaki konum, 48 kHz örneği. */
    fun at(ns: Long): Long {
        if (started) last = maxOf(last, predict(ns).toLong())
        return last
    }

    private fun predict(ns: Long): Double = anchor + (ns - anchorNs) * (SAMPLE_RATE / 1e9)

    private companion object {
        /** Bundan büyük sapma (50 ms) gerçek bir sıçrama ya da takılmadır. */
        const val JUMP = SAMPLE_RATE / 20
        const val GAIN = 0.1
    }
}
