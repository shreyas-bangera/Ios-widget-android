package com.ioswidgets.calendar.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.StaticLayout
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.ListView
import com.ioswidgets.calendar.Event
import com.ioswidgets.calendar.Face
import com.ioswidgets.calendar.Labels
import com.ioswidgets.calendar.R
import com.ioswidgets.calendar.Response
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

sealed interface Item {
    data class Day(val date: LocalDate) : Item
    data class Entry(val event: Event, val date: LocalDate) : Item
    data class Note(val text: String) : Item
}

/** Days with their events, drawn one row at a time and recycled as they scroll. */
@SuppressLint("ViewConstructor")
open class EventList(context: Context) : ListView(context) {
    var onEvent: (Event) -> Unit = {}
    var onTick: (Event) -> Unit = {}
    protected var items: List<Item> = emptyList()
        private set
    private val labels = Labels(context, ZoneId.systemDefault())

    private val rows = object : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getViewTypeCount() = 2
        override fun getItemViewType(position: Int) = if (items[position] is Item.Entry) 0 else 1
        override fun areAllItemsEnabled() = false
        override fun isEnabled(position: Int) = items[position] is Item.Entry

        override fun getView(position: Int, old: View?, parent: ViewGroup): View = when (val item = items[position]) {
            is Item.Entry -> ((old as? EventRow) ?: EventRow(context, labels) { onTick(it) }).apply {
                bind(item.event, item.date, items.getOrNull(position + 1).let { it is Item.Entry && it.event.allDay && item.event.allDay })
            }
            is Item.Day -> ((old as? DayRow) ?: DayRow(context)).apply { bind(item.date) }
            is Item.Note -> ((old as? DayRow) ?: DayRow(context)).apply { bind(item.text) }
        }
    }

    init {
        divider = null
        selector = android.graphics.drawable.ColorDrawable(0)
        clipToPadding = false
        isVerticalScrollBarEnabled = false
        adapter = rows
        setOnItemClickListener { _, view, position, _ ->
            (items.getOrNull(position) as? Item.Entry)?.let {
                view.tick()
                onEvent(it.event)
            }
        }
    }

    fun submit(next: List<Item>) {
        items = next
        rows.notifyDataSetChanged()
    }
}

/** A day's heading, or a quiet line of text. */
@SuppressLint("ViewConstructor")
class DayRow(context: Context) : View(context) {
    private val paint = Ui.text(Face.SEMIBOLD, 16f)
    private val line = Ui.stroke(Ui.colors.line, .6f)
    private val format = DateTimeFormatter.ofPattern("EEEE – d MMM", locale())
    private var text = ""
    private var note = false

    init {
        paint.textSize = Ui.sp(16f)
    }

    private fun locale(): Locale = resources.configuration.locales[0]

    fun bind(day: LocalDate) {
        val now = LocalDate.now()
        text = format.format(day) + if (day.year == now.year) "" else " ${day.year}"
        note = false
        paint.typeface = Ui.face(Face.SEMIBOLD)
        paint.color = if (day == now) Ui.colors.red else Ui.colors.label
        contentDescription = text
        requestLayout()
        invalidate()
    }

    fun bind(message: String) {
        text = message
        note = true
        paint.typeface = Ui.face(Face.REGULAR)
        paint.color = Ui.colors.secondary
        contentDescription = text
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) =
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), if (note) 60.dp else 54.dp)

    override fun onDraw(canvas: Canvas) {
        if (note) {
            canvas.drawText(text, (width - paint.measureText(text)) / 2, paint.centered(height / 2f), paint)
        } else {
            canvas.drawText(text, 18f.dp, paint.centered(height - 18f.dp), paint)
            canvas.drawLine(18f.dp, height - 1f, width - 18f.dp, height - 1f, line)
        }
    }
}

@SuppressLint("ViewConstructor")
class EventRow(context: Context, private val labels: Labels, private val onTick: (Event) -> Unit) : View(context) {
    private val title = Ui.text(Face.SEMIBOLD, 16f)
    private val detail = Ui.text(Face.REGULAR, 13.5f)
    private val time = Ui.text(Face.MEDIUM, 14.5f, align = Paint.Align.LEFT)
    private val fill = Ui.fill(0)
    private val line = Ui.stroke(Ui.colors.line, .6f)
    private val hatch = Hatch()
    private val rect = RectF()

