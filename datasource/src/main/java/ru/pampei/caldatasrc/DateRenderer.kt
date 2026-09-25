package ru.pampei.caldatasrc

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface

/**
 * Renders the date ("чт 26.09") into a transparent bitmap using the bundled
 * Baskerville typeface, so the watch face date matches the dial numbers
 * (the WFF runtime can only resolve system font names, and the watch has no
 * Baskerville). Size is 2x of the 190x42 design slot.
 */
object DateRenderer {

    const val W = 380
    const val H = 84

    private const val TEXT_COLOR = 0xFF9CA3AD.toInt()
    private const val FONT_SIZE = 50f

    @Volatile
    private var cachedTypeface: Typeface? = null

    fun render(context: Context, text: String): Bitmap {
        val typeface = cachedTypeface
            ?: Typeface.createFromAsset(context.assets, "baskerville.ttf").also { cachedTypeface = it }
        val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_COLOR
            this.typeface = typeface
            textSize = FONT_SIZE
            textAlign = Paint.Align.CENTER
        }
        val fm = paint.fontMetrics
        val baseline = (H - (fm.ascent + fm.descent)) / 2f
        canvas.drawText(text, W / 2f, baseline, paint)
        return bmp
    }
}
