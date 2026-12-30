package com.ioswidgets.calendar.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.format.DateFormat
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.ioswidgets.calendar.Face
import com.ioswidgets.calendar.Palette
import com.ioswidgets.calendar.R
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import kotlin.math.floor
import kotlin.math.roundToInt

/** A month to pick a day from, swiped sideways. */
@SuppressLint("ViewConstructor")
class DayPicker(context: Context, private var picked: LocalDate, private val weekStart: DayOfWeek, private val onPick: (LocalDate) -> Unit) :
    View(context), Drag.Listener {
    private val locale = resources.configuration.locales[0]
    private val base = monthIndex(picked)
    private val page = Spring(epsilon = .001f, response = .36f) { invalidate() }
    private val pop = Spring(1f, response = .28f, damping = .65f) { invalidate() }
    private val drag = Drag(context, this)
    private val name = Ui.text(Face.SEMIBOLD, 17f)
    private val letter = Ui.text(Face.SEMIBOLD, 11f, Ui.colors.tertiary, Paint.Align.CENTER)
    private val number = Ui.text(Face.REGULAR, 18f, align = Paint.Align.CENTER)
    private val fill = Ui.fill(0)
    private val arrow = Ui.stroke(Ui.colors.tint, 2.2f).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val head = 40f.dp
    private val letters = 24f.dp
    private val row = 42f.dp
    private val format = DateTimeFormatter.ofPattern("LLLL yyyy", locale)
    private val nodes = VirtualNodes(this) {
        val shown = base + page.target.roundToInt()
        val first = monthStart(shown)
        val full = DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale)
        val column = width / 7f
        listOf(
            VirtualNodes.Node(RectF(width - 96f.dp, 0f, width - 48f.dp, head), resources.getString(R.string.previous_month)) { turn(-1) },
            VirtualNodes.Node(RectF(width - 48f.dp, 0f, width.toFloat(), head), resources.getString(R.string.next_month)) { turn(1) },
        ) + (0 until first.lengthOfMonth()).map {
            val day = first.plusDays(it.toLong())
            val cell = columnOf(first, weekStart) + it
            val x = cell % 7 * column
            val y = head + letters + cell / 7 * row
            VirtualNodes.Node(RectF(x, y, x + column, y + row), full.format(day), day == picked) { pick(day) }
        }
    }

    override fun getAccessibilityNodeProvider() = nodes

    fun set(day: LocalDate) {
        picked = day
        page.snapTo((monthIndex(day) - base).toFloat())
    }

    private fun turn(by: Int) {
        tick()
        page.animateTo(page.target + by)
    }

    private fun pick(day: LocalDate) {
        if (day == picked) return
        picked = day
        tick()
        pop.snapTo(.6f)
        pop.animateTo(1f)
        onPick(day)
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) =
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), (head + letters + row * 6 + 6f.dp).toInt())

    override fun onDraw(canvas: Canvas) {
        val at = page.value
        val left = floor(at).toInt()
        canvas.drawText(format.format(monthStart(base + at.roundToInt())), 14f.dp, name.centered(head / 2), name)
        for ((x, way) in listOf(width - 72f.dp to -1, width - 24f.dp to 1)) {
            val w = 4f.dp * way
            canvas.drawLine(x - w, head / 2 - 7f.dp, x + w, head / 2, arrow)
            canvas.drawLine(x + w, head / 2, x - w, head / 2 + 7f.dp, arrow)
        }
        val column = width / 7f
        for (c in 0..6) {
            val day = weekStart.plus(c.toLong()).getDisplayName(TextStyle.SHORT_STANDALONE, locale).uppercase(locale)
            canvas.drawText(day, (c + .5f) * column, letter.centered(head + letters / 2), letter)
        }
        canvas.save()
        canvas.clipRect(0f, head + letters, width.toFloat(), height.toFloat())
        for (p in left..left + 1) drawMonth(canvas, monthStart(base + p), (p - at) * width, column)
        canvas.restore()
    }

    private fun drawMonth(canvas: Canvas, first: LocalDate, x: Float, column: Float) {
        if (x >= width || x <= -width) return
        val today = LocalDate.now()
        val lead = columnOf(first, weekStart)
        for (i in 0 until first.lengthOfMonth()) {
            val day = first.plusDays(i.toLong())
            val cx = x + ((lead + i) % 7 + .5f) * column
            val cy = head + letters + ((lead + i) / 7 + .5f) * row
            val chosen = day == picked
            if (chosen) {
                fill.color = if (day == today) Ui.colors.tint else Palette.blend(Ui.colors.group, Ui.colors.tint, .22f)
                canvas.drawCircle(cx, cy, 20f.dp * pop.value, fill)
            }
            number.color = if (chosen && day == today) Ui.colors.onTint else if (chosen || day == today) Ui.colors.tint else Ui.colors.label
            number.typeface = Ui.face(if (chosen) Face.SEMIBOLD else Face.REGULAR)
            canvas.drawText("${i + 1}", cx, number.centered(cy), number)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent) = drag.onTouch(event)

    override fun canDrag(horizontal: Boolean): Boolean {
        if (horizontal) parent.requestDisallowInterceptTouchEvent(true)
        return horizontal
    }

    override fun onDrag(dx: Float, dy: Float, horizontal: Boolean) = page.snapTo(page.value - dx / width)

    override fun onRelease(vx: Float, vy: Float, horizontal: Boolean) {
        val from = page.value.roundToInt()
        val reach = (page.value - project(vx) / width).roundToInt().coerceIn(from - 1, from + 1)
        page.animateTo(reach.toFloat(), -vx / width)
    }

    override fun onTap(x: Float, y: Float) {
        if (y < head) {
            if (x > width - 48f.dp) turn(1) else if (x > width - 100f.dp) turn(-1)
            return
        }
        val first = monthStart(base + page.target.roundToInt())
        val cell = floor((y - head - letters) / row).toInt() * 7 + (x / (width / 7f)).toInt().coerceIn(0, 6)
        val day = cell - columnOf(first, weekStart)
        if (y > head + letters && day in 0 until first.lengthOfMonth()) pick(first.plusDays(day.toLong()))
    }
}

