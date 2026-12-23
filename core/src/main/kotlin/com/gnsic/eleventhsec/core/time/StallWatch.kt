package com.gnsic.eleventhsec.core.time

/** Yavaş ama ilerleyen işi takılmış olandan ayırır: ilerleme [limitNs] boyunca değişmezse iş takılmıştır. */
class StallWatch(private val limitNs: Long) {
    private var last: Long? = null
    private var since = 0L

    fun isStalled(progress: Long, nowNs: Long): Boolean {
        if (progress != last) {
            last = progress
            since = nowNs
        }
        return nowNs - since > limitNs
    }
}
