package com.gnsic.eleventhsec.core.model

import kotlinx.serialization.Serializable

enum class TransitionGroup { BASIC, SLIDE, PUSH, WIPE, SHAPE, MOTION, EFFECT }

/** Hazır geçişler. Sıra arayüzdeki sıradır; ad proje dosyasına yazılır, değiştirilmemeli. */
enum class TransitionType(val group: TransitionGroup) {
    CROSSFADE(TransitionGroup.BASIC),
    FADE_BLACK(TransitionGroup.BASIC),
    FADE_WHITE(TransitionGroup.BASIC),

    SLIDE_LEFT(TransitionGroup.SLIDE),
    SLIDE_RIGHT(TransitionGroup.SLIDE),
    SLIDE_UP(TransitionGroup.SLIDE),
    SLIDE_DOWN(TransitionGroup.SLIDE),

    PUSH_LEFT(TransitionGroup.PUSH),
    PUSH_RIGHT(TransitionGroup.PUSH),
    PUSH_UP(TransitionGroup.PUSH),
    PUSH_DOWN(TransitionGroup.PUSH),

    WIPE_LEFT(TransitionGroup.WIPE),
    WIPE_RIGHT(TransitionGroup.WIPE),
    WIPE_UP(TransitionGroup.WIPE),
    WIPE_DOWN(TransitionGroup.WIPE),
    WIPE_DIAGONAL(TransitionGroup.WIPE),

    CIRCLE_OPEN(TransitionGroup.SHAPE),
    CIRCLE_CLOSE(TransitionGroup.SHAPE),
    CLOCK(TransitionGroup.SHAPE),
    BLINDS(TransitionGroup.SHAPE),
    DOORS(TransitionGroup.SHAPE),
    CHECKER(TransitionGroup.SHAPE),

    ZOOM_IN(TransitionGroup.MOTION),
    ZOOM_OUT(TransitionGroup.MOTION),
    SPIN(TransitionGroup.MOTION),
    WHIP_LEFT(TransitionGroup.MOTION),
    WHIP_RIGHT(TransitionGroup.MOTION),

    BLUR(TransitionGroup.EFFECT),
    PIXELATE(TransitionGroup.EFFECT),
    GLITCH(TransitionGroup.EFFECT),
    FLASH(TransitionGroup.EFFECT),
    RIPPLE(TransitionGroup.EFFECT),
}

/**
 * Bir klip ile solundaki bitişik klip arasındaki geçiş. Kesme noktasında ortalanır, hiçbir klibi
 * kaydırmaz: [framesBefore] kare soldaki klibin sonunda, [framesAfter] kare sağdakinin başında oynar.
 */
@Serializable
data class Transition(val type: TransitionType, val duration: Int) {
    val framesBefore: Int get() = duration / 2
    val framesAfter: Int get() = duration - duration / 2

    /** Geçişte sağdaki klibin sesi açılır, soldakininki kısılır; ikisi de kesmeyi aşıp klibin dışına taşar. */
    val soundIn: Fade get() = Fade(duration, hidden = framesBefore, equalPower = true)
    val soundOut: Fade get() = Fade(duration, hidden = framesAfter, equalPower = true)
}
