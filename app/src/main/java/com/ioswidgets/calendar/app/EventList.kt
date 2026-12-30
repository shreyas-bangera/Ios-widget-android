package com.ioswidgets.calendar.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.text.StaticLayout
import android.text.TextPaint
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.ListView
import com.ioswidgets.calendar.Event
import com.ioswidgets.calendar.Face
import com.ioswidgets.calendar.Kind
import com.ioswidgets.calendar.Labels
import com.ioswidgets.calendar.Looks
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

    /** Set where tapping a day's heading leads somewhere. */
    var onOpenDay: ((LocalDate) -> Unit)? = null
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
        override fun isEnabled(position: Int) = items[position].let { it is Item.Entry || it is Item.Day && onOpenDay != null }

        override fun getView(position: Int, old: View?, parent: ViewGroup): View = when (val item = items[position]) {
            is Item.Entry -> ((old as? EventRow) ?: EventRow(context, labels) { onTick(it) }).apply {
                bind(item.event, item.date)
            }
            is Item.Day -> ((old as? DayRow) ?: DayRow(context)).apply { bind(item.date, onOpenDay != null) }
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
            view.tick()
            when (val item = items.getOrNull(position)) {
                is Item.Entry -> onEvent(item.event)
                is Item.Day -> onOpenDay?.invoke(item.date)
                else -> Unit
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
    private val paint = Ui.text(Face.SEMIBOLD, 17f)
    private val line = Ui.stroke(Ui.colors.line, .6f)
    private val arrow = Ui.stroke(Ui.colors.tertiary, 2f).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val format = DateTimeFormatter.ofPattern("EEEE, d MMMM", locale())
    private var text = ""
    private var note = false
    private var opens = false

    init {
        paint.textSize = Ui.sp(17f)
    }

    private fun locale(): Locale = resources.configuration.locales[0]

    fun bind(day: LocalDate, opens: Boolean) {
        val now = LocalDate.now()
        show(format.format(day) + if (day.year == now.year) "" else " ${day.year}", Face.SEMIBOLD, if (day == now) Ui.colors.tint else Ui.colors.label)
        this.opens = opens
        note = false
    }

    fun bind(message: String) {
        show(message, Face.REGULAR, Ui.colors.secondary)
        note = true
    }

    private fun show(text: String, face: Face, color: Int) {
        this.text = text
        paint.typeface = Ui.face(face)
        paint.color = color
        contentDescription = text
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) =
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), if (note) 60.dp else 48.dp)

    override fun onDraw(canvas: Canvas) {
        if (note) {
            canvas.drawText(text, (width - paint.measureText(text)) / 2, paint.centered(height / 2f), paint)
            return
        }
        if (opens) canvas.drawLine(18f.dp, 2f.dp, width - 18f.dp, 2f.dp, line) // Below the month grid.
        val y = height / 2f + 2f.dp
        canvas.drawText(text, 18f.dp, paint.centered(y), paint)
        if (opens) {
            val x = 18f.dp + paint.measureText(text) + 12f.dp
            canvas.drawLine(x, y - 5f.dp, x + 5f.dp, y, arrow)
            canvas.drawLine(x + 5f.dp, y, x, y + 5f.dp, arrow)
        }
    }
}

/** An event as a card in its own colour: icon, title, place and time. */
@SuppressLint("ViewConstructor")
class EventRow(context: Context, private val labels: Labels, private val onTick: (Event) -> Unit) : View(context) {
    private val title = Ui.text(Face.SEMIBOLD, 17f)
    private val detail = Ui.text(Face.REGULAR, 13.5f, Ui.colors.secondary)
    private val time = Ui.text(Face.REGULAR, 15.5f)
    private val later = Ui.text(Face.REGULAR, 13f)
    private val fill = Ui.fill(0)
    private val edge = Ui.stroke(0, .8f)
    private val hatch = Hatch()
    private val rect = RectF()
    private val looks = Looks(context)

    private lateinit var event: Event
    private var icon: Drawable? = null
    private var heading = ""
    private var place = ""
    private var from: StaticLayout? = null
    private var to: StaticLayout? = null
    private var fitted = 0

    init {
        title.textSize = Ui.sp(17f)
        detail.textSize = Ui.sp(13.5f)
        time.textSize = Ui.sp(15.5f)
        later.textSize = Ui.sp(13f)
        time.color = Ui.colors.label.alpha(.82f)
        later.color = Ui.colors.secondary
    }

