package com.gnsic.eleventhsec.ui.editor

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.view.View
import android.view.ViewGroup
import com.gnsic.eleventhsec.ui.TOUCH
import com.gnsic.eleventhsec.ui.dp

/**
 * Düzenleyicinin yerleşimi. Dikeyde her şey alt alta; yatayda oynatma düğmeleri üst çubuğa girer,
 * araçlar önizlemenin yanına geçer. Panel açılınca yalnızca çizelge küçülür, önizleme yerinde kalır.
 */
@SuppressLint("ViewConstructor")
class EditorLayout(
    context: Context,
    private val aspect: Float,
    private val title: View,
    private val actions: View,
    private val transport: View,
    private val preview: View,
    private val timeline: View,
    private val tools: View,
) : ViewGroup(context) {

    /** Klavye açıkken çizelge gizlenir; yazılan metin ve önizleme görünür kalır. */
    var isTyping = false
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
        }

    init {
        for (view in listOf(title, actions, transport, preview, timeline, tools)) addView(view)
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val width = MeasureSpec.getSize(widthSpec)
        val height = MeasureSpec.getSize(heightSpec)
        setMeasuredDimension(width, height)
        arrange(width, height)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            val at = child.layoutParams as Spot
            child.layout(at.x, at.y, at.x + child.measuredWidth, at.y + child.measuredHeight)
        }
    }

    private class Spot : LayoutParams(0, 0) {
        var x = 0
        var y = 0
    }

    override fun generateDefaultLayoutParams(): LayoutParams = Spot()
    override fun generateLayoutParams(p: LayoutParams): LayoutParams = Spot()
    override fun checkLayoutParams(p: LayoutParams): Boolean = p is Spot

    private fun View.put(x: Int, y: Int, width: Int, height: Int) {
        (layoutParams as Spot).let {
            it.x = x
            it.y = y
        }
        measure(exactly(width), exactly(height))
    }

    private fun exactly(size: Int) = MeasureSpec.makeMeasureSpec(maxOf(size, 0), MeasureSpec.EXACTLY)

    private fun View.wantedHeight(width: Int, limit: Int): Int {
        measure(exactly(width), MeasureSpec.makeMeasureSpec(maxOf(limit, 0), MeasureSpec.AT_MOST))
        return measuredHeight
    }

    private fun arrange(w: Int, h: Int) {
        val bar = dp(TOUCH)
        actions.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST), exactly(bar))
        val actionsWidth = actions.measuredWidth
        actions.put(w - actionsWidth, 0, actionsWidth, bar)
        // Yükseklik klavyeyle azalır; yön boyuttan değil ayarlardan okunur.
        val wide = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (wide) landscape(w, h, bar, actionsWidth) else portrait(w, h, bar, actionsWidth)
    }

    private fun portrait(w: Int, h: Int, bar: Int, actionsWidth: Int) {
        title.put(0, 0, w - actionsWidth, bar)
        val free = h - 2 * bar
        val strip = if (isTyping) 0 else minOf(dp(SMALLEST_TIMELINE), free / 3)
        val picture = minOf((w / aspect).toInt(), free * 45 / 100)
        val toolsHeight = tools.wantedHeight(w, free - picture - strip)
        val previewHeight = if (isTyping) free - toolsHeight else picture
        preview.put(0, bar, w, previewHeight)
        transport.put(0, bar + previewHeight, w, bar)
        timeline.put(0, 2 * bar + previewHeight, w, free - previewHeight - toolsHeight)
        tools.put(0, h - toolsHeight, w, toolsHeight)
    }

    private fun landscape(w: Int, h: Int, bar: Int, actionsWidth: Int) {
        val transportWidth = minOf(dp(380), w - actionsWidth - dp(140))
        title.put(0, 0, w - actionsWidth - transportWidth, bar)
        transport.put(w - actionsWidth - transportWidth, 0, transportWidth, bar)
        val free = h - bar
        if (aspect >= 1) {
            val strip = if (isTyping) 0 else maxOf(free * 2 / 5, minOf(dp(SMALLEST_TIMELINE), free / 2))
            val upper = free - strip
            val previewWidth = minOf((upper * aspect).toInt(), w * 3 / 5)
            preview.put(0, bar, previewWidth, upper)
            tools.put(previewWidth, bar, w - previewWidth, upper)
            timeline.put(0, bar + upper, w, strip)
        } else {
            val previewWidth = minOf((free * aspect).toInt(), w * 9 / 20)
            val rest = w - previewWidth
            val strip = if (isTyping) 0 else minOf(dp(SMALLEST_TIMELINE), free / 2)
            val toolsHeight = tools.wantedHeight(rest, free - strip)
            preview.put(0, bar, previewWidth, free)
            timeline.put(previewWidth, bar, rest, free - toolsHeight)
            tools.put(previewWidth, h - toolsHeight, rest, toolsHeight)
        }
    }

    private companion object {
        /** Cetvel ve iki katman, dp. */
        const val SMALLEST_TIMELINE = 114
    }
}
