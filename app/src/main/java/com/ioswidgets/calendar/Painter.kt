package com.ioswidgets.calendar

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.os.Build
import android.text.Layout
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.widget.RemoteViews
import kotlin.math.ceil

enum class Face(val font: Int) {
    REGULAR(R.font.inter_regular),
    MEDIUM(R.font.inter_medium),
    SEMIBOLD(R.font.inter_semibold),
    ITALIC(R.font.inter_italic),
    DISPLAY(R.font.inter_display_regular),
    DISPLAY_BOLD(R.font.inter_display_bold),
}

/**
 * Puts tinted text and shapes into a widget's ImageViews.
 *
 * Launchers refuse custom fonts in a widget's TextViews, so text is drawn here as an alpha mask
 * and coloured by a tint. On Android 12+ the tint carries a light and a dark value, which lets the
 * launcher switch appearance on its own the moment the system does.
 */
class Painter(private val context: Context, private val theme: Theme) {
    private val pxPerDp = context.resources.displayMetrics.density
    private val systemIsDark = context.resources.configuration.uiMode and
        Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    private fun light(tone: Tone) = if (theme == Theme.DARK) tone.dark else tone.light
    private fun dark(tone: Tone) = if (theme == Theme.LIGHT) tone.light else tone.dark
    private fun current(tone: Tone) = if (systemIsDark) dark(tone) else light(tone)

    fun tint(views: RemoteViews, id: Int, tone: Tone) {
        if (Build.VERSION.SDK_INT >= 31) {
            views.setColorInt(id, "setColorFilter", light(tone), dark(tone))
        } else {
            views.setInt(id, "setColorFilter", current(tone))
        }
    }

    private fun paint(face: Face, size: Float, tracking: Float = 0f) = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = typeface(context, face)
        textSize = size * pxPerDp
        letterSpacing = tracking
    }

    fun fits(text: String, face: Face, size: Float, width: Float) = paint(face, size).measureText(text) <= width * pxPerDp

    /** The largest size from [size] down to [least] at which [text] fits, so that only long titles are cut. */
    fun fitting(text: String, face: Face, size: Float, least: Float, width: Float): Float {
        var chosen = size
        while (chosen > least && !fits(text, face, chosen, width)) chosen -= .25f
        return if (fits(text, face, chosen, width)) chosen else size
    }

    /** Draws one line of [text], ellipsized to [maxWidth] dp. Returns the width used, in dp. */
    fun text(
        views: RemoteViews, id: Int, text: CharSequence, face: Face, size: Float, tone: Tone,
        maxWidth: Float = 1000f, tracking: Float = 0f,
    ): Float {
        val paint = paint(face, size, tracking)
        val line = if (text is Spanned) text else text.toString().replace('\n', ' ')
        val limit = (maxWidth * pxPerDp).toInt().coerceAtLeast(1)
        val width = ceil(Layout.getDesiredWidth(line, paint)).toInt().coerceIn(1, limit)
        val layout = StaticLayout.Builder.obtain(line, 0, line.length, paint, width)
            .setIncludePad(false)
            .setMaxLines(1)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setEllipsizedWidth(width)
            .build()

        if (hasEmoji(line)) {
            // A tint would flatten emoji to blobs, so draw these in full colour instead.
            fun colored(color: Int) = draw(layout, Bitmap.Config.ARGB_8888, color)
            if (Build.VERSION.SDK_INT >= 31) {
                views.setIcon(
                    id, "setImageIcon",
                    Icon.createWithBitmap(colored(light(tone))), Icon.createWithBitmap(colored(dark(tone))),
                )
            } else {
                views.setImageViewBitmap(id, colored(current(tone)))
            }
        } else {
            views.setImageViewBitmap(id, draw(layout, Bitmap.Config.ALPHA_8, 0xFF000000.toInt()))
            tint(views, id, tone)
        }
        views.setContentDescription(id, line)
        return width / pxPerDp
    }

    fun pill(views: RemoteViews, id: Int, width: Float, height: Float, tone: Tone) {
        val bitmap = bitmap((width * pxPerDp).toInt(), (height * pxPerDp).toInt(), Bitmap.Config.ALPHA_8)
        val w = bitmap.width.toFloat()
        val h = bitmap.height.toFloat()
        Canvas(bitmap).drawRoundRect(0f, 0f, w, h, h / 2, h / 2, Paint(Paint.ANTI_ALIAS_FLAG))
        views.setImageViewBitmap(id, bitmap)
        tint(views, id, tone)
    }

    private fun draw(layout: StaticLayout, config: Bitmap.Config, color: Int): Bitmap {
        layout.paint.color = color
        return bitmap(layout.width, layout.height, config).also { layout.draw(Canvas(it)) }
    }

    private fun bitmap(width: Int, height: Int, config: Bitmap.Config) =
        Bitmap.createBitmap(context.resources.displayMetrics, width.coerceAtLeast(1), height.coerceAtLeast(1), config)

    private fun hasEmoji(text: CharSequence) = text.codePoints().anyMatch {
        it >= 0x1F000 && it < 0x20000 || it in 0x2600..0x27BF || it in 0x2B00..0x2BFF || it == 0xFE0F || it == 0x20E3
    }

    companion object {
        private val typefaces = java.util.concurrent.ConcurrentHashMap<Face, Typeface>()

        fun typeface(context: Context, face: Face): Typeface =
            typefaces.getOrPut(face) { context.resources.getFont(face.font) }
    }
}
