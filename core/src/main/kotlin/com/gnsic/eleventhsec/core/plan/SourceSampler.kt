package com.gnsic.eleventhsec.core.plan

import com.gnsic.eleventhsec.core.model.UNITS_PER_FRAME
import com.gnsic.eleventhsec.core.time.FrameRate

/**
 * Proje karesinden kaynak karesine eşleme.
 *
 * Kaynağın zaman damgaları yuvarlanmış ya da titrek olabilir. Hedef zamana küçük bir pay eklenip
 * "o anda ekranda olan son kare" seçilir; pay, komşu kareye geçmeyecek kadar küçüktür.
 */
object SourceSampler {

    /** Kaynak konumunun (1/100 kare) zamanı, µs. */
    fun timeUs(source: Long, rate: FrameRate): Long =
        Math.floorDiv(source * (1_000_000 / UNITS_PER_FRAME), rate.fps.toLong())

    /**
     * Kaynağın kare süresi ile bir proje karesinde kaynakta ilerlenen süreden kısa olanının dörtte biri.
     * Yavaşlatılmış klipte ilerleme küçüldüğü için pay da küçülür.
     */
    fun toleranceUs(sourceFrameUs: Long, speedPct: Int, rate: FrameRate): Long {
        val stepUs = 10_000L * speedPct / rate.fps
        return (if (sourceFrameUs > 0) minOf(sourceFrameUs, stepUs) else stepUs) / 4
    }

    /** Sıralı [pts] içinde [targetUs] anında ekranda olan karenin sırası; ilk kareden önce 0. */
    fun pick(pts: LongArray, size: Int, targetUs: Long): Int {
        var low = 0
        var high = size - 1
        while (low < high) {
            val mid = (low + high + 1) ushr 1
            if (pts[mid] <= targetUs) low = mid else high = mid - 1
        }
        return low
    }
}
