package com.ioswidgets.calendar.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import com.ioswidgets.calendar.Cover
import com.ioswidgets.calendar.Face
import com.ioswidgets.calendar.Kind
import com.ioswidgets.calendar.Looks
import com.ioswidgets.calendar.Palette

object Covers {
    /** Loads the picture for [cover], about [width] pixels wide. Null when there is none to load. Slow. */
    fun load(context: Context, cover: Cover, width: Int): Bitmap? {
        fun sample(read: (BitmapFactory.Options) -> Bitmap?): Bitmap? {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true; inScaled = false }
            read(options)
            options.inSampleSize = Integer.highestOneBit(maxOf(1, options.outWidth / maxOf(1, width)))
            options.inJustDecodeBounds = false
            return read(options)
        }
        return when (cover) {
            is Cover.Picture -> sample { BitmapFactory.decodeResource(context.resources, cover.scene.picture, it) }
            is Cover.Photo -> sample { BitmapFactory.decodeFile(Looks(context).file(cover).path, it) }
            else -> null
        }
    }
}

/** A cover made from the event's colour: soft lights, and its icon large on the right. */
class TintedCover(context: Context, color: Int, kind: Kind) : Drawable() {
    private val deep = Palette.blend(color, 0xFF0B0B1E.toInt(), .68f)
    private val mid = Palette.blend(color, 0xFF141430.toInt(), .22f)
    private val pale = Palette.blend(color, Color.WHITE, .45f)
    private val icon = context.getDrawable(kind.icon)!!.mutate()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun draw(canvas: Canvas) {
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        canvas.save()
        canvas.clipRect(bounds)
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        fill.shader = LinearGradient(0f, 0f, w, h, deep, mid, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, fill)
        fill.shader = RadialGradient(w * .77f, h * .45f, h * .85f, pale.alpha(.55f), pale.alpha(0f), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, fill)
        fill.shader = null
        for ((x, y, r) in LIGHTS) {
            fill.color = pale.alpha(.10f + r * .5f)
            canvas.drawCircle(x * w, y * h, r * h, fill)
        }
        stamp(canvas, w * .47f, h * .92f, h * .5f, -14f, .10f)
        stamp(canvas, w * .97f, h * .12f, h * .42f, 16f, .12f)
        stamp(canvas, w * .77f, h * .47f, h * .56f, 0f, .96f)
        canvas.restore()
    }

    private fun stamp(canvas: Canvas, x: Float, y: Float, size: Float, turn: Float, alpha: Float) {
        canvas.save()
        canvas.rotate(turn, x, y)
        val half = (size / 2).toInt()
        if (alpha > .5f) {
            icon.setTint(deep)
            icon.alpha = 70
            icon.setBounds((x - half + size * .03f).toInt(), (y - half + size * .06f).toInt(), (x + half + size * .03f).toInt(), (y + half + size * .06f).toInt())
            icon.draw(canvas)
        }
        icon.setTint(Color.WHITE)
        icon.alpha = (alpha * 255).toInt()
        icon.setBounds(x.toInt() - half, y.toInt() - half, x.toInt() + half, y.toInt() + half)
        icon.draw(canvas)
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(filter: ColorFilter?) = Unit

    @Deprecated("Still abstract in the framework")
    override fun getOpacity() = PixelFormat.OPAQUE

    private companion object {
        val LIGHTS = listOf(
            Triple(.08f, .22f, .13f), Triple(.22f, .74f, .07f), Triple(.34f, .16f, .05f), Triple(.46f, .5f, .09f),
            Triple(.58f, .14f, .07f), Triple(.62f, .86f, .12f), Triple(.93f, .8f, .16f), Triple(.14f, .52f, .035f),
        )
    }
}

/** The picture at the top of an event, with its title written over it. */
@SuppressLint("ViewConstructor")
class CoverView(context: Context, private val store: EventStore) : FrameLayout(context) {
    private val picture = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val shade = View(context).apply {
        background = GradientDrawable(GradientDrawable.Orientation.BL_TR, intArrayOf(0xA6000000.toInt(), 0x33000000, 0)) // Keeps the title readable.
    }
    private val title = context.text("", 31f, Face.DISPLAY_BOLD, Color.WHITE).apply {
        maxLines = 3
        ellipsize = android.text.TextUtils.TruncateAt.END
        setShadowLayer(6f.dp, 0f, 1f.dp, 0x66000000)
    }
    private var wanted: Cover? = null

    init {
        background = rounded(Ui.colors.group, 24f)
        clipToOutline = true
        addView(picture, LayoutParams(MATCH, MATCH))
        addView(shade, LayoutParams(MATCH, MATCH))
        addView(title, LayoutParams(MATCH, WRAP, Gravity.BOTTOM).apply {
            topMargin = 16.dp
            bottomMargin = 18.dp
            marginStart = 20.dp // Not setMargins: the end is changed later, which would clear a plain left margin.
        })
    }

    fun show(cover: Cover, kind: Kind, color: Int, text: String) {
        title.text = text
        title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Ui.sp(if (text.length > 44) 21f else if (text.length > 26) 25f else 31f))
        if (cover == Cover.Tinted) {
            wanted = cover
            picture.setImageDrawable(TintedCover(context, color, kind))
        } else if (cover != wanted) {
            wanted = cover
            val app = context.applicationContext
            store.fetch({ Covers.load(app, cover, 900) }) {
                if (wanted != cover) return@fetch
                val found = it.getOrNull()
                if (found == null) return@fetch picture.setImageDrawable(TintedCover(context, color, kind))
                val first = picture.drawable == null
                picture.setImageDrawable(BitmapDrawable(resources, found))
                if (first) {
                    picture.alpha = 0f
                    picture.animate().alpha(1f).setDuration(180).start()
                }
            }
        }
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val width = MeasureSpec.getSize(widthSpec)
        // The title keeps to the left, clear of what the picture is of.
        (title.layoutParams as LayoutParams).marginEnd = (width * .36f).toInt()
        val height = minOf(width * 14 / 27, 260.dp)
        super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
    }
}
