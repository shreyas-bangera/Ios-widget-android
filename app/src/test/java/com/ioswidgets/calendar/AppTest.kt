package com.ioswidgets.calendar

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.job.JobScheduler
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Looper
import android.provider.CalendarContract
import android.view.View
import android.view.ViewGroup
import android.widget.Switch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/** The settings screen, and widgets refreshed through the real provider, renderer and scheduler. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class AppTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val zone = ZoneId.systemDefault()

    private fun connect(day: LocalDate = LocalDate.now()) {
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)
        val db = Robolectric.setupContentProvider(FakeCalendar::class.java, CalendarContract.AUTHORITY).db
        db.execSQL("INSERT INTO calendars VALUES (1, 'Personal', 'me@example.com', 'com.google', ${0xFF039BE5.toInt()}, 1, 1, 1, 700, 'me@example.com')")
        db.execSQL("INSERT INTO calendars VALUES (2, 'Holidays', 'me@example.com', 'com.google', ${0xFF0B8043.toInt()}, 0, 0, 0, 200, 'me@example.com')")
        val begin = SampleData.millis(day, "00:00", zone)
        val end = SampleData.millis(day.plusDays(1), "00:00", zone)
        db.execSQL("INSERT INTO instances VALUES (7, 1, 'Real event', $begin, $end, 0, ${0xFF039BE5.toInt()}, '', '', 1, 1, NULL)")
    }

    /** Lets background work post its results to the main thread until [ready], or fails after 20 s. */
    private fun waitUntil(what: String, ready: () -> Boolean) {
        repeat(400) {
            shadowOf(Looper.getMainLooper()).idle()
            if (ready()) return
            Thread.sleep(50)
        }
        throw AssertionError("Timed out waiting for $what\n" + ShadowLog.getLogsForTag("CalendarWidgets").joinToString("\n") { "${it.msg} ${it.throwable?.stackTraceToString()}" })
    }

    private fun screen(name: String): WidgetSettingsActivity {
        val activity = Robolectric.buildActivity(WidgetSettingsActivity::class.java).setup().get()
        waitUntil("previews") { activity.findViewById<ViewGroup>(R.id.upnext_preview).childCount > 0 }
        val content = activity.findViewById<ViewGroup>(R.id.scroll).getChildAt(0)
        val bitmap = Bitmap.createBitmap(content.width, content.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(activity.getColor(R.color.screen))
        content.draw(canvas)
        val file = File("build/screenshots/$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return activity
    }

    @Test fun `first run asks for access and previews samples`() {
        val activity = screen("app_first_run")
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.connect).visibility)
        assertTrue(activity.findViewById<ViewGroup>(R.id.agenda_preview).childCount > 0)
    }

    @Test @Config(qualifiers = "w411dp-h891dp-night-xxhdpi")
    fun `connected screen lists calendars and remembers switches`() {
        connect()
        val activity = screen("app_connected_night")
        assertEquals(View.GONE, activity.findViewById<View>(R.id.connect).visibility)
        val switches = mutableListOf<Switch>()
        fun collect(view: View) {
            if (view is Switch) switches += view
            if (view is ViewGroup) for (i in 0 until view.childCount) collect(view.getChildAt(i))
        }
        collect(activity.findViewById(R.id.calendars))
        assertEquals(listOf(true, false), switches.map { it.isChecked })
        switches[1].performClick()
        assertEquals(true, Prefs(app).calendarEnabled(2))
    }

    @Test fun `refresh draws events and schedules the next one`() = refreshes()

    @Test @Config(sdk = [28]) fun `refresh works on Android 9`() = refreshes()

    @Test @Config(sdk = [36]) fun `refresh works on Android 16`() = refreshes()

    private fun refreshes() {
        connect()
        val shadow = shadowOf(AppWidgetManager.getInstance(app))
        val agenda = shadow.createWidget(AgendaWidget::class.java, R.layout.widget_loading)
        val upNext = shadow.createWidget(UpNextWidget::class.java, R.layout.widget_loading)
        fun text(widget: Int, id: Int) = shadow.getViewFor(widget)?.findViewById<View>(id)?.contentDescription
        for (id in listOf(agenda, upNext)) waitUntil("the event on widget $id") { text(id, R.id.title) == "Real event" }
        val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))
        waitUntil("the next refresh alarm") { alarms.peekNextScheduledAlarm() != null }
        val jobs = app.getSystemService(JobScheduler::class.java)
        waitUntil("the calendar change job") { jobs.allPendingJobs.size == 1 }

        // Tapping tomorrow in the week strip switches only the large widget.
        val tomorrow = LocalDate.now().plusDays(1)
        val tap = Intent(app, AgendaWidget::class.java).setAction(AgendaWidget.ACTION_SELECT_DAY)
            .setData(Uri.parse("widget://$agenda/${tomorrow.toEpochDay()}"))
        AgendaWidget().onReceive(app, tap)
        waitUntil("tomorrow to be shown") { text(agenda, R.id.day_number) == tomorrow.dayOfMonth.toString() }
        assertEquals(LocalDate.now().dayOfMonth.toString(), text(upNext, R.id.day_number))
    }
}
