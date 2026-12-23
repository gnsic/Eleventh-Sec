package com.gnsic.eleventhsec.ui.editor

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.gnsic.eleventhsec.R
import com.gnsic.eleventhsec.core.edit.Selection
import com.gnsic.eleventhsec.core.edit.setEasing
import com.gnsic.eleventhsec.core.edit.setFade
import com.gnsic.eleventhsec.core.edit.setProperty
import com.gnsic.eleventhsec.core.edit.setSpeed
import com.gnsic.eleventhsec.core.edit.setText
import com.gnsic.eleventhsec.core.edit.setTransition
import com.gnsic.eleventhsec.core.edit.toggleKeyframe
import com.gnsic.eleventhsec.core.model.AssetKind
import com.gnsic.eleventhsec.core.model.Clip
import com.gnsic.eleventhsec.core.model.Easing
import com.gnsic.eleventhsec.core.model.LayerKind
import com.gnsic.eleventhsec.core.model.MAX_SPEED_PCT
import com.gnsic.eleventhsec.core.model.MIN_SPEED_PCT
import com.gnsic.eleventhsec.core.model.Project
import com.gnsic.eleventhsec.core.model.Property
import com.gnsic.eleventhsec.core.model.TextAlign
import com.gnsic.eleventhsec.core.model.TextContent
import com.gnsic.eleventhsec.core.model.TextFont
import com.gnsic.eleventhsec.core.model.TextStyle
import com.gnsic.eleventhsec.core.model.TransitionGroup
import com.gnsic.eleventhsec.core.model.TransitionType
import com.gnsic.eleventhsec.core.model.VideoContent
import com.gnsic.eleventhsec.core.model.assetId
import com.gnsic.eleventhsec.core.ui.SliderScale
import com.gnsic.eleventhsec.core.ui.nextKey
import com.gnsic.eleventhsec.core.ui.previousKey
import com.gnsic.eleventhsec.ui.Chips
import com.gnsic.eleventhsec.ui.FlowLayout
import com.gnsic.eleventhsec.ui.TOUCH
import com.gnsic.eleventhsec.ui.add
import com.gnsic.eleventhsec.ui.askNumber
import com.gnsic.eleventhsec.ui.askValue
import com.gnsic.eleventhsec.ui.dp
import com.gnsic.eleventhsec.ui.formatNumber
import com.gnsic.eleventhsec.ui.iconButton
import com.gnsic.eleventhsec.ui.label
import com.gnsic.eleventhsec.ui.row
import com.gnsic.eleventhsec.ui.textButton
import kotlin.math.roundToInt

/** Seçimin bir grup özelliğini düzenleyen bölüm. */
enum class PanelKind(val title: Int) {
    TEXT(R.string.panel_text),
    TRANSFORM(R.string.panel_transform),
    SPEED(R.string.panel_speed),
    VOLUME(R.string.panel_volume),
    FADE(R.string.panel_fade),
    TRANSITION(R.string.panel_transition);

    fun appliesTo(project: Project, selection: Selection): Boolean {
        if (selection is Selection.OfCut) return this == TRANSITION
        val clip = (selection as? Selection.OfClip)?.let { project.findClip(it.id) } ?: return false
        return when (this) {
            TEXT -> clip.content is TextContent
            TRANSFORM -> clip.content.layerKind == LayerKind.VISUAL
            SPEED -> clip.content.timed
            VOLUME -> clip.hasSound(project)
            FADE -> true
            TRANSITION -> false
        }
    }

    fun create(context: Context, editor: Editor): Panel = when (this) {
        TEXT -> TextPanel(context, editor)
        TRANSFORM -> TransformPanel(context, editor)
        SPEED -> SpeedPanel(context, editor)
        VOLUME -> VolumePanel(context, editor)
        FADE -> FadePanel(context, editor)
        TRANSITION -> TransitionPanel(context, editor)
    }
}

fun Clip.hasSound(project: Project): Boolean =
    content.layerKind == LayerKind.AUDIO || (content is VideoContent && project.assets[assetId]?.hasAudio == true)

@SuppressLint("ViewConstructor")
abstract class Panel(context: Context, protected val editor: Editor) : LinearLayout(context) {
    init {
        orientation = VERTICAL
        setPadding(dp(12), 0, dp(4), dp(8))
    }

