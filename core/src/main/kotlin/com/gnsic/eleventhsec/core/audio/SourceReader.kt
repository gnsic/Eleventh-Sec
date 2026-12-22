package com.gnsic.eleventhsec.core.audio

import com.gnsic.eleventhsec.core.time.SAMPLE_RATE
import kotlin.math.abs

/**
 * Sıralı çözücüyü rastgele erişimli 48 kHz stereo kaynağa çevirir. Yakın geçmişi pencerede tutar;
 * yalnızca gerçekten uzağa atlanınca yeniden arama yapar.
 */
class SourceReader(private val feed: PcmFeed) : PcmSource {
    private var resampler: Resampler? = null
    private var rate = 0

    /** Pencere: [start] numaralı örnekten başlayan [size] stereo örnek. */
    private var window = FloatArray(0)
    private var start = 0L
    private var size = 0
    private var ended = false

    /** Akış aranan noktadan sonra başladıysa aradaki sessiz bölge. */
    private var silentFrom = 0L
    private var silentTo = 0L

    override fun read(index: Long, out: FloatArray, count: Int) {
        var done = 0
        while (done < count) {
            val n = minOf(BLOCK, count - done)
            readBlock(index + done, out, done, n)
            done += n
        }
    }

    private fun readBlock(index: Long, out: FloatArray, offset: Int, count: Int) {
        out.fill(0f, offset * 2, (offset + count) * 2)
        if (index + count <= 0) return
        if (resampler == null) {
            seek(0, maxOf(index, 0) * 1_000_000 / SAMPLE_RATE)
            if (!append(0)) return
            // Örnekleme hızı ilk parçayla öğrenildi; sessiz bölge artık gerçek örnek numarasıyla yazılabilir.
            silentFrom = maxOf(index, 0) * rate / SAMPLE_RATE
            silentTo = maxOf(silentFrom, start)
        }
        val converter = resampler ?: return
        val first = converter.firstInput(index)
        val last = converter.lastInput(index + count - 1)
        load(maxOf(first, 0), last)

        // Pencere kenarını sessizlikle tamamlayıp tek seferde dönüştür.
        val needed = (last - first + 1).toInt()
        val input = scratch(needed)
        val from = maxOf(first, start)
        val to = minOf(last + 1, start + size)
        if (from >= to) return
        input.fill(0f, 0, needed * 2)
        window.copyInto(input, ((from - first) * 2).toInt(), ((from - start) * 2).toInt(), ((to - start) * 2).toInt())
        converter.convert(input, first, index, out, offset, count)
    }

    private var scratch = FloatArray(0)
    private fun scratch(frames: Int): FloatArray {
        if (scratch.size < frames * 2) scratch = FloatArray(frames * 2)
        return scratch
    }

    /** [first]..[last] aralığını pencereye getirir. */
    private fun load(first: Long, last: Long) {
        val wanted = if (first in silentFrom until silentTo) silentTo else first
        if (last < wanted) return
        val behind = wanted < start
        val farAhead = !ended && wanted > start + size + rate
        if (behind || farAhead) {
            seek(wanted, wanted * 1_000_000 / rate)
            if (!append(wanted)) return
            if (start > wanted) {
                silentFrom = wanted
                silentTo = start
            }
        }
        while (!ended && start + size <= last) append(wanted)
    }

    private fun seek(index: Long, us: Long) {
        feed.seek(us)
        start = index
        size = 0
        ended = false
    }

    /** Sıradaki parçayı ekler; [keepFrom] örneğinin epey gerisinde kalan veriyi atar. */
    private fun append(keepFrom: Long): Boolean {
        val chunk = feed.next()
        if (chunk == null) {
            ended = true
            return false
        }
        if (chunk.sampleRate != rate) {
            rate = chunk.sampleRate
            resampler = Resampler.of(rate)
            size = 0
        }
        if (size == 0) start = chunk.start
        // Damgalar çoğu dosyada yuvarlanmıştır; küçük farkı örnek ekleyip atarak kapatmak çıtırtı üretir.
        var gap = (chunk.start - (start + size)).coerceIn(-chunk.frames.toLong(), rate * 10L).toInt()
        if (abs(gap) <= rate * JITTER_MS / 1_000) gap = 0
        val skip = maxOf(-gap, 0)
        val silence = maxOf(gap, 0)
        val added = silence + chunk.frames - skip
        discardBefore(keepFrom - keep())
        if (window.size < (size + added) * 2) window = window.copyOf(maxOf((size + added) * 2, window.size * 2))
        window.fill(0f, size * 2, (size + silence) * 2)
        toStereo(chunk, skip, window, (size + silence) * 2)
        size += added
        return true
    }

    private fun keep(): Long = KEEP * rate / SAMPLE_RATE

    private fun discardBefore(index: Long) {
        val drop = (index - start).coerceIn(0, size.toLong()).toInt()
        // Her parçada kopyalamamak için yalnızca pencerenin yarısından çoğu eskiyince topla.
        if (drop * 2 < size) return
        window.copyInto(window, 0, drop * 2, size * 2)
        start += drop
        size -= drop
    }

    override fun close() = feed.close()

    private companion object {
        const val BLOCK = 4_096

        /** Ardışık paketlerin zaman damgasında yuvarlama sayılan en büyük sapma. */
        const val JITTER_MS = 15

        /** Zaman gericinin geriye bakabilmesi için tutulan geçmiş, 48 kHz örneği. */
        const val KEEP = 8_192L
        const val SCALE = 1f / 32_768f
        const val CENTER = 0.7071f

        fun toStereo(chunk: PcmChunk, skip: Int, out: FloatArray, outOffset: Int) {
            val data = chunk.data
            val channels = chunk.channels
            var o = outOffset
            var i = skip * channels
            repeat(chunk.frames - skip) {
                when (channels) {
                    1 -> {
                        out[o++] = data[i] * SCALE
                        out[o++] = data[i] * SCALE
                    }
                    2 -> {
                        out[o++] = data[i] * SCALE
                        out[o++] = data[i + 1] * SCALE
                    }
                    else -> {
                        // Android sırası: ön sol, ön sağ, merkez, (alt bas), arka/yan çiftleri.
                        val center = if (channels != 4) data[i + 2] * CENTER else 0f
                        var left = data[i] + center
                        var right = data[i + 1] + center
                        var weight = 1f + if (channels != 4) CENTER else 0f
                        var pair = if (channels == 4) 2 else if (channels == 5) 3 else 4
                        while (pair + 1 < channels) {
                            left += data[i + pair] * CENTER
                            right += data[i + pair + 1] * CENTER
                            weight += CENTER
                            pair += 2
                        }
                        out[o++] = left * SCALE / weight
                        out[o++] = right * SCALE / weight
                    }
                }
                i += channels
            }
        }
    }
}
