package com.gnsic.eleventhsec.gl

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.gnsic.eleventhsec.core.model.TextAlign
import com.gnsic.eleventhsec.core.model.TextContent
import com.gnsic.eleventhsec.core.model.TextFont
import com.gnsic.eleventhsec.core.model.TextStyle
import kotlin.math.ceil

/**
 * Proje pikseli cinsinden dizilmiş metin. Satırlar çıktı çözünürlüğüne bağlı değildir; önizleme ve
 * dışa aktarma aynı dizgiyi farklı ölçekte çizer.
 */
class TextBlock(content: TextContent, canvasWidth: Int, canvasHeight: Int) {
    private val style = content.style
    private val size = maxOf(style.size * canvasHeight / 1000f, 1f)
    private val outline = size * style.outline / 100f
    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG)
    private val layout: StaticLayout
    private val left: Float

    /** Yazının çevresindeki pay: dış çizgi, arka plan ve taşan harf uçları sığsın. */
    private val padX = size * BACKGROUND_PAD_X + outline
    private val padY = size * BACKGROUND_PAD_Y + outline

    val width: Float
    val height: Float

    init {
        paint.textSize = size
        paint.strokeJoin = Paint.Join.ROUND
        paint.setTypeface(style)
        val longest = canvasWidth * MAX_WIDTH
        val natural = StaticLayout.getDesiredWidth(content.text, paint)
        layout = StaticLayout.Builder
            .obtain(content.text, 0, content.text.length, paint, ceil(natural).coerceIn(1f, longest).toInt())
            .setAlignment(
                when (style.align) {
                    TextAlign.LEFT -> Layout.Alignment.ALIGN_NORMAL
                    TextAlign.CENTER -> Layout.Alignment.ALIGN_CENTER
                    TextAlign.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
                },
            )
            .setIncludePad(false)
            .build()
        val lines = 0 until layout.lineCount
        left = lines.minOf(layout::getLineLeft)
        width = lines.maxOf(layout::getLineRight) - left + padX * 2
        height = layout.height + padY * 2
    }

    private fun draw(canvas: Canvas) {
        if (style.background != 0) canvas.drawColor(style.background)
        canvas.translate(padX - left, padY)
        if (outline > 0) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = outline * 2
            paint.color = style.outlineColor
            layout.draw(canvas)
        }
        paint.style = Paint.Style.FILL
        paint.color = style.color
        layout.draw(canvas)
    }

    fun bitmap(scale: Float): Bitmap {
        val w = ceil(width * scale).toInt().coerceIn(1, MAX_BITMAP)
        val h = ceil(height * scale).toInt().coerceIn(1, MAX_BITMAP)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.scale(w / width, h / height)
        draw(canvas)
        return bitmap
    }

    companion object {
        /** Satır, kare genişliğinin bu oranını aşınca alta geçer. */
        private const val MAX_WIDTH = 0.92f
        private const val BACKGROUND_PAD_X = 0.3f
        private const val BACKGROUND_PAD_Y = 0.15f
        private const val MAX_BITMAP = 4096

        fun typeface(style: TextStyle): Typeface = Typeface.create(
            when (style.font) {
                TextFont.SANS -> "sans-serif"
                TextFont.SERIF -> "serif"
                TextFont.MONO -> "monospace"
                TextFont.CONDENSED -> "sans-serif-condensed"
            },
            when {
                style.bold && style.italic -> Typeface.BOLD_ITALIC
                style.bold -> Typeface.BOLD
                style.italic -> Typeface.ITALIC
                else -> Typeface.NORMAL
            },
        )

        /** Yazı tipinde kalın ya da italik kesim yoksa taklit eder. */
        private fun TextPaint.setTypeface(style: TextStyle) {
            val face = typeface(style)
            typeface = face
            isFakeBoldText = style.bold && !face.isBold
            textSkewX = if (style.italic && !face.isItalic) -0.25f else 0f
        }
    }
}
