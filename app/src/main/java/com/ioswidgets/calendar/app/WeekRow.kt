package com.ioswidgets.calendar.app

import com.ioswidgets.calendar.Event

/** An event's bar in one row of the month grid, spanning [from]..[to] in columns 0..6. */
class Bar(val event: Event, val from: Int, val to: Int, val lane: Int) {
    /** The part of the title that fits, measured once. */
    var label: String? = null
}

/** The bars of one week. Bars that cover several days keep the same lane across all of them. */
class WeekRow(val bars: List<Bar>, private val perColumn: IntArray) {
    fun count(column: Int) = perColumn[column]

    companion object {
        /** [days] holds the events for each column; columns outside the month are empty. */
        fun of(days: List<List<Event>>): WeekRow {
            val bars = ArrayList<Bar>()
            val taken = Array(7) { HashSet<Int>() }
            val placed = HashSet<Pair<Long, Long>>()
            for (column in 0..6) {
                for (event in days[column]) {
                    if (!placed.add(event.id to event.begin)) continue
                    var last = column
                    while (last < 6 && days[last + 1].any { it.id == event.id && it.begin == event.begin }) last++
                    val lane = generateSequence(0) { it + 1 }.first { lane -> (column..last).none { lane in taken[it] } }
                    for (c in column..last) taken[c] += lane
                    bars += Bar(event, column, last, lane)
                }
            }
            return WeekRow(bars, IntArray(7) { days[it].size })
        }
    }
}
