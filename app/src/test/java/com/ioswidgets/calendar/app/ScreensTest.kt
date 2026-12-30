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
import com.ioswidgets.calendar.Accent
import com.ioswidgets.calendar.Cover
import com.ioswidgets.calendar.FakeCalendar
import com.ioswidgets.calendar.Kind
import com.ioswidgets.calendar.Look
import com.ioswidgets.calendar.Looks
import com.ioswidgets.calendar.Prefs
import com.ioswidgets.calendar.R
import com.ioswidgets.calendar.Reminders
import com.ioswidgets.calendar.SampleData
import com.ioswidgets.calendar.Scene
import com.ioswidgets.calendar.WidgetView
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
    /** Taps a row or menu item by its words. */
    private fun CalendarActivity.tap(label: Int, text: Boolean) {
        check(text)
        var view: View = views().last { it is TextView && it.isShown && it.text.toString() == getString(label) }
        while (!view.isClickable) view = view.parent as View
        view.performClick()
        settle()
    }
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

    /** A few ordinary days, with three things on today. */
    private fun fill() {
        connect()
        calendar.db.execSQL("DELETE FROM instances")
        fun add(id: Int, title: String, day: LocalDate, time: String?, color: Long, place: String = "") {
            val begin = if (time == null) day.toEpochDay() * 86_400_000 else SampleData.millis(day, time, zone)
            val end = begin + if (time == null) 86_400_000 else 3_600_000
            calendar.db.execSQL("INSERT INTO instances VALUES ($id, 1, ?, $begin, $end, ${if (time == null) 1 else 0}, ${color.toInt()}, '$place', '', 1, 1, NULL)", arrayOf(title))
        }
        add(9, "New Year's Eve", today, null, 0xFFB79CFF)
        add(11, "Gym", today, "18:00", 0xFF5CD68A)
        add(12, "Dinner", today, "20:30", 0xFFFFA37A, "Blue Door")
        val first = today.withDayOfMonth(1)
        add(13, "Dentist", first.plusDays(6), "10:00", 0xFFB79CFF)
        add(14, "Coffee", first.plusDays(7), "10:00", 0xFF5CD68A)
        add(15, "Flight to Goa", first.plusDays(12), "10:00", 0xFFFFA37A)
    }

    private fun everyLook(name: String) {
        fill()
        val activity = open()
        waitUntil("the events") { activity.store.on(today).size == 3 }
        settle()
        shoot("new_${name}_month", activity)
        for ((kind, scene) in listOf(Kind.FIREWORKS to Cover.Auto, Kind.GYM to Cover.Auto, Kind.FOOD to Cover.None)) {
            Looks(app).set(9, Look(kind, scene))
            calendar.db.execSQL("DELETE FROM events")
            val begin = today.toEpochDay() * 86_400_000
            calendar.db.execSQL(
                "INSERT INTO events VALUES (9, 1, ?, '', 'Special day', $begin, ${begin + 86_400_000}, NULL, 1, NULL, 'UTC', 1, ${0xFFB79CFF.toInt()}, 0, 'me@example.com', 0, NULL)",
                arrayOf("New Year's Eve"),
            )
            activity.open(holiday())
            waitUntil("the event") { activity.shows("New Year's Eve") }
            repeat(4) { settle() }
            shoot("new_${name}_event_${kind.name.lowercase()}", activity)
            if (kind == Kind.FIREWORKS) {
                activity.tap(R.string.image, text = true)
                repeat(4) { settle() }
                shoot("new_${name}_images", activity)
                activity.tap(R.string.image, text = true)
                activity.tap(R.string.icon, text = true)
                shoot("new_${name}_icons", activity)
            }
            activity.onBackPressed()
            settle()
        }
        activity.tap(R.string.calendars)
        activity.tap(R.string.accent_color, text = true)
        activity.views().last { it is android.widget.ScrollView && it.isShown }.scrollTo(0, 900)
        shoot("new_${name}_settings", activity)
    }

    @Test @Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi") fun `the new look in the dark`() = everyLook("dark")

    @Test @Config(sdk = [34]) fun `the new look in the light`() = everyLook("light")

    @Test fun `the arrows and a sideways swipe turn the month`() {
        fill()
        val activity = open()
        val start = activity.month.month
        for ((by, expected) in listOf(1 to 1, 1 to 2, -1 to 1)) {
            activity.month.turn(by)
            settle()
            assertEquals(start + expected, activity.month.month)
            assertEquals(start + expected, monthIndex(activity.month.selected))
        }
        activity.month.onDrag(300f, 0f, true)
        activity.month.onRelease(3000f, 0f, true)
        activity.month.turn(-1) // Before the first turn has finished.
        settle()
        assertEquals(start - 1, activity.month.month)
        activity.goTo(today.plusMonths(7))
        settle()
        assertEquals(monthIndex(today.plusMonths(7)), activity.month.month)
    }

    @Test fun `swiping the month turns one page, slow or fast`() {
        fill()
        val activity = open()
        val view = activity.window.decorView
        val y = activity.month.gridTop + 120f.dp
        fun swipe(from: Float, to: Float, time: Long, steps: Int) {
            val start = android.os.SystemClock.uptimeMillis()
            fun send(action: Int, at: Float, x: Float) {
                val event = android.view.MotionEvent.obtain(start, start + (at * time).toLong(), action, x, y, 0)
                view.dispatchTouchEvent(event)
                event.recycle()
            }
            send(android.view.MotionEvent.ACTION_DOWN, 0f, from)
            for (i in 1..steps) send(android.view.MotionEvent.ACTION_MOVE, i / steps.toFloat(), lerp(from, to, i / steps.toFloat()))
            send(android.view.MotionEvent.ACTION_UP, 1f, to)
            settle()
        }
        val start = activity.month.month
        val wide = view.width.toFloat()
        swipe(wide * .85f, wide * .2f, 220, 14)
        assertEquals("Fast", start + 1, activity.month.month)
        swipe(wide * .2f, wide * .85f, 900, 40)
        assertEquals("Slow and back", start, activity.month.month)
        swipe(wide * .9f, wide * .75f, 900, 20)
        assertEquals("Not far enough", start, activity.month.month)
        swipe(wide * .7f, wide * .4f, 90, 2)
        assertEquals("A flick in two steps", start + 1, activity.month.month)
        swipe(wide * .2f, wide * .8f, 1500, 1)
        assertEquals("One long step, as on a busy phone", start, activity.month.month)
        swipe(wide * .8f, wide * .2f, 325, 0)
        assertEquals("Only down and up", start + 1, activity.month.month)
    }

    @Test fun `a second tap on a day opens it`() {
        fill()
        val activity = open()
        val other = if (today.dayOfMonth == 1) today.plusDays(1) else today.withDayOfMonth(1)
        activity.month.onDay(other)
        settle()
        assertEquals(Level.MONTH, activity.level)
        activity.month.onDay(other)
        settle()
        assertEquals(Level.DAY, activity.level)
        assertEquals(other, activity.day.day)
    }

    @Test fun `the accent is red until another is chosen`() {
        connect()
        open()
        assertEquals(Accent.RED.tone.light, Ui.colors.tint)
        val activity = open()
        activity.tap(R.string.calendars)
        activity.tap(R.string.accent_color, text = true)
        activity.tap(R.string.lavender)
        assertEquals(Accent.LAVENDER, Prefs(app).accent)
        open()
        assertEquals(Accent.LAVENDER.tone.light, Ui.colors.tint)
    }

    @Test fun `a picture and an icon stay with their event`() {
        val activity = openHoliday()
        activity.tap(R.string.image, text = true)
        activity.tap(R.string.beach)
        activity.tap(R.string.icon, text = true)
        activity.tap(R.string.coffee)
        assertEquals(Look(Kind.COFFEE, Cover.Picture(Scene.BEACH)), Looks(app).of(9))
        val title = activity.views().first { it is TextView && it.isShown && it.text.toString() == "Christmas" }
        assertEquals("The title keeps its margin", 20.dp, title.left)
        assertEquals("Nothing in the calendar itself changes", 0, calendar.updated.count { it.first == "events" })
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

    private fun holiday() = (today.toEpochDay() * 86_400_000).let { com.ioswidgets.calendar.Event(9, "Christmas", it, it + 86_400_000, true, 0) }

    private fun openHoliday(rule: String? = null): CalendarActivity {
        connect()
        calendar.db.execSQL("UPDATE calendars SET calendar_displayName = 'a.rather.long.address@example.com'")
        for ((key, color) in listOf("1" to 0xFF7986CB, "5" to 0xFFF6BF26, "11" to 0xFFD50000)) {
            calendar.db.execSQL("INSERT INTO colors VALUES ('me@example.com', 'com.google', 1, '$key', ${color.toInt()})")
        }
        val begin = today.toEpochDay() * 86_400_000
        calendar.db.execSQL(
            "INSERT INTO events VALUES (9, 1, 'Christmas', '', '', $begin, ${begin + 86_400_000}, NULL, 1, ?, 'UTC', 1, ${0xFF0A84FF.toInt()}, 0, 'me@example.com', 0, NULL)",
            arrayOf(rule),
        )
        return open(CalendarActivity.showEvent(app, holiday())).also { activity -> waitUntil("the event") { activity.shows("Christmas") } }
    }

    @Test @Config(qualifiers = "w360dp-h780dp-night-xxhdpi") fun `labels stay whole beside long values`() {
        val activity = openHoliday()
        activity.tap(R.string.color, text = true)
        shoot("sheet_event", activity)
        for (label in listOf(R.string.calendar, R.string.color, R.string.show_as)) {
            val view = activity.views().first { it is TextView && it.isShown && it.text.toString() == activity.getString(label) } as TextView
            assertEquals(activity.getString(label), 1, view.lineCount)
        }
    }

    @Test fun `picking a colour saves the account's own id for it`() {
        val activity = openHoliday()
        activity.tap(R.string.banana)
        waitUntil("the colour to be saved") { calendar.updated.any { it.first == "events" } }
        val change = calendar.updated.single { it.first == "events" }.second
        assertEquals("5", change.getAsString("eventColor_index"))
        assertEquals("Only the colour changes", 1, change.size())
    }

    @Test fun `a repeating event asks which ones to colour`() {
        val activity = openHoliday("FREQ=YEARLY")
        activity.tap(R.string.tomato)
        assertTrue(calendar.updated.none { it.first == "events" })
        activity.tap(R.string.color_all, text = true)
        waitUntil("the colour to be saved") { calendar.updated.any { it.first == "events" } }
        assertEquals("11", calendar.updated.single { it.first == "events" }.second.getAsString("eventColor_index"))
    }

    @Test @Config(qualifiers = "w360dp-h780dp-night-xxhdpi") fun `a new event is saved in the chosen colour`() {
        connect()
        val activity = open(CalendarActivity.newEvent(app, today))
        activity.views().first { it is EditText && it.isShown }.let { (it as EditText).setText("Picnic") }
        activity.tap(R.string.color, text = true)
        activity.tap(R.string.purple)
        activity.views().first { it is android.widget.ScrollView && it.isShown }.scrollTo(0, 1500)
        shoot("sheet_editor", activity)
        activity.tap(R.string.done)
        waitUntil("the event to be saved") { calendar.inserted.any { it.first == "events" } }
        assertEquals(0xFFAF52DE.toInt(), calendar.inserted.first { it.first == "events" }.second.getAsInteger("eventColor"))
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

    @Test fun `other apps open a day`() {
        connect()
        val activity = open(CalendarActivity.showDay(app, today.plusDays(2)))
        assertEquals(Level.DAY, activity.level)
        assertEquals(today.plusDays(2), activity.day.day)
    }

    @Test fun `a widget tap opens the month, or whatever was chosen`() {
        connect()
        val date = today.plusDays(40)
        fun tap() = CalendarActivity.fromWidget(CalendarActivity.showDay(app, date))
        val controller = Robolectric.buildActivity(CalendarActivity::class.java, tap()).setup()
        val activity = controller.get()
        settle()
        assertEquals(Level.MONTH, activity.level)
        assertEquals(date, activity.month.selected)
        assertEquals(monthIndex(date), activity.month.month)
        // The setting is read at each tap, also while the calendar is already open somewhere else.
        for (view in listOf(WidgetView.DAY, WidgetView.MONTH, WidgetView.YEAR, WidgetView.MONTH)) {
            Prefs(app).widgetView = view
            controller.newIntent(tap())
            settle()
            assertEquals(view.name, activity.level.name)
            if (view == WidgetView.DAY) assertEquals(date, activity.day.day)
            if (view == WidgetView.MONTH) assertEquals(date, activity.month.selected)
        }
    }

    @Test fun `tapping an event on a widget opens it over the chosen view`() {
        val event = holiday()
        openHoliday()
        val tap = CalendarActivity.fromWidget(CalendarActivity.showEvent(app, event))
        val activity = open(tap)
        waitUntil("the event") { activity.shows("Christmas") }
        assertEquals(Level.MONTH, activity.level)
        Prefs(app).widgetOpensEvents = false
        val plain = open(tap)
        assertEquals(Level.MONTH, plain.level)
        assertTrue("No event sheet", plain.views().none { it.isShown && it.contentDescription == app.getString(R.string.close) })
    }
}
