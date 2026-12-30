package com.ioswidgets.calendar

import android.accounts.Account
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.CalendarContract
import android.provider.CalendarContract.Attendees
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Instances
import android.provider.CalendarContract.Reminders as Alarms
import java.time.ZoneId
import java.util.UUID

data class Guest(val name: String, val email: String, val status: Int, val organizer: Boolean)

/** Everything about an event that can be edited. For all-day events the times are UTC midnights. */
data class Draft(
    val calendarId: Long,
    val title: String = "",
    val location: String = "",
    val notes: String = "",
    val begin: Long,
    val end: Long,
    val allDay: Boolean = false,
    val rule: String? = null,
    /** Minutes before the start, soonest last. */
    val alerts: List<Int> = emptyList(),
    val guests: List<String> = emptyList(),
    val busy: Boolean = true,
    /** The event's own colour, or null to follow its calendar. */
    val color: Int? = null,
)

/** One occurrence of a stored event, with the series it belongs to. */
class EventDetails(
    val id: Long,
    val draft: Draft,
    val seriesStart: Long,
    val timeZone: String,
    val calendar: CalendarInfo,
    val color: Int,
    val guests: List<Guest>,
    val response: Response,
    /** False for calendars shared read-only and for other people's meetings. */
    val editable: Boolean,
    val invited: Boolean,
    val videoUrl: String?,
    /** The colours it can be given; empty when it cannot be changed. */
    val colors: List<EventColor>,
) {
    val recurring get() = draft.rule != null
}

enum class Scope { THIS, FUTURE }

/** One occurrence of a series cannot be changed until its account has synced the series once. */
class NotSyncedYet : Exception()

class EventEditor(private val context: Context) {
    private val resolver = context.contentResolver
    private val repository = CalendarRepository(context)
    private val looks = Looks(context)

    /** Reads the occurrence of event [id] that runs from [begin] to [end]; 0 means the first one. */
    fun load(id: Long, begin: Long, end: Long): EventDetails? {
        if (!repository.hasPermission()) return null
        val uri = ContentUris.withAppendedId(Events.CONTENT_URI, id)
        val columns = arrayOf(
            Events.CALENDAR_ID, Events.TITLE, Events.EVENT_LOCATION, Events.DESCRIPTION, Events.DTSTART,
            Events.DTEND, Events.DURATION, Events.ALL_DAY, Events.RRULE, Events.EVENT_TIMEZONE, Events.AVAILABILITY,
            Events.DISPLAY_COLOR, Events.SELF_ATTENDEE_STATUS, Events.ORGANIZER, Events.GUESTS_CAN_MODIFY,
            Events.EVENT_COLOR,
        )
        return resolver.query(uri, columns, null, null, null)?.use {
            if (!it.moveToFirst()) return null
            val calendar = repository.calendars().find { info -> info.id == it.getLong(0) } ?: return null
            val start = it.getLong(4)
            val length = if (it.isNull(5)) Durations.millis(it.getString(6)) else it.getLong(5) - start
            val from = if (begin > 0) begin else start
            val guests = guests(id)
            val organizer = it.getString(13).orEmpty()
            val mine = organizer.isEmpty() || organizer.equals(calendar.owner, ignoreCase = true) || it.getInt(14) != 0
            val status = it.getInt(12)
            EventDetails(
                id = id,
                draft = Draft(
                    calendarId = calendar.id,
                    title = it.getString(1).orEmpty(),
                    location = it.getString(2).orEmpty(),
                    notes = it.getString(3).orEmpty(),
                    begin = from,
                    end = if (end > 0) end else from + length,
                    allDay = it.getInt(7) != 0,
                    rule = it.getString(8)?.ifEmpty { null },
                    alerts = alerts(id),
                    guests = guests.filter { guest -> !guest.organizer }.map { guest -> guest.email },
                    busy = it.getInt(10) != Events.AVAILABILITY_FREE,
                    color = if (it.isNull(15)) null else it.getInt(15) or 0xFF000000.toInt(),
                ),
                seriesStart = start,
                timeZone = it.getString(9) ?: ZoneId.systemDefault().id,
                calendar = calendar,
                color = it.getInt(11),
                guests = guests,
                response = when (status) {
                    Attendees.ATTENDEE_STATUS_INVITED -> Response.PENDING
                    Attendees.ATTENDEE_STATUS_TENTATIVE -> Response.TENTATIVE
                    else -> Response.ACCEPTED
                },
                editable = calendar.writable && mine && repository.canWrite(),
                invited = status != Attendees.ATTENDEE_STATUS_NONE && !organizer.equals(calendar.owner, ignoreCase = true) &&
                    guests.any { guest -> guest.email.equals(calendar.owner, ignoreCase = true) } && repository.canWrite(),
                videoUrl = Agenda.findVideoLink(it.getString(2), it.getString(3)),
                // Colours are personal, so other people's meetings can have one too.
                colors = if (calendar.writable && repository.canWrite()) repository.eventColors(calendar) else emptyList(),
            )
        }
    }

