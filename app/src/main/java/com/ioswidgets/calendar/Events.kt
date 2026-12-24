package com.ioswidgets.calendar

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

data class CalendarInfo(
    val id: Long,
    val name: String,
    val account: String,
    val color: Int,
    val synced: Boolean,
    val enabled: Boolean,
    val accountType: String = CalendarRepository.GOOGLE_ACCOUNT,
    val writable: Boolean = true,
    val primary: Boolean = false,
    val owner: String = account,
)

/** How the user has answered an invitation. Their own events count as accepted. */
enum class Response { ACCEPTED, TENTATIVE, PENDING }

data class Event(
    val id: Long,
    val title: String,
    val begin: Long,
    val end: Long,
    val allDay: Boolean,
    val color: Int,
    val videoUrl: String? = null,
    val location: String = "",
    val calendarId: Long = 0,
    val recurring: Boolean = false,
    val response: Response = Response.ACCEPTED,
    /** A reminder kept by this app rather than an event. Its [id] is negative. */
    val reminder: Boolean = false,
    val done: Boolean = false,
) {
    /** Outlook and Google put this in the title when an organiser calls a meeting off. */
    val cancelled get() = CANCELLED.any { title.startsWith(it, ignoreCase = true) }

    /** All-day events are stored as UTC midnights, whatever the phone's time zone. */
    private fun zoneFor(zone: ZoneId) = if (allDay) ZoneOffset.UTC else zone

    fun firstDay(zone: ZoneId): LocalDate =
        Instant.ofEpochMilli(begin).atZone(zoneFor(zone)).toLocalDate()

    /** [end] is exclusive, so an event ending at midnight does not touch the next day. */
    fun lastDay(zone: ZoneId): LocalDate =
        Instant.ofEpochMilli(maxOf(begin, end - 1)).atZone(zoneFor(zone)).toLocalDate()

    fun isOn(day: LocalDate, zone: ZoneId) = day in firstDay(zone)..lastDay(zone)

    /** True for all-day events and for timed ones that cover the whole of [day]. */
    fun fills(day: LocalDate, zone: ZoneId) =
        allDay || (firstDay(zone) < day && lastDay(zone) > day)

    private companion object {
        val CANCELLED = listOf("Canceled:", "Cancelled:")
    }
}

/** What a widget should show. */
sealed interface CalendarState {
    data object NeedsPermission : CalendarState
    data object NeedsAccount : CalendarState
    data class Ready(val events: List<Event>) : CalendarState
}

object Agenda {
    const val MINUTE = 60_000L
    private const val COUNTDOWN_FROM = 59

    /** Events to list for [day], all-day first. Events already over are dropped from today's list. */
    fun eventsFor(events: List<Event>, day: LocalDate, now: Long, zone: ZoneId): List<Event> {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return events
            .filter { it.isOn(day, zone) }
            .filter { !it.done && (day != today || it.allDay || it.reminder || it.end > now) }
            .sortedWith(compareBy({ !it.fills(day, zone) }, { it.begin }, { it.end }, { it.title }))
    }

    /** Whole minutes until [event] starts, or null when it is not close enough to count down. */
    fun minutesUntil(event: Event, now: Long): Int? {
        if (event.allDay || event.begin <= now) return null
        val minutes = (event.begin - now + MINUTE - 1) / MINUTE
        return minutes.toInt().takeIf { minutes <= COUNTDOWN_FROM }
    }

    fun isOngoing(event: Event, now: Long) = !event.allDay && now >= event.begin && now < event.end

    /** The next moment at which the widgets' text would change. */
    fun nextRefresh(events: List<Event>, now: Long, zone: ZoneId): Long {
        val midnight = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            .plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val changes = events.filter { !it.allDay }.flatMap { event ->
            val left = minutesUntil(event, now)
            val countdown = when {
                event.begin <= now -> null
                left == null -> event.begin - COUNTDOWN_FROM * MINUTE
                else -> event.begin - (left - 1) * MINUTE
            }
            listOfNotNull(countdown, event.end)
        }
        return (changes + midnight).filter { it > now }.min()
    }

    private val VIDEO_LINK = Regex(
        """https://(?:meet\.google\.com/[a-z0-9-]+""" +
            """|(?:[\w-]+\.)?zoom\.us/(?:j|my|w|s)/[^\s"'<>)]+""" +
            """|teams\.microsoft\.com/(?:l/meetup-join|meet)/[^\s"'<>)]+""" +
            """|teams\.live\.com/meet/[^\s"'<>)]+""" +
            """|[\w-]+\.webex\.com/[^\s"'<>)]+)""",
        RegexOption.IGNORE_CASE,
    )

    fun findVideoLink(vararg texts: String?): String? =
        texts.firstNotNullOfOrNull { text -> text?.let { VIDEO_LINK.find(it)?.value } }
}
