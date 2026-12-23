package com.gnsic.eleventhsec.ui.editor

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.text.TextPaint
import android.util.LruCache
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import com.gnsic.eleventhsec.R
import com.gnsic.eleventhsec.core.edit.Selection
import com.gnsic.eleventhsec.core.model.Project
import com.gnsic.eleventhsec.core.model.TextContent
import com.gnsic.eleventhsec.core.model.assetId
import com.gnsic.eleventhsec.core.plan.ClipPlan
import com.gnsic.eleventhsec.core.plan.FramePlanner
import com.gnsic.eleventhsec.core.plan.LayerPlan
import com.gnsic.eleventhsec.core.plan.Size
import com.gnsic.eleventhsec.core.plan.clips
import com.gnsic.eleventhsec.core.plan.fitted
import com.gnsic.eleventhsec.core.plan.placement
import com.gnsic.eleventhsec.core.ui.TransformGesture
import com.gnsic.eleventhsec.core.ui.clipAt
import com.gnsic.eleventhsec.gl.TextBlock
import com.gnsic.eleventhsec.ui.dp
import kotlin.math.atan2
import kotlin.math.hypot

/** Projenin karesi ve üstünde seçim çerçevesi. Dokununca seçer, sürükleyince seçili klibi taşır. */
@SuppressLint("ViewConstructor")
class PreviewView(context: Context, private var project: Project, private val listener: Listener) : ViewGroup(context) {

    interface Listener {
        /** Yüzey hazır, boyutu değişti ya da ([surface] null) birazdan yok edilecek. */
        fun onSurface(surface: Surface?, width: Int, height: Int)

        fun onTouch()

        fun onSelect(selection: Selection)

        /** Hareket sürüyor; [change] hareketin başındaki projeye uygulanır. */
        fun onDrag(change: (Project) -> Project)

        fun onDragEnd()

        /** Sistem hareketi yarıda kesti; geri alınmalı. */
        fun onDragCancel()
    }