    /** Proje, seçim ya da kafa değişti. */
    abstract fun refresh()

    /** Sürgü oynarken [change] canlı uygulanır; bırakınca tek geri alma adımı olur. */
    protected fun apply(done: Boolean, change: (Project) -> Project) {
        editor.session.drag(this, change)
        if (!done) return
        editor.session.finishDrag()
        // Oynarken ya da değer değişmediyse panel kendiliğinden yenilenmez; sürgü parmağın bıraktığı yerde kalırdı.
        refresh()
    }

    protected fun string(id: Int, vararg args: Any): String = context.getString(id, *args)
}

/** Ad, sürgü, dokununca yazılabilen değer ve isteğe bağlı anahtar kare düğmesi. */
@SuppressLint("ViewConstructor")
class SliderRow(
    context: Context,
    title: Int,
    private var scale: SliderScale,
    /** Yazarak girilebilecek en geniş aralık. */
    private val limits: ClosedFloatingPointRange<Float>,
    private val format: (Float) -> String,
    private val onKey: (() -> Unit)? = null,
    private val onChange: (value: Float, done: Boolean) -> Unit,
) : LinearLayout(context) {
    private var value = Float.NaN
    private var held = false
    private val slider = SeekBar(context)
    private val number = context.textButton("") { context.askNumber(context.getString(title), value, limits) { onChange(it, true) } }
    private val key: ImageButton? = onKey?.let { context.iconButton(R.drawable.ic_key, R.string.keyframe, it) }

    init {
        gravity = Gravity.CENTER_VERTICAL
        add(context.label(context.getString(title)).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }, dp(84))
        slider.max = STEPS
        slider.contentDescription = context.getString(title)
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                // Klavye ya da erişilebilirlik ile değişince tutma olayı gelmez.
                if (fromUser) onChange(scale.value(progress / STEPS.toFloat()), !held)
            }

            override fun onStartTrackingTouch(bar: SeekBar) {
                held = true
            }

            override fun onStopTrackingTouch(bar: SeekBar) {
                held = false
                onChange(scale.value(bar.progress / STEPS.toFloat()), true)
            }
        })
        add(slider, 0, dp(TOUCH), 1f)
        number.gravity = Gravity.CENTER_VERTICAL or Gravity.END
        number.setPadding(0, 0, dp(8), 0)
        add(number, dp(76))
        key?.let { add(it, dp(44), dp(TOUCH)) }
    }

    fun show(value: Float, scale: SliderScale = this.scale) {
        if (value != this.value) number.text = format(value)
        this.value = value
        this.scale = scale
        // Parmak sürgüdeyken yuvarlanan ya da sınırlanan değer sürgüyü geri itmesin; bırakılınca gerçek yerine gelir.
        if (!held) slider.progress = (scale.position(value) * STEPS).roundToInt()
    }

    /** [state]: null = anahtar kare yok, false = var ama bu karede değil, true = bu karede. */
    fun showKey(state: Boolean?) {
        val key = key ?: return
        key.setImageResource(if (state == true) R.drawable.ic_key_set else R.drawable.ic_key)
        val color = context.getColor(if (state == null) R.color.dim else R.color.accent)
        key.imageTintList = ColorStateList.valueOf(color)
        key.isSelected = state == true
    }

    private companion object {
        const val STEPS = 1000
    }
}

/** Anahtar karelenebilen özelliklerin ortak davranışı. */
@SuppressLint("ViewConstructor")
abstract class KeyedPanel(context: Context, editor: Editor, private val properties: List<Property>) : Panel(context, editor) {
    private class Bound(val row: SliderRow, val factor: Float)

    private val rows = LinkedHashMap<Property, Bound>()
    private val previous = context.textButton(string(R.string.previous_key)) { jump { clip, at -> clip.previousKey(properties, at) } }
    private val next = context.textButton(string(R.string.next_key)) { jump { clip, at -> clip.nextKey(properties, at) } }
    private val easing = Chips(
        context,
        listOf(
            Easing.LINEAR to string(R.string.easing_linear),
            Easing.EASE to string(R.string.easing_ease),
            Easing.HOLD to string(R.string.easing_hold),
        ),
    ) { choice ->
        val clip = editor.clip
        if (clip != null) editor.session.edit { p -> properties.fold(p) { q, property -> q.setEasing(clip.id, property, editor.frame, choice) } }
    }
    private val keys = FlowLayout(context).apply {
        addView(previous)
        addView(next)
        addView(easing)
    }

