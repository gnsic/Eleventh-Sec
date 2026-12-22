package com.gnsic.eleventhsec.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import com.gnsic.eleventhsec.R
import java.text.NumberFormat
import java.text.ParseException
import java.util.Locale

/*
 * Arayüzün ortak parçaları. Ekranlar doğrudan Kotlin ile kurulur; düzen dosyası, stil kalıtımı ya da
 * arayüz kütüphanesi yoktur.
 */

fun Context.dp(value: Float): Float = value * resources.displayMetrics.density

fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

fun View.dp(value: Int): Int = context.dp(value)

/** En küçük dokunma hedefi, dp. */
const val TOUCH = 48

fun Context.column(build: LinearLayout.() -> Unit = {}): LinearLayout =
    LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }.apply(build)

fun Context.row(build: LinearLayout.() -> Unit = {}): LinearLayout =
    LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }.apply(build)

fun <T : View> LinearLayout.add(view: T, width: Int = WRAP_CONTENT, height: Int = WRAP_CONTENT, weight: Float = 0f): T {
    addView(view, LinearLayout.LayoutParams(width, height, weight))
    return view
}

/** Kalan yeri dolduran boşluk. */
fun LinearLayout.space() = add(View(context), 0, 1, 1f)

fun Context.label(text: CharSequence = "", size: Float = 14f, color: Int = getColor(R.color.text)): TextView =
    TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(color)
        includeFontPadding = false
    }

private fun ripple(content: Drawable?, radius: Float): Drawable {
    val mask = GradientDrawable().apply {
        setColor(Color.WHITE)
        cornerRadius = radius
    }
    return RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), content, mask)
}

private fun filled(color: ColorStateList, radius: Float) = GradientDrawable().apply {
    setColor(color)
    cornerRadius = radius
}

/** Etkin değilken soluk görünen, basılınca parlayan düz metin düğmesi. */
fun Context.textButton(text: CharSequence, onClick: () -> Unit): TextView = label(text).apply {
    gravity = Gravity.CENTER
    minHeight = dp(TOUCH)
    minWidth = dp(TOUCH)
    setPadding(dp(12), 0, dp(12), 0)
    background = ripple(null, dp(6).toFloat())
    accessibilityDelegate = ButtonRole
    setOnClickListener { onClick() }
    setTextColor(states(getColor(R.color.text)))
}

/** Ekranın asıl eylemi. */
fun Context.primaryButton(text: CharSequence, onClick: () -> Unit): TextView = textButton(text, onClick).apply {
    val inset = dp(6)
    background = android.graphics.drawable.InsetDrawable(
        ripple(filled(states(getColor(R.color.accent), getColor(R.color.raised)), dp(6).toFloat()), dp(6).toFloat()), 0, inset, 0, inset,
    )
    setPadding(dp(14), 0, dp(14), 0)
    setTextColor(states(0xFF0B1B33.toInt(), getColor(R.color.dim)))
}

fun Context.iconButton(icon: Int, description: Int, onClick: () -> Unit): ImageButton = ImageButton(this).apply {
    setImageResource(icon)
    contentDescription = getString(description)
    imageTintList = states(getColor(R.color.text))
    background = ripple(null, dp(TOUCH) / 2f)
    minimumWidth = dp(TOUCH)
    minimumHeight = dp(TOUCH)
    setOnClickListener { onClick() }
}

/** Kullanılamayan düğmede [disabled]; verilmezse rengin soluğu. */
private fun states(color: Int, disabled: Int = Color.argb(90, Color.red(color), Color.green(color), Color.blue(color))) = ColorStateList(
    arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
    intArrayOf(disabled, color),
)

/** Metin görünümlerini ekran okuyucuya düğme olarak tanıtır. */
private object ButtonRole : View.AccessibilityDelegate() {
    override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(host, info)
        info.className = android.widget.Button::class.java.name
    }
}

