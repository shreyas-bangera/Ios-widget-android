package com.ioswidgets.calendar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Repeat rules, durations and the dates of repeating reminders. */
class EditingTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val day = LocalDate.of(2026, 1, 30) // A Friday

    private fun at(date: LocalDate, time: String) = SampleData.millis(date, time, zone)

    @Test fun `recognises the usual repeats and keeps the rest as custom`() {
        val rules = mapOf(
            null to Repeat.NEVER, "FREQ=DAILY;COUNT=5" to Repeat.DAILY, "FREQ=DAILY;INTERVAL=3" to Repeat.CUSTOM,
            "FREQ=WEEKLY;WKST=SU;BYDAY=FR" to Repeat.WEEKLY, "FREQ=WEEKLY;INTERVAL=2;BYDAY=FR" to Repeat.FORTNIGHTLY,
            "FREQ=WEEKLY;BYDAY=FR,MO,TU,TH,WE" to Repeat.WEEKDAYS, "FREQ=WEEKLY;BYDAY=TU,TH" to Repeat.CUSTOM,
            "FREQ=MONTHLY;BYMONTHDAY=30" to Repeat.MONTHLY, "FREQ=MONTHLY;BYDAY=2TU" to Repeat.CUSTOM,
            "FREQ=YEARLY;UNTIL=20300101" to Repeat.YEARLY,
        )
        for ((rule, repeat) in rules) assertEquals(rule, repeat, Rrule.repeatOf(rule))
    }

    @Test fun `the last day survives being written and read back`() {
        for (allDay in listOf(true, false)) {
            val rule = Rrule.build(Repeat.WEEKLY, null, day, allDay, zone)
            assertEquals(day, Rrule.until(rule, zone))
            assertEquals(Repeat.WEEKLY, Rrule.repeatOf(rule))
        }
        assertNull(Rrule.build(Repeat.NEVER, null, day, false, zone))
        assertEquals("FREQ=DAILY;INTERVAL=3;COUNT=4", Rrule.build(Repeat.CUSTOM, "FREQ=DAILY;INTERVAL=3;COUNT=4", null, false, zone))
    }

    @Test fun `splitting a series ends the first part before the chosen occurrence`() {
        assertEquals("FREQ=DAILY;UNTIL=20260130T032959Z", Rrule.endingBefore("FREQ=DAILY;COUNT=9", at(day, "09:00"), false))
        assertEquals("FREQ=DAILY;UNTIL=20260129", Rrule.endingBefore("FREQ=DAILY", day.toEpochDay() * 86_400_000, true))
        assertEquals("FREQ=DAILY;COUNT=4", Rrule.withCount("FREQ=DAILY;COUNT=9", 4))
    }

    @Test fun `durations are read in every form calendars use`() {
        val hour = 3_600_000L
        for ((text, millis) in mapOf("P3600S" to hour, "PT1H30M" to hour * 3 / 2, "P1D" to 24 * hour, "P1W" to 168 * hour, "P1DT2H" to 26 * hour)) {
            assertEquals(text, millis, Durations.millis(text))
        }
    }

    private fun next(repeat: Repeat, now: LocalDate): LocalDate? =
        Reminder(1, "R", due = at(day, "09:00"), repeat = repeat).next(at(now, "12:00"), zone)
            ?.let { Instant.ofEpochMilli(it.due).atZone(zone).toLocalDate() }

    @Test fun `a repeating reminder moves on to its next date`() {
        assertNull(next(Repeat.NEVER, day))
        assertEquals(LocalDate.of(2026, 1, 31), next(Repeat.DAILY, day))
        assertEquals(LocalDate.of(2026, 2, 2), next(Repeat.WEEKDAYS, day))
        assertEquals(LocalDate.of(2026, 2, 28), next(Repeat.MONTHLY, day))
        // The short month in between does not pull later ones forward.
        assertEquals(LocalDate.of(2026, 3, 30), next(Repeat.MONTHLY, LocalDate.of(2026, 3, 1)))
        assertEquals(LocalDate.of(2027, 1, 30), next(Repeat.YEARLY, day))
    }
}