    /** Ekrandaki değer = model değeri × [factor]. */
    protected fun property(property: Property, title: Int, scale: SliderScale, factor: Float, format: (Float) -> String) {
        val row = SliderRow(
            context, title, scale, property.min * factor..property.max * factor, format,
            onKey = {
                editor.pause()
                editor.clip?.let { clip -> editor.session.edit { it.toggleKeyframe(clip.id, property, editor.frame) } }
            },
        ) { value, done ->
            val clip = editor.clip ?: return@SliderRow
            // Oynarken yazılan değer her karede yeni anahtar kare açardı.
            if (clip[property].keys.isNotEmpty()) editor.pause()
            val at = editor.frame
            apply(done) { it.setProperty(clip.id, property, value / factor, at) }
        }
        rows[property] = Bound(row, factor)
        add(row, MATCH_PARENT)
    }

    protected fun addKeyTools() = add(keys, MATCH_PARENT)

    override fun refresh() {
        val clip = editor.clip ?: return
        val local = (editor.frame - clip.start).coerceIn(0, clip.duration - 1)
        for ((property, bound) in rows) {
            val curve = clip[property]
            bound.row.show(((curve.at(local) * bound.factor) * 10).roundToInt() / 10f)
            bound.row.showKey(if (curve.keys.isEmpty()) null else curve.keyAt(local) != null)
        }
        val here = properties.mapNotNull { clip[it].keyAt(local) }
        keys.visibility = if (properties.any { clip[it].keys.isNotEmpty() }) View.VISIBLE else View.GONE
        previous.isEnabled = clip.previousKey(properties, editor.frame) != null
        next.isEnabled = clip.nextKey(properties, editor.frame) != null
        easing.setEnabledAll(here.isNotEmpty())
        easing.selected = here.map { it.easing }.toSet()
    }

    private fun jump(find: (Clip, Int) -> Int?) {
        editor.clip?.let { find(it, editor.frame) }?.let(editor::seek)
    }
}

@SuppressLint("ViewConstructor")
private class TransformPanel(context: Context, editor: Editor) : KeyedPanel(context, editor, SHOWN) {
    init {
        val project = editor.project
        val percent: (Float) -> String = { string(R.string.percent, formatNumber(it)) }
        val plain: (Float) -> String = ::formatNumber
        property(Property.X, R.string.position_x, SliderScale(-project.width.toFloat(), project.width.toFloat(), detent = 0f), 1f, plain)
        property(Property.Y, R.string.position_y, SliderScale(-project.height.toFloat(), project.height.toFloat(), detent = 0f), 1f, plain)
        property(Property.SCALE, R.string.scale, SliderScale(10f, 1000f, logarithmic = true, detent = 100f), 100f, percent)
        property(Property.ROTATION, R.string.rotation, SliderScale(-180f, 180f, detent = 0f), 1f) { plain(it) + "°" }
        property(Property.OPACITY, R.string.opacity, SliderScale(0f, 100f), 100f, percent)
        addKeyTools()
        add(FlowLayout(context).apply {
            addView(context.textButton(string(R.string.fill_frame)) { place(fill = true) })
            addView(context.textButton(string(R.string.reset_transform)) { place(fill = false) })
        }, MATCH_PARENT)
        refresh()
    }

    /** Ortalar, düzeltir ve ölçeği ya %100 yapar ya da kareyi boşluksuz dolduracak kadar büyütür. */
    private fun place(fill: Boolean) {
        val clip = editor.clip ?: return
        val project = editor.project
        val asset = clip.assetId?.let { project.assets[it] }
        var scale = 1f
        if (fill && asset != null && asset.width > 0 && asset.height > 0) {
            val wider = (asset.width.toFloat() / asset.height) / (project.width.toFloat() / project.height)
            scale = maxOf(wider, 1 / wider)
        }
        val at = editor.frame
        editor.session.edit {
            it.setProperty(clip.id, Property.X, 0f, at).setProperty(clip.id, Property.Y, 0f, at)
                .setProperty(clip.id, Property.ROTATION, 0f, at).setProperty(clip.id, Property.SCALE, scale, at)
        }
    }

