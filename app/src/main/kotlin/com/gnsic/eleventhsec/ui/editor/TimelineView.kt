package com.gnsic.eleventhsec.ui.editor

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.OverScroller
import com.gnsic.eleventhsec.R
import com.gnsic.eleventhsec.core.audio.PeakBuilder
import com.gnsic.eleventhsec.core.edit.Selection
import com.gnsic.eleventhsec.core.edit.Snapper
import com.gnsic.eleventhsec.core.edit.move
import com.gnsic.eleventhsec.core.edit.trimEnd
import com.gnsic.eleventhsec.core.edit.trimStart
import com.gnsic.eleventhsec.core.model.Asset
import com.gnsic.eleventhsec.core.model.AudioContent
import com.gnsic.eleventhsec.core.model.Clip
import com.gnsic.eleventhsec.core.model.ImageContent
import com.gnsic.eleventhsec.core.model.Layer
import com.gnsic.eleventhsec.core.model.LayerKind
import com.gnsic.eleventhsec.core.model.Project
import com.gnsic.eleventhsec.core.model.Property
import com.gnsic.eleventhsec.core.model.TextContent
import com.gnsic.eleventhsec.core.model.UNITS_PER_FRAME
import com.gnsic.eleventhsec.core.model.VideoContent
import com.gnsic.eleventhsec.core.model.assetId
import com.gnsic.eleventhsec.core.ui.Drop
import com.gnsic.eleventhsec.core.ui.FrameScroller
import com.gnsic.eleventhsec.core.ui.Hit
import com.gnsic.eleventhsec.core.ui.RulerScale
import com.gnsic.eleventhsec.core.ui.TimelineGeometry
import com.gnsic.eleventhsec.core.ui.TimelineMetrics
import com.gnsic.eleventhsec.media.TimelineMedia
import com.gnsic.eleventhsec.ui.dp
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Çok katmanlı zaman çizelgesi. Oynatma kafası ortada sabittir, çizelge altından tam kareler halinde
 * kayar. Yalnızca görünen klipler çizilir.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class TimelineView(context: Context, private var project: Project, private val listener: Listener) : View(context) {

    interface Listener {
        /** Parmak değdi; oynatma durmalı. */
        fun onTouch()

        /** Kafa yeni bir kareye geldi. */
        fun onScrub(frame: Int)

        fun onSelect(selection: Selection)

        /** Kırpma sürüyor; [change] hareketin başındaki projeye uygulanır. */
        fun onDrag(change: (Project) -> Project)

        /** Kırpılan uçtaki kare gösterilsin. */
        fun onPeek(frame: Int)

        /** Kırpma bitti; kafa [frame] karesinde. */
        fun onDragEnd(frame: Int)

        /** Sistem kırpmayı yarıda kesti: geri alınmalı, kafa da ilk karesine ([frame]) dönmeli. */
        fun onDragCancel(frame: Int)

        fun onMove(clipId: Long, drop: Drop, start: Int)
    }

    /** Kare ve satırların ekrandaki yeri. */
    internal val geometry = TimelineGeometry(
        TimelineMetrics(
            header = context.dp(40f), ruler = context.dp(22f), row = context.dp(44f), gap = context.dp(2f), touch = context.dp(30f),
        ),
    )
    private val metrics = geometry.metrics
    private val scroller = FrameScroller(project.duration, 0)
    private val fling = OverScroller(context)
    private var flingX = 0
    private var selection: Selection = Selection.None
    private var missing: Set<Long> = emptySet()
    private val fps = project.frameRate.fps

    val media = TimelineMedia(context, metrics.row.toInt()) { invalidate() }

    /** Bir karenin genişliği, piksel. */
    var pxPerFrame: Float
        get() = geometry.pxPerFrame
        set(value) {
            val track = maxOf(width - metrics.header, dp(200).toFloat())
            val usual = context.dp(60f) / fps
            val least = minOf(usual, track * 0.8f / maxOf(project.duration, 1))
            geometry.pxPerFrame = value.coerceIn(least, context.dp(40f))
            scroller.pxPerFrame = geometry.pxPerFrame
            invalidate()
        }

    init {
        pxPerFrame = context.dp(60f) / fps
        isHapticFeedbackEnabled = true
    }

    fun show(project: Project, selection: Selection) {
        val revealed = selection != this.selection
        this.project = project
        this.selection = selection
        // Öteki el tutulan klibi silmiş olabilir; taşınacak bir şey kalmadı.
        if (mode == Mode.MOVE && project.findClip(dragged!!.id) == null) {
            dragged = null
            ignoreRest()
        }
        // Kırparken sınır geri çekilmez ama uzayan kliple ilerler: kenarda bekleyen parmak kaydırmayı sürdürür.
        if (isTrimming) scroller.maxFrame = maxOf(scroller.maxFrame, project.duration) else limitPlayhead()
        geometry.clampScroll(project.layers.size)
        if (revealed) revealSelection()
        contentDescription = resources.getQuantityString(R.plurals.timeline_layers, project.layers.size, project.layers.size)
        invalidate()
    }

    fun showMissing(missing: Set<Long>) {
        this.missing = missing
        invalidate()
    }

    /** Kafayı [frame] karesine getirir. */
    fun moveTo(frame: Int) {
        fling.forceFinished(true)
        scroller.moveTo(frame)
        geometry.frame = scroller.frame
        invalidate()
    }

    /**
     * Kafa projenin sonunu geçemez. Kırparken bu kural beklenir: proje kısaldıkça kafa çekilseydi
     * çizelge parmağın altından kayar, klip de onunla birlikte kısalmaya devam ederdi.
     */
    private fun limitPlayhead() {
        scroller.maxFrame = project.duration
        geometry.frame = scroller.frame
    }

    private fun revealSelection() {
        val row = when (val s = selection) {
            Selection.None -> return
            is Selection.OfClip -> project.layers.indexOf(project.layerOf(s.id))
            is Selection.OfCut -> project.layers.indexOf(project.layerOf(s.clipId))
            is Selection.OfLayer -> project.layers.indexOfFirst { it.id == s.id }
        }
        val top = geometry.top(row)
        if (top < metrics.ruler) geometry.scrollY += top - metrics.ruler
        if (top + metrics.row > height) geometry.scrollY += top + metrics.row - height
        geometry.clampScroll(project.layers.size)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        geometry.width = w.toFloat()
        geometry.height = h.toFloat()
        geometry.clampScroll(project.layers.size)
        media.reserve((w / narrow + 1) * (h / metrics.row.toInt() + 2))
    }

    // --- dokunma ------------------------------------------------------------

    private enum class Mode { IDLE, SCRUB, ROWS, ZOOM, TRIM, MOVE }

    private var mode = Mode.IDLE

    /** Bir klip ucu sürükleniyor. */
    val isTrimming: Boolean get() = mode == Mode.TRIM
    private val isHolding: Boolean get() = mode == Mode.TRIM || mode == Mode.MOVE

    /** İlk değen parmağın numarası. Klibi o tutar; sonradan değen parmak onun sırasını değiştirebilir. */
    private var holder = 0
    private var downX = 0f
    private var downY = 0f
    private var downFrame = 0
    private var lastX = 0f
    private var lastY = 0f

    /** Yakınlaştırırken iki parmağın arası; 0 = ölçülmedi. */
    private var span = 0f
    private var pressed: Hit = Hit.None

    // Kırpma ve taşıma
    private var dragged: Clip? = null
    private var snapper = Snapper(IntArray(0))
    private var drop: Drop = Drop.NewLayer(0)
    private var dropStart = 0
    private var snapped = Int.MIN_VALUE

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            if (mode == Mode.IDLE) tap()
            return true
        }

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            if (mode == Mode.IDLE) startDrag(e2.x - downX, e2.y - downY)
            if (mode == Mode.SCRUB) scrollBy(distanceX)
            if (mode == Mode.ROWS) {
                geometry.scrollY += distanceY
                geometry.clampScroll(project.layers.size)
                invalidate()
            }
            return true
        }

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            if (mode != Mode.SCRUB) return false
            flingX = 0
            fling.fling(0, 0, velocityX.toInt(), 0, Int.MIN_VALUE, Int.MAX_VALUE, 0, 0)
            postInvalidateOnAnimation()
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            val hit = pressed
            if (mode == Mode.IDLE && hit is Hit.OnClip) startMove(hit.clipId)
        }
    }).apply {
        // Çift dokunuşun burada işi yok; dinlenseydi bir dokunuşun hemen ardından gelen hareket ona sayılıp yutulurdu.
        setOnDoubleTapListener(null)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) holder = event.getPointerId(0)
        val held = event.findPointerIndex(holder)
        if (held >= 0) {
            lastX = event.getX(held)
            lastY = event.getY(held)
        }
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            fling.forceFinished(true)
            parent.requestDisallowInterceptTouchEvent(true)
            listener.onTouch()
            mode = Mode.IDLE
            downX = event.x
            downY = event.y
            downFrame = geometry.frame
            val hit = geometry.hit(project, selection, event.x, event.y)
            pressed = hit
            // Algılayıcı uzun basmadan sonraki sürüklemeyi ve dokunuşu yok sayar. Basılı tutmak yalnızca
            // taşınabilen klipte anlamlıdır; tutamaçta ya da boş yerde bekleyen parmak yine iş görmeli.
            gestures.setIsLongpressEnabled(hit is Hit.OnClip && !isLocked(hit.clipId))
        }
        if (mode != Mode.ZOOM) gestures.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_POINTER_DOWN -> if (!isHolding) {
                mode = Mode.ZOOM
                span = span(event)
            }
            MotionEvent.ACTION_POINTER_UP -> if (!isHolding) {
                span = 0f
            } else if (event.actionIndex == held) {
                finish(cancelled = false)
                ignoreRest()
            }
            MotionEvent.ACTION_MOVE -> {
                if (mode == Mode.ZOOM && event.pointerCount > 1) zoom(event)
                if (isHolding) {
                    drag()
                    autoScroll.start()
                }
            }
            MotionEvent.ACTION_UP -> finish(cancelled = false)
            MotionEvent.ACTION_CANCEL -> finish(cancelled = true)
        }
        return true
    }

    /** Ekranda kalan parmak bitmiş işi devralmaz, kaydırmaya da geçmez; çizelge sıçramaz. */
    private fun ignoreRest() {
        mode = Mode.ZOOM
        span = 0f
    }

    /** Sistemin algılayıcısı parmaklar iyice açılmadan başlamadığı için ölçek burada hesaplanır. */
    private fun zoom(event: MotionEvent) {
        val now = span(event)
        if (span > 0) pxPerFrame *= now / span
        span = now
    }

    private fun span(event: MotionEvent): Float =
        maxOf(hypot(event.getX(1) - event.getX(0), event.getY(1) - event.getY(0)), context.dp(24f))

    private fun tap() {
        performClick()
        // Dokunuşta tutamaçlar sayılmaz: seçili klibin ucundaki geçiş işareti de seçilebilsin.
        listener.onSelect(
            when (val hit = geometry.hit(project, Selection.None, downX, downY)) {
                is Hit.OnClip -> Selection.OfClip(hit.clipId)
                is Hit.Cut -> Selection.OfCut(hit.clipId)
                is Hit.Header -> Selection.OfLayer(hit.layerId)
                else -> Selection.None
            },
        )
    }

    private fun scrollBy(dx: Float) {
        val before = geometry.frame
        geometry.frame = scroller.scrollBy(dx)
        if (geometry.frame != before) {
            listener.onScrub(geometry.frame)
            invalidate()
        }
    }

    override fun computeScroll() {
        if (!fling.computeScrollOffset()) return
        scrollBy((flingX - fling.currX).toFloat())
        flingX = fling.currX
        if (geometry.frame == 0 && fling.finalX > 0 || geometry.frame == scroller.maxFrame && fling.finalX < 0) fling.forceFinished(true)
        postInvalidateOnAnimation()
    }

    private fun isLocked(clipId: Long) = project.layerOf(clipId)?.locked != false

    /** Parmak dokunuş sayılmayacak kadar oynadı; ne yapacağını tuttuğu yer ve ilk yönü belirler. */
    private fun startDrag(dx: Float, dy: Float) {
        val hit = pressed
        when {
            abs(dy) > abs(dx) -> mode = Mode.ROWS
            // Kaydırma hiç başlamaz: kafa, klibin ucu çekilirken bırakıldığı karede durmalı.
            hit is Hit.Edge && !isLocked(hit.clipId) -> begin(Mode.TRIM, hit.clipId)
            else -> mode = Mode.SCRUB
        }
    }

    private fun startMove(clipId: Long) {
        if (isLocked(clipId)) return
        listener.onSelect(Selection.OfClip(clipId))
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        begin(Mode.MOVE, clipId)
        drag()
    }

    private fun begin(mode: Mode, clipId: Long) {
        this.mode = mode
        val clip = project.findClip(clipId)!!
        dragged = clip
        snapped = Int.MIN_VALUE
        drop = Drop.Into(project.layerOf(clipId)!!.id)
        dropStart = clip.start
        snapper = Snapper.forProject(project, exclude = clipId, playhead = geometry.frame)
    }

    private fun drag() {
        val clip = dragged ?: return
        val delta = ((lastX - downX) / geometry.pxPerFrame).roundToInt() + geometry.frame - downFrame
        val threshold = (context.dp(8f) / geometry.pxPerFrame).toInt()
        val hit = pressed
        if (mode == Mode.TRIM && hit is Hit.Edge) {
            val raw = (if (hit.atStart) clip.start else clip.end) + delta
            val to = snapper.snap(raw, threshold)
            listener.onDrag { if (hit.atStart) it.trimStart(clip.id, to) else it.trimEnd(clip.id, to) }
            val now = project.findClip(clip.id) ?: return
            listener.onPeek(if (hit.atStart) now.start else now.end - 1)
            tick(if ((if (hit.atStart) now.start else now.end) in snapper.points) to else Int.MIN_VALUE)
        } else {
            val raw = clip.start + delta
            val start = maxOf(snapper.snapSpan(raw, clip.duration, threshold), 0)
            drop = geometry.drop(project, clip.content.layerKind, lastY)
            val into = drop as? Drop.Into
            // Dolu yere bırakılırsa gideceği boşluk şimdiden gösterilir.
            dropStart = if (into == null) start else project.move(clip.id, into.layerId, start).findClip(clip.id)!!.start
            tick(if (start in snapper.points || start + clip.duration in snapper.points) start else Int.MIN_VALUE)
        }
        invalidate()
    }

    /** Yeni bir noktaya mıknatıslanınca hafif titreşim. */
    private fun tick(at: Int) {
        if (at != snapped && at != Int.MIN_VALUE) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        snapped = at
    }

    private fun finish(cancelled: Boolean) {
        val clip = dragged
        val finished = mode
        dragged = null
        mode = Mode.IDLE
        invalidate()
        if (finished == Mode.TRIM) {
            limitPlayhead()
            if (cancelled) listener.onDragCancel(downFrame) else listener.onDragEnd(geometry.frame)
        }
        if (finished == Mode.MOVE && !cancelled) listener.onMove(clip!!.id, drop, dropStart)
    }

    /** Sürüklerken parmak kenara gelince çizelge kendiliğinden kayar. */
    private val autoScroll = object : Runnable {
        private var running = false
        private var before = 0L

        fun start() {
            if (running || speed() == 0f) return
            running = true
            before = SystemClock.uptimeMillis()
            postOnAnimation(this)
        }

        private fun speed(): Float {
            val zone = dp(48)
            return when {
                lastX < metrics.header + zone -> (lastX - metrics.header - zone) / zone
                lastX > width - zone -> (lastX - (width - zone)) / zone
                else -> 0f
            }.coerceIn(-1f, 1f)
        }

        override fun run() {
            val speed = speed()
            if (dragged == null || speed == 0f) {
                running = false
                return
            }
            val now = SystemClock.uptimeMillis()
            scrollBy(speed * dp(700) * (now - before) / 1000f)
            before = now
            drag()
            postOnAnimation(this)
        }
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    // --- çizim --------------------------------------------------------------

    private val fill = Paint()
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 11f * resources.displayMetrics.density * resources.configuration.fontScale.coerceAtMost(1.3f)
        typeface = Typeface.DEFAULT
    }
    private val picture = Paint(Paint.FILTER_BITMAP_FLAG)
    private val box = RectF()
    private val target = RectF()

    /** Bundan dar klipte içerik seçilmez, düz renk çizilir: uzaktan bakılan projede yüzlerce küçük resim üretilmez. */
    private val narrow = dp(16)
    private val diamond = Path()
    private val ticks = FloatArray(4 * 512)
    private val bars = FloatArray(4 * 2048)
    private val chars = CharArray(16)
    private val labels = HashMap<Long, Label>()
    private val hiddenIcon = icon(R.drawable.ic_hidden)
    private val mutedIcon = icon(R.drawable.ic_muted)
    private val lockedIcon = icon(R.drawable.ic_locked)
    private val white = context.getColor(R.color.text)
    private val dim = context.getColor(R.color.dim)
    private val accent = context.getColor(R.color.accent)
    private val hint = resources.getString(R.string.timeline_empty)
    private val missingLabel = resources.getString(R.string.media_missing)
    private val textLabel = resources.getString(R.string.panel_text)
    private val visualLetter = resources.getString(R.string.layer_visual_letter)
    private val audioLetter = resources.getString(R.string.layer_audio_letter)

    private fun icon(id: Int): Drawable = context.getDrawable(id)!!.mutate().apply { setTint(context.getColor(R.color.dim)) }

    override fun onDraw(canvas: Canvas) {
        val visual = project.layers.count { it.kind == LayerKind.VISUAL }
        for ((row, layer) in project.layers.withIndex()) {
            val top = geometry.top(row)
            if (top > height || top + metrics.row < metrics.ruler) continue
            drawRow(canvas, layer, top)
        }
        val moving = dragged
        if (mode == Mode.MOVE && moving != null) drawGhost(canvas, moving)
        drawHeaders(canvas, visual)
        drawRuler(canvas)
        if (project.layers.isNotEmpty()) {
            drawPlayhead(canvas)
        } else {
            text.color = dim
            text.textAlign = Paint.Align.CENTER
            canvas.drawText(hint, width / 2f, (height + metrics.ruler) / 2, text)
            text.textAlign = Paint.Align.LEFT
        }
    }

    private fun drawRow(canvas: Canvas, layer: Layer, top: Float) {
        fill.color = ROW
        canvas.drawRect(metrics.header, top, width.toFloat(), top + metrics.row, fill)
        val faded = layer.hidden || (layer.kind == LayerKind.AUDIO && layer.muted)
        val clips = layer.clips
        for (i in clips.indices) {
            if (geometry.x(clips[i].end) < metrics.header) continue
            if (geometry.x(clips[i].start) > width) break
            drawClip(canvas, clips[i], top, faded || (mode == Mode.MOVE && clips[i].id == dragged?.id))
        }
        val s = selection
        if (s is Selection.OfClip) clips.firstOrNull { it.id == s.id }?.let { drawSelected(canvas, it, top) }
        for (i in clips.indices) if (geometry.showsCut(layer, i)) drawCut(canvas, clips[i], top)
    }

    private fun drawClip(canvas: Canvas, clip: Clip, top: Float, faded: Boolean) {
        val asset = clip.assetId?.let { project.assets[it] }
        val lost = asset != null && asset.id in missing
        box.set(geometry.x(clip.start), top, maxOf(geometry.x(clip.end) - dp(1), geometry.x(clip.start) + 1), top + metrics.row)
        fill.color = if (lost) LOST else when (clip.content) {
            is VideoContent -> VIDEO
            is ImageContent -> IMAGE
            is TextContent -> TEXT
            is AudioContent -> AUDIO
        }
        fill.alpha = if (faded) 110 else 255
        if (box.width() < narrow) {
            canvas.drawRect(maxOf(box.left, metrics.header), box.top, box.right, box.bottom, fill)
            return
        }
        canvas.save()
        canvas.clipRect(maxOf(box.left, metrics.header), box.top, minOf(box.right, width.toFloat()), box.bottom)
        canvas.drawRect(box, fill)
        picture.alpha = fill.alpha
        if (asset != null && !lost) {
            when (clip.content) {
                is VideoContent -> drawThumbnails(canvas, clip, asset)
                is ImageContent -> media.thumbnail(asset, 0)?.let { drawTiles(canvas, it) }
                is AudioContent -> drawWave(canvas, clip, asset)
                else -> Unit
            }
        }
        drawFades(canvas, clip)
        drawLabel(canvas, clip, asset, lost)
        canvas.restore()
    }

    /** Her karoda, karonun başladığı andaki kare. Uzaklaştırdıkça daha seyrek saniyeler kullanılır. */
    private fun drawThumbnails(canvas: Canvas, clip: Clip, asset: Asset) {
        val ratio = if (asset.height > 0) (asset.width.toFloat() / asset.height).coerceIn(0.4f, 2.5f) else 1.78f
        val tile = metrics.row * ratio
        val secondsPerPx = clip.speedPct / 100f / (geometry.pxPerFrame * fps)
        var step = 1
        while (step < tile * secondsPerPx * 0.75f) step *= 2
        val begin = clip.sourceIn / UNITS_PER_FRAME.toFloat() / fps
        var x = box.left
        // Ekranın solunda kalan karolar atlanır.
        if (x < metrics.header - tile) x += ((metrics.header - x) / tile).toInt() * tile
        var last: Bitmap? = null
        while (x < minOf(box.right, width.toFloat())) {
            val second = ((begin + (x - box.left) * secondsPerPx) / step).toInt() * step
            val bitmap = media.thumbnail(asset, second) ?: last
            if (bitmap != null) {
                target.set(x, box.top, x + tile, box.bottom)
                canvas.drawBitmap(bitmap, null, target, picture)
            }
            last = bitmap
            x += tile
        }
    }

    private fun drawTiles(canvas: Canvas, bitmap: Bitmap) {
        val tile = metrics.row * bitmap.width / bitmap.height
        var x = box.left
        if (x < metrics.header - tile) x += ((metrics.header - x) / tile).toInt() * tile
        while (x < minOf(box.right, width.toFloat())) {
            target.set(x, box.top, x + tile, box.bottom)
            canvas.drawBitmap(bitmap, null, target, picture)
            x += tile
        }
    }

    private fun drawWave(canvas: Canvas, clip: Clip, asset: Asset) {
        val wave = media.wave(asset) ?: return
        val step = maxOf(dp(2), 2)
        val volume = clip[Property.VOLUME]
        // Tepe sayısı/piksel: kaynakta saniyede 120 tepe var.
        val perPx = PeakBuilder.PER_SECOND / fps.toFloat() * clip.speedPct / 100f / geometry.pxPerFrame
        val begin = clip.sourceIn / UNITS_PER_FRAME.toFloat() * PeakBuilder.PER_SECOND / fps
        val bottom = box.bottom - dp(2)
        val room = metrics.row - dp(16)
        var x = maxOf(box.left, metrics.header)
        x -= (x - box.left) % step
        var n = 0
        while (x < minOf(box.right, width.toFloat()) && n < bars.size) {
            val at = begin + (x - box.left) * perPx
            val from = at.toInt()
            val gain = volume.at(((x - box.left) / geometry.pxPerFrame).toInt())
            val peak = (wave.max(from, maxOf((at + step * perPx).toInt(), from + 1)) / 255f * gain).coerceAtMost(1f)
            bars[n++] = x
            bars[n++] = bottom
            bars[n++] = x
            bars[n++] = bottom - maxOf(peak * room, 1f)
            x += step
        }
        line.color = WAVE
        line.strokeWidth = step * 0.6f
        canvas.drawLines(bars, 0, n, line)
    }

    private fun drawFades(canvas: Canvas, clip: Clip) {
        line.color = white
        line.strokeWidth = context.dp(1.5f)
        val fadeIn = (clip.fadeIn.length - clip.fadeIn.hidden).coerceAtLeast(0)
        val fadeOut = (clip.fadeOut.length - clip.fadeOut.hidden).coerceAtLeast(0)
        if (fadeIn > 0) canvas.drawLine(box.left, box.bottom, box.left + fadeIn * geometry.pxPerFrame, box.top, line)
        if (fadeOut > 0) canvas.drawLine(box.right - fadeOut * geometry.pxPerFrame, box.top, box.right, box.bottom, line)
    }

    private fun drawLabel(canvas: Canvas, clip: Clip, asset: Asset?, lost: Boolean) {
        if (box.width() < dp(14)) return
        val label = label(clip, asset, lost)
        val x = maxOf(box.left, metrics.header) + dp(4)
        val w = text.measureText(label)
        if (clip.content is VideoContent || clip.content is ImageContent) {
            fill.color = SHADE
            canvas.drawRect(x - dp(4), box.top, x + w + dp(4), box.top + dp(15), fill)
        }
        text.color = white
        canvas.drawText(label, x, box.top + dp(11), text)
    }

    /** Her çizimde yeniden kurmamak için saklanan yazı; klip, dosyası ya da durumu değişince geçersizdir. */
    private class Label(val clip: Clip, val asset: Asset?, val lost: Boolean, val text: String)

    private fun label(clip: Clip, asset: Asset?, lost: Boolean): String {
        val known = labels[clip.id]
        if (known != null && known.clip === clip && known.asset === asset && known.lost == lost) return known.text
        val content = clip.content
        val name = if (content is TextContent) content.text.lineSequence().firstOrNull { it.isNotBlank() } ?: textLabel
        else asset?.name.orEmpty()
        val speed = if (clip.speedPct != 100) resources.getString(R.string.percent, clip.speedPct.toString()) + "  " else ""
        val full = (if (lost) "$missingLabel: " else "") + speed + name
        labels[clip.id] = Label(clip, asset, lost, full)
        return full
    }

    private fun drawSelected(canvas: Canvas, clip: Clip, top: Float) {
        val left = geometry.x(clip.start)
        val right = geometry.x(clip.end)
        val handle = dp(10)
        canvas.save()
        canvas.clipRect(metrics.header, metrics.ruler, width.toFloat(), height.toFloat())
        line.color = white
        line.strokeWidth = context.dp(2f)
        canvas.drawRect(left, top + dp(1), right, top + metrics.row - dp(1), line)
        fill.color = white
        canvas.drawRect(left - handle, top, left, top + metrics.row, fill)
        canvas.drawRect(right, top, right + handle, top + metrics.row, fill)
        line.color = ROW
        val y0 = top + metrics.row * 0.35f
        val y1 = top + metrics.row * 0.65f
        canvas.drawLine(left - handle / 2f, y0, left - handle / 2f, y1, line)
        canvas.drawLine(right + handle / 2f, y0, right + handle / 2f, y1, line)
        for (anim in clip.props.values) for (key in anim.keys) {
            if (key.frame in 0 until clip.duration) drawDiamond(canvas, geometry.x(clip.start + key.frame), top + metrics.row - dp(7), dp(5), accent, ROW)
        }
        canvas.restore()
    }

    private fun drawCut(canvas: Canvas, clip: Clip, top: Float) {
        val x = geometry.x(clip.start)
        if (x < metrics.header - dp(12) || x > width + dp(12)) return
        val transition = clip.transitionIn
        if (transition != null) {
            fill.color = BAND
            canvas.drawRect(
                maxOf(geometry.x(clip.start - transition.framesBefore), metrics.header), top,
                geometry.x(clip.start + transition.framesAfter), top + metrics.row, fill,
            )
        }
        val chosen = (selection as? Selection.OfCut)?.clipId == clip.id
        drawDiamond(canvas, x, top + metrics.row / 2, dp(if (chosen) 11 else 9), if (transition != null) accent else ROW, white)
    }

    private fun drawDiamond(canvas: Canvas, x: Float, y: Float, radius: Int, color: Int, border: Int) {
        diamond.rewind()
        diamond.moveTo(x, y - radius)
        diamond.lineTo(x + radius, y)
        diamond.lineTo(x, y + radius)
        diamond.lineTo(x - radius, y)
        diamond.close()
        fill.color = color
        fill.isAntiAlias = true
        canvas.drawPath(diamond, fill)
        fill.isAntiAlias = false
        line.color = border
        line.strokeWidth = context.dp(1.5f)
        canvas.drawPath(diamond, line)
    }

    private fun drawGhost(canvas: Canvas, clip: Clip) {
        val d = drop
        val top = when (d) {
            is Drop.Into -> geometry.top(project.layers.indexOfFirst { it.id == d.layerId })
            is Drop.NewLayer -> geometry.top(d.index) - metrics.row / 2
        }
        val asset = clip.assetId?.let { project.assets[it] }
        val left = geometry.x(dropStart)
        fill.color = if (d is Drop.NewLayer) accent else when (clip.content) {
            is VideoContent -> VIDEO
            is ImageContent -> IMAGE
            is TextContent -> TEXT
            is AudioContent -> AUDIO
        }
        box.set(left, top, left + clip.duration * geometry.pxPerFrame, top + metrics.row)
        fill.alpha = 235
        canvas.drawRect(box, fill)
        line.color = white
        line.strokeWidth = context.dp(2f)
        canvas.drawRect(box, line)
        drawLabel(canvas, clip, asset, lost = false)
    }

    private fun drawHeaders(canvas: Canvas, visual: Int) {
        fill.color = HEADER
        canvas.drawRect(0f, metrics.ruler, metrics.header, height.toFloat(), fill)
        text.textAlign = Paint.Align.CENTER
        for ((row, layer) in project.layers.withIndex()) {
            val top = geometry.top(row)
            if (top > height || top + metrics.row < metrics.ruler) continue
            val chosen = (selection as? Selection.OfLayer)?.id == layer.id
            fill.color = if (chosen) accent else ROW
            canvas.drawRect(0f, top, metrics.header - dp(1), top + metrics.row, fill)
            text.color = if (chosen) HEADER else white
            // Numara alttan sayılır: üste katman eklenince var olanların adı değişmez.
            val isVisual = layer.kind == LayerKind.VISUAL
            chars[0] = (if (isVisual) visualLetter else audioLetter)[0]
            val length = digits(if (isVisual) visual - row else project.layers.size - row, 1)
            canvas.drawText(chars, 0, length, metrics.header / 2, top + dp(16), text)
            var x = metrics.header / 2 - (if (layer.hidden) 1 else 0) * dp(6) - (if (layer.muted) 1 else 0) * dp(6) - (if (layer.locked) 1 else 0) * dp(6)
            if (layer.hidden) x = drawState(canvas, hiddenIcon, x, top, chosen)
            if (layer.muted) x = drawState(canvas, mutedIcon, x, top, chosen)
            if (layer.locked) drawState(canvas, lockedIcon, x, top, chosen)
        }
        text.textAlign = Paint.Align.LEFT
    }

    private fun drawState(canvas: Canvas, icon: Drawable, x: Float, top: Float, chosen: Boolean): Float {
        icon.setTint(if (chosen) HEADER else dim)
        val y = (top + dp(24)).toInt()
        icon.setBounds(x.toInt(), y, x.toInt() + dp(12), y + dp(12))
        icon.draw(canvas)
        return x + dp(12)
    }

    private fun drawRuler(canvas: Canvas) {
        fill.color = HEADER
        canvas.drawRect(0f, 0f, width.toFloat(), metrics.ruler, fill)
        // Yakınken kafanın gösterdiği karenin tamamı belli olsun.
        if (geometry.pxPerFrame >= dp(6)) {
            fill.color = FRAME
            canvas.drawRect(geometry.playheadX, 0f, geometry.playheadX + geometry.pxPerFrame, metrics.ruler, fill)
        }
        val scale = RulerScale.pick(geometry.pxPerFrame, project.frameRate, context.dp(56f), context.dp(7f))
        var frame = maxOf(geometry.frameAt(metrics.header) / scale.tickEvery, 0) * scale.tickEvery
        var n = 0
        text.color = dim
        canvas.save()
        canvas.clipRect(metrics.header, 0f, width.toFloat(), metrics.ruler)
        while (n < ticks.size) {
            val x = geometry.x(frame)
            if (x > width) break
            val labeled = frame % scale.labelEvery == 0
            ticks[n++] = x
            ticks[n++] = metrics.ruler
            ticks[n++] = x
            ticks[n++] = metrics.ruler - dp(if (labeled) 7 else 4)
            if (labeled) canvas.drawText(chars, 0, rulerLabel(frame), x + dp(3), dp(12).toFloat(), text)
            frame += scale.tickEvery
        }
        line.color = dim
        line.strokeWidth = context.dp(1f)
        canvas.drawLines(ticks, 0, n, line)
        canvas.restore()
    }

    /** Tam saniyede `d:ss`, saniye içinde `12f`. */
    private fun rulerLabel(frame: Int): Int {
        val rest = frame % fps
        if (rest != 0) {
            val n = digits(rest, 0)
            chars[n] = 'f'
            return n + 1
        }
        val seconds = frame / fps
        val n = digits(seconds / 60, 0)
        chars[n] = ':'
        chars[n + 1] = '0' + seconds % 60 / 10
        chars[n + 2] = '0' + seconds % 10
        return n + 3
    }

    /** [value] sayısını [at] konumundan başlayarak [chars] dizisine yazar, yeni uzunluğu döndürür. */
    private fun digits(value: Int, at: Int): Int {
        var length = 1
        var power = 10
        while (value >= power && length < 9) {
            length++
            power *= 10
        }
        var rest = value
        for (i in at + length - 1 downTo at) {
            chars[i] = '0' + rest % 10
            rest /= 10
        }
        return at + length
    }

    private fun drawPlayhead(canvas: Canvas) {
        val x = geometry.playheadX
        line.color = white
        line.strokeWidth = context.dp(2f)
        canvas.drawLine(x, metrics.ruler - dp(6), x, height.toFloat(), line)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        fling.forceFinished(true)
    }

    private companion object {
        const val HEADER = 0xFF0F0F10.toInt()
        const val ROW = 0xFF1A1A1C.toInt()
        const val VIDEO = 0xFF2F4C6B.toInt()
        const val IMAGE = 0xFF2F5A4A.toInt()
        const val TEXT = 0xFF6B4F2B.toInt()
        const val AUDIO = 0xFF46396B.toInt()
        const val LOST = 0xFF6B2F2F.toInt()
        const val WAVE = 0xFFB3A6E0.toInt()
        const val SHADE = 0x99000000.toInt()
        const val BAND = 0x665B9DFF
        const val FRAME = 0x805B9DFF.toInt()
    }
}