/** Hour, minute and AM/PM drums, in five-minute steps unless the time already falls between them. */
@SuppressLint("ViewConstructor")
class TimePicker(context: Context, start: LocalTime, private val onPick: (LocalTime) -> Unit) : FrameLayout(context) {
    private var hour = start.hour
    private var minute = start.minute
    private val step = if (start.minute % 5 == 0) 5 else 1

    init {
        addView(View(context).apply { background = rounded(Ui.colors.field, 17f) }, LayoutParams(MATCH, 34.dp, android.view.Gravity.CENTER).apply { setMargins(12.dp, 0, 12.dp, 0) })
        val wheels = context.line { gravity = android.view.Gravity.CENTER }
        val is24 = DateFormat.is24HourFormat(context)
        fun add(items: List<String>, at: Int, loops: Boolean, pick: (Int) -> Unit) = wheels.addView(
            Wheel(context, items, at, loops) {
                pick(it)
                onPick(LocalTime.of(hour, minute))
            },
            LinearLayout.LayoutParams(72.dp, MATCH),
        )
        if (is24) {
            add(List(24) { "%02d".format(it) }, hour, true) { hour = it }
        } else {
            add(List(12) { if (it == 0) "12" else "$it" }, hour % 12, true) { hour = hour / 12 * 12 + it }
        }
        add(List(60 / step) { "%02d".format(it * step) }, minute / step, true) { minute = it * step }
        if (!is24) {
            val names = java.text.DateFormatSymbols.getInstance(resources.configuration.locales[0]).amPmStrings
            add(names.toList(), hour / 12, false) { hour = hour % 12 + it * 12 }
        }
        addView(wheels, LayoutParams(MATCH, 178.dp))
    }
}