    fun bind(event: Event, day: LocalDate) {
        val zone = ZoneId.systemDefault()
        this.event = event
        icon = context.getDrawable((looks.of(event.id).kind ?: Kind.of(event)).icon)!!.mutate().apply { setTint(0xFFFFFFFF.toInt()) }
        fun text(value: String, paint: TextPaint) = Texts.wrap(Texts.time(value, labels), paint, 130.dp, 1)
        val whole = event.fills(day, zone)
        from = text(if (whole) resources.getString(R.string.all_day) else if (event.firstDay(zone) < day) "…" else labels.tight(event.begin), time)
        to = when {
            whole || event.reminder || event.end <= event.begin -> null
            event.lastDay(zone) > day -> text("…", later)
            else -> text(labels.tight(event.end), later)
        }
        // A bare link says less than what it is for.
        place = event.location.lineSequence().firstOrNull().orEmpty().let {
            if (!it.startsWith("http")) it else if (event.videoUrl != null) resources.getString(R.string.video_call) else it.substringAfter("://")
        }
        fitted = 0
        contentDescription = listOf(event.title, labels.timeRange(event, day), place).filter { it.isNotEmpty() }.joinToString()
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) =
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), maxOf(65f.dp, Ui.sp(38f) + 24f.dp).toInt())

    override fun onDraw(canvas: Canvas) {
        rect.set(16f.dp, 4f.dp, width - 16f.dp, height - 4f.dp)
        val right = rect.right - 15f.dp
        val start = rect.left + 66f.dp
        val room = right - start - maxOf(from!!.getLineWidth(0), to?.getLineWidth(0) ?: 0f) - 12f.dp
        if (fitted != room.toInt()) {
            fitted = room.toInt()
            heading = Texts.cut(event.title, title, room)
            place = Texts.cut(place, detail, room)
        }
        val pending = event.response == Response.PENDING || event.cancelled
        val radius = 15f.dp
        fill.color = if (pending) Ui.colors.pendingFill else Ui.colors.card(event.color)
        canvas.drawRoundRect(rect, radius, radius, fill)
        if (event.response != Response.ACCEPTED) hatch.draw(canvas, rect, radius, Ui.colors.onPending(event.color), 1f)
        edge.color = Ui.colors.cardEdge(event.color)
        canvas.drawRoundRect(rect, radius, radius, edge)

        val y = height / 2f
        val x = rect.left + 34f.dp
        if (event.reminder) drawTick(canvas, x, y) else drawTile(canvas, x, y, if (pending) .55f else 1f)

        val upper = y - Ui.sp(9.5f)
        val lower = y + Ui.sp(10.5f)
        title.color = if (event.done || pending) Ui.colors.secondary else Ui.colors.label
        title.isStrikeThruText = event.done || event.cancelled
        canvas.drawText(heading, start, title.centered(if (place.isEmpty()) y else upper), title)
        if (place.isNotEmpty()) canvas.drawText(place, start, detail.centered(lower), detail)
        drawTime(canvas, from!!, right, if (to == null) y else upper)
        to?.let { drawTime(canvas, it, right, lower) }
    }

    private fun drawTile(canvas: Canvas, x: Float, y: Float, alpha: Float) {
        val half = 19f.dp
        fill.color = Ui.colors.tile(event.color).alpha(alpha)
        canvas.drawRoundRect(x - half, y - half, x + half, y + half, 11f.dp, 11f.dp, fill)
        icon?.apply {
            val size = 12f.dp
            setBounds((x - size).toInt(), (y - size).toInt(), (x + size).toInt(), (y + size).toInt())
            draw(canvas)
        }
    }

    private fun drawTick(canvas: Canvas, x: Float, y: Float) {
        fill.color = Ui.colors.accent(event.color)
        fill.style = Paint.Style.STROKE
        fill.strokeWidth = 2f.dp
        canvas.drawCircle(x, y, 11f.dp, fill)
        fill.style = Paint.Style.FILL
        if (event.done) canvas.drawCircle(x, y, 7f.dp, fill)
    }

    private fun drawTime(canvas: Canvas, layout: StaticLayout, right: Float, y: Float) {
        canvas.save()
        canvas.translate(right - layout.getLineWidth(0), y - layout.height / 2f)
        layout.draw(canvas)
        canvas.restore()
    }

    /** The ring on a reminder is its own target; the rest of the row belongs to the list. */
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(touch: MotionEvent): Boolean {
        if (!event.reminder || touch.x > 76f.dp && touch.actionMasked == MotionEvent.ACTION_DOWN) return false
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
