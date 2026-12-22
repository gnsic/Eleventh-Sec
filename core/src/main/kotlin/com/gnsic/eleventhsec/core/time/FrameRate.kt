package com.gnsic.eleventhsec.core.time

/** Ses her yerde bu hızda işlenir; 24, 30 ve 60'a tam bölündüğü için kare sınırları tam örneklere düşer. */
const val SAMPLE_RATE = 48_000

/**
 * Projenin kare hızı ve kare ↔ zaman dönüşümleri.
 *
 * Zaman çizelgesindeki her konum tam sayı kare numarasıdır. Mikrosaniye, nanosaniye ve ses örneği
 * yalnızca çözücü/kodlayıcı sınırında, her seferinde kare numarasından hesaplanır; toplanarak birikmez.
 */
enum class FrameRate(val fps: Int) {
    FPS_24(24),
    FPS_30(30),
    FPS_60(60);

    val samplesPerFrame: Int get() = SAMPLE_RATE / fps

    /** Karenin başladığı an, en yakın mikrosaniyeye yuvarlanmış. */
    fun frameToUs(frame: Int): Long = (frame * 1_000_000L + fps / 2) / fps

    /** Karenin başladığı an, nanosaniye. */
    fun frameToNs(frame: Int): Long = (frame * 1_000_000_000L + fps / 2) / fps

    /** Verilen anda ekranda olan kare; yarım mikrosaniyelik yuvarlama payı içerir. */
    fun usToFrame(us: Long): Int = Math.floorDiv(us * fps + fps, 1_000_000L).toInt()

    fun frameToSample(frame: Int): Long = frame.toLong() * samplesPerFrame

    fun sampleToFrame(sample: Long): Int = Math.floorDiv(sample, samplesPerFrame.toLong()).toInt()

    /** `saat:dakika:saniye:kare` */
    fun timecode(frame: Int): String {
        val seconds = frame / fps
        val out = StringBuilder(11)
        appendTwo(out, seconds / 3600).append(':')
        appendTwo(out, seconds / 60 % 60).append(':')
        appendTwo(out, seconds % 60).append(':')
        return appendTwo(out, frame % fps).toString()
    }

    private fun appendTwo(out: StringBuilder, value: Int): StringBuilder {
        if (value < 10) out.append('0')
        return out.append(value)
    }

    companion object {
        fun of(fps: Int): FrameRate? = entries.firstOrNull { it.fps == fps }
    }
}
