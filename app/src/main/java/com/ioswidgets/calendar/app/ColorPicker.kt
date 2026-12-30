package com.ioswidgets.calendar.app

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.ioswidgets.calendar.EventColor
import com.ioswidgets.calendar.Face
import com.ioswidgets.calendar.R

/** A form row naming the event's colour, which opens a grid of the colours on offer. */
class ColorPicker(
    private val context: Context,
    /** The colour to fall back on, or null when one of [colors] always has to be picked. */
    private val fallback: Int?,
    private val colors: List<EventColor>,
    /** Null follows the calendar. */
    private var picked: Int?,
    private val label: Int = R.string.color,
    private val onPick: (Int?) -> Unit,
) {
    private val calendarColor = fallback ?: 0
    private val dot = View(context)
    private val name: TextView = context.text("", 17f, Face.REGULAR, Ui.colors.secondary).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
    private val swatches = ArrayList<Pair<Int?, FrameLayout>>()
    val grid = Expander(context, context.column {
        setPadding(10.dp, 4.dp, 10.dp, 12.dp)
        val choices = (if (fallback == null) emptyList() else listOf(null)) + colors
        for (row in choices.chunked(PER_ROW)) addView(context.line {
            for (choice in row) addView(swatch(choice), LinearLayout.LayoutParams(0, 50.dp, 1f))
            repeat(PER_ROW - row.size) { addView(View(context), LinearLayout.LayoutParams(0, 50.dp, 1f)) }
        }, LinearLayout.LayoutParams(MATCH, WRAP))
    })

    init {
        show()
    }

    fun addTo(group: Group, toggle: (Expander) -> Unit = { it.toggle() }) {
        val value = context.line {
            addView(dot, LinearLayout.LayoutParams(20.dp, 20.dp).apply { marginEnd = 9.dp })
            addView(name)
        }
        group.opener(label, R.drawable.ic_palette, value, grid) { toggle(grid) }
    }

    /** Puts the choice back after it could not be saved. */
    fun set(color: Int?) {
        picked = color
        show()
    }

    private fun swatch(choice: EventColor?) = FrameLayout(context).apply {
        val color = choice?.color ?: calendarColor
        val mark = if (Color.luminance(color) > .55f) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        addView(View(context), FrameLayout.LayoutParams(42.dp, 42.dp, Gravity.CENTER))
        addView(View(context).apply { background = pressable(color or 0xFF000000.toInt(), 17f) }, FrameLayout.LayoutParams(34.dp, 34.dp, Gravity.CENTER))
        addView(context.icon(if (choice == null) R.drawable.ic_calendar else R.drawable.ic_check, mark), FrameLayout.LayoutParams(18.dp, 18.dp, Gravity.CENTER))
        contentDescription = choice?.name ?: context.getString(R.string.calendar_color)
        springy()
        onTap {
            if (picked != choice?.color) {
                set(choice?.color)
                onPick(choice?.color)
            }
        }
        swatches += choice?.color to this
    }

    private fun show() {
        val shown = picked ?: calendarColor
        dot.background = rounded(shown or 0xFF000000.toInt(), 6.5f)
        name.text = picked?.let { color -> colors.find { it.color == color }?.name ?: context.getString(R.string.custom) }
            ?: context.getString(R.string.calendar_color)
        for ((color, view) in swatches) {
            val chosen = color == picked
            view.isSelected = chosen
            view.getChildAt(0).background = if (!chosen) null else GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setStroke(2.dp, (color ?: calendarColor) or 0xFF000000.toInt())
            }
            if (color != null) view.getChildAt(2).visibility = if (chosen) View.VISIBLE else View.INVISIBLE
        }
    }

    private companion object {
        const val PER_ROW = 6
    }
}
