package com.gnsic.eleventhsec.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import com.gnsic.eleventhsec.R
import com.gnsic.eleventhsec.core.io.ProjectStore
import com.gnsic.eleventhsec.core.model.Project
import com.gnsic.eleventhsec.core.time.FrameRate
import com.gnsic.eleventhsec.export.ExportCodec
import com.gnsic.eleventhsec.export.ExportSettings

/** Ad, çözünürlük ve kare hızı sorar. Oluşan proje boştur; katmanları kullanıcı ekler. */
class NewProjectDialog(private val activity: Activity, private val name: String, private val onCreate: (Project) -> Unit) {
    private data class Resolution(val width: Int, val height: Int)

    private val nameInput = EditText(activity).apply {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        hint = name
        isSingleLine = true
    }
    private val sizes = Chips<Resolution?>(
        activity,
        PRESETS.map { it to "${it.width}×${it.height}" } + listOf(null to activity.getString(R.string.custom_size)),
    ) { pickSize(it) }
    private val rates = Chips(activity, FrameRate.entries.map { it to it.fps.toString() }) { pickRate(it) }
    private val widthInput = sizeInput(R.string.width)
    private val heightInput = sizeInput(R.string.height)
    private val custom = activity.row {
        add(widthInput, 0, WRAP_CONTENT, 1f)
        add(activity.label("×").apply { setPadding(dp(8), 0, dp(8), 0) })
        add(heightInput, 0, WRAP_CONTENT, 1f)
        visibility = View.GONE
    }
    private val warning = activity.label(size = 13f, color = activity.getColor(R.color.danger)).apply { setPadding(0, dp(8), 0, 0) }
    private var rate = FrameRate.FPS_30
    private lateinit var dialog: AlertDialog

    fun show() {
        val content = activity.column {
            setPadding(dp(20), dp(8), dp(20), dp(8))
            add(nameInput, MATCH_PARENT)
            section(R.string.resolution)
            add(sizes, MATCH_PARENT)
            add(custom, MATCH_PARENT)
            section(R.string.frame_rate)
            add(rates, MATCH_PARENT)
            add(warning, MATCH_PARENT)
        }
        dialog = AlertDialog.Builder(activity).setTitle(R.string.new_project)
            .setView(ScrollView(activity).apply { addView(content) })
            .setPositiveButton(R.string.create) { _, _ -> create() }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.show()
        pickSize(PRESETS.first())
        pickRate(rate)
    }

    private fun LinearLayout.section(title: Int) {
        add(context.label(context.getString(title), size = 12f, color = context.getColor(R.color.dim)).apply { setPadding(0, dp(12), 0, dp(4)) })
    }

    private fun sizeInput(description: Int) = EditText(activity).apply {
        inputType = InputType.TYPE_CLASS_NUMBER
        gravity = Gravity.CENTER
        hint = activity.getString(description)
        contentDescription = hint
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (::dialog.isInitialized) check()
            }
        })
    }

    @SuppressLint("SetTextI18n") // Kutunun içeriği cümle değil, geri okunacak sayı.
    private fun pickSize(size: Resolution?) {
        sizes.selected = setOf(size)
        custom.visibility = if (size == null) View.VISIBLE else View.GONE
        if (size == null) {
            widthInput.requestFocus()
        } else {
            // Özel boyuta geçilirse seçili hazır boyuttan başlanır.
            widthInput.setText(size.width.toString())
            heightInput.setText(size.height.toString())
        }
        check()
    }

    private fun pickRate(rate: FrameRate) {
        this.rate = rate
        rates.selected = setOf(rate)
    }

    /** Kodlayıcılar tek sayılı boyut kabul etmez; sınırlar içindeki çift sayılar geçerlidir. */
    private fun resolution(): Resolution? {
        val w = widthInput.text.toString().toIntOrNull() ?: return null
        val h = heightInput.text.toString().toIntOrNull() ?: return null
        return Resolution(w, h).takeIf { w in LIMITS && h in LIMITS && w % 2 == 0 && h % 2 == 0 }
    }

    private fun check() {
        val size = resolution()
        warning.text = when {
            size == null -> activity.getString(R.string.size_error, LIMITS.first, LIMITS.last)
            ExportCodec.entries.none { ExportSettings.isSupported(it, size.width, size.height) } -> activity.getString(R.string.size_unsupported)
            else -> ""
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = size != null
    }

    private fun create() {
        val size = resolution() ?: return
        val title = nameInput.text.toString().trim().ifEmpty { name }
        onCreate(Project(id = ProjectStore.newId(), name = title, width = size.width, height = size.height, frameRate = rate))
    }

    private companion object {
        val PRESETS = listOf(
            Resolution(1920, 1080), Resolution(1080, 1920), Resolution(3840, 2160),
            Resolution(2160, 3840), Resolution(1080, 1080), Resolution(1280, 720),
        )
        val LIMITS = 64..4096
    }
}
