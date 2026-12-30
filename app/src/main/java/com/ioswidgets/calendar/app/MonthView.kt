package com.ioswidgets.calendar.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import com.ioswidgets.calendar.Event
import com.ioswidgets.calendar.Face
import com.ioswidgets.calendar.Palette
import com.ioswidgets.calendar.R
import com.ioswidgets.calendar.Response
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

enum class MonthStyle(val rowHeight: Float) { COMPACT(66f), STACKED(86f), DETAILS(114f), LIST(50f) }

/** Months one below the other. Also plays the week that slides up to become the day view's strip. */
@SuppressLint("ViewConstructor")
class MonthView(context: Context, private val store: EventStore, private val weekStart: DayOfWeek) :
    View(context), Drag.Listener {

    var insetTop = 0
    var onDay: (LocalDate) -> Unit = {}
    var onHoldDay: (LocalDate) -> Unit = {}
    var onStyle: (MonthStyle) -> Unit = {}
    var onMonth: (Int) -> Unit = {}

    var selected: LocalDate = LocalDate.now()
        private set
    var style = MonthStyle.DETAILS
        private set

    /** The month named in the title. */
    var month = monthIndex(selected)
        private set

    private var today = LocalDate.now()
    private val locale: Locale = resources.configuration.locales[0]
    private val drag = Drag(context, this)

    // The first visible month, and how far its top edge is above the grid.
    private var anchor = month
    private var offset = 0f

    /** In list style months also turn sideways: how far, in months from [anchor]. */
    private val slide = Spring(epsilon = .0008f, response = .38f, damping = .95f) { invalidate() }

    private var travelled = 0f
    private val glide = Spring(epsilon = .4f, response = .42f) { value ->
        scrollBy(value - travelled)
        travelled = value
    }

    private var previousStyle = style
    private val restyle = Spring(1f, response = .42f, damping = .86f) { invalidate() }
    private val pop = Spring(1f, response = .3f, damping = .65f) { invalidate() }

    private var shownTitle = ""
    private var oldTitle = ""
    private val retitle = Spring(1f, epsilon = .01f, response = .3f) { invalidate() }

    /** 0 is the month, 1 is the day view with the selected week as its strip. */
    var split = 0f
        set(value) {
            field = value
            invalidate()
        }
    private var splitMonth = 0
    private var splitRow = -1

    private val title = Ui.text(Face.DISPLAY_BOLD, 34f)
    private val letter = Ui.text(Face.SEMIBOLD, 11f, align = Paint.Align.CENTER)
    private val number = Ui.text(Face.MEDIUM, NUMBER_SIZE, align = Paint.Align.CENTER)
    private val name = Ui.text(Face.SEMIBOLD, 20f, align = Paint.Align.CENTER)
    private val label = Ui.text(Face.SEMIBOLD, 11f)
    private val more = Ui.text(Face.MEDIUM, 10.5f, Ui.colors.secondary, Paint.Align.CENTER)
    private val line = Ui.stroke(Ui.colors.line, .6f)
    private val fill = Ui.fill(0)
    private val ring = Ui.stroke(0, 1.8f)
    private val arrow = Ui.stroke(0, 2.4f).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val background = Ui.fill(Ui.colors.background)
    private val hatch = Hatch()
    private val rect = RectF()

    private val letters = Array(7) { weekStart.plus(it.toLong()).getDisplayName(TextStyle.NARROW_STANDALONE, locale) }
    private val digits = Array(32) { String.format(locale, "%d", it) }

    private val labelHeight = 46f.dp
    val gridTop get() = insetTop + BAR + TITLE + LETTERS
    private val rowHeight get() = lerp(previousStyle.rowHeight, style.rowHeight, restyle.value).dp

    /** In list style the grid stops here and the day's events follow. It moves with the length of the month. */
    val listTop get() = gridTop + weeks.value * MonthStyle.LIST.rowHeight.dp
    val shortestGrid get() = gridTop + 4 * MonthStyle.LIST.rowHeight.dp
    var onListMoved: () -> Unit = {}
    private val weeks = Spring(6f, epsilon = .002f, response = .36f) {
        onListMoved()
        invalidate()
    }

    private val nodes = VirtualNodes(this, ::describe)
    override fun getAccessibilityNodeProvider() = nodes

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        private var handled = false
        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            handled = false
            total = 1f
            drag.abandon()
            return true
        }

        private var total = 1f
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            total *= detector.scaleFactor
            val order = listOf(MonthStyle.COMPACT, MonthStyle.STACKED, MonthStyle.DETAILS)
            val at = order.indexOf(style)
            if (handled || at < 0) return true
            val next = if (total > 1.18f) at + 1 else if (total < .85f) at - 1 else return true
            handled = true
            order.getOrNull(next)?.let {
                tick()
                onStyle(it)
            }
            return true
        }
    })

    init {
        rest()
        shownTitle = titleOf(month)
    }

    private fun rest() {
        offset = labelHeight
    }

    private fun titleOf(index: Int): String {
        val first = monthStart(index)
        val name = first.month.getDisplayName(TextStyle.FULL_STANDALONE, locale).replaceFirstChar { it.titlecase(locale) }
        return if (first.year == today.year) name else "$name ${first.year}"
    }

    private fun rows(index: Int): Int {
        val first = monthStart(index)
        return (columnOf(first, weekStart) + first.lengthOfMonth() + 6) / 7
    }

    private fun heightOf(index: Int) = labelHeight + rows(index) * rowHeight

    // Navigation

    fun setStyle(next: MonthStyle, animate: Boolean) {
        if (next == style) return
        endSlide()
        previousStyle = style
        style = next
        if (animate) {
            restyle.snapTo(0f)
            restyle.animateTo(1f)
        } else {
            restyle.snapTo(1f)
        }
    }

    fun select(day: LocalDate) {
        if (day == selected) return
        selected = day
        pop.snapTo(.6f)
        pop.animateTo(1f)
    }

    fun show(index: Int) {
        glide.stop()
        slide.snapTo(0f)
        anchor = index
        rest()
        named()
        retitle.snapTo(1f)
        weeks.snapTo(rows(month).toFloat())
        invalidate()
    }

    /** Shows the month before or after, as the arrows beside the title do. */
    fun turn(by: Int) {
        tick()
        animateTo(month + by)
    }

    /** Counts a turn that is still moving as done, without a jump on screen. */
    private fun endSlide() {
        val months = slide.target.roundToInt()
        val left = slide.value - months
        slide.stop()
        anchor += months
        slide.snapTo(left)
    }

    private fun slideTo(index: Int, velocity: Float = 0f) {
        if (slide.running) endSlide()
        glide.stop()
        rest()
        if (abs(index - anchor) > 1) {
            anchor = if (index > anchor) index - 1 else index + 1
            slide.snapTo(0f)
        }
        slide.animateTo((index - anchor).toFloat(), velocity) {
            endSlide()
            slide.snapTo(0f)
        }
        enter(index)
    }

    fun animateTo(index: Int) {
        if (style == MonthStyle.LIST) return slideTo(index)
        // From far away, start a few months short: the motion reads the same without racing past years.
        if (abs(index - anchor) > 4) {
            anchor = if (index > anchor) index - 3 else index + 3
            rest()
        }
        glideBy(distanceTo(index))
    }

    private fun distanceTo(index: Int): Float {
        var distance = labelHeight - offset
        if (index >= anchor) for (m in anchor until index) distance += heightOf(m)
        else for (m in index until anchor) distance -= heightOf(m)
        return distance
    }

    private fun glideBy(distance: Float, velocity: Float = 0f) {
        travelled = 0f
        glide.snapTo(0f)
        glide.animateTo(distance, velocity)
    }

    private fun scrollBy(dy: Float) {
        offset += dy
        while (offset < 0) {
            anchor--
            offset += heightOf(anchor)
        }
        while (offset >= heightOf(anchor)) {
            offset -= heightOf(anchor)
            anchor++
        }
        named()
        invalidate()
    }

    private fun named() {
        val now = if (heightOf(anchor) - offset > rowHeight * 1.5f) anchor else anchor + 1
        enter(now)
    }

    private fun enter(now: Int) {
        if (now == month && shownTitle.isNotEmpty()) return
        month = now
        oldTitle = shownTitle
        shownTitle = titleOf(now)
        retitle.snapTo(0f)
        retitle.animateTo(1f)
        weeks.animateTo(rows(now).toFloat())
        onMonth(now)
    }

    /** Puts [day]'s month at rest and marks its week as the one that opens into the day view. */
    fun prepareSplit(day: LocalDate) {
        val index = monthIndex(day)
        endSlide()
        slide.snapTo(0f)
        val visible = rowTop(index, rowOf(day))
        if (visible < gridTop - rowHeight || visible > height) show(index)
        selected = day
        pop.snapTo(1f)
        splitMonth = index
        splitRow = rowOf(day)
        invalidate()
    }

    /** How far the opening week has to travel to become the day view's strip. */
    val splitTravel: Float get() = (rowTop(splitMonth, splitRow) - (insetTop + BAR + STRIP_NUMBER - ROW_NUMBER)).takeIf { it < height } ?: 0f

    private fun rowOf(day: LocalDate) = (columnOf(day.withDayOfMonth(1), weekStart) + day.dayOfMonth - 1) / 7

    private fun rowTop(index: Int, row: Int): Float {
        if (abs(index - anchor) > 3) return Float.MAX_VALUE
        return gridTop + distanceTo(index) + row * rowHeight
    }

    // Drawing

    override fun onDraw(canvas: Canvas) {
        canvas.drawPaint(background)
        val lift = TITLE * split
        val clip = gridTop - lift
        val bottom = if (style == MonthStyle.LIST || previousStyle == MonthStyle.LIST) {
            val listed = if (style == MonthStyle.LIST) restyle.value.coerceIn(0f, 1f) else 1 - restyle.value.coerceIn(0f, 1f)
            lerp(height.toFloat(), listTop, listed)
        } else {
            height.toFloat()
        }

        var up = 0f
        var down = 0f
        if (split > 0f) {
            val top = rowTop(splitMonth, splitRow)
            up = (insetTop + BAR + STRIP_NUMBER - ROW_NUMBER - top) * split
            down = maxOf(0f, bottom - top - rowHeight) * split
        }

        canvas.save()
        canvas.clipRect(0f, clip, width.toFloat(), bottom)
        var y = gridTop - offset
        var index = anchor
        val across = slide.value
        if (across != 0f) {
            val first = kotlin.math.floor(across).toInt()
            for (page in first..first + 1) {
                canvas.save()
                canvas.translate((page - across) * width, 0f)
                drawMonth(canvas, anchor + page, y, up, down)
                canvas.restore()
            }
        } else while (y < bottom) {
            drawMonth(canvas, index, y, up, down)
            y += heightOf(index)
            index++
        }
        canvas.restore()
        store.month(index) // The next one down, so it is ready before it scrolls in.

        drawHeader(canvas, lift)
    }

    private fun drawHeader(canvas: Canvas, lift: Float) {
        val base = title.centered(insetTop + BAR + TITLE / 2 - 2f.dp)
        val fade = 1 - split * 2.2f
        if (fade > 0) {
            val turn = retitle.value.coerceIn(0f, 1f)
            title.color = Ui.colors.label.alpha(fade * turn)
            write(canvas, shownTitle, base + (1 - turn) * 10f.dp)
            if (turn < 1) {
                title.color = Ui.colors.label.alpha(fade * (1 - turn))
                write(canvas, oldTitle, base - turn * 10f.dp)
            }
            drawArrows(canvas, fade)
        }
        val column = width / 7f
        for (i in 0..6) {
            letter.color = if (weekStart.plus(i.toLong()) >= DayOfWeek.SATURDAY) Ui.colors.secondary else Ui.colors.label
            canvas.drawText(letters[i], (i + .5f) * column, letter.centered(gridTop - lift - LETTERS / 2), letter)
        }
    }

    /** Long names shrink rather than run into the arrows. */
    private fun write(canvas: Canvas, name: String, y: Float) {
        val room = width - MARGIN - ARROWS - 8f.dp
        val size = title.textSize
        title.textSize = size * minOf(1f, room / title.measureText(name))
        canvas.drawText(name, MARGIN, y, title)
        title.textSize = size
    }

    private fun drawArrows(canvas: Canvas, alpha: Float) {
        arrow.color = Ui.colors.label.alpha(alpha)
        val y = insetTop + BAR + TITLE / 2 - 2f.dp
        for (way in listOf(-1, 1)) {
            val x = width - ARROWS + ARROWS * (if (way < 0) .28f else .74f)
            val w = 4.2f.dp * way
            canvas.drawLine(x - w, y - 8f.dp, x + w, y, arrow)
            canvas.drawLine(x + w, y, x - w, y + 8f.dp, arrow)
        }
    }

    private fun drawMonth(canvas: Canvas, index: Int, top: Float, up: Float, down: Float) {
        val first = monthStart(index)
        val lead = columnOf(first, weekStart)
        val length = first.lengthOfMonth()
        val column = width / 7f
        val data = store.month(index)
        val current = index == monthIndex(today)

        val shift = if (split > 0 && index > splitMonth) down else up
        val nameY = top + labelHeight / 2 + shift
        name.color = (if (current) Ui.colors.tint else Ui.colors.label).alpha(1 - split * 2)
        val short = first.month.getDisplayName(TextStyle.SHORT_STANDALONE, locale)
        canvas.drawText(short, (lead + .5f) * column, name.centered(nameY), name)

        val fade = 1 - split * 1.7f
        for (row in 0 until rows(index)) {
            val after = split > 0 && (index > splitMonth || index == splitMonth && row > splitRow)
            val y = top + labelHeight + row * rowHeight + if (after) down else up
            if (y + rowHeight < gridTop - TITLE || y > height) continue
            val from = if (row == 0) lead else 0
            val to = minOf(6, lead + length - 1 - row * 7)
            if (style != MonthStyle.LIST) { // The list style is quieter: dates and dots alone.
                line.color = Ui.colors.line.alpha(1 - split)
                canvas.drawLine(from * column, y, (to + 1) * column, y, line)
            }
            val picked = selected.month == first.month && selected.year == first.year
            for (c in from..to) {
                val day = row * 7 + c - lead + 1
                val weekend = weekStart.plus(c.toLong()) >= DayOfWeek.SATURDAY
                drawNumber(
                    canvas, day, current && day == today.dayOfMonth, picked && day == selected.dayOfMonth, weekend,
                    (c + .5f) * column, y + ROW_NUMBER,
                )
            }
            if (data != null && fade > 0) {
                val week = data.rows[row] ?: weekRow(data, row, lead, length).also { data.rows[row] = it }
                val turn = restyle.value.coerceIn(0f, 1f)
                if (turn < 1) drawEvents(canvas, week, previousStyle, y, column, fade * (1 - turn))
                if (turn > 0) drawEvents(canvas, week, style, y, column, fade * turn)
            }
        }
    }

    private fun weekRow(data: MonthData, row: Int, lead: Int, length: Int) = WeekRow.of(
        List(7) { c -> data.days.getOrNull(row * 7 + c - lead).takeIf { row * 7 + c - lead < length }.orEmpty() },
    )

    private fun drawNumber(canvas: Canvas, day: Int, isToday: Boolean, isSelected: Boolean, weekend: Boolean, x: Float, y: Float) {
        if (isSelected) {
            fill.color = Ui.colors.tint
            canvas.drawCircle(x, y, CIRCLE * pop.value, fill)
        } else if (isToday) { // The ring goes on the way to the day view, whose strip has none.
            ring.color = Ui.colors.tint.alpha(1 - split)
            canvas.drawCircle(x, y, CIRCLE - .9f.dp, ring)
        }
        number.color = when {
            isSelected -> Ui.colors.onTint
            isToday -> Ui.colors.tint
            weekend -> Ui.colors.secondary
            else -> Ui.colors.label
        }
        canvas.drawText(digits[day], x, number.centered(y), number)
    }

    private fun drawEvents(canvas: Canvas, week: WeekRow, style: MonthStyle, y: Float, column: Float, alpha: Float) {
        when (style) {
            MonthStyle.COMPACT, MonthStyle.LIST -> for (c in 0..6) {
                val shown = minOf(3, week.count(c))
                val spacing = 7f.dp
                val bars = week.bars.filter { c in it.from..it.to }.take(shown)
                bars.forEachIndexed { i, bar ->
                    fill.color = Ui.colors.accent(bar.event.color).alpha(alpha)
                    val x = (c + .5f) * column + (i - (bars.size - 1) / 2f) * spacing
                    canvas.drawCircle(x, y + if (style == MonthStyle.LIST) 46f.dp else 50f.dp, 2.4f.dp, fill)
                }
            }
            MonthStyle.STACKED -> for (bar in week.bars) {
                if (bar.lane > 3) continue
                val top = y + 49f.dp + bar.lane * 8.5f.dp
                rect.set(bar.from * column + 3f.dp, top, (bar.to + 1) * column - 3f.dp, top + 6f.dp)
                fill.color = Ui.colors.accent(bar.event.color).alpha(alpha)
                canvas.drawRoundRect(rect, 3f.dp, 3f.dp, fill)
            }
            MonthStyle.DETAILS -> {
                for (bar in week.bars) {
                    // A lane gives way to "+2" only when some day under the bar has too much to show.
                    val lanes = if ((bar.from..bar.to).any { week.count(it) > LANES }) LANES - 1 else LANES
                    if (bar.lane < lanes) drawBar(canvas, bar, y + 48f.dp + bar.lane * LANE, column, alpha)
                }
                more.color = Ui.colors.secondary.alpha(alpha)
                for (c in 0..6) {
                    val hidden = week.count(c) - (LANES - 1)
                    if (hidden > 1) canvas.drawText("+$hidden", (c + .5f) * column, more.centered(y + 48f.dp + (LANES - 1) * LANE + 8f.dp), more)
                }
            }
        }
    }

    private fun drawBar(canvas: Canvas, bar: Bar, top: Float, column: Float, alpha: Float) {
        val event = bar.event
        val gap = 1.2f.dp
        rect.set(bar.from * column + gap, top, (bar.to + 1) * column - gap, top + LANE - 2f.dp)
        val pending = event.response == Response.PENDING || event.cancelled
        val radius = if (event.allDay) rect.height() / 2 else 4f.dp
        val color = if (pending) Ui.colors.onPending(event.color) else Ui.colors.onFill(event.color)
        var x = rect.left + 4f.dp
        if (event.reminder) {
            fill.color = Ui.colors.accent(event.color).alpha(alpha)
            fill.style = if (event.done) Paint.Style.FILL else Paint.Style.STROKE
            fill.strokeWidth = 1.2f.dp
            canvas.drawCircle(x + 3f.dp, rect.centerY(), 3.2f.dp, fill)
            fill.style = Paint.Style.FILL
            x += 9f.dp
        } else {
            fill.color = (if (pending) Ui.colors.pendingFill else Ui.colors.fill(event.color)).alpha(alpha)
            canvas.drawRoundRect(rect, radius, radius, fill)
            if (event.response != Response.ACCEPTED) hatch.draw(canvas, rect, radius, color, alpha)
            if (event.allDay) x += 1.5f.dp
        }
        label.color = (if (event.reminder) Ui.colors.label else color).alpha(if (event.done) alpha * .5f else alpha)
        label.isStrikeThruText = event.cancelled || event.done
        val text = bar.label ?: fitting(event, rect.right - x - if (event.allDay && !event.reminder) 5f.dp else 1f.dp).also { bar.label = it }
        canvas.drawText(text, x, label.centered(rect.centerY()), label)
    }

    private fun fitting(event: Event, room: Float): String {
        val text = event.title
        return text.substring(0, label.breakText(text, true, room, null))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (w != oldw) store.invalidate() // Bar labels were cut to the old width.
    }

    // Touch

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (split > .05f) return false
        pinch.onTouchEvent(event)
        return drag.onTouch(event)
    }

    override fun onTouch(): Boolean {
        val moving = glide.running || slide.running
        glide.stop()
        if (slide.running) endSlide()
        return moving
    }

    override fun canDrag(horizontal: Boolean) = !horizontal || style == MonthStyle.LIST

    override fun onDrag(dx: Float, dy: Float, horizontal: Boolean) {
        if (horizontal) {
            rest()
            slide.snapTo((slide.value - dx / width).coerceIn(-1f, 1f))
        } else if (slide.value == 0f) {
            scrollBy(-dy)
        }
    }

    override fun onRelease(vx: Float, vy: Float, horizontal: Boolean) {
        if (horizontal || slide.value != 0f) {
            val way = when {
                !horizontal -> slide.value.roundToInt()
                vx < -FLICK -> 1
                vx > FLICK -> -1
                else -> (slide.value - project(vx) / width).let { if (it > .3f) 1 else if (it < -.3f) -1 else 0 }
            }
            return slideTo(anchor + way, -vx / width)
        }
        // Land on whichever month start is nearest to where the throw was heading.
        val reach = offset - project(vy)
        var target = anchor
        var start = 0f
        if (reach < 0) while (reach < start) start -= heightOf(--target)
        while (reach >= start + heightOf(target)) start += heightOf(target++)
        if (reach - start > heightOf(target) * .5f) target++
        if (vy < -FLICK) target = maxOf(target, if (offset < labelHeight) anchor else anchor + 1)
        if (vy > FLICK) target = minOf(target, if (offset > labelHeight) anchor else anchor - 1)
        glideBy(distanceTo(target), -vy)
    }

    private fun dayAt(x: Float, y: Float): LocalDate? {
        if (y < gridTop) return null
        var top = gridTop - offset
        var index = anchor
        while (top + heightOf(index) <= y) top += heightOf(index++)
        val row = ((y - top - labelHeight) / rowHeight).toInt()
        if (y < top + labelHeight) return null
        val first = monthStart(index)
        val day = row * 7 + (x / (width / 7f)).toInt().coerceIn(0, 6) - columnOf(first, weekStart) + 1
        return if (day in 1..first.lengthOfMonth()) first.withDayOfMonth(day) else null
    }

    override fun onTap(x: Float, y: Float) {
        if (y in insetTop + BAR..insetTop + BAR + TITLE && x > width - ARROWS) return turn(if (x > width - ARROWS / 2) 1 else -1)
        dayAt(x, y)?.let {
            tick()
            onDay(it)
        }
    }

    override fun onHold(x: Float, y: Float): Boolean {
        val day = dayAt(x, y) ?: return false
        thud()
        select(day)
        onHoldDay(day)
        return true
    }

    fun refreshToday() {
        today = LocalDate.now()
        invalidate()
    }

    private fun describe(): List<VirtualNodes.Node> {
        val format = DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale)
        val column = width / 7f
        val out = ArrayList<VirtualNodes.Node>()
        val upper = insetTop + BAR
        out += VirtualNodes.Node(RectF(width - ARROWS, upper, width - ARROWS / 2, upper + TITLE), resources.getString(R.string.previous_month)) { turn(-1) }
        out += VirtualNodes.Node(RectF(width - ARROWS / 2, upper, width.toFloat(), upper + TITLE), resources.getString(R.string.next_month)) { turn(1) }
        for (index in anchor..anchor + 2) {
            val first = monthStart(index)
            for (d in 1..first.lengthOfMonth()) {
                val day = first.withDayOfMonth(d)
                val top = rowTop(index, rowOf(day))
                if (top < gridTop - 1 || top + rowHeight / 2 > height) continue
                val c = columnOf(day, weekStart)
                val events = store.on(day)
                val summary = if (events.isEmpty()) "" else ", " + resources.getQuantityString(R.plurals.events, events.size, events.size) +
                    ": " + events.take(4).joinToString { it.title }
                out += VirtualNodes.Node(RectF(c * column, top, (c + 1) * column, top + rowHeight), format.format(day) + summary, day == selected) { onDay(day) }
            }
        }
        return out
    }

    companion object {
        const val NUMBER_SIZE = 19f
        private const val LANES = 3
        private val LANE get() = 17.7f.dp
        val BAR get() = 58f.dp
        val TITLE get() = 52f.dp
        val LETTERS get() = 22f.dp
        val MARGIN get() = 18f.dp
        private val ARROWS get() = 104f.dp
        val CIRCLE get() = 18f.dp
        val ROW_NUMBER get() = 24f.dp

        /** Centre of the numbers in the day view's week strip, below the bar. */
        val STRIP_NUMBER get() = 42f.dp
        val STRIP get() = 68f.dp
    }
}
