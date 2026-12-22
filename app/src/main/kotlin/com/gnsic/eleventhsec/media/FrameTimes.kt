package com.gnsic.eleventhsec.media

import com.gnsic.eleventhsec.core.plan.SourceSampler

/**
 * Dosyadaki gerçek kare zamanları. Çözücüden ayrı bir okuyucuyla, yalnızca gereken bölge okunur.
 * Kareler dosyada çözme sırasında durduğu için bir zamanın "tamam" sayılması için [REORDER] örnek
 * daha ileri bakılır.
 */
internal class FrameTimes(private val track: MediaTrack) : AutoCloseable {
    private var times = LongArray(512)
    private var size = 0
    private val syncs = ArrayList<Long>()

    /** Son okunan [REORDER] örneğin zamanları; en büyüğünden eskisi artık değişmez. */
    private val recent = ArrayDeque<Long>()
    private var horizon = Long.MIN_VALUE
    private var peak = Long.MIN_VALUE
    private var ended = false
    private var wanted = 0L

    /** [targetUs] anında ekranda olan karenin sırası. [time] ve [sync] bu sırayla kullanılır. */
    fun find(targetUs: Long): Int {
        wanted = targetUs
        val known = size > 0 && targetUs >= times[0]
        if (!known || (!ended && targetUs > horizon + MAX_SKIP_US)) load(targetUs)
        while (!ended && horizon <= targetUs) read()
        return SourceSampler.pick(times, size, targetUs)
    }

    fun time(index: Int): Long = times[index]

    /** [time] karesinden sonraki karenin zamanı; dosyanın son karesinde en büyük değer. */
    fun next(time: Long): Long {
        val index = SourceSampler.pick(times, size, time) + 1
        return if (index < size) times[index] else Long.MAX_VALUE
    }

    val isEmpty: Boolean get() = size == 0

    /** [time] karesinden önceki, bilinen en yakın anahtar kare. */
    fun sync(time: Long): Long = syncs.lastOrNull { it <= time } ?: Long.MIN_VALUE

    /**
     * Çözücü boştayken çağrılır: son istenen kareden [us] ilerisine kadar okumayı her seferinde biraz
     * ilerletir. Yeni bir anahtar kare bulunduysa true.
     */
    fun lookAhead(us: Long): Boolean {
        val known = syncs.size
        var reads = 0
        while (!ended && horizon < wanted + us && reads++ < READS_AHEAD) read()
        return syncs.size != known
    }

    fun syncs(): LongArray = syncs.toLongArray()

    private fun load(targetUs: Long) {
        track.seek(targetUs)
        size = 0
        syncs.clear()
        recent.clear()
        horizon = Long.MIN_VALUE
        peak = Long.MIN_VALUE
        ended = false
    }

    private fun read() {
        if (track.ended) {
            ended = true
            return
        }
        val time = track.timeUs
        if (track.isSync) syncs += time
        insert(time)
        peak = maxOf(peak, time)
        recent += peak
        if (recent.size > REORDER) horizon = recent.removeFirst()
        if (!track.advance()) ended = true
    }

    private fun insert(time: Long) {
        if (size == times.size) {
            if (size >= MAX_TIMES) trim() else times = times.copyOf(size * 2)
        }
        var i = size
        while (i > 0 && times[i - 1] > time) i--
        times.copyInto(times, i + 1, i, size)
        times[i] = time
        size++
    }

    private fun trim() {
        val drop = size / 2
        times.copyInto(times, 0, drop, size)
        size -= drop
        syncs.removeAll { it < times[0] }
    }

    override fun close() = track.close()

    private companion object {
        /** Bir karenin çözme sırası ile gösterim sırası arasındaki en büyük fark. */
        const val REORDER = 17
        const val MAX_SKIP_US = 1_500_000L
        const val MAX_TIMES = 8192
        const val READS_AHEAD = 4
    }
}
