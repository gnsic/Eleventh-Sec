package com.gnsic.eleventhsec.core.model

import kotlinx.serialization.Serializable

/** Zamanla değişebilen klip özellikleri. */
enum class Property(val default: Float, val min: Float, val max: Float) {
    /** Karenin merkezinden yatay uzaklık, proje pikseli. */
    X(0f, -20_000f, 20_000f),

    /** Karenin merkezinden dikey uzaklık, proje pikseli; aşağısı artı. */
    Y(0f, -20_000f, 20_000f),

    /** 1 = medya kareye tam sığar. */
    SCALE(1f, 0.01f, 20f),

    /** Saat yönünde derece. */
    ROTATION(0f, -3600f, 3600f),
    OPACITY(1f, 0f, 1f),

    /** 1 = özgün ses düzeyi. */
    VOLUME(1f, 0f, 2f),
}

/** Bir anahtar kareden sonrakine geçiş biçimi. */
enum class Easing { LINEAR, EASE, HOLD }

/**
 * [frame] klibin başına göredir. Klibin dışında kalan (eksi ya da süreden büyük) anahtar kareler
 * silinmez, gizli kalır: böylece bölme ve kırpma eğriyi değiştirmez.
 */
@Serializable
data class Keyframe(val frame: Int, val value: Float, val easing: Easing = Easing.LINEAR)

/** Sabit [value] ya da kareye göre sıralı [keys] eğrisi. */
@Serializable
data class Animated(val value: Float, val keys: List<Keyframe> = emptyList()) {

    fun at(frame: Int): Float {
        if (keys.isEmpty()) return value
        val next = keys.indexOfFirst { it.frame > frame }
        if (next == 0) return keys.first().value
        if (next < 0) return keys.last().value
        val a = keys[next - 1]
        val b = keys[next]
        val t = (frame - a.frame).toFloat() / (b.frame - a.frame)
        return when (a.easing) {
            Easing.LINEAR -> a.value + (b.value - a.value) * t
            Easing.EASE -> a.value + (b.value - a.value) * (t * t * (3 - 2 * t))
            Easing.HOLD -> a.value
        }
    }

    fun keyAt(frame: Int): Keyframe? = keys.firstOrNull { it.frame == frame }

    /** Anahtar kareyi ekler; aynı karede varsa yerine geçer. */
    fun with(key: Keyframe): Animated =
        copy(keys = (keys.filter { it.frame != key.frame } + key).sortedBy { it.frame })

    /** Tüm anahtar kareleri [delta] kare kaydırır. */
    fun shifted(delta: Int): Animated =
        if (keys.isEmpty() || delta == 0) this else copy(keys = keys.map { it.copy(frame = it.frame + delta) })
}
