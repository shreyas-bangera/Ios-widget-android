package com.ioswidgets.calendar.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import com.ioswidgets.calendar.Face
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.floor
import kotlin.math.roundToInt

/** Twelve small months to a page, one page per year, scrolling without end. */
@SuppressLint("ViewConstructor")
class YearView(context: Context, private val weekStart: DayOfWeek) : View(context), Drag.Listener {
    private var insetTop = 0
    private var insetBottom = 0
    var onMonth: (Int) -> Unit = {}

    private val today: LocalDate get() = LocalDate.now()
    private val base = today.year
    private val drag = Drag(context, this)

    /** Position in years after [base]. */
    private val scroll = Spring(epsilon = .0004f, response = .45f) { invalidate() }

    private val title = Ui.text(Face.DISPLAY_BOLD, 28f, align = Paint.Align.CENTER)
    private val name = Ui.text(Face.SEMIBOLD, 17f)
    private val digit = Ui.text(Face.MEDIUM, 9.5f, align = Paint.Align.CENTER)
    private val dot = Ui.fill(Ui.colors.tint)
    private val locale: Locale = resources.configuration.locales[0]
    private val names = Array(12) { java.time.Month.of(it + 1).getDisplayName(TextStyle.SHORT_STANDALONE, locale) }
    private val digits = Array(32) { String.format(locale, "%d", it) }
    private val nodes = VirtualNodes(this) { visibleMonths().map { (index, box) -> VirtualNodes.Node(box, label(index)) { onMonth(index) } } }
    private val box = RectF()

    private val margin = 18f.dp
    private val gap = 16f.dp
    private val titleHeight = 56f.dp
    private val top get() = insetTop + 58f.dp
    private val rowHeight get() = maxOf((height - top - titleHeight - insetBottom - 74f.dp) / 4, 126f.dp)
    private val pageHeight get() = titleHeight + rowHeight * 4 + 20f.dp

    override fun getAccessibilityNodeProvider() = nodes

    /** Keeps what scrolls under the status bar from mixing with the clock. */
    private val fade = Paint()
    private val fadeHeight = 34f.dp

    fun insets(top: Int, bottom: Int) {
        insetTop = top
        insetBottom = bottom
        val solid = Ui.colors.background
        fade.shader = LinearGradient(
            0f, 0f, 0f, top + fadeHeight, intArrayOf(solid, solid.alpha(.86f), solid.alpha(0f)),
            floatArrayOf(0f, top / (top + fadeHeight), 1f), Shader.TileMode.CLAMP,
        )
        invalidate()
    }

    fun show(month: Int) = scroll.snapTo((Math.floorDiv(month, 12) - base).toFloat())

    fun animateToToday() = scroll.animateTo(0f)

    /** Where [month] is on screen: the area its day grid takes up. */
    fun gridOf(month: Int): RectF = RectF().also { cell(month, it) }.apply { top += 26f.dp }

    private fun cell(month: Int, out: RectF) {
        val year = Math.floorDiv(month, 12) - base
        val index = Math.floorMod(month, 12)
        val width = (width - 2 * margin - 2 * gap) / 3
        val x = margin + index % 3 * (width + gap)
        val y = top + (year - scroll.value) * pageHeight + titleHeight + index / 3 * rowHeight
        out.set(x, y, x + width, y + rowHeight)
    }

    private fun visibleMonths(): List<Pair<Int, RectF>> {
        val first = (base + floor(scroll.value).toInt()) * 12
        return (first until first + 24).map { month -> month to RectF().also { cell(month, it) } }
            .filter { it.second.bottom > top && it.second.top < height }
    }

    private fun label(month: Int) = monthStart(month).let { "${it.month.getDisplayName(TextStyle.FULL_STANDALONE, locale)} ${it.year}" }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Ui.colors.background)
        val now = today
        val first = floor(scroll.value - top / pageHeight).toInt()
        var page = first
        while (true) {
            val y = top + (page - scroll.value) * pageHeight
            if (y > height) break
            if (y + pageHeight > 0) drawYear(canvas, base + page, y, now)
            page++
        }
        canvas.drawRect(0f, 0f, width.toFloat(), insetTop + fadeHeight, fade)
    }

    private fun drawYear(canvas: Canvas, year: Int, y: Float, now: LocalDate) {
        title.color = if (year == now.year) Ui.colors.tint else Ui.colors.label
        canvas.drawText(String.format(locale, "%d", year), width / 2f, title.centered(y + titleHeight / 2 - 4f.dp), title)
        for (index in 0..11) {
            cell(year * 12 + index, box)
            if (box.bottom < 0 || box.top > height) continue
            drawMonth(canvas, LocalDate.of(year, index + 1, 1), now)
        }
    }

    private fun drawMonth(canvas: Canvas, first: LocalDate, now: LocalDate) {
        val current = first.year == now.year && first.month == now.month
        name.color = if (current) Ui.colors.tint else Ui.colors.label
        canvas.drawText(names[first.monthValue - 1], box.left, name.centered(box.top + 10f.dp), name)
        val column = box.width() / 7
        val line = minOf((rowHeight - 34f.dp) / 6, 18f.dp)
        val lead = columnOf(first, weekStart)
        for (day in 1..first.lengthOfMonth()) {
            val cell = lead + day - 1
            val x = box.left + (cell % 7 + .5f) * column
            val y = box.top + 34f.dp + cell / 7 * line
            val isToday = current && day == now.dayOfMonth
            if (isToday) canvas.drawCircle(x, y, 8f.dp, dot)
            digit.color = if (isToday) Ui.colors.onTint else Ui.colors.label
            canvas.drawText(digits[day], x, digit.centered(y), digit)
        }
    }

    @SuppressLint("ClickableViewAccessibility") // Taps are reachable through the virtual nodes.
    override fun onTouchEvent(event: MotionEvent) = drag.onTouch(event)

    override fun onTouch(): Boolean = scroll.running.also { scroll.stop() }

    override fun canDrag(horizontal: Boolean) = !horizontal

    override fun onDrag(dx: Float, dy: Float, horizontal: Boolean) = scroll.snapTo(scroll.value - dy / pageHeight)

    override fun onRelease(vx: Float, vy: Float, horizontal: Boolean) {
        val reach = (scroll.value - project(vy) / pageHeight).roundToInt()
        val target = when {
            vy < -FLICK -> maxOf(reach, floor(scroll.value).toInt() + 1)
            vy > FLICK -> minOf(reach, floor(scroll.value).toInt())
            else -> reach
        }
        scroll.animateTo(target.toFloat(), -vy / pageHeight)
    }

    override fun onTap(x: Float, y: Float) {
        visibleMonths().firstOrNull { it.second.contains(x, y) }?.let { onMonth(it.first) }
    }
}
