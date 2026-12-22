package com.gnsic.eleventhsec.core.audio

import com.gnsic.eleventhsec.core.time.SAMPLE_RATE
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Çok fazlı pencereli sinc ile 48 kHz'e dönüştürme. Her çıktı örneğinin kaynak konumu doğrudan örnek
 * numarasından hesaplanır; bu yüzden nereden başlanırsa başlansın aynı örnek aynı değeri verir.
 */
internal class Resampler private constructor(private val inputRate: Int) {
    private val divisor = gcd(inputRate, SAMPLE_RATE)
    private val phases = SAMPLE_RATE / divisor
    private val ratio = maxOf(1.0, inputRate.toDouble() / SAMPLE_RATE)
    private val half = ceil(HALF_TAPS * ratio).toInt()
    private val taps = half * 2
    private val passthrough = inputRate == SAMPLE_RATE
    private val bank: FloatArray = if (passthrough) FloatArray(0) else buildBank()

    /** [index] çıktı örneği için gereken ilk ve son giriş örneği. */
    fun firstInput(index: Long): Long = center(index) - if (passthrough) 0 else half - 1
    fun lastInput(index: Long): Long = center(index) + if (passthrough) 0 else half

    private fun center(index: Long): Long = Math.floorDiv(index * inputRate, SAMPLE_RATE.toLong())

    /** [input] stereo dizisinin ilk örneği [inputStart] numaralıdır ve gereken aralığı kapsar. */
    fun convert(input: FloatArray, inputStart: Long, index: Long, out: FloatArray, outOffset: Int, count: Int) {
        if (passthrough) {
            input.copyInto(out, outOffset * 2, ((index - inputStart) * 2).toInt(), ((index - inputStart + count) * 2).toInt())
            return
        }
        for (n in 0 until count) {
            val scaled = (index + n) * inputRate
            val center = Math.floorDiv(scaled, SAMPLE_RATE.toLong())
            val phase = ((scaled - center * SAMPLE_RATE) / divisor).toInt()
            var coefficient = phase * taps
            var i = ((center - half + 1 - inputStart) * 2).toInt()
            var left = 0f
            var right = 0f
            repeat(taps) {
                val h = bank[coefficient++]
                left += h * input[i++]
                right += h * input[i++]
            }
            out[(outOffset + n) * 2] = left
            out[(outOffset + n) * 2 + 1] = right
        }
    }

    private fun buildBank(): FloatArray {
        val table = FloatArray(phases * taps)
        val row = DoubleArray(taps)
        val cutoff = CUTOFF / ratio
        for (phase in 0 until phases) {
            val fraction = phase.toDouble() / phases
            var sum = 0.0
            for (k in 0 until taps) {
                val distance = k - half + 1 - fraction
                row[k] = sinc(distance * cutoff) * kaiser(distance / half)
                sum += row[k]
            }
            for (k in 0 until taps) table[phase * taps + k] = (row[k] / sum).toFloat()
        }
        return table
    }

    companion object {
        private const val HALF_TAPS = 24
        private const val CUTOFF = 0.95
        private const val KAISER_BETA = 7.0
        private val cache = ConcurrentHashMap<Int, Resampler>()

        fun of(inputRate: Int): Resampler = cache.getOrPut(inputRate) { Resampler(inputRate) }

        private tailrec fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)

        private fun sinc(x: Double): Double = if (abs(x) < 1e-9) 1.0 else sin(PI * x) / (PI * x)

        private fun kaiser(x: Double): Double =
            if (abs(x) >= 1) 0.0 else bessel(KAISER_BETA * sqrt(1 - x * x)) / bessel(KAISER_BETA)

        private fun bessel(x: Double): Double {
            var sum = 1.0
            var term = 1.0
            var k = 1
            while (term > sum * 1e-12) {
                term *= (x / (2 * k)) * (x / (2 * k))
                sum += term
                k++
            }
            return sum
        }
    }
}
