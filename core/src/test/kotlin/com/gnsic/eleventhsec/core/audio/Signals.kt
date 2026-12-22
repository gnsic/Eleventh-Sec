package com.gnsic.eleventhsec.core.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** [signal] (saniye, kanal) işlevini parça parça "çözen" yapay akış; gerçek çözücü gibi paket sınırına arar. */
class FakeFeed(
    private val rate: Int,
    private val channels: Int,
    private val length: Long,
    private val packet: Int = 1024,
    private val signal: (Double, Int) -> Double,
) : PcmFeed {
    var seeks = 0
        private set
    var decoded = 0L
        private set
    private var position = 0L

    override fun seek(us: Long) {
        seeks++
        position = (us * rate / 1_000_000 / packet - 1).coerceAtLeast(0) * packet
    }

    override fun next(): PcmChunk? {
        val frames = minOf(packet.toLong(), length - position).toInt()
        if (frames <= 0) return null
        val data = ShortArray(frames * channels) { i ->
            (signal((position + i / channels) / rate.toDouble(), i % channels) * 32767).roundToInt().toShort()
        }
        return PcmChunk(position, data, frames, rate, channels).also {
            position += frames
            decoded += frames
        }
    }

    override fun close() = Unit
}

fun sine(hz: Double, amplitude: Double = 0.5): (Double, Int) -> Double = { t, _ -> amplitude * sin(2 * PI * hz * t) }

fun PcmSource.readAll(index: Long, count: Int): FloatArray = FloatArray(count * 2).also { read(index, it, count) }

fun FloatArray.left() = FloatArray(size / 2) { this[it * 2] }

fun FloatArray.rms(): Double = sqrt(sumOf { (it * it).toDouble() } / size)

/** Tek frekansın genliği (Goertzel yerine doğrudan izdüşüm). */
fun FloatArray.amplitudeAt(hz: Double): Double {
    var re = 0.0
    var im = 0.0
    for (i in indices) {
        val w = 0.5 - 0.5 * cos(2 * PI * i / size)
        re += this[i] * w * cos(2 * PI * hz * i / SAMPLE_RATE_D)
        im += this[i] * w * sin(2 * PI * hz * i / SAMPLE_RATE_D)
    }
    return 4 * sqrt(re * re + im * im) / size
}

private const val SAMPLE_RATE_D = 48_000.0
