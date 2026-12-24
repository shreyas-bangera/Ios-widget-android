package com.ioswidgets.calendar.app

import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.RelativeSizeSpan
import com.ioswidgets.calendar.Event
import com.ioswidgets.calendar.Labels
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** An event placed in a day column. Times are minutes from midnight, sides are fractions of the width. */
class Block(val event: Event, val start: Int, val end: Int) {
    var left = 0f
    var right = 1f
    var title: StaticLayout? = null
    var place: StaticLayout? = null
    var time: StaticLayout? = null

    /** The width and height the texts were laid out for. */
    var fitted = 0L
}

class DayLayout(val day: LocalDate, events: List<Event>, private val zone: ZoneId) {
    val allDay: List<Event> = events.filter { it.fills(day, zone) }
    val blocks: List<Block> = place(events.filter { !it.fills(day, zone) }.map(::block))

    private fun block(event: Event): Block {
        val start = if (event.firstDay(zone) < day) 0 else minuteOf(event.begin)
        val end = if (event.lastDay(zone) > day) DAY else if (event.reminder) start + 30 else {
            minuteOf(event.end).let { if (it <= start && event.end > event.begin) DAY else it }
        }
        return Block(event, start, end.coerceIn(start, DAY))
    }

    private fun minuteOf(at: Long) = Instant.ofEpochMilli(at).atZone(zone).let { it.hour * 60 + it.minute }

    companion object {
        const val DAY = 24 * 60

        /** Even a five-minute event takes up this much room, so it can be read and tapped. */
        const val SHORTEST = 25

        /** Sets events that overlap side by side, each as wide as the ones next to it allow. */
        fun place(blocks: List<Block>): List<Block> {
            val sorted = blocks.sortedWith(compareBy({ it.start }, { it.start - it.end }))
            var group = ArrayList<Pair<Block, Int>>()
            var groupEnd = -1
            fun Block.bottom() = maxOf(end, start + SHORTEST)
            fun close() {
                val columns = (group.maxOfOrNull { it.second } ?: return) + 1
                for ((block, column) in group) {
                    // Grow to the right until something in the way.
                    var last = column
                    while (last + 1 < columns && group.none { (other, c) ->
                            c == last + 1 && other.start < block.bottom() && block.start < other.bottom()
                        }) last++
                    block.left = column / columns.toFloat()
                    block.right = (last + 1) / columns.toFloat()
                }
            }
            for (block in sorted) {
                if (block.start >= groupEnd) {
                    close()
                    group = ArrayList()
                    groupEnd = -1
                }
                val column = generateSequence(0) { it + 1 }
                    .first { c -> group.none { (other, at) -> at == c && other.bottom() > block.start } }
                group += block to column
                groupEnd = maxOf(groupEnd, block.bottom())
            }
            close()
            return sorted
        }
    }
}

object Texts {
    fun wrap(text: CharSequence, paint: TextPaint, width: Int, lines: Int): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width.coerceAtLeast(1))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(false)
            .setMaxLines(lines)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()

    fun cut(text: String, paint: TextPaint, width: Float): String =
        TextUtils.ellipsize(text, paint, width, TextUtils.TruncateAt.END).toString()

    /** Sets AM and PM smaller than the digits beside them. */
    fun time(text: String, labels: Labels): CharSequence {
        if (labels.periodMarkers.none { it in text }) return text
        val out = SpannableString(text)
        for (marker in labels.periodMarkers) {
            var at = text.indexOf(marker)
            while (at >= 0) {
                out.setSpan(RelativeSizeSpan(.8f), at, at + marker.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                at = text.indexOf(marker, at + marker.length)
            }
        }
        return out
    }
}
