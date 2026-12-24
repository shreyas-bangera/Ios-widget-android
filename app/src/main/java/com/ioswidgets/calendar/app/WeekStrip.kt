package com.ioswidgets.calendar.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import com.ioswidgets.calendar.Face
import com.ioswidgets.calendar.Palette
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor

/** The week above the day view. Its circle follows the finger as days are swiped below. */
@SuppressLint("ViewConstructor")
class WeekStrip(context: Context, private val weekStart: DayOfWeek) : View(context), Drag.Listener {
    /** The chosen day, and whether it came from flicking to another week rather than from a tap. */
    var onPick: (LocalDate, Boolean) -> Unit = { _, _ -> }

    private val locale: Locale = resources.configuration.locales[0]
    private var base = weekOf(LocalDate.now(), weekStart)
    private var today = LocalDate.now()

    /** Days after [base]; fractional while moving between two. */
    private val cursor = Spring(epsilon = .002f, response = .34f, damping = .88f) { invalidate() }
    private val slide = Spring(epsilon = .5f, response = .36f) { invalidate() }
    private val drag = Drag(context, this)

    private val letter = Ui.text(Face.SEMIBOLD, 11f, align = Paint.Align.CENTER)
    private val number = Ui.text(Face.MEDIUM, MonthView.NUMBER_SIZE, align = Paint.Align.CENTER)
    private val fill = Ui.fill(0)
    private val line = Ui.stroke(Ui.colors.line, .6f)
    private val letters = Array(7) { weekStart.plus(it.toLong()).getDisplayName(TextStyle.NARROW_STANDALONE, locale) }
    private val digits = Array(32) { String.format(locale, "%d", it) }

    private val nodes = VirtualNodes(this) {
        val week = base.plusDays(floor(cursor.target / 7).toLong() * 7)
        val format = DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale)
        List(7) { c ->
            val day = week.plusDays(c.toLong())
            val column = width / 7f
            VirtualNodes.Node(RectF(c * column, 0f, (c + 1) * column, height.toFloat()), format.format(day), day == picked()) { onPick(day, false) }
        }
    }

    override fun getAccessibilityNodeProvider() = nodes

    private fun picked(): LocalDate = base.plusDays(Math.round(cursor.target).toLong())

    /** Follows a swipe: [fraction] of the way from [day] to the next. */
    fun follow(day: LocalDate, fraction: Float) {
        rebase(day)
        cursor.snapTo(day.toEpochDay() - base.toEpochDay() + fraction)
    }

    fun moveTo(day: LocalDate, animate: Boolean) {
        val far = abs(day.toEpochDay() - base.toEpochDay() - cursor.value) > 13
        rebase(day)
        val to = (day.toEpochDay() - base.toEpochDay()).toFloat()
        if (animate && !far) cursor.animateTo(to) else cursor.snapTo(to)
    }

    private fun rebase(day: LocalDate) {
        if (abs(day.toEpochDay() - base.toEpochDay()) < 200) return
        val at = cursor.value
        val next = weekOf(day, weekStart)
        cursor.snapTo(at + (base.toEpochDay() - next.toEpochDay()))
        base = next
    }

    fun refreshToday() {
        today = LocalDate.now()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Ui.colors.background)
        val column = width / 7f
        val at = cursor.value
        val week = floor(at / 7).toInt()
        val inWeek = at - week * 7
        // Between the last day of one week and the first of the next, the strip itself turns the page.
        val turn = ramp(inWeek, 6f, 7f)
        val scroll = (week + turn) * width - slide.value

        val circle = if (inWeek <= 6) {
            week * width + (inWeek + .5f) * column
        } else {
            lerp(week * width + 6.5f * column, (week + 1) * width + .5f * column, turn)
        }
        val left = base.plusDays(floor(at).toLong())
        val right = left.plusDays(1)
        val between = at - floor(at)
        fun tone(day: LocalDate) = if (day == today) Ui.colors.red else Ui.colors.label
        fill.color = Palette.blend(tone(left), tone(right), between)
        val y = MonthView.STRIP_NUMBER
        canvas.drawCircle(circle - scroll, y, MonthView.CIRCLE, fill)

        val first = floor(scroll / width).toInt()
        for (page in first..first + 1) {
            for (c in 0..6) {
                val x = page * width + (c + .5f) * column - scroll
                if (x < -column || x > width + column) continue
                val offset = page * 7 + c
                val day = base.plusDays(offset.toLong())
                val plain = when {
                    day == today -> Ui.colors.red
                    day.dayOfWeek >= DayOfWeek.SATURDAY -> Ui.colors.secondary
                    else -> Ui.colors.label
                }
                val covered = 1 - ramp(abs(circle - scroll - x), 6f.dp, 22f.dp)
                number.color = Palette.blend(plain, if (day == today) 0xFFFFFFFF.toInt() else Ui.colors.inverse, covered)
                canvas.drawText(digits[day.dayOfMonth], x, number.centered(y), number)
            }
        }
        for (c in 0..6) {
            letter.color = if (weekStart.plus(c.toLong()) >= DayOfWeek.SATURDAY) Ui.colors.secondary else Ui.colors.label
            canvas.drawText(letters[c], (c + .5f) * column, letter.centered(MonthView.LETTERS / 2), letter)
        }
        canvas.drawLine(0f, height - .5f, width.toFloat(), height - .5f, line)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent) = drag.onTouch(event)

    override fun canDrag(horizontal: Boolean) = horizontal
    override fun onDrag(dx: Float, dy: Float, horizontal: Boolean) = slide.snapTo(slide.value + dx)

    override fun onRelease(vx: Float, vy: Float, horizontal: Boolean) {
        val reach = slide.value + project(vx)
        val pages = if (reach > width / 2f) -1 else if (reach < -width / 2f) 1 else 0
        slide.animateTo(-pages * width.toFloat(), vx) {
            if (pages == 0) return@animateTo
            val day = picked().plusDays(pages * 7L)
            moveTo(day, false)
            slide.snapTo(0f)
            onPick(day, true)
        }
    }

    override fun onTap(x: Float, y: Float) {
        val week = base.plusDays(floor(cursor.target / 7).toLong() * 7)
        tick()
        onPick(week.plusDays((x / (width / 7f)).toLong().coerceIn(0, 6)), false)
    }
}
