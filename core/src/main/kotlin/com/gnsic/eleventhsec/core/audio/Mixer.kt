package com.gnsic.eleventhsec.core.audio

import com.gnsic.eleventhsec.core.plan.AudioKey
import com.gnsic.eleventhsec.core.plan.AudioRun
import com.gnsic.eleventhsec.core.time.FrameRate
import com.gnsic.eleventhsec.core.time.SAMPLE_RATE

/**
 * Tüm ses katmanlarını 48 kHz stereo olarak karıştırır. Önizleme ve dışa aktarma aynı sınıfı kullanır.
 * [open], verilen medya kimliği için ses kaynağını açar; açılamazsa null döner ve o ses sessiz kalır.
 */
class Mixer(private val rate: FrameRate, private val open: (Long) -> PcmSource?) : AutoCloseable {
    private data class VoiceKey(val key: AudioKey, val startFrame: Int)

    private class Voice(val source: PcmSource?, val stretcher: TimeStretcher?)

    private val voices = HashMap<VoiceKey, Voice>()
    private var runs: List<AudioRun> = emptyList()
    private var scratch = FloatArray(0)

    /** Düzenleme sonrası yeni planı alır; yeri değişmeyen seslerin okuyucuları açık kalır. */
    fun setRuns(runs: List<AudioRun>) {
        this.runs = runs
        val alive = runs.mapTo(HashSet()) { it.voiceKey }
        closeVoices { it !in alive }
    }

    /** Zaman çizelgesinin [start] örneğinden [count] stereo örneği [out] dizisine yazar. */
    fun mix(start: Long, out: FloatArray, count: Int) {
        out.fill(0f, 0, count * 2)
        prepare(start, count)
        for (run in runs) {
            val from = maxOf(start, rate.frameToSample(run.startFrame))
            val to = minOf(start + count, rate.frameToSample(run.endFrame))
            if (from < to) add(run, from, (to - from).toInt(), out, (from - start).toInt())
        }
        for (i in 0 until count * 2) out[i] = out[i].coerceIn(-1f, 1f)
    }

    private fun add(run: AudioRun, from: Long, count: Int, out: FloatArray, offset: Int) {
        val voice = voices[run.voiceKey] ?: return
        val source = voice.source ?: return
        if (scratch.size < count * 2) scratch = FloatArray(count * 2)
        val local = from - rate.frameToSample(run.startFrame)
        if (voice.stretcher != null) voice.stretcher.read(local, scratch, count)
        else source.read(run.sourceStart + local, scratch, count)

        val perFrame = rate.samplesPerFrame
        var i = 0
        while (i < count) {
            val frame = rate.sampleToFrame(from + i)
            val inFrame = (from + i - rate.frameToSample(frame)).toInt()
            val n = minOf(count - i, perFrame - inFrame)
            val g0 = run.gainStart(frame)
            val step = (run.gainEnd(frame) - g0) / perFrame
            for (k in 0 until n) {
                val gain = g0 + step * (inFrame + k)
                val s = (i + k) * 2
                val o = (offset + i + k) * 2
                out[o] += scratch[s] * gain
                out[o + 1] += scratch[s + 1] * gain
            }
            i += n
        }
    }

    /** Yaklaşan sesleri çalmaya başlamadan açıp ilk örneklerini çözer, geride kalanları kapatır. */
    private fun prepare(start: Long, count: Int) {
        val needed = HashSet<VoiceKey>()
        for (run in runs) {
            val begins = rate.frameToSample(run.startFrame)
            val ends = rate.frameToSample(run.endFrame)
            if (ends <= start - LINGER || begins >= start + count + LOOKAHEAD) continue
            needed += run.voiceKey
            if (ends <= start || run.voiceKey in voices) continue
            val source = open(run.assetId)
            val stretcher = if (source != null && run.speedPct != 100) TimeStretcher(source, run.speedPct, run.sourceStart) else null
            voices[run.voiceKey] = Voice(source, stretcher)
            if (begins > start) source?.read(run.sourceStart, FloatArray(2), 1)
        }
        closeVoices { it !in needed }
    }

    private inline fun closeVoices(unneeded: (VoiceKey) -> Boolean) {
        val iterator = voices.entries.iterator()
        while (iterator.hasNext()) {
            val (key, voice) = iterator.next()
            if (unneeded(key)) {
                iterator.remove()
                voice.source?.close()
            }
        }
    }

    override fun close() = closeVoices { true }

    private val AudioRun.voiceKey get() = VoiceKey(key, startFrame)

    /** Parçanın başındaki kaynak konumu, 48 kHz örneği. 1/100 kare her kare hızında tam sayı örnektir. */
    private val AudioRun.sourceStart: Long get() = sourceAtStart * (rate.samplesPerFrame / 100)

    private companion object {
        const val LOOKAHEAD = SAMPLE_RATE
        const val LINGER = SAMPLE_RATE / 2
    }
}
