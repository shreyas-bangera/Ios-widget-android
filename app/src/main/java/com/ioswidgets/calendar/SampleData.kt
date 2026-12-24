package com.ioswidgets.calendar

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

/** Stand-in events for previews when there is no calendar to read yet. */
object SampleData {
    fun agenda(day: LocalDate, zone: ZoneId) = listOf(
        timed(1, "GYM", day, "10:30", "12:45", 0xFFE8BE3A, zone),
        timed(2, "Lunch", day, "13:15", "14:15", 0xFF159A86, zone),
        timed(3, "Call w/ Luke Skywalker", day, "14:30", "14:45", 0xFFE8703A, zone, "https://meet.google.com/abc-defg-hij"),
    )

    fun upNext(day: LocalDate, zone: ZoneId) = listOf(
        allDay(4, "Team offsite", day),
        allDay(5, "Release week", day),
        timed(6, "Portfolio work session", day, "10:00", "10:30", 0xFFE5484D, zone),
    )

    private fun timed(
        id: Long, title: String, day: LocalDate, from: String, to: String, color: Long, zone: ZoneId, video: String? = null,
    ) = Event(id, title, millis(day, from, zone), millis(day, to, zone), false, color.toInt(), video)

    private fun allDay(id: Long, title: String, day: LocalDate) = Event(
        id, title, day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        day.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(), true, 0xFF0A84FF.toInt(),
    )

    fun millis(day: LocalDate, time: String, zone: ZoneId) =
        day.atTime(LocalTime.parse(time)).atZone(zone).toInstant().toEpochMilli()
}
