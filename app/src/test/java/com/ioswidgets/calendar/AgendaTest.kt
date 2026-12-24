package com.ioswidgets.calendar

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
class AgendaTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val zone = ZoneId.of("Asia/Kolkata")
    private val day = LocalDate.of(2024, 8, 12)

    private fun at(time: String, on: LocalDate = day) = SampleData.millis(on, time, zone)
    private fun event(from: Long, to: Long) = Event(1, "E", from, to, false, 0)
    private fun allDay(from: LocalDate, until: LocalDate) = Event(
        2, "A", from.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        until.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(), true, 0,
    )

    @Test fun `all-day events stay on their own date in every time zone`() {
        val event = allDay(day, day.plusDays(1))
        for (id in listOf("Asia/Kolkata", "America/Los_Angeles", "Pacific/Auckland")) {
            val z = ZoneId.of(id)
            assertTrue(event.isOn(day, z))
            assertFalse(event.isOn(day.minusDays(1), z))
            assertFalse(event.isOn(day.plusDays(1), z))
        }
    }

    @Test fun `event ending at midnight does not spill into the next day`() {
        val event = event(at("22:00"), at("00:00", day.plusDays(1)))
        assertTrue(event.isOn(day, zone))
        assertFalse(event.isOn(day.plusDays(1), zone))
    }

    @Test fun `today drops finished events, other days keep them`() {
        val events = SampleData.agenda(day, zone)
        assertEquals(listOf("Lunch", "Call w/ Luke Skywalker"), Agenda.eventsFor(events, day, at("12:45"), zone).map { it.title })
        assertEquals(3, Agenda.eventsFor(events, day, at("12:45", day.plusDays(1)), zone).size)
    }

    @Test fun `countdown rounds up and stops at the start`() {
        val event = event(at("10:30"), at("11:00"))
        assertEquals(8, Agenda.minutesUntil(event, at("10:22")))
        assertEquals(8, Agenda.minutesUntil(event, at("10:22") + 1_000))
        assertNull(Agenda.minutesUntil(event, at("10:30")))
        assertNull(Agenda.minutesUntil(event, at("09:30")))
    }

    @Test fun `refresh falls on the next visible change`() {
        val events = listOf(event(at("10:30"), at("11:00")))
        assertEquals(at("09:31"), Agenda.nextRefresh(events, at("08:00"), zone))
        assertEquals(at("10:23"), Agenda.nextRefresh(events, at("10:22"), zone))
        assertEquals(at("10:30"), Agenda.nextRefresh(events, at("10:29"), zone))
        assertEquals(at("11:00"), Agenda.nextRefresh(events, at("10:30"), zone))
        assertEquals(at("00:00", day.plusDays(1)), Agenda.nextRefresh(events, at("11:00"), zone))
    }

    @Test fun `time ranges match the design`() {
        val labels = Labels(context, zone, is24Hour = false)
        assertEquals("10:30 AM – 12:45 PM", labels.timeRange(event(at("10:30"), at("12:45")), day))
        assertEquals("1:15 – 2:15 PM", labels.timeRange(event(at("13:15"), at("14:15")), day))
        assertEquals("10–10:30AM", labels.compactTimeRange(event(at("10:00"), at("10:30")), day))
        assertEquals("From 9:00 PM", labels.timeRange(event(at("21:00"), at("02:00", day.plusDays(1))), day))
        assertEquals("Until 2:00 AM", labels.timeRange(event(at("21:00", day.minusDays(1)), at("02:00")), day))
        val clock24 = Labels(context, zone, is24Hour = true)
        assertEquals("10:30 – 12:45", clock24.timeRange(event(at("10:30"), at("12:45")), day))
        assertEquals("10:00–10:30", clock24.compactTimeRange(event(at("10:00"), at("10:30")), day))
    }

    @Test fun `finds video links and ignores others`() {
        assertEquals("https://meet.google.com/abc-defg-hij", Agenda.findVideoLink(null, "Join: https://meet.google.com/abc-defg-hij\nBye"))
        assertEquals("https://us02web.zoom.us/j/123?pwd=x", Agenda.findVideoLink("""<a href="https://us02web.zoom.us/j/123?pwd=x">"""))
        assertNull(Agenda.findVideoLink("https://example.com/zoom.us/j/1", ""))
    }
}
