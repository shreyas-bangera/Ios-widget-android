package com.ioswidgets.calendar

import android.graphics.Color

enum class Theme { SYSTEM, LIGHT, DARK }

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

    /** Pale wash of the event's colour, as on iOS event blocks. */
    fun chip(color: Int) = Tone(blend(LIGHT_CARD, color, .11f), blend(DARK_CARD, color, .28f))
    fun chipTitle(color: Int) = Tone(blend(color, Color.BLACK, .62f), blend(color, Color.WHITE, .72f))
    fun chipTime(color: Int) = Tone(blend(color, Color.BLACK, .42f), blend(color, Color.WHITE, .52f))
    fun event(color: Int) = Tone(opaque(color), opaque(color))

    private fun tone(light: Long, dark: Long) = Tone(light.toInt(), dark.toInt())
    private fun opaque(color: Int) = color or 0xFF000000.toInt()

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
