package com.ioswidgets.calendar

import android.graphics.Color
import kotlin.math.abs

enum class Theme { SYSTEM, LIGHT, DARK }

/** The colour of today, the chosen day and the main buttons. */
enum class Accent(val label: Int, light: Long, dark: Long) {
    RED(R.string.red, 0xFFFF383C, 0xFFFF4245),
    ORANGE(R.string.orange, 0xFFFF8D28, 0xFFFF9230),
    YELLOW(R.string.yellow, 0xFFF2B600, 0xFFFFD600),
    GREEN(R.string.green, 0xFF2DB24F, 0xFF30D158),
    TEAL(R.string.teal, 0xFF00B3BE, 0xFF00D2E0),
    BLUE(R.string.blue, 0xFF0088FF, 0xFF0091FF),
    INDIGO(R.string.indigo, 0xFF6155F5, 0xFF6D7CFF),
    LAVENDER(R.string.lavender, 0xFF9A6BF5, 0xFFB99AFF),
    PINK(R.string.pink, 0xFFFF2D55, 0xFFFF375F),
    BROWN(R.string.brown, 0xFFA2795B, 0xFFC19A7B),
    GREY(R.string.grey, 0xFF75757B, 0xFFA8A8B0);

    val tone = Tone(light.toInt(), dark.toInt())
}

/** A colour with a value for each appearance. */
data class Tone(val light: Int, val dark: Int)

object Palette {
    private const val LIGHT_CARD = 0xFFFFFFFF.toInt()
    private const val DARK_CARD = 0xFF1C1C1E.toInt()

    val card = Tone(LIGHT_CARD, DARK_CARD)
    val ink = tone(0xFF1D2033, 0xFFFFFFFF)
    val number = tone(0xFF000000, 0xFFFFFFFF)
    val secondary = tone(0xFF858692, 0xFF98989F)
    val weekend = tone(0xFF92929A, 0xFF8E8E95)
    val outline = tone(0xFFD4D4DA, 0xFF48484A)
    val divider = tone(0xFFD1D1D6, 0xFF3A3A3D)
    val icon = tone(0xFF7C7C84, 0xFFAEAEB4)
    val blue = tone(0xFF2F8CF0, 0xFF0A84FF)
    val onBlue = tone(0xFFFFFFFF, 0xFFFFFFFF)
    val red = tone(0xFFFF3B30, 0xFFFF453A)

    /** A wash of the event's colour behind its name. */
    fun wash(color: Int) = Tone(blend(LIGHT_CARD, color, .16f), blend(DARK_CARD, relight(color, atLeast = .2f), .2f))

    /** The event's colour made bright enough to read on a dark card, or deep enough on light. */
    fun vivid(color: Int) = Tone(relight(color, atMost = .16f), relight(color, atLeast = .4f))

    /** The star on an all-day event's badge. */
    val star = tone(0xFFFFFFFF, 0xFF1A1622)

    /** Changes how light a colour is, keeping its hue, until its luminance is within the limits. */
    private fun relight(color: Int, atLeast: Float = 0f, atMost: Float = 1f): Int {
        val r = Color.red(color) / 255f
        val g = Color.green(color) / 255f
        val b = Color.blue(color) / 255f
        val high = maxOf(r, g, b)
        val low = minOf(r, g, b)
        val spread = high - low
        var light = (high + low) / 2
        val saturation = if (spread == 0f) 0f else spread / (1 - abs(2 * light - 1))
        // The colour with this hue at full strength; each channel is 0..1.
        fun pure(channel: Float) = if (spread == 0f) 0f else (channel - low) / spread
        fun at(light: Float): Int {
            val chroma = (1 - abs(2 * light - 1)) * saturation
            fun channel(value: Float) = ((light + chroma * (pure(value) - .5f)) * 255 + .5f).toInt().coerceIn(0, 255)
            return Color.rgb(channel(r), channel(g), channel(b))
        }
        while (Color.luminance(at(light)) < atLeast && light < 1f) light += .01f
        while (Color.luminance(at(light)) > atMost && light > 0f) light -= .01f
        return at(light.coerceIn(0f, 1f))
    }

    fun event(color: Int) = Tone(opaque(color), opaque(color))

    private fun tone(light: Long, dark: Long) = Tone(light.toInt(), dark.toInt())
    private fun opaque(color: Int) = color or 0xFF000000.toInt()

    /** Black or white, whichever reads better on [color]. */
    fun on(color: Int) = if (Color.luminance(color) > .36f) Color.BLACK else Color.WHITE

    /** [amount] of 0 gives [from], 1 gives [to]. The result is opaque. */
    fun blend(from: Int, to: Int, amount: Float): Int {
        fun mix(a: Int, b: Int) = (a + (b - a) * amount + .5f).toInt()
        return Color.rgb(
            mix(Color.red(from), Color.red(to)),
            mix(Color.green(from), Color.green(to)),
            mix(Color.blue(from), Color.blue(to)),
        )
    }
}
