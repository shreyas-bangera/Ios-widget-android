package com.ioswidgets.calendar.app

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import android.widget.FrameLayout
import com.ioswidgets.calendar.CalendarRepository
import com.ioswidgets.calendar.Prefs
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId

enum class DayStyle { SINGLE, MULTI, LIST }

/** The week strip with a timeline or a list of events below it. */
@SuppressLint("ViewConstructor")
class DayScreen(context: Context, store: EventStore, private val prefs: Prefs, weekStart: DayOfWeek) : FrameLayout(context) {
    val strip = WeekStrip(context, weekStart)
    val timeline = TimelineView(context, store)
    val feed: Feed
    private val body = FrameLayout(context)
    var onDay: (LocalDate) -> Unit = {}

    var day: LocalDate = LocalDate.now()
        private set
    var style = DayStyle.entries[prefs.dayStyle.coerceIn(0, 2)]
        private set

    private val swap = Spring(if (style == DayStyle.LIST) 1f else 0f, response = .3f) {
        timeline.alpha = 1 - it
        feed.alpha = it
        timeline.visibility = if (it >= 1f) INVISIBLE else VISIBLE
        feed.visibility = if (it <= 0f) INVISIBLE else VISIBLE
    }

    init {
        val repository = CalendarRepository(context, prefs)
        feed = Feed(context, store) { from, to -> repository.events(from, to, ZoneId.systemDefault()) }
        body.addView(timeline, LayoutParams(MATCH, MATCH))
        body.addView(feed, LayoutParams(MATCH, MATCH))
        addView(body, LayoutParams(MATCH, MATCH))
        addView(strip, LayoutParams(MATCH, MonthView.STRIP.toInt()))
        swap.snapTo(swap.value)

        timeline.hourHeight = prefs.hourHeight.toFloat().dp
        timeline.onHourHeight = { prefs.hourHeight = it }
        timeline.onSwipe = strip::follow
        timeline.onDay = ::moved
        timeline.onMoreAllDay = {
            show(it, false)
            choose(DayStyle.LIST)
        }
        feed.onDay = {
            strip.moveTo(it, true)
            moved(it)
        }
        strip.onPick = { picked, _ -> show(picked, true) }
    }

    fun insets(top: Int, bottom: Int) {
        val stripTop = top + MonthView.BAR.toInt()
        (strip.layoutParams as LayoutParams).topMargin = stripTop
        (body.layoutParams as LayoutParams).topMargin = stripTop + MonthView.STRIP.toInt()
        timeline.insetBottom = bottom
        feed.setPadding(0, 0, 0, bottom + 72.dp)
        requestLayout()
    }

    private fun moved(to: LocalDate) {
        day = to
        onDay(to)
    }

    fun show(to: LocalDate, animate: Boolean) {
        strip.moveTo(to, animate)
        if (animate && style != DayStyle.LIST) timeline.animateTo(to) else timeline.show(to)
        if (style == DayStyle.LIST) feed.show(to)
        moved(to)
    }

    fun choose(next: DayStyle) {
        if (next == style) return
        style = next
        prefs.dayStyle = next.ordinal
        fitColumns(width)
        if (next == DayStyle.LIST) feed.show(day) else timeline.show(day)
        swap.animateTo(if (next == DayStyle.LIST) 1f else 0f)
    }

    private fun fitColumns(width: Int) {
        timeline.columns = if (style != DayStyle.MULTI) 1 else if (width > 600.dp) 7 else 2
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fitColumns(w)
    }

    fun changed() = timeline.changed()

    fun stale() {
        if (style == DayStyle.LIST) feed.reload()
    }

    fun refreshToday() {
        strip.refreshToday()
        timeline.invalidate()
        feed.invalidateViews()
    }

    /** 0 while the month is showing and 1 when this screen has fully taken over from it. */
    fun reveal(amount: Float, travel: Float) {
        strip.visibility = if (amount >= 1f) VISIBLE else INVISIBLE
        body.alpha = ramp(amount, .2f, .85f)
        body.translationY = (1 - amount) * travel // Hangs from the week as it moves.
        visibility = if (body.alpha <= 0f) View.INVISIBLE else View.VISIBLE
    }

    fun openAt(to: LocalDate) {
        show(to, false)
        if (style != DayStyle.LIST) timeline.startAtUsefulHour()
    }
}