    private companion object {
        val SHOWN = listOf(Property.X, Property.Y, Property.SCALE, Property.ROTATION, Property.OPACITY)
    }
}

@SuppressLint("ViewConstructor")
private class VolumePanel(context: Context, editor: Editor) : KeyedPanel(context, editor, listOf(Property.VOLUME)) {
    init {
        property(Property.VOLUME, R.string.volume, SliderScale(0f, 200f, detent = 100f), 100f) {
            string(R.string.percent, formatNumber(it))
        }
        addKeyTools()
        refresh()
    }
}

@SuppressLint("ViewConstructor")
private class SpeedPanel(context: Context, editor: Editor) : Panel(context, editor) {
    private val slider = SliderRow(
        context, R.string.speed,
        SliderScale(MIN_SPEED_PCT.toFloat(), MAX_SPEED_PCT.toFloat(), logarithmic = true, detent = 100f),
        MIN_SPEED_PCT.toFloat()..MAX_SPEED_PCT.toFloat(), { percent(it.roundToInt()) },
    ) { value, done -> set(value.roundToInt(), done) }
    private val presets = Chips(context, listOf(25, 50, 75, 100, 125, 150, 200, 300, 400).map { it to percent(it) }) { set(it, true) }
    private val length = context.label(color = context.getColor(R.color.dim)).apply { setPadding(0, dp(8), 0, dp(8)) }

    init {
        add(slider, MATCH_PARENT)
        add(presets, MATCH_PARENT)
        add(length, MATCH_PARENT)
        refresh()
    }

    private fun percent(value: Int) = string(R.string.percent, value.toString())

    private fun set(speed: Int, done: Boolean) {
        val clip = editor.clip ?: return
        apply(done) { it.setSpeed(clip.id, speed) }
    }

    override fun refresh() {
        val clip = editor.clip ?: return
        slider.show(clip.speedPct.toFloat())
        presets.selected = setOf(clip.speedPct)
        length.text = string(R.string.clip_length, editor.project.frameRate.timecode(clip.duration))
    }
}

@SuppressLint("ViewConstructor")
private class FadePanel(context: Context, editor: Editor) : Panel(context, editor) {
    private val fps = editor.project.frameRate.fps
    private val fadeIn = fade(R.string.fade_in) { frames -> frames to null }
    private val fadeOut = fade(R.string.fade_out) { frames -> null to frames }

    init {
        add(fadeIn, MATCH_PARENT)
        add(fadeOut, MATCH_PARENT)
        refresh()
    }

    private fun fade(title: Int, lengths: (Int) -> Pair<Int?, Int?>) =
        SliderRow(context, title, SliderScale(0f, 1f), 0f..MAX_SECONDS * fps.toFloat(), { frames(context, it.roundToInt()) }) { value, done ->
            val clip = editor.clip ?: return@SliderRow
            val (start, end) = lengths(value.roundToInt())
            apply(done) { it.setFade(clip.id, start, end) }
        }

    override fun refresh() {
        val clip = editor.clip ?: return
        val scale = SliderScale(0f, minOf(clip.duration, SLIDER_SECONDS * fps).toFloat())
        fadeIn.show(clip.fadeIn.visible.toFloat(), scale)
        fadeOut.show(clip.fadeOut.visible.toFloat(), scale)
    }

    private companion object {
        const val SLIDER_SECONDS = 5
        const val MAX_SECONDS = 600
    }
}

private fun frames(context: Context, count: Int): String = context.resources.getQuantityString(R.plurals.frames, count, count)

@SuppressLint("ViewConstructor")
private class TransitionPanel(context: Context, editor: Editor) : Panel(context, editor) {
    private val fps = editor.project.frameRate.fps