    private lateinit var event: Event
    private var followed = false
    private var heading = ""
    private var place = ""
    private var from: StaticLayout? = null
    private var to: StaticLayout? = null
    private var fitted = 0

    init {
        title.textSize = Ui.sp(16f)
        detail.textSize = Ui.sp(13.5f)
        time.textSize = Ui.sp(14.5f)
    }

    fun bind(event: Event, day: LocalDate, followed: Boolean) {
        val zone = ZoneId.systemDefault()
        this.event = event
        this.followed = followed
        val whole = event.fills(day, zone)
        fun text(value: String) = Texts.wrap(Texts.time(value, labels), time, 120.dp, 1)
        if (whole) {
            from = text(resources.getString(R.string.all_day_gutter))
            to = null
        } else {
            from = text(if (event.firstDay(zone) < day) "…" else labels.tight(event.begin))
            to = when {
                event.reminder || event.end <= event.begin -> null
                event.lastDay(zone) > day -> text("…")
                else -> text(labels.tight(event.end))
            }
        }
        place = event.location.lineSequence().firstOrNull().orEmpty()
        fitted = 0
        contentDescription = listOf(event.title, labels.timeRange(event, day), place).filter { it.isNotEmpty() }.joinToString()
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) = setMeasuredDimension(
        MeasureSpec.getSize(widthSpec), (if (to == null) Ui.sp(24f) + 22f.dp else Ui.sp(40f) + 22f.dp).toInt(),
    )

    override fun onDraw(canvas: Canvas) {
        val right = width - 18f.dp
        val room = right - 8f.dp - 52f.dp - (from!!.getLineWidth(0).coerceAtLeast(to?.getLineWidth(0) ?: 0f)) - 12f.dp
        if (fitted != room.toInt()) {
            fitted = room.toInt()
            heading = Texts.cut(event.title, title, room)
            place = Texts.cut(place, detail, room)
        }
        if (to == null) drawPlain(canvas, right) else drawTimed(canvas, right)
    }

    private fun drawTime(canvas: Canvas, layout: StaticLayout, right: Float, y: Float, color: Int) {
        layout.paint.color = color
        canvas.save()
        canvas.translate(right - layout.getLineWidth(0), y - layout.height / 2f)
        layout.draw(canvas)
        canvas.restore()
    }

    /** All-day events and reminders: a round mark, the title and nothing behind them. */
    private fun drawPlain(canvas: Canvas, right: Float) {
        val y = height / 2f
        val mark = 29f.dp
        fill.color = Ui.colors.accent(event.color)
        if (event.reminder) {
            fill.style = Paint.Style.STROKE
            fill.strokeWidth = 1.8f.dp
            canvas.drawCircle(mark, y, 9.5f.dp, fill)
            fill.style = Paint.Style.FILL
            if (event.done) canvas.drawCircle(mark, y, 6f.dp, fill)
        } else {
            canvas.drawCircle(mark, y, 10f.dp, fill)
            fill.color = Ui.colors.background
            canvas.drawRoundRect(mark - 4.6f.dp, y - 4.4f.dp, mark + 4.6f.dp, y + 4.6f.dp, 2f.dp, 2f.dp, fill)
            fill.color = Ui.colors.accent(event.color)
            canvas.drawRect(mark - 3.2f.dp, y - 1.2f.dp, mark + 3.2f.dp, y + 3.2f.dp, fill)
        }
        title.color = if (event.done) Ui.colors.secondary else Ui.colors.label
        title.isStrikeThruText = event.done || event.cancelled
        canvas.drawText(heading, 48f.dp, title.centered(y), title)
        drawTime(canvas, from!!, right, y, Ui.colors.secondary)
        if (followed) canvas.drawLine(48f.dp, height - 1f, right, height - 1f, line)
    }

    private fun drawTimed(canvas: Canvas, right: Float) {
        rect.set(14f.dp, 2f.dp, width - 14f.dp, height - 2f.dp)
        val pending = event.response == Response.PENDING || event.cancelled
        val color = if (pending) Ui.colors.label else Ui.colors.onFill(event.color)
        fill.color = if (pending) Ui.colors.pendingFill else Ui.colors.fill(event.color)
        canvas.drawRoundRect(rect, 9f.dp, 9f.dp, fill)
        if (event.response != Response.ACCEPTED) hatch.draw(canvas, rect, 9f.dp, if (pending) Ui.colors.onPending(event.color) else color, 1f)
        fill.color = Ui.colors.accent(event.color)
        canvas.drawRoundRect(20f.dp, 8f.dp, 24f.dp, height - 8f.dp, 2f.dp, 2f.dp, fill)
        val upper = height / 2f - Ui.sp(10f)
        val lower = height / 2f + Ui.sp(10f)
        title.color = color
        title.isStrikeThruText = event.cancelled
        canvas.drawText(heading, 34f.dp, title.centered(if (place.isEmpty()) height / 2f else upper), title)
        detail.color = color.alpha(.8f)
        if (place.isNotEmpty()) canvas.drawText(place, 34f.dp, detail.centered(lower), detail)
        drawTime(canvas, from!!, right - 6f.dp, upper, color)
        drawTime(canvas, to!!, right - 6f.dp, lower, color.alpha(.75f))
    }

