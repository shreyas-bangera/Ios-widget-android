package com.ioswidgets.calendar.app

import com.ioswidgets.calendar.Event
import com.ioswidgets.calendar.SampleData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Where events land on the month and day grids, and what is read from a typed title. */
class LayoutTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val day = LocalDate.of(2026, 12, 24) // A Thursday

    private fun event(id: Long, from: String, to: String, last: LocalDate = day) =
        Event(id, "E$id", SampleData.millis(day, from, zone), SampleData.millis(last, to, zone), allDay = false, color = 0)

    private fun placed(vararg events: Event) = DayLayout(day, events.toList(), zone).blocks.map { Triple(it.event.id, it.left, it.right) }

    @Test fun `overlapping events share the width`() {
        assertEquals(
            listOf(Triple(1L, 0f, .5f), Triple(2L, .5f, 1f), Triple(3L, 0f, 1f)),
            placed(event(1, "09:00", "10:00"), event(2, "09:30", "10:30"), event(3, "11:00", "12:00")),
        )
        // The third overlaps only the first two of three columns, so it reaches as far as it can.
        assertEquals(
            listOf(Triple(1L, 0f, 1 / 3f), Triple(2L, 1 / 3f, 2 / 3f), Triple(3L, 2 / 3f, 1f), Triple(4L, 1 / 3f, 1f)),
            placed(event(1, "09:00", "12:00"), event(2, "09:15", "10:00"), event(3, "09:30", "10:00"), event(4, "10:30", "11:00")),
        )
    }

    @Test fun `events through midnight are cut to the day`() {
        val late = event(1, "22:00", "02:00", day.plusDays(1))
        val first = DayLayout(day, listOf(late), zone).blocks.single()
        val second = DayLayout(day.plusDays(1), listOf(late), zone).blocks.single()
        assertEquals(listOf(1320, 1440, 0, 120), listOf(first.start, first.end, second.start, second.end))
    }

    @Test fun `a trip keeps one lane across the week`() {
        val trip = Event(1, "Trip", 0, 1, true, 0)
        val single = Event(2, "Single", 5, 6, false, 0)
        val row = WeekRow.of(List(7) { listOfNotNull(trip.takeIf { _ -> it in 2..5 }, single.takeIf { _ -> it == 3 }) })
        assertEquals(listOf(listOf(1, 2, 5, 0), listOf(2, 3, 3, 1)), row.bars.map { listOf(it.event.id.toInt(), it.from, it.to, it.lane) })
        assertEquals(listOf(0, 0, 1, 2, 1, 1, 0), (0..6).map(row::count))
    }

    private fun read(text: String) = QuickText.read(text, day)

    @Test fun `understands dates and times in a title`() {
        fun t(hour: Int, minute: Int = 0) = LocalTime.of(hour, minute)
        assertEquals(Guess("Lunch", day.plusDays(1), t(13), t(14)), read("Lunch tomorrow 1-2pm"))
        assertEquals(Guess("Workshop", null, t(11), t(13)), read("Workshop 11-1pm"))
        assertEquals(Guess("Call Sam", LocalDate.of(2026, 12, 28), t(15, 30), null), read("Call Sam Monday at 3:30pm"))
        assertEquals(Guess("Dentist", LocalDate.of(2027, 1, 5), t(9), null), read("Dentist 5 Jan 9am"))
        assertEquals(Guess("Film", day, t(20), null), read("Film tonight"))
    }

    @Test fun `leaves ordinary titles alone`() {
        for (text in listOf("Lunch", "Sunday roast ideas", "Chapter 3 to 5", "Flight 13:00pm", "tomorrow", "31 Feb")) assertNull(text, read(text))
    }
}
