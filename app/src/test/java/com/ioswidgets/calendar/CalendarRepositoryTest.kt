package com.ioswidgets.calendar

import android.Manifest
import android.app.Application
import android.database.sqlite.SQLiteDatabase
import android.provider.CalendarContract
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.time.LocalDate
import java.time.ZoneId

/** Runs the repository's real queries against an SQLite stand-in for the calendar provider. */
@RunWith(RobolectricTestRunner::class)
class CalendarRepositoryTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val zone = ZoneId.of("Asia/Kolkata")
    private val day = LocalDate.of(2024, 8, 12)
    private val prefs = Prefs(app)
    private val repository = CalendarRepository(app, prefs)
    private lateinit var db: SQLiteDatabase

    @Before fun setUp() {
        db = Robolectric.setupContentProvider(FakeCalendar::class.java, CalendarContract.AUTHORITY).db
    }

    /** The open database would otherwise outlive its test. */
    @After fun clearReminders() = Reminders.closeForTest()

    private fun grant() = shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)

    private fun calendar(id: Int, type: String, visible: Int = 1) =
        db.execSQL("INSERT INTO calendars VALUES ($id, 'Cal $id', 'me', '$type', 255, $visible, 1, 1, 700, 'me')")

    private fun event(id: Int, calendar: Int, title: String?, from: String, description: String = "", status: Int = 1, attendee: Int = 1) {
        val begin = SampleData.millis(day, from, zone)
        db.execSQL(
            "INSERT INTO instances VALUES ($id, $calendar, ?, $begin, ${begin + 60_000}, 0, 255, '', ?, $status, $attendee, NULL)",
            arrayOf(title, description),
        )
    }

    private fun load() = repository.load(day, day, zone)
    private fun titles() = (load() as CalendarState.Ready).events.map { it.title }

    @Test fun `asks for permission, then for an account`() {
        assertEquals(CalendarState.NeedsPermission, load())
        grant()
        assertEquals(CalendarState.NeedsAccount, load())
        calendar(1, "LOCAL")
        event(10, 1, "On the phone", "09:00")
        assertEquals(listOf("On the phone"), titles())
    }

    @Test fun `starts with the Google calendars that are switched on`() {
        grant()
        calendar(1, "com.google")
        calendar(2, "com.google", visible = 0)
        calendar(3, "com.samsung")
        event(10, 1, "Mine", "09:00")
        event(20, 2, "Hidden", "10:00")
        event(30, 3, "Other", "11:00")
        assertEquals(listOf("Mine"), titles())
        prefs.setCalendarEnabled(1, false)
        prefs.setCalendarEnabled(2, true)
        assertEquals(listOf("Hidden"), titles())
        prefs.setCalendarEnabled(3, true)
        assertEquals(listOf("Hidden", "Other"), titles())
    }

    @Test fun `drops cancelled and declined events and names untitled ones`() {
        grant()
        calendar(1, "com.google")
        event(1, 1, "Cancelled", "09:00", status = 2)
        event(2, 1, "Declined", "10:00", attendee = 2)
        event(3, 1, null, "11:00")
        assertEquals(listOf("(No title)"), titles())
    }

    @Test fun `lists unanswered invitations once per series`() {
        grant()
        calendar(1, "com.google")
        event(1, 1, "Weekly", "09:00", attendee = 3)
        event(1, 1, "Weekly", "10:00", attendee = 3)
        event(2, 1, "Answered", "11:00", attendee = 1)
        event(3, 1, "Canceled: Weekly", "12:00", attendee = 3)
        assertEquals(listOf("Weekly"), repository.invitations(day, zone).map { it.title })
    }

    @Test fun `reminders sit among the events`() {
        grant()
        calendar(1, "com.google")
        event(1, 1, "Event", "09:00")
        Reminders(app).save(Reminder(title = "Remind", due = SampleData.millis(day, "10:00", zone)))
        assertEquals(listOf("Event" to false, "Remind" to true), (load() as CalendarState.Ready).events.map { it.title to it.reminder })
    }

    @Test fun `finds call links in the description and in synced properties`() {
        grant()
        calendar(1, "com.google")
        event(1, 1, "A", "09:00", description = "https://meet.google.com/aaa-aaaa-aaa")
        event(2, 1, "B", "10:00")
        event(3, 1, "C", "11:00")
        db.execSQL("INSERT INTO extendedproperties VALUES (2, 'https://meet.google.com/bbb-bbbb-bbb')")
        assertEquals(
            listOf("https://meet.google.com/aaa-aaaa-aaa", "https://meet.google.com/bbb-bbbb-bbb", null),
            (load() as CalendarState.Ready).events.map { it.videoUrl },
        )
    }
}
