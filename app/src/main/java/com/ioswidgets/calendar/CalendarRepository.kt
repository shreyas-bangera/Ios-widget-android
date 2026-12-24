package com.ioswidgets.calendar

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.provider.CalendarContract.Attendees
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Colors
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.ExtendedProperties
import android.provider.CalendarContract.Instances
import java.time.LocalDate
import java.time.ZoneId

/** Reads the calendars synced to this phone, together with the reminders kept by this app. */
class CalendarRepository(private val context: Context, private val prefs: Prefs = Prefs(context)) {

    fun hasPermission() =
        context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    fun canWrite() =
        context.checkSelfPermission(Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /** Every calendar on the phone, Google accounts first. */
    fun calendars(): List<CalendarInfo> {
        if (!hasPermission()) return emptyList()
        val all = context.contentResolver.query(
            Calendars.CONTENT_URI,
            arrayOf(
                Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_NAME,
                Calendars.CALENDAR_COLOR, Calendars.VISIBLE, Calendars.SYNC_EVENTS,
                Calendars.ACCOUNT_TYPE, Calendars.CALENDAR_ACCESS_LEVEL, Calendars.IS_PRIMARY, Calendars.OWNER_ACCOUNT,
            ),
            null, null,
            "${Calendars.ACCOUNT_NAME}, ${Calendars.IS_PRIMARY} DESC, ${Calendars.CALENDAR_DISPLAY_NAME}",
        ).rows {
            CalendarInfo(
                id = getLong(0),
                name = getString(1).orEmpty(),
                account = getString(2).orEmpty(),
                color = getInt(3),
                synced = getInt(5) != 0,
                enabled = getInt(4) != 0,
                accountType = getString(6).orEmpty(),
                writable = getInt(7) >= Calendars.CAL_ACCESS_CONTRIBUTOR,
                primary = getInt(8) != 0,
                owner = getString(9).orEmpty(),
            )
        }
        // Until the user chooses here, show what is ticked in Google Calendar. Other accounts start
        // hidden, unless there is no Google account to show instead.
        val hasGoogle = all.any { it.accountType == GOOGLE_ACCOUNT }
        return all.map {
            val byDefault = it.enabled && (it.accountType == GOOGLE_ACCOUNT || !hasGoogle)
            it.copy(enabled = prefs.calendarEnabled(it.id) ?: byDefault)
        }.sortedBy { it.accountType != GOOGLE_ACCOUNT }
    }

    /** The colours events in [calendar] can have. Accounts such as Google only sync colours from their own list. */
    fun eventColors(calendar: CalendarInfo): List<EventColor> {
        val own = context.contentResolver.query(
            Colors.CONTENT_URI, arrayOf(Colors.COLOR_KEY, Colors.COLOR),
            "${Colors.ACCOUNT_NAME} = ? AND ${Colors.ACCOUNT_TYPE} = ? AND ${Colors.COLOR_TYPE} = ${Colors.TYPE_EVENT}",
            arrayOf(calendar.account, calendar.accountType), null,
        ).rows { getString(0)?.takeIf { it.isNotEmpty() }?.let { it to getInt(1) } }.toMap()
        return if (own.isEmpty()) EventColors.standard(context) else EventColors.named(context, calendar.accountType, own)
    }

    /** What a widget should show for the days in [from]..[to]. */
    fun load(from: LocalDate, to: LocalDate, zone: ZoneId): CalendarState = when {
        !hasPermission() -> CalendarState.NeedsPermission
        calendars().isEmpty() -> CalendarState.NeedsAccount
        else -> CalendarState.Ready(events(from, to, zone))
    }

    /** Events and reminders touching any day in [from]..[to]. */
    fun events(from: LocalDate, to: LocalDate, zone: ZoneId): List<Event> {
        val reminders = Reminders(context).events()
        return (instances(from, to, zone, Instances.CONTENT_URI, "") + reminders)
            .filter { it.firstDay(zone) <= to && it.lastDay(zone) >= from }
    }

    fun search(query: String, from: LocalDate, to: LocalDate, zone: ZoneId): List<Event> {
        val reminders = Reminders(context).events().filter { it.title.contains(query, ignoreCase = true) }
        return (instances(from, to, zone, Instances.CONTENT_SEARCH_URI, query) + reminders).sortedBy { it.begin }
    }

    /** Invitations from now on that the user has not answered, one per series. */
    fun invitations(now: LocalDate, zone: ZoneId): List<Event> =
        instances(now, now.plusMonths(6), zone, Instances.CONTENT_URI, "")
            .filter { it.response == Response.PENDING && !it.cancelled }
            .distinctBy { it.id }

    private fun instances(from: LocalDate, to: LocalDate, zone: ZoneId, base: Uri, query: String): List<Event> {
        val ids = calendars().filter { it.enabled }.map { it.id }
        if (ids.isEmpty()) return emptyList()
        // A day of slack each side: all-day events are stored in UTC and would be missed at the edges.
        val uri = base.buildUpon().also {
            ContentUris.appendId(it, from.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())
            ContentUris.appendId(it, to.plusDays(2).atStartOfDay(zone).toInstant().toEpochMilli())
            if (query.isNotEmpty()) it.appendPath(query)
        }.build()
        val events = context.contentResolver.query(
            uri,
            arrayOf(
                Instances.EVENT_ID, Instances.TITLE, Instances.BEGIN, Instances.END, Instances.ALL_DAY,
                Instances.DISPLAY_COLOR, Instances.EVENT_LOCATION, Instances.DESCRIPTION,
                Instances.STATUS, Instances.SELF_ATTENDEE_STATUS, Instances.CALENDAR_ID, Instances.RRULE,
            ),
            "${Instances.CALENDAR_ID} IN (${ids.joinToString()})", null, "${Instances.BEGIN} ASC",
        ).rows {
            val removed = !isNull(8) && getInt(8) == Events.STATUS_CANCELED
            val response = getInt(9)
            if (removed || response == Attendees.ATTENDEE_STATUS_DECLINED) return@rows null
            Event(
                id = getLong(0),
                title = getString(1)?.trim().orEmpty().ifEmpty { context.getString(R.string.untitled) },
                begin = getLong(2),
                end = getLong(3),
                allDay = getInt(4) != 0,
                color = getInt(5),
                videoUrl = Agenda.findVideoLink(getString(6), getString(7)),
                location = getString(6)?.trim().orEmpty(),
                calendarId = getLong(10),
                recurring = !getString(11).isNullOrEmpty(),
                response = when (response) {
                    Attendees.ATTENDEE_STATUS_INVITED -> Response.PENDING
                    Attendees.ATTENDEE_STATUS_TENTATIVE -> Response.TENTATIVE
                    else -> Response.ACCEPTED
                },
            )
        }
        return withConferenceLinks(events)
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
