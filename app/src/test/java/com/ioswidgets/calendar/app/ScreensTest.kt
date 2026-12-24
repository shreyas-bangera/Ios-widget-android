package com.ioswidgets.calendar.app

import android.Manifest
import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.provider.CalendarContract
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import com.ioswidgets.calendar.FakeCalendar
import com.ioswidgets.calendar.R
import com.ioswidgets.calendar.Reminders
import com.ioswidgets.calendar.SampleData
import com.ioswidgets.calendar.app.CalendarActivity.Level
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId

/** Opens the calendar and uses it, on old and new versions of Android. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class ScreensTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now()
    private lateinit var calendar: FakeCalendar

    /** The open database would otherwise outlive its test. */
    @After fun clearReminders() = Reminders.closeForTest()

    private fun connect() {
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
        calendar = Robolectric.setupContentProvider(FakeCalendar::class.java, CalendarContract.AUTHORITY)
        calendar.db.execSQL("INSERT INTO calendars VALUES (1, 'Personal', 'me@example.com', 'com.google', ${0xFF0A84FF.toInt()}, 1, 1, 1, 700, 'me@example.com')")
        val begin = SampleData.millis(today, "09:00", zone)
        calendar.db.execSQL("INSERT INTO instances VALUES (7, 1, 'Real event', $begin, ${begin + 3_600_000}, 0, ${0xFF0A84FF.toInt()}, '', '', 1, 1, NULL)")
    }

    private fun open(intent: Intent = Intent(Intent.ACTION_MAIN)) =
        Robolectric.buildActivity(CalendarActivity::class.java, intent).setup().get().also { settle() }

    /** Lets animations finish and background reads come back. */
    private fun settle() = repeat(12) {
        Thread.sleep(15)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(120))
    }

    private fun waitUntil(what: String, ready: () -> Boolean) {
        repeat(60) {
            if (ready()) return
            settle()
        }
        throw AssertionError("Timed out waiting for $what")
    }

    private fun View.all(): List<View> = listOf(this) + ((this as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { g.getChildAt(it).all() } }.orEmpty())
    private fun CalendarActivity.views() = window.decorView.all()
    private fun CalendarActivity.tap(label: Int) =
        views().last { it.isClickable && it.contentDescription == getString(label) }.performClick().also { settle() }
    private fun CalendarActivity.shows(text: String) = views().any { it is TextView && it.isShown && it.text.toString() == text }

    private fun shoot(name: String, activity: CalendarActivity): Bitmap {
        val view = activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val file = File("build/screenshots/$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return bitmap
    }

    @Test @Config(sdk = [28]) fun `every screen draws on Android 9`() = everyScreen("api28")

    @Test @Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi") fun `every screen draws in the dark`() = everyScreen("night")

    @Test @Config(sdk = [36]) fun `every screen draws on Android 16`() = everyScreen("api36")

    private fun everyScreen(name: String) {
        connect()
        val activity = open()
        waitUntil("the event") { activity.store.on(today).any { it.title == "Real event" } }
        for (level in Level.entries) {
            activity.go(level, animate = true)
            settle()
            assertEquals(level, activity.level)
            shoot("screen_${name}_${level.name.lowercase()}", activity)
        }
        for (style in DayStyle.entries) {
            activity.day.choose(style)
            settle()
            val picture = shoot("screen_${name}_day_${style.name.lowercase()}", activity)
            assertEquals("The background at the top", Ui.colors.background, picture.getPixel(picture.width / 2, 8))
        }
        for (sheet in listOf(R.string.calendars, R.string.inbox, R.string.search, R.string.new_event)) {
            activity.tap(sheet)
            shoot("screen_${name}_${app.resources.getResourceEntryName(sheet)}", activity)
            activity.onBackPressed()
            settle()
        }
        activity.onBackPressed()
        settle()
        assertEquals(Level.MONTH, activity.level)
    }

    @Test fun `asks for access before anything else`() {
        val activity = open()
        assertTrue(activity.views().any { it is Welcome })
        shoot("screen_welcome", activity)
    }

    @Test fun `typing a title and saving adds the event`() {
        connect()
        val activity = open(CalendarActivity.newEvent(app, today.plusDays(3)))
        activity.views().first { it is EditText && it.isShown }.let { (it as EditText).setText("Picnic") }
        settle()
        activity.tap(R.string.done)
        waitUntil("the event to be saved") { calendar.inserted.any { it.first == "events" } }
        val event = calendar.inserted.first { it.first == "events" }.second
        assertEquals("Picnic", event.getAsString("title"))
        assertEquals(1L, event.getAsLong("calendar_id"))
        val begin = java.time.Instant.ofEpochMilli(event.getAsLong("dtstart")).atZone(zone)
        assertEquals(today.plusDays(3), begin.toLocalDate())
    }

    @Test fun `a new reminder is kept and shown on its day`() {
        connect()
        val activity = open(Intent(CalendarActivity.NEW_REMINDER))
        activity.views().first { it is EditText && it.isShown }.let { (it as EditText).setText("Water plants") }
        settle()
        activity.tap(R.string.done)
        waitUntil("the reminder") { Reminders(app).all().size == 1 }
        val due = Reminders(app).all().single().dayDue(zone)
        waitUntil("the calendar to show it") { activity.store.on(due).any { it.title == "Water plants" } }
    }

    @Test fun `a widget tap opens its day`() {
        connect()
        val activity = open(CalendarActivity.showDay(app, today.plusDays(2)))
        assertEquals(Level.DAY, activity.level)
        assertEquals(today.plusDays(2), activity.day.day)
    }
}
