package com.ioswidgets.calendar.app

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters

/** When something is, as read from a title like "Lunch with Sam tomorrow 1-2pm". */
data class Guess(val title: String, val day: LocalDate?, val from: LocalTime?, val to: LocalTime?)

/** Finds a day and time in English titles, so that typing them is enough. */
object QuickText {
    private const val NAMES = "mon(?:day)?|tue(?:s|sday)?|wed(?:nesday)?|thu(?:rs|rsday)?|fri(?:day)?|sat(?:urday)?|sun(?:day)?"
    private const val MONTHS = "jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sep(?:t|tember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?"
    private val ORDER = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

    private val WORD_DAY = Regex("""\b(today|tonight|tomorrow)\b""", RegexOption.IGNORE_CASE)
    private val WEEKDAY = Regex("""\b(?:(?:on|next|this)\s+)?($NAMES)\b""", RegexOption.IGNORE_CASE)
    private val DATE = Regex("""\b(?:on\s+)?(?:(\d{1,2})(?:st|nd|rd|th)?\s+($MONTHS)|($MONTHS)\s+(\d{1,2})(?:st|nd|rd|th)?)\b""", RegexOption.IGNORE_CASE)
    private val RANGE = Regex("""\b(?:from\s+|at\s+)?(\d{1,2})(?::(\d{2}))?\s*(am|pm)?\s*(?:-|–|to)\s*(\d{1,2})(?::(\d{2}))?\s*(am|pm)\b""", RegexOption.IGNORE_CASE)
    private val TIME = Regex("""\b(?:at\s+)?(\d{1,2})(?::(\d{2}))?\s*(am|pm)\b|\b(?:at\s+)(\d{1,2}):(\d{2})\b""", RegexOption.IGNORE_CASE)
    private val NOON = Regex("""\b(?:at\s+)?(noon|midday)\b""", RegexOption.IGNORE_CASE)

    fun read(text: String, today: LocalDate): Guess? {
        var rest = text
        var day: LocalDate? = null
        var from: LocalTime? = null
        var to: LocalTime? = null
        fun take(match: MatchResult) { rest = rest.removeRange(match.range) }

        RANGE.find(rest)?.let {
            val (h1, m1, p1, h2, m2, p2) = it.destructured
            val end = time(h2, m2, p2) ?: return@let
            // "11-1pm" starts in the morning, "1-2pm" does not.
            val start = if (p1.isNotEmpty()) time(h1, m1, p1) else time(h1, m1, p2)?.takeIf { t -> t < end } ?: time(h1, m1, "am")
            from = start ?: return@let
            to = end
            take(it)
        }
        if (from == null) TIME.find(rest)?.let {
            val (h, m, p, h24, m24) = it.destructured
            from = (if (p.isNotEmpty()) time(h, m, p) else time(h24, m24, "")) ?: return@let
            take(it)
        }
        if (from == null) NOON.find(rest)?.let {
            from = LocalTime.NOON
            take(it)
        }
        val word = WORD_DAY.find(rest)
        val date = DATE.find(rest)
        val weekday = WEEKDAY.find(rest)
        when {
            word != null -> {
                day = if (word.value.equals("tomorrow", true)) today.plusDays(1) else today
                if (word.value.equals("tonight", true) && from == null) from = LocalTime.of(20, 0)
                take(word)
            }
            date != null -> {
                val (d1, name1, name2, d2) = date.destructured
                val month = ORDER.indexOf((name1 + name2).take(3).lowercase()) + 1
                val found = runCatching { LocalDate.of(today.year, month, (d1 + d2).toInt()) }.getOrNull()
                if (found != null) {
                    day = if (found < today) found.plusYears(1) else found
                    take(date)
                }
            }
            weekday != null && (from != null || Regex("""\b(on|next|this)\s""", RegexOption.IGNORE_CASE).containsMatchIn(weekday.value)) -> {
                val index = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun").indexOf(weekday.groupValues[1].take(3).lowercase())
                day = today.with(TemporalAdjusters.next(DayOfWeek.of(index + 1)))
                take(weekday)
            }
        }
        if (day == null && from == null) return null
        val title = rest.replace(Regex("""\s+"""), " ").trim().trimEnd(',', '-').trim()
        return if (title.isEmpty()) null else Guess(title, day, from, to)
    }

    private fun time(hour: String, minute: String, period: String): LocalTime? {
        val m = minute.ifEmpty { "0" }.toInt()
        val h = hour.toIntOrNull() ?: return null
        val real = when (period.lowercase()) {
            "am" -> if (h in 1..12) h % 12 else return null
            "pm" -> if (h in 1..12) h % 12 + 12 else return null
            else -> h
        }
        return if (real in 0..23 && m in 0..59) LocalTime.of(real, m) else null
    }
}