/** Seçeneklerden biri ya da birkaçı seçili olabilen, sığmayınca alt satıra geçen düğmeler. */
@SuppressLint("ViewConstructor")
class Chips<T>(context: Context, private val options: List<Pair<T, CharSequence>>, private val onPick: (T) -> Unit) :
    FlowLayout(context) {
    var selected: Set<T> = emptySet()
        set(value) {
            if (field == value) return
            field = value
            for ((i, option) in options.withIndex()) getChildAt(i).isSelected = option.first in value
        }

    init {
        for ((value, text) in options) addView(context.chip(text) { onPick(value) })
    }

    fun setEnabledAll(enabled: Boolean) {
        for (i in 0 until childCount) getChildAt(i).isEnabled = enabled
    }
}

private fun Context.chip(text: CharSequence, onClick: () -> Unit): TextView = textButton(text, onClick).apply {
    val radius = dp(6).toFloat()
    val on = GradientDrawable().apply {
        setColor(getColor(R.color.raised))
        setStroke(dp(2), getColor(R.color.accent))
        cornerRadius = radius
    }
    val look = android.graphics.drawable.StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_selected), on)
        addState(intArrayOf(), filled(ColorStateList.valueOf(getColor(R.color.raised)), radius))
    }
    // Görünen kutu 40 dp, dokunma alanı 48 dp.
    background = android.graphics.drawable.InsetDrawable(ripple(look, radius), dp(3), dp(4), dp(3), dp(4))
    setPadding(dp(14), 0, dp(14), 0)
}

/** Çocuklarını yan yana dizer, sığmayanı alt satıra indirir. */
open class FlowLayout(context: Context) : ViewGroup(context) {
    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val limit = MeasureSpec.getSize(widthSpec) - paddingLeft - paddingRight
        val free = MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST)
        val height = arrange(limit, measure = { it.measure(free, MeasureSpec.UNSPECIFIED) }, place = null)
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), height + paddingTop + paddingBottom)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        arrange(r - l - paddingLeft - paddingRight, measure = null) { child, x, y ->
            child.layout(paddingLeft + x, paddingTop + y, paddingLeft + x + child.measuredWidth, paddingTop + y + child.measuredHeight)
        }
    }

    private fun arrange(limit: Int, measure: ((View) -> Unit)?, place: ((View, Int, Int) -> Unit)?): Int {
        var x = 0
        var y = 0
        var line = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == View.GONE) continue
            measure?.invoke(child)
            if (x > 0 && x + child.measuredWidth > limit) {
                x = 0
                y += line
                line = 0
            }
            place?.invoke(child, x, y)
            x += child.measuredWidth
            line = maxOf(line, child.measuredHeight)
        }
        return y + line
    }
}

/** İçeriği durum çubuğu, gezinme çubuğu, çentik ve klavyenin altında bırakmaz. */
fun Activity.setPaddedContent(content: View, onKeyboard: (Boolean) -> Unit = {}) {
    val root = FrameLayout(this)
    root.addView(content, MATCH_PARENT, MATCH_PARENT)
    drawBehindBars()
    root.setOnApplyWindowInsetsListener { view, insets ->
        if (Build.VERSION.SDK_INT >= 30) {
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            onKeyboard(insets.isVisible(WindowInsets.Type.ime()))
        } else {
            padLegacy(view, insets, onKeyboard)
        }
        if (Build.VERSION.SDK_INT >= 30) WindowInsets.CONSUMED else insets
    }
    setContentView(root)
}

@Suppress("DEPRECATION")
private fun Activity.drawBehindBars() {
    if (Build.VERSION.SDK_INT >= 30) {
        window.setDecorFitsSystemWindows(false)
    } else {
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }
}

@Suppress("DEPRECATION")
private fun padLegacy(view: View, insets: WindowInsets, onKeyboard: (Boolean) -> Unit) {
    val bottom = insets.systemWindowInsetBottom
    view.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, bottom)
    // Android 10'da klavye ayrıca bildirilmez; gezinme çubuğu hiçbir zaman bu kadar yüksek olmaz.
    onKeyboard(bottom > view.dp(100))
}

