package com.ioswidgets.calendar.app

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.text.TextPaint
import android.view.HapticFeedbackConstants
import android.view.View
import com.ioswidgets.calendar.Accent
import com.ioswidgets.calendar.Face
import com.ioswidgets.calendar.Painter
import com.ioswidgets.calendar.Palette
import com.ioswidgets.calendar.Prefs
import com.ioswidgets.calendar.Theme

val Int.dp: Int get() = (this * Ui.density + .5f).toInt()
val Float.dp: Float get() = this * Ui.density

/** Colours for one appearance. */
class Colors(val dark: Boolean, accent: Accent = Accent.RED) {
    private fun pick(light: Long, dark: Long) = (if (this.dark) dark else light).toInt()

    val background = pick(0xFFFFFFFF, 0xFF000000)
    val label = pick(0xFF000000, 0xFFFFFFFF)
    val inverse = pick(0xFFFFFFFF, 0xFF000000)
    val secondary = pick(0xFF76767C, 0xFF9A9AA1)
    val tertiary = pick(0xFFAEAEB4, 0xFF636368)
    val line = pick(0xFFD9D9DE, 0xFF38383B)
    val red = pick(0xFFFF383C, 0xFFFF4245)
    /** The accent chosen in Settings, and what is written on it. */
    val tint = if (dark) accent.tone.dark else accent.tone.light
    val onTint = Palette.on(tint)
    val blue = pick(0xFF0088FF, 0xFF0091FF)
    val green = pick(0xFF34C759, 0xFF30D158)
    val sheet = pick(0xFFF2F2F7, 0xFF16161A)
    val group = pick(0xFFFFFFFF, 0xFF242428)
    val groupEdge = pick(0x00000000, 0x14FFFFFF)
    val field = pick(0xFFEDEDF1, 0xFF38383E)
    val thumb = pick(0xFFFFFFFF, 0xFF6C6C72)
    val pressed = pick(0x14000000, 0x1FFFFFFF)

    /** Over blurred content; [glassSolid] is for phones that cannot blur. */
    val glass = pick(0xB8FAFAFC, 0x8C3A3A40)
    val glassSolid = pick(0xF2F4F4F7, 0xF2303034)
    val glassEdge = pick(0x1F000000, 0x40FFFFFF)

    fun fill(event: Int) = if (dark) Palette.blend(background, event, .62f) else Palette.blend(background, event, .24f)
    /** The quiet card behind an event in a list, and the line around it. */
    fun card(event: Int) = Palette.blend(background, event, if (dark) .2f else .13f)
    fun cardEdge(event: Int) = Palette.blend(background, event, if (dark) .36f else .26f)

    /** The square an event's icon sits on: white has to show up on it. */
    fun tile(event: Int) = Palette.blend(event, Color.BLACK, if (Color.luminance(event) > .55f) .22f else .06f)

    fun onFill(event: Int) = if (dark) Palette.blend(event, Color.WHITE, .86f) else Palette.blend(event, Color.BLACK, .58f)
    fun accent(event: Int) = if (dark) Palette.blend(event, Color.WHITE, .25f) else event or 0xFF000000.toInt()

    /** For invitations not answered yet: grey, with only a hint of the calendar's colour. */
    val pendingFill = pick(0xFFEFEFF3, 0xFF2E2E32)
    fun onPending(event: Int) = if (dark) Palette.blend(event, Color.WHITE, .45f) else Palette.blend(event, Color.BLACK, .35f)
}

object Ui {
    var density = 1f
        private set
    private var fontScale = 1f
    lateinit var colors: Colors
        private set
    private lateinit var app: Context

    fun init(context: Context) {
        app = context.applicationContext
        density = context.resources.displayMetrics.density
        fontScale = context.resources.configuration.fontScale.coerceIn(.9f, 1.3f)
        val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        colors = Colors(night == Configuration.UI_MODE_NIGHT_YES, Prefs(context).accent)
    }

    /** Text size that follows the system font size, within what the layouts can take. */
    fun sp(size: Float) = size * density * fontScale

    fun face(face: Face): Typeface = Painter.typeface(app, face)

    fun text(face: Face, size: Float, color: Int = colors.label, align: Paint.Align = Paint.Align.LEFT) =
        TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = face(face)
            textSize = size.dp
            this.color = color
            textAlign = align
        }

    fun fill(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }

    fun stroke(color: Int, width: Float) = fill(color).apply {
        style = Paint.Style.STROKE
        strokeWidth = width.dp
    }

    /** Applies the Appearance setting to an activity, whatever the system is using. */
    fun themed(base: Context): Context {
        val mode = when (Prefs(base).defaultTheme) {
            Theme.SYSTEM -> return base
            Theme.LIGHT -> Configuration.UI_MODE_NIGHT_NO
            Theme.DARK -> Configuration.UI_MODE_NIGHT_YES
        }
        val config = Configuration(base.resources.configuration)
        config.uiMode = config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv() or mode
        return base.createConfigurationContext(config)
    }
}

/** Baseline that centres capitals and digits on [y]. */
fun Paint.centered(y: Float) = y - (descentForDigits() / 2)
private fun Paint.descentForDigits() = -textSize * .727f

fun Int.alpha(alpha: Float): Int = Color.argb(
    (Color.alpha(this) * alpha.coerceIn(0f, 1f)).toInt(), Color.red(this), Color.green(this), Color.blue(this),
)

fun lerp(from: Float, to: Float, amount: Float) = from + (to - from) * amount

/** 0 at [from], 1 at [to], clamped. */
fun ramp(value: Float, from: Float, to: Float) = ((value - from) / (to - from)).coerceIn(0f, 1f)

fun View.tick() {
    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
}

fun View.thud() {
    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
}

fun View.confirm() {
    performHapticFeedback(
        if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY,
    )
}
