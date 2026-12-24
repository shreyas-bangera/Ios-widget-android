package com.ioswidgets.calendar.app

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.Shader

/** Diagonal stripes over events that are tentative or not answered yet. */
class Hatch {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var tint = 0

    init {
        val size = 8.dp.coerceAtLeast(4)
        val tile = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val line = Ui.stroke(0xFFFFFFFF.toInt(), 2.4f)
        val canvas = Canvas(tile)
        for (shift in -1..1) canvas.drawLine(-size + shift * size + 0f, size * 2f, size + shift * size + size.toFloat(), -size.toFloat(), line)
        paint.shader = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }

    fun draw(canvas: Canvas, rect: RectF, radius: Float, color: Int, alpha: Float) {
        if (tint != color) {
            tint = color
            paint.colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
        }
        paint.alpha = (alpha.coerceIn(0f, 1f) * 46).toInt()
        canvas.drawRoundRect(rect, radius, radius, paint)
    }
}