    /** Henüz geçiş yokken ayarlanan süre; seçilecek ilk geçişte kullanılır. */
    private var wanted = fps / 2
    private val length = SliderRow(
        context, R.string.duration, SliderScale(1f, 2f * fps), 1f..10f * fps, { frames(context, it.roundToInt()) },
    ) { value, done ->
        wanted = value.roundToInt()
        val clip = clip() ?: return@SliderRow
        val type = clip.transitionIn?.type ?: return@SliderRow refresh()
        apply(done) { it.setTransition(clip.id, type, wanted) }
        if (done) play()
    }
    private val remove = context.textButton(string(R.string.transition_none)) {
        clip()?.let { clip -> editor.session.edit { it.setTransition(clip.id, null, 0) } }
    }
    private val groups = TransitionGroup.entries.map { group ->
        Chips(context, TransitionType.entries.filter { it.group == group }.map { it to string(it.title) }, ::pick)
    }

    init {
        add(length, MATCH_PARENT)
        for ((group, chips) in TransitionGroup.entries.zip(groups)) {
            add(context.row {
                add(context.label(string(group.title), size = 12f, color = context.getColor(R.color.dim)), dp(72))
                add(chips, 0, WRAP_CONTENT, 1f)
            }, MATCH_PARENT)
        }
        add(remove)
        refresh()
    }

    private fun clip(): Clip? = (editor.session.selection as? Selection.OfCut)?.let { editor.project.findClip(it.clipId) }

    private fun pick(type: TransitionType) {
        val clip = clip() ?: return
        val duration = clip.transitionIn?.duration ?: wanted
        editor.session.edit { it.setTransition(clip.id, type, duration) }
        play()
    }

    /** Seçilen geçiş hemen bir kez oynar; kafa kesmeye döner. */
    private fun play() {
        val clip = clip() ?: return
        val transition = clip.transitionIn ?: return
        val pad = fps / 3
        editor.playOnce(
            from = maxOf(clip.start - transition.framesBefore - pad, 0),
            to = clip.start + transition.framesAfter + pad,
            back = clip.start,
        )
    }

    override fun refresh() {
        val transition = clip()?.transitionIn
        length.show((transition?.duration ?: wanted).toFloat())
        remove.isEnabled = transition != null
        for (chips in groups) chips.selected = setOfNotNull(transition?.type)
    }
}

@SuppressLint("ViewConstructor")
class TextPanel(context: Context, editor: Editor) : Panel(context, editor) {
    private var showing = false

