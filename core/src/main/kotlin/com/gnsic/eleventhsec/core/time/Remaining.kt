package com.gnsic.eleventhsec.core.time

/** Şimdiye kadarki ortalama hızla kalan süre; tahmin henüz güvenilir değilse null. */
fun remainingMs(elapsedMs: Long, fraction: Float): Long? =
    if (elapsedMs < 2_000 || fraction < 0.005f) null else (elapsedMs / fraction.toDouble() * (1 - fraction)).toLong()
