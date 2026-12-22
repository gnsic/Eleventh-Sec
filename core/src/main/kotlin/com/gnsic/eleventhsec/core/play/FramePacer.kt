package com.gnsic.eleventhsec.core.play

import com.gnsic.eleventhsec.core.time.FrameRate

/**
 * Oynatırken sıradaki görüntü karesini seçer. Cihaz yetişiyorsa bu hep bir sonraki karedir.
 *
 * Yetişmiyorsa fark büyüdükçe büyüyen adımlarla sürer; ses fazla uzaklaşınca ilerideki bir
 * anahtar kareye atlanır ve sesin oraya varması beklenir. Böylece görüntü ne donar ne de sesten
 * giderek geri kalır. [nextSync], verilen kare ve sonrasında kolay çözülecek ilk kareyi döndürür.
 */
class FramePacer(rate: FrameRate, start: Int, private val nextSync: (Int) -> Int?) {
    private var shown = start
    private val maxDrift = rate.fps * 3 / 10
    private val blindJump = rate.fps / 2

    /** Ses [clock] karesindeyken hazırlanacak kare. */
    fun next(clock: Int): Int {
        val behind = clock - shown
        return if (behind <= maxDrift) shown + 1 + (behind + 1) / 3 else nextSync(clock + 2) ?: (clock + blindJump)
    }

    fun shown(frame: Int) {
        shown = frame
    }
}
