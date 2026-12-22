package com.gnsic.eleventhsec.core.edit

import com.gnsic.eleventhsec.core.model.Project
import kotlin.math.abs

/** Sürüklenen klibi yakındaki klip uçlarına ve oynatma kafasına mıknatıslar. [points] sıralı kare numaralarıdır. */
class Snapper(val points: IntArray) {

    /** [frame] değerine [threshold] kareden yakın bir nokta varsa onu, yoksa [frame] değerini döndürür. */
    fun snap(frame: Int, threshold: Int): Int = frame + offset(frame, threshold)

    /** Klibin başı ya da sonu en yakın noktaya oturacak başlangıcı döndürür. */
    fun snapSpan(start: Int, duration: Int, threshold: Int): Int {
        val head = offset(start, threshold)
        val tail = offset(start + duration, threshold)
        return start + when {
            head == 0 && start in points -> 0
            tail == 0 && (start + duration) in points -> 0
            head == 0 -> tail
            tail == 0 -> head
            else -> if (abs(head) <= abs(tail)) head else tail
        }
    }

    private fun offset(frame: Int, threshold: Int): Int {
        var best = threshold + 1
        for (point in points) if (abs(point - frame) < abs(best)) best = point - frame
        return if (abs(best) <= threshold) best else 0
    }

    companion object {
        fun forProject(project: Project, exclude: Long?, playhead: Int): Snapper {
            val points = sortedSetOf(0, playhead)
            for (layer in project.layers) for (clip in layer.clips) {
                if (clip.id == exclude) continue
                points += clip.start
                points += clip.end
            }
            return Snapper(points.toIntArray())
        }
    }
}
