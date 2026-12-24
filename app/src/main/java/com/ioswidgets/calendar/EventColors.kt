package com.ioswidgets.calendar

import android.content.Context
import android.graphics.Color

/** A colour an event can be given. [key] is the account's own id for it, or null where any colour will do. */
data class EventColor(val key: String?, val color: Int, val name: String)

object EventColors {
    /** Google's event colours by id, in the order its own apps show them. */
    private val GOOGLE = linkedMapOf(
        "11" to R.string.tomato, "4" to R.string.flamingo, "6" to R.string.tangerine, "5" to R.string.banana,
        "2" to R.string.sage, "10" to R.string.basil, "7" to R.string.peacock, "9" to R.string.blueberry,
        "1" to R.string.lavender, "3" to R.string.grape, "8" to R.string.graphite,
    )

    /** For calendars whose account has no colours of its own. */
    private val STANDARD = listOf(
        0xFFFF3B30 to R.string.red, 0xFFFF9500 to R.string.orange, 0xFFFFCC00 to R.string.yellow,
        0xFF34C759 to R.string.green, 0xFF30B0C7 to R.string.teal, 0xFF007AFF to R.string.blue,
        0xFF5856D6 to R.string.indigo, 0xFFAF52DE to R.string.purple, 0xFFFF2D55 to R.string.pink,
        0xFFA2845E to R.string.brown, 0xFF8E8E93 to R.string.grey,
    )

    fun standard(context: Context) = STANDARD.map { (color, name) -> EventColor(null, color.toInt(), context.getString(name)) }

    /** Names and sorts the colours an account offers, given by id. */
    fun named(context: Context, accountType: String, colors: Map<String, Int>): List<EventColor> {
        val order = GOOGLE.keys.toList()
        val google = accountType == CalendarRepository.GOOGLE_ACCOUNT
        return colors.entries
            .sortedWith(compareBy({ if (google && it.key in order) order.indexOf(it.key) else order.size }, { it.key.toIntOrNull() ?: 0 }, { it.key }))
            .mapIndexed { i, (key, color) ->
                val name = GOOGLE[key].takeIf { google }
                EventColor(key, color or 0xFF000000.toInt(), name?.let(context::getString) ?: context.getString(R.string.color_number, i + 1))
            }
    }

    /** The one of [colors] that looks most like [color], for moving an event between accounts. */
    fun nearest(colors: List<EventColor>, color: Int): EventColor? = colors.minByOrNull {
        val r = Color.red(it.color) - Color.red(color)
        val g = Color.green(it.color) - Color.green(color)
        val b = Color.blue(it.color) - Color.blue(color)
        2 * r * r + 4 * g * g + 3 * b * b
    }
}