    private fun alerts(id: Long): List<Int> = resolver.query(
        Alarms.CONTENT_URI, arrayOf(Alarms.MINUTES), "${Alarms.EVENT_ID} = ?", arrayOf("$id"), null,
    )?.use { buildList { while (it.moveToNext()) add(maxOf(0, it.getInt(0))) } }.orEmpty().distinct().sortedDescending()

    private fun guests(id: Long): List<Guest> = resolver.query(
        Attendees.CONTENT_URI,
        arrayOf(Attendees.ATTENDEE_NAME, Attendees.ATTENDEE_EMAIL, Attendees.ATTENDEE_STATUS, Attendees.ATTENDEE_RELATIONSHIP),
        "${Attendees.EVENT_ID} = ?", arrayOf("$id"), null,
    )?.use {
        buildList {
            while (it.moveToNext()) {
                add(Guest(it.getString(0).orEmpty(), it.getString(1).orEmpty(), it.getInt(2), it.getInt(3) == Attendees.RELATIONSHIP_ORGANIZER))
            }
        }
    }.orEmpty().sortedBy { !it.organizer }

    fun insert(draft: Draft): Long {
        val uri = resolver.insert(Events.CONTENT_URI, values(draft, ZoneId.systemDefault().id).apply { 
            put(Events.CALENDAR_ID, draft.calendarId)
            draft.color?.let { putAll(colorValues(draft.calendarId, it)) }
        })
        val id = uri?.let(ContentUris::parseId) ?: error("The calendar refused the event")
        setAlerts(id, draft.alerts)
        setGuests(id, draft, emptyList())
        return id
    }

    /** Returns the event that now holds the change, which is a new one when a series was split. */
    fun update(original: EventDetails, draft: Draft, scope: Scope): Long {
        val id = original.id
        val color = if (draft.color == original.draft.color) ContentValues() else colorValues(draft.calendarId, draft.color)
        when {
            !original.recurring && draft.calendarId != original.draft.calendarId -> {
                val moved = insert(draft) // An event cannot change calendar, so it is recreated there.
                looks.copy(id, moved)
                delete(original, Scope.FUTURE)
                return moved
            }
            !original.recurring || (scope == Scope.FUTURE && isFirst(original)) ->
                resolver.update(eventUri(id), values(draft, original.timeZone).apply { putAll(color) }, null, null)
            scope == Scope.THIS -> {
                val exception = exception(original, values(draft.copy(rule = null), original.timeZone).apply {
                    // The provider works the end out from the duration here and rejects DTEND.
                    remove(Events.DTEND)
                    remove(Events.RRULE)
                    put(Events.DURATION, Durations.of(draft))
                }, color)
                setAlerts(exception, draft.alerts)
                return exception
            }
            else -> {
                val rule = draft.rule?.let { continuing(original, it) }
                endSeriesBefore(original)
                return insert(draft.copy(rule = rule)).also { looks.copy(id, it) }
            }
        }
        setAlerts(id, draft.alerts)
        setGuests(id, draft, original.guests)
        return id
    }

    /** Changes only the colour, of one occurrence or of the whole series. */
    fun setColor(original: EventDetails, color: Int?, scope: Scope) {
        val values = colorValues(original.draft.calendarId, color)
        if (original.recurring && scope == Scope.THIS) {
            setAlerts(exception(original, ContentValues(), values), original.draft.alerts)
        } else {
            resolver.update(eventUri(original.id), values, null, null)
        }
    }

    private fun colorValues(calendarId: Long, color: Int?) = ContentValues().apply {
        val colors = if (color == null) emptyList() else {
            repository.calendars().find { it.id == calendarId }?.let(repository::eventColors).orEmpty()
        }
        val key = color?.let { EventColors.nearest(colors, it) }?.key
        if (key != null) {
            put(Events.EVENT_COLOR_KEY, key) // The provider fills in the colour itself.
        } else {
            putNull(Events.EVENT_COLOR_KEY)
            put(Events.EVENT_COLOR, color)
        }
    }

