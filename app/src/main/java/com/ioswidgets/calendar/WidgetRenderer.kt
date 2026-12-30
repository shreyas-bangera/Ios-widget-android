package com.ioswidgets.calendar

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.SpannableString
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import com.ioswidgets.calendar.app.CalendarActivity
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** Builds the two widgets. Sizes are in dp and mirror the fixed heights in the layout files. */
class WidgetRenderer(
    private val context: Context,
    theme: Theme,
    private val now: Long = System.currentTimeMillis(),
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val labels: Labels = Labels(context, zone),
    private val weekStart: DayOfWeek = DayOfWeek.MONDAY,
) {
    private val painter = Painter(context, theme)
    private val accent = Prefs(context).accent.let { if (it == Accent.RED) Palette.red else it.tone }
    private val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()

    /** Large widget: date header, week strip, then as many events as fit. */
    fun agenda(state: CalendarState, day: LocalDate, size: SizeF, widgetId: Int): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_agenda)
        val width = size.width - AGENDA_SIDES
        painter.tint(views, android.R.id.background, Palette.card)

        val numberWidth =
            painter.text(views, R.id.day_number, labels.number(day), Face.DISPLAY_BOLD, 44f, Palette.ink, tracking = .05f)
        val headerWidth = width - numberWidth - 14 - 56
        painter.text(views, R.id.month, labels.month(day), Face.MEDIUM, 17f, Palette.ink, headerWidth)
        val subtitle = labels.subtitle(day, today).takeIf { painter.fits(it, Face.REGULAR, 17f, headerWidth) }
            ?: labels.subtitle(day, today, short = true)
        painter.text(views, R.id.subtitle, subtitle, Face.REGULAR, 17f, Palette.secondary, headerWidth)
        for (id in listOf(R.id.root, R.id.header)) views.setOnClickPendingIntent(id, openDay(day))

        painter.tint(views, R.id.add_outline, Palette.outline)
        painter.tint(views, R.id.add_icon, Palette.icon)
        views.setContentDescription(R.id.add, context.getString(R.string.add_event))
        views.setOnClickPendingIntent(R.id.add, addEvent(day))

        // Short widgets trade the week strip for events.
        val showWeek = size.height >= 230
        views.setViewVisibility(R.id.week, if (showWeek) View.VISIBLE else View.GONE)
        if (showWeek) week(views, day, width, widgetId)
        painter.tint(views, R.id.divider, Palette.divider)

        val space = size.height - (if (showWeek) 169 else 101) - 8
        views.removeAllViews(R.id.events)
        when (state) {
            is CalendarState.Ready -> agendaEvents(views, state.events, day, width, space)
            else -> setUp(views, state, width)
        }
        return views
    }

    private fun week(views: RemoteViews, selected: LocalDate, width: Float, widgetId: Int) {
        views.removeAllViews(R.id.week)
        val pitch = (width + 6) / 7
        val first = selected.with(TemporalAdjusters.previousOrSame(weekStart))
        for (offset in 0L..6L) {
            val day = first.plusDays(offset)
            val cell = RemoteViews(context.packageName, R.layout.widget_week_cell)
            val tone = if (day.dayOfWeek >= DayOfWeek.SATURDAY) Palette.weekend else Palette.ink
            painter.text(cell, R.id.weekday, labels.shortWeekday(day), Face.MEDIUM, 12.5f, tone, pitch, .02f)
            val dateTone = when (day) {
                selected -> Palette.onBlue
                today -> Palette.blue
                else -> tone
            }
            painter.text(cell, R.id.date, labels.number(day), Face.MEDIUM, 17f, dateTone, pitch)
            if (day == selected) {
                cell.setViewVisibility(R.id.pill, View.VISIBLE)
                painter.pill(cell, R.id.pill, minOf(39f, pitch - 3), 28f, Palette.blue)
            }
            cell.setOnClickPendingIntent(R.id.cell, selectDay(day, widgetId))
            views.addView(R.id.week, cell)
        }
    }

    private fun agendaEvents(views: RemoteViews, all: List<Event>, day: LocalDate, width: Float, space: Float) {
        val events = Agenda.eventsFor(all, day, now, zone)
        if (events.isEmpty()) {
            val hadEvents = all.any { it.isOn(day, zone) }
            line(views, if (hadEvents) R.string.no_more_events else R.string.no_events, 15f, width)
            return
        }
        // The last row needs only its text height, not the gap below it.
        val shown = events.take(((space + 13) / 52).toInt().coerceAtLeast(1))
        val next = events.firstOrNull { !it.allDay && it.begin > now }
        for (event in shown) {
            val row = RemoteViews(context.packageName, R.layout.widget_event_row)
            val textWidth = width - 18 - if (event.videoUrl != null) 48 else 0
            painter.tint(row, R.id.bar, Palette.event(event.color))
            val timeWidth = painter.text(
                row, R.id.time, labels.timeRange(event, day), Face.REGULAR, 15f, Palette.secondary, textWidth,
            )
            val room = textWidth - timeWidth - 16
            val status = when {
                day != today || event.fills(day, zone) -> null
                Agenda.isOngoing(event, now) -> context.getString(R.string.now)
                event == next -> Agenda.minutesUntil(event, now)
                    ?.let { minutes ->
                        context.resources.getQuantityString(R.plurals.in_minutes, minutes, minutes)
                            .takeIf { painter.fits(it, Face.ITALIC, 15f, room) } ?: context.getString(R.string.in_minutes_short, minutes)
                    }
                else -> null
            }
            if (status != null && room > 24) {
                painter.text(row, R.id.countdown, status, Face.ITALIC, 15f, Palette.secondary, room)
            }
            painter.text(row, R.id.title, event.title, Face.SEMIBOLD, 17f, Palette.ink, textWidth)
            event.videoUrl?.let {
                row.setViewVisibility(R.id.video, View.VISIBLE)
                painter.tint(row, R.id.video_outline, Palette.outline)
                painter.tint(row, R.id.video_icon, Palette.weekend)
                row.setContentDescription(R.id.video, context.getString(R.string.join_call))
                row.setOnClickPendingIntent(R.id.video, activity(Intent(Intent.ACTION_VIEW, Uri.parse(it))))
            }
            row.setOnClickPendingIntent(R.id.row, openEvent(event))
            views.addView(R.id.events, row)
        }
        val hidden = events.size - shown.size
        if (hidden > 0 && space - shown.size * 52 >= 17) more(views, hidden, 14f, width)
    }

    /** Small widget: today's date, all-day summary, then upcoming events as tinted blocks. */
    fun upNext(state: CalendarState, size: SizeF): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_upnext)
        val width = size.width - UPNEXT_SIDES
        painter.tint(views, android.R.id.background, Palette.card)
        painter.text(
            views, R.id.weekday, labels.weekday(today).uppercase(), Face.SEMIBOLD, 11.5f, accent, width, .01f,
        )
        painter.text(views, R.id.day_number, labels.number(today), Face.DISPLAY, 34f, Palette.number)
        views.setOnClickPendingIntent(R.id.root, openDay(today))

        views.removeAllViews(R.id.events)
        if (state !is CalendarState.Ready) {
            setUp(views, state, width)
            return views
        }
        val events = Agenda.eventsFor(state.events, today, now, zone)
        if (events.isEmpty()) {
            val hadEvents = state.events.any { it.isOn(today, zone) }
            line(views, if (hadEvents) R.string.no_more_events else R.string.no_events, 13f, width)
            return views
        }

        var space = size.height - 77 - 10
        val (allDay, timed) = events.partition { it.fills(today, zone) }
        if (allDay.isNotEmpty()) {
            val row = RemoteViews(context.packageName, R.layout.widget_all_day)
            val single = allDay.singleOrNull()
            val room = width - 28
            val title = single?.title
                ?: context.resources.getQuantityString(R.plurals.all_day_events, allDay.size, allDay.size)
                    .takeIf { painter.fits(it, Face.SEMIBOLD, 11.5f, room) } ?: context.getString(R.string.all_day_short, allDay.size)
            val color = single?.color ?: Palette.blue.dark
            painter.tint(row, R.id.pill, Palette.wash(color))
            painter.tint(row, R.id.icon, Palette.vivid(color))
            painter.tint(row, R.id.star, Palette.star)
            painter.text(
                row, R.id.title, title, Face.SEMIBOLD, painter.fitting(title, Face.SEMIBOLD, 13f, 11.5f, room), Palette.vivid(color), room,
            )
            if (single != null) row.setOnClickPendingIntent(R.id.row, openEvent(single))
            views.addView(R.id.events, row)
            space -= 24
        }
        val fits = ((space + 4) / 38).toInt().coerceAtLeast(if (allDay.isEmpty()) 1 else 0)
        for (event in timed.take(fits)) views.addView(R.id.events, chip(event, width))
        val hidden = timed.size - fits
        if (hidden > 0 && space - fits * 38 >= 14) more(views, hidden, 12f, width)
        return views
    }

    private fun chip(event: Event, width: Float): RemoteViews {
        val chip = RemoteViews(context.packageName, R.layout.widget_event_chip)
        painter.tint(chip, R.id.chip, Palette.wash(event.color))
        painter.tint(chip, R.id.bar, Palette.vivid(event.color))
        painter.text(
            chip, R.id.title, event.title, Face.SEMIBOLD, 12.5f, Palette.vivid(event.color), width - 13,
        )
        painter.text(
            chip, R.id.time, smallPeriods(labels.compactTimeRange(event, today)),
            Face.REGULAR, 12f, Palette.vivid(event.color), width - 13,
        )
        chip.setOnClickPendingIntent(R.id.row, openEvent(event))
        return chip
    }

    private fun smallPeriods(time: String): CharSequence {
        val text = SpannableString(time)
        for (marker in labels.periodMarkers) {
            var at = time.indexOf(marker)
            while (at >= 0) {
                text.setSpan(RelativeSizeSpan(.8f), at, at + marker.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                at = time.indexOf(marker, at + marker.length)
            }
        }
        return text
    }

    private fun setUp(views: RemoteViews, state: CalendarState, width: Float) {
        val message = if (state == CalendarState.NeedsAccount) R.string.need_account else R.string.need_permission
        val open = activity(CalendarActivity.setUp(context))
        for (text in listOf(message, R.string.tap_to_set_up)) {
            val row = RemoteViews(context.packageName, R.layout.widget_line)
            val heading = text == message
            painter.text(
                row, R.id.line, context.getString(text), if (heading) Face.SEMIBOLD else Face.REGULAR,
                13f, if (heading) Palette.ink else Palette.secondary, width,
            )
            views.addView(R.id.events, row)
        }
        views.setOnClickPendingIntent(R.id.root, open)
        views.setOnClickPendingIntent(R.id.events, open)
    }

    private fun line(views: RemoteViews, text: Int, size: Float, width: Float) =
        line(views, context.getString(text), size, width)

    private fun more(views: RemoteViews, count: Int, size: Float, width: Float) =
        line(views, context.getString(R.string.more_events, count), size, width)

    private fun line(views: RemoteViews, text: String, size: Float, width: Float) {
        val row = RemoteViews(context.packageName, R.layout.widget_line)
        painter.text(row, R.id.line, text, Face.REGULAR, size, Palette.secondary, width)
        views.addView(R.id.events, row)
    }

    private fun openDay(day: LocalDate): PendingIntent =
        activity(CalendarActivity.fromWidget(CalendarActivity.showDay(context, day)), requestCode = day.toEpochDay().toInt())

    private fun addEvent(day: LocalDate): PendingIntent =
        activity(CalendarActivity.newEvent(context, day), requestCode = day.toEpochDay().toInt())

    private fun openEvent(event: Event): PendingIntent =
        activity(CalendarActivity.fromWidget(CalendarActivity.showEvent(context, event)), requestCode = event.begin.hashCode())

    private fun activity(intent: Intent, requestCode: Int = 0): PendingIntent = PendingIntent.getActivity(
        context, requestCode, intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun selectDay(day: LocalDate, widgetId: Int): PendingIntent {
        val intent = Intent(context, AgendaWidget::class.java)
            .setAction(AgendaWidget.ACTION_SELECT_DAY)
            .setData(Uri.parse("widget://$widgetId/${day.toEpochDay()}"))
        return PendingIntent.getBroadcast(
            context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private companion object {
        const val AGENDA_SIDES = 41
        const val UPNEXT_SIDES = 34
    }
}