    /** The ring on a reminder is its own target; the rest of the row belongs to the list. */
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(touch: MotionEvent): Boolean {
        if (!event.reminder || touch.x > 52f.dp && touch.actionMasked == MotionEvent.ACTION_DOWN) return false
        if (touch.actionMasked == MotionEvent.ACTION_UP) {
            confirm()
            onTick(event)
        }
        return true
    }
}

/** The day view's List style: every day with something in it, loading further as it is scrolled. */
@SuppressLint("ViewConstructor")
class Feed(context: Context, private val store: EventStore, private val load: (LocalDate, LocalDate) -> List<Event>) : EventList(context) {
    var onDay: (LocalDate) -> Unit = {}
    private var from = LocalDate.now()
    private var to = from
    private var target = from
    private var busy = false
    private var jump = false
    private var reported: LocalDate? = null

    init {
        setOnScrollListener(object : OnScrollListener {
            private var touched = false
            override fun onScrollStateChanged(view: AbsListView, state: Int) {
                touched = state != OnScrollListener.SCROLL_STATE_IDLE
            }

            override fun onScroll(view: AbsListView, first: Int, visible: Int, total: Int) {
                if (total == 0 || visible == 0 || busy) return
                if (touched) dayAt(first)?.takeIf { it != reported }?.let {
                    reported = it
                    onDay(it)
                }
                if (first + visible >= total - 4 && to < LocalDate.now().plusYears(8)) fetch(from, to.plusMonths(6))
                else if (first < 3 && touched && from > LocalDate.now().minusYears(8)) fetch(from.minusMonths(4), to)
            }
        })
    }

    private fun dayAt(position: Int): LocalDate? = when (val item = items.getOrNull(position)) {
        is Item.Day -> item.date
        is Item.Entry -> item.date
        else -> null
    }

    fun show(day: LocalDate) {
        target = day
        jump = true
        if (items.isNotEmpty() && day in from..to && items.any { it is Item.Day && it.date == day }) land() else fetch(day.minusMonths(1), day.plusMonths(4))
    }

    fun reload() {
        if (items.isNotEmpty()) fetch(from, to)
    }

    private fun land() {
        jump = false
        reported = target
        val at = items.indexOfFirst { it is Item.Day && it.date >= target }
        if (at >= 0) setSelectionFromTop(at, 0)
    }

    private fun fetch(first: LocalDate, last: LocalDate) {
        busy = true
        val keep = target
        store.fetch({ group(load(first, last), first, last, keep) }) { result ->
            busy = false
            val next = result.getOrNull() ?: return@fetch
            val top = items.getOrNull(firstVisiblePosition)
            val shift = getChildAt(0)?.top ?: 0
            from = first
            to = last
            submit(next)
            if (jump) land() else {
                val at = next.indexOf(top)
                if (at >= 0) setSelectionFromTop(at, shift - paddingTop)
            }
        }
    }

    private fun group(events: List<Event>, first: LocalDate, last: LocalDate, keep: LocalDate): List<Item> {
        val zone = ZoneId.systemDefault()
        val days = java.util.TreeMap<LocalDate, MutableList<Event>>()
        days[LocalDate.now()] = ArrayList()
        days[keep] = ArrayList()
        for (event in events) {
            var day = maxOf(event.firstDay(zone), first)
            val end = minOf(event.lastDay(zone), last)
            while (day <= end) {
                days.getOrPut(day) { ArrayList() } += event
                day = day.plusDays(1)
            }
        }
        return days.flatMap { (day, list) ->
            listOf(Item.Day(day)) + list.sortedWith(compareBy({ !it.fills(day, zone) }, { it.begin }, { it.title })).map { Item.Entry(it, day) }
        }
    }
}