    fun delete(original: EventDetails, scope: Scope) {
        when {
            !original.recurring || (scope == Scope.FUTURE && isFirst(original)) -> {
                resolver.delete(eventUri(original.id), null, null)
                looks.forget(original.id)
            }
            scope == Scope.THIS -> exception(original, ContentValues().apply { put(Events.STATUS, Events.STATUS_CANCELED) })
            else -> endSeriesBefore(original)
        }
    }

    fun respond(details: EventDetails, status: Int) {
        val changed = resolver.update(
            Attendees.CONTENT_URI, ContentValues().apply { put(Attendees.ATTENDEE_STATUS, status) },
            "${Attendees.EVENT_ID} = ? AND ${Attendees.ATTENDEE_EMAIL} = ? COLLATE NOCASE",
            arrayOf("${details.id}", details.calendar.owner),
        )
        if (changed == 0) error("No invitation to answer")
    }

    private fun eventUri(id: Long): Uri = ContentUris.withAppendedId(Events.CONTENT_URI, id)

    private fun isFirst(original: EventDetails) = original.draft.begin <= original.seriesStart

    /** [color] is written afterwards: the provider crashes when an exception arrives with a colour key. */
    private fun exception(original: EventDetails, values: ContentValues, color: ContentValues = ContentValues()): Long {
        if (!isSynced(original.id)) giveSyncId(original)
        values.put(Events.ORIGINAL_INSTANCE_TIME, original.draft.begin)
        val uri = resolver.insert(ContentUris.withAppendedId(Events.CONTENT_EXCEPTION_URI, original.id), values)
        val id = uri?.let(ContentUris::parseId) ?: error("The calendar refused the change")
        if (color.size() > 0) resolver.update(eventUri(id), color, null, null)
        looks.copy(original.id, id)
        return id
    }

    private fun endSeriesBefore(original: EventDetails) {
        val draft = original.draft
        val rule = Rrule.endingBefore(draft.rule!!, draft.begin, draft.allDay)
        resolver.update(eventUri(original.id), seriesTimes(original, rule), null, null)
    }

    /** The provider wants the whole set of time fields whenever one of them changes. */
    private fun seriesTimes(original: EventDetails, rule: String) = ContentValues().apply {
        put(Events.RRULE, rule)
        put(Events.DTSTART, original.seriesStart)
        put(Events.DURATION, Durations.of(original.draft))
        putNull(Events.DTEND)
        put(Events.EVENT_TIMEZONE, original.timeZone)
        put(Events.ALL_DAY, if (original.draft.allDay) 1 else 0)
    }

    private fun isSynced(id: Long) = resolver.query(eventUri(id), arrayOf(Events._SYNC_ID), null, null, null)
        ?.use { it.moveToFirst() && !it.isNull(0) } ?: false

    /**
     * The provider ties changed occurrences to their series by sync id and hides the whole series
     * when it has none. Calendars kept only on the phone never get one, so it is set here.
     */
    private fun giveSyncId(original: EventDetails) {
        val calendar = original.calendar
        if (calendar.accountType != CalendarContract.ACCOUNT_TYPE_LOCAL) {
            ContentResolver.requestSync(Account(calendar.account, calendar.accountType), CalendarContract.AUTHORITY, Bundle().apply {
                putBoolean(ContentResolver.SYNC_EXTRAS_MANUAL, true)
                putBoolean(ContentResolver.SYNC_EXTRAS_EXPEDITED, true)
            })
            throw NotSyncedYet()
        }
        val uri = eventUri(original.id).buildUpon()
            .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
            .appendQueryParameter(Calendars.ACCOUNT_NAME, calendar.account)
            .appendQueryParameter(Calendars.ACCOUNT_TYPE, calendar.accountType)
            .build()
        resolver.update(uri, ContentValues().apply { put(Events._SYNC_ID, UUID.randomUUID().toString()) }, null, null)
    }

    /** A rule that ends after N times must not start counting again when the series is split. */
    private fun continuing(original: EventDetails, rule: String): String {
        val count = Rrule.count(rule) ?: return rule
        val uri = Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(uri, original.seriesStart)
        ContentUris.appendId(uri, original.draft.begin - 1)
        val before = resolver.query(
            uri.build(), arrayOf(Instances.BEGIN), "${Instances.EVENT_ID} = ? AND ${Instances.BEGIN} < ?",
            arrayOf("${original.id}", "${original.draft.begin}"), null,
        )?.use { it.count } ?: 0
        // Occurrences changed or deleted on their own still used up a turn.
        val changed = resolver.query(
            Events.CONTENT_URI, arrayOf(Events._ID), "${Events.ORIGINAL_ID} = ? AND ${Events.ORIGINAL_INSTANCE_TIME} < ?",
            arrayOf("${original.id}", "${original.draft.begin}"), null,
        )?.use { it.count } ?: 0
        return Rrule.withCount(rule, maxOf(1, count - before - changed))
    }