/** Tek satırlık giriş penceresi. [parse] null dönerse pencere açık kalır ve [error] gösterilir. */
@SuppressLint("SetTextI18n")
fun <T : Any> Context.askValue(
    title: CharSequence,
    initial: String,
    error: CharSequence,
    inputType: Int,
    parse: (String) -> T?,
    onDone: (T) -> Unit,
) {
    val input = EditText(this).apply {
        setText(initial)
        this.inputType = inputType
        setSelectAllOnFocus(true)
        imeOptions = EditorInfo.IME_ACTION_DONE
        isSingleLine = true
    }
    val frame = FrameLayout(this).apply {
        setPadding(dp(20), dp(8), dp(20), 0)
        addView(input, MATCH_PARENT, WRAP_CONTENT)
    }
    val dialog = AlertDialog.Builder(this).setTitle(title).setView(frame)
        .setPositiveButton(android.R.string.ok, null)
        .setNegativeButton(android.R.string.cancel, null)
        .create()
    fun submit() {
        val value = parse(input.text.toString().trim())
        if (value == null) {
            input.error = error
        } else {
            dialog.dismiss()
            onDone(value)
        }
    }
    input.setOnEditorActionListener { _, action, _ ->
        if (action == EditorInfo.IME_ACTION_DONE) submit()
        action == EditorInfo.IME_ACTION_DONE
    }
    dialog.setOnShowListener { dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { submit() } }
    dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
    dialog.show()
    input.requestFocus()
}

fun Context.askNumber(title: CharSequence, initial: Float, range: ClosedFloatingPointRange<Float>, onDone: (Float) -> Unit) {
    val error = getString(R.string.number_range, formatNumber(range.start), formatNumber(range.endInclusive))
    val type = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
    askValue(title, formatNumber(initial), error, type, { parseNumber(it)?.takeIf { n -> n in range } }, onDone)
}

/** En çok bir ondalık; sayısal klavye yerel ondalık işareti vermeyebildiği için nokta kullanılır. */
fun formatNumber(value: Float): String {
    val rounded = Math.round(value * 10) / 10f
    return if (rounded == Math.rint(rounded.toDouble()).toFloat()) rounded.toInt().toString() else rounded.toString()
}

fun parseNumber(text: String): Float? = text.replace(',', '.').toFloatOrNull() ?: try {
    NumberFormat.getInstance(Locale.getDefault()).parse(text)?.toFloat()
} catch (_: ParseException) {
    null
}

fun Context.confirm(message: CharSequence, action: Int, onConfirm: () -> Unit) {
    AlertDialog.Builder(this).setMessage(message)
        .setPositiveButton(action) { _, _ -> onConfirm() }
        .setNegativeButton(android.R.string.cancel, null)
        .show()
}

fun Context.divider(): View = View(this).apply { background = ColorDrawable(getColor(R.color.line)) }

/**
 * Geri tuşu. [enabled] iken [onBack] çağrılır, değilken sistem ekranı kapatır; Android 13 ve
 * sonrasında geri hareketinin canlandırması da böylece doğru kalır.
 */
class BackHandler(private val activity: Activity, private val onBack: () -> Unit) {
    private val callback = if (Build.VERSION.SDK_INT >= 33) android.window.OnBackInvokedCallback { onBack() } else null

    var enabled = false
        set(value) {
            if (field == value) return
            field = value
            if (Build.VERSION.SDK_INT < 33 || callback == null) return
            val dispatcher = activity.onBackInvokedDispatcher
            if (value) dispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
            else dispatcher.unregisterOnBackInvokedCallback(callback)
        }

    /** Eski sürümlerde Activity.onBackPressed içinden çağrılır; geri tuşu kullanıldıysa true. */
    fun handle(): Boolean {
        val used = enabled
        if (used) onBack()
        return used
    }
}
