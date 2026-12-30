package com.ioswidgets.calendar.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.LruCache
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.OverScroller
import com.ioswidgets.calendar.Event
import com.ioswidgets.calendar.Face
import com.ioswidgets.calendar.Labels
import com.ioswidgets.calendar.R
import com.ioswidgets.calendar.Response
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/** Hours down the side and one or more days across, paged sideways and scrolled up and down. */
@SuppressLint("ViewConstructor")
class TimelineView(context: Context, private val store: EventStore) : View(context), Drag.Listener {
    var onEvent: (Event) -> Unit = {}
    var onMoved: (Event, LocalDate, Int) -> Unit = { _, _, _ -> }
    var onCreate: (LocalDate, Int) -> Unit = { _, _ -> }
    var onMoreAllDay: (LocalDate) -> Unit = {}

    /** Reports the first visible day while swiping, with the fraction of the way to the next. */
    var onSwipe: (LocalDate, Float) -> Unit = { _, _ -> }
    var onDay: (LocalDate) -> Unit = {}
    var onHourHeight: (Int) -> Unit = {}
    var insetBottom = 0

    var columns = 1
        set(value) {
            if (field == value) return
            field = value
            layouts.evictAll()
            invalidate()
        }

    private val zone = ZoneId.systemDefault()
    private val labels = Labels(context, zone)
    private val locale: Locale = resources.configuration.locales[0]
    private val layouts = LruCache<LocalDate, DayLayout>(12)

    var day: LocalDate = LocalDate.now()
        private set
    private var anchor = day
    private var shift = 0f
    private var travelled = 0f
    private var swiping = false
    private val glide = Spring(epsilon = .0006f, response = .36f) {
        turn(it - travelled)
        travelled = it
    }

    var hourHeight = 60f.dp
    private var scrollTop = -1f
    private val scroller = OverScroller(context)
    private val drag = Drag(context, this)

    private val headline = Ui.text(Face.SEMIBOLD, 15f, align = Paint.Align.CENTER)
    private val hour = Ui.text(Face.MEDIUM, 12f, Ui.colors.secondary, Paint.Align.RIGHT)
    private val half = Ui.text(Face.MEDIUM, 9.5f, Ui.colors.secondary, Paint.Align.RIGHT)
    private val allDayText = Ui.text(Face.MEDIUM, 11f, Ui.colors.secondary, Paint.Align.RIGHT)
    private val chip = Ui.text(Face.SEMIBOLD, 13f)
    private val title = Ui.text(Face.SEMIBOLD, 13f)
    private val detail = Ui.text(Face.REGULAR, 11.5f)
    private val nowText = Ui.text(Face.SEMIBOLD, 11f, 0xFFFFFFFF.toInt(), Paint.Align.CENTER)
    private val line = Ui.stroke(Ui.colors.line, .6f)
    private val nowLine = Ui.stroke(Ui.colors.tint, 1.6f)
    private val fill = Ui.fill(0)
    private val background = Ui.fill(Ui.colors.background)
    private val hatch = Hatch()
    private val rect = RectF()

    private val hours = Array(25) { hourLabel(it % 24) }
    private val gutter = 58f.dp
    private val headlineHeight = 34f.dp
    private val chipHeight = 25f.dp

    private class Carry(val event: Event?, var day: LocalDate, var minute: Int, val length: Int, val grab: Float)
    private var carry: Carry? = null
    private var carryX = 0f
    private var carryY = 0f
    private val lift = Spring(epsilon = .002f, response = .28f, damping = .7f) { invalidate() }

    private val minute = object : Runnable {
        override fun run() {
            invalidate()
            postDelayed(this, 60_000 - System.currentTimeMillis() % 60_000 + 20)
        }
    }