    private val picture = SurfaceView(context).apply {
        holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) = Unit
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) =
                listener.onSurface(holder.surface, width, height)
            override fun surfaceDestroyed(holder: SurfaceHolder) = listener.onSurface(null, 0, 0)
        })
    }
    private val overlay = Overlay(context)

    /** Bir proje pikselinin ekrandaki boyutu. */
    private var scale = 1f

    /** Sol üst köşede gösterilen tanı bilgisi. */
    var diagnostics: String? = null
        set(value) {
            field = value
            overlay.invalidate()
        }

    /** Alt kenarda gösterilen kısa durum bilgisi. */
    var note: String? = null
        set(value) {
            field = value
            overlay.invalidate()
        }

    init {
        addView(picture)
        addView(overlay)
    }

    fun show(project: Project, selection: Selection, frame: Int, playing: Boolean, missing: Set<Long>) {
        this.project = project
        overlay.show(selection, frame, playing, missing)
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val width = MeasureSpec.getSize(widthSpec)
        val height = MeasureSpec.getSize(heightSpec)
        scale = minOf(width.toFloat() / project.width, height.toFloat() / project.height)
        picture.measure(exactly((project.width * scale).toInt()), exactly((project.height * scale).toInt()))
        overlay.measure(exactly(width), exactly(height))
        setMeasuredDimension(width, height)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val left = (r - l - picture.measuredWidth) / 2
        val top = (b - t - picture.measuredHeight) / 2
        picture.layout(left, top, left + picture.measuredWidth, top + picture.measuredHeight)
        overlay.layout(0, 0, r - l, b - t)
    }

    private fun exactly(size: Int) = MeasureSpec.makeMeasureSpec(maxOf(size, 1), MeasureSpec.EXACTLY)

    private inner class Overlay(context: Context) : View(context) {
        private var selection: Selection = Selection.None
        private var frame = 0
        private var playing = false
        private var missing: Set<Long> = emptySet()
        private var plan: List<LayerPlan> = emptyList()

        private val textSizes = LruCache<TextContent, Size>(32)
        private val corners = FloatArray(8)
        private val path = Path()
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val fill = Paint()
        private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = context.dp(12f) }

        // Süren hareket
        private var gesture: TransformGesture? = null
        private var gestureFrame = 0
        private var moved = false
        private var pointers = 0
        private var focusX = 0f
        private var focusY = 0f
        private var span = 0f
        private var angle = 0f
        private var travel = 0f

        init {
            contentDescription = context.getString(R.string.preview)
        }

        fun show(selection: Selection, frame: Int, playing: Boolean, missing: Set<Long>) {
            this.selection = selection
            this.frame = frame.coerceIn(0, maxOf(project.duration - 1, 0))
            this.playing = playing
            this.missing = missing
            plan = FramePlanner.plan(project, this.frame)
            invalidate()
        }

        private fun selected(): ClipPlan? {
            val id = (selection as? Selection.OfClip)?.id ?: return null
            return plan.firstNotNullOfOrNull { layer -> layer.clips.firstOrNull { it.clipId == id } }
        }

        private fun size(clip: ClipPlan): Size {
            val content = clip.content
            if (content is TextContent) {
                return textSizes.get(content) ?: TextBlock(content, project.width, project.height)
                    .let { Size(it.width, it.height) }.also { textSizes.put(content, it) }
            }
            val asset = content.assetId?.let { project.assets[it] } ?: return Size(0f, 0f)
            return asset.fitted(project.width, project.height)
        }

        // --- dokunma

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    parent.requestDisallowInterceptTouchEvent(true)
                    listener.onTouch()
                    moved = false
                    travel = 0f
                    rebase(event, except = -1)
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    rebase(event, except = -1)
                    moved = true
                    begin()
                }
                MotionEvent.ACTION_POINTER_UP -> rebase(event, except = event.actionIndex)
                MotionEvent.ACTION_MOVE -> move(event)
                MotionEvent.ACTION_UP -> {
                    if (!moved) tap(event)
                    end(cancelled = false)
                }
                MotionEvent.ACTION_CANCEL -> end(cancelled = true)
            }
            return true
        }

        private fun tap(event: MotionEvent) {
            performClick()
            val x = (event.x - width / 2f) / scale
            val y = (event.y - height / 2f) / scale
            val hit = plan.clipAt(x, y, dp(16) / scale, ::size)
            listener.onSelect(if (hit == null) Selection.None else Selection.OfClip(hit))
        }

        override fun performClick(): Boolean {
            super.performClick()
            return true
        }

        private fun move(event: MotionEvent) {
            val oldX = focusX
            val oldY = focusY
            val oldSpan = span
            val oldAngle = angle
            rebase(event, except = -1)
            if (!moved) {
                travel += hypot(focusX - oldX, focusY - oldY)
                if (travel < ViewConfiguration.get(context).scaledTouchSlop) return
                moved = true
                begin()
            }
            val gesture = gesture ?: return
            gesture.moveBy((focusX - oldX) / scale, (focusY - oldY) / scale)
            if (pointers > 1 && oldSpan > 0 && span > 0) {
                gesture.scaleBy(span / oldSpan)
                gesture.rotateBy(((angle - oldAngle + 540) % 360) - 180)
            }
            listener.onDrag { gesture.applyTo(it, gestureFrame) }
        }

        private fun begin() {
            if (gesture != null) return
            val clip = selected() ?: return
            if (project.layerOf(clip.clipId)?.locked != false) return
            gestureFrame = frame
            gesture = TransformGesture(clip, snapDistance = dp(8) / scale)
        }

        private fun end(cancelled: Boolean) {
            if (gesture != null) {
                if (cancelled) listener.onDragCancel() else listener.onDragEnd()
            }
            gesture = null
            invalidate()
        }

        /** Parmak sayısı değişince ölçümler sıfırlanır; klip sıçramaz. */
        private fun rebase(event: MotionEvent, except: Int) {
            var x = 0f
            var y = 0f
            var n = 0
            var first = -1
            var second = -1
            for (i in 0 until event.pointerCount) {
                if (i == except) continue
                x += event.getX(i)
                y += event.getY(i)
                n++
                if (first < 0) first = i else if (second < 0) second = i
            }
            focusX = x / n
            focusY = y / n
            pointers = n
            span = 0f
            if (second >= 0) {
                val dx = event.getX(second) - event.getX(first)
                val dy = event.getY(second) - event.getY(first)
                span = hypot(dx, dy)
                angle = Math.toDegrees(atan2(dy, dx).toDouble()).toFloat()
            }
        }

        // --- çizim

        override fun onDraw(canvas: Canvas) {
            val w = project.width * scale
            val h = project.height * scale
            val left = (width - w) / 2
            val top = (height - h) / 2
            line.color = context.getColor(R.color.line)
            line.strokeWidth = context.dp(1f)
            canvas.drawRect(left - 1, top - 1, left + w + 1, top + h + 1, line)

            if (!playing) {
                for (layer in plan) for (clip in layer.clips) {
                    val asset = clip.content.assetId?.let { project.assets[it] }
                    if (asset != null && asset.id in missing) drawMissing(canvas, clip, asset.name)
                }
                selected()?.let { drawOutline(canvas, it, context.getColor(R.color.text)) }
            }
            gesture?.let {
                line.color = context.getColor(R.color.accent)
                line.strokeWidth = context.dp(1.5f)
                if (it.centeredX) canvas.drawLine(width / 2f, top, width / 2f, top + h, line)
                if (it.centeredY) canvas.drawLine(left, height / 2f, left + w, height / 2f, line)
            }
            diagnostics?.let { drawLabel(canvas, it, left + dp(8), top + dp(20)) }
            note?.let { drawLabel(canvas, it, (width - text.measureText(it)) / 2, top + h - dp(12)) }
        }

        private fun drawOutline(canvas: Canvas, clip: ClipPlan, color: Int) {
            clip.placement(size(clip)).corners(corners)
            path.rewind()
            for (i in 0 until 4) {
                val x = width / 2f + corners[i * 2] * scale
                val y = height / 2f + corners[i * 2 + 1] * scale
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            line.color = color
            line.strokeWidth = context.dp(2f)
            canvas.drawPath(path, line)
        }

        private fun drawMissing(canvas: Canvas, clip: ClipPlan, name: String) {
            drawOutline(canvas, clip, context.getColor(R.color.danger))
            val label = "${context.getString(R.string.media_missing)}: $name"
            drawLabel(canvas, label, width / 2f + clip.x * scale - text.measureText(label) / 2, height / 2f + clip.y * scale)
        }

        private fun drawLabel(canvas: Canvas, label: String, x: Float, y: Float) {
            fill.color = 0xB3000000.toInt()
            canvas.drawRect(x - dp(6), y - dp(14), x + text.measureText(label) + dp(6), y + dp(6), fill)
            text.color = context.getColor(R.color.text)
            canvas.drawText(label, x, y, text)
        }
    }
}
