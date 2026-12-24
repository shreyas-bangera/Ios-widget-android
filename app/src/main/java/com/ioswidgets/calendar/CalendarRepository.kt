package com.ioswidgets.calendar

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.provider.CalendarContract.Attendees
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.ExtendedProperties
import android.provider.CalendarContract.Instances
import java.time.LocalDate
import java.time.ZoneId

/** Reads the calendars of the Google accounts signed in on this phone. */
class CalendarRepository(private val context: Context, private val prefs: Prefs = Prefs(context)) {

    fun hasPermission() =
        context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    fun calendars(): List<CalendarInfo> {
        if (!hasPermission()) return emptyList()
        return context.contentResolver.query(
            Calendars.CONTENT_URI,
            arrayOf(
                Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_NAME,
                Calendars.CALENDAR_COLOR, Calendars.VISIBLE, Calendars.SYNC_EVENTS,
            ),
            "${Calendars.ACCOUNT_TYPE} = ?", arrayOf(GOOGLE_ACCOUNT),
            "${Calendars.ACCOUNT_NAME}, ${Calendars.IS_PRIMARY} DESC, ${Calendars.CALENDAR_DISPLAY_NAME}",
        ).rows {
            val id = getLong(0)
            CalendarInfo(
                id = id,
                name = getString(1).orEmpty(),
                account = getString(2).orEmpty(),
                color = getInt(3),
                synced = getInt(5) != 0,
                // Until the user chooses here, follow what is ticked in Google Calendar.
                enabled = prefs.calendarEnabled(id) ?: (getInt(4) != 0),
            )
        }
    }

    /** Events touching any day in [from]..[to]. */
    fun load(from: LocalDate, to: LocalDate, zone: ZoneId): CalendarState {
        if (!hasPermission()) return CalendarState.NeedsPermission
        val calendars = calendars()
        if (calendars.isEmpty()) return CalendarState.NeedsAccount
        val ids = calendars.filter { it.enabled }.map { it.id }
        if (ids.isEmpty()) return CalendarState.Ready(emptyList())

        // A day of slack each side: all-day events are stored in UTC and would be missed at the edges.
        val uri = Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, from.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())
            ContentUris.appendId(it, to.plusDays(2).atStartOfDay(zone).toInstant().toEpochMilli())
        }.build()
        val events = context.contentResolver.query(
            uri,
            arrayOf(
                Instances.EVENT_ID, Instances.TITLE, Instances.BEGIN, Instances.END, Instances.ALL_DAY,
                Instances.DISPLAY_COLOR, Instances.EVENT_LOCATION, Instances.DESCRIPTION,
                Instances.STATUS, Instances.SELF_ATTENDEE_STATUS,
            ),
            "${Instances.CALENDAR_ID} IN (${ids.joinToString()})", null, "${Instances.BEGIN} ASC",
        ).rows {
            val cancelled = !isNull(8) && getInt(8) == Events.STATUS_CANCELED
            val declined = getInt(9) == Attendees.ATTENDEE_STATUS_DECLINED
            if (cancelled || declined) return@rows null
            Event(
                id = getLong(0),
                title = getString(1)?.trim().orEmpty().ifEmpty { context.getString(R.string.untitled) },
                begin = getLong(2),
                end = getLong(3),
                allDay = getInt(4) != 0,
                color = getInt(5),
                videoUrl = Agenda.findVideoLink(getString(6), getString(7)),
            )
        }.filter { it.firstDay(zone) <= to && it.lastDay(zone) >= from }
        return CalendarState.Ready(withConferenceLinks(events))
    }

    /** Some Meet links are synced as an extended property rather than in the description. */
    private fun withConferenceLinks(events: List<Event>): List<Event> {
        val missing = events.filter { it.videoUrl == null && !it.allDay }.map { it.id }.distinct()
        if (missing.isEmpty()) return events
        val links = runCatching {
            context.contentResolver.query(
                ExtendedProperties.CONTENT_URI,
                arrayOf(ExtendedProperties.EVENT_ID, ExtendedProperties.VALUE),
                "${ExtendedProperties.EVENT_ID} IN (${missing.joinToString()})", null, null,
            ).rows { Agenda.findVideoLink(getString(1))?.let { getLong(0) to it } }.toMap()
        }.getOrDefault(emptyMap())
        return events.map { if (it.videoUrl == null) it.copy(videoUrl = links[it.id]) else it }
    }

    private fun <T : Any> Cursor?.rows(read: Cursor.() -> T?): List<T> = this?.use {
        buildList { while (it.moveToNext()) it.read()?.let(::add) }
    }.orEmpty()

    companion object {
        const val GOOGLE_ACCOUNT = "com.google"
    }
}
