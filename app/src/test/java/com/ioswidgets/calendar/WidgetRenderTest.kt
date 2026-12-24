package com.ioswidgets.calendar

import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.SizeF
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RemoteViews
import com.ioswidgets.calendar.app.CalendarActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/** Inflates the widgets as a launcher would and saves what they look like to build/screenshots. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class WidgetRenderTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val zone = ZoneId.of("Asia/Kolkata")
    private val monday = LocalDate.of(2024, 8, 12)
    private val wednesday = LocalDate.of(2025, 10, 1)
    private val large = SizeF(347f, 363f)
    private val small = SizeF(165f, 165f)

    private fun renderer(theme: Theme, day: LocalDate, time: String) = WidgetRenderer(
        context, theme, SampleData.millis(day, time, zone), zone, Labels(context, zone, is24Hour = false),
    )

    private fun agenda(theme: Theme, events: List<Event>, size: SizeF = large, day: LocalDate = monday, time: String = "10:22") =
        renderer(theme, monday, time).agenda(CalendarState.Ready(events), day, size, 1)

    private fun upNext(theme: Theme, events: List<Event>, size: SizeF = small, time: String = "09:41") =
        renderer(theme, wednesday, time).upNext(CalendarState.Ready(events), size)

    private fun shoot(name: String, views: RemoteViews, size: SizeF): View {
        val density = context.resources.displayMetrics.density
        val width = (size.width * density).toInt()
        val height = (size.height * density).toInt()
        val view = views.apply(context, FrameLayout(context))
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, width, height)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val file = File("build/screenshots/$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return view
    }

    private fun View.rows() = findViewById<ViewGroup>(R.id.events).childCount

    @Test fun `reference designs`() {
        for (theme in listOf(Theme.LIGHT, Theme.DARK)) {
            val name = theme.name.lowercase()
            val view = shoot("agenda_$name", agenda(theme, SampleData.agenda(monday, zone)), large)
            assertEquals(3, view.rows())
            assertEquals("Today, Monday", view.findViewById<View>(R.id.subtitle).contentDescription)
            // 44 dp type in Inter is about 53 dp tall and "12" about 48 dp wide.
            val number = view.findViewById<View>(R.id.day_number)
            val density = context.resources.displayMetrics.density
            assertEquals(53f, number.height / density, 2f)
            assertEquals(48f, number.width / density, 4f)
            assertEquals(2, shoot("upnext_$name", upNext(theme, SampleData.upNext(wednesday, zone)), small).rows())
        }
    }

    @Test @Config(qualifiers = "w411dp-h891dp-night-xxhdpi")
    fun `automatic theme follows dark mode`() {
        val view = shoot("agenda_auto_night", agenda(Theme.SYSTEM, SampleData.agenda(monday, zone)), large)
        val pixel = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            .also { view.draw(Canvas(it)) }.getPixel(view.width / 2, 20)
        assertEquals(Palette.card.dark, pixel)
    }

    @Test @Config(sdk = [28])
    fun `draws on Android 9`() {
        shoot("agenda_api28", agenda(Theme.LIGHT, SampleData.agenda(monday, zone)), large)
        shoot("upnext_api28", upNext(Theme.DARK, SampleData.upNext(wednesday, zone)), small)
    }

    @Test fun `awkward content and sizes`() {
        val busy = SampleData.agenda(monday, zone) + SampleData.upNext(monday, zone) + listOf(
            SampleData.agenda(monday, zone)[1].copy(id = 9, title = "🎂 Birthday dinner with a really long title that cannot fit"),
            SampleData.agenda(monday, zone)[2].copy(id = 10, title = "हिंदी मीटिंग कार्यक्रम"),
        )
        val narrow = SizeF(280f, 440f)
        val cramped = shoot("agenda_busy_narrow", agenda(Theme.LIGHT, busy, narrow, time = "13:20"), narrow)
        assertEquals("Today, Mon", cramped.findViewById<View>(R.id.subtitle).contentDescription)
        val wide = SizeF(380f, 180f)
        shoot("agenda_short", agenda(Theme.DARK, SampleData.agenda(monday, zone), wide), wide)
        shoot("agenda_other_day", agenda(Theme.LIGHT, emptyList(), large, monday.plusDays(1)), large)
        val done = agenda(Theme.LIGHT, SampleData.agenda(monday, zone), time = "18:00")
        assertEquals(1, shoot("agenda_done", done, large).rows())

        val today = SampleData.agenda(wednesday, zone)
        val tall = SizeF(180f, 230f)
        shoot("upnext_tall", upNext(Theme.LIGHT, SampleData.upNext(wednesday, zone) + today, tall), tall)
        val tiny = SizeF(130f, 120f)
        assertTrue(shoot("upnext_tiny", upNext(Theme.DARK, today, tiny), tiny).rows() >= 1)
        val hindi = listOf(today[0].copy(title = "हिंदी मीटिंग कार्यक्रम"), today[1].copy(title = "किताबें पढ़ें"))
        shoot("upnext_hindi", upNext(Theme.LIGHT, hindi), small)
        shoot("upnext_empty", upNext(Theme.DARK, emptyList()), small)
        shoot("upnext_birthday", upNext(Theme.LIGHT, listOf(SampleData.upNext(wednesday, zone)[0].copy(title = "🎂 Mum")) + today), small)
    }

    @Test fun `a single all-day event is a pill in its own colour`() {
        val holiday = SampleData.upNext(wednesday, zone)[0].copy(title = "Christmas Day", color = 0xFFBF5AF2.toInt())
        val christmas = LocalDate.of(2026, 12, 25)
        val event = holiday.copy(begin = christmas.toEpochDay() * 86_400_000, end = (christmas.toEpochDay() + 1) * 86_400_000)
        val tight = SizeF(147f, 147f)
        for (theme in listOf(Theme.LIGHT, Theme.DARK)) {
            val views = renderer(theme, christmas, "09:41").upNext(CalendarState.Ready(listOf(event)), tight)
            assertEquals(1, shoot("upnext_holiday_${theme.name.lowercase()}", views, tight).rows())
        }
    }

    @Test fun `event colours stay readable on both cards`() {
        // Google's calendar colours, with the extremes of any palette.
        val colors = listOf(0xD50000, 0xE67C73, 0xF4511E, 0xF6BF26, 0x33B679, 0x0B8043, 0x039BE5, 0x3F51B5, 0x7986CB, 0x8E24AA, 0x616161, 0x000000, 0xFFFFFF)
        for (color in colors) {
            val text = Palette.vivid(color or 0xFF000000.toInt())
            val back = Palette.wash(color or 0xFF000000.toInt())
            for ((a, b) in listOf(text.light to back.light, text.dark to back.dark)) {
                val (low, high) = listOf(a, b).map { android.graphics.Color.luminance(it) + .05f }.sorted()
                assertTrue("%06X has contrast %.1f".format(color, high / low), high / low >= 3.8f)
            }
        }
    }

    @Test fun `set-up messages`() {
        val light = renderer(Theme.LIGHT, monday, "10:22")
        shoot("agenda_permission", light.agenda(CalendarState.NeedsPermission, monday, large, 1), large)
        shoot("upnext_permission", light.upNext(CalendarState.NeedsPermission, small), small)
        shoot("upnext_account", light.upNext(CalendarState.NeedsAccount, small), small)
    }

    @Test fun `taps open this calendar, not another app`() {
        val view = shoot("agenda_taps", agenda(Theme.LIGHT, SampleData.agenda(monday, zone)), large)
        val taps = mapOf(
            view.findViewById<View>(R.id.header) to Intent.ACTION_VIEW,
            view.findViewById<View>(R.id.add) to Intent.ACTION_INSERT,
            view.findViewById<ViewGroup>(R.id.events).getChildAt(0).findViewById<View>(R.id.row) to Intent.ACTION_VIEW,
            shoot("upnext_taps", upNext(Theme.LIGHT, emptyList()), small).findViewById<View>(R.id.root) to Intent.ACTION_VIEW,
        )
        for ((target, action) in taps) {
            target.performClick()
            val opened = shadowOf(context as Application).nextStartedActivity
            assertEquals(CalendarActivity::class.java.name, opened.component?.className)
            assertEquals(action, opened.action)
        }
    }
}
