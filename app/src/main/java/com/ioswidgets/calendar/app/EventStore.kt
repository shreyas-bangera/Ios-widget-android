package com.ioswidgets.calendar.app

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.util.LruCache
import com.ioswidgets.calendar.CalendarRepository
import com.ioswidgets.calendar.Event
import com.ioswidgets.calendar.Reminders
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.Executors

/** Months counted from year 0, so that neighbours are one apart. */
fun monthIndex(day: LocalDate) = day.year * 12 + day.monthValue - 1
fun monthStart(index: Int): LocalDate = LocalDate.of(Math.floorDiv(index, 12), Math.floorMod(index, 12) + 1, 1)

/** One month of events, sorted into days, with anything worked out from them. */
class MonthData(val first: LocalDate, val days: Array<List<Event>>) {
    /** Bars for each row of the month grid, filled in when first drawn. */
    val rows = arrayOfNulls<WeekRow>(6)
    fun on(day: LocalDate): List<Event> = days[day.dayOfMonth - 1]
}

/** Loads months off the main thread and keeps the recent ones. Views draw whatever is here already. */
class EventStore(private val context: Context) {
    private val repository = CalendarRepository(context)
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val months = LruCache<Int, MonthData>(14)
    private val fresh = HashSet<Int>()
    private val loading = HashSet<Int>()
    private var generation = 0
    private val listeners = ArrayList<() -> Unit>()

    private val reload = Runnable { invalidate() }
    private val observer = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) = reloadSoon()
    }

    /** A sync arrives as a burst of changes; reload once it settles. */
    private val reloadSoon: () -> Unit = {
        main.removeCallbacks(reload)
        main.postDelayed(reload, 250)
    }

    /** Runs when everything has to be read again, not each time a month arrives. */
    var onStale: () -> Unit = {}

    fun listen(listener: () -> Unit) { listeners += listener }
    fun forget(listener: () -> Unit) { listeners -= listener }

    fun start() {
        val resolver = context.contentResolver
        if (repository.hasPermission()) resolver.registerContentObserver(CalendarContract.CONTENT_URI, true, observer)
        Reminders.listeners += reloadSoon
        invalidate()
    }

    fun stop() {
        context.contentResolver.unregisterContentObserver(observer)
        Reminders.listeners -= reloadSoon
        main.removeCallbacks(reload)
    }

    fun close() {
        stop()
        worker.shutdown()
    }

    /** Marks everything stale. Old data keeps showing until its replacement is ready. */
    fun invalidate() {
        generation++
        fresh.clear()
        loading.clear()
        listeners.toList().forEach { it() }
        onStale()
    }

    fun trim() = months.trimToSize(3)

    fun month(index: Int): MonthData? {
        val data = months.get(index)
        if ((data == null || index !in fresh) && loading.add(index)) load(index)
        return data
    }

    fun on(day: LocalDate): List<Event> = month(monthIndex(day))?.on(day).orEmpty()

    private fun load(index: Int) {
        val wanted = generation
        if (worker.isShutdown) return
        worker.execute {
            val zone = ZoneId.systemDefault()
            val first = monthStart(index)
            val last = first.plusMonths(1).minusDays(1)
            val events = runCatching { repository.events(first, last, zone) }.getOrDefault(emptyList())
            val days = Array(first.lengthOfMonth()) { ArrayList<Event>(0) }
            for (event in events) {
                var day = maxOf(event.firstDay(zone), first)
                val end = minOf(event.lastDay(zone), last)
                while (day <= end) {
                    days[day.dayOfMonth - 1] += event
                    day = day.plusDays(1)
                }
            }
            days.forEach { list ->
                // Longest first, so a trip stays on top of the days it covers.
                list.sortWith(compareBy({ !it.allDay }, { if (it.allDay) it.begin - it.end else it.begin }, { it.end }, { it.title }))
            }
            val data = MonthData(first, Array(days.size) { days[it].ifEmpty { emptyList() } })
            main.post {
                if (wanted != generation) return@post
                loading -= index
                fresh += index
                months.put(index, data)
                listeners.toList().forEach { it() }
            }
        }
    }

    /** Runs [work] off the main thread and hands the result back on it. */
    fun <T> fetch(work: () -> T, done: (Result<T>) -> Unit) {
        if (worker.isShutdown) return
        worker.execute {
            val result = runCatching(work)
            main.post { done(result) }
        }
    }
}

/** Offset of [day] from the start of its week. */
fun columnOf(day: LocalDate, weekStart: DayOfWeek) = Math.floorMod(day.dayOfWeek.value - weekStart.value, 7)
fun weekOf(day: LocalDate, weekStart: DayOfWeek): LocalDate = day.minusDays(columnOf(day, weekStart).toLong())
