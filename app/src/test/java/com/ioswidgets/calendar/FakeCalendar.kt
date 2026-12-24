package com.ioswidgets.calendar

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri

/** SQLite stand-in for the system calendar provider. */
class FakeCalendar : ContentProvider() {
    val db: SQLiteDatabase = SQLiteDatabase.create(null).apply {
        execSQL("CREATE TABLE calendars (_id, calendar_displayName, account_name, account_type, calendar_color, visible, sync_events, isPrimary, calendar_access_level, ownerAccount)")
        execSQL("CREATE TABLE instances (event_id, calendar_id, title, begin, end, allDay, displayColor, eventLocation, description, eventStatus, selfAttendeeStatus, rrule)")
        execSQL("CREATE TABLE colors (account_name, account_type, color_type, color_index, color)")
        execSQL("CREATE TABLE events (_id, calendar_id, title, eventLocation, description, dtstart, dtend, duration, allDay, rrule, eventTimezone, availability, displayColor, selfAttendeeStatus, organizer, guestsCanModify, eventColor)")
        execSQL("CREATE TABLE reminders (event_id, minutes)")
        execSQL("CREATE TABLE attendees (event_id, attendeeName, attendeeEmail, attendeeStatus, attendeeRelationship)")
        execSQL("CREATE TABLE extendedproperties (event_id, value)")
    }

    /** What was added, by table. */
    val inserted = java.util.concurrent.CopyOnWriteArrayList<Pair<String, ContentValues>>()

    /** What was changed, by table. */
    val updated = java.util.concurrent.CopyOnWriteArrayList<Pair<String, ContentValues>>()

    override fun onCreate() = true
    override fun query(uri: Uri, columns: Array<String>?, where: String?, args: Array<String>?, order: String?): Cursor =
        db.query(uri.pathSegments.first(), columns, where, args, null, null, order)
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri {
        inserted += uri.pathSegments.first() to ContentValues(values)
        return uri.buildUpon().appendPath("${inserted.size}").build()
    }
    override fun delete(uri: Uri, where: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<String>?): Int {
        updated += uri.pathSegments.first() to ContentValues(values)
        return 1
    }
}
