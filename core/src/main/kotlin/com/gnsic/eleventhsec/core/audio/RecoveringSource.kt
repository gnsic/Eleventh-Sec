package com.gnsic.eleventhsec.core.audio

import com.gnsic.eleventhsec.core.time.SAMPLE_RATE
import kotlin.math.abs

/**
 * Okurken bozulan kaynağın yerine [reopen] ile yenisini açıp kaldığı yerden sürer; Android'in kodek servisi
 * çökerse açık bütün çözücüler böyle ölür. Yenisi de açılmaz ya da bozulursa susar, ses bir saniye ilerleyince
 * yeniden dener. [MAX_REOPENS] denemeden sonra vazgeçer.
 */
class RecoveringSource(source: PcmSource, private val reopen: () -> PcmSource?) : PcmSource {
    private var source: PcmSource? = source
    private var reopens = 0
    private var failedAt = 0L

    override fun read(index: Long, out: FloatArray, count: Int) {
        if (source != null) {
            if (readFrom(index, out, count)) return
        } else if (abs(index - failedAt) < SAMPLE_RATE) {
            return out.fill(0f, 0, count * 2)
        }
        if (reopens < MAX_REOPENS) {
            reopens++
            source = reopen()
            if (readFrom(index, out, count)) return
        }
        failedAt = index
        out.fill(0f, 0, count * 2)
    }

    /** Kaynak yoksa ya da okurken bozulduysa false; bozulan kapatılır. */
    private fun readFrom(index: Long, out: FloatArray, count: Int): Boolean {
        val open = source ?: return false
        try {
            open.read(index, out, count)
            return true
        } catch (_: Exception) {
            source = null
            open.close()
            return false
        }
    }

    override fun close() {
        source?.close()
        source = null
        reopens = MAX_REOPENS
    }

    private companion object {
        const val MAX_REOPENS = 3
    }
}