    private val input = EditText(context).apply {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        maxLines = 4
        hint = string(R.string.text_hint)
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable) {
                if (showing) return
                val clip = editor.clip ?: return
                val text = s.toString()
                // Art arda yazılanlar tek geri alma adımıdır.
                editor.session.drag(this) { p -> (p.findClip(clip.id)?.content as? TextContent)?.let { p.setText(clip.id, it.copy(text = text)) } ?: p }
            }
        })
        setOnFocusChangeListener { _, focused -> if (!focused) editor.session.finishDrag() }
    }
    private val fonts = Chips(context, FONTS.map { (font, title) -> font to string(title) }) { font -> restyle { it.copy(font = font) } }
    private val looks = Chips(context, listOf(true to string(R.string.bold), false to string(R.string.italic))) { bold ->
        restyle { if (bold) it.copy(bold = !it.bold) else it.copy(italic = !it.italic) }
    }
    private val aligns = Chips(context, ALIGNS.map { (align, title) -> align to string(title) }) { align -> restyle { it.copy(align = align) } }
    private val size = SliderRow(context, R.string.text_size, SliderScale(10f, 400f, logarithmic = true), 5f..1000f, ::formatNumber) { value, done ->
        restyle(done) { it.copy(size = value.roundToInt()) }
    }
    private val color = Swatches(context, R.string.text_color, null) { color -> restyle { it.copy(color = color) } }
    private val outline = SliderRow(context, R.string.outline, SliderScale(0f, 20f), 0f..40f, { string(R.string.percent, formatNumber(it)) }) { value, done ->
        restyle(done) { it.copy(outline = value.roundToInt()) }
    }
    private val outlineColor = Swatches(context, R.string.outline_color, null) { color -> restyle { it.copy(outlineColor = color) } }
    private val background = Swatches(context, R.string.text_background, R.string.none) { color ->
        restyle { style -> style.copy(background = if (color == 0) 0 else withAlpha(color, alphaOf(style.background).takeIf { it > 0 } ?: 100)) }
    }
    private val backgroundOpacity = SliderRow(
        context, R.string.background_opacity, SliderScale(5f, 100f), 5f..100f, { string(R.string.percent, formatNumber(it)) },
    ) { value, done -> restyle(done) { it.copy(background = withAlpha(it.background, value.roundToInt())) } }

    init {
        add(input, MATCH_PARENT)
        add(size, MATCH_PARENT)
        add(color, MATCH_PARENT)
        add(fonts, MATCH_PARENT)
        add(FlowLayout(context).apply {
            addView(looks)
            addView(aligns)
        }, MATCH_PARENT)
        add(outline, MATCH_PARENT)
        add(outlineColor, MATCH_PARENT)
        add(background, MATCH_PARENT)
        add(backgroundOpacity, MATCH_PARENT)
        refresh()
    }

    /** Yeni eklenen metinde klavye hemen açılır ve örnek metin seçili gelir. */
    fun startTyping() {
        input.requestFocus()
        input.selectAll()
        input.post { context.getSystemService(InputMethodManager::class.java).showSoftInput(input, 0) }
    }

    private fun restyle(done: Boolean = true, change: (TextStyle) -> TextStyle) {
        val clip = editor.clip ?: return
        apply(done) { p -> (p.findClip(clip.id)?.content as? TextContent)?.let { p.setText(clip.id, it.copy(style = change(it.style))) } ?: p }
    }

    override fun refresh() {
        val content = editor.clip?.content as? TextContent ?: return
        if (input.text.toString() != content.text) {
            showing = true
            input.setText(content.text)
            input.setSelection(input.length())
            showing = false
        }
        val style = content.style
        fonts.selected = setOf(style.font)
        looks.selected = setOfNotNull(true.takeIf { style.bold }, false.takeIf { style.italic })
        aligns.selected = setOf(style.align)
        size.show(style.size.toFloat())
        color.show(style.color)
        outline.show(style.outline.toFloat())
        outlineColor.show(style.outlineColor)
        outlineColor.visibility = if (style.outline > 0) View.VISIBLE else View.GONE
        background.show(style.background)
        backgroundOpacity.visibility = if (style.background != 0) View.VISIBLE else View.GONE
        if (style.background != 0) backgroundOpacity.show(alphaOf(style.background).toFloat())
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        editor.session.finishDrag()
    }

    private companion object {
        val FONTS = listOf(
            TextFont.SANS to R.string.font_sans, TextFont.SERIF to R.string.font_serif,
            TextFont.MONO to R.string.font_mono, TextFont.CONDENSED to R.string.font_condensed,
        )
        val ALIGNS = listOf(
            TextAlign.LEFT to R.string.align_left, TextAlign.CENTER to R.string.align_center, TextAlign.RIGHT to R.string.align_right,
        )

        /** Yüzde olarak opaklık. */
        fun alphaOf(color: Int) = ((color ushr 24) * 100 + 127) / 255
        fun withAlpha(color: Int, percent: Int) = (color and 0xFFFFFF) or ((percent * 255 + 50) / 100 shl 24)
    }
}

/** Hazır renkler ve onaltılık kodla özel renk. [none] verilirse renksiz (0) seçeneği de olur. */
@SuppressLint("ViewConstructor")
private class Swatches(context: Context, private val title: Int, none: Int?, private val onPick: (Int) -> Unit) : LinearLayout(context) {
    private val flow = FlowLayout(context)
    private val buttons = LinkedHashMap<Int, View>()
    private val custom: TextView
    private var shown = 0

    init {
        gravity = Gravity.CENTER_VERTICAL
        add(context.label(context.getString(title)).apply { maxLines = 2 }, dp(84))
        add(flow, 0, WRAP_CONTENT, 1f)
        if (none != null) flow.addView(context.textButton(context.getString(none)) { onPick(0) }.also { buttons[0] = it })
        for (color in COLORS) flow.addView(Swatch(color).also { buttons[color] = it })
        custom = context.textButton(context.getString(R.string.custom_color)) {
            context.askValue(
                context.getString(title), hex(shown), context.getString(R.string.color_error), InputType.TYPE_CLASS_TEXT, ::parse, onPick,
            )
        }
        flow.addView(custom)
        show(-1)
    }

