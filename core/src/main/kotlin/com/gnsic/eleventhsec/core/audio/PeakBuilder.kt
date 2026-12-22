package com.gnsic.eleventhsec.core.audio

import kotlin.math.abs

/** Dalga formu için saniyede [PER_SECOND] tepe değeri çıkarır; 24, 30 ve 60 fps'de kare başına tam sayı tepe düşer. */
class PeakBuilder {
    private var peaks = ByteArray(PER_SECOND * 60)
    private var size = 0

    fun add(chunk: PcmChunk) {
        var i = 0
        for (frame in 0 until chunk.frames) {
            var peak = 0
            repeat(chunk.channels) { peak = maxOf(peak, abs(chunk.data[i++].toInt())) }
            val at = chunk.start + frame
            if (at < 0) continue // Kodlayıcı payı: dosyanın başından önce.
            val slot = (at * PER_SECOND / chunk.sampleRate).toInt()
            if (slot >= peaks.size) peaks = peaks.copyOf(maxOf(slot + 1, peaks.size * 2))
            val value = minOf(peak * 255 / 32767, 255)
            if (value > (peaks[slot].toInt() and 255)) peaks[slot] = value.toByte()
            if (slot >= size) size = slot + 1
        }
    }

    fun toByteArray(): ByteArray = peaks.copyOf(size)

    companion object {
        const val PER_SECOND = 120
    }
}