    private val nodes = VirtualNodes(this, ::describe)
    override fun getAccessibilityNodeProvider() = nodes

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            drag.abandon()
            return true
        }

        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val at = (detector.focusY - gridTop() + scrollTop) / hourHeight
            hourHeight = (hourHeight * detector.scaleFactor).coerceIn(34f.dp, 170f.dp)
            scrollTo(at * hourHeight - detector.focusY + gridTop())
            return true
        }

        override fun onScaleEnd(detector: ScaleGestureDetector) = onHourHeight((hourHeight / 1f.dp).roundToInt())
    })

    private fun hourLabel(h: Int): Pair<String, String> {
        val text = labels.clock(LocalTime.of(h, 0))
        val marker = labels.periodMarkers.firstOrNull { it in text } ?: return text to ""
        return text.replace(marker, "").trim().substringBefore(':') to marker
    }

    fun changed() {
        layouts.evictAll()
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        minute.run()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(minute)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        layouts.evictAll()
        if (scrollTop < 0) startAtUsefulHour() else scrollTo(scrollTop)
    }

    // Navigation

    fun show(target: LocalDate) {
        swiping = false
        glide.stop()
        day = target
        anchor = target
        shift = 0f
        invalidate()
    }

    /** Slides to [target] as if it were next door, however far away it is. */
    fun animateTo(target: LocalDate) {
        swiping = false
        val away = target.toEpochDay() - anchor.toEpochDay()
        if (away == 0L && shift == 0f) return
        if (abs(away) > columns) {
            anchor = target.minusDays(if (away > 0) columns.toLong() else -columns.toLong())
            shift = 0f
        }
        day = target
        glideTo(target, 0f)
    }

    private fun glideTo(target: LocalDate, velocity: Float) {
        travelled = 0f
        glide.snapTo(0f)
        glide.animateTo((target.toEpochDay() - anchor.toEpochDay()).toFloat() - shift, velocity) { swiping = false }
    }

    private fun turn(days: Float) {
        shift += days
        val whole = floor(shift + .0001f).toInt()
        if (whole != 0) {
            anchor = anchor.plusDays(whole.toLong())
            shift = maxOf(0f, shift - whole)
        }
        if (swiping) onSwipe(anchor, shift)
        invalidate()
    }

    fun startAtUsefulHour() {
        val now = LocalTime.now()
        val first = layout(day).blocks.firstOrNull()?.start
        val at = if (day == LocalDate.now()) now.hour * 60 + now.minute - 90 else first?.minus(45) ?: (8 * 60 - 20)
        scrollTo(at / 60f * hourHeight)
    }

    private fun scrollTo(y: Float) {
        scrollTop = y.coerceIn(0f, maxScroll())
        invalidate()
    }

    private fun maxScroll() = maxOf(0f, 24 * hourHeight + 24f.dp + insetBottom + 64f.dp - (height - gridTop()))

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) scrollTo(scroller.currY.toFloat())
    }

    // Layout

    private fun layout(day: LocalDate): DayLayout =
        layouts.get(day) ?: DayLayout(day, store.on(day), zone).also { layouts.put(day, it) }

    private fun columnWidth() = (width - gutter) / columns

    private fun chipColumns(count: Int) = if (columns == 1 && count > 1) 2 else 1

    private fun allDayRows(day: LocalDate): Int {
        val count = layout(day).allDay.size
        return minOf((count + chipColumns(count) - 1) / chipColumns(count), MOST_ROWS)
    }

    private fun allDayHeight(): Float {
        fun height(from: LocalDate): Float {
            val rows = (0 until columns).maxOf { allDayRows(from.plusDays(it.toLong())) }
            return if (rows == 0) 0f else rows * chipHeight + 9f.dp
        }
        return lerp(height(anchor), if (shift == 0f) 0f else height(anchor.plusDays(1)), if (shift == 0f) 0f else shift)
    }

    private fun gridTop() = headlineHeight + allDayHeight()

    private fun yOf(minutes: Int) = gridTop() - scrollTop + minutes / 60f * hourHeight + 10f.dp

    // Drawing

    override fun onDraw(canvas: Canvas) {
        canvas.drawPaint(background)
        val top = gridTop()
        val today = LocalDate.now()
        val now = LocalTime.now().let { it.hour * 60 + it.minute }
        val visible = 0..if (shift > 0) columns else columns - 1
        val showsToday = visible.any { anchor.plusDays(it.toLong()) == today }

        canvas.save()
        canvas.clipRect(0f, top, width.toFloat(), height.toFloat())
        for (h in 0..24) {
            val y = yOf(h * 60)
            if (y < top - 12f.dp || y > height + 12f.dp) continue
            canvas.drawLine(gutter, y, width.toFloat(), y, line)
            if (showsToday && abs(h * 60 - now) < 660f.dp / hourHeight) continue // Room for the current time.
            val (digits, marker) = hours[h]
            val right = gutter - 6f.dp
            canvas.drawText(marker, right, hour.centered(y), half)
            canvas.drawText(digits, right - if (marker.isEmpty()) 0f else half.measureText(marker) + 2f.dp, hour.centered(y), hour)
        }
        canvas.restore()

        canvas.save()
        canvas.clipRect(gutter, 0f, width.toFloat(), height.toFloat())
        for (i in visible) {
            val at = anchor.plusDays(i.toLong())
            val x = gutter + (i - shift) * columnWidth()
            canvas.save()
            canvas.clipRect(0f, top, width.toFloat(), height.toFloat())
            if (columns > 1) canvas.drawLine(x, top, x, height.toFloat(), line)
            for (block in layout(at).blocks) drawBlock(canvas, block, x)
            canvas.restore()
            drawAllDay(canvas, at, x, top)
            if (columns > 1) drawHeadline(canvas, at, x + columnWidth() / 2, today, TextStyle.SHORT)
        }
        canvas.restore()
        if (columns == 1) for (i in visible) {
            drawHeadline(canvas, anchor.plusDays(i.toLong()), width / 2f + (i - shift) * width, today, TextStyle.FULL)
        }

        if (top > headlineHeight + 1) {
            allDayText.color = Ui.colors.secondary.alpha((top - headlineHeight) / chipHeight)
            canvas.drawText(resources.getString(R.string.all_day_gutter), gutter - 6f.dp, allDayText.centered(headlineHeight + chipHeight / 2), allDayText)
        }
        canvas.drawLine(0f, top, width.toFloat(), top, line)

        canvas.save()
        canvas.clipRect(0f, top, width.toFloat(), height.toFloat())
        if (showsToday) drawNow(canvas, now, gutter + (today.toEpochDay() - anchor.toEpochDay() - shift) * columnWidth())
        drawCarried(canvas)
        canvas.restore()
    }

    private fun drawHeadline(canvas: Canvas, day: LocalDate, x: Float, today: LocalDate, style: TextStyle) {
        headline.color = if (day == today) Ui.colors.tint else Ui.colors.label
        val name = day.dayOfWeek.getDisplayName(style, locale)
        val narrow = columns > 1
        val text = if (narrow) "$name – ${day.dayOfMonth}" else "$name – ${LONG_DATE.withLocale(locale).format(day)}"
        canvas.drawText(text, x, headline.centered(headlineHeight / 2), headline)
    }

    private fun drawAllDay(canvas: Canvas, day: LocalDate, x: Float, bottom: Float) {
        val events = layout(day).allDay
        if (events.isEmpty()) return
        canvas.save()
        canvas.clipRect(x, headlineHeight, x + columnWidth(), bottom)
        for (i in events.indices) {
            if (!chipRect(events.size, i, x)) break
            if (i == lastChip(events.size) && events.size > i + 1) {
                chip.color = Ui.colors.secondary
                canvas.drawText(resources.getString(R.string.more_events, events.size - i), rect.left + 8f.dp, chip.centered(rect.centerY()), chip)
                break
            }
            drawChip(canvas, events[i])
        }
        canvas.restore()
    }

    private fun lastChip(count: Int) = MOST_ROWS * chipColumns(count) - 1

    /** Sets [rect] to the place of chip [i] of [count] and returns false when it has none. */
    private fun chipRect(count: Int, i: Int, x: Float): Boolean {
        if (i > lastChip(count)) return false
        val across = chipColumns(count)
        val width = (columnWidth() - 4f.dp) / across
        val left = x + 2f.dp + i % across * width
        val top = headlineHeight + 2f.dp + i / across * chipHeight
        rect.set(left, top, left + width - 2f.dp, top + chipHeight - 3f.dp)
        return true
    }

    private fun drawChip(canvas: Canvas, event: Event) {
        val radius = rect.height() / 2
        val pending = event.response == Response.PENDING || event.cancelled
        val color = if (pending) Ui.colors.onPending(event.color) else Ui.colors.onFill(event.color)
        fill.color = if (pending) Ui.colors.pendingFill else Ui.colors.fill(event.color)
        canvas.drawRoundRect(rect, radius, radius, fill)
        if (event.response != Response.ACCEPTED) hatch.draw(canvas, rect, radius, color, 1f)
        val cx = rect.left + radius
        if (event.reminder) {
            ring(canvas, cx, rect.centerY(), event, color)
        } else {
            fill.color = Ui.colors.accent(event.color)
            canvas.drawCircle(cx, rect.centerY(), 4f.dp, fill)
        }
        chip.color = color
        chip.isStrikeThruText = event.cancelled || event.done
        canvas.drawText(Texts.cut(event.title, chip, rect.width() - radius * 2 - 6f.dp), cx + radius, chip.centered(rect.centerY()), chip)
        chip.isStrikeThruText = false
    }

    private fun ring(canvas: Canvas, x: Float, y: Float, event: Event, color: Int) {
        fill.color = color
        fill.style = Paint.Style.STROKE
        fill.strokeWidth = 1.5f.dp
        canvas.drawCircle(x, y, 5f.dp, fill)
        fill.style = Paint.Style.FILL
        if (event.done) canvas.drawCircle(x, y, 3f.dp, fill)
    }

    private fun blockRect(block: Block, x: Float) {
        val width = columnWidth() - 3f.dp
        val top = yOf(block.start)
        val bottom = maxOf(yOf(block.end), top + SHORTEST_BLOCK.dp)
        rect.set(x + 1f.dp + block.left * width, top + .8f.dp, x + block.right * width, bottom - .8f.dp)
    }

    private fun drawBlock(canvas: Canvas, block: Block, x: Float) {
        blockRect(block, x)
        if (rect.bottom < 0 || rect.top > height || rect.right < 0 || rect.left > width) return
        val lifted = carry?.event?.let { it.id == block.event.id && it.begin == block.event.begin } == true
        paintBlock(canvas, block, if (lifted) .35f else 1f, false)
    }

    private fun paintBlock(canvas: Canvas, block: Block, alpha: Float, strong: Boolean) {
        val event = block.event
        val radius = 5f.dp
        val pending = event.response == Response.PENDING || event.cancelled
        val color = when {
            strong -> 0xFFFFFFFF.toInt()
            pending -> Ui.colors.onPending(event.color)
            else -> Ui.colors.onFill(event.color)
        }.alpha(if (event.done) alpha * .55f else alpha)
        fill.color = when {
            strong -> event.color or 0xFF000000.toInt()
            pending -> Ui.colors.pendingFill
            else -> Ui.colors.fill(event.color)
        }.alpha(alpha)
        canvas.drawRoundRect(rect, radius, radius, fill)
        if (event.response != Response.ACCEPTED && !strong) hatch.draw(canvas, rect, radius, color, alpha)

        val inset: Float
        if (event.reminder) {
            ring(canvas, rect.left + 11f.dp, rect.top + 12f.dp, event, color)
            inset = 21f.dp
        } else {
            fill.color = (if (strong) 0xFFFFFFFF.toInt() else Ui.colors.accent(event.color)).alpha(alpha)
            canvas.drawRoundRect(rect.left + 3f.dp, rect.top + 3f.dp, rect.left + 6f.dp, rect.bottom - 3f.dp, 1.5f.dp, 1.5f.dp, fill)
            inset = 10f.dp
        }
        fit(block, rect.width() - inset - 4f.dp, rect.height())
        title.color = color
        title.isStrikeThruText = event.cancelled || event.done
        detail.color = color
        canvas.save()
        canvas.clipRect(rect)
        val heading = block.title!!
        val snug = rect.height() < heading.height + 8f.dp
        canvas.translate(rect.left + inset, rect.top + if (snug) maxOf(0f, (rect.height() - heading.height) / 2) else 4f.dp)
        heading.draw(canvas)
        canvas.translate(0f, heading.height + 1f.dp)
        block.place?.let {
            it.draw(canvas)
            canvas.translate(0f, it.height + 1f.dp)
        }
        block.time?.draw(canvas)
        canvas.restore()
    }

    /** Lays the text out again only when the block's size has really changed. */
    private fun fit(block: Block, width: Float, height: Float) {
        val size = width.toLong() shl 32 or (height / 8f.dp).toLong()
        if (block.fitted == size) return
        block.fitted = size
        val row = title.fontSpacing
        val room = height - 7f.dp
        val event = block.event
        val lines = (room / row).toInt().coerceIn(1, 6)
        val heading = Texts.wrap(event.title, title, width.toInt(), lines)
        block.title = heading
        var left = room - heading.height
        val small = detail.fontSpacing + 1f.dp
        val place = event.location.lineSequence().firstOrNull().orEmpty()
        block.place = if (place.isNotEmpty() && left >= small) Texts.wrap(place, detail, width.toInt(), 1).also { left -= small } else null
        val time = Texts.time(labels.compactTimeRange(event, event.firstDay(zone)), labels)
        block.time = if (left >= small) Texts.wrap(time, detail, width.toInt(), 1) else null
    }

    private fun drawNow(canvas: Canvas, minutes: Int, x: Float) {
        val y = yOf(minutes)
        nowLine.alpha = 70
        canvas.drawLine(gutter, y, width.toFloat(), y, nowLine)
        nowLine.alpha = 255
        val left = maxOf(gutter, x)
        val right = minOf(width.toFloat(), x + columnWidth())
        if (right > left) canvas.drawLine(left, y, right, y, nowLine)
        fill.color = Ui.colors.tint
        val text = labels.clock(LocalTime.of(minutes / 60, minutes % 60)).let { full ->
            labels.periodMarkers.fold(full) { text, marker -> text.replace(marker, "") }.trim()
        }
        val half = maxOf(nowText.measureText(text) / 2 + 6f.dp, 18f.dp)
        val centre = gutter - half - 2f.dp
        canvas.drawRoundRect(centre - half, y - 9f.dp, centre + half, y + 9f.dp, 9f.dp, 9f.dp, fill)
        canvas.drawText(text, centre, nowText.centered(y), nowText)
    }

    private fun drawCarried(canvas: Canvas) {
        val carry = carry ?: return
        val x = gutter + (carry.day.toEpochDay() - anchor.toEpochDay() - shift) * columnWidth()
        val event = carry.event ?: Event(0, resources.getString(R.string.new_event), 0, 0, false, Ui.colors.blue)
        val at = carry.day.atTime(carry.minute / 60, carry.minute % 60).atZone(zone).toInstant().toEpochMilli()
        val block = Block(event.copy(begin = at, end = at + carry.length * 60_000L), carry.minute, carry.minute + carry.length)
        blockRect(block, x)
        val grow = 1 + .03f * lift.value
        canvas.save()
        canvas.scale(grow, grow, rect.centerX(), rect.centerY())
        paintBlock(canvas, block, .95f, true)
        canvas.restore()
        // The exact start, beside the hours.
        val y = yOf(carry.minute)
        hour.color = Ui.colors.label
        canvas.drawText(":%02d".format(carry.minute % 60), gutter - 6f.dp, hour.centered(y), hour)
        hour.color = Ui.colors.secondary
    }

    // Touch

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (carry == null) pinch.onTouchEvent(event)
        return drag.onTouch(event)
    }

    override fun onTouch(): Boolean {
        val moving = glide.running || !scroller.isFinished
        if (glide.running) glide.stop()
        scroller.forceFinished(true)
        return moving
    }

    override fun onDrag(dx: Float, dy: Float, horizontal: Boolean) {
        if (horizontal) {
            swiping = true
            turn(-dx / columnWidth())
        } else {
            scrollTo(scrollTop - dy)
        }
    }

    override fun onRelease(vx: Float, vy: Float, horizontal: Boolean) {
        if (!horizontal) {
            scroller.fling(0, scrollTop.toInt(), 0, -vy.toInt(), 0, 0, 0, maxScroll().toInt())
            postInvalidateOnAnimation()
            if (shift == 0f) return
        }
        val speed = -vx / columnWidth()
        val at = anchor.toEpochDay() + shift
        val reach = when {
            !horizontal -> at
            vx < -FLICK -> maxOf(at + project(speed), floor(at) + 1)
            vx > FLICK -> minOf(at + project(speed), floor(at))
            else -> at + project(speed)
        }
        // One day at a time with a single column; a flick can cross several when there are more.
        val most = if (columns == 1) 1L else columns.toLong()
        val target = LocalDate.ofEpochDay(reach.roundToInt().toLong().coerceIn(day.toEpochDay() - most, day.toEpochDay() + most))
        val changed = target != day
        day = target
        swiping = true
        glideTo(target, speed)
        if (changed) {
            tick()
            onDay(target)
        }
    }

    private fun columnAt(x: Float): LocalDate? =
        if (x < gutter) null else anchor.plusDays(floor((x - gutter) / columnWidth() + shift).toLong())

    private fun blockAt(x: Float, y: Float): Block? {
        if (y < gridTop()) return null
        val day = columnAt(x) ?: return null
        val left = gutter + (day.toEpochDay() - anchor.toEpochDay() - shift) * columnWidth()
        return layout(day).blocks.lastOrNull {
            blockRect(it, left)
            rect.contains(x, y)
        }
    }

    override fun onTap(x: Float, y: Float) {
        val day = columnAt(x) ?: return
        if (y in headlineHeight..gridTop()) {
            val events = layout(day).allDay
            val left = gutter + (day.toEpochDay() - anchor.toEpochDay() - shift) * columnWidth()
            val hit = events.indices.firstOrNull { chipRect(events.size, it, left) && rect.contains(x, y) } ?: return
            if (hit == lastChip(events.size) && events.size > hit + 1) onMoreAllDay(day) else onEvent(events[hit])
            return
        }
        blockAt(x, y)?.let { onEvent(it.event) }
    }

    override fun onHold(x: Float, y: Float): Boolean {
        if (y < gridTop()) return false
        val day = columnAt(x) ?: return false
        val block = blockAt(x, y)
        val minute = ((y - yOf(0)) / hourHeight * 60).toInt()
        carry = if (block != null) {
            // Only what starts on this day can be picked up; the rest of a long event has no start to move.
            if (block.event.firstDay(zone) != day) return false
            Carry(block.event, day, block.start, maxOf(15, ((block.event.end - block.event.begin) / 60_000).toInt()).coerceAtMost(DayLayout.DAY - 1), (minute - block.start).toFloat())
        } else {
            Carry(null, day, (minute / 15 * 15).coerceIn(0, 23 * 60), 60, 0f)
        }
        thud()
        lift.snapTo(0f)
        lift.animateTo(1f)
        carryX = x
        carryY = y
        postOnAnimation(edge)
        return true
    }

    /** Scrolls while an event is held near the top or bottom. */
    private val edge = object : Runnable {
        override fun run() {
            if (carry == null) return
            val zone = 56f.dp
            val top = gridTop() + zone
            val bottom = height - insetBottom - 70f.dp - zone
            val speed = if (carryY < top) (carryY - top) / zone else if (carryY > bottom) (carryY - bottom) / zone else 0f
            if (speed != 0f) {
                scrollTo(scrollTop + speed.coerceIn(-1.5f, 1.5f) * 9f.dp)
                place()
            }
            postOnAnimation(this)
        }
    }

    override fun onCarry(x: Float, y: Float) {
        carryX = x
        carryY = y
        place()
    }

    private fun place() {
        val carry = carry ?: return
        val minute = (((carryY - yOf(0)) / hourHeight * 60 - carry.grab) / 15).roundToInt() * 15
        val snapped = minute.coerceIn(0, DayLayout.DAY - 15)
        val day = (columnAt(carryX.coerceIn(gutter, width - 1f)) ?: carry.day)
        if (snapped != carry.minute || day != carry.day) tick()
        carry.minute = snapped
        carry.day = day
        invalidate()
    }

    override fun onDrop(cancelled: Boolean) {
        val held = carry ?: return
        carry = null
        lift.snapTo(0f)
        if (cancelled) return
        val event = held.event
        if (event == null) {
            onCreate(held.day, held.minute)
        } else {
            val block = layout(held.day).blocks.find { it.event.id == event.id && it.event.begin == event.begin }
            if (block == null || block.start != held.minute) onMoved(event, held.day, held.minute)
        }
    }

    private fun describe(): List<VirtualNodes.Node> {
        val out = ArrayList<VirtualNodes.Node>()
        for (i in 0 until columns) {
            val at = anchor.plusDays(i.toLong())
            val x = gutter + i * columnWidth()
            val layout = layout(at)
            for (index in layout.allDay.indices) {
                if (!chipRect(layout.allDay.size, index, x)) break
                val event = layout.allDay[index]
                out += VirtualNodes.Node(RectF(rect), "${event.title}, ${resources.getString(R.string.all_day)}") { onEvent(event) }
            }
            for (block in layout.blocks) {
                blockRect(block, x)
                if (rect.bottom < gridTop() || rect.top > height) continue
                out += VirtualNodes.Node(RectF(rect), "${block.event.title}, ${labels.timeRange(block.event, at)}") { onEvent(block.event) }
            }
        }
        return out
    }

    companion object {
        private const val MOST_ROWS = 3
        private const val SHORTEST_BLOCK = 22
        private val LONG_DATE = DateTimeFormatter.ofPattern("d MMM yyyy")
    }
}