    fun show(color: Int) {
        shown = color
        val plain = if (color == 0) 0 else color or OPAQUE
        for ((value, view) in buttons) {
            view.isSelected = value == plain
            if (value != 0) view.background = InsetDrawable(swatch(value, value == plain), dp(4), dp(8), dp(4), dp(8))
        }
        val known = plain in buttons
        custom.text = if (known || color == 0) context.getString(R.string.custom_color) else hex(color)
    }

    private inner class Swatch(color: Int) : View(context) {
        init {
            contentDescription = hex(color)
            isFocusable = true
            setOnClickListener { onPick(color) }
        }

        override fun onMeasure(widthSpec: Int, heightSpec: Int) = setMeasuredDimension(dp(40), dp(TOUCH))
    }

    private fun swatch(color: Int, chosen: Boolean) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = context.dp(4f)
        setStroke(dp(if (chosen) 3 else 1), context.getColor(if (chosen) R.color.accent else R.color.line))
    }

    private fun hex(color: Int) = "#%06X".format(color and 0xFFFFFF)

    private fun parse(text: String): Int? =
        text.removePrefix("#").takeIf { it.length == 6 }?.toIntOrNull(16)?.let { it or OPAQUE }

    private companion object {
        const val OPAQUE = 0xFF000000.toInt()
        val COLORS = listOf(
            0xFFFFFFFF, 0xFF000000, 0xFF8E8E93, 0xFFE53935, 0xFFFB8C00, 0xFFFDD835,
            0xFF43A047, 0xFF00ACC1, 0xFF1E88E5, 0xFF8E24AA, 0xFFEC407A,
        ).map { it.toInt() }
    }
}

val TransitionGroup.title: Int
    get() = when (this) {
        TransitionGroup.BASIC -> R.string.group_basic
        TransitionGroup.SLIDE -> R.string.group_slide
        TransitionGroup.PUSH -> R.string.group_push
        TransitionGroup.WIPE -> R.string.group_wipe
        TransitionGroup.SHAPE -> R.string.group_shape
        TransitionGroup.MOTION -> R.string.group_motion
        TransitionGroup.EFFECT -> R.string.group_effect
    }

val TransitionType.title: Int
    get() = when (this) {
        TransitionType.CROSSFADE -> R.string.transition_crossfade
        TransitionType.FADE_BLACK -> R.string.transition_fade_black
        TransitionType.FADE_WHITE -> R.string.transition_fade_white
        TransitionType.SLIDE_LEFT, TransitionType.PUSH_LEFT, TransitionType.WIPE_LEFT -> R.string.direction_left
        TransitionType.SLIDE_RIGHT, TransitionType.PUSH_RIGHT, TransitionType.WIPE_RIGHT -> R.string.direction_right
        TransitionType.SLIDE_UP, TransitionType.PUSH_UP, TransitionType.WIPE_UP -> R.string.direction_up
        TransitionType.SLIDE_DOWN, TransitionType.PUSH_DOWN, TransitionType.WIPE_DOWN -> R.string.direction_down
        TransitionType.WIPE_DIAGONAL -> R.string.direction_diagonal
        TransitionType.CIRCLE_OPEN -> R.string.transition_circle_open
        TransitionType.CIRCLE_CLOSE -> R.string.transition_circle_close
        TransitionType.CLOCK -> R.string.transition_clock
        TransitionType.BLINDS -> R.string.transition_blinds
        TransitionType.DOORS -> R.string.transition_doors
        TransitionType.CHECKER -> R.string.transition_checker
        TransitionType.ZOOM_IN -> R.string.transition_zoom_in
        TransitionType.ZOOM_OUT -> R.string.transition_zoom_out
        TransitionType.SPIN -> R.string.transition_spin
        TransitionType.WHIP_LEFT -> R.string.transition_whip_left
        TransitionType.WHIP_RIGHT -> R.string.transition_whip_right
        TransitionType.BLUR -> R.string.transition_blur
        TransitionType.PIXELATE -> R.string.transition_pixelate
        TransitionType.GLITCH -> R.string.transition_glitch
        TransitionType.FLASH -> R.string.transition_flash
        TransitionType.RIPPLE -> R.string.transition_ripple
    }
