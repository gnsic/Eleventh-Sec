package com.gnsic.eleventhsec.ui.editor

import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.LinearLayout
import android.widget.TextView
import com.gnsic.eleventhsec.R
import com.gnsic.eleventhsec.core.time.FrameRate
import com.gnsic.eleventhsec.ui.TOUCH
import com.gnsic.eleventhsec.ui.add
import com.gnsic.eleventhsec.ui.dp
import com.gnsic.eleventhsec.ui.iconButton
import com.gnsic.eleventhsec.ui.label

/** Zaman kodu ve oynatma düğmeleri. */
@SuppressLint("ViewConstructor")
class TransportBar(context: Context, private val rate: FrameRate, listener: Listener) : LinearLayout(context) {

    interface Listener {
        fun onPlayPause()

        /** [frames] kare ilerle ya da geri git. */
        fun onStep(frames: Int)

        /** Sonraki ([direction] = 1) ya da önceki (-1) kesmeye atla. */
        fun onJump(direction: Int)

        fun onDiagnostics()
    }

    private val now = timecode(Gravity.START or Gravity.CENTER_VERTICAL)
    private val total = timecode(Gravity.END or Gravity.CENTER_VERTICAL)
    private val play = context.iconButton(R.drawable.ic_play, R.string.play) { listener.onPlayPause() }
    private var frame = -1
    private var duration = -1
    private var playing = false

    init {
        gravity = Gravity.CENTER_VERTICAL
        now.setOnLongClickListener {
            listener.onDiagnostics()
            true
        }
        add(now, 0, MATCH_PARENT, 1f)
        button(R.drawable.ic_previous_cut, R.string.previous_cut) { listener.onJump(-1) }
        button(R.drawable.ic_previous_frame, R.string.previous_frame) { listener.onStep(-1) }.repeatWhileHeld()
        add(play, 0, MATCH_PARENT, BUTTON)
        button(R.drawable.ic_next_frame, R.string.next_frame) { listener.onStep(1) }.repeatWhileHeld()
        button(R.drawable.ic_next_cut, R.string.next_cut) { listener.onJump(1) }
        add(total, 0, MATCH_PARENT, 1f)
        show(0, 0, false)
    }

    fun show(frame: Int, duration: Int, playing: Boolean) {
        if (frame != this.frame) now.text = rate.timecode(frame)
        if (duration != this.duration) total.text = rate.timecode(duration)
        if (playing != this.playing) {
            play.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
            play.contentDescription = context.getString(if (playing) R.string.pause else R.string.play)
        }
        this.frame = frame
        this.duration = duration
        this.playing = playing
    }

    private fun button(icon: Int, description: Int, onClick: () -> Unit) =
        add(context.iconButton(icon, description, onClick), 0, MATCH_PARENT, BUTTON)

    private fun timecode(gravity: Int): TextView = context.label(size = 13f, color = context.getColor(R.color.dim)).apply {
        this.gravity = gravity
        fontFeatureSettings = "tnum"
        maxLines = 1
        setPadding(dp(12), 0, dp(12), 0)
        setAutoSizeTextTypeUniformWithConfiguration(8, 14, 1, TypedValue.COMPLEX_UNIT_SP)
        minWidth = dp(TOUCH)
    }

    private companion object {
        /** Düğmenin zaman koduna göre genişliği. */
        const val BUTTON = 0.5f
    }
}

/** Basılı tutunca tıklamayı, giderek hızlanmadan, düzenli aralıklarla yineler. */
@SuppressLint("ClickableViewAccessibility")
private fun View.repeatWhileHeld() {
    val again = object : Runnable {
        var heldSince = 0L
        override fun run() {
            if (!isPressed) return
            performClick()
            postDelayed(this, 60)
        }
    }
    setOnTouchListener { _, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                again.heldSince = SystemClock.uptimeMillis()
                postDelayed(again, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(again)
                val repeated = SystemClock.uptimeMillis() - again.heldSince > ViewConfiguration.getLongPressTimeout()
                // Yineleme zaten ilerletti; parmak kalkınca bir kare daha gitmesin.
                if (repeated) {
                    isPressed = false
                    return@setOnTouchListener true
                }
            }
        }
        false
    }
}