    private fun values(draft: Draft, zone: String) = ContentValues().apply {
        put(Events.TITLE, draft.title)
        put(Events.EVENT_LOCATION, draft.location)
        put(Events.DESCRIPTION, draft.notes)
        put(Events.ALL_DAY, if (draft.allDay) 1 else 0)
        put(Events.EVENT_TIMEZONE, if (draft.allDay) "UTC" else zone.takeIf { it != "UTC" } ?: ZoneId.systemDefault().id)
        put(Events.DTSTART, draft.begin)
        put(Events.AVAILABILITY, if (draft.busy) Events.AVAILABILITY_BUSY else Events.AVAILABILITY_FREE)
        if (draft.rule == null) {
            putNull(Events.RRULE)
            putNull(Events.DURATION)
            put(Events.DTEND, draft.end)
        } else {
            put(Events.RRULE, draft.rule)
            put(Events.DURATION, Durations.of(draft))
            putNull(Events.DTEND)
        }
    }

    private fun setAlerts(id: Long, alerts: List<Int>) {
        if (alerts.sorted() == alerts(id).sorted()) return
        resolver.delete(Alarms.CONTENT_URI, "${Alarms.EVENT_ID} = ?", arrayOf("$id"))
        for (minutes in alerts) {
            resolver.insert(Alarms.CONTENT_URI, ContentValues().apply {
                put(Alarms.EVENT_ID, id)
                put(Alarms.MINUTES, minutes)
                put(Alarms.METHOD, Alarms.METHOD_ALERT)
            })
        }
    }

    private fun setGuests(id: Long, draft: Draft, existing: List<Guest>) {
        val before = existing.filter { !it.organizer }.map { it.email.lowercase() }.toSet()
        val after = draft.guests.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
        for (email in before - after.map { it.lowercase() }.toSet()) {
            resolver.delete(
                Attendees.CONTENT_URI, "${Attendees.EVENT_ID} = ? AND ${Attendees.ATTENDEE_EMAIL} = ? COLLATE NOCASE", arrayOf("$id", email),
            )
        }
        val added = after.filter { it.lowercase() !in before }
        if (added.isEmpty()) return
        fun add(email: String, relationship: Int, status: Int) = resolver.insert(Attendees.CONTENT_URI, ContentValues().apply {
            put(Attendees.EVENT_ID, id)
            put(Attendees.ATTENDEE_EMAIL, email)
            put(Attendees.ATTENDEE_RELATIONSHIP, relationship)
            put(Attendees.ATTENDEE_TYPE, Attendees.TYPE_REQUIRED)
            put(Attendees.ATTENDEE_STATUS, status)
        })
        if (existing.none { it.organizer }) {
            repository.calendars().find { it.id == draft.calendarId }?.owner?.takeIf { it.isNotEmpty() }
                ?.let { add(it, Attendees.RELATIONSHIP_ORGANIZER, Attendees.ATTENDEE_STATUS_ACCEPTED) }
        }
        added.forEach { add(it, Attendees.RELATIONSHIP_ATTENDEE, Attendees.ATTENDEE_STATUS_INVITED) }
    }

    companion object {
        fun timeUri(at: Long): Uri =
            ContentUris.appendId(CalendarContract.CONTENT_URI.buildUpon().appendPath("time"), at).build()
    }
}

/** RFC 5545 durations, as the provider stores them for repeating events. */
object Durations {
    private val PATTERN = Regex("""P(?:(\d+)W)?(?:(\d+)D)?(?:T?(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?)?""")

    fun of(draft: Draft): String =
        if (draft.allDay) "P${maxOf(1, (draft.end - draft.begin) / 86_400_000)}D" else "P${(draft.end - draft.begin) / 1000}S"

    fun millis(duration: String?): Long {
        val match = duration?.let(PATTERN::matchEntire) ?: return 3_600_000
        val (weeks, days, hours, minutes, seconds) = match.groupValues.drop(1).map { it.toLongOrNull() ?: 0 }
        return ((((weeks * 7 + days) * 24 + hours) * 60 + minutes) * 60 + seconds) * 1000
    }
}
