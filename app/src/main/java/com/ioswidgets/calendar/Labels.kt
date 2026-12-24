package com.ioswidgets.calendar

import android.content.Context
import android.text.format.DateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** Turns dates and times into the strings shown on the widgets. */
class Labels(
    private val context: Context,
    private val zone: ZoneId,
    private val is24Hour: Boolean = DateFormat.is24HourFormat(context),
) {
    private val locale: Locale = context.resources.configuration.locales[0]
    private val period = DateTimeFormatter.ofPattern("a", locale)
    private val clock = DateTimeFormatter.ofPattern(if (is24Hour) "HH:mm" else "h:mm", locale)
    private val hourOnly = DateTimeFormatter.ofPattern("h", locale)

    fun month(day: LocalDate): String =
        day.month.getDisplayName(TextStyle.FULL_STANDALONE, locale).replaceFirstChar { it.titlecase(locale) }

    fun weekday(day: LocalDate): String =
        day.dayOfWeek.getDisplayName(TextStyle.FULL_STANDALONE, locale).replaceFirstChar { it.titlecase(locale) }

    fun shortWeekday(day: LocalDate): String =
        day.dayOfWeek.getDisplayName(TextStyle.SHORT_STANDALONE, locale).uppercase(locale)

    fun number(day: LocalDate): String = String.format(locale, "%d", day.dayOfMonth)

    /** "Today, Thursday", with a [short] form for narrow widgets: "Today, Thu". */
    fun subtitle(day: LocalDate, today: LocalDate, short: Boolean = false): String {
        val relative = when (day) {
            today -> R.string.today
            today.plusDays(1) -> R.string.tomorrow
            today.minusDays(1) -> R.string.yesterday
            else -> return weekday(day)
        }
        val name = if (short) day.dayOfWeek.getDisplayName(TextStyle.SHORT_STANDALONE, locale) else weekday(day)
        return "${context.getString(relative)}, $name"
    }

    /** "10:30 AM – 12:45 PM", or "1:15 – 2:15 PM" when both ends share a period. */
    fun timeRange(event: Event, day: LocalDate): String = range(event, day, compact = false)

    /** "10–10:30AM": whole hours lose their minutes, and nothing is spaced out. */
    fun compactTimeRange(event: Event, day: LocalDate): String = range(event, day, compact = true)

    /** The AM/PM markers in use, so the small widget can set them smaller. Empty for 24-hour time. */
    val periodMarkers: List<String> =
        if (is24Hour) emptyList()
        else listOf(6, 18).map { period.format(ZonedDateTime.of(2024, 1, 1, it, 0, 0, 0, zone)) }

    /** "3 PM" on the hour is still "3:00 PM" here; callers that want less trim it. */
    fun clock(time: LocalTime): String = time(time.atDate(LocalDate.of(2024, 1, 1)).atZone(zone), compact = false)

    /** "3:00PM", the way lists show a start and an end. */
    fun tight(at: Long): String {
        val time = Instant.ofEpochMilli(at).atZone(zone)
        return digits(time, false) + if (is24Hour) "" else period.format(time)
    }

    private fun range(event: Event, day: LocalDate, compact: Boolean): String {
        if (event.fills(day, zone)) return context.getString(R.string.all_day)
        val begin = Instant.ofEpochMilli(event.begin).atZone(zone)
        val end = Instant.ofEpochMilli(event.end).atZone(zone)
        return when {
            event.firstDay(zone) < day -> context.getString(R.string.until_time, time(end, compact))
            event.lastDay(zone) > day -> context.getString(R.string.from_time, time(begin, compact))
            event.end <= event.begin -> time(begin, compact)
            else -> {
                val samePeriod = is24Hour || period.format(begin) == period.format(end)
                val from = if (samePeriod) digits(begin, compact) else time(begin, compact)
                from + (if (compact) "–" else " – ") + time(end, compact)
            }
        }
    }

    private fun digits(at: ZonedDateTime, compact: Boolean): String =
        (if (compact && !is24Hour && at.minute == 0) hourOnly else clock).format(at)

    private fun time(at: ZonedDateTime, compact: Boolean): String = when {
        is24Hour -> digits(at, compact)
        compact -> digits(at, true) + period.format(at)
        else -> digits(at, false) + " " + period.format(at)
    }
}
