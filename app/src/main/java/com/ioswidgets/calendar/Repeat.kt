package com.ioswidgets.calendar

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** The repeat choices offered in the editor. [CUSTOM] is any other rule, which is kept as it is. */
enum class Repeat(val rule: String?, val label: Int) {
    NEVER(null, R.string.repeat_never),
    DAILY("FREQ=DAILY", R.string.repeat_daily),
    WEEKDAYS("FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR", R.string.repeat_weekdays),
    WEEKLY("FREQ=WEEKLY", R.string.repeat_weekly),
    FORTNIGHTLY("FREQ=WEEKLY;INTERVAL=2", R.string.repeat_fortnightly),
    MONTHLY("FREQ=MONTHLY", R.string.repeat_monthly),
    YEARLY("FREQ=YEARLY", R.string.repeat_yearly),
    CUSTOM(null, R.string.repeat_custom),
}

/** The small part of iCalendar recurrence rules (RFC 5545) that editing a series needs. */
object Rrule {
    private val DATE = DateTimeFormatter.ofPattern("yyyyMMdd")
    private val INSTANT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)

    private fun parts(rule: String): Map<String, String> = rule.split(';').filter { '=' in it }
        .associate { it.substringBefore('=').uppercase() to it.substringAfter('=') }

    private fun join(parts: Map<String, String>) = parts.entries.joinToString(";") { "${it.key}=${it.value}" }

    fun repeatOf(rule: String?): Repeat {
        if (rule.isNullOrEmpty()) return Repeat.NEVER
        val parts = parts(rule) - setOf("UNTIL", "COUNT", "WKST")
        val days = parts["BYDAY"]?.split(',')?.toSet().orEmpty()
        val interval = parts["INTERVAL"] ?: "1"
        val plain = (parts.keys - setOf("FREQ", "INTERVAL")).isEmpty()
        return when {
            parts["FREQ"] == "WEEKLY" && (parts.keys - setOf("FREQ", "INTERVAL", "BYDAY")).isEmpty() -> when {
                days == setOf("MO", "TU", "WE", "TH", "FR") && interval == "1" -> Repeat.WEEKDAYS
                days.size > 1 -> Repeat.CUSTOM
                interval == "1" -> Repeat.WEEKLY
                interval == "2" -> Repeat.FORTNIGHTLY
                else -> Repeat.CUSTOM
            }
            interval != "1" -> Repeat.CUSTOM
            parts["FREQ"] == "DAILY" && plain -> Repeat.DAILY
            parts["FREQ"] == "MONTHLY" && (parts.keys - setOf("FREQ", "INTERVAL", "BYMONTHDAY")).isEmpty() &&
                "," !in parts["BYMONTHDAY"].orEmpty() -> Repeat.MONTHLY
            parts["FREQ"] == "YEARLY" && (parts.keys - setOf("FREQ", "INTERVAL", "BYMONTHDAY", "BYMONTH")).isEmpty() -> Repeat.YEARLY
            else -> Repeat.CUSTOM
        }
    }

    /** The last day the rule may fall on, if it has one. */
    fun until(rule: String?, zone: ZoneId): LocalDate? {
        val value = rule?.let(::parts)?.get("UNTIL") ?: return null
        return runCatching {
            if (value.length > 8) {
                Instant.from(INSTANT.parse(value.trimEnd('Z') + "Z")).atZone(zone).toLocalDate()
            } else {
                LocalDate.parse(value, DATE)
            }
        }.getOrNull()
    }

    fun count(rule: String?): Int? = rule?.let(::parts)?.get("COUNT")?.toIntOrNull()

    fun build(repeat: Repeat, custom: String?, until: LocalDate?, allDay: Boolean, zone: ZoneId): String? {
        val rule = (if (repeat == Repeat.CUSTOM) custom else repeat.rule) ?: return null
        return withUntil(rule, until, allDay, zone)
    }

    private fun withUntil(rule: String, until: LocalDate?, allDay: Boolean, zone: ZoneId): String {
        // A chosen end date replaces a count; without one, a custom rule keeps its count.
        val parts = parts(rule) - "UNTIL"
        if (until == null) return join(parts)
        val value = if (allDay) DATE.format(until) else INSTANT.format(until.atTime(23, 59, 59).atZone(zone).toInstant())
        return join(parts - "COUNT" + ("UNTIL" to value))
    }

    /** The same rule, stopping just before the occurrence that starts at [begin]. */
    fun endingBefore(rule: String, begin: Long, allDay: Boolean): String {
        val last = Instant.ofEpochMilli(begin - 1000)
        val value = if (allDay) DATE.format(last.atZone(ZoneOffset.UTC)) else INSTANT.format(last)
        return join(parts(rule) - "COUNT" - "UNTIL" + ("UNTIL" to value))
    }

    fun withCount(rule: String, count: Int): String = join(parts(rule) - "UNTIL" + ("COUNT" to "$count"))
}
